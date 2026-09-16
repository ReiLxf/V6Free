package com.ustb.v6free;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** 与 Magisk 模块共享的无 root 通道：
 *  App 写 config.json / ctl，模块读；模块写 status.json，App 读。 */
public final class ModuleBridge {

    public static final long STATUS_STALE_MS = 15000L;
    public static final long STATUS_MAX_AGE_MS = 60000L;
    private static volatile String lastError = "";

    private ModuleBridge() {}

    /** 共享目录（App 无 root 也能读写，模块 root 也能读写）。 */
    public static File shareDir(Context ctx) {
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) {
            lastError = "共享存储不可用";
            throw new IllegalStateException("external files directory is unavailable");
        }
        if (!dir.exists()) {
            dir.mkdirs();
        }
        lastError = "";
        return dir;
    }

    public static String lastError() {
        return lastError;
    }

    public static File configFile(Context ctx) { return new File(shareDir(ctx), "config.json"); }
    public static File ctlFile(Context ctx)    { return new File(shareDir(ctx), "ctl"); }
    public static File statusFile(Context ctx) { return new File(shareDir(ctx), "status.json"); }

    /** 写入 sing-box 配置（模块据此启动隧道）。 */
    public static boolean writeConfig(Context ctx, String configJson) {
        try {
            writeTextAtomic(configFile(ctx), configJson);
            AppLog.i("config written: " + configFile(ctx).getAbsolutePath());
            return true;
        } catch (Throwable t) {
            AppLog.e("write config failed", t);
            return false;
        }
    }

    /** 写一条指令给模块：start / stop / one_tap / refresh / restart。 */
    public static void sendCmd(Context ctx, String cmd) {
        try {
            writeTextAtomic(ctlFile(ctx), cmd + "\n");
            AppLog.i("cmd -> " + cmd);
        } catch (Throwable t) {
            AppLog.e("send cmd failed", t);
        }
    }

    /** 读取模块状态；返回解析后的 JSONObject，失败返回 null。 */
    public static JSONObject readStatus(Context ctx) {
        try {
            File f = statusFile(ctx);
            if (!f.exists() || f.length() == 0) {
                return null;
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    new FileInputStream(f), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            try {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line);
                }
            } finally {
                r.close();
            }
            return new JSONObject(sb.toString());
        } catch (Throwable t) {
            AppLog.w("status read failed: " + t.getMessage());
            return null;
        }
    }

    /** 状态文件由模块每 2 秒刷新；超过 15 秒说明模块已离线或状态循环卡死。 */
    public static boolean isStatusFresh(Context ctx, long maxAgeMs) {
        try {
            File f = statusFile(ctx);
            if (!f.exists() || f.length() == 0) {
                return false;
            }
            long age = Math.abs(System.currentTimeMillis() - f.lastModified());
            return age <= maxAgeMs;
        } catch (Throwable t) {
            AppLog.w("status freshness check failed: " + t.getMessage());
            return false;
        }
    }

    public static void writeTextAtomic(File target, String text) throws IOException {
        File dir = target.getParentFile();
        if (dir != null && !dir.exists()) {
            dir.mkdirs();
        }
        File tmp = File.createTempFile(target.getName() + ".", ".tmp", dir);
        try {
            try (FileOutputStream f = new FileOutputStream(tmp)) {
                f.write(text.getBytes(StandardCharsets.UTF_8));
                f.flush();
                f.getFD().sync();
            }
            try {
                Files.move(tmp.toPath(), target.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ex) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            if (tmp.exists()) {
                tmp.delete();
            }
        }
    }

    private static String str(JSONObject o, String k, String def) {
        if (o == null) return def;
        return o.optString(k, def);
    }

    private static int num(JSONObject o, String k, int def) {
        if (o == null) return def;
        return o.optInt(k, def);
    }

    private static long flow(JSONObject o, String k) {
        if (o == null) return 0;
        JSONObject fl = o.optJSONObject("flow");
        return fl == null ? 0 : fl.optLong(k, 0);
    }

    private static long rate(JSONObject o, String k) {
        if (o == null) return 0;
        JSONObject rt = o.optJSONObject("rate");
        return rt == null ? 0 : rt.optLong(k, 0);
    }

    /** 把模块 status.json 里的字段拷进 StatusModel。 */
    public static boolean applyStatus(Context ctx, StatusModel m) {
        JSONObject o = readStatus(ctx);
        if (o == null) {
            m.moduleOnline = isStatusFresh(ctx, STATUS_MAX_AGE_MS);
            m.statusStale = true;
            m.lastCheck = lastError.isEmpty() ? "模块未就绪" : lastError;
            return false;
        }
        m.statusStale = !isStatusFresh(ctx, STATUS_STALE_MS);
        m.moduleOnline = isStatusFresh(ctx, STATUS_MAX_AGE_MS);
        m.net.ssid = str(o, "ssid", "-");
        m.net.ipv4 = str(o, "ipv4", "-");
        m.net.ipv6 = str(o, "ipv6", "-");
        m.statusNetworkKey = str(o, "networkKey", "");
        m.tunnelGeneration = o.optLong("tunnelGeneration", 0L);
        m.net.activeNet = (!m.net.ipv4.isEmpty() && !"-".equals(m.net.ipv4)) ? "WIFI" : "-";
        // 模块用 0/1 写入该字段；Android JSONObject.optBoolean 不会把数字 1 转成 true。
        m.net.hasIpv6Route = o.optBoolean("uplinkV6", false)
                || o.optInt("uplinkV6", 0) != 0;
        m.net.hotspotUp = "up".equals(str(o, "hotspot", "down"));
        m.net.hotspotIf = str(o, "hotspotIf", "-");
        m.net.hotspotClients = num(o, "hotspotClients", 0);
        m.net.tunnelIfUp = "on".equals(str(o, "tunnel", "off"));
        m.freeflowOn = "on".equals(str(o, "freeflow", "off"));
        m.accountRefreshNeeded = o.optBoolean("accountRefresh", false);
        m.warpExit = str(o, "warpExit", "-");
        m.flowV4Up = flow(o, "v4_up");
        m.flowV4Dn = flow(o, "v4_dn");
        m.flowV6Up = flow(o, "v6_up");
        m.flowV6Dn = flow(o, "v6_dn");
        m.rateV4Up = rate(o, "v4_up");
        m.rateV4Dn = rate(o, "v4_dn");
        m.rateV6Up = rate(o, "v6_up");
        m.rateV6Dn = rate(o, "v6_dn");
        m.lastCheck = str(o, "lastCheck", "-");
        m.lastBoot = str(o, "lastBoot", "-");

        JSONObject health = o.optJSONObject("health");
        if (health != null) {
            long healthTs = health.optLong("ts", 0L);
            long healthAge = Math.abs(System.currentTimeMillis() / 1000L - healthTs);
            m.healthTs = healthTs;
            m.healthGeneration = health.optLong("generation", -1L);
            m.healthNetworkKey = health.optString("networkKey", "");
            boolean generationMatches = m.healthGeneration == m.tunnelGeneration;
            boolean networkMatches = !m.statusNetworkKey.isEmpty()
                    && m.statusNetworkKey.equals(m.healthNetworkKey);
            m.moduleHealthFresh = healthTs > 0L && healthAge <= 45L
                    && generationMatches && networkMatches;
            m.healthCampusV6 = health.optInt("campusV6", 0) != 0;
            m.healthWarpOn = "on".equals(
                    health.optString("warp", "off").toLowerCase(java.util.Locale.US));
            m.healthPortal = health.optString("portal", "unknown").toLowerCase(
                    java.util.Locale.US);
            m.healthExit = health.optString("exit", "-");
            m.healthLatencyMs = health.optLong("latency", 0L);
            if (m.moduleHealthFresh) {
                if ("valid".equals(m.healthPortal)) {
                    m.net.portalAuthState = NetworkProbe.WIFI_AUTH_VALIDATED;
                } else if ("invalid".equals(m.healthPortal)) {
                    m.net.portalAuthState = NetworkProbe.WIFI_AUTH_UNVALIDATED;
                }
            }
        } else {
            m.moduleHealthFresh = false;
        }
        return true;
    }
}
