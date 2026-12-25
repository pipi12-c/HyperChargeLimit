package com.chargelimit.app;

/** Plain JVM checks for the logic that does not need a phone. */
public final class ChargeTest {
    private static int checks;

    /** Behaves like the measured phone: protection on means no charging at or above 80%. */
    private static final class FakePhone implements ChargeController.Phone {
        int level = 85;
        int mode = 2;
        boolean plugged = true;
        boolean readable = true;
        boolean writable = true;
        boolean protectionWorks = true;
        int writes;
        int redundantWrites;

        boolean systemHolds;

        /** Once the system stops at 80% it is assumed to wait until 75% before charging again. */
        boolean charging() {
            if (mode != 2 || level <= 75) systemHolds = false;
            else if (level >= 80) systemHolds = true;
            return plugged && level < 100 && (!systemHolds || !protectionWorks);
        }

        public BatteryInfo battery() { return readable ? new BatteryInfo(level, 2, 300, plugged) : null; }
        public int currentMa() { return charging() ? -770 : 0; }
        public int mode() { return mode; }
        public boolean setMode(int m) {
            if (!writable) return false;
            writes++;
            if (m == mode) redundantWrites++;
            mode = m;
            return true;
        }
    }

    public static void main(String[] args) {
        parsesRealDump();
        holdsCustomLimit();
        limitOf80LeavesItToTheSystem();
        staysProtectedWhenUnplugged();
        fullOnce();
        noLimit();
        raisingLimitCharges();
        restoresOriginal();
        reportsProblems();
        selfTest();
        System.out.println("OK, " + checks + " checks passed");
    }

    private static void parsesRealDump() {
        // Captured from the target phone (2510DRK44C).
        String dump = "Current Battery Service state:\n  AC powered: true\n  USB powered: false\n"
                + "  Wireless powered: false\n  Dock powered: false\n  Max charging current: 900000\n"
                + " Time when the latest updated value of the Max charging current was sent via battery changed broadcast: +12d14h46m53s725ms\n"
                + "  Charge counter: 5265000\n  status: 2\n  health: 2\n  present: true\n  level: 91\n  scale: 100\n"
                + "  voltage: 4257\n  temperature: 355\n  technology: Li-poly\n  Charging state: 0\n"
                + "  Charging policy: 0\n  Capacity level: 4\n";
        BatteryInfo b = BatteryInfo.parse(dump);
        check(b.level == 91 && b.status == 2 && b.powered && b.temperatureTenths == 355, "real dump");
        check(BatteryInfo.parse("Can't find service: battery") == null, "bad dump");
        check(BatteryInfo.parse("") == null, "empty dump");
        check(!BatteryInfo.parse(dump.replace("AC powered: true", "AC powered: false")).powered, "unplugged");
        check(BatteryInfo.parse(dump.replace("\n", "\r\n")).level == 91, "CRLF");
    }

    /** Runs a long simulated charge for every limit and checks where the level ends up. */
    private static void holdsCustomLimit() {
        for (int limit = 80; limit < 100; limit++) {
            FakePhone p = new FakePhone();
            p.level = 40;
            ChargeController c = on(p, limit);
            boolean reached = false;
            for (int i = 0; i < 400; i++) {
                c.step();
                if (p.charging()) p.level++;
                else if (i % 5 == 0) p.level--;
                reached |= p.level == limit;
                check(p.level <= limit, "never above " + limit);
                if (reached) check(p.level >= limit - 1, "stays within 1% of " + limit);
            }
            check(reached && !c.isIneffective(), "reaches " + limit);
            check(p.redundantWrites == 0, "writes only real changes");
        }
    }

    private static void limitOf80LeavesItToTheSystem() {
        FakePhone p = new FakePhone();
        ChargeController c = on(p, 80);
        for (p.level = 60; p.level <= 80; p.level++) {
            c.step();
            check(p.mode == 2, "protection stays on");
        }
        check(p.writes == 0, "no writes on the way up");
        p.level = 79;
        c.step();
        check(p.mode == 0, "tops up after reaching 80");
    }

