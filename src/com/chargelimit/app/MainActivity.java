package com.chargelimit.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    private static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";
    private static final long REFRESH_MS = 3_000;
    private static final int IDLE_MICROAMPS = 50_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable listener = this::render;
    private Prefs prefs;
    private ControlLink link;
    private boolean testing;

    private BatteryGaugeView gauge;
    private TextView levelText;
    private TextView stateText;
    private TextView limitText;
    private TextView shizukuText;
    private TextView testText;
    private Switch enabledSwitch;
    private SeekBar limitBar;
    private Button fullOnceButton;
    private Button shizukuButton;
    private Button testButton;
    private Button copyButton;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.main);
        prefs = new Prefs(this);
        link = ControlLink.get(this);

        gauge = findViewById(R.id.gauge);
        levelText = findViewById(R.id.level);
        stateText = findViewById(R.id.state);
        limitText = findViewById(R.id.limit_text);
        shizukuText = findViewById(R.id.shizuku_text);
        testText = findViewById(R.id.test_text);
        enabledSwitch = findViewById(R.id.enabled);
        limitBar = findViewById(R.id.limit_bar);
        fullOnceButton = findViewById(R.id.full_once);
        shizukuButton = findViewById(R.id.shizuku_button);
        testButton = findViewById(R.id.test_button);
        copyButton = findViewById(R.id.copy_button);

        enabledSwitch.setChecked(prefs.enabled());
        enabledSwitch.setOnCheckedChangeListener((v, on) -> setEnabled(on));
        setupLimitBar();
        fullOnceButton.setOnClickListener(v ->
                link.setFullOnce(!link.status().getBoolean(ControlService.KEY_FULL_ONCE)));
        shizukuButton.setOnClickListener(v -> fixShizuku());
        testButton.setOnClickListener(v -> runTest());
        copyButton.setOnClickListener(v -> copyDiagnostics());
        findViewById(R.id.background_button).setOnClickListener(v -> startActivity(new Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))));
    }

    @Override protected void onStart() {
        super.onStart();
        link.addListener(listener);
        link.start();
        if (prefs.enabled()) LimitService.start(this);
        handler.post(this::poll);
    }

    @Override protected void onStop() {
        handler.removeCallbacksAndMessages(null);
        link.removeListener(listener);
        if (!prefs.enabled() && !testing && !isChangingConfigurations()) link.shutdown();
        super.onStop();
    }

    private void poll() {
        if (testing) render();
        else link.refresh();
        handler.postDelayed(this::poll, REFRESH_MS);
    }

    private void setupLimitBar() {
        limitBar.setMin(ChargePolicy.SYSTEM_LIMIT);
        limitBar.setMax(ChargePolicy.MAX_LIMIT);
        limitBar.setProgress(prefs.limit());
        limitBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int progress, boolean fromUser) {
                if (!fromUser) return;
                prefs.setLimit(progress);
                render();
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {
                link.pushConfig();
            }
        });
    }

    private void setEnabled(boolean on) {
        prefs.setEnabled(on);
        if (on) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 0);
            }
            LimitService.start(this);
        } else {
            LimitService.stop(this);
        }
        link.pushConfig();
        render();
    }

    private void fixShizuku() {
        if (link.state() == ControlLink.State.NEED_PERMISSION) {
            link.requestPermission();
            return;
        }
        Intent open = getPackageManager().getLaunchIntentForPackage(SHIZUKU_PACKAGE);
        if (open == null) toast(R.string.shizuku_missing);
        else startActivity(open);
    }

    private void runTest() {
        testing = true;
        testText.setText(R.string.test_running);
        render();
        link.selfTest(result -> {
            testing = false;
            testText.setText(result == null ? getString(R.string.test_failed)
                    : result.getString(ControlService.KEY_TEXT));
            testText.setTextColor(getColor(result != null && result.getBoolean(ControlService.KEY_OK)
                    ? R.color.accent : R.color.warn));
            render();
        });
    }

    private void copyDiagnostics() {
        link.diagnose(report -> {
            if (report == null) {
                toast(R.string.test_failed);
                return;
            }
            getSystemService(ClipboardManager.class)
                    .setPrimaryClip(ClipData.newPlainText("charge-limit", report));
            toast(R.string.copied);
        });
    }

    private void toast(int text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private void render() {
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = battery == null ? 0 : battery.getIntExtra(BatteryManager.EXTRA_LEVEL, 0);
        int charge = battery == null ? 0 : battery.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
        boolean plugged = battery != null && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        boolean enabled = prefs.enabled();
        int limit = prefs.limit();
        Bundle status = link.status();
        boolean ready = link.state() == ControlLink.State.READY;
        boolean fullOnce = status.getBoolean(ControlService.KEY_FULL_ONCE);

        gauge.set(level, limit, enabled && !fullOnce);
        gauge.setContentDescription(getString(R.string.percent, level));
        levelText.setText(getString(R.string.percent, level));
        stateText.setText(stateLine(status, level, limit, charge, plugged, enabled, ready, fullOnce));
        limitText.setText(limit >= 100 ? getString(R.string.limit_off) : getString(R.string.limit_value, limit));

        fullOnceButton.setEnabled(ready && enabled && !testing);
        fullOnceButton.setText(fullOnce ? R.string.full_once_cancel : R.string.full_once);
        testButton.setEnabled(ready && !testing);
        copyButton.setEnabled(ready && !testing);

        switch (link.state()) {
            case READY: shizukuText.setText(R.string.shizuku_ready); break;
            case CONNECTING: shizukuText.setText(R.string.shizuku_connecting); break;
            case NEED_PERMISSION: shizukuText.setText(R.string.shizuku_permission); break;
            default: shizukuText.setText(R.string.shizuku_down); break;
        }
        shizukuButton.setVisibility(ready ? View.GONE : View.VISIBLE);
        shizukuButton.setText(link.state() == ControlLink.State.NEED_PERMISSION
                ? R.string.shizuku_grant : R.string.shizuku_open);
    }

    private String stateLine(Bundle status, int level, int limit, int charge, boolean plugged,
            boolean enabled, boolean ready, boolean fullOnce) {
        if (enabled && !ready) return getString(R.string.state_not_working);
        if (enabled && status.getBoolean(ControlService.KEY_WRITE_FAILED)) return getString(R.string.state_write_failed);
        if (enabled && status.getBoolean(ControlService.KEY_INEFFECTIVE)) return getString(R.string.state_ineffective);
        if (status.getBoolean(ControlService.KEY_HOLDING)) return getString(R.string.state_holding, limit);
        // HyperOS keeps reporting "charging" while its protection holds the level, so check the current.
        boolean flowing = Math.abs(getSystemService(BatteryManager.class)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)) > IDLE_MICROAMPS;
        if (charge == BatteryManager.BATTERY_STATUS_CHARGING && flowing) {
            return enabled && !fullOnce && limit < 100
                    ? getString(R.string.state_charging_to, limit) : getString(R.string.state_charging);
        }
        if (level >= 100 && plugged) return getString(R.string.state_full);
        return getString(plugged ? R.string.state_plugged : R.string.state_unplugged);
    }
}
