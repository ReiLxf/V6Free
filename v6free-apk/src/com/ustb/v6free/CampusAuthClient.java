package com.ustb.v6free;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Dr.COM ePortal login client bound to the campus Wi-Fi network. */
public final class CampusAuthClient {

    private static final String PORTAL_HOST = "202.204.48.66";
    private static final String PORTAL_API =
            "http://" + PORTAL_HOST + ":801/eportal/portal/";
    private static final String LOGIN_URL =
            PORTAL_API + "login";
    private static final String JS_VERSION = "4.1";

    public static final class Result {
        public final boolean success;
        public final String message;

        Result(boolean success, String message) {
            this.success = success;
            this.message = message;
        }
    }

    private CampusAuthClient() {}

    public static Result login(Context ctx, String username, String password) {
        String user = username == null ? "" : username.trim();
        String pass = password == null ? "" : password;
        if (user.isEmpty()) {
            return new Result(false, "账号不能为空");
        }
        if (pass.isEmpty()) {
            return new Result(false, "密码不能为空");
        }

        HttpURLConnection conn = null;
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network wifi = NetworkProbe.campusWifiNetwork(ctx, lastStatusSsid(ctx));
            if (wifi == null) {
                return new Result(false, "当前不是 USTB 校园 Wi-Fi");
            }
            LinkProperties lp = cm.getLinkProperties(wifi);
            String ipv4 = firstAddress(lp, false);
            String ipv6 = firstAddress(lp, true);
            if (ipv4.isEmpty()) {
                return new Result(false, "未能获取校园 Wi-Fi 的 IPv4 地址");
            }
            String mac = firstMac(lp);

            // The legacy endpoint can report success without creating a portal session.
            if (checkStatus(wifi, ipv4, mac)) {
                return new Result(true, "已在线");
            }

            PortalContext portal = probePortalContext(wifi);

            Map<String, String> params = new LinkedHashMap<>();
            params.put("callback", "dr1");
            params.put("login_method", "1");
            params.put("user_account", normalizeAccount(user));
            params.put("user_password", pass);
            params.put("wlan_user_ip", ipv4);
            params.put("wlan_user_ipv6", ipv6);
            params.put("wlan_user_mac", mac);
            params.put("wlan_ac_ip", portal.acIp);
            params.put("wlan_ac_name", portal.acName);
            params.put("jsVersion", JS_VERSION);
            params.put("lang", "zh");
            params.put("v", String.valueOf(System.currentTimeMillis()));
            params.put("terminal_type", "2");

            URL url = new URL(LOGIN_URL + "?" + encode(params));
            conn = (HttpURLConnection) wifi.openConnection(url);
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("Referer",
                    "http://" + PORTAL_HOST + "/a79.htm");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 USTB-V6/" + BuildInfo.VERSION);

            int code = conn.getResponseCode();
            InputStream stream = code >= 200 && code < 400
                    ? conn.getInputStream() : conn.getErrorStream();
            String body = readAll(stream);
            if (code < 200 || code >= 300) {
                if (code == 503) {
                    return new Result(false, "认证服务繁忙，请稍后重试");
                }
                return new Result(false, "认证服务返回 HTTP " + code);
            }
            Result submitted = parseResult(body);
            long verifyDeadline = System.nanoTime() + 12_000_000_000L;
            while (System.nanoTime() < verifyDeadline) {
                if (checkStatus(wifi, ipv4, mac)) {
                    return new Result(true,
                            submitted.message.isEmpty() ? "认证成功" : submitted.message);
                }
                try {
                    Thread.sleep(900L);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (submitted.success) {
                return new Result(false, "认证已提交，但门户未上线");
            }
            return submitted;
        } catch (Exception ex) {
            return new Result(false, "认证请求失败，请检查校园 Wi-Fi 后重试");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static boolean checkStatus(Network wifi, String ipv4, String mac) {
        HttpURLConnection conn = null;
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("callback", "dr2");
            params.put("user_account", "drcom");
            params.put("user_password", "123");
            params.put("wlan_user_mac", mac);
            params.put("wlan_user_ip", ipv4);
            params.put("curr_user_ip", ipv4);
            params.put("jsVersion", JS_VERSION);
            params.put("v", String.valueOf(System.currentTimeMillis()));
            conn = (HttpURLConnection) wifi.openConnection(
                    new URL(PORTAL_API + "online_list?" + encode(params)));
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(3500);
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 USTB-V6/" + BuildInfo.VERSION);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                return false;
            }
            return parseResultSuccess(readAll(conn.getInputStream()));
        } catch (Exception ex) {
            return false;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static PortalContext probePortalContext(Network wifi) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) wifi.openConnection(
                    new URL("http://www.baidu.com/"));
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(3000);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 USTB-V6/" + BuildInfo.VERSION);
            conn.getResponseCode();
            String location = conn.getHeaderField("Location");
            String acIp = queryParam(location, "wlanacip");
            if (acIp.isEmpty()) {
                acIp = queryParam(location, "nasip");
            }
            String acName = queryParam(location, "wlanacname");
            if (acName.isEmpty()) {
                acName = queryParam(location, "sysname");
            }
            return new PortalContext(acIp, acName);
        } catch (Exception ex) {
            return new PortalContext("", "");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static final class PortalContext {
        final String acIp;
        final String acName;

        PortalContext(String acIp, String acName) {
            this.acIp = acIp;
            this.acName = acName;
        }
    }

    private static Result parseResult(String body) throws Exception {
        if (body == null) {
            return new Result(false, "认证服务返回为空");
        }
        String text = body.trim();
        int left = text.indexOf('(');
        int right = text.lastIndexOf(')');
        if (left >= 0 && right > left) {
            text = text.substring(left + 1, right);
        }
        JSONObject json = new JSONObject(text);
        Object rawResult = json.opt("result");
        boolean success = (rawResult instanceof Number
                && ((Number) rawResult).intValue() == 1)
                || "ok".equalsIgnoreCase(String.valueOf(rawResult));
        String message = json.optString("msg", "");
        if (success) {
            return new Result(true, message.isEmpty() ? "认证成功" : message);
        }
        if (message.isEmpty()) {
            int retCode = json.optInt("ret_code", -1);
            if (retCode == 8) {
                message = "认证服务器超时，请稍后重试";
            } else {
                message = "认证失败";
            }
        }
        return new Result(false, message);
    }

    private static boolean parseResultSuccess(String body) {
        if (body == null) {
            return false;
        }
        String text = body.trim();
        int left = text.indexOf('(');
        int right = text.lastIndexOf(')');
        if (left >= 0 && right > left) {
            text = text.substring(left + 1, right);
        }
        try {
            JSONObject json = new JSONObject(text);
            Object rawResult = json.opt("result");
            return (rawResult instanceof Number
                    && ((Number) rawResult).intValue() == 1)
                    || "ok".equalsIgnoreCase(String.valueOf(rawResult));
        } catch (Exception ex) {
            return false;
        }
    }

    private static String normalizeAccount(String username) {
        String account = username.trim();
        if (account.startsWith(",1,") || account.startsWith(",0,")) {
            account = account.substring(3);
        }
        return account;
    }

    private static String encode(Map<String, String> params) throws Exception {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (out.length() > 0) {
                out.append('&');
            }
            out.append(URLEncoder.encode(entry.getKey(), "UTF-8"));
            out.append('=');
            out.append(URLEncoder.encode(entry.getValue(), "UTF-8"));
        }
        return out.toString();
    }

    private static String readAll(InputStream stream) throws Exception {
        if (stream == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                out.append(line);
            }
        }
        return out.toString();
    }

