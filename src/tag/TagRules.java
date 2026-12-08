package com.local.litereader.perf;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

final class TagRules {
    private final Set<String> blocked, ids = new LinkedHashSet<>(), titles = new LinkedHashSet<>(), preferred;
    TagRules(Collection<String> tags, Collection<String> albums, Collection<String> likes) {
        blocked = normalized(tags); preferred = normalized(likes);
        for (String item : albums) {
            String id = id(item);
            if (!id.isEmpty()) ids.add(id);
            else { String title = normalize(item); if (!title.isEmpty()) titles.add(title); }
        }
    }
    static String normalize(String raw) {
        if (raw == null) return "";
        String text = Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        var result = new StringBuilder(text.length());
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i); i += Character.charCount(cp);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp) && Character.getType(cp) != Character.FORMAT) result.appendCodePoint(cp);
        }
        return result.toString();
    }
    static String id(String raw) {
        String value = normalize(raw).replaceFirst("^jm[:#]?", "");
        return value.matches("[0-9]+") ? value.replaceFirst("^0+(?!$)", "") : "";
    }
    private static Set<String> normalized(Collection<String> values) {
        var result = new LinkedHashSet<String>();
        for (String v : values) { String n = normalize(v); if (!n.isEmpty()) result.add(n); }
        return result;
    }
    static boolean has(String raw, Collection<String> terms) { return match(normalize(raw), normalized(terms)); }
    private static boolean match(String value, Collection<String> terms) {
        for (String word : terms) if (value.contains(word)) return true;
        return false;
    }
    private static boolean any(Collection<String> tags, Collection<String> terms) {
        if (terms.isEmpty() || tags == null) return false;
        for (String name : tags) if (match(normalize(name), terms)) return true;
        return false;
    }
    boolean needsDetails() { return !blocked.isEmpty(); }
    boolean blockedQuery(String query) { return blocked.contains(normalize(query)); }
    boolean blocks(String id, String title, Collection<String> shownTags) {
        return ids.contains(id(id)) || match(normalize(title), titles) || any(shownTags, blocked);
    }
    boolean allowed(String id, String title, Collection<String> shownTags, Collection<String> verifiedTags) {
        return !blocks(id, title, shownTags) && (!needsDetails() || (verifiedTags != null && !any(verifiedTags, blocked)));
    }
    <T> ArrayList<T> recommend(List<T> candidates, Function<T, ? extends Collection<String>> tags, int limit) {
        if (preferred.isEmpty()) return new ArrayList<>(candidates.subList(0, Math.min(limit, candidates.size())));
        var priority = new ArrayList<T>(); var others = new ArrayList<T>(); var output = new ArrayList<T>();
        for (T item : candidates) (any(tags.apply(item), preferred) ? priority : others).add(item);
        int p = 0, o = 0, quota = Math.max(1, limit / 2);
        while (output.size() < limit && (p < priority.size() || o < others.size())) {
            if (p < priority.size() && (p < quota || o == others.size())) output.add(priority.get(p++));
            if (output.size() < limit && o < others.size()) output.add(others.get(o++));
        }
        return output;
    }
}
