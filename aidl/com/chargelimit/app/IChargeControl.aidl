package com.chargelimit.app;

import android.os.Bundle;

interface IChargeControl {
    // Shizuku calls this fixed id when it removes the user service.
    void destroy() = 16777114;

    // originalMode is the system setting to put back when the limit is off, or -1 for none.
    void configure(boolean enabled, int limit, int originalMode) = 1;
    void setFullOnce(boolean on) = 2;
    Bundle tick() = 3;
    Bundle selfTest() = 4;
    String diagnose() = 5;
    int currentMode() = 6;
}
