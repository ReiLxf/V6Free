package com.ustb.v6free;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.IDN;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Public direct-rule file plus an internal last-known-good copy. */
public final class DirectRulesStore {

    public static final String PUBLIC_DIR = "USTBV6";
    public static final String PUBLIC_JSON = "direct-rules.json";
    public static final String PUBLIC_README = "README.md";
    private static final String VALID_JSON = "direct-rules.valid.json";
    private static final String RELATIVE_PATH =
            Environment.DIRECTORY_DOWNLOADS + "/" + PUBLIC_DIR + "/";
    private static final Object LOCK = new Object();

    private static final String[] DEFAULT_DOMAINS = {
            "ustb.edu.cn",
            "deepseek.com"
    };

    private DirectRulesStore() {}

    public static final class Rules {
        public final boolean enabled;
        public final List<String> domains;

        Rules(boolean enabled, List<String> domains) {
            this.enabled = enabled;
            this.domains = Collections.unmodifiableList(
                    new ArrayList<String>(domains));
        }
    }

    public static final class ReloadResult {
        public final boolean valid;
        public final boolean changed;
        public final String message;

        ReloadResult(boolean valid, boolean changed, String message) {
            this.valid = valid;
            this.changed = changed;
            this.message = message;
        }
    }

    private static final class PublicRef {
        final Uri uri;
        final File legacyFile;

        PublicRef(Uri uri, File legacyFile) {
            this.uri = uri;
            this.legacyFile = legacyFile;
        }
    }

    public static String publicJsonPath() {
        return "Download/" + PUBLIC_DIR + "/" + PUBLIC_JSON;
    }

    public static String publicReadmePath() {
        return "Download/" + PUBLIC_DIR + "/" + PUBLIC_README;
    }

    public static Rules defaultRules() {
        return new Rules(true, listOf(DEFAULT_DOMAINS));
    }

    public static void ensurePublicFiles(Context ctx) {
        synchronized (LOCK) {
            try {
                ensurePublicFilesUnlocked(ctx);
            } catch (Throwable t) {
                AppLog.w("direct rule file initialization failed: " + t.getMessage());
            }
        }
    }

    public static Rules loadEditable(Context ctx) {
        synchronized (LOCK) {
            ensurePublicFilesUnlocked(ctx);
            Rules publicRules = readRulesUnlocked(readPublicTextUnlocked(ctx));
            if (publicRules != null) {
                return publicRules;
            }
            Rules internal = readRulesUnlocked(readInternalTextUnlocked(ctx));
            return internal != null ? internal : defaultRules();
        }
    }

    public static Rules loadEffective(Context ctx) {
        synchronized (LOCK) {
            ensurePublicFilesUnlocked(ctx);
            Rules internal = readRulesUnlocked(readInternalTextUnlocked(ctx));
            if (internal != null) {
                return internal;
            }
            Rules publicRules = readRulesUnlocked(readPublicTextUnlocked(ctx));
            if (publicRules != null) {
                writeInternalUnlocked(ctx, publicRules);
                return publicRules;
            }
            Rules defaults = defaultRules();
            writeInternalUnlocked(ctx, defaults);
            return defaults;
        }
    }

    public static ReloadResult reloadPublicAndPersist(Context ctx) {
        synchronized (LOCK) {
            ensurePublicFilesUnlocked(ctx);
            String publicText = readPublicTextUnlocked(ctx);
            if (publicText == null || publicText.trim().isEmpty()) {
                return new ReloadResult(false, false,
                        "配置文件不存在，继续使用上次有效配置");
            }
            Rules parsed = readRulesUnlocked(publicText);
            if (parsed == null) {
                return new ReloadResult(false, false,
                        "配置格式无效，继续使用上次有效配置");
            }
            Rules old = readRulesUnlocked(readInternalTextUnlocked(ctx));
            boolean changed = !sameRules(old, parsed);
            if (changed) {
                if (!writeInternalUnlocked(ctx, parsed)) {
                    return new ReloadResult(false, false, "保存有效配置失败");
                }
            }
            return new ReloadResult(true, changed,
                    changed ? "直连配置已更新" : "直连配置未变化");
        }
    }

