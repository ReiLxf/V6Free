package com.ustb.v6free;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Cloudflare WARP MASQUE registration + sing-box-lx config, ported from LxBox.
 *
 * Registration mirrors LxBox WarpClient.registerMasque():
 *   1. POST  /v0a2158/reg            with a dummy WireGuard key -> {id, token}
 *   2. PATCH /v0a2158/reg/{id}       (Bearer token) with a P-256 ECDSA public key,
 *      key_type=secp256r1, tunnel_type=masque -> interface addresses + server pubkey.
 *
 * The EC private key never leaves the device. On failure we fall back to a proven
 * embedded account so the tunnel still works even if Cloudflare blocks registration.
 */
public final class WarpMasque {

    private static final String BASE_HOST = "api.cloudflareclient.com";
    private static final String VERSION = "v0a2158";
    private static final String USER_AGENT = "okhttp/3.12.1";
    private static final String CF_VER = "a-7.21-0721";
    private static final String[] CAMPUS_IP_FALLBACK_HOSTS = {
            "byyt.ustb.edu.cn",
            "e.ustb.edu.cn"
    };
    private static final String[] DEFAULT_CAMPUS_DNS_SERVERS = {
            "202.204.52.89",
            "202.204.52.94"
    };

    /** SO_MARK used by the direct outbound so geoip/geosite traffic leaves via the
     *  physical uplink instead of looping back into warp0. */
    public static final int DIRECT_MARK = 1791;

    // DER OIDs
    private static final byte[] OID_EC_PUBLIC_KEY = {
        (byte) 0x2a, (byte) 0x86, 0x48, (byte) 0xce, (byte) 0x3d, 0x02, 0x01
    };
    private static final byte[] OID_PRIME256V1 = {
        (byte) 0x2a, (byte) 0x86, 0x48, (byte) 0xce, (byte) 0x3d, 0x03, 0x01, 0x07
    };

    private WarpMasque() {}

    /** A single MASQUE WARP account plus what sing-box-lx needs to dial it. */
    public static final class Account {
        public String privateKey;   // base64 SEC1 ECPrivateKey DER (ours)
        public String serverPubKey; // base64 PKIX DER (Cloudflare server pin)
        public String clientV4;     // 172.16.0.2
        public String clientV6;     // 2606:4700:...
        public String server;       // data-plane endpoint (IPv6 preferred)
        public int port;            // usually 443
        public String deviceId;
        public String token;
    }

    public static final int CHECK_VALID = 0;
    public static final int CHECK_INVALID = 1;
    public static final int CHECK_UNKNOWN = 2;

    /**
     * Proven, working account (registered on this campus) used as a fallback when
     * on-device registration cannot complete. All fields are the inner-WARP / MASQUE values.
     */
    private static Account embeddedFallback() {
        Account a = new Account();
        a.privateKey = "MHcCAQEEIMePohtHbZH09Xwz34xCBLafYhmGtzNqdJp+WPwdTxCeoAoGCCqGSM49AwEHoUQDQgAEk9En08Tnanj+FG57V/YWEy0vz8Xdg9yogg3nGmnwa1WNCnHHewYyzP+Ra33ZV50+HfE4GLAWY1SBPEQjWE12UA==";
        a.serverPubKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEIaU7MToJm9NKp8YfGxR6r+/h4mcG7SxI8tsW8OR1A5tv/zCzVbCRRh2t87/kxnP6lAy0lkr7qYwu+ox+k3dr6w==";
        a.clientV4 = "172.16.0.2";
        a.clientV6 = "2606:4700:110:88e7:3b90:672:120:a0b2";
        a.server = "2606:4700:103::2";
        a.port = 443;
        a.deviceId = "9e4a687d-3880-4c5a-a4d7-a8c69b54a5e2";
        a.token = "0d3cf218-90c6-459c-9ad2-ba04c5891430";
        return a;
    }

