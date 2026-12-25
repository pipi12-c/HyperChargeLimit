package com.chargelimit.app;

import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Runs in a separate process that Shizuku starts with shell rights. It keeps enforcing the limit
 * even when the system kills the app itself.
 */
public final class ControlService extends IChargeControl.Stub implements ChargeController.Phone {
    static final String KEY_HOLDING = "holding";
    static final String KEY_INEFFECTIVE = "ineffective";
    static final String KEY_WRITE_FAILED = "writeFailed";
    static final String KEY_FULL_ONCE = "fullOnce";
    static final String KEY_OK = "ok";
    static final String KEY_TEXT = "text";

    /** Xiaomi's security app watches this setting: 0 off, 1 smart, 2 always stop at 80%. */
    private static final String MODE_KEY = "security_pc_secure_protect_mode_key";
    private static final int DEFAULT_MODE = 1;
    private static final long POLL_MS = 30_000;

    private final ChargeController controller = new ChargeController(this);
    private final Handler handler;

    /** Created by Shizuku. */
    public ControlService() {
        HandlerThread thread = new HandlerThread("charge-loop");
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(this::loop);
    }

    private void loop() {
        controller.step();
        handler.postDelayed(this::loop, POLL_MS);
    }

    @Override public void destroy() {
        controller.close();
        System.exit(0);
    }

    @Override public void configure(boolean enabled, int limit, int originalMode) {
        controller.configure(enabled, limit, originalMode);
    }

    @Override public void setFullOnce(boolean on) {
        controller.setFullOnce(on);
    }

    @Override public Bundle tick() {
        controller.step();
        Bundle b = new Bundle();
        b.putBoolean(KEY_HOLDING, controller.isHolding());
        b.putBoolean(KEY_INEFFECTIVE, controller.isIneffective());
        b.putBoolean(KEY_WRITE_FAILED, controller.isWriteFailed());
        b.putBoolean(KEY_FULL_ONCE, controller.isFullOnce());
        return b;
    }

    @Override public Bundle selfTest() {
        ChargeController.TestResult r = controller.selfTest(SystemClock::sleep);
        Bundle b = new Bundle();
        b.putBoolean(KEY_OK, r.ok);
        b.putString(KEY_TEXT, r.text);
        return b;
    }

    @Override public String diagnose() {
        return "model: " + Build.MODEL + " (" + Build.DEVICE + ")\n"
                + "system: " + Build.VERSION.INCREMENTAL + ", Android " + Build.VERSION.RELEASE + "\n"
                + "mode: " + exec("settings", "get", "secure", MODE_KEY)
                + "smartchg: " + exec("getprop", "persist.vendor.smartchg")
                + "current: " + currentMa() + " mA\n\n"
                + exec("dumpsys", "-t", "5", "battery");
    }

    @Override public int currentMode() {
        return mode();
    }

    @Override public BatteryInfo battery() {
        return BatteryInfo.parse(exec("dumpsys", "-t", "5", "battery"));
    }

    @Override public int currentMa() {
        return toInt(exec("cmd", "battery", "get", "-f", "current_now"), 0) / 1000;
    }

    @Override public int mode() {
        return toInt(exec("settings", "get", "secure", MODE_KEY), DEFAULT_MODE);
    }

    @Override public boolean setMode(int mode) {
        exec("settings", "put", "secure", MODE_KEY, String.valueOf(mode));
        return mode() == mode;
    }

    private static int toInt(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String exec(String... command) {
        Process p = null;
        try {
            p = new ProcessBuilder(command).redirectErrorStream(true).start();
            p.getOutputStream().close();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            try (InputStream in = p.getInputStream()) {
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            }
            return out.toString("UTF-8");
        } catch (IOException e) {
            return "";
        } finally {
            if (p != null) p.destroy();
        }
    }
}
