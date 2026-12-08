package com.local.litereader.perf;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.Toast;
import com.local.litereader.android.MainActivity;
import java.util.WeakHashMap;

public final class ScreenFlow {
    private static final WeakHashMap<MainActivity,State> STATES=new WeakHashMap<>();
    private static final class State {
        final BackHistory history=new BackHistory();
        boolean restoring;
    }
    private ScreenFlow(){ }
    private static State state(MainActivity a){return STATES.computeIfAbsent(a,key->new State());}
    private static void snapshot(MainActivity a, State s) {
        if ("search".equals(s.history.current().tab)) {
            s.history.sync(new BackHistory.Page("search",a.f,a.g));
        }
    }
    public static void enter(MainActivity a,String tab,String detail,int mode){
        var s=state(a);
        if (s.restoring) return;
        snapshot(a,s);
        s.history.advance(new BackHistory.Page(tab,detail,mode));
    }
    private static void render(MainActivity a,State s,BackHistory.Page p){
        s.restoring=true;
        try {
            if ("favorites".equals(p.tab)) { a.Q(p.value.isEmpty()?"喜欢":p.value); a.W(); }
            else if ("search".equals(p.tab)) { a.S(p.value,p.mode,!p.value.isEmpty()); a.W(); }
            else a.U(p.tab);
        } finally {s.restoring=false;}
    }
    public static void restore(MainActivity a){
        var s=state(a);snapshot(a,s);render(a,s,s.history.current());
    }
    public static void suspend(MainActivity a){
        var s=STATES.get(a);if(s!=null)s.history.cancelExit();
    }
    public static void forget(MainActivity a){STATES.remove(a);}
    public static void back(MainActivity a) {
        View focused=a.getCurrentFocus();
        if (focused instanceof EditText && imeVisible(a.getWindow().getDecorView())) {
            var imm=a.getSystemService(InputMethodManager.class);
            if (imm!=null) imm.hideSoftInputFromWindow(focused.getWindowToken(),0);
            return;
        }
        var s=state(a);
        var next=s.history.back(SystemClock.elapsedRealtime());
        if (next.action==BackHistory.Action.PAGE) render(a,s,next.page);
        else if (next.action==BackHistory.Action.WARN) Toast.makeText(a,"再按一次返回键退出",Toast.LENGTH_SHORT).show();
        else a.moveTaskToBack(true);
    }

    public static boolean imeVisible(View root) {
        var insets=root.getRootWindowInsets();
        if (Build.VERSION.SDK_INT>=30 && insets!=null) return insets.isVisible(WindowInsets.Type.ime());
        View focused=root.findFocus();
        if (!(focused instanceof EditText)) return false;
        var frame=new Rect();root.getWindowVisibleDisplayFrame(frame);
        if (frame.isEmpty()) return false;
        float density=root.getResources().getDisplayMetrics().density;
        int windowHeight=root.getRootView().getHeight();
        int configured=Math.round(root.getResources().getConfiguration().screenHeightDp*density);
        return Math.max(windowHeight,configured)-frame.height()>Math.round(100*density);
    }
    public static void wireBottom(View root,View bottom) {
        // Android resizes the window; only hide the application's own bottom tabs.
        Runnable update=()->{
            int desired=imeVisible(root)?View.GONE:View.VISIBLE;
            if (bottom.getVisibility()!=desired) bottom.setVisibility(desired);
        };
        root.setOnApplyWindowInsetsListener((view,insets)->{
            update.run(); view.post(update);
            return view.onApplyWindowInsets(insets);
        });
        ViewTreeObserver.OnGlobalLayoutListener listener=update::run;
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View view){
                view.getViewTreeObserver().addOnGlobalLayoutListener(listener);
                view.requestApplyInsets(); update.run();
            }
            @Override public void onViewDetachedFromWindow(View view){
                view.getViewTreeObserver().removeOnGlobalLayoutListener(listener);
                view.removeCallbacks(update);
            }
        });
        if(root.isAttachedToWindow()){
            root.getViewTreeObserver().addOnGlobalLayoutListener(listener);
            root.requestApplyInsets();
        }
    }
}
