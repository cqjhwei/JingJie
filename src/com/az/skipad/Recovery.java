package com.az.skipad;

import java.util.HashSet;
import java.util.Set;

/** Decision logic independent of Android. Only the user's own component may be added. */
final class Recovery {
    static final String FULL = "com.az.skipad/com.az.skipad.SkipAdService";
    static final String SHORT = "com.az.skipad/.SkipAdService";
    static final int[] DELAYS = {30,90};
    static boolean inWindow(long start, long now, int saved, int boot) {
        return start >= 0 && now >= start && now - start <= 150000L && boot >= 0 && saved == boot;
    }
    static boolean listed(String raw) {
        if (raw != null) for (String e : raw.split(":")) {
            if (FULL.equals(e) || SHORT.equals(e)) return true;
        }
        return false;
    }
    static String merge(String raw) {
        if (listed(raw)) return raw;
        if (raw == null || raw.isEmpty()) return FULL;
        return raw + (raw.endsWith(":") ? "" : ":") + FULL;
    }
    static Set<String> others(String raw) {
        Set<String> r = new HashSet<>();
        if (raw != null) for (String e : raw.split(":")) {
            if (e.isEmpty() || FULL.equals(e) || SHORT.equals(e)) continue;
            int i = e.indexOf("/.");
            if (i>0) e = e.substring(0,i+1) + e.substring(0,i) + e.substring(i+1);
            r.add(e);
        }
        return r;
    }
    static final class State {
        final String list;
        final boolean listed,master,bound,granted,readable;
        State(String raw,boolean master,boolean bound,boolean granted,boolean readable) {
            list=raw; listed=listed(raw); this.master=master; this.bound=bound;
            this.granted=granted; this.readable=readable;
        }
        boolean running(){return readable && listed && master && bound;}
        String detail(){
            return "直写权限 " + (granted?"已授予":"未授予") + (readable?
                " · 名单 "+(listed?"在":"不在")+" · 总开关 "+(master?"开":"关"):" · 设置不可读")
                + " · 服务 "+(bound?"已绑定":"未绑定");
        }
    }
    interface Store {
        State read();
        boolean permitted();
        boolean writeList(String value);
        boolean enableMaster();
    }
    enum Result {
        ACTIVE("运行中"), PENDING("已启用，等待系统绑定"), OFF("仅检查，未写入"),
        DENIED("缺少直写权限"), UNREADABLE("设置暂不可读"), LIST_FAILED("名单写入失败"),
        MASTER_FAILED("总开关写入失败"), CHANGED("读回不一致，已停止修改"), BLOCKED("系统拒绝修改");
        final String text;
        Result(String text){this.text=text;}
    }
    static Result reconcile(Store store) {
        try {
            State first=store.read();
            if (!first.readable) return Result.UNREADABLE;
            if (first.running()) return Result.ACTIVE;
            if (first.listed && first.master) return Result.PENDING;
            if (!store.permitted()) return Result.OFF;
            if (!first.granted) return Result.DENIED;
            // Settings has no atomic compare-and-set. Merge the latest value and verify each change.
            State s=store.read();
            if (!s.readable) return Result.UNREADABLE;
            if (!s.granted) return Result.DENIED;
            if ((first.listed && !s.listed)||(first.master && !s.master)) return Result.CHANGED;
            Set<String> before=others(s.list);
            boolean masterWasOn=s.master;
            if (!s.listed) {
                if (!store.permitted()) return Result.OFF;
                if (!store.writeList(merge(s.list))) return Result.LIST_FAILED;
                s=store.read();
                if (!s.readable || !s.listed || !others(s.list).containsAll(before)
                        || (masterWasOn && !s.master)) return Result.CHANGED;
            }
            if (!s.master) {
                State t=store.read();
                if(!t.readable || !t.listed || !others(t.list).containsAll(before)) return Result.CHANGED;
                if(!t.granted) return Result.DENIED;
                if(!store.permitted()) return Result.OFF;
                if(!t.master && !store.enableMaster()) return Result.MASTER_FAILED;
            }
            State after=store.read();
            if (!after.readable || !after.listed || !after.master ||
                    !others(after.list).containsAll(before)) return Result.CHANGED;
            return after.running()?Result.ACTIVE:Result.PENDING;
        } catch(SecurityException e){return Result.BLOCKED;}
        catch(RuntimeException e){return Result.UNREADABLE;}
    }
    interface Probe {
        boolean granted();
        void pause(int millis) throws InterruptedException;
    }
    static boolean awaitGrant(Probe p) throws InterruptedException {
        int seen=0;
        for (int delay:new int[]{0,80,160,320,640,800,800}) {
            if(delay>0) p.pause(delay);
            seen=p.granted()?seen+1:0;
            if(seen>=2) return true;
        }
        return false;
    }
    private Recovery(){}
}
