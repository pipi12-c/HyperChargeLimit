package com.chargelimit.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import rikka.shizuku.Shizuku;

/** The app's single connection to ControlService. Listeners run on the main thread. */
final class ControlLink implements ServiceConnection {
    enum State { SHIZUKU_DOWN, NEED_PERMISSION, CONNECTING, READY }

    /** Raise together with versionCode so Shizuku replaces a service left from an older build. */
    private static final int SERVICE_VERSION = 3;
    private static final int PERMISSION_REQUEST = 1;

    private static ControlLink instance;

    private final Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler worker;
    private final Shizuku.UserServiceArgs args;
    private final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();

    private volatile IChargeControl control;
    private volatile State state = State.SHIZUKU_DOWN;
    private volatile Bundle status = Bundle.EMPTY;
    private boolean started;
    /** False after shutdown(), so that losing the service does not start it again. */
    private boolean wanted;

    static synchronized ControlLink get(Context context) {
        if (instance == null) instance = new ControlLink(context.getApplicationContext());
        return instance;
    }

    private ControlLink(Context app) {
        prefs = new Prefs(app);
        HandlerThread thread = new HandlerThread("control-link");
        thread.start();
        worker = new Handler(thread.getLooper());
        args = new Shizuku.UserServiceArgs(new ComponentName(app, ControlService.class))
                .daemon(true).processNameSuffix("control").debuggable(false).version(SERVICE_VERSION);
    }

    State state() { return state; }
    Bundle status() { return status; }
    void addListener(Runnable r) { listeners.add(r); }
    void removeListener(Runnable r) { listeners.remove(r); }

    /** Main thread. Connects when possible, and again whenever Shizuku comes back. */
    void start() {
        wanted = true;
        if (started) {
            connect();
            return;
        }
        started = true;
        Shizuku.addBinderReceivedListenerSticky(this::connect, main);
        Shizuku.addBinderDeadListener(() -> setState(State.SHIZUKU_DOWN), main);
        Shizuku.addRequestPermissionResultListener((code, result) -> connect(), main);
        connect();
    }

    void requestPermission() {
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST);
        } catch (RuntimeException e) {
            setState(State.SHIZUKU_DOWN);
        }
    }

    private void connect() {
        if (!wanted) return;
        IChargeControl c = control;
        if (c != null && c.asBinder().isBinderAlive()) {
            setState(State.READY);
            return;
        }
        try {
            if (!Shizuku.pingBinder()) {
                setState(State.SHIZUKU_DOWN);
            } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                setState(State.NEED_PERMISSION);
            } else {
                setState(State.CONNECTING);
                Shizuku.bindUserService(args, this);
            }
        } catch (RuntimeException e) {
            setState(State.SHIZUKU_DOWN);
        }
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        if (!wanted || binder == null || !binder.pingBinder()) return;
        control = IChargeControl.Stub.asInterface(binder);
        setState(State.READY);
        pushConfig();
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        control = null;
        status = Bundle.EMPTY;
        connect();
    }

    void pushConfig() {
        run(c -> {
            boolean on = prefs.enabled();
            if (on && prefs.originalMode() < 0) prefs.setOriginalMode(c.currentMode());
            c.configure(on, prefs.limit(), prefs.originalMode());
            if (!on) prefs.setOriginalMode(-1);
            status = c.tick();
        });
    }

    void refresh() {
        run(c -> status = c.tick());
    }

    void setFullOnce(boolean on) {
        run(c -> {
            c.setFullOnce(on);
            status = c.tick();
        });
    }

    /** Takes up to half a minute; the result arrives on the main thread, or null when it failed. */
    void selfTest(Consumer<Bundle> done) {
        query(IChargeControl::selfTest, done);
    }

    void diagnose(Consumer<String> done) {
        query(IChargeControl::diagnose, done);
    }

    /** Ends the shell process, which first puts the system's own setting back. */
    void shutdown() {
        wanted = false;
        if (control == null) return;
        control = null;
        status = Bundle.EMPTY;
        try {
            Shizuku.unbindUserService(args, this, true);
        } catch (RuntimeException ignored) {
            // Shizuku is already gone.
        }
    }

    private interface Call { void on(IChargeControl c) throws RemoteException; }

    private interface Query<T> { T on(IChargeControl c) throws RemoteException; }

    private void run(Call call) {
        worker.post(() -> {
            IChargeControl c = control;
            if (c != null) {
                try {
                    call.on(c);
                } catch (RemoteException | RuntimeException e) {
                    status = Bundle.EMPTY;
                }
            }
            main.post(this::notifyListeners);
        });
    }

    private <T> void query(Query<T> query, Consumer<T> done) {
        worker.post(() -> {
            T result = null;
            IChargeControl c = control;
            if (c != null) {
                try {
                    result = query.on(c);
                } catch (RemoteException | RuntimeException ignored) {
                    // Reported to the caller as null.
                }
            }
            T value = result;
            main.post(() -> done.accept(value));
        });
    }

    private void setState(State s) {
        state = s;
        if (s != State.READY) status = Bundle.EMPTY;
        notifyListeners();
    }

    private void notifyListeners() {
        for (Runnable r : listeners) r.run();
    }
}
