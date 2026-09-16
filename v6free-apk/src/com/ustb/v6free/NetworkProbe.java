package com.ustb.v6free;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.Inet6Address;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 采集手机网络真实状态；/proc、dumpsys 等受保护信息优先走 root。 */
public final class NetworkProbe {

    public static final int WIFI_AUTH_UNKNOWN = 0;
    public static final int WIFI_AUTH_VALIDATED = 1;
    public static final int WIFI_AUTH_UNVALIDATED = 2;
    private static volatile String lastV6Source = "";

    public static final class Snapshot {
        public String ssid = "-";
        public String ipv4 = "-";
        public String ipv6 = "-";
        public boolean hasIpv6Route;
        public boolean hotspotUp;
        public String hotspotIf = "-";
        public int hotspotClients;
        public boolean tunnelIfUp;
        public String activeNet = "-";
        public int wifiAuthState = WIFI_AUTH_UNKNOWN;
        public int portalAuthState = WIFI_AUTH_UNKNOWN;
    }

    public static final class CloudflareProbeResult {
        public int attempts;
        public int successes;
        public int warpSuccesses;
        public long averageMs;
        public String colo = "-";
        public String lastError = "";

        public boolean isWarpOn() {
            return successes > 0 && warpSuccesses == successes;
        }

        public String displayText() {
            if (successes <= 0) {
                return "CF-超时";
            }
            String exit = colo == null || colo.isEmpty() || "-".equals(colo) ? "CF" : colo;
            return fmtLatency(isWarpOn() ? exit : "直连", averageMs);
        }

        public String logText() {
            return "ok=" + successes + "/" + attempts
                    + " avg=" + averageMs + "ms"
                    + " colo=" + colo
                    + " warp=" + warpSuccesses + "/" + successes
                    + (lastError.isEmpty() ? "" : " lastError=" + lastError);
        }
    }

    /** Latency format: HKG  100ms / HKG 1000ms, max four digits. */
    public static String fmtLatency(String label, long latencyMs) {
        if (latencyMs <= 0L) {
            return "CF-超时";
        }
        String exit = label == null ? "" : label.trim();
        if (exit.isEmpty() || "-".equals(exit)) {
            exit = "CF";
        }
        long bounded = Math.min(latencyMs, 9999L);
        return String.format(Locale.US, "%s %4dms", exit, bounded);
    }

    /** 绑定 Wi-Fi 并逐个源地址发 HTTP，避免坏前缀盖住同网卡上可用前缀。 */
    public static String probeV6Http(Context ctx, String expectedSsid) {
        // Use literals so the badge does not depend on root/system DNS behavior.
        String[][] targets = {
                {"www.ustb.edu.cn", "2001:da8:208:10::19", "80"},
                {"one.one.one.one", "2606:4700:4700::1001", "80"},
                {"alidns.com", "2400:3200::1", "80"}
        };
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network wifi = findCampusWifiNetwork(ctx, cm, expectedSsid);
        if (wifi == null) {
            return "FAIL wifi network unavailable";
        }
        List<InetAddress> sources = wifiV6Sources(cm, wifi);
        if (sources.isEmpty()) {
            return "FAIL wifi ipv6 source unavailable";
        }
        String remembered = lastV6Source;
        if (remembered != null && !remembered.isEmpty()) {
            for (int i = 0; i < sources.size(); i++) {
                if (remembered.equals(sources.get(i).getHostAddress())) {
                    InetAddress preferred = sources.remove(i);
                    sources.add(0, preferred);
                    break;
                }
            }
        }
        for (InetAddress source : sources) {
            for (String[] t : targets) {
                String host = t[0];
                String literal = t[1];
                int port = Integer.parseInt(t[2]);
                try {
                    InetAddress address = InetAddress.getByName(literal);
                    if (!(address instanceof Inet6Address)
                            || address.isAnyLocalAddress()
                            || address.isLinkLocalAddress()) {
                        continue;
                    }
                    try (Socket sock = new Socket()) {
                        wifi.bindSocket(sock);
                        sock.bind(new InetSocketAddress(source, 0));
                        sock.connect(new InetSocketAddress(address, port), 3000);
                        sock.setSoTimeout(3000);
                        String request = "HEAD / HTTP/1.0\r\n"
                                + "Host: " + host + "\r\n"
                                + "User-Agent: USTB-V6/" + BuildInfo.VERSION + "\r\n"
                                + "Connection: close\r\n\r\n";
                        sock.getOutputStream().write(
                                request.getBytes(StandardCharsets.US_ASCII));
                        String status = new BufferedReader(new InputStreamReader(
                                sock.getInputStream(), StandardCharsets.US_ASCII)).readLine();
                        if (status != null && status.startsWith("HTTP/")) {
                            lastV6Source = source.getHostAddress();
                            return "OK " + source.getHostAddress()
                                    + " -> " + host + " [" + address.getHostAddress() + "] " + status;
                        }
                    }
                } catch (Exception ex) {
                    AppLog.i("wifi http6 probe miss " + source.getHostAddress()
                            + " -> " + host + " [" + literal + "] -> " + ex.getMessage());
                }
            }
        }
        return "FAIL wifi http6 all sources";
    }

