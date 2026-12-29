package org.rivulet.tv;

import org.junit.Test;
import static org.junit.Assert.*;

public class MotionTest {
    @Test public void menuReversesWithoutJumping() {
        Motion panel=new Motion(0);
        panel.move(1,100,240);
        assertEquals(0f,panel.value(100),0);
        float halfway=panel.value(220);
        assertEquals(.875f,halfway,.0001f);
        panel.move(0,220,180);
        assertEquals(halfway,panel.value(220),0);
        assertTrue(panel.value(240)<halfway);
        assertEquals(0f,panel.value(400),0);
        assertFalse(panel.active(400));
    }
    @Test public void repeatedKeysNeverAccumulateAnAnimationQueue() {
        Motion x=new Motion(0);
        for (int i=1;i<=25;i++) {
            long t=i*30;
            float current=x.value(t);
            x.move(i,t,170);
            assertEquals(current,x.value(t),.0001f);
            assertTrue(current>=0 && current<=i);
        }
        assertEquals(25f,x.value(920),0);
        assertFalse(x.active(920));
        x.move(0,921,0);
        assertEquals(0f,x.value(921),0);
    }
    @Test public void visualOffsetsKeepLastCardVisible() {
        assertEquals(0,Motion.firstColumn(3,10));
        assertEquals(0,Motion.firstColumn(4,5));
        assertEquals(1,Motion.firstColumn(4,10));
        assertEquals(5,Motion.firstColumn(9,10));
        assertEquals(634,Motion.shelfTop(-1,false),0);
        assertEquals(301,Motion.shelfTop(0,false),0);
        assertEquals(301,Motion.shelfTop(7,false)+7*213,0);
    }
}
