package com.ustb.v6free;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.FileObserver;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** 轻量监控：读取模块状态并刷新 UiState，以前台服务保证后台轮询存活。 */
public final class MonitorService extends Service {

    public static final String ACTION_REFRESH = "com.ustb.v6free.REFRESH";
    private static final String CHANNEL_ID = "v6free_monitor";
    private static final int NOTIFICATION_ID = 1001;
    private static final long FALLBACK_INTERVAL_MS = 5000L;
    private static final long SLOW_INTERVAL_MS = 30000L;
    private static final long V6_PROBE_GRACE_MS = 90000L;
    private static final long STATUS_EVENT_DEBOUNCE_MS = 180L;
    private static final long AUTO_AUTH_RETRY_MS = 120000L;
    private static volatile MonitorService instance;
    private final ExecutorService fastPool = Executors.newSingleThreadExecutor();
    private final ExecutorService slowPool = Executors.newSingleThreadExecutor();
    private final ExecutorService authPool = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicBoolean autoAuthRunning = new AtomicBoolean(false);
    private final Object fastLock = new Object();
    private final Object slowLock = new Object();
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private StatusFileObserver statusObserver;
    private boolean fastRunning;
    private boolean fastQueued;
    private boolean slowRunning;
    private boolean slowQueuedForce;
    private volatile long lastSlowAt;
    private volatile long v6ProbeOkAt;
    private volatile String v6ProbeOkNetwork = "";
    private volatile long lastAutoAuthAttemptAt;
    private final TickTask tick = new TickTask(this);
    private final Runnable networkRefresh = new NetworkRefreshTask(this);
    private final Runnable statusRefresh = new StatusRefreshTask(this);

