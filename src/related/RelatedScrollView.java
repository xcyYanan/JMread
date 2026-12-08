package com.local.litereader.perf;

import android.content.Context;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.widget.ScrollView;

/** Album chapters use ordinary scrolling; only the related title/refresh strip arms pull-to-refresh. */
public final class RelatedScrollView extends ScrollView {
    private final Rect hit = new Rect();
    private final int slop;
    private final RelatedBatchEdge bottom = new RelatedBatchEdge();
    private View title, strip;
    private Runnable refresh, more;
    private float downX, downY;
    private boolean tracking, capturing, trackBottom;

    public RelatedScrollView(Context context) {
        super(context);
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    static void bind(View owner, View title, View strip, Runnable refresh, Runnable more) {
        for (ViewParent parent = owner.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (!(parent instanceof RelatedScrollView)) continue;
            var scroll = (RelatedScrollView) parent;
            scroll.title = title;
            scroll.strip = strip;
            scroll.refresh = refresh;
            scroll.more = more;
            scroll.tracking = scroll.capturing = false;
            scroll.bottom.cancel();
            return;
        }
    }

    private boolean hit(View row, float x, float y) {
        if (row == null || !row.isShown() || !row.isAttachedToWindow()) return false;
        row.getDrawingRect(hit);
        offsetDescendantRectToMyCoords(row, hit);
        return hit.contains((int) x + getScrollX(), (int) y + getScrollY());
    }

    private void cancelChildGesture(MotionEvent source) {
        MotionEvent cancelled = MotionEvent.obtain(source);
        cancelled.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancelled);
        cancelled.recycle();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        float dx = event.getX() - downX, dy = event.getY() - downY;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                capturing = false;
                bottom.start();
                trackBottom = more != null && strip != null && strip.isAttachedToWindow();
                tracking = refresh != null && (hit(title, downX, downY) || hit(strip, downX, downY));
                break;
            case MotionEvent.ACTION_MOVE:
                if (!capturing && tracking && RelatedRefreshPolicy.pull(dx, dy, slop, true)) {
                    capturing = true;
                    bottom.cancel();
                    cancelChildGesture(event);
                } else if (!capturing && tracking && (dy < -slop || Math.abs(dx) > slop)) {
                    tracking = false;
                }
                if (capturing) return true;
                if (trackBottom) {
                    armBottom(dx, dy);
                    maybeMore();
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                tracking = false;
                trackBottom = false;
                bottom.cancel();
                if (capturing) return true;
                break;
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                trackBottom = false;
                bottom.cancel();
                if (capturing) { capturing = false; return true; }
                break;
            case MotionEvent.ACTION_UP:
                boolean requested = RelatedRefreshPolicy.pull(dx, dy,
                        62 * getResources().getDisplayMetrics().density, tracking);
                tracking = false;
                if (requested && !capturing) cancelChildGesture(event);
                boolean handled = capturing || requested;
                capturing = false;
                if (handled) bottom.cancel();
                else if (trackBottom) { armBottom(dx, dy); maybeMore(); }
                trackBottom = false;
                if (requested && strip != null && strip.isAttachedToWindow() && refresh != null) refresh.run();
                if (handled) return true;
                break;
            default:
                if (capturing) return true;
                break;
        }
        boolean handled = super.dispatchTouchEvent(event);
        return handled || tracking || trackBottom;
    }

    private void armBottom(float dx, float dy) {
        bottom.arm(EdgeGesture.action(dx, dy, 20 * getResources().getDisplayMetrics().density,
                false, false, true) == EdgeGesture.Action.MORE);
    }

    @Override protected void onScrollChanged(int l, int t, int oldL, int oldT) {
        super.onScrollChanged(l, t, oldL, oldT);
        if (t > oldT) maybeMore();
    }

    private void maybeMore() {
        final Runnable action = more;
        if (action != null && strip != null && strip.isAttachedToWindow() && bottom.consume(!canScrollVertically(1))) {
            post(() -> { if (action == more && strip.isAttachedToWindow() && !canScrollVertically(1)) action.run(); });
        }
    }
}
