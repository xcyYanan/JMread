package com.local.litereader.perf;

import java.util.ArrayList;
import java.util.List;

public final class PrivacyWindowStateTest {
    private static final class Window implements PrivacyWindowState.WindowControl {
        final List<String> events = new ArrayList<>();
        boolean secure;
        Window(boolean secure) { this.secure = secure; }
        @Override public boolean secure() { return secure; }
        @Override public void secure(boolean value) { events.add("secure:" + value); secure = value; }
        @Override public void recents(boolean enabled) { events.add("recents:" + enabled); }
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    public static void main(String[] args) {
        var modern = new Window(false);
        var state = new PrivacyWindowState();
        state.apply(false, true, modern);
        check(modern.events.isEmpty(), "opening without privacy does not touch existing window behavior");
        state.apply(true, true, modern);
        state.apply(true, true, modern);
        check(modern.events.equals(List.of("secure:true", "recents:false")),
                "privacy guards the window before the platform snapshots, once per toggle");
        state.apply(false, true, modern);
        check(modern.events.equals(List.of("secure:true", "recents:false", "recents:true", "secure:false")),
                "disabling privacy restores recents and only removes the protection this policy added");

        var legacy = new Window(false);
        state = new PrivacyWindowState();
        state.apply(true, false, legacy);
        state.apply(false, false, legacy);
        check(legacy.events.equals(List.of("secure:true", "secure:false")), "API 26–32 does not use the unavailable recents API");

        var alreadySecure = new Window(true);
        state = new PrivacyWindowState();
        state.apply(true, true, alreadySecure);
        state.apply(false, true, alreadySecure);
        check(alreadySecure.secure && alreadySecure.events.equals(List.of("recents:false", "recents:true")),
                "preserve FLAG_SECURE owned by another feature");
        System.out.println("PASS privacy toggle, API 26–32 fallback, API 33+ recents and secure flags, existing window flags preserved");
    }
}