    private static String lastStatusSsid(Context ctx) {
        JSONObject status = ModuleBridge.readStatus(ctx);
        return status == null ? "" : status.optString("ssid", "");
    }

    private static String firstAddress(LinkProperties lp, boolean ipv6) {
        if (lp == null) {
            return "";
        }
        for (LinkAddress linkAddress : lp.getLinkAddresses()) {
            InetAddress address = linkAddress.getAddress();
            if (ipv6 && address instanceof Inet6Address
                    && !address.isAnyLocalAddress()
                    && !address.isLinkLocalAddress()) {
                return address.getHostAddress();
            }
            if (!ipv6 && address instanceof Inet4Address
                    && !address.isAnyLocalAddress()
                    && !address.isLoopbackAddress()) {
                return address.getHostAddress();
            }
        }
        return "";
    }

    private static String firstMac(LinkProperties lp) {
        if (lp != null) {
            for (LinkAddress linkAddress : lp.getLinkAddresses()) {
                InetAddress address = linkAddress.getAddress();
                if (!(address instanceof Inet6Address)
                        || address.isAnyLocalAddress()
                        || address.isLinkLocalAddress()) {
                    continue;
                }
                String eui = eui64Mac(address.getHostAddress());
                if (!eui.isEmpty()) {
                    return eui;
                }
            }
        }
        if (lp != null) {
            try {
                NetworkInterface networkInterface =
                        NetworkInterface.getByName(lp.getInterfaceName());
                if (networkInterface != null) {
                    byte[] hardware = networkInterface.getHardwareAddress();
                    if (isUsableMac(hardware)) {
                        return bytesToMac(hardware);
                    }
                }
            } catch (Exception ignored) {
                // Android may hide the Wi-Fi MAC from unprivileged apps.
            }
        }
        return "";
    }

