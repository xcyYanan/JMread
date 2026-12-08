package a;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Compile-time API signatures only; the existing classes.dex supplies implementations. */
public final class k0 {
    public volatile String f;
    public volatile String c, d, e;
    public volatile String[] g;
    public volatile boolean b;
    public static volatile String n;
    public final ConcurrentHashMap<?, ?> m = null;
    public String[] n() { throw new AssertionError("stub"); }
    public byte[] h(String url) throws IOException { throw new AssertionError("stub"); }
    public b.a l(String id) throws Exception { throw new AssertionError("stub"); }
    public b.e z(String query, int scope, String order, String time, int page) throws Exception {
        throw new AssertionError("stub");
    }
    public b.e qaSearchFresh(String query, int scope, String order, String time, int page) throws Exception {
        throw new AssertionError("stub");
    }
    public static byte[] t(InputStream in) throws IOException { throw new AssertionError("stub"); }
    public b.c m(String chapter) throws IOException { throw new AssertionError("stub"); }
    public byte[] j(b.c chapter, int index) throws IOException { throw new AssertionError("stub"); }
    public h0 y(String endpoint, Map<?, ?> args, String key) throws IOException {
        throw new AssertionError("stub");
    }
    public static ArrayList<?> B(Object images) { throw new AssertionError("stub"); }
    public static void v(ConcurrentHashMap<?, ?> stats, String route, long ms, boolean ok) {
        throw new AssertionError("stub");
    }
    public b.e qaDailyFresh() throws Exception { throw new AssertionError("stub"); }
    public b.e qaDailyFreshPage(int page) throws Exception { throw new AssertionError("stub"); }
    public b.e qaMonthlyFresh() throws Exception { throw new AssertionError("stub"); }
    public b.e qaRankingFresh(String order, String period, int page) throws Exception { throw new AssertionError("stub"); }
    public b.e u(String field, String period, int page) throws Exception { throw new AssertionError("stub"); }
}
