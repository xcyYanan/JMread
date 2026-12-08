package com.local.litereader.perf;

import java.util.ArrayDeque;

/** Only in-activity pages belong here. Reader/detail activities keep the Android back stack. */
final class BackHistory {
    static final Page HOME=new Page("home","",0);
    static final class Page {
        final String tab, value;
        final int mode;
        Page(String tab,String value,int mode) { this.tab=tab;this.value=value==null?"":value;this.mode=mode; }
        boolean same(Page next) { return tab.equals(next.tab)&&value.equals(next.value)&&mode==next.mode; }
    }
    enum Action { PAGE,WARN,EXIT }
    static final class Decision {
        final Action action; final Page page;
        Decision(Action action,Page page){this.action=action;this.page=page;}
    }
    private final ArrayDeque<Page> stack=new ArrayDeque<>();
    private Page current=HOME;
    private long pressed=-1;
    Page current(){return current;}
    void sync(Page actual){if(current.tab.equals(actual.tab)) current=actual;}
    void cancelExit(){pressed=-1;}
    void advance(Page destination) {
        cancelExit();
        if (destination.tab.equals("home")) stack.clear();
        else if (!current.same(destination)) {
            stack.push(current);
            if (stack.size()>24) stack.removeLast();
        }
        current=destination;
    }
    Decision back(long now) {
        if (!current.tab.equals("home")) {
            cancelExit(); current=stack.isEmpty()?HOME:stack.pop();
            return new Decision(Action.PAGE,current);
        }
        if (pressed>=0&&now-pressed<=2000) { cancelExit();return new Decision(Action.EXIT,null); }
        pressed=now;
        return new Decision(Action.WARN,null);
    }
}