    // ── EC P-256 keygen + DER ─────────────────────────────────────────────
    public static String[] generateKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = kpg.generateKeyPair();
        ECPrivateKey priv = (ECPrivateKey) kp.getPrivate();
        ECPublicKey pub = (ECPublicKey) kp.getPublic();
        byte[] d = toFixed(priv.getS(), 32);
        byte[] x = toFixed(pub.getW().getAffineX(), 32);
        byte[] y = toFixed(pub.getW().getAffineY(), 32);
        String privB64 = Base64.getEncoder().encodeToString(encodeSec1Private(d, x, y));
        String pubB64 = Base64.getEncoder().encodeToString(encodePkixPublic(x, y));
        return new String[]{privB64, pubB64};
    }

    private static byte[] toFixed(BigInteger v, int len) {
        byte[] out = new byte[len];
        byte[] raw = v.toByteArray();
        if (raw.length > len) {
            System.arraycopy(raw, raw.length - len, out, 0, len);
        } else {
            System.arraycopy(raw, 0, out, len - raw.length, raw.length);
        }
        return out;
    }

    private static byte[] concat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] out = new byte[n];
        int off = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, off, p.length);
            off += p.length;
        }
        return out;
    }

    private static byte[] derLen(int len) {
        if (len < 0x80) return new byte[]{(byte) len};
        if (len < 0x100) return new byte[]{(byte) 0x81, (byte) len};
        return new byte[]{(byte) 0x82, (byte) (len >> 8), (byte) len};
    }

    private static byte[] seq(byte[] body) {
        return concat(new byte[]{0x30}, derLen(body.length), body);
    }

    private static byte[] explicit(int tag, byte[] body) {
        return concat(new byte[]{(byte) tag}, derLen(body.length), body);
    }

    private static byte[] oid(byte[] id) {
        return concat(new byte[]{0x06}, derLen(id.length), id);
    }

    private static byte[] integer(BigInteger v) {
        byte[] b = v.toByteArray();
        return concat(new byte[]{0x02}, derLen(b.length), b);
    }

    private static byte[] octetString(byte[] data) {
        return concat(new byte[]{0x04}, derLen(data.length), data);
    }

    private static byte[] bitString(byte[] data) {
        byte[] z = new byte[data.length + 1];
        System.arraycopy(data, 0, z, 1, data.length);
        return concat(new byte[]{0x03}, derLen(z.length), z);
    }

    private static byte[] point(byte[] x, byte[] y) {
        return concat(new byte[]{0x04}, x, y);
    }

    private static byte[] encodeSec1Private(byte[] d, byte[] x, byte[] y) {
        byte[] body = concat(
            integer(BigInteger.ONE),
            octetString(d),
            explicit(0xA0, oid(OID_PRIME256V1)),
            explicit(0xA1, bitString(point(x, y)))
        );
        return seq(body);
    }

    private static byte[] encodePkixPublic(byte[] x, byte[] y) {
        byte[] alg = seq(concat(oid(OID_EC_PUBLIC_KEY), oid(OID_PRIME256V1)));
        return seq(concat(alg, bitString(point(x, y))));
    }

    // ── Registration ──────────────────────────────────────────────────────
    /** Register a fresh MASQUE device; throws on network/API failure. */
    public static Account register(String nowIso8601) throws Exception {
        String[] keys = generateKeyPair();
        String privB64 = keys[0];
        String pubB64 = keys[1];

        // Step 1: POST /reg with a dummy WireGuard key (mimic Android client).
        String regBody = jsonEncode(
            "key", randomWgKeyB64(),
            "install_id", "",
            "fcm_token", "",
            "tos", nowIso8601,
            "model", "PC",
            "type", "Android",
            "locale", "en_US"
        );
        String regResp = rawHttp("POST", BASE_HOST, 443, "/" + VERSION + "/reg", regBody, null);
        int first = regResp.indexOf("\r\n\r\n");
        String regStatus = regResp.substring(0, regResp.indexOf("\r\n"));
        if (!regStatus.contains(" 200")) {
            throw new IllegalArgumentException("reg failed: " + regStatus);
        }
        org.json.JSONObject regJson = new org.json.JSONObject(dechunk(regResp.substring(first + 4)));
        String deviceId = regJson.optString("id", "");
        String token = regJson.optString("token", "");
        if (deviceId.isEmpty() || token.isEmpty()) {
            throw new IllegalArgumentException("reg missing id/token");
        }

        // Step 2: PATCH enroll with ECDSA key, type masque.
        String patchBody = jsonEncode(
            "key", pubB64,
            "key_type", "secp256r1",
            "tunnel_type", "masque"
        );
        String patchResp = rawHttp("PATCH", BASE_HOST, 443,
            "/" + VERSION + "/reg/" + deviceId, patchBody, token);
        int pfirst = patchResp.indexOf("\r\n\r\n");
        String patchStatus = patchResp.substring(0, patchResp.indexOf("\r\n"));
        if (!patchStatus.contains(" 200")) {
            throw new IllegalArgumentException("enroll failed: " + patchStatus);
        }
        org.json.JSONObject acct = new org.json.JSONObject(dechunk(patchResp.substring(pfirst + 4)));
        Account a = parseRegisteredAccount(acct, privB64, deviceId, token);
        AppLog.i("WARP MASQUE registered: v4=" + a.clientV4 + " v6=" + a.clientV6
                + " server=" + a.server + ":" + a.port);
        return a;
    }

    /**
     * Refresh account metadata and endpoint from Cloudflare without creating a new device.
     * VALID means the returned account is usable; INVALID means it must be re-registered.
     */
    public static int refreshAccount(Account current) {
        if (current == null || empty(current.deviceId) || empty(current.token)
                || empty(current.privateKey)) {
            return CHECK_UNKNOWN;
        }
        try {
            String resp = rawHttp("GET", BASE_HOST, 443,
                    "/" + VERSION + "/reg/" + current.deviceId, null, current.token);
            int first = resp.indexOf("\r\n\r\n");
            String status = resp.substring(0, resp.indexOf("\r\n"));
            int code = httpCode(status);
            if (code == 401 || code == 403 || code == 404) {
                AppLog.w("WARP account rejected by Cloudflare: " + code);
                return CHECK_INVALID;
            }
            if (code != 200 || first < 0) {
                AppLog.w("WARP account refresh inconclusive: " + status);
                return CHECK_UNKNOWN;
            }
            Account fresh = parseRegisteredAccount(
                    new org.json.JSONObject(dechunk(resp.substring(first + 4))),
                    current.privateKey, current.deviceId, current.token);
            if (empty(fresh.server) || fresh.server.indexOf(':') < 0) {
                AppLog.w("WARP account has no IPv6 endpoint after refresh");
                return CHECK_INVALID;
            }
            current.serverPubKey = fresh.serverPubKey;
            current.clientV4 = fresh.clientV4;
            current.clientV6 = fresh.clientV6;
            current.server = fresh.server;
            current.port = fresh.port;
            AppLog.i("WARP account refreshed: server=" + current.server + ":" + current.port);
            return CHECK_VALID;
        } catch (Throwable t) {
            AppLog.w("WARP account refresh failed: " + t.getMessage());
            return CHECK_UNKNOWN;
        }
    }

    private static Account parseRegisteredAccount(
            org.json.JSONObject acct, String privateKey, String deviceId, String token)
            throws Exception {
        org.json.JSONObject cfg = acct.getJSONObject("config");
        org.json.JSONObject iface = cfg.getJSONObject("interface");
        org.json.JSONObject addrs = iface.getJSONObject("addresses");
        String v4 = addrs.optString("v4", "");
        String v6 = addrs.optString("v6", "");
        if (v4.isEmpty() || v6.isEmpty()) {
            throw new IllegalArgumentException("incomplete interface addresses");
        }
        org.json.JSONArray peers = cfg.getJSONArray("peers");
        org.json.JSONObject peer = peers.getJSONObject(0);
        String serverPubPem = peer.optString("public_key", "");
        String serverPubDer = serverPubPem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replaceAll("\\s", "");
        org.json.JSONObject ep = peer.optJSONObject("endpoint");
        String server = "162.159.198.1";
        int port = 443;
        if (ep != null) {
            String v6ep = ep.optString("v6", "");
            if (v6ep.length() > 1) {
                String t = v6ep;
                if (t.startsWith("[")) t = t.substring(1);
                int ci = t.indexOf("]");
                if (ci >= 0) t = t.substring(0, ci);
                server = t;
            } else {
                String v4ep = ep.optString("v4", "");
                int ci = v4ep.lastIndexOf(':');
                server = ci > 0 ? v4ep.substring(0, ci) : v4ep;
            }
            if (port == 443 && ep.optJSONArray("ports") != null && ep.optJSONArray("ports").length() > 0) {
                port = ep.optJSONArray("ports").optInt(0, 443);
            }
        }
        if (serverPubDer.isEmpty()) {
            throw new IllegalArgumentException("missing server public_key");
        }

        Account a = new Account();
        a.privateKey = privateKey;
        a.serverPubKey = serverPubDer;
        a.clientV4 = v4;
        a.clientV6 = v6;
        a.server = server;
        a.port = port;
        a.deviceId = deviceId;
        a.token = token;
        return a;
    }

    private static int httpCode(String statusLine) {
        try {
            String[] parts = statusLine.trim().split("\\s+");
            return parts.length >= 2 ? Integer.parseInt(parts[1]) : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static boolean empty(String s) {
        return s == null || s.isEmpty();
    }

    /** Register, falling back to the embedded proven account on any failure. */
    public static Account registerOrFallback() {
        try {
            Account a = register(timeNowIso());
            // Keep a registered account only when its MASQUE endpoint is IPv6: the
            // whole point is that the campus uplink to Cloudflare stays on IPv6 so it
            // is not billed. A v4 endpoint would send control/data over billed v4.
            if (a.server != null && a.server.indexOf(':') >= 0) {
                return a;
            }
            AppLog.w("registered account has no IPv6 endpoint, using embedded v6 fallback");
        } catch (Throwable t) {
            AppLog.e("WARP MASQUE register failed, using embedded fallback", t);
        }
        return embeddedFallback();
    }

    // ── Config ────────────────────────────────────────────────────────────
    /**
     * Build the sing-box-lx TUN + MASQUE config as a JSON string.
     *
     * The tun uses {@code auto_route: false}: Android's per-network policy routing
     * makes sing-tun's auto route-add fail ("network is unreachable"), so the routes
     * are installed by the Magisk module's tun_setup() instead. {@code bind_interface} pins the
     * MASQUE control socket to the physical uplink so it never loops back into warp0.
     *
     * Domestic AAAA queries use AliDNS over campus IPv6 so real AAAA records are
     * visible and Chinese IPv6 destinations can go direct. Other domestic queries
     * use Cloudflare DNS through WARP so IPv4-only domains resolve to CDN endpoints
     * reachable from the Hong Kong exit instead of mainland origin addresses.
     * Known advertising and tracking domains are rejected after the campus and
     * user direct-domain exceptions, but before normal domestic DNS routing.
     * This keeps IPv4 traffic inside the IPv6 tunnel and avoids V4 billing.
     */
    public static String buildConfig(Account a, String uplink,
                                     DirectRulesStore.Rules directRules) {
        return buildConfig(a, uplink, directRules, Collections.<String>emptyList());
    }

    public static String buildConfig(Account a, String uplink,
                                     DirectRulesStore.Rules directRules,
                                     List<String> campusDnsServers) {
        String bind = (uplink == null || uplink.trim().isEmpty()) ? "wlan0" : uplink.trim();
        List<String> directDomains = directRules != null && directRules.enabled
                ? directRules.domains : Collections.<String>emptyList();
        List<String> campusDirectIps = resolveCampusDirectIps();
        List<String> dnsServers = normalizeCampusDnsServers(campusDnsServers);
        Collections.sort(campusDirectIps);
        StringBuilder o = new StringBuilder();
        o.append("{\n");
        o.append("  \"log\": {\"level\": \"warn\", \"timestamp\": true},\n");
        o.append("  \"dns\": {\n");
        o.append("    \"servers\": [\n");
        o.append("      {\"tag\": \"ali\", \"type\": \"udp\", \"server\": \"2400:3200::1\", \"detour\": \"direct\"},\n");
        for (int i = 0; i < dnsServers.size(); i++) {
            o.append("      {\"tag\": \"campus-").append(i + 1)
                    .append("\", \"type\": \"udp\", \"server\": \"")
                    .append(esc(dnsServers.get(i)))
                    .append("\", \"detour\": \"direct\"},\n");
        }
        o.append("      {\"tag\": \"campus\", \"type\": \"group\", \"servers\": ");
        List<String> campusDnsTags = new ArrayList<String>();
        for (int i = 0; i < dnsServers.size(); i++) {
            campusDnsTags.add("campus-" + (i + 1));
        }
        appendJsonStringArray(o, campusDnsTags);
        o.append("},\n");
        o.append("      {\"tag\": \"cf\", \"type\": \"udp\", \"server\": \"1.1.1.1\", \"detour\": \"warp-masque\"}\n");
        o.append("    ],\n");
        o.append("    \"rules\": [\n");
        o.append("      {\"domain_suffix\": [\"ustb.edu.cn\"], \"action\": \"route\", \"server\": \"campus\", \"timeout\": \"3s\"},\n");
        if (!directDomains.isEmpty()) {
            o.append("      {\"domain_suffix\": ");
            appendJsonStringArray(o, directDomains);
            o.append(", \"action\": \"route\", \"server\": \"ali\", \"timeout\": \"3s\"},\n");
        }
        // Keep the small, unambiguous WeChat/Tencent advertising subdomains
        // blocked even if an upstream rule snapshot changes.
        o.append("      {\"domain\": [\"ad.weixin.qq.com\", \"ads.weixin.qq.com\", \"adsview.qq.com\", \"adsclick.qq.com\", \"adservice.qq.com\"], \"action\": \"predefined\", \"rcode\": \"NXDOMAIN\"},\n");
        o.append("      {\"rule_set\": [\"geosite-ads\", \"adblockfilters\", \"anti-ad\"], \"action\": \"predefined\", \"rcode\": \"NXDOMAIN\"},\n");
        o.append("      {\"rule_set\": [\"geosite-cn\"], \"query_type\": [\"AAAA\"], \"action\": \"route\", \"server\": \"ali\", \"timeout\": \"3s\"},\n");
        o.append("      {\"rule_set\": [\"geosite-cn\"], \"action\": \"route\", \"server\": \"cf\", \"timeout\": \"3s\"}\n");
        o.append("    ],\n");
        o.append("    \"final\": \"cf\",\n");
        o.append("    \"strategy\": \"prefer_ipv6\"\n");
        o.append("  },\n");
        o.append("  \"inbounds\": [\n");
        o.append("    {\"type\": \"tun\", \"tag\": \"tun-in\", \"interface_name\": \"warp0\", \"mtu\": 1280,\n");
        o.append("     \"address\": [\"172.19.0.1/30\", \"fd00::1/64\"],\n");
        o.append("     \"auto_route\": false}\n");
        o.append("  ],\n");
        o.append("  \"outbounds\": [\n");
        o.append("    {\"type\": \"masque\", \"tag\": \"warp-masque\",\n");
        o.append("     \"server\": \"").append(a.server).append("\",\n");
        o.append("     \"server_port\": ").append(a.port).append(",\n");
        // Prefer QUIC/H3 so concurrent hotspot traffic does not head-of-line
        // block behind one TCP/H2 connection. Fall back to H2 when QUIC is cut.
        o.append("     \"profile\": \"cloudflare\", \"vhttp\": \"auto\",\n");
        o.append("     \"bind_interface\": \"").append(bind).append("\",\n");
        // Keep both HTTP and QUIC control sockets on the physical uplink even
        // if a stale policy rule would otherwise catch the endpoint interface.
        o.append("     \"routing_mark\": ").append(DIRECT_MARK).append(",\n");
        o.append("     \"private_key\": \"").append(a.privateKey).append("\",\n");
        o.append("     \"public_key\": \"").append(a.serverPubKey).append("\",\n");
        o.append("     \"ip\": \"").append(a.clientV4).append("/32\",\n");
        o.append("     \"ipv6\": \"").append(a.clientV6).append("/128\",\n");
        o.append("     \"tls\": {\"server_name\": \"www.cloudflare.com\"}, \"mtu\": 1280},\n");
        o.append("    {\"type\": \"direct\", \"tag\": \"direct\", \"bind_interface\": \"").append(bind)
          .append("\", \"routing_mark\": ").append(DIRECT_MARK).append("}\n");
        o.append("  ],\n");
        o.append("  \"route\": {\n");
        o.append("    \"rule_set\": [\n");
        o.append("      {\"type\": \"local\", \"tag\": \"geoip-cn\", \"format\": \"binary\", \"path\": \"/data/local/tmp/geoip-cn.srs\"},\n");
        o.append("      {\"type\": \"local\", \"tag\": \"geosite-cn\", \"format\": \"binary\", \"path\": \"/data/local/tmp/geosite-cn.srs\"},\n");
        o.append("      {\"type\": \"local\", \"tag\": \"geosite-ads\", \"format\": \"binary\", \"path\": \"/data/local/tmp/geosite-category-ads-all.srs\"},\n");
        o.append("      {\"type\": \"local\", \"tag\": \"adblockfilters\", \"format\": \"binary\", \"path\": \"/data/local/tmp/adblockfilters.srs\"},\n");
        o.append("      {\"type\": \"local\", \"tag\": \"anti-ad\", \"format\": \"binary\", \"path\": \"/data/local/tmp/anti-ad.srs\"}\n");
        o.append("    ],\n");
        o.append("    \"rules\": [\n");
        o.append("      {\"action\": \"sniff\"},\n");
        o.append("      {\"protocol\": \"dns\", \"action\": \"hijack-dns\"},\n");
        o.append("      {\"ip_is_private\": true, \"action\": \"route\", \"outbound\": \"direct\"},\n");
        if (!directDomains.isEmpty()) {
            o.append("      {\"domain_suffix\": ");
            appendJsonStringArray(o, directDomains);
            o.append(", \"action\": \"route\", \"outbound\": \"direct\"},\n");
        }
        if (!campusDirectIps.isEmpty()) {
            o.append("      {\"ip_cidr\": ");
            appendJsonStringArray(o, campusDirectIps);
            o.append(", \"action\": \"route\", \"outbound\": \"direct\"},\n");
        }
        o.append("      {\"domain\": [\"ad.weixin.qq.com\", \"ads.weixin.qq.com\", \"adsview.qq.com\", \"adsclick.qq.com\", \"adservice.qq.com\"], \"action\": \"reject\"},\n");
        o.append("      {\"rule_set\": [\"geosite-ads\", \"adblockfilters\", \"anti-ad\"], \"action\": \"reject\"},\n");
        o.append("      {\"rule_set\": [\"geoip-cn\"], \"ip_version\": 6, \"action\": \"route\", \"outbound\": \"direct\"}\n");
        o.append("    ],\n");
        o.append("    \"final\": \"warp-masque\",\n");
        o.append("    \"default_domain_resolver\": \"cf\"\n");
        o.append("  }\n");
        o.append("}\n");
        return o.toString();
    }

    private static List<String> normalizeCampusDnsServers(List<String> requested) {
        LinkedHashSet<String> ordered = new LinkedHashSet<String>();
        if (requested != null) {
            for (String server : requested) {
                if (isCampusDns(server)) {
                    ordered.add(server.trim());
                }
            }
        }
        for (String server : DEFAULT_CAMPUS_DNS_SERVERS) {
            ordered.add(server);
        }
        if (requested != null) {
            for (String server : requested) {
                if (server != null && !server.trim().isEmpty()
                        && !isCampusDns(server)) {
                    ordered.add(server.trim());
                }
            }
        }
        List<String> out = new ArrayList<String>(ordered);
        return out.size() <= 4 ? out : new ArrayList<String>(out.subList(0, 4));
    }

    private static boolean isCampusDns(String server) {
        return server != null && server.trim().startsWith("202.204.");
    }

    private static List<String> resolveCampusDirectIps() {
        LinkedHashSet<String> out = new LinkedHashSet<String>();
        for (String host : CAMPUS_IP_FALLBACK_HOSTS) {
            try {
                InetAddress[] addresses = InetAddress.getAllByName(host);
                for (InetAddress address : addresses) {
                    if (address == null || address.isAnyLocalAddress()
                            || address.isLoopbackAddress()
                            || address.isLinkLocalAddress()
                            || address.isMulticastAddress()) {
                        continue;
                    }
                    byte[] raw = address.getAddress();
                    if (raw.length == 4) {
                        out.add(String.format(Locale.US, "%d.%d.%d.%d/32",
                                raw[0] & 0xff, raw[1] & 0xff,
                                raw[2] & 0xff, raw[3] & 0xff));
                    } else if (raw.length == 16) {
                        String ipv6 = address.getHostAddress();
                        int scope = ipv6.indexOf('%');
                        if (scope >= 0) {
                            ipv6 = ipv6.substring(0, scope);
                        }
                        out.add(ipv6 + "/128");
                    }
                }
            } catch (Throwable t) {
                AppLog.w("campus direct-IP fallback resolution failed: " + host);
            }
        }
        return new ArrayList<String>(out);
    }

    private static void appendJsonStringArray(StringBuilder out, List<String> values) {
        out.append('[');
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append('"').append(esc(values.get(i))).append('"');
        }
        out.append(']');
    }

    // ── helpers ───────────────────────────────────────────────────────────
    private static String timeNowIso() {
        java.text.SimpleDateFormat sdf =
            new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'");
        sdf.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return sdf.format(new java.util.Date());
    }

    private static String randomWgKeyB64() {
        byte[] b = new byte[32];
        new java.security.SecureRandom().nextBytes(b);
        return Base64.getEncoder().encodeToString(b);
    }

    /** minimal JSON object builder for the register/enroll bodies. */
    private static String jsonEncode(String... kv) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < kv.length; i += 2) {
            if (i > 0) sb.append(',');
            sb.append('"').append(kv[i]).append("\":\"").append(esc(kv[i + 1])).append('"');
        }
        sb.append('}');
        return sb.toString();
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * Raw HTTP/1.1 over TLS. Needed because java.net.HttpURLConnection does not
     * support the PATCH method that Cloudflare requires for MASQUE enroll.
     */
    private static String rawHttp(String method, String host, int port, String path,
                                  String body, String bearer) throws Exception {
        SSLSocketFactory sf = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket sock = (SSLSocket) sf.createSocket(host, port);
        sock.setSoTimeout(15000);
        StringBuilder req = new StringBuilder();
        req.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(host).append("\r\n");
        req.append("Connection: close\r\n");
        req.append("Content-Type: application/json\r\n");
        req.append("User-Agent: ").append(USER_AGENT).append("\r\n");
        req.append("CF-Client-Version: ").append(CF_VER).append("\r\n");
        if (bearer != null) req.append("Authorization: Bearer ").append(bearer).append("\r\n");
        byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        req.append("Content-Length: ").append(bodyBytes.length).append("\r\n");
        req.append("\r\n");
        OutputStream out = sock.getOutputStream();
        out.write(req.toString().getBytes(StandardCharsets.UTF_8));
        out.write(bodyBytes);
        out.flush();
        InputStream in = sock.getInputStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[8192];
        int n;
        try {
            while ((n = in.read(tmp)) != -1) buf.write(tmp, 0, n);
        } catch (java.net.SocketTimeoutException ignored) {
        }
        sock.close();
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String dechunk(String body) {
        if (!body.startsWith("0\r\n") && !body.contains("\r\n")) return body;
        // Very small helper: handles a single-chunk or identity body.
        StringBuilder out = new StringBuilder();
        String s = body;
        int pos = 0;
        try {
            while (pos < s.length()) {
                int lf = s.indexOf("\r\n", pos);
                if (lf < 0) break;
                String line = s.substring(pos, lf);
                if (line.isEmpty() || line.equals("0")) break;
                int sz = Integer.parseInt(line.split(";")[0].trim(), 16);
                if (sz == 0) break;
                out.append(s, lf + 2, lf + 2 + sz);
                pos = lf + 2 + sz + 2;
            }
            return out.length() > 0 ? out.toString() : body;
        } catch (Throwable t) {
            return body;
        }
    }
}
