package com.ustb.v6free;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 所有 UI 展示数据的一次快照，capture() 必须在后台线程调用。 */
public final class StatusModel {
    private static final long SLOW_PROBE_TOTAL_TIMEOUT_MS = 8000L;
    private static final ExecutorService SLOW_PROBE_POOL =
            Executors.newFixedThreadPool(3);

    public final NetworkProbe.Snapshot net = new NetworkProbe.Snapshot();
    public String campusRaw = "";
    public String campusV4 = "-";
    public String campusV6 = "-";
    public String probe = "-";
    public String probeNetworkKey = "";
    public String relayStatus = "";
    public String tunnelProc = "";
    public List<String> engines = new ArrayList<>();
    public String[] ifaces = {"", ""};
    public String lastCheck = "-";
    public String lastBoot = "-";
    public String logTail = "";
    public long flowV4Up;
    public long flowV4Dn;
    public long flowV6Up;
    public long flowV6Dn;
    public long rateV4Up;
    public long rateV4Dn;
    public long rateV6Up;
    public long rateV6Dn;
    public boolean freeflowOn;
    public boolean moduleOnline;
    public boolean statusStale;
    public boolean statusReadOk;
    public boolean accountRefreshNeeded;
    public String warpExit = "-";
    public String statusNetworkKey = "";
    public long tunnelGeneration;
    public boolean moduleHealthFresh;
    public long healthGeneration;
    public String healthNetworkKey = "";
    public boolean healthCampusV6;
    public boolean healthWarpOn;
    public String healthPortal = "unknown";
    public String healthExit = "-";
    public long healthLatencyMs;
    public long healthTs;

    public static StatusModel capture(Context ctx) {
        StatusModel m = new StatusModel();
        // 网络/V6/热点/隧道/免流/速率/累计全部来自模块写好的 status.json（无 root）。
        m.statusReadOk = ModuleBridge.applyStatus(ctx, m);
        m.net.wifiAuthState = NetworkProbe.wifiAuthState(ctx, m.net.ssid);
        return m;
    }

    /** 快照的本地快路径之外，附带校园网月流量与纯 IPv6 TCP 探测的慢刷新。 */
    public static StatusModel captureSlow(Context ctx) {
        StatusModel m = capture(ctx);
        int localPortalState = NetworkProbe.WIFI_AUTH_UNKNOWN;
        String networkKey = m.networkKey();
        String expectedSsid = m.net.ssid;
        try {
            long deadline = System.nanoTime()
                    + TimeUnit.MILLISECONDS.toNanos(SLOW_PROBE_TOTAL_TIMEOUT_MS);

            Future<String> campus = SLOW_PROBE_POOL.submit(
                    new Callable<String>() {
                        @Override
                        public String call() {
                            return NetworkProbe.fetchCampusFlow();
                        }
                    });
            Future<String> v6 = null;
            if (!m.moduleHealthFresh) {
                v6 = SLOW_PROBE_POOL.submit(new Callable<String>() {
                        @Override
                        public String call() {
                            return NetworkProbe.probeV6Http(ctx, expectedSsid);
                        }
                    });
            }
            // Portal state is cheap enough and must reflect the current session,
            // even when the module still has a recent cached verdict.
            Future<Integer> portal = SLOW_PROBE_POOL.submit(new Callable<Integer>() {
                        @Override
                        public Integer call() {
                            return NetworkProbe.probeCampusAuth(ctx, expectedSsid);
                        }
                    });

            m.campusRaw = await(campus, deadline, "");
            parseCampus(m);

            if (m.moduleHealthFresh) {
                // Reuse the module judge; the local IPv6 probe is only a
                // fallback when the module is offline or its result is stale.
                m.probe = m.healthCampusV6 ? "OK module" : "FAIL module";
                m.probeNetworkKey = networkKey;
            } else if (v6 != null) {
                m.probe = await(v6, deadline, "FAIL timeout");
                m.probeNetworkKey = networkKey;
            }

            if (portal != null) {
                int portalState = await(portal, deadline, NetworkProbe.WIFI_AUTH_UNKNOWN);
                if (portalState != NetworkProbe.WIFI_AUTH_UNKNOWN) {
                    localPortalState = portalState;
                    m.net.portalAuthState = portalState;
                }
            }
        } catch (Throwable t) {
            AppLog.e("slow capture exception", t);
        }
        // 慢探测期间速率可能已经更新，结束时再读一次 status 保证快照不倒退。
        m.statusReadOk = ModuleBridge.applyStatus(ctx, m);
        if (!m.networkKey().equals(networkKey)
                || (m.probe != null && m.probe.endsWith("module") && !m.moduleHealthFresh)) {
            m.probe = "FAIL health stale";
            m.probeNetworkKey = m.networkKey();
        }
        if (localPortalState != NetworkProbe.WIFI_AUTH_UNKNOWN
                && networkKey.equals(m.networkKey())) {
            m.net.portalAuthState = localPortalState;
        }
        return m;
    }

