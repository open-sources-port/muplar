package com.muplar.serviceworkersmoke;

import android.app.Activity;
import java.util.ArrayList;
import java.util.Arrays;

final class SharedState {
    static final String PACKAGE = "com.muplar.serviceworkersmoke.server";
    static final String DESCRIPTOR = "com.muplar.serviceworkersmoke.IWorker";
    static final String CALLBACK_DESCRIPTOR = "com.muplar.serviceworkersmoke.IClient";
    static final int QUERY = android.os.IBinder.FIRST_CALL_TRANSACTION;
    static final int CALLBACK = QUERY + 1;
    static volatile int value = 7;
    static volatile int applicationAttaches;
    static volatile int applicationCreates;
    static volatile int serviceCreates;
    static volatile int serviceBinds;
    static volatile int serviceUnbinds;
    private static Activity callbackActivity;
    private static final ArrayList<String> activityCallbacks = new ArrayList<>();
    static boolean activityPreCreatedSavedNull, activityCreatedSavedNull, activityPostCreatedSavedNull;
    private SharedState() {}
    static boolean recordActivityCallback(Activity activity, String callback) {
        if (!(activity instanceof MainActivity)) return false;
        if (callbackActivity == null) callbackActivity = activity;
        if (callbackActivity != activity) return false;
        activityCallbacks.add(callback);
        return true;
    }
    static void requireActivityCallbacks(Activity activity) {
        require(callbackActivity == activity, "Application callbacks did not observe this Activity");
        require(activityCallbacks.equals(Arrays.asList("precreated", "created", "postcreated",
            "prestarted", "started", "poststarted", "preresumed", "resumed", "postresumed")),
            "Application ActivityLifecycleCallbacks order wrong: " + activityCallbacks);
        require(activityPreCreatedSavedNull && activityCreatedSavedNull && activityPostCreatedSavedNull,
            "fresh Application creation callbacks received synthetic saved state");
        System.out.println("SERVICE_WORKER_APPLICATION_ACTIVITY_CALLBACKS_PASS order=" + activityCallbacks);
    }
    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
