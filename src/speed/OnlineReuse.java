package com.local.litereader.perf;

import android.content.SharedPreferences;
import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Conservative short-lived reuse of state that the original app already trusts. */
public final class OnlineReuse {
    private static final long CONFIG_ORIGINAL_TTL = 86_400_000;
    private static final long REUSE_MS = 1_800_000;
    private static final String TEMPLATES = "qa_reader_templates_v1";
    private static final int MAX_TEMPLATES = 32;
    private static final Pattern VERSION = Pattern.compile("[0-9]{1,5}(\\.[0-9]{1,5}){2}");
    private static final Pattern DIGITS = Pattern.compile("[0-9]{1,12}");

    static String freshProtocolValue(String raw, long now) {
        if (raw == null || raw.length() > 64) return null;
        int separator = raw.indexOf('\n');
        if (separator < 1) return null;
        try {
            long remaining = Math.subtractExact(Long.parseLong(raw.substring(0, separator)), now);
            if (remaining < CONFIG_ORIGINAL_TTL - REUSE_MS || remaining > CONFIG_ORIGINAL_TTL) return null;
            String version = raw.substring(separator + 1);
            return VERSION.matcher(version).matches() ? version : null;
        } catch (IllegalArgumentException | ArithmeticException badRecord) { return null; }
    }

    public static String freshProtocol(SharedPreferences prefs) {
        if (prefs == null) return null;
        try {
            String result = freshProtocolValue(prefs.getString("protocol_version", null), System.currentTimeMillis());
            if (result != null) Log.i("JMreadPerf", "config_cache ms=0 result=hit");
            return result;
        } catch (RuntimeException badCache) { return null; }
    }

    static boolean validScramble(String value) {
        return value != null && DIGITS.matcher(value).matches();
    }
    static boolean freshTemplate(long expiry, long now) { return expiry >= now && expiry <= now + REUSE_MS; }
    static String key(String chapter, String version) {
        if (chapter == null || version == null || !DIGITS.matcher(chapter).matches()
                || !VERSION.matcher(version).matches()) return null;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((version + ":" + chapter).getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : digest) {
                out.append(Character.forDigit((b >> 4) & 15, 16));
                out.append(Character.forDigit(b & 15, 16));
            }
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException unavailable) { return null; }
    }

    public static synchronized String template(SharedPreferences prefs, String chapter, String version) {
        String hash = key(chapter, version);
        if (prefs == null || hash == null) return null;
        try {
            var db = new JSONObject(prefs.getString(TEMPLATES, "{}"));
            var item = db.optJSONArray(hash);
            if (item == null || !freshTemplate(item.optLong(0), System.currentTimeMillis())) return null;
            String value = item.optString(1, null);
            if (!validScramble(value)) return null;
            Log.i("JMreadPerf", "chapter_template_cache ms=0 result=hit");
            return value;
        } catch (Exception badCache) { return null; }
    }

    public static synchronized void rememberTemplate(SharedPreferences prefs, String chapter,
                                                       String version, String value) {
        String hash = key(chapter, version);
        if (prefs == null || hash == null || !validScramble(value)) return;
        long now = System.currentTimeMillis();
        try {
            JSONObject db;
            try { db = new JSONObject(prefs.getString(TEMPLATES, "{}")); }
            catch (Exception badCache) { db = new JSONObject(); }
            Iterator<String> keys = db.keys();
            while (keys.hasNext()) {
                String entry = keys.next();
                var old = db.optJSONArray(entry);
                if (entry.equals(hash) || old == null || !freshTemplate(old.optLong(0), now)) keys.remove();
            }
            while (db.length() >= MAX_TEMPLATES) {
                String oldest = null;
                long earliest = Long.MAX_VALUE;
                for (Iterator<String> it = db.keys(); it.hasNext();) {
                    String entry = it.next();
                    long expiry = db.optJSONArray(entry).optLong(0);
                    if (expiry < earliest) { earliest = expiry; oldest = entry; }
                }
                if (oldest == null) break;
                db.remove(oldest);
            }
            db.put(hash, new JSONArray().put(now + REUSE_MS).put(value));
            prefs.edit().putString(TEMPLATES, db.toString()).apply();
        } catch (Exception ignored) {
            // Optional cache; an unavailable store must not change reading.
        }
    }
}
