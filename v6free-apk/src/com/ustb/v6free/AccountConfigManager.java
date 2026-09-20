package com.ustb.v6free;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;

import java.io.File;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Owns WARP account validation, renewal, persistence, and sing-box config generation. */
public final class AccountConfigManager {

    private static final long VALIDATE_INTERVAL_MS = 6L * 60L * 60L * 1000L;
    private static final long FAILURE_RENEW_COOLDOWN_MS = 5L * 60L * 1000L;
    private static final Object ENSURE_GATE = new Object();
    private static final Object STATE_LOCK = new Object();
    private static volatile long lastRenewAttemptAt;

    private AccountConfigManager() {}

    public static boolean ensure(Context ctx, boolean registerIfMissing, String command,
                                 boolean forceValidate) {
        synchronized (ENSURE_GATE) {
            try {
                File f = new File(ctx.getFilesDir(), "masque_account.json");
                WarpMasque.Account acct = null;
                boolean shouldValidate = false;
                synchronized (STATE_LOCK) {
                    if (f.exists()) {
                        try {
                            acct = loadAccount(f);
                        } catch (Throwable t) {
                            AppLog.e("account file invalid, rebuilding", t);
                            File bad = new File(
                                    f.getParentFile(), "masque_account.corrupt.json");
                            if (bad.exists()) {
                                bad.delete();
                            }
                            if (!f.renameTo(bad)) {
                                f.delete();
                            }
                        }
                    }
                    shouldValidate = acct != null
                            && (forceValidate
                            || System.currentTimeMillis() - f.lastModified()
                            >= VALIDATE_INTERVAL_MS);
                }

                if (shouldValidate) {
                    markRenewAttempt();
                    int check = WarpMasque.refreshAccount(acct);
                    if (check == WarpMasque.CHECK_VALID) {
                        synchronized (STATE_LOCK) {
                            saveAccount(f, acct);
                        }
                    } else if (check == WarpMasque.CHECK_INVALID) {
                        acct = null;
                        synchronized (STATE_LOCK) {
                            f.delete();
                        }
                    }
                }

                if (acct == null && registerIfMissing) {
                    markRenewAttempt();
                    acct = WarpMasque.registerOrFallback();
                    synchronized (STATE_LOCK) {
                        saveAccount(f, acct);
                    }
                }
                if (acct == null || acct.privateKey == null || acct.privateKey.isEmpty()) {
                    AppLog.w("no WARP account yet, skip config");
                    return false;
                }

                DirectRulesStore.Rules directRules =
                        DirectRulesStore.loadEffective(ctx);
                List<String> campusDnsServers = activeDnsServers(ctx);
                String cfg = WarpMasque.buildConfig(
                        acct, "wlan0", directRules, campusDnsServers);
                boolean configChanged = true;
                try {
                    File cfgFile = ModuleBridge.configFile(ctx);
                    if (cfgFile.exists()) {
                        String oldCfg = new String(
                                java.nio.file.Files.readAllBytes(cfgFile.toPath()), "UTF-8");
                        configChanged = !cfg.equals(oldCfg);
                    }
                } catch (Throwable t) {
                    AppLog.w("config comparison failed, assuming changed");
                }
                if (!ModuleBridge.writeConfig(ctx, cfg)) {
                    return false;
                }
                String effectiveCommand = command;
                if (effectiveCommand == null && configChanged) {
                    effectiveCommand = "restart";
                }
                if (effectiveCommand != null) {
                    ModuleBridge.sendCmd(ctx, effectiveCommand);
                }
                return true;
            } catch (Throwable t) {
                AppLog.e("ensure config failed", t);
                return false;
            }
        }
    }

    public static void maybeRenewAfterModuleFailure(Context ctx) {
        long now = System.currentTimeMillis();
        synchronized (STATE_LOCK) {
            if (now - lastRenewAttemptAt < FAILURE_RENEW_COOLDOWN_MS) {
                return;
            }
            lastRenewAttemptAt = now;
        }
        AppLog.w("module requested WARP account refresh");
        ensure(ctx, true, "restart", true);
    }

    private static void markRenewAttempt() {
        synchronized (STATE_LOCK) {
            lastRenewAttemptAt = System.currentTimeMillis();
        }
    }

    /**
     * Returns the active Wi-Fi DNS servers with campus addresses first. The
     * module still appends stable campus fallbacks when discovery is unavailable.
     */
    private static List<String> activeDnsServers(Context ctx) {
        LinkedHashSet<String> campus = new LinkedHashSet<String>();
        LinkedHashSet<String> other = new LinkedHashSet<String>();
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            String expectedSsid = "";
            org.json.JSONObject status = ModuleBridge.readStatus(ctx);
            if (status != null) {
                expectedSsid = status.optString("ssid", "");
            }
            Network network = NetworkProbe.campusWifiNetwork(ctx, expectedSsid);
            if (network == null && cm != null) {
                network = cm.getActiveNetwork();
            }
            LinkProperties lp = cm == null || network == null
                    ? null : cm.getLinkProperties(network);
            if (lp != null) {
                for (InetAddress address : lp.getDnsServers()) {
                    String server = normalizeDnsAddress(address);
                    if (server.isEmpty()) {
                        continue;
                    }
                    if (server.startsWith("202.204.")) {
                        campus.add(server);
                    } else {
                        other.add(server);
                    }
                }
            }
        } catch (Throwable t) {
            AppLog.w("active DNS discovery failed");
        }
        List<String> out = new ArrayList<String>();
        out.addAll(campus);
        out.addAll(other);
        return out;
    }

    private static String normalizeDnsAddress(InetAddress address) {
        if (address == null || address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isMulticastAddress()) {
            return "";
        }
        String value = address.getHostAddress();
        int scope = value.indexOf('%');
        return scope >= 0 ? value.substring(0, scope) : value;
    }

    private static WarpMasque.Account loadAccount(File f) throws Exception {
        String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
        org.json.JSONObject j = new org.json.JSONObject(s);
        WarpMasque.Account a = new WarpMasque.Account();
        a.privateKey = j.optString("privateKey");
        a.serverPubKey = j.optString("serverPubKey");
        a.clientV4 = j.optString("clientV4");
        a.clientV6 = j.optString("clientV6");
        a.server = j.optString("server");
        a.port = j.optInt("port", 443);
        a.deviceId = j.optString("deviceId");
        a.token = j.optString("token");
        return a;
    }

    private static void saveAccount(File f, WarpMasque.Account a) throws Exception {
        org.json.JSONObject j = new org.json.JSONObject();
        j.put("privateKey", a.privateKey);
        j.put("serverPubKey", a.serverPubKey);
        j.put("clientV4", a.clientV4);
        j.put("clientV6", a.clientV6);
        j.put("server", a.server);
        j.put("port", a.port);
        j.put("deviceId", a.deviceId);
        j.put("token", a.token);
        ModuleBridge.writeTextAtomic(f, j.toString());
    }
}
