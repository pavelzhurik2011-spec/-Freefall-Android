package com.freefall.agent;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;

import java.io.PrintWriter;
import java.io.StringWriter;

/** Helpers to keep the accessibility service alive on aggressive ROMs (HyperOS / MIUI). */
public class KeepAlive {
    static boolean handlerInstalled;

    /** Record any crash so the next launch can show it (a crashing service gets turned off by the system). */
    public static synchronized void installCrashLogger(Context c) {
        if (handlerInstalled) return;
        handlerInstalled = true;
        final Context app = c.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    StringWriter sw = new StringWriter();
                    e.printStackTrace(new PrintWriter(sw));
                    String s = sw.toString();
                    app.getSharedPreferences("cfg", 0).edit()
                            .putString("lastCrash", s.length() > 3000 ? s.substring(0, 3000) : s)
                            .commit();
                } catch (Throwable ignored) {
                }
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    public static String takeLastCrash(Context c) {
        String s = c.getSharedPreferences("cfg", 0).getString("lastCrash", null);
        if (s != null) c.getSharedPreferences("cfg", 0).edit().remove("lastCrash").apply();
        return s;
    }

    public static boolean canWriteSecure(Context c) {
        return c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    /** If granted WRITE_SECURE_SETTINGS once via adb, turn our accessibility service back on by ourselves. */
    public static boolean tryReenable(Context c) {
        if (Prefs.accessibilityOn(c) || !canWriteSecure(c)) return false;
        try {
            String me = c.getPackageName() + "/" + AgentService.class.getName();
            String cur = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String next = (cur == null || cur.trim().length() == 0) ? me : cur + ":" + me;
            Settings.Secure.putString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next);
            Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean ignoringBattery(Context c) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
    }

    public static void requestIgnoreBattery(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + c.getPackageName()));
            c.startActivity(i);
        } catch (Throwable t) {
            open(c, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    /** HyperOS/MIUI "省电策略" page for this app, falling back to app details. */
    public static void openMiuiBattery(Context c) {
        Intent i = new Intent();
        i.setComponent(new ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"));
        i.putExtra("package_name", c.getPackageName());
        i.putExtra("package_label", "Freefall");
        if (!open(c, i)) openAppDetails(c);
    }

    /** HyperOS/MIUI "自启动管理". */
    public static void openAutostart(Context c) {
        Intent i = new Intent();
        i.setComponent(new ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"));
        if (!open(c, i)) openAppDetails(c);
    }

    public static void openAppDetails(Context c) {
        open(c, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.getPackageName())));
    }

    public static void openAccessibility(Context c) {
        if (!open(c, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) open(c, new Intent(Settings.ACTION_SETTINGS));
    }

    static boolean open(Context c, Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
