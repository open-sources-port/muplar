package com.muplar.serviceworkersmoke;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** Application.attachBaseContext must fail before this component is constructed. */
public final class AttachBrokenWorkerService extends Service {
    public AttachBrokenWorkerService() {
        System.out.println("SERVICE_ATTACH_BROKEN_WORKER_TEST_CREATE");
        throw new AssertionError("service constructed after Application.attachBaseContext failed");
    }

    @Override public IBinder onBind(Intent intent) {
        System.out.println("SERVICE_ATTACH_BROKEN_WORKER_TEST_BIND");
        throw new AssertionError("service bound after Application.attachBaseContext failed");
    }
}
