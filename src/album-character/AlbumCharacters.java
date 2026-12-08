package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Explicit role names from album metadata, independent of authors, tags and source works. */
public final class AlbumCharacters {
    public static ArrayList<String> parse(JSONObject album) {
        Object actors = album.opt("actors");
        var names = new LinkedHashSet<String>();
        if (actors instanceof JSONArray) {
            var entries = (JSONArray) actors;
            for (int i = 0; i < entries.length(); i++) addName(names, entries.opt(i));
        } else addName(names, actors);
        return new ArrayList<>(names);
    }

    public static String line(List<String> names) {
        return names == null || names.isEmpty() ? null : "角色：" + String.join("、", names);
    }

    private static void addName(LinkedHashSet<String> names, Object value) {
        if (!(value instanceof String)) return;
        String name = (String) value;
        int start = 0, end = name.length();
        while (start < end) {
            int c = name.codePointAt(start);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) break;
            start += Character.charCount(c);
        }
        while (start < end) {
            int c = name.codePointBefore(end);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) break;
            end -= Character.charCount(c);
        }
        if (start < end) names.add(name.substring(start, end));
    }
}