    private static List<InetAddress> wifiV6Sources(ConnectivityManager cm, Network wifi) {
        List<InetAddress> out = new ArrayList<>();
        if (cm == null || wifi == null) {
            return out;
        }
        LinkProperties lp = cm.getLinkProperties(wifi);
        if (lp == null) {
            return out;
        }
        Map<String, InetAddress> unique = new LinkedHashMap<>();
        String interfaceName = lp.getInterfaceName();
        if (interfaceName != null) {
            try {
                java.net.NetworkInterface networkInterface =
                        java.net.NetworkInterface.getByName(interfaceName);
                if (networkInterface != null) {
                    for (InetAddress address : java.util.Collections.list(
                            networkInterface.getInetAddresses())) {
                        if (address instanceof Inet6Address
                                && !address.isAnyLocalAddress()
                                && !address.isLoopbackAddress()
                                && !address.isLinkLocalAddress()) {
                            unique.put(address.getHostAddress(), address);
                        }
                    }
                }
            } catch (Exception ex) {
                AppLog.i("wifi interface source read miss -> " + ex.getMessage());
            }
        }
        for (android.net.LinkAddress linkAddress : lp.getLinkAddresses()) {
            InetAddress address = linkAddress.getAddress();
            if (address instanceof Inet6Address
                    && !address.isAnyLocalAddress()
                    && !address.isLoopbackAddress()
                    && !address.isLinkLocalAddress()) {
                unique.put(address.getHostAddress(), address);
            }
        }
        out.addAll(unique.values());
        return out;
    }

