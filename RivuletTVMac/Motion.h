// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
#ifndef RIVULET_MOTION_H
#define RIVULET_MOTION_H

// Sampling the previous motion on retarget keeps rapid direction changes continuous.
// All values are in design units. The clock comes from CACurrentMediaTime.
typedef struct { double start, end, began, duration; } RVMotion;

static inline int RVActive(RVMotion m, double time) {
    return m.start != m.end && m.duration > 0 && time < m.began + m.duration;
}

static inline double RVSample(RVMotion m, double time) {
    if (!RVActive(m,time)) return m.end;
    if (time <= m.began) return m.start;
    double left = 1 - (time-m.began)/m.duration;
    return m.end + (m.start-m.end)*left*left*left;
}

static inline void RVMove(RVMotion *m, double target, double duration, double time) {
    *m = (RVMotion){RVSample(*m,time),target,time,duration};
}
#endif
