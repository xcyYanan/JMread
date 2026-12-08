package com.local.litereader.perf;

import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.function.Function;
import org.json.JSONArray;
import org.json.JSONObject;

final class ReaderRecoveryPolicy {
    static boolean cacheable(String endpoint, JSONObject reply) {
        return !"/chapter".equals(endpoint) || hasImages(reply);
    }

    static boolean hasImages(JSONObject reply) {
        Object raw = reply.opt("images");
        if (raw instanceof JSONArray) {
            JSONArray pages = (JSONArray) raw;
            for (int i = 0; i < pages.length(); ++i) {
                if (pages.opt(i) instanceof String && !((String) pages.opt(i)).trim().isEmpty()) return true;
            }
            return false;
        }
        if (!(raw instanceof String)) return false;
        String names = ((String) raw).trim();
        return !names.isEmpty() && !"null".equalsIgnoreCase(names) && !names.matches("\\[\\s*\\]");
    }

    static <T> T decode(Callable<byte[]> initial, Callable<byte[]> refresh, Function<byte[], T> decode) throws Exception {
        byte[] data = initial.call();
        T image = data == null ? null : decode.apply(data);
        if (image != null) return image;
        data = refresh.call();
        image = data == null ? null : decode.apply(data);
        if (image != null) return image;
        throw new IOException("图片解码失败，点图重试");
    }
}
