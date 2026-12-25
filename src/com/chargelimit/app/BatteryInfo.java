package com.chargelimit.app;

/** One battery reading, parsed from "dumpsys battery". */
final class BatteryInfo {
    static final int CHARGING = 2;
    static final int FULL = 5;

    final int level;
    final int status;
    final int temperatureTenths;
    final boolean powered;

    BatteryInfo(int level, int status, int temperatureTenths, boolean powered) {
        this.level = level;
        this.status = status;
        this.temperatureTenths = temperatureTenths;
        this.powered = powered;
    }

    /** Returns null when the level or status is missing. */
    static BatteryInfo parse(String dump) {
        if (dump == null) return null;
        int level = -1, scale = 100, status = -1, temperature = 0;
        boolean powered = false;
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            int colon = line.indexOf(": ");
            if (colon < 0) continue;
            String key = line.substring(0, colon);
            String value = line.substring(colon + 2).trim();
            switch (key) {
                case "AC powered":
                case "USB powered":
                case "Wireless powered":
                case "Dock powered":
                    powered |= Boolean.parseBoolean(value);
                    break;
                case "level": level = toInt(value, -1); break;
                case "scale": scale = toInt(value, 100); break;
                case "status": status = toInt(value, -1); break;
                case "temperature": temperature = toInt(value, 0); break;
                default: break;
            }
        }
        if (level < 0 || status < 0 || scale <= 0) return null;
        return new BatteryInfo(level * 100 / scale, status, temperature, powered);
    }

    private static int toInt(String value, int fallback) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