    private static void staysProtectedWhenUnplugged() {
        FakePhone p = new FakePhone();
        ChargeController c = on(p, 90);
        c.step();
        check(p.mode == 0, "charges above 80");
        p.plugged = false;
        c.step();
        check(p.mode == 2, "protection is back after unplugging");
        p.level = 88;
        p.plugged = true;
        c.step();
        check(p.mode == 0, "a new plug-in charges up to the limit again");
        p.level = 95;
        c.step();
        check(p.mode == 2 && c.isHolding(), "stops at once when already above the limit");
    }

    private static void fullOnce() {
        FakePhone p = new FakePhone();
        ChargeController c = on(p, 90);
        p.level = 90;
        c.step();
        c.setFullOnce(true);
        c.step();
        check(p.mode == 0 && !c.isHolding(), "full once charges on");
        p.level = 100;
        c.step();
        check(p.mode == 0 && c.isFullOnce(), "stays full while plugged");
        p.plugged = false;
        c.step();
        p.plugged = true;
        p.level = 96;
        c.step();
        check(!c.isFullOnce() && p.mode == 2, "the limit is back on the next charge");
        c = on(p, 80);
        c.setFullOnce(true);
        c.step();
        check(p.mode == 0, "full once also works with a limit of 80");
    }

    private static void noLimit() {
        FakePhone p = new FakePhone();
        ChargeController c = on(p, 100);
        p.level = 100;
        c.step();
        check(p.mode == 0 && !c.isHolding(), "100 means no limit");
    }

    private static void raisingLimitCharges() {
        FakePhone p = new FakePhone();
        ChargeController c = on(p, 85);
        c.step();
        check(p.mode == 2, "holds at 85");
        c.configure(true, 87, 2);
        c.step();
        check(p.mode == 0, "charges on after raising the limit");
    }

    private static void restoresOriginal() {
        FakePhone p = new FakePhone();
        p.mode = 1;
        ChargeController c = new ChargeController(p);
        c.step();
        check(p.mode == 1, "does nothing before it is configured");
        c.configure(true, 90, 1);
        c.step();
        check(p.mode == 0, "in use");
        c.configure(false, 90, 1);
        check(p.mode == 1, "turning it off restores the user's mode");
        c.step();
        check(p.mode == 1, "and leaves it alone");
        c.configure(true, 90, 1);
        c.step();
        c.close();
        check(p.mode == 1, "closing restores it too");
        p.mode = 2;
        c.configure(false, 90, -1);
        check(p.mode == 2, "nothing to restore");
    }

    private static void reportsProblems() {
        FakePhone p = new FakePhone();
        ChargeController c = on(p, 90);
        c.step();
        p.readable = false;
        c.step();
        c.step();
        check(p.mode == 0, "tolerates two bad readings");
        c.step();
        check(p.mode == 2, "falls back to the system limit");
        p.readable = true;
        p.writable = false;
        c.step();
        check(c.isWriteFailed(), "reports a refused setting");
        p.writable = true;
        c.step();
        check(!c.isWriteFailed(), "recovers");

        p.protectionWorks = false;
        p.level = 90;
        c.step();
        p.level = 91;
        c.step();
        check(!c.isIneffective(), "one percent is tolerated");
        p.level = 92;
        c.step();
        check(c.isIneffective(), "reports that charging goes on");
        p.plugged = false;
        c.step();
        check(!c.isIneffective(), "clears after unplugging");
    }

    private static void selfTest() {
        FakePhone p = new FakePhone();
        ChargeController c = new ChargeController(p);
        ChargeController.TestResult r = c.selfTest(ms -> {});
        check(r.ok && r.text.contains("770 mA 变为 0 mA") && p.mode == 2, "works and restores: " + r.text);
        p.protectionWorks = false;
        check(!c.selfTest(ms -> {}).ok && p.mode == 2, "no effect");
        p.writable = false;
        check(!c.selfTest(ms -> {}).ok, "refused");
        p.level = 70;
        check(c.selfTest(ms -> {}).text.contains("70%"), "too low to test");
        p.plugged = false;
        check(!c.selfTest(ms -> {}).ok, "unplugged");
    }

    private static ChargeController on(FakePhone p, int limit) {
        ChargeController c = new ChargeController(p);
        c.configure(true, limit, 2);
        return c;
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
}
