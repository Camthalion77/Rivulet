// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
package org.rivulet.tv;

/** Frame-rate independent movement. A held key continues from the displayed value. */
final class Motion {
    private float from, goal;
    private long start;
    private int duration;

    Motion(float initial) { snap(initial); }

    void snap(float value) {
        from=goal=value;
        duration=0;
    }
    void move(float target, long now, int milliseconds) {
        if (milliseconds<=0) { snap(target); return; }
        if (goal==target) return;
        from=value(now);
        goal=target;
        start=now;
        duration=milliseconds;
    }
    float value(long now) {
        if (!active(now)) return goal;
        if (now<=start) return from;
        float left=1f-(float)(now-start)/duration;
        return goal+(from-goal)*left*left*left;
    }
    boolean active(long now) { return duration>0 && from!=goal && now-start<duration; }
    static int firstColumn(int column,int size) {
        return Math.max(0,Math.min(column-3, size-5));
    }
    static float shelfTop(int row,boolean detail) {
        return row<0 ? (detail?661:634) : 301-213*row;
    }
}