    public static Network campusWifiNetwork(Context ctx, String expectedSsid) {
        ConnectivityManager cm =
                (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        return findCampusWifiNetwork(ctx, cm, expectedSsid);
    }

    private static Network findCampusWifiNetwork(
            Context ctx, ConnectivityManager cm, String expectedSsid) {
        if (ctx == null || cm == null) {
            return null;
        }
        String expected = normalizeSsid(expectedSsid);
        Network active = cm.getActiveNetwork();
        if (isCampusWifiNetwork(ctx, cm, active, expected, true)) {
            return active;
        }
        Network fallback = null;
        for (Network network : cm.getAllNetworks()) {
            if (!isWifiNetwork(cm, network)) {
                continue;
            }
            if (!isCampusWifiNetwork(ctx, cm, network, expected, false)) {
                continue;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            if (caps != null
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                return network;
            }
            if (fallback == null) {
                fallback = network;
            }
        }
        return fallback;
    }

    private static boolean isCampusWifiNetwork(
            Context ctx, ConnectivityManager cm, Network network,
            String expectedSsid, boolean active) {
        if (!isWifiNetwork(cm, network)) {
            return false;
        }
        String ssid = wifiSsid(ctx, cm, network);
        if (!ssid.isEmpty()) {
            return isUstbSsid(ssid);
        }
        // Some Android builds redact SSID for non-active networks. The module
        // status is only used as a fallback for the currently active Wi-Fi.
        return active && isUstbSsid(expectedSsid);
    }

    private static boolean isWifiNetwork(ConnectivityManager cm, Network network) {
        if (cm == null || network == null) {
            return false;
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }

    private static String wifiSsid(Context ctx, ConnectivityManager cm, Network network) {
        if (cm == null || network == null) {
            return "";
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        if (caps != null && Build.VERSION.SDK_INT >= 29) {
            try {
                Object transport = caps.getTransportInfo();
                if (transport instanceof WifiInfo) {
                    String ssid = normalizeSsid(((WifiInfo) transport).getSSID());
                    if (!ssid.isEmpty()) {
                        return ssid;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (ctx != null && network.equals(cm.getActiveNetwork())) {
            try {
                WifiManager wm =
                        (WifiManager) ctx.getApplicationContext()
                                .getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    return normalizeSsid(wm.getConnectionInfo().getSSID());
                }
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    private static String normalizeSsid(String ssid) {
        if (ssid == null) {
            return "";
        }
        String value = ssid.trim();
        if (value.length() >= 2
                && value.charAt(0) == '"'
                && value.charAt(value.length() - 1) == '"') {
            value = value.substring(1, value.length() - 1);
        }
        if (value.isEmpty()
                || "-".equals(value)
                || "<unknown ssid>".equalsIgnoreCase(value)
                || "0x".equalsIgnoreCase(value)) {
            return "";
        }
        return value;
    }

    private static boolean isUstbSsid(String ssid) {
        String value = normalizeSsid(ssid);
        return !value.isEmpty()
                && value.toUpperCase(Locale.US).startsWith("USTB");
    }

    /** Distinguish a validated Wi-Fi network from an associated captive portal/login wall. */
    public static int wifiAuthState(Context ctx, String expectedSsid) {
        ConnectivityManager cm =
                (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return WIFI_AUTH_UNKNOWN;
        }
        Network wifi = findCampusWifiNetwork(ctx, cm, expectedSsid);
        return wifiNetworkAuthState(cm, wifi);
    }

    private static int wifiNetworkAuthState(ConnectivityManager cm, Network network) {
        if (cm == null || network == null) {
            return WIFI_AUTH_UNKNOWN;
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return WIFI_AUTH_UNKNOWN;
        }
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return WIFI_AUTH_UNVALIDATED;
        }
        // Android's captive-portal capability can lag behind a successful
        // Dr.COM login. Treat it as unknown and let the portal probe decide.
        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
                || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            return WIFI_AUTH_UNKNOWN;
        }
        return WIFI_AUTH_VALIDATED;
    }

    /**
     * Probe the actual captive portal path with fixed IPv4 literals.
     * DNS is often unavailable before portal authentication, and a raw socket bound to
     * Wi-Fi also avoids the active WARP default route while the tunnel is running.
     */
    public static int probeCampusAuth(Context ctx, String expectedSsid) {
        ConnectivityManager cm =
                (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network wifi = findCampusWifiNetwork(ctx, cm, expectedSsid);
        if (wifi == null) {
            return WIFI_AUTH_UNKNOWN;
        }
        CampusAuthTarget[] targets = {
                new CampusAuthTarget(
                        "202.204.48.66", "202.204.48.66", "/"),
                new CampusAuthTarget(
                        "www.msftconnecttest.com", "202.204.60.15", "/connecttest.txt"),
                new CampusAuthTarget(
                        "www.msftconnecttest.com", "202.204.60.14", "/connecttest.txt"),
                new CampusAuthTarget(
                        "connect.rom.miui.com", "123.125.102.75", "/generate_204"),
                new CampusAuthTarget(
                        "connect.rom.miui.com", "111.206.191.161", "/generate_204")
        };
        for (CampusAuthTarget target : targets) {
            try {
                String response = rawHttpGet(
                        wifi, target.host, target.address, target.path);
                int code = parseHttpStatus(response);
                String location = findHttpHeader(response, "Location");
                String body = httpBody(response);
                if (isCampusLoggedIn(body)) {
                    AppLog.i("campus auth probe -> validated portal session");
                    return WIFI_AUTH_VALIDATED;
                }
                if (isCampusLogin(location) || isCampusLogin(body)) {
                    AppLog.i("campus auth probe -> unvalidated portal " + target.host);
                    return WIFI_AUTH_UNVALIDATED;
                }
                // These well-known connectivity endpoints must not redirect when online.
                if (code >= 300 && code < 400) {
                    AppLog.i("campus auth probe -> unvalidated redirect " + code
                            + " " + target.host);
                    return WIFI_AUTH_UNVALIDATED;
                }
                if (code == 204 || (code == 200 && isExpectedConnectivityBody(body))) {
                    AppLog.i("campus auth probe -> validated " + code + " " + target.host);
                    return WIFI_AUTH_VALIDATED;
                }
                AppLog.i("campus auth probe inconclusive " + code + " " + target.host);
            } catch (Exception ex) {
                AppLog.i("campus auth probe miss " + target.host
                        + " [" + target.address + "] -> " + ex.getMessage());
            }
        }
        return WIFI_AUTH_UNKNOWN;
    }

    private static final class CampusAuthTarget {
        final String host;
        final String address;
        final String path;

        CampusAuthTarget(String host, String address, String path) {
            this.host = host;
            this.address = address;
            this.path = path;
        }
    }

    private static String rawHttpGet(
            Network wifi, String host, String literal, String path) throws Exception {
        InetAddress address = InetAddress.getByName(literal);
        if (!(address instanceof Inet4Address)
                || address.isAnyLocalAddress()
                || address.isLoopbackAddress()) {
            throw new IllegalArgumentException("invalid IPv4 probe address");
        }
        try (Socket sock = new Socket()) {
            wifi.bindSocket(sock);
            sock.connect(new InetSocketAddress(address, 80), 2500);
            sock.setSoTimeout(2500);
            String request = "GET " + path + " HTTP/1.0\r\n"
                    + "Host: " + host + "\r\n"
                    + "User-Agent: USTB-V6/" + BuildInfo.VERSION + "\r\n"
                    + "Cache-Control: no-cache\r\n"
                    + "Connection: close\r\n\r\n";
            sock.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            sock.getOutputStream().flush();

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int expectedLength = -1;
            while (out.size() < 8192) {
                int read;
                try {
                    read = sock.getInputStream().read(buffer);
                } catch (SocketTimeoutException ex) {
                    // Some Dr.COM servers keep the socket open after Content-Length bytes.
                    if (out.size() > 0) {
                        break;
                    }
                    throw ex;
                }
                if (read < 0) {
                    break;
                }
                int keep = Math.min(read, 8192 - out.size());
                out.write(buffer, 0, keep);
                if (expectedLength < 0) {
                    expectedLength = completeHttpResponseLength(out.toByteArray());
                }
                if (expectedLength > 0 && out.size() >= expectedLength) {
                    break;
                }
            }
            return new String(out.toByteArray(), StandardCharsets.ISO_8859_1);
        }
    }

    /**
     * Return the complete response length when headers are present and Content-Length is
     * usable. Dr.COM returns HTTP content without closing the socket, so waiting for EOF
     * can discard an otherwise valid portal-status page.
     */
    private static int completeHttpResponseLength(byte[] data) {
        if (data == null || data.length == 0) {
            return -1;
        }
        String text = new String(data, StandardCharsets.ISO_8859_1);
        int headerEnd = text.indexOf("\r\n\r\n");
        int bodyStart = headerEnd + 4;
        if (headerEnd < 0) {
            headerEnd = text.indexOf("\n\n");
            bodyStart = headerEnd + 2;
        }
        if (headerEnd < 0) {
            return -1;
        }
        Matcher matcher = Pattern.compile(
                "(?im)^Content-Length:\\s*(\\d+)\\s*$").matcher(text.substring(0, headerEnd));
        if (!matcher.find()) {
            return -1;
        }
        try {
            long bodyLength = Long.parseLong(matcher.group(1));
            long total = bodyStart + bodyLength;
            return total > Integer.MAX_VALUE ? -1 : (int) total;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static int parseHttpStatus(String response) {
        if (response == null) {
            return -1;
        }
        Matcher matcher = Pattern.compile("(?m)^HTTP/\\S+\\s+(\\d{3})").matcher(response);
        if (!matcher.find()) {
            return -1;
        }
        try {
            return Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static String findHttpHeader(String response, String name) {
        if (response == null) {
            return null;
        }
        Matcher matcher = Pattern.compile(
                "(?im)^" + Pattern.quote(name) + ":\\s*([^\\r\\n]+)").matcher(response);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    private static String httpBody(String response) {
        if (response == null) {
            return "";
        }
        int split = response.indexOf("\r\n\r\n");
        if (split < 0) {
            split = response.indexOf("\n\n");
            return split < 0 ? "" : response.substring(split + 2);
        }
        return response.substring(split + 4);
    }

    private static boolean isCampusLogin(String value) {
        if (value == null) {
            return false;
        }
        String text = value.toLowerCase(Locale.US);
        return text.contains("202.204.48.66")
                || text.contains("a79.htm")
                || text.contains("/eportal")
                || text.contains("wlanuserip=")
                || text.contains("dr.comwebloginid_0.htm");
    }

    private static boolean isCampusLoggedIn(String body) {
        if (body == null) {
            return false;
        }
        String text = body.toLowerCase(Locale.US);
        return text.contains("dr.comwebloginid_1.htm");
    }

    private static boolean isExpectedConnectivityBody(String body) {
        if (body == null) {
            return false;
        }
        String text = body.trim().toLowerCase(Locale.US);
        return text.contains("microsoft connect test") || text.contains("success");
    }

    /**
     * 通过实际 HTTPS trace 测 Cloudflare/WARP 路径。
     * 这对应用户流量会走的路径，比 ICMP ping 更能说明出口和可用性。
     */
    public static CloudflareProbeResult probeCloudflareLatency() {
        final int attempts = 3;
        CloudflareProbeResult result = new CloudflareProbeResult();
        result.attempts = attempts;
        long totalMs = 0L;
        for (int i = 0; i < attempts; i++) {
            HttpURLConnection conn = null;
            try {
                long started = System.nanoTime();
                conn = (HttpURLConnection) new java.net.URL(
                        "https://1.1.1.1/cdn-cgi/trace").openConnection();
                conn.setConnectTimeout(3000);
                conn.setReadTimeout(3000);
                conn.setUseCaches(false);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("Accept", "text/plain");
                conn.setRequestProperty("Cache-Control", "no-cache");
                conn.setRequestProperty("Connection", "close");
                conn.setRequestProperty("User-Agent", "USTB-V6/" + BuildInfo.VERSION);

                int code = conn.getResponseCode();
                if (code != 200) {
                    throw new IllegalStateException("HTTP " + code);
                }
                StringBuilder body = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        body.append(line).append('\n');
                    }
                }
                long elapsedMs = Math.max(1L, (System.nanoTime() - started) / 1_000_000L);
                String text = body.toString();
                Matcher warpMatcher = Pattern.compile("(?m)^warp=(\\S+)\\s*$").matcher(text);
                Matcher coloMatcher = Pattern.compile("(?m)^colo=(\\S+)\\s*$").matcher(text);
                String warp = warpMatcher.find()
                        ? warpMatcher.group(1).trim().toLowerCase(Locale.US) : "";
                if (coloMatcher.find()) {
                    result.colo = coloMatcher.group(1).trim().toUpperCase(Locale.US);
                }
                result.successes++;
                if ("on".equals(warp)) {
                    result.warpSuccesses++;
                }
                totalMs += elapsedMs;
            } catch (Exception ex) {
                result.lastError = ex.getClass().getSimpleName()
                        + (ex.getMessage() == null ? "" : ": " + ex.getMessage());
                AppLog.i("cloudflare probe miss " + (i + 1) + " -> " + result.lastError);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
            if (i + 1 < attempts) {
                try {
                    Thread.sleep(180L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (result.successes > 0) {
            result.averageMs = Math.round((double) totalMs / result.successes);
        }
        return result;
    }

    public static String fetchCampusFlow() {
        String url = "http://202.204.48.66:801/eportal/portal/visitor/loadUserFlow?t=" + System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new java.net.URL(url).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("User-Agent", "USTB-V6/" + BuildInfo.VERSION);
            int code = conn.getResponseCode();
            if (code != 200) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line);
                }
            }
            String body = sb.toString().trim();
            Matcher m = Pattern.compile("jsonpReturn\\((.*)\\)\\s*;?").matcher(body);
            if (m.find()) {
                body = m.group(1);
            }
            return body;
        } catch (Exception ex) {
            AppLog.e("campus flow fetch failed: " + ex.getMessage());
            return "";
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** 开机累计用双单位整数显示：1 KB 200 B / 1 MB 300 KB / 1 GB 400 MB。 */
    public static String fmtBytesCompact(long b) {
        if (b <= 0) {
            return "0 B";
        }
        final long KB = 1024L;
        final long MB = KB * 1024L;
        final long GB = MB * 1024L;
        final long TB = GB * 1024L;
        long base = 1L;
        long next = KB;
        String unit = "B";
        String nextUnit = "";
        if (b >= TB) {
            base = TB; next = GB; unit = "TB"; nextUnit = "GB";
        } else if (b >= GB) {
            base = GB; next = MB; unit = "GB"; nextUnit = "MB";
        } else if (b >= MB) {
            base = MB; next = KB; unit = "MB"; nextUnit = "KB";
        } else if (b >= KB) {
            base = KB; next = 1L; unit = "KB"; nextUnit = "B";
        }
        long main = b / base;
        long rest = b % base;
        if (rest == 0 || nextUnit.isEmpty()) {
            return main + " " + unit;
        }
        long sub = rest / next;
        if (sub <= 0) {
            return main + " " + unit;
        }
        return main + " " + unit + " " + sub + " " + nextUnit;
    }

    /** 按一列中最长位数排版累计值，减少空格、避免换行。 */
    public static String[] fmtBytesCompactColumn(long... values) {
        final long KB = 1024L;
        final long MB = KB * 1024L;
        final long GB = MB * 1024L;
        final long TB = GB * 1024L;
        long[] sizes = {1L, KB, MB, GB, TB};
        String[] names = {"B", "KB", "MB", "GB", "TB"};
        int n = values.length;
        int[] idxs = new int[n];
        long[] mains = new long[n];
        long[] subs = new long[n];
        boolean[] hasSub = new boolean[n];
        int maxMain = 1;
        int maxSub = 1;
        for (int i = 0; i < n; i++) {
            long b = values[i] <= 0 ? 0L : values[i];
            if (b == 0L) {
                idxs[i] = 0;
                mains[i] = 0;
                subs[i] = 0;
                hasSub[i] = false;
                continue;
            }
            int idx = names.length - 1;
            while (idx > 0 && b < sizes[idx]) {
                idx--;
            }
            idxs[i] = idx;
            mains[i] = b / sizes[idx];
            subs[i] = (b % sizes[idx]) / (idx > 0 ? sizes[idx - 1] : 1L);
            hasSub[i] = idx > 0 && (b % sizes[idx]) != 0;
            int ml = String.valueOf(mains[i]).length();
            if (ml > maxMain) maxMain = ml;
            if (hasSub[i]) {
                int sl = String.valueOf(subs[i]).length();
                if (sl > maxSub) maxSub = sl;
            }
        }
        String[] out = new String[n];
        for (int i = 0; i < n; i++) {
            String mainNum = padLeft(String.valueOf(mains[i]), maxMain);
            String mainUnit = names[idxs[i]];
            if (mainUnit.length() == 1) {
                mainUnit = " " + mainUnit;
            }
            String head = mainNum + mainUnit;
            if (!hasSub[i]) {
                out[i] = head;
                continue;
            }
            String subNum = padLeft(String.valueOf(subs[i]), maxSub);
            String subUnit = names[idxs[i] - 1];
            if (subUnit.length() == 1) {
                subUnit = " " + subUnit;
            }
            out[i] = head + " " + subNum + subUnit;
        }
        return out;
    }

    private static String padLeft(String s, int width) {
        StringBuilder sb = new StringBuilder();
        for (int i = s.length(); i < width; i++) {
            sb.append(' ');
        }
        return sb.append(s).toString();
    }

    public static String fmtSpeed(long bps) {
        if (bps <= 0) {
            return "0.0 B/s";
        }
        double v = bps;
        String[] units = {"B/s", "KB/s", "MB/s", "GB/s"};
        int i = 0;
        while (v >= 1024 && i < units.length - 1) {
            v /= 1024;
            i++;
        }
        return String.format(Locale.US, "%.1f %s", v, units[i]);
    }

    public static String fmtMB(String mbText) {
        try {
            double v = Double.parseDouble(mbText);
            if (v >= 1024) {
                return String.format(Locale.US, "%.2f GB", v / 1024.0);
            }
            return String.format(Locale.US, "%.2f MB", v);
        } catch (Exception ex) {
            return mbText;
        }
    }

}
