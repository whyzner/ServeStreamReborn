package net.sourceforge.servestream;

import android.app.Application;
import android.os.Build;
import android.os.Bundle;
import android.os.StrictMode;

import androidx.test.runner.AndroidJUnitRunner;

/**
 * Test runner used by the emulator checks. Same as AndroidJUnitRunner, plus
 * StrictMode in log-only mode for the whole app process while the tests run:
 * leaked closables, cursors and receivers, activity leaks, and disk or network
 * work on the main thread are written to logcat (tag StrictMode). The CI
 * scripts collect and summarise them. Release builds are not affected.
 */
public class AuditTestRunner extends AndroidJUnitRunner {

    @Override
    public void onCreate(Bundle arguments) {
        StrictMode.VmPolicy.Builder vm = new StrictMode.VmPolicy.Builder()
                .detectLeakedClosableObjects()
                .detectLeakedSqlLiteObjects()
                .detectLeakedRegistrationObjects()
                .detectActivityLeaks()
                .detectFileUriExposure();
        if (Build.VERSION.SDK_INT >= 26) {
            vm.detectContentUriWithoutPermission();
        }
        if (Build.VERSION.SDK_INT >= 31) {
            vm.detectUnsafeIntentLaunch();
            vm.detectIncorrectContextUse();
        }
        StrictMode.setVmPolicy(vm.penaltyLog().build());
        super.onCreate(arguments);
    }

    @Override
    public void callApplicationOnCreate(Application app) {
        // runs on the main thread: watch it for disk and network work
        StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder()
                .detectAll()
                .penaltyLog()
                .build());
        super.callApplicationOnCreate(app);
    }

    /** A crash of the app ends the run without a trace in the log: write it down first. */
    @Override
    public boolean onException(Object obj, Throwable e) {
        android.util.Log.e("AuditTestRunner", "crash in " + obj, e);
        return super.onException(obj, e);
    }
}
