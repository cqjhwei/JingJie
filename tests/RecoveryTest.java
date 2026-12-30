package com.az.skipad;

import org.junit.Test;
import static org.junit.Assert.*;

public class RecoveryTest {
    static final String OTHER="org.reader/.Service";
    static class Store implements Recovery.Store {
        String list=OTHER;
        boolean allowed=true, permitted=true, readable=true, master, bound;
        int writes,reads;
        public Recovery.State read(){ reads++; return new Recovery.State(list,master,bound,allowed,readable); }
        public boolean permitted(){return permitted;}
        public boolean writeList(String s){writes++;list=s;return true;}
        public boolean enableMaster(){writes++;master=true;return true;}
    }
    @Test public void exactOwnComponent(){
        assertTrue(Recovery.listed(OTHER+":"+Recovery.SHORT));
        assertFalse(Recovery.listed(Recovery.FULL+"Backup"));
        assertFalse(Recovery.listed("other/.SkipAdService"));
        assertEquals(Recovery.FULL,Recovery.merge(null));
        assertEquals(OTHER+":"+Recovery.FULL,Recovery.merge(OTHER+":"));
        assertEquals(Recovery.SHORT,Recovery.merge(Recovery.SHORT));
        assertEquals(Recovery.others(OTHER),Recovery.others("org.reader/org.reader.Service:"+Recovery.SHORT));
    }
    @Test public void idempotentUntilBound(){
        Store s=new Store();
        assertEquals(Recovery.Result.PENDING,Recovery.reconcile(s));
        assertEquals(OTHER+":"+Recovery.FULL,s.list);
        assertEquals(Recovery.Result.PENDING,Recovery.reconcile(s));
        s.bound=true;
        assertEquals(Recovery.Result.ACTIVE,Recovery.reconcile(s));
        assertEquals(2,s.writes);
    }
    @Test public void longOrWrongBoot(){
        assertTrue(Recovery.inWindow(3000,153000,45,45));
        assertFalse(Recovery.inWindow(3000,153001,45,45));
        assertFalse(Recovery.inWindow(3000,4000,45,46));
        assertFalse(Recovery.inWindow(3000,4000,-1,-1));
        assertFalse(Recovery.inWindow(3000,2000,45,45));
    }
    @Test public void failClosed(){
        Store s=new Store();
        s.allowed=false;
        assertEquals(Recovery.Result.DENIED,Recovery.reconcile(s));
        s.allowed=true;s.permitted=false;
        assertEquals(Recovery.Result.OFF,Recovery.reconcile(s));
        s.permitted=true;s.readable=false;
        assertEquals(Recovery.Result.UNREADABLE,Recovery.reconcile(s));
        assertEquals(0,s.writes);
    }
    @Test public void preserveLatestOtherService(){
        Store s=new Store(){ public Recovery.State read(){
            if (reads==1) list+=":org.new/.X";
            return super.read();
        }};
        assertEquals(Recovery.Result.PENDING,Recovery.reconcile(s));
        assertEquals(OTHER+":org.new/.X:"+Recovery.FULL,s.list);
    }
    @Test public void stopIfListClobbered(){
        Store s=new Store(){ public boolean writeList(String v){return super.writeList(Recovery.SHORT);} };
        assertEquals(Recovery.Result.CHANGED,Recovery.reconcile(s));
        assertFalse(s.master);
    }
    @Test public void verifyMasterReadback(){
        Store s=new Store(){public boolean enableMaster(){return true;}};
        assertEquals(Recovery.Result.CHANGED,Recovery.reconcile(s));
    }
    @Test public void permissionRevokedDuringOperation(){
        Store s=new Store(){public boolean writeList(String v){allowed=false;return super.writeList(v);}};
        assertEquals(Recovery.Result.DENIED,Recovery.reconcile(s));
        assertFalse(s.master);
    }
    @Test public void stopOnManualDisable(){
        Store s=new Store(){ public Recovery.State read(){
            if(reads==1) list=OTHER; return super.read(); }};
        s.list=Recovery.FULL;
        assertEquals(Recovery.Result.CHANGED,Recovery.reconcile(s));
        assertEquals(0,s.writes);
    }
    @Test public void writeFailures(){
        assertEquals(Recovery.Result.LIST_FAILED,Recovery.reconcile(new Store(){public boolean writeList(String v){return false;}}));
        assertEquals(Recovery.Result.MASTER_FAILED,Recovery.reconcile(new Store(){public boolean enableMaster(){return false;}}));
        assertEquals(Recovery.Result.BLOCKED,Recovery.reconcile(new Store(){public boolean enableMaster(){throw new SecurityException();}}));
    }
    @Test public void grantMustBeStable() throws Exception {
        class Probe implements Recovery.Probe {
            int i;
            public boolean granted(){++i;return i==1 || i>=4;}
            public void pause(int millis){}
        }
        Probe p=new Probe();
        assertTrue(Recovery.awaitGrant(p));assertEquals(5,p.i);
        assertFalse(Recovery.awaitGrant(new Probe(){public boolean granted(){return ++i==1;}}));
    }
}
