package com.muplar.serviceworkersmoke;

import android.app.Activity;
import android.app.Application;
import android.content.AttributionSource;
import android.content.Context;
import android.os.Bundle;
import android.os.UserHandle;
import android.os.UserManager;
import java.util.List;
import java.util.Objects;
import javax.microedition.khronos.egl.EGL;
import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLContext;

public final class WorkerApplication extends Application {
    @Override protected void attachBaseContext(Context context) {
        SharedState.applicationAttaches++;
        SharedState.require(SharedState.applicationAttaches == 1,
            "Application base context attached more than once");
        super.attachBaseContext(context);
        verifyAttributionContexts();
        verifyUserManager();
        verifyEglClassInitialization();
        verifyStaticTextLayout();
        String process = Application.getProcessName();
        System.out.println("SERVICE_WORKER_APP_ATTACH process=" + process
            + " attaches=" + SharedState.applicationAttaches);
        if ((SharedState.PACKAGE + ":attachbroken").equals(process)) {
            System.out.println("SERVICE_ATTACH_BROKEN_WORKER_APP_THROW");
            throw new IllegalStateException("deliberate worker Application attachBaseContext failure");
        }
    }

    private void verifyStaticTextLayout() {
        String text = "Readable text";
        android.text.TextPaint paint = new android.text.TextPaint();
        paint.setTextSize(16);
        android.text.StaticLayout layout = android.text.StaticLayout.Builder
            .obtain(text, 0, text.length(), paint, 1024).build();
        SharedState.require(layout.getLineCount() == 1
            && layout.getLineStart(0) == 0 && layout.getLineEnd(0) == text.length()
            && layout.getLineWidth(0) > 0,
            "StaticLayout lost its nonempty line through native line-break results");
        System.out.println("SERVICE_WORKER_STATIC_LAYOUT_PASS");
    }

    private void verifyEglClassInitialization() {
        EGL egl = EGLContext.getEGL();
        SharedState.require(egl instanceof EGL10,
            "EGLContext.getEGL did not return a typed EGL10 implementation");
        SharedState.require(egl == EGLContext.getEGL(),
            "EGLContext.getEGL did not retain its framework instance");
        System.out.println("SERVICE_WORKER_EGL_INIT_PASS process=" + Application.getProcessName()
            + " implementation=" + egl.getClass().getName());
    }

    private void verifyAttributionContexts() {
        String originalTag = getAttributionTag();
        AttributionSource originalSource = getAttributionSource();
        SharedState.require(originalSource != null, "original attribution source missing");
        String originalSourceTag = originalSource.getAttributionTag();
        SharedState.require(Objects.equals(originalTag, originalSourceTag)
            && getPackageName().equals(originalSource.getPackageName()),
            "original attribution identity wrong");

        Context attributed = createAttributionContext("worker-test");
        verifyAttributionContext(attributed, "worker-test", originalSource);
        Context nested = attributed.createAttributionContext("worker-nested");
        verifyAttributionContext(nested, "worker-nested", originalSource);
        Context cleared = nested.createAttributionContext(null);
        verifyAttributionContext(cleared, null, originalSource);

        SharedState.require(Objects.equals(originalTag, getAttributionTag())
            && Objects.equals(originalSourceTag, originalSource.getAttributionTag())
            && Objects.equals(originalSourceTag, getAttributionSource().getAttributionTag()),
            "attributed context mutated its original context/source");
        SharedState.require("worker-test".equals(attributed.getAttributionTag())
            && "worker-test".equals(attributed.getAttributionSource().getAttributionTag())
            && "worker-nested".equals(nested.getAttributionTag())
            && "worker-nested".equals(nested.getAttributionSource().getAttributionTag()),
            "nested attribution replacement mutated an existing context/source");
        System.out.println("SERVICE_WORKER_ATTRIBUTION_PASS process=" + Application.getProcessName());
    }

    private void verifyAttributionContext(Context attributed, String tag, AttributionSource originalSource) {
        SharedState.require(attributed != null, "attributed context missing");
        SharedState.require(Objects.equals(tag, attributed.getAttributionTag()),
            "attributed context tag wrong");
        AttributionSource source = attributed.getAttributionSource();
        SharedState.require(source != null && Objects.equals(tag, source.getAttributionTag()),
            "attributed source tag wrong");
        SharedState.require(source.getUid() == originalSource.getUid()
            && Objects.equals(source.getPackageName(), originalSource.getPackageName())
            && getPackageName().equals(attributed.getPackageName())
            && getApplicationInfo().uid == attributed.getApplicationInfo().uid,
            "attributed context changed package/UID");
        SharedState.require(getResources() == attributed.getResources()
            && getFilesDir().equals(attributed.getFilesDir())
            && getApplicationContext() == attributed.getApplicationContext(),
            "attributed context lost resources/files/application identity");
        SharedState.require(attributed.getContentResolver() != null,
            "attributed content resolver missing");
    }

