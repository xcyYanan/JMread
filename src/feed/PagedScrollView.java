package com.local.litereader.perf;

import a.e1;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import com.local.litereader.android.MainActivity;

/** An ordinary ScrollView except when the current recommendation/search pane binds edge actions. */
public final class PagedScrollView extends ScrollView {
    private static final int GUTTER_DP = 14;
    private static final long THUMB_HIGHLIGHT_MS = 560L;
    private View owner;
    private Runnable refresh, more;
    private boolean pulling, bottomArmed, bottomConsumed, shortAtDown;
    private final int touchSlop;
    private EdgeGesture.Sequence gesture;
    private boolean homeThumb;
    private boolean initialVerticalScrollbar, thumbEmphasized;
    private int initialRightPadding, thumbGutter, thumbTint;
    private int thumbPointer = -1;
    private float thumbAnchor;
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Runnable restThumb = () -> {
        if (thumbPointer == -1) { thumbEmphasized = false; invalidate(); }
    };
    public PagedScrollView(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        thumbPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    private static PagedScrollView enclosing(View view) {
        ViewParent parent = view.getParent();
        while (parent instanceof View) {
            if (parent instanceof PagedScrollView) return (PagedScrollView) parent;
            parent = parent.getParent();
        }
        return null;
    }

    public static void bindHome(MainActivity activity, LinearLayout panel, String period) {
        PagedScrollView scroll = enclosing(panel);
        if (scroll != null) scroll.bindOwner(panel, () -> activity.x(panel, period, true), null, true);
    }

    static void bind(View owner, Runnable refresh, Runnable more) {
        var scroll = enclosing(owner);
        if (scroll != null) scroll.bindOwner(owner, refresh, more, false);
    }

    private void bindOwner(View owner, Runnable refresh, Runnable more, boolean thumb) {
        this.owner = owner;
        this.refresh = refresh;
        this.more = more;
        gesture = null;
        bottomArmed = false;
        bottomConsumed = true;
        useThumb(thumb);
    }

    static void setMore(View owner, Runnable more) {
        var scroll = enclosing(owner);
        if (scroll != null && scroll.owner == owner) scroll.more = more;
    }

    static void unbind(View owner) {
        var scroll = enclosing(owner);
        if (scroll != null && scroll.owner == owner) scroll.bindOwner(null, null, null, false);
    }

    static boolean isPull(View owner) {
        var scroll = enclosing(owner);
        return scroll != null && scroll.owner == owner && scroll.pulling;
    }

    private boolean bound() { return owner != null && owner.isAttachedToWindow(); }

    private float dp(float value) { return getResources().getDisplayMetrics().density * value; }

    private void useThumb(boolean enabled) {
        if (enabled) {
            // Use the app's selected accent, muted toward its neutral secondary text tone.
            int accent = e1.a(getContext());
            thumbTint = Color.rgb((58 * 3 + Color.red(accent)) / 4, (61 * 3 + Color.green(accent)) / 4,
                    (65 * 3 + Color.blue(accent)) / 4);
        }
        if (homeThumb == enabled) { if (enabled) invalidate(); return; }
        homeThumb = enabled;
        if (enabled) {
            initialRightPadding = getPaddingRight();
            initialVerticalScrollbar = isVerticalScrollBarEnabled();
            thumbGutter = Math.round(dp(GUTTER_DP));
            setPadding(getPaddingLeft(), getPaddingTop(), initialRightPadding + thumbGutter, getPaddingBottom());
            setVerticalScrollBarEnabled(false);
        } else {
            thumbPointer = -1;
            thumbEmphasized = false;
            thumbGutter = 0;
            removeCallbacks(restThumb);
            setPadding(getPaddingLeft(), getPaddingTop(), initialRightPadding, getPaddingBottom());
            setVerticalScrollBarEnabled(initialVerticalScrollbar);
        }
        invalidate();
    }

    private void emphasizeThumb() {
        removeCallbacks(restThumb);
        thumbEmphasized = true;
        if (thumbPointer == -1) postDelayed(restThumb, THUMB_HIGHLIGHT_MS);
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(restThumb);
        thumbEmphasized = false;
        thumbPointer = -1;
        gesture = null;
        bottomArmed = false;
        super.onDetachedFromWindow();
    }

    private int contentScrollRange() {
        if (getChildCount() == 0) return 0;
        View content = getChildAt(0);
        int extent = getHeight() - getPaddingTop() - getPaddingBottom();
        int full = content.getHeight();
        if (content.getLayoutParams() instanceof MarginLayoutParams) {
            var lp = (MarginLayoutParams)content.getLayoutParams();
            full += lp.topMargin + lp.bottomMargin;
        }
        return Math.max(0, full - extent);
    }

    private FeedThumb thumb() { return FeedThumb.measure(getHeight(), contentScrollRange(), dp(14), dp(37)); }
    private boolean nearTail() {
        return EdgeGesture.nearTail(getScrollY(), contentScrollRange(), Math.max(1, Math.round(dp(8))));
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (!homeThumb) { super.dispatchDraw(canvas); return; }
        final int save = canvas.save();
        // Keep the native vertical padding behaviour (clipToPadding=false), but prevent any
        // card or shadow from drawing into the separate gesture strip on the right.
        canvas.clipRect(getScrollX(), getScrollY(),
                getScrollX() + FeedThumb.gutterStart(getWidth(), initialRightPadding, thumbGutter),
                getScrollY() + getHeight());
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    @Override public void onDrawForeground(Canvas canvas) {
        super.onDrawForeground(canvas);
        if (!homeThumb || !bound()) return;
        FeedThumb bar = thumb();
        if (!bar.visible()) return;
        float x = getScrollX() + FeedThumb.gutterCenter(getWidth(), initialRightPadding, thumbGutter);
        float start = getScrollY() + bar.startForScroll(getScrollY());
        boolean active = thumbPointer != -1 || thumbEmphasized;
        float width = dp(active ? 3f : 2.5f), cap = width / 2f;
        thumbPaint.setColor(thumbTint);
        thumbPaint.setStrokeWidth(width);
        thumbPaint.setAlpha(active ? 104 : 43);
        canvas.drawLine(x, start + cap, x, start + bar.length - cap, thumbPaint);
    }

    private boolean onThumb(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            thumbPointer = -1;
            if (!homeThumb || !FeedThumb.hitsGutter(getWidth(), initialRightPadding, thumbGutter, event.getX())) return false;
            FeedThumb bar = thumb();
            float y = event.getY();
            if (!bar.visible() || y < bar.top - dp(4) || y > bar.top + bar.rail + dp(4)) return false;
            // Let the native DOWN abort an existing fling, then cancel its drag state.
            // fling(0) starts a queued animation at the old position and can undo this drag next frame.
            super.onTouchEvent(event);
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.onTouchEvent(cancel);
            cancel.recycle();
            thumbPointer = event.getPointerId(0);
            gesture = null;
            bottomArmed = bottomConsumed = false;
            float start = bar.startForScroll(getScrollY());
            thumbAnchor = (y >= start && y <= start + bar.length) ? y - start : bar.length / 2f;
            scrollTo(getScrollX(), bar.scrollForThumbStart(y - thumbAnchor));
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            emphasizeThumb();
            return true;
        }
        if (thumbPointer == -1) return false;
        int index = event.findPointerIndex(thumbPointer);
        boolean release = action == MotionEvent.ACTION_UP
                || (action == MotionEvent.ACTION_POINTER_UP && event.getActionIndex() == index);
        if (index >= 0 && (action == MotionEvent.ACTION_MOVE || release))
            scrollTo(getScrollX(), thumb().scrollForThumbStart(event.getY(index) - thumbAnchor));
        if (release || action == MotionEvent.ACTION_CANCEL) {
            thumbPointer = -1;
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            if (release && nearTail()) atBottom();
            emphasizeThumb();
        }
        return true;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (!bound()) return super.dispatchTouchEvent(event);
        if (onThumb(event)) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                gesture = new EdgeGesture.Sequence(event.getX(), event.getY(), getScrollY() <= 0);
                shortAtDown = contentScrollRange() == 0;
                bottomArmed = false;
                bottomConsumed = false;
                break;
            case MotionEvent.ACTION_MOVE: {
                var touch = gesture;
                if (touch == null) break;
                if (!bottomConsumed) bottomArmed = touch.upward(event.getX(), event.getY(), touchSlop);
                int oldOffset = getScrollY();
                boolean handled = super.dispatchTouchEvent(event);
                if (gesture == touch) {
                    touch.afterMove(event.getX(), event.getY(), oldOffset, getScrollY(), touchSlop);
                    // Content can already fit the viewport, so onScrollChanged may never run.
                    if (bottomArmed && nearTail()) atBottom();
                }
                return handled;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                gesture = null;
                bottomArmed = false;
                break;
            case MotionEvent.ACTION_UP: {
                var touch = gesture;
                gesture = null;
                if (touch != null) {
                    if (refresh != null && touch.pullReady(event.getX(), event.getY(), dp(62), getScrollY() <= 0)) {
                        bottomArmed = false;
                        cancelNativeTouch(event);
                        pulling = true;
                        try { refresh.run(); } finally { pulling = false; }
                        return true;
                    }
                    boolean upward = touch.upward(event.getX(), event.getY(), touchSlop);
                    bottomArmed = upward && !bottomConsumed;
                    if (bottomArmed && nearTail()) atBottom();
                    if (shortAtDown && bottomConsumed && upward) {
                        // There was no native scroll to cancel the child's click on this gesture.
                        cancelNativeTouch(event);
                        return true;
                    }
                }
                break;
            }
            default:
                break;
        }
        return super.dispatchTouchEvent(event);
    }

    private void cancelNativeTouch(MotionEvent event) {
        MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        try { super.dispatchTouchEvent(cancel); } finally { cancel.recycle(); }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        return super.onTouchEvent(event) || bound();
    }

    @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
        super.onScrollChanged(x, y, oldX, oldY);
        if (homeThumb) emphasizeThumb();
        if (bottomArmed && y > oldY && nearTail()) atBottom();
    }

    private void atBottom() {
        if (!bound() || more == null || bottomConsumed) return;
        bottomConsumed = true;
        bottomArmed = false;
        Runnable action = more;
        post(() -> { if (bound() && more == action && nearTail()) action.run(); });
    }
}
