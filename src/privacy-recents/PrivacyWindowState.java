package com.local.litereader.perf;

/** Records only flags this feature changed; never clears a preexisting secure-window flag. */
final class PrivacyWindowState {
    interface WindowControl {
        boolean secure();
        void secure(boolean enabled);
        void recents(boolean enabled);
    }

    private boolean addedSecure, disabledRecents;

    void apply(boolean enabled, boolean canControlRecents, WindowControl control) {
        if (enabled) {
            if (!control.secure()) {
                control.secure(true);
                addedSecure = true;
            }
            if (canControlRecents && !disabledRecents) {
                control.recents(false);
                disabledRecents = true;
            }
        } else {
            if (disabledRecents) {
                control.recents(true);
                disabledRecents = false;
            }
            if (addedSecure) {
                control.secure(false);
                addedSecure = false;
            }
        }
    }
}