    public static boolean savePublic(Context ctx, boolean enabled,
                                     List<String> domains) {
        synchronized (LOCK) {
            try {
                Rules rules = normalizeRules(enabled, domains);
                return writePublicTextUnlocked(ctx, rulesToJson(rules));
            } catch (Throwable t) {
                AppLog.e("save direct rules failed", t);
                return false;
            }
        }
    }

    public static String normalizeUserInput(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("请输入域名或 URL");
        }
        String host;
        try {
            if (value.startsWith("//")) {
                value = "http:" + value;
            }
            if (value.contains("://")) {
                host = new URI(value).getHost();
            } else if (value.indexOf('/') >= 0 || value.indexOf('?') >= 0
                    || value.indexOf('#') >= 0) {
                host = new URI("http://" + value).getHost();
            } else if (value.indexOf(':') >= 0
                    && value.indexOf(':') == value.lastIndexOf(':')) {
                host = new URI("http://" + value).getHost();
            } else {
                host = value;
            }
        } catch (Throwable t) {
            throw new IllegalArgumentException("URL 格式无效");
        }
        return normalizeHost(host);
    }

    private static Rules normalizeRules(boolean enabled, List<String> domains) {
        LinkedHashSet<String> unique = new LinkedHashSet<String>();
        if (domains != null) {
            for (String domain : domains) {
                unique.add(normalizeHost(domain));
            }
        }
        return new Rules(enabled, new ArrayList<String>(unique));
    }

    private static String normalizeHost(String rawHost) {
        String host = rawHost == null ? "" : rawHost.trim();
        if (host.isEmpty()) {
            throw new IllegalArgumentException("域名为空");
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (host.startsWith("*.") || host.indexOf('*') >= 0) {
            throw new IllegalArgumentException("不支持通配符");
        }
        if (host.indexOf(':') >= 0) {
            throw new IllegalArgumentException("不支持纯 IP 地址");
        }
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        try {
            host = IDN.toASCII(host).toLowerCase(Locale.US);
        } catch (Throwable t) {
            throw new IllegalArgumentException("域名格式无效");
        }
        if (host.length() > 253 || host.indexOf('.') <= 0) {
            throw new IllegalArgumentException("请输入完整域名");
        }
        String[] labels = host.split("\\.", -1);
        if (labels.length < 2) {
            throw new IllegalArgumentException("请输入完整域名");
        }
        for (int i = 0; i < labels.length; i++) {
            String label = labels[i];
            if (label.isEmpty() || label.length() > 63
                    || label.startsWith("-") || label.endsWith("-")) {
                throw new IllegalArgumentException("域名格式无效");
            }
            for (int j = 0; j < label.length(); j++) {
                char c = label.charAt(j);
                if (!(c >= 'a' && c <= 'z') && !(c >= '0' && c <= '9')
                        && c != '-') {
                    throw new IllegalArgumentException("域名格式无效");
                }
            }
        }
        boolean allNumeric = true;
        for (int i = 0; i < labels.length; i++) {
            if (!labels[i].matches("[0-9]+")) {
                allNumeric = false;
                break;
            }
        }
        if (allNumeric) {
            throw new IllegalArgumentException("不支持纯 IP 地址");
        }
        return host;
    }

    private static Rules readRulesUnlocked(String text) {
        if (text == null || text.trim().isEmpty()) {
            return null;
        }
        try {
            JSONObject root = new JSONObject(text);
            if (root.optInt("version", 1) != 1) {
                throw new IllegalArgumentException("unsupported version");
            }
            boolean enabled = root.optBoolean("enabled", true);
            JSONArray array = root.optJSONArray("domains");
            if (array == null) {
                throw new IllegalArgumentException("domains must be an array");
            }
            List<String> domains = new ArrayList<String>();
            for (int i = 0; i < array.length(); i++) {
                Object item = array.opt(i);
                if (!(item instanceof String)) {
                    throw new IllegalArgumentException("domain must be a string");
                }
                domains.add(normalizeUserInput((String) item));
            }
            return normalizeRules(enabled, domains);
        } catch (Throwable t) {
            AppLog.w("direct rule config invalid: " + t.getMessage());
            return null;
        }
    }

    private static String rulesToJson(Rules rules) {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("enabled", rules.enabled);
            JSONArray array = new JSONArray();
            for (String domain : rules.domains) {
                array.put(domain);
            }
            root.put("domains", array);
            return root.toString(2) + "\n";
        } catch (Throwable t) {
            return "{\n  \"version\": 1,\n  \"enabled\": true,\n  \"domains\": []\n}\n";
        }
    }

    private static boolean sameRules(Rules first, Rules second) {
        return first != null && second != null
                && first.enabled == second.enabled
                && first.domains.equals(second.domains);
    }

    private static boolean writeInternalUnlocked(Context ctx, Rules rules) {
        try {
            File target = new File(ctx.getFilesDir(), VALID_JSON);
            ModuleBridge.writeTextAtomic(target, rulesToJson(rules));
            return true;
        } catch (Throwable t) {
            AppLog.e("write last-good direct rules failed", t);
            return false;
        }
    }

    private static String readInternalTextUnlocked(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), VALID_JSON);
            if (!f.exists()) {
                return "";
            }
            return readStream(new FileInputStream(f));
        } catch (Throwable t) {
            return "";
        }
    }

    private static void ensurePublicFilesUnlocked(Context ctx) {
        try {
            if (findPublic(ctx, PUBLIC_JSON) == null) {
                if (!writePublicTextUnlocked(ctx, rulesToJson(defaultRules()))) {
                    AppLog.w("create public direct rules file failed");
                }
            }
            if (findPublic(ctx, PUBLIC_README) == null) {
                if (!writePublicTextUnlocked(ctx, PUBLIC_README, readmeText())) {
                    AppLog.w("create public direct rules readme failed");
                }
            }
        } catch (Throwable t) {
            AppLog.w("ensure public direct rule files failed: " + t.getMessage());
        }
    }

    private static String readPublicTextUnlocked(Context ctx) {
        PublicRef ref = findPublic(ctx, PUBLIC_JSON);
        if (ref == null) {
            return "";
        }
        try {
            if (ref.uri != null) {
                InputStream in = ctx.getContentResolver().openInputStream(ref.uri);
                return readStream(in);
            }
            return readStream(new FileInputStream(ref.legacyFile));
        } catch (Throwable t) {
            AppLog.w("read public direct rules failed: " + t.getMessage());
            return "";
        }
    }

    private static boolean writePublicTextUnlocked(Context ctx, String text)
            throws Exception {
        PublicRef existing = findPublic(ctx, PUBLIC_JSON);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver resolver = ctx.getContentResolver();
            Uri uri = existing == null ? null : existing.uri;
            boolean inserted = false;
            if (uri == null) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, PUBLIC_JSON);
                values.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH);
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                inserted = uri != null;
            }
            if (uri == null) {
                return false;
            }
            return writeMediaText(resolver, uri, inserted, text);
        }

        File dir = legacyDir();
        if (!dir.exists() && !dir.mkdirs()) {
            return false;
        }
        File target = new File(dir, PUBLIC_JSON);
        ModuleBridge.writeTextAtomic(target, text);
        return true;
    }

    private static boolean writePublicTextUnlocked(Context ctx, String name,
                                                   String text) {
        try {
            if (PUBLIC_JSON.equals(name)) {
                return writePublicTextUnlocked(ctx, text);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                ContentResolver resolver = ctx.getContentResolver();
                PublicRef existing = findPublic(ctx, name);
                Uri uri = existing == null ? null : existing.uri;
                boolean inserted = false;
                if (uri == null) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    values.put(MediaStore.MediaColumns.MIME_TYPE, "text/markdown");
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH);
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                    uri = resolver.insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    inserted = uri != null;
                }
                if (uri == null) {
                    return false;
                }
                return writeMediaText(resolver, uri, inserted, text);
            }
            File dir = legacyDir();
            if (!dir.exists() && !dir.mkdirs()) {
                return false;
            }
            ModuleBridge.writeTextAtomic(new File(dir, name), text);
            return true;
        } catch (Throwable t) {
            AppLog.w("write public file failed: " + name + ": " + t.getMessage());
            return false;
        }
    }

    private static boolean writeMediaText(ContentResolver resolver, Uri uri,
                                          boolean inserted, String text) {
        OutputStream out = null;
        boolean completed = false;
        try {
            out = resolver.openOutputStream(uri, "wt");
            if (out == null) {
                AppLog.w("open public file output failed");
                return false;
            }
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.close();
            out = null;
            if (inserted) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (resolver.update(uri, done, null, null) <= 0) {
                    AppLog.w("publish public file failed");
                    return false;
                }
            }
            completed = true;
            return true;
        } catch (Throwable t) {
            AppLog.w("write public file failed: " + t.getMessage());
            return false;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable ignored) {
                    // The original write error is the actionable failure.
                }
            }
            if (inserted && !completed) {
                try {
                    resolver.delete(uri, null, null);
                } catch (Throwable t) {
                    AppLog.w("remove pending public file failed: " + t.getMessage());
                }
            }
        }
    }

    private static PublicRef findPublic(Context ctx, String name) {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver resolver = ctx.getContentResolver();
            String[] projection = {
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.RELATIVE_PATH
            };
            android.database.Cursor cursor = null;
            try {
                cursor = resolver.query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        projection,
                        MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{name},
                        null);
                if (cursor != null) {
                    int idCol = cursor.getColumnIndex(MediaStore.MediaColumns._ID);
                    int pathCol = cursor.getColumnIndex(
                            MediaStore.MediaColumns.RELATIVE_PATH);
                    while (cursor.moveToNext()) {
                        String path = pathCol >= 0 ? cursor.getString(pathCol) : "";
                        if (path == null) {
                            path = "";
                        }
                        String normalized = path.replace('\\', '/');
                        if (!normalized.endsWith("/" + PUBLIC_DIR + "/")
                                && !normalized.equals(RELATIVE_PATH)) {
                            continue;
                        }
                        long id = cursor.getLong(idCol);
                        return new PublicRef(ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI, id), null);
                    }
                }
            } catch (Throwable t) {
                AppLog.w("query public file failed: " + t.getMessage());
            } finally {
                if (cursor != null) {
                    cursor.close();
                }
            }
            return null;
        }
        File f = new File(legacyDir(), name);
        return f.exists() ? new PublicRef(null, f) : null;
    }

    private static File legacyDir() {
        return new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), PUBLIC_DIR);
    }

    private static String readStream(InputStream in) throws Exception {
        if (in == null) {
            return "";
        }
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder out = new StringBuilder();
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                out.append(line).append('\n');
            }
        } finally {
            reader.close();
        }
        return out.toString();
    }

    private static List<String> listOf(String[] values) {
        List<String> out = new ArrayList<String>();
        if (values != null) {
            for (String value : values) {
                out.add(value);
            }
        }
        return out;
    }

    private static String readmeText() {
        return "# USTBV6 直连规则\n\n"
                + "配置文件：" + publicJsonPath() + "\n\n"
                + "`enabled=false` 时不启用直连域名规则。`domains` 只填写域名，"
                + "不要填写协议、端口、路径或纯 IP。\n\n"
                + "示例：\n\n"
                + "```json\n"
                + "{\n"
                + "  \"version\": 1,\n"
                + "  \"enabled\": true,\n"
                + "  \"domains\": [\n"
                + "    \"ustb.edu.cn\",\n"
                + "    \"deepseek.com\"\n"
                + "  ]\n"
                + "}\n"
                + "```\n\n"
                + "`deepseek.com` 同时匹配该域名及其子域名。修改后在 App 中点击"
                + "“立即刷新”应用；格式无效时继续使用上一次有效配置。\n";
    }
}