    private void verifyUserManager() {
        UserManager manager = getSystemService(UserManager.class);
        SharedState.require(manager != null, "typed UserManager missing");
        SharedState.require(!manager.isDemoUser(), "single system user reported as demo");
        SharedState.require(!manager.isManagedProfile(), "single system user reported as managed profile");
        SharedState.require(manager.isSystemUser() && "Owner".equals(manager.getUserName()),
            "current user is not the modeled system Owner");
        List<UserHandle> profiles = manager.getUserProfiles();
        SharedState.require(profiles != null && profiles.size() == 1
            && UserHandle.getUserHandleForUid(0).equals(profiles.get(0)),
            "profiles did not contain exactly the system user");
        try {
            SharedState.require(Boolean.FALSE.equals(
                UserManager.class.getMethod("isGuestUser").invoke(manager)),
                "single system user reported as guest");
            Object user = UserManager.class.getMethod("getUserInfo", int.class).invoke(manager, 0);
            SharedState.require(user != null, "system user info missing");
            Class<?> userInfo = user.getClass();
            SharedState.require(userInfo.getField("id").getInt(user) == 0
                && "Owner".equals(userInfo.getField("name").get(user))
                && "android.os.usertype.full.SYSTEM".equals(userInfo.getField("userType").get(user)),
                "system user info did not describe the full system Owner");
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("UserManager guest/type inspection failed", error);
        }
        System.out.println("SERVICE_WORKER_USER_MANAGER_PASS process=" + Application.getProcessName()
            + " profiles=1 user=0 name=Owner type=android.os.usertype.full.SYSTEM");
    }

    @Override public void onCreate() {
        System.out.println("SERVICE_WORKER_APP_ONCREATE_ENTERED");
        SharedState.require(SharedState.applicationAttaches == 1,
            "Application onCreate ran without exactly one base context attachment");
        super.onCreate();
        registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityPreCreated(Activity activity, Bundle saved) {
                if (SharedState.recordActivityCallback(activity, "precreated")) {
                    SharedState.activityPreCreatedSavedNull = saved == null;
                }
            }
            @Override public void onActivityCreated(Activity activity, Bundle saved) {
                if (SharedState.recordActivityCallback(activity, "created")) {
                    SharedState.activityCreatedSavedNull = saved == null;
                }
            }
            @Override public void onActivityPostCreated(Activity activity, Bundle saved) {
                if (SharedState.recordActivityCallback(activity, "postcreated")) {
                    SharedState.activityPostCreatedSavedNull = saved == null;
                }
            }
            @Override public void onActivityPreStarted(Activity activity) {
                SharedState.recordActivityCallback(activity, "prestarted");
            }
            @Override public void onActivityStarted(Activity activity) {
                SharedState.recordActivityCallback(activity, "started");
            }
            @Override public void onActivityPostStarted(Activity activity) {
                SharedState.recordActivityCallback(activity, "poststarted");
            }
            @Override public void onActivityPreResumed(Activity activity) {
                SharedState.recordActivityCallback(activity, "preresumed");
            }
            @Override public void onActivityResumed(Activity activity) {
                SharedState.recordActivityCallback(activity, "resumed");
            }
            @Override public void onActivityPostResumed(Activity activity) {
                SharedState.recordActivityCallback(activity, "postresumed");
            }
            @Override public void onActivityPaused(Activity activity) {}
            @Override public void onActivityStopped(Activity activity) {}
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
            @Override public void onActivityDestroyed(Activity activity) {}
        });
        SharedState.applicationCreates++;
        String process = Application.getProcessName();
        long online = android.system.Os.sysconf(android.system.OsConstants._SC_NPROCESSORS_ONLN);
        long configured = android.system.Os.sysconf(android.system.OsConstants._SC_NPROCESSORS_CONF);
        long pagesize = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE);
        int available = Runtime.getRuntime().availableProcessors();
        SharedState.require(available > 0 && available == online && online == configured,
            "Java/native processor budgets disagree");
        SharedState.require(pagesize >= 4096 && (pagesize & (pagesize - 1)) == 0,
            "unrelated sysconf page size query changed");
        System.out.println("SERVICE_WORKER_CPU_BUDGET available=" + available + " pagesize=" + pagesize);
        if ((SharedState.PACKAGE + ":brokenworker").equals(process)) {
            System.out.println("SERVICE_BROKEN_WORKER_APP_THROW");
            throw new IllegalStateException("deliberate worker Application startup failure");
        }
        if (process != null && process.startsWith(SharedState.PACKAGE + ":")) {
            SharedState.require(SharedState.value == 7, "worker inherited client static state");
            SharedState.value = 23;
        }
        System.out.println("SERVICE_WORKER_APP_CREATE process=" + process
            + " pid=" + android.os.Process.myPid() + " creates=" + SharedState.applicationCreates);
    }
}
