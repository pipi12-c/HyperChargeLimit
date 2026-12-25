package com.chargelimit.app;

import android.content.Context;
import android.content.SharedPreferences;

/** The user's settings. */
final class Prefs {
    private final SharedPreferences sp;

    Prefs(Context context) {
        sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    boolean enabled() { return sp.getBoolean("enabled", false); }
    int limit() { return ChargePolicy.clampLimit(sp.getInt("limit", 90)); }
    /** The system's protection mode from before the limit was enabled, or -1. */
    int originalMode() { return sp.getInt("originalMode", -1); }

    void setEnabled(boolean v) { sp.edit().putBoolean("enabled", v).apply(); }
    void setLimit(int v) { sp.edit().putInt("limit", ChargePolicy.clampLimit(v)).apply(); }
    void setOriginalMode(int v) { sp.edit().putInt("originalMode", v).apply(); }
}
