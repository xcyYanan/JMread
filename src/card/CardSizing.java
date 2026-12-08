package com.local.litereader.perf;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;

public final class CardSizing {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private CardSizing() { }
    private static CardGeometry geometry(Context ctx) {
        var c=ctx.getResources().getConfiguration();
        return new CardGeometry(c.screenWidthDp,c.fontScale);
    }
    private static int px(Context c,int dp) { return Math.round(dp*c.getResources().getDisplayMetrics().density); }
    public static int gutter(Context c) { return px(c,geometry(c).gutter()); }
    public static int gap(Context c) { return px(c,geometry(c).cardGap()); }
    public static int pageWidth(Context c) { int limit=geometry(c).pageMax(); return limit < 0 ? MATCH : px(c,limit); }
    public static void shell(View view) {
        var g=geometry(view.getContext());
        int x=px(view.getContext(),g.cardPadX()), y=px(view.getContext(),g.cardPadY());
        view.setPaddingRelative(x,y,x,y);
    }
    private static int size(Context c,int role,boolean height) {
        int w=geometry(c).cover(role);
        return px(c,height ? CardGeometry.coverHeight(w) : w);
    }
    public static int shelfW(Context c) { return size(c,0,false); }
    public static int shelfH(Context c) { return size(c,0,true); }
    public static int listW(Context c) { return size(c,1,false); }
    public static int listH(Context c) { return size(c,1,true); }
    public static int relatedW(Context c) { return size(c,2,false); }
    public static int relatedH(Context c) { return size(c,2,true); }
    public static int detailW(Context c) { return size(c,3,false); }
    public static int detailH(Context c) { return size(c,3,true); }
    public static int previewW(Context c) { return size(c,4,false); }
    public static int previewH(Context c) { return size(c,4,true); }
    private static void touch(Button b,boolean compact) {
        int min=px(b.getContext(),48);
        b.setMinimumHeight(min); b.setMinHeight(min);
        if (compact) {
            b.setSingleLine(false); b.setMaxLines(2);
            int x=px(b.getContext(),4);
            b.setPaddingRelative(x,b.getPaddingTop(),x,b.getPaddingBottom());
        }
    }

    /** Shelf/download card only: preserves the existing views and each action's listener. */
    public static void shelf(LinearLayout card) {
        if (card.getOrientation()!=LinearLayout.HORIZONTAL || card.getChildCount()<2) return;
        shell(card);
        Context context=card.getContext();
        var g=geometry(context);
        View last=card.getChildAt(card.getChildCount()-1);
        if (!(last instanceof Button) && !(last instanceof LinearLayout)) return;
        if (last instanceof Button) touch((Button)last,g.shelveActions());
        if (last instanceof LinearLayout) {
            var group=(LinearLayout)last;
            if (group.getChildCount()==0) return;
            for (int i=0;i<group.getChildCount();i++) if (!(group.getChildAt(i) instanceof Button)) return;
            if (g.shelveActions()) {
                boolean stack=g.stackShelfButtons();
                group.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
                int gap=px(context,6);
                for(int i=0;i<group.getChildCount();i++) {
                    Button b=(Button)group.getChildAt(i); touch(b,true);
                    var lp=new LinearLayout.LayoutParams(stack ? MATCH : 0,WRAP,stack ? 0f : 1f);
                    if (i>0) { if (stack) lp.topMargin=gap; else lp.setMarginStart(gap); }
                    b.setLayoutParams(lp);
                }
            } else {
                for(int i=0;i<group.getChildCount();i++) touch((Button)group.getChildAt(i),false);
            }
        }
        if (!g.shelveActions()) return;
        card.removeView(last);
        var row=new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        while(card.getChildCount()>0) {
            View v=card.getChildAt(0); ViewGroup.LayoutParams params=v.getLayoutParams();
            card.removeViewAt(0); row.addView(v,params);
        }
        card.setOrientation(LinearLayout.VERTICAL); card.setGravity(Gravity.START);
        card.addView(row,new LinearLayout.LayoutParams(MATCH,WRAP));
        var params=new LinearLayout.LayoutParams(MATCH,WRAP); params.topMargin=px(context,10);
        card.addView(last,params);
    }

    public static void detailsActions(LinearLayout group) {
        var g=geometry(group.getContext());
        boolean stack=g.stackAlbumButtons();
        if (stack) group.setOrientation(LinearLayout.VERTICAL);
        for (int i=0;i<group.getChildCount();i++) {
            View view=group.getChildAt(i);
            if (!(view instanceof Button)) continue;
            touch((Button)view,stack);
            if (stack) {
                var lp=new LinearLayout.LayoutParams(MATCH,WRAP);
                if (i>0) lp.topMargin=px(group.getContext(),8);
                view.setLayoutParams(lp);
            }
        }
    }

    public static void detailsFooter(LinearLayout row) {
        if (row.getChildCount()!=2 || !(row.getChildAt(1) instanceof LinearLayout)) return;
        var controls=(LinearLayout)row.getChildAt(1);
        int min=px(row.getContext(),48);
        for(int i=0;i<controls.getChildCount();i++) {
            View v=controls.getChildAt(i);
            if (!(v instanceof Button)) continue;
            touch((Button)v,false);
            var lp=v.getLayoutParams();
            lp.width=Math.max(min,lp.width); lp.height=Math.max(min,lp.height);
            v.setLayoutParams(lp);
        }
        if (!geometry(row.getContext()).stackAlbumFooter()) return;
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.START);
        row.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(MATCH,WRAP));
        var params=new LinearLayout.LayoutParams(WRAP,WRAP);
        params.topMargin=px(row.getContext(),8);
        controls.setLayoutParams(params);
    }
}
