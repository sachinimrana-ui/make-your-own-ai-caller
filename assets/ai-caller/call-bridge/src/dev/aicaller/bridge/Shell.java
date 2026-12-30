package dev.aicaller.bridge;

import android.app.Application;
import android.app.Instrumentation;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.media.AudioManager;
import android.os.Looper;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Scanner;

/** Lets a program started over USB debugging use Android's audio service as the "shell" user. */
final class Shell extends ContextWrapper {
    static final String PKG = "com.android.shell";
    static Shell self;
    private Shell(Context base) { super(base); }
    @Override public String getPackageName() { return PKG; }
    @Override public String getOpPackageName() { return PKG; }
    @Override public AttributionSource getAttributionSource() {
        return new AttributionSource.Builder(android.os.Process.myUid()).setPackageName(PKG).build();
    }
    @Override public Context getApplicationContext() { return this; }

    static AudioManager audio() throws Exception {
        Looper.prepareMainLooper();
        Class<?> at = Class.forName("android.app.ActivityThread");
        Constructor<?> c = at.getDeclaredConstructor();
        c.setAccessible(true);
        Object thread = c.newInstance();
        set(at, "sCurrentActivityThread", null, thread);
        set(at, "mSystemThread", thread, true);
        Class<?> bind = Class.forName("android.app.ActivityThread$AppBindData");
        Constructor<?> bc = bind.getDeclaredConstructor();
        bc.setAccessible(true);
        Object data = bc.newInstance();
        ApplicationInfo info = new ApplicationInfo();
        info.packageName = PKG;
        set(bind, "appInfo", data, info);
        set(at, "mBoundApplication", thread, data);
        Shell shell = new Shell((Context) at.getDeclaredMethod("getSystemContext").invoke(thread));
        self = shell;
        set(at, "mInitialApplication", thread, Instrumentation.newApplication(Application.class, shell));
        Constructor<AudioManager> ac = AudioManager.class.getDeclaredConstructor(Context.class);
        ac.setAccessible(true);
        return ac.newInstance(shell);
    }

    static android.telecom.TelecomManager telecom() throws Exception {
        Constructor<android.telecom.TelecomManager> c = android.telecom.TelecomManager.class.getDeclaredConstructor(Context.class);
        c.setAccessible(true);
        return c.newInstance(self);
    }

    private static void set(Class<?> type, String name, Object target, Object value) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    static String run(String... cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        try (Scanner s = new Scanner(p.getInputStream()).useDelimiter("\\A")) { return s.hasNext() ? s.next() : ""; }
    }
}