    private static String eui64Mac(String ipv6) {
        if (ipv6 == null || ipv6.isEmpty()) {
            return "";
        }
        String value = ipv6;
        int zone = value.indexOf('%');
        if (zone >= 0) {
            value = value.substring(0, zone);
        }
        try {
            byte[] address = InetAddress.getByName(value).getAddress();
            if (address.length != 16
                    || (address[11] & 0xFF) != 0xFF
                    || (address[12] & 0xFF) != 0xFE) {
                return "";
            }
            return bytesToMac(new byte[]{
                    (byte) (address[8] ^ 0x02),
                    address[9],
                    address[10],
                    address[13],
                    address[14],
                    address[15]
            });
        } catch (Exception ex) {
            return "";
        }
    }

    private static String bytesToMac(byte[] value) {
        StringBuilder out = new StringBuilder(12);
        for (byte b : value) {
            String hex = Integer.toHexString(b & 0xFF);
            if (hex.length() == 1) {
                out.append('0');
            }
            out.append(hex);
        }
        return out.toString();
    }

    private static boolean isUsableMac(byte[] value) {
        if (value == null || value.length != 6) {
            return false;
        }
        boolean nonZero = false;
        for (byte b : value) {
            nonZero |= b != 0;
        }
        if (!nonZero) {
            return false;
        }
        return (value[0] & 0xFF) != 0x02
                || (value[1] & 0xFF) != 0
                || (value[2] & 0xFF) != 0
                || (value[3] & 0xFF) != 0
                || (value[4] & 0xFF) != 0
                || (value[5] & 0xFF) != 0;
    }

    private static String queryParam(String url, String name) {
        if (url == null || url.isEmpty()) {
            return "";
        }
        int question = url.indexOf('?');
        if (question < 0 || question + 1 >= url.length()) {
            return "";
        }
        String query = url.substring(question + 1);
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = equals < 0 ? pair : pair.substring(0, equals);
            if (!name.equalsIgnoreCase(key)) {
                continue;
            }
            String value = equals < 0 ? "" : pair.substring(equals + 1);
            try {
                return URLDecoder.decode(value, "UTF-8");
            } catch (Exception ex) {
                return value;
            }
        }
        return "";
    }

}
