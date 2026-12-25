package com.chargelimit.app;

/**
 * Turns HyperOS's own battery protection on and off to hold a custom level.
 *
 * With protection on, the phone does not charge while it is at or above 80%. So to stop at 90%, for
 * example, protection is switched off on the way from 80% to 90% and back on at 90%. As soon as the
 * level drops below 90% it is topped up again, so the phone stays within 1% of the limit. Protection is
 * on the rest of the time: if this process dies, the phone usually falls back to the 80% limit.
 */
final class ChargeController {
    interface Phone {
        /** Null when it cannot be read. */
        BatteryInfo battery();
        int currentMa();
        int mode();
        /** Returns true when the system kept the new value. */
        boolean setMode(int mode);
    }

    interface Sleeper { void sleep(long ms); }

    static final class TestResult {
        final boolean ok;
        final String text;

        TestResult(boolean ok, String text) {
            this.ok = ok;
            this.text = text;
        }
    }

    static final int MODE_OFF = 0;
    static final int MODE_PROTECT = 2;

    /** Protection goes off a little early so that charging does not pause at 80%. */
    private static final int BOOST_FROM = 75;
    private static final int MAX_READ_FAILURES = 3;
    private static final long TEST_STEP_MS = 3_000;
    private static final int TEST_STEPS = 5;

    private final Phone phone;
    private boolean enabled;
    private int limit = ChargePolicy.SYSTEM_LIMIT;
    private int originalMode = -1;
    private boolean fullOnce;
    private boolean fullOnceSawPower;
    private boolean holding;
    /** The limit was reached since the charger was plugged in. */
    private boolean reached;
    private int lowestHeld;
    private boolean ineffective;
    private boolean writeFailed;
    private int readFailures;

    ChargeController(Phone phone) {
        this.phone = phone;
    }

    synchronized void configure(boolean enabled, int limit, int originalMode) {
        if (limit != this.limit) reached = false;
        this.enabled = enabled;
        this.limit = limit;
        this.originalMode = originalMode;
        if (!enabled) {
            fullOnce = false;
            holding = false;
            ineffective = false;
            restoreOriginal();
        }
    }

    synchronized void setFullOnce(boolean on) {
        fullOnce = on;
        fullOnceSawPower = false;
    }

    synchronized void step() {
        if (!enabled) return;
        BatteryInfo b = phone.battery();
        if (b == null) {
            if (++readFailures >= MAX_READ_FAILURES) apply(MODE_PROTECT);
            return;
        }
        readFailures = 0;
        if (fullOnce) {
            if (b.powered) fullOnceSawPower = true;
            else if (fullOnceSawPower) fullOnce = false;
        }

        boolean limited = limit < ChargePolicy.MAX_LIMIT && !fullOnce;
        if (!b.powered || !limited) {
            reached = false;
            ineffective = false;
        }
        boolean wasHolding = holding;
        holding = b.powered && limited && b.level >= limit;
        reached |= holding;

        // The system stops at 80% by itself but may let the level sink well below before it charges
        // again, so with a limit of 80 step in only after the limit was reached once.
        boolean needsHelp = !limited || limit > ChargePolicy.SYSTEM_LIMIT || reached;
        apply(b.powered && b.level >= BOOST_FROM && needsHelp && !holding ? MODE_OFF : MODE_PROTECT);

        if (holding) {
            if (!wasHolding) lowestHeld = b.level;
            lowestHeld = Math.min(lowestHeld, b.level);
            // One percent can be rounding; two means the phone is still charging.
            if (b.level >= lowestHeld + 2) ineffective = true;
        }
    }

    /** Puts the user's own system setting back before this process ends. */
    synchronized void close() {
        if (enabled) restoreOriginal();
        enabled = false;
    }

    /** Compares the charging current with protection off and on, then puts the setting back. */
    synchronized TestResult selfTest(Sleeper sleeper) {
        BatteryInfo b = phone.battery();
        if (b == null) return new TestResult(false, "读不到电量信息。");
        if (!b.powered) return new TestResult(false, "请先插上充电器再测试。");
        if (b.level <= ChargePolicy.SYSTEM_LIMIT || b.level >= 98) {
            return new TestResult(false, "电量在 81%–97% 之间才能测试，现在是 " + b.level + "%。");
        }
        int before = phone.mode();
        int charging = 0;
        int held = Integer.MAX_VALUE;
        try {
            if (!phone.setMode(MODE_OFF)) return new TestResult(false, "系统不允许修改充电保护设置。");
            for (int i = 0; i < TEST_STEPS && charging < 300; i++) {
                sleeper.sleep(TEST_STEP_MS);
                charging = Math.max(charging, Math.abs(phone.currentMa()));
            }
            phone.setMode(MODE_PROTECT);
            for (int i = 0; i < TEST_STEPS && held > 50; i++) {
                sleeper.sleep(TEST_STEP_MS);
                held = Math.min(held, Math.abs(phone.currentMa()));
            }
        } finally {
            phone.setMode(before);
        }
        String numbers = "充电电流从 " + charging + " mA 变为 " + held + " mA。";
        if (charging < 100) return new TestResult(false, "手机没有正常充电，测不出结果。" + numbers);
        if (held > charging / 5) return new TestResult(false, "这台手机没有停止充电。" + numbers);
        return new TestResult(true, "可以停充，" + numbers);
    }

    synchronized boolean isHolding() { return holding; }
    synchronized boolean isIneffective() { return ineffective; }
    synchronized boolean isWriteFailed() { return writeFailed; }
    synchronized boolean isFullOnce() { return fullOnce; }

    private void restoreOriginal() {
        if (originalMode >= 0) apply(originalMode);
    }

    private void apply(int mode) {
        writeFailed = phone.mode() != mode && !phone.setMode(mode);
    }
}
