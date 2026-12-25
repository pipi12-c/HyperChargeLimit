package com.chargelimit.app;

/** The range of settings this method can support. */
final class ChargePolicy {
    /** HyperOS stops at this level when its own battery protection is on; we cannot go lower. */
    static final int SYSTEM_LIMIT = 80;
    static final int MAX_LIMIT = 100;

    private ChargePolicy() {}

    static int clampLimit(int limit) {
        return Math.max(SYSTEM_LIMIT, Math.min(MAX_LIMIT, limit));
    }
}