    private static <T> T await(Future<T> future, long deadlineNanos, T fallback) {
        long remain = deadlineNanos - System.nanoTime();
        if (remain <= 0L) {
            future.cancel(true);
            return fallback;
        }
        try {
            return future.get(remain, TimeUnit.NANOSECONDS);
        } catch (Exception ex) {
            future.cancel(true);
            AppLog.i("slow probe timed out: " + ex.getClass().getSimpleName());
            return fallback;
        }
    }

    /** 瞬时状态读取失败时，用上一份有效快照维持显示，避免统计值突然归零。 */
    public void copyRuntimeFrom(StatusModel prev) {
        if (prev == null) {
            return;
        }
        net.ssid = prev.net.ssid;
        net.ipv4 = prev.net.ipv4;
        net.ipv6 = prev.net.ipv6;
        net.hasIpv6Route = prev.net.hasIpv6Route;
        net.hotspotUp = prev.net.hotspotUp;
        net.hotspotIf = prev.net.hotspotIf;
        net.hotspotClients = prev.net.hotspotClients;
        net.tunnelIfUp = prev.net.tunnelIfUp;
        net.activeNet = prev.net.activeNet;
        net.wifiAuthState = prev.net.wifiAuthState;
        net.portalAuthState = prev.net.portalAuthState;
        probe = prev.probe;
        probeNetworkKey = prev.probeNetworkKey;
        flowV4Up = prev.flowV4Up;
        flowV4Dn = prev.flowV4Dn;
        flowV6Up = prev.flowV6Up;
        flowV6Dn = prev.flowV6Dn;
        rateV4Up = prev.rateV4Up;
        rateV4Dn = prev.rateV4Dn;
        rateV6Up = prev.rateV6Up;
        rateV6Dn = prev.rateV6Dn;
        freeflowOn = prev.freeflowOn;
        statusStale = prev.statusStale;
        accountRefreshNeeded = prev.accountRefreshNeeded;
        warpExit = prev.warpExit;
        statusNetworkKey = prev.statusNetworkKey;
        tunnelGeneration = prev.tunnelGeneration;
        moduleHealthFresh = prev.moduleHealthFresh;
        healthGeneration = prev.healthGeneration;
        healthNetworkKey = prev.healthNetworkKey;
        healthCampusV6 = prev.healthCampusV6;
        healthWarpOn = prev.healthWarpOn;
        healthPortal = prev.healthPortal;
        healthExit = prev.healthExit;
        healthLatencyMs = prev.healthLatencyMs;
        healthTs = prev.healthTs;
        lastCheck = prev.lastCheck;
        lastBoot = prev.lastBoot;
    }

    public String networkKey() {
        if (statusNetworkKey != null && !statusNetworkKey.isEmpty()) {
            return statusNetworkKey;
        }
        return (net.ssid == null ? "-" : net.ssid) + "|"
                + (net.activeNet == null ? "-" : net.activeNet);
    }

    /** 慢探测必须属于当前网络，避免切网后沿用上一张网的“V6 正常”结果。 */
    public boolean v6InternetOk() {
        if (moduleHealthFresh) {
            return healthCampusV6;
        }
        return probe != null
                && probe.startsWith("OK ")
                && networkKey().equals(probeNetworkKey);
    }

    /** True when the module's unified health snapshot is recent enough to reuse. */
    public boolean hasFreshModuleHealth() {
        return moduleHealthFresh;
    }

    /** Compact display for the CF/WARP latency row. */
    public String healthDisplayText() {
        if (!moduleHealthFresh) {
            return "-";
        }
        String exit = healthExit == null || healthExit.isEmpty()
                || "-".equals(healthExit) ? "CF" : healthExit;
        if (healthWarpOn && healthLatencyMs > 0) {
            return NetworkProbe.fmtLatency(exit, healthLatencyMs);
        }
        if (healthLatencyMs > 0) {
            return NetworkProbe.fmtLatency("直连", healthLatencyMs);
        }
        return "CF-超时";
    }

    private static void parseCampus(StatusModel m) {
        if (m.campusRaw == null || m.campusRaw.isEmpty()) {
            return;
        }
        try {
            Matcher v4 = Pattern.compile("\\\"v4\\\"\\s*:\\s*([0-9.]+)").matcher(m.campusRaw);
            Matcher v6 = Pattern.compile("\\\"v6\\\"\\s*:\\s*([0-9.]+)").matcher(m.campusRaw);
            if (v4.find()) {
                m.campusV4 = v4.group(1);
            }
            if (v6.find()) {
                m.campusV6 = v6.group(1);
            }
        } catch (Throwable t) {
            AppLog.e("parse campus failed: " + m.campusRaw, t);
        }
    }

    public String hotspotLine() {
        return net.hotspotUp ? ("热点已开 " + net.hotspotIf + " / 客户端 " + net.hotspotClients)
                : "热点未开";
    }

    public String v6StatusLine() {
        if (net.ipv6 != null && !net.ipv6.isEmpty()) {
            return "有全局 IPv6";
        }
        return "未拿到全局 IPv6";
    }
}
