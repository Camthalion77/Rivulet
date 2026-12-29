#include "../Motion.h"
#include <assert.h>
#include <stdio.h>
#include <math.h>

int main(void) {
    RVMotion panel = {0};
    RVMove(&panel,1,.25,5);
    assert(RVSample(panel,5) == 0 && RVActive(panel,5));
    assert(fabs(RVSample(panel,5.125)-.875) < 1e-8);
    double middle = RVSample(panel,5.08);
    RVMove(&panel,0,.2,5.08);
    assert(RVSample(panel,5.08) == middle);
    assert(RVSample(panel,5.18) < middle && RVSample(panel,5.18) > 0);
    assert(RVSample(panel,5.30) == 0 && !RVActive(panel,5.30));
    RVMove(&panel,1,0,9);
    assert(RVSample(panel,9) == 1 && !RVActive(panel,9));
    for (int i=0;i<50;i++) {
        double clock=10+i*.025, prev=RVSample(panel,clock);
        RVMove(&panel,i%2,.16,clock);
        assert(RVSample(panel,clock)==prev && prev>=0 && prev<=1);
    }
    puts("Motion checks passed");
    return 0;
}