    public static MonitorService instance() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        startMonitorForeground();
        registerNetworkCallback();
        startStatusObserver();
        AppLog.i("monitor service start");
        refresh();
        handler.post(tick);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_REFRESH.equals(intent.getAction())) {
            refresh();
        }
        // 进程/服务被系统回收后尽量重建；Activity 的轮询兜底也会主动补拉。
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public void refresh() {
        if (!running.get()) {
            return;
        }
        enqueueFast();
        scheduleSlowIfDue(false);
    }

    /** Refresh the local snapshot and force portal/V6 slow probes after an explicit action. */
    public void refreshAll() {
        if (!running.get()) {
            return;
        }
        enqueueFast();
        scheduleSlowIfDue(true);
    }

    private void enqueueFast() {
        if (!running.get()) {
            return;
        }
        synchronized (fastLock) {
            if (fastRunning) {
                fastQueued = true;
                return;
            }
            fastRunning = true;
        }
        try {
            fastPool.execute(new RefreshTask(this, false));
        } catch (RuntimeException ex) {
            synchronized (fastLock) {
                fastRunning = false;
                fastQueued = false;
            }
            AppLog.w("fast refresh enqueue failed: " + ex.getMessage());
        }
    }

    private void scheduleSlowIfDue(boolean force) {
        if (!running.get()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!force && now - lastSlowAt < SLOW_INTERVAL_MS) {
            return;
        }
        synchronized (slowLock) {
            if (slowRunning) {
                if (force) {
                    slowQueuedForce = true;
                }
                return;
            }
            slowRunning = true;
        }
        try {
            slowPool.execute(new RefreshTask(this, true));
        } catch (RuntimeException ex) {
            synchronized (slowLock) {
                slowRunning = false;
                slowQueuedForce = false;
            }
            AppLog.w("slow refresh enqueue failed: " + ex.getMessage());
        }
    }

    private void registerNetworkCallback() {
        connectivityManager =
                (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager == null) {
            return;
        }
        networkCallback = new NetworkStateCallback(this);
        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback);
        } catch (Throwable t) {
            AppLog.w("network callback unavailable: " + t.getMessage());
            networkCallback = null;
        }
    }

    private void scheduleNetworkRefresh() {
        handler.removeCallbacks(networkRefresh);
        handler.postDelayed(networkRefresh, 450L);
    }

    private void scheduleStatusRefresh() {
        handler.removeCallbacks(statusRefresh);
        handler.postDelayed(statusRefresh, STATUS_EVENT_DEBOUNCE_MS);
    }

    private void startStatusObserver() {
        try {
            final File dir = ModuleBridge.shareDir(this);
            statusObserver = new StatusFileObserver(dir.getAbsolutePath(), this);
            statusObserver.startWatching();
        } catch (Throwable t) {
            statusObserver = null;
            AppLog.w("status file observer unavailable: " + t.getMessage());
        }
    }

    /** 单次探测抖动不立即翻红；同一网络连续失败超过缓冲期才显示未通。 */
    private void applyV6ProbeHysteresis(StatusModel m) {
        String key = m.networkKey();
        long now = System.currentTimeMillis();
        if (m.v6InternetOk()) {
            v6ProbeOkAt = now;
            v6ProbeOkNetwork = key;
            return;
        }
        if (key.equals(v6ProbeOkNetwork)
                && v6ProbeOkAt > 0
                && now - v6ProbeOkAt <= V6_PROBE_GRACE_MS) {
            m.probe = "OK sticky " + m.probe;
            m.probeNetworkKey = key;
        }
    }

    /**
     * The module can detect an expired portal session but cannot decrypt app
     * credentials. Reuse the running foreground monitor to re-login with the
     * credentials already protected by Android Keystore.
     */
    private void maybeAutoCampusAuth(StatusModel m) {
        if (!running.get() || m == null || !m.moduleOnline
                || m.net.portalAuthState != NetworkProbe.WIFI_AUTH_UNVALIDATED) {
            return;
        }
        String ssid = m.net.ssid == null ? "" : m.net.ssid.trim();
        if (!ssid.startsWith("USTB")) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastAutoAuthAttemptAt < AUTO_AUTH_RETRY_MS) {
            return;
        }
        if (!autoAuthRunning.compareAndSet(false, true)) {
            return;
        }
        final CampusAuthStore.Credentials credentials = CampusAuthStore.load(this);
        if (credentials.username.isEmpty() || credentials.password.isEmpty()) {
            autoAuthRunning.set(false);
            return;
        }
        lastAutoAuthAttemptAt = now;
        authPool.execute(new AutoAuthTask(this, getApplicationContext(), credentials));
    }

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, MonitorService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    @Override
    public void onDestroy() {
        running.set(false);
        handler.removeCallbacksAndMessages(null);
        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (Throwable ignored) {
            }
            networkCallback = null;
        }
        if (statusObserver != null) {
            statusObserver.stopWatching();
            statusObserver = null;
        }
        fastPool.shutdownNow();
        slowPool.shutdownNow();
        authPool.shutdownNow();
        instance = null;
        stopForeground(true);
        super.onDestroy();
    }

    private void startMonitorForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID, "USTB-V6 状态监控", NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("保持 USTB-V6 状态同步");
                nm.createNotificationChannel(channel);
            }
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("USTB-V6")
                .setContentText("状态同步中")
                .setContentIntent(pi)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE);
        startForeground(NOTIFICATION_ID, builder.build());
    }

    private static final class TickTask implements Runnable {
        private final MonitorService svc;
        TickTask(MonitorService svc) { this.svc = svc; }
        @Override
        public void run() {
            svc.refresh();
            if (svc.running.get()) {
                svc.handler.postDelayed(svc.tick, FALLBACK_INTERVAL_MS);
            }
        }
    }

    private static final class NetworkRefreshTask implements Runnable {
        private final MonitorService svc;
        NetworkRefreshTask(MonitorService svc) { this.svc = svc; }
        @Override
        public void run() {
            if (svc.running.get()) {
                svc.refreshAll();
            }
        }
    }

    private static final class NetworkStateCallback
            extends ConnectivityManager.NetworkCallback {
        private final MonitorService svc;

        NetworkStateCallback(MonitorService svc) {
            this.svc = svc;
        }

        @Override
        public void onAvailable(Network network) {
            svc.scheduleNetworkRefresh();
        }

        @Override
        public void onLost(Network network) {
            svc.scheduleNetworkRefresh();
        }

        @Override
        public void onCapabilitiesChanged(Network network,
                                          NetworkCapabilities capabilities) {
            svc.scheduleNetworkRefresh();
        }
    }

    private static final class StatusFileObserver extends FileObserver {
        private final MonitorService svc;

        StatusFileObserver(String path, MonitorService svc) {
            super(path, ALL_EVENTS);
            this.svc = svc;
        }

        @Override
        public void onEvent(int event, String path) {
            if (path == null || "status.json".equals(path)) {
                svc.scheduleStatusRefresh();
            }
        }
    }

    private static final class RefreshTask implements Runnable {
        private final MonitorService svc;
        private final boolean slow;
        RefreshTask(MonitorService svc, boolean slow) {
            this.svc = svc;
            this.slow = slow;
        }
        @Override
        public void run() {
            try {
                StatusModel prev = UiState.last;
                StatusModel m = slow ? StatusModel.captureSlow(svc) : StatusModel.capture(svc);
                if (!m.statusReadOk && prev != null) {
                    m.copyRuntimeFrom(prev);
                    m.moduleOnline = ModuleBridge.isStatusFresh(
                            svc, ModuleBridge.STATUS_MAX_AGE_MS);
                    m.statusStale = !ModuleBridge.isStatusFresh(
                            svc, ModuleBridge.STATUS_STALE_MS);
                }
                if (!slow && prev != null) {
                    // 2 秒快照不带校园网月流量，不能覆盖慢刷新刚取到的结果。
                    m.campusV4 = prev.campusV4;
                    m.campusV6 = prev.campusV6;
                    m.campusRaw = prev.campusRaw;
                    m.probe = prev.probe;
                    m.probeNetworkKey = prev.probeNetworkKey;
                    m.net.portalAuthState = prev.net.portalAuthState;
                } else if (slow && (m.campusRaw == null || m.campusRaw.isEmpty()) && prev != null) {
                    m.campusV4 = prev.campusV4;
                    m.campusV6 = prev.campusV6;
                    m.campusRaw = prev.campusRaw;
                }
                if (slow) {
                    svc.applyV6ProbeHysteresis(m);
                }
                UiState.publish(m);
                if (slow) {
                    svc.maybeAutoCampusAuth(m);
                }
                if (slow && m.accountRefreshNeeded) {
                    AccountConfigManager.maybeRenewAfterModuleFailure(svc);
                }
            } catch (Throwable t) {
                AppLog.e((slow ? "slow refresh failed" : "refresh failed"), t);
            } finally {
                if (slow) {
                    svc.lastSlowAt = System.currentTimeMillis();
                    boolean rerun;
                    synchronized (svc.slowLock) {
                        svc.slowRunning = false;
                        rerun = svc.slowQueuedForce;
                        svc.slowQueuedForce = false;
                    }
                    if (rerun) {
                        svc.scheduleSlowIfDue(true);
                    }
                } else {
                    boolean rerun;
                    synchronized (svc.fastLock) {
                        svc.fastRunning = false;
                        rerun = svc.fastQueued;
                        svc.fastQueued = false;
                    }
                    if (rerun) {
                        svc.enqueueFast();
                    }
                }
            }
        }
    }

    private static final class StatusRefreshTask implements Runnable {
        private final MonitorService svc;
        StatusRefreshTask(MonitorService svc) { this.svc = svc; }
        @Override
        public void run() {
            if (svc.running.get()) {
                svc.refresh();
            }
        }
    }

    private static final class AutoAuthTask implements Runnable {
        private final MonitorService svc;
        private final Context appContext;
        private final CampusAuthStore.Credentials credentials;

        AutoAuthTask(MonitorService svc, Context appContext,
                     CampusAuthStore.Credentials credentials) {
            this.svc = svc;
            this.appContext = appContext;
            this.credentials = credentials;
        }

        @Override
        public void run() {
            try {
                CampusAuthClient.Result result =
                        CampusAuthClient.login(appContext, credentials.username, credentials.password);
                if (result.success) {
                    AppLog.i("automatic campus auth succeeded");
                    ModuleBridge.sendCmd(appContext, "refresh");
                    svc.refreshAll();
                } else {
                    AppLog.w("automatic campus auth failed: " + result.message);
                }
            } catch (Throwable t) {
                AppLog.e("automatic campus auth exception", t);
            } finally {
                svc.autoAuthRunning.set(false);
            }
        }
    }
}
