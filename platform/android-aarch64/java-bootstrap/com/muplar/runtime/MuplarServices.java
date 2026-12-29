package com.muplar.runtime;

import android.os.Binder;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteException;
import java.io.File;
import java.io.FileDescriptor;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

public final class MuplarServices {
    private static final Map<String, IBinder> services = new HashMap<>();
    private static ClassLoader servicesClassLoader;
    private static volatile int defaultIconResource;

    private static final int OPCODE_GET_CLIPBOARD = 32;
    private static final int OPCODE_SET_CLIPBOARD = 33;
    private static volatile String sClipboardText = "";
    private static final List<Object> sPrimaryClipListeners =
        new java.util.concurrent.CopyOnWriteArrayList<>();

    private static void notifyPrimaryClipChanged() {
        for (Object listener : sPrimaryClipListeners) {
            try {
                Method m = listener.getClass().getMethod("dispatchPrimaryClipChanged");
                m.setAccessible(true);
                m.invoke(listener);
            } catch (Throwable ignored) {
            }
        }
    }

    private MuplarServices() {
    }

    public static void setDefaultIconResource(int resourceId) {
        defaultIconResource = resourceId;
    }

    public static void install() {
        try {
            Class<?> serviceManager = Class.forName("android.os.ServiceManager");
            Field field = serviceManager.getDeclaredField("sServiceManager");
            field.setAccessible(true);
            if (field.get(null) != null) {
                return;
            }
            Class<?> iface = Class.forName("android.os.IServiceManager");
            Object proxy = Proxy.newProxyInstance(
                getSafeClassLoader(iface),
                new Class<?>[] { iface },
                new ServiceManagerHandler());
            field.set(null, proxy);
            System.out.println("[Muplar/ART] ServiceManager installed");
        } catch (Throwable t) {
            System.err.println("[Muplar/ART] ServiceManager install failed: "
                + t.getClass().getName() + ": " + t.getMessage());
        }
    }

    static synchronized IBinder getBinder(String name) {
        String key = name == null ? "" : name;
        IBinder binder = services.get(key);
        // No backup manager or transport is installed. Framework BackupManager
        // handles a missing service; a placeholder instead creates an AIDL proxy
        // and enters native Binder for operations we cannot perform.
        if (binder == null && "backup".equals(key)) {
            return null;
        }
        if (binder == null) {
            System.out.println("[Muplar/ART] create service binder name=" + key);
            binder = createBinder(key);
            services.put(key, binder);
        }
        return binder;
    }

    private static Object createManagedSubscriptionsPolicy() {
        try {
            Class<?> policyClass = Class.forName("android.app.admin.ManagedSubscriptionsPolicy");
            Constructor<?> ctor = policyClass.getDeclaredConstructor(Integer.TYPE);
            ctor.setAccessible(true);
            return ctor.newInstance(Integer.valueOf(0));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static IBinder createBinder(String name) {
        // Device policy also needs a local interface: returning a bare
        // NoNativeBinder makes AIDL construct a remote proxy and enter the
        // unavailable kernel Binder transport while Launcher3 loads strings.
        String iface = serviceInterface(name);
        if (iface == null) {
            return new UnavailableServiceBinder(name);
        }
        try {
            if ("device_policy".equals(name)) {
                // The vendor interface mentions optional classes absent from
                // this userland. Its generated Default avoids resolving every
                // method signature as java.lang.reflect.Proxy would.
                return new MuplarDevicePolicyService().asBinder();
            }
            Class<?> type = resolveInterfaceClass(iface);
            Binder binder = new Binder();
            ClassLoader loader = getSafeClassLoader(type);
            IInterface owner = (IInterface)Proxy.newProxyInstance(
                loader,
                new Class<?>[] { type },
                new LocalInterfaceHandler(binder, iface));
            binder.attachInterface(owner, iface);
            return binder;
        } catch (Throwable t) {
            System.err.println("[Muplar/ART] service binder fallback name="
                + name + " iface=" + iface + " error="
                + t.getClass().getName() + ": " + t.getMessage());
            t.printStackTrace(System.err);
            return new UnavailableServiceBinder(iface);
        }
    }

    private static String serviceInterface(String name) {
        if ("network_management".equals(name)) {
            return "android.os.INetworkManagementService";
        }
        if ("account".equals(name)) {
            return "android.accounts.IAccountManager";
        }
        if ("content".equals(name)) {
            return "android.content.IContentService";
        }
        if ("activity".equals(name)) {
            return "android.app.IActivityManager";
        }
        if ("activity_task".equals(name)) {
            return "android.app.IActivityTaskManager";
        }
        if ("activity_client".equals(name)) {
            return "android.app.IActivityClientController";
        }
        if ("package".equals(name)) {
            return "android.content.pm.IPackageManager";
        }
        if ("window".equals(name)) {
            return "android.view.IWindowManager";
        }
        if ("display".equals(name)) {
            return "android.hardware.display.IDisplayManager";
        }
        if ("permission".equals(name)) {
            return "android.os.IPermissionController";
        }
        if ("user".equals(name)) {
            return "android.os.IUserManager";
        }
        if ("device_policy".equals(name)) {
            return "android.app.admin.IDevicePolicyManager";
        }
        if ("shortcut".equals(name)) {
            return "android.content.pm.IShortcutService";
        }
        if ("launcherapps".equals(name)) {
            return "android.content.pm.ILauncherApps";
        }
        if ("wallpaper".equals(name)) {
            return "android.app.IWallpaperManager";
        }
        if ("statusbar".equals(name)) {
            return "com.android.internal.statusbar.IStatusBarService";
        }
        if ("notification".equals(name)) {
            return "android.app.INotificationManager";
        }
        if ("accessibility".equals(name)) {
            return "android.view.accessibility.IAccessibilityManager";
        }
        if ("input".equals(name)) {
            return "android.hardware.input.IInputManager";
        }
        if ("vibrator_manager".equals(name)) {
            return "android.os.IVibratorManagerService";
        }
        if ("vibrator".equals(name)) {
            return "android.os.IVibratorService";
        }
        if ("audio".equals(name)) {
            return "android.media.IAudioService";
        }
        if ("connectivity".equals(name)) {
            return "android.net.IConnectivityManager";
        }
        if ("power".equals(name)) {
            return "android.os.IPowerManager";
        }
        if ("autofill".equals(name)) {
            return "android.view.autofill.IAutoFillManager";
        }
        if ("clipboard".equals(name)) {
            return "android.content.IClipboard";
        }
        if ("isub".equals(name)) {
            return "com.android.internal.telephony.ISub";
        }
        if ("telephony.registry".equals(name)) {
            return "com.android.internal.telephony.ITelephonyRegistry";
        }
        if ("phone".equals(name)) {
            return "com.android.internal.telephony.ITelephony";
        }
        if ("input_method".equals(name)) {
            return "com.android.internal.view.IInputMethodManager";
        }
        if ("voiceinteraction".equals(name)) {
            return "com.android.internal.app.IVoiceInteractionManagerService";
        }
        if ("textservices".equals(name)) {
            return "com.android.internal.textservice.ITextServicesManager";
        }
        return null;
    }

    private static Class<?> resolveInterfaceClass(String name)
        throws Exception {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException | NoClassDefFoundError bootMiss) {
            ClassLoader loader = frameworkServicesClassLoader();
            return Class.forName(name, false, loader);
        }
    }

    private static ClassLoader frameworkServicesClassLoader()
        throws Exception {
        if (servicesClassLoader != null) {
            return servicesClassLoader;
        }

        String dexOpt = "/data/local/tmp/muplar/art/dexopt/framework";
        new File(dexOpt).mkdirs();
        ClassLoader parent = MuplarServices.class.getClassLoader();
        Class<?> dexClassLoader = Class.forName("dalvik.system.DexClassLoader");
        Constructor<?> ctor = dexClassLoader.getConstructor(
            String.class, String.class, String.class, ClassLoader.class);
        servicesClassLoader = (ClassLoader)ctor.newInstance(
            "/system/framework/services.jar", dexOpt, null, parent);
        System.out.println("[Muplar/ART] services class loader ready");
        return servicesClassLoader;
    }

    private static Object defaultValue(Class<?> returnType) {
        if (returnType == Void.TYPE) {
            return null;
        }
        if (returnType == Boolean.TYPE) {
            return Boolean.FALSE;
        }
        if (returnType == Byte.TYPE) {
            return Byte.valueOf((byte)0);
        }
        if (returnType == Short.TYPE) {
            return Short.valueOf((short)0);
        }
        if (returnType == Integer.TYPE) {
            return Integer.valueOf(0);
        }
        if (returnType == Long.TYPE) {
            return Long.valueOf(0);
        }
        if (returnType == Float.TYPE) {
            return Float.valueOf(0);
        }
        if (returnType == Double.TYPE) {
            return Double.valueOf(0);
        }
        if (returnType == Character.TYPE) {
            return Character.valueOf('\0');
        }
        if (returnType.isArray()) {
            return Array.newInstance(returnType.getComponentType(), 0);
        }
        if (Map.class.isAssignableFrom(returnType)) {
            return Collections.emptyMap();
        }
        if (List.class.isAssignableFrom(returnType)) {
            return Collections.emptyList();
        }
        if (Set.class.isAssignableFrom(returnType)) {
            return Collections.emptySet();
        }
        if (returnType.isInterface()
            && IInterface.class.isAssignableFrom(returnType)) {
            return createLocalInterface(returnType);
        }
        return null;
    }

    private static ClassLoader getSafeClassLoader(Class<?> type) {
        if (type != null && type.getClassLoader() != null) {
            return type.getClassLoader();
        }
        if (MuplarServices.class.getClassLoader() != null) {
            return MuplarServices.class.getClassLoader();
        }
        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        if (cl != null) {
            return cl;
        }
        return ClassLoader.getSystemClassLoader();
    }

    private static IInterface createLocalInterface(Class<?> type) {
        Binder binder = new Binder();
        IInterface owner = (IInterface)Proxy.newProxyInstance(
            getSafeClassLoader(type),
            new Class<?>[] { type },
            new LocalInterfaceHandler(binder, type.getName()));
        binder.attachInterface(owner, type.getName());
        return owner;
    }

    private static final class LocalInterfaceHandler implements InvocationHandler {
        private final IBinder binder;
        private final String descriptor;

        LocalInterfaceHandler(IBinder binder, String descriptor) {
            this.binder = binder;
            this.descriptor = descriptor == null ? "" : descriptor;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args)
            throws Throwable {
            if ("asBinder".equals(method.getName())) {
                return binder;
            }
            if ("android.os.INetworkManagementService".equals(descriptor)) {
                throw new UnsupportedOperationException("Network management operation is not implemented: " + method.getName());
            }
            if ("android.app.INotificationManager".equals(descriptor) &&
                MuplarNotificationChannels.handles(method.getName())) {
                return MuplarNotificationChannels.invoke(method, args);
            }
            if ("android.accounts.IAccountManager".equals(descriptor)) {
                return MuplarAccountService.invoke(method, args);
            }
            if ("android.view.IWindowManager".equals(descriptor)) {
                Object value = windowManagerValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.view.IWindowSession".equals(descriptor)) {
                Object value = windowSessionValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.os.IUserManager".equals(descriptor)) {
                Object value = userManagerValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.app.admin.IDevicePolicyManager".equals(descriptor)) {
                if ("getManagedSubscriptionsPolicy".equals(method.getName())) {
                    return createManagedSubscriptionsPolicy();
                }
            }
            if ("android.content.pm.ILauncherApps".equals(descriptor)) {
                Object value = launcherAppsValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.app.IWallpaperManager".equals(descriptor)) {
                Object value = wallpaperManagerValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.hardware.input.IInputManager".equals(descriptor)) {
                Object value = inputManagerValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.os.IVibratorManagerService".equals(descriptor)) {
                Object value = vibratorManagerValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.app.IActivityTaskManager".equals(descriptor)
                || "android.app.IActivityManager".equals(descriptor)
                || "android.app.IActivityClientController".equals(descriptor)) {
                Object value = activityTaskManagerValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.hardware.display.IDisplayManager".equals(descriptor)) {
                Object value = displayManagerValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.net.IConnectivityManager".equals(descriptor)) {
                Object value = connectivityManagerValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("android.os.IPowerManager".equals(descriptor)) {
                Object value = powerManagerValue(method, args);
                if (value != null) {
                    return value;
                }
            }
            if ("com.android.internal.telephony.ISub".equals(descriptor)) {
                return MuplarSubscriptionService.query(method);
            }
            if ("com.android.internal.telephony.ITelephonyRegistry".equals(descriptor)) {
                return MuplarSubscriptionService.registry(method, args);
            }
            if ("com.android.internal.telephony.ITelephony".equals(descriptor)) {
                if (String.class.equals(method.getReturnType())) {
                    return "us";
                }
            }
            if ("android.content.IClipboard".equals(descriptor)) {
                Object value = clipboardValue(method, args);
                if (value != null || method.getReturnType().equals(Void.TYPE)) {
                    return value;
                }
            }
            return defaultValue(method.getReturnType());
        }

        private Object activityTaskManagerValue(Method method, Object[] args) {
            String name = method.getName();
            if ("getActivityClientController".equals(name)) {
                try {
                    Class<?> type = resolveInterfaceClass("android.app.IActivityClientController");
                    Binder binder = new Binder();
                    ClassLoader loader = getSafeClassLoader(type);
                    IInterface owner = (IInterface) Proxy.newProxyInstance(
                        loader,
                        new Class<?>[] { type },
                        new LocalInterfaceHandler(binder, "android.app.IActivityClientController"));
                    binder.attachInterface(owner, "android.app.IActivityClientController");
                    return owner;
                } catch (Throwable t) {
                    System.err.println("[Muplar/ART] getActivityClientController proxy failed: " + t);
                }
            }
            if ("finishActivity".equals(name) || "finishActivityAffinity".equals(name)) {
                android.os.IBinder token = null;
                if (args != null) {
                    for (Object arg : args) {
                        if (arg instanceof android.os.IBinder) {
                            token = (android.os.IBinder) arg;
                            break;
                        }
                    }
                }
                if (token != null) {
                    FrameworkDeviceController.finishActivityByToken(token);
                } else {
                    FrameworkDeviceController.finishActiveActivity();
                }
                return Boolean.TRUE;
            }
            if ("getRunningAppProcesses".equals(name)) {
                java.util.List<android.app.ActivityManager.RunningAppProcessInfo> list =
                    new java.util.ArrayList<android.app.ActivityManager.RunningAppProcessInfo>();
                android.app.ActivityManager.RunningAppProcessInfo info =
                    new android.app.ActivityManager.RunningAppProcessInfo();
                info.pid = 1000;
                info.processName = "";
                FrameworkDeviceController.ActivityRecord act = FrameworkDeviceController.activeRecord();
                if (act != null && act.packageName != null) {
                    info.processName = act.packageName;
                    info.pkgList = new String[] { act.packageName };
                }
                list.add(info);
                return list;
            }
            if ("startActivity".equals(name) || "startActivityAsUser".equals(name)) {
                android.content.Intent intent = null;
                FrameworkDeviceController.ActivityRecord callerRecord = null;
                if (args != null) {
                    for (Object arg : args) {
                        if (arg instanceof android.content.Intent) {
                            intent = (android.content.Intent) arg;
                        } else if (arg instanceof android.os.IBinder && callerRecord == null) {
                            callerRecord = FrameworkDeviceController.findActivityByToken((android.os.IBinder) arg);
                        }
                    }
                }
                if (callerRecord == null) {
                    callerRecord = FrameworkDeviceController.activeRecord();
                }
                if (intent != null) {
                    android.content.ComponentName cn = intent.getComponent();
                    String pkgName = cn != null ? cn.getPackageName() : intent.getPackage();
                    String clsName = cn != null ? cn.getClassName() : "";
                    int flags = intent.getFlags();
                    if ((pkgName == null || pkgName.isEmpty()) && callerRecord != null) {
                        pkgName = callerRecord.packageName;
                    }
                    InstalledPackage pkg = findInstalledPackage(pkgName);
                    String apkPath = pkg != null ? pkg.apk : (callerRecord != null ? callerRecord.apkPath : "");
                    String appClass = pkg != null ? pkg.application : (callerRecord != null ? callerRecord.applicationName : "");
                    if ((clsName == null || clsName.isEmpty()) && pkg != null) {
                        clsName = pkg.activity;
                    }
                    if (pkgName != null && !pkgName.isEmpty()
                        && !pkgName.equals("com.android.launcher3")
                        && apkPath != null && !apkPath.isEmpty()) {
                        System.out.println("[Muplar/ART] activityTaskManager " + name + " launching pkg="
                            + pkgName + " cls=" + clsName + " apk=" + apkPath + " flags=0x" + Integer.toHexString(flags));
                        boolean isNewTask = (flags & android.content.Intent.FLAG_ACTIVITY_NEW_TASK) != 0;
                        if (!isNewTask && callerRecord != null && callerRecord.packageName.equals(pkgName)) {
                            FrameworkDeviceController.startActivityInCurrentTask(callerRecord, apkPath, pkgName, clsName, appClass);
                        } else {
                            FrameworkDeviceController.launchApp(apkPath, pkgName, clsName, appClass);
                        }
                    }
                }
                return Integer.valueOf(0);
            }
            return null;
        }

        private Object vibratorManagerValue(Method method, Object[] args) {
            String name = method.getName();
            if ("getVibratorIds".equals(name)) {
                return new int[0];
            }
            if ("hasVibrator".equals(name) || "isVibrating".equals(name)) {
                return Boolean.FALSE;
            }
            return null;
        }

        private Object inputManagerValue(Method method, Object[] args) {
            String name = method.getName();
            System.out.println("[Muplar/ART] IInputManager invoke: " + name
                + " args=" + java.util.Arrays.toString(args));
            if ("getInputDeviceIds".equals(name)) {
                return new int[] { -1, 1 };
            }
            if ("getInputDevice".equals(name)) {
                int id = args != null && args.length > 0 && args[0] instanceof Integer ? (Integer) args[0] : -1;
                try {
                    Class<?> builderClass = Class.forName("android.view.InputDevice$Builder");
                    Object builder = builderClass.getDeclaredConstructor().newInstance();
                    builderClass.getMethod("setId", int.class).invoke(builder, id);
                    builderClass.getMethod("setName", String.class).invoke(builder, "Virtual");
                    builderClass.getMethod("setDescriptor", String.class).invoke(builder, "virtual");
                    builderClass.getMethod("setSources", int.class).invoke(builder, 0x00000101 /* SOURCE_KEYBOARD */);
                    builderClass.getMethod("setKeyboardType", int.class).invoke(builder, 2 /* KEYBOARD_TYPE_ALPHABETIC */);
                    try {
                        Class<?> kcmClass = Class.forName("android.view.KeyCharacterMap");
                        Object kcm = kcmClass.getMethod("obtainEmptyMap", int.class).invoke(null, id);
                        if (kcm != null) {
                            builderClass.getMethod("setKeyCharacterMap", kcmClass).invoke(builder, kcm);
                        }
                    } catch (Throwable ignored) {}
                    return builderClass.getMethod("build").invoke(builder);
                } catch (Throwable t) {
                    System.err.println("[Muplar/ART] getInputDevice fallback failed: " + t);
                    return null;
                }
            }
            if ("hasKeys".equals(name)) {
                int[] keys = args != null && args.length > 2 && args[2] instanceof int[]
                    ? (int[]) args[2] : null;
                boolean[] keyExists = args != null && args.length > 3 && args[3] instanceof boolean[]
                    ? (boolean[]) args[3] : null;
                if (keys != null && keyExists != null) {
                    int len = Math.min(keys.length, keyExists.length);
                    for (int i = 0; i < len; i++) {
                        keyExists[i] = true;
                    }
                }
                return Boolean.TRUE;
            }
            if ("isInTabletMode".equals(name) || "getMicMuted".equals(name)) {
                return Integer.valueOf(0);
            }
            if ("getKeyCodeState".equals(name) || "getScanCodeState".equals(name)) {
                return Integer.valueOf(1);
            }
            if ("verifyInputEvent".equals(name)) {
                return null;
            }
            return null;
        }

        private Object wallpaperManagerValue(Method method, Object[] args) {
            String name = method.getName();
            if ("getProfileIds".equals(name) || "getProfileIdsWithDisabled".equals(name)) {
                return new int[] { 0 };
            }
            if ("isUserUnlocked".equals(name) || "isUserRunning".equals(name) ||
                "isWallpaperSupported".equals(name) || "isSetWallpaperAllowed".equals(name)) {
                return Boolean.TRUE;
            }
            if ("getUserSerialNumber".equals(name)) {
                return Long.valueOf(0L);
            }
            if ("getUserHandle".equals(name) || "getWallpaperId".equals(name)) {
                return Integer.valueOf(1);
            }
            if ("getWallpaperColors".equals(name) || "getWallpaperColorsWithFeature".equals(name)) {
                return createSyntheticWallpaperColors();
            }
            return null;
        }

        private Object displayManagerValue(Method method, Object[] args) {
            String name = method.getName();
            if ("getStableDisplaySize".equals(name)) {
                return new android.graphics.Point(MuplarDisplayConfig.widthPixels(),
                    MuplarDisplayConfig.heightPixels());
            }
            if ("getDisplayInfo".equals(name)) {
                int displayId = args != null && args.length > 0
                    ? ((Integer) args[0]).intValue() : 0;
                try {
                    return displayId == 0 ? createDisplayInfo() : null;
                } catch (Throwable t) {
                    return null;
                }
            }
            if ("getDisplayIds".equals(name)) {
                return new int[] { 0 };
            }
            if ("getPossibleDisplayInfo".equals(name)) {
                int displayId = args != null && args.length > 0
                    ? ((Integer) args[0]).intValue() : 0;
                try {
                    return displayId == 0 ? Collections.singletonList(createDisplayInfo()) : Collections.emptyList();
                } catch (Throwable t) {
                    return Collections.emptyList();
                }
            }
            if ("getPreferredWideGamutColorSpaceId".equals(name)) {
                return Integer.valueOf(0);
            }
            return null;
        }

        private Object powerManagerValue(Method method, Object[] args) {
            String name = method.getName();
            Class<?> returnType = method.getReturnType();
            if ("isDeviceIdleMode".equals(name) || "isPowerSaveMode".equals(name) || "isLowPowerModeEnabled".equals(name)) {
                return Boolean.FALSE;
            }
            if ("isInteractive".equals(name) || "isIgnoringBatteryOptimizations".equals(name)) {
                return Boolean.TRUE;
            }
            return defaultValue(returnType);
        }

        private Object clipboardValue(Method method, Object[] args) {
            String name = method.getName();
            if ("getPrimaryClip".equals(name)) {
                String socket = FrameworkServiceClient.getServiceSocket();
                if (!socket.isEmpty()) {
                    String reply = MuplarSocketClient.request(socket, OPCODE_GET_CLIPBOARD, "");
                    if (reply != null) {
                        sClipboardText = reply;
                    }
                }
                if (sClipboardText != null && !sClipboardText.isEmpty()) {
                    return android.content.ClipData.newPlainText("text", sClipboardText);
                }
                return null;
            }
            if ("getPrimaryClipDescription".equals(name)) {
                String socket = FrameworkServiceClient.getServiceSocket();
                if (!socket.isEmpty()) {
                    String reply = MuplarSocketClient.request(socket, OPCODE_GET_CLIPBOARD, "");
                    if (reply != null) {
                        sClipboardText = reply;
                    }
                }
                if (sClipboardText != null && !sClipboardText.isEmpty()) {
                    return new android.content.ClipDescription(
                        "text",
                        new String[] { android.content.ClipDescription.MIMETYPE_TEXT_PLAIN });
                }
                return null;
            }
            if ("hasPrimaryClip".equals(name) || "hasClipboardText".equals(name)) {
                String socket = FrameworkServiceClient.getServiceSocket();
                if (!socket.isEmpty()) {
                    String reply = MuplarSocketClient.request(socket, OPCODE_GET_CLIPBOARD, "");
                    if (reply != null) {
                        sClipboardText = reply;
                    }
                }
                return Boolean.valueOf(sClipboardText != null && !sClipboardText.isEmpty());
            }
            if ("getPrimaryClipSource".equals(name)) {
                return "muplar";
            }
            if ("setPrimaryClip".equals(name) || "setPrimaryClipAsPackage".equals(name)) {
                String text = "";
                if (args != null && args.length > 0 && args[0] instanceof android.content.ClipData) {
                    android.content.ClipData cd = (android.content.ClipData) args[0];
                    if (cd.getItemCount() > 0) {
                        android.content.ClipData.Item item = cd.getItemAt(0);
                        CharSequence cs = item.getText();
                        if (cs == null) {
                            try {
                                cs = item.coerceToText(null);
                            } catch (Throwable ignored) {
                            }
                        }
                        if (cs != null) {
                            text = cs.toString();
                        }
                    }
                }
                sClipboardText = text;
                String socket = FrameworkServiceClient.getServiceSocket();
                if (!socket.isEmpty()) {
                    MuplarSocketClient.request(socket, OPCODE_SET_CLIPBOARD, text);
                }
                notifyPrimaryClipChanged();
                return null;
            }
            if ("clearPrimaryClip".equals(name)) {
                sClipboardText = "";
                String socket = FrameworkServiceClient.getServiceSocket();
                if (!socket.isEmpty()) {
                    MuplarSocketClient.request(socket, OPCODE_SET_CLIPBOARD, "");
                }
                notifyPrimaryClipChanged();
                return null;
            }
            if ("addPrimaryClipChangedListener".equals(name)) {
                if (args != null && args.length > 0 && args[0] != null) {
                    sPrimaryClipListeners.add(args[0]);
                }
                return null;
            }
            if ("removePrimaryClipChangedListener".equals(name)) {
                if (args != null && args.length > 0 && args[0] != null) {
                    sPrimaryClipListeners.remove(args[0]);
                }
                return null;
            }
            if ("areClipboardAccessNotificationsEnabledForUser".equals(name)) {
                return Boolean.FALSE;
            }
            if ("setClipboardAccessNotificationsEnabledForUser".equals(name)) {
                return null;
            }
            return defaultValue(method.getReturnType());
        }

        private static Object buildMockNetwork() {
            try {
                Class<?> netClass = Class.forName("android.net.Network");
                Constructor<?>[] ctors = netClass.getDeclaredConstructors();
                for (Constructor<?> ctor : ctors) {
                    ctor.setAccessible(true);
                    Class<?>[] p = ctor.getParameterTypes();
                    if (p.length == 1 && p[0] == Integer.TYPE) {
                        return ctor.newInstance(100);
                    }
                }
            } catch (Throwable t) {
                System.err.println("[Muplar/ART] buildMockNetwork failed: " + t);
            }
            return null;
        }

        private static Object buildMockNetworkCapabilities() {
            try {
                Class<?> ncClass = Class.forName("android.net.NetworkCapabilities");
                Constructor<?> ctor = ncClass.getDeclaredConstructor();
                ctor.setAccessible(true);
                Object nc = ctor.newInstance();
                try {
                    Method addCap = ncClass.getMethod("addCapability", Integer.TYPE);
                    addCap.invoke(nc, 12); // NET_CAPABILITY_INTERNET
                    addCap.invoke(nc, 13); // NET_CAPABILITY_NOT_RESTRICTED
                    addCap.invoke(nc, 14); // NET_CAPABILITY_TRUSTED
                    addCap.invoke(nc, 15); // NET_CAPABILITY_NOT_VPN
                    addCap.invoke(nc, 16); // NET_CAPABILITY_VALIDATED
                } catch (Throwable ignored) {}
                try {
                    Method addTransport = ncClass.getMethod("addTransportType", Integer.TYPE);
                    addTransport.invoke(nc, 1); // TRANSPORT_WIFI
                } catch (Throwable ignored) {}
                return nc;
            } catch (Throwable t) {
                System.err.println("[Muplar/ART] buildMockNetworkCapabilities failed: " + t);
                return null;
            }
        }

        private static Object buildMockNetworkInfo() {
            try {
                Class<?> niClass = Class.forName("android.net.NetworkInfo");
                Constructor<?>[] ctors = niClass.getDeclaredConstructors();
                for (Constructor<?> ctor : ctors) {
                    ctor.setAccessible(true);
                    Class<?>[] p = ctor.getParameterTypes();
                    if (p.length == 4 && p[0] == Integer.TYPE && p[1] == Integer.TYPE && p[2] == String.class && p[3] == String.class) {
                        Object ni = ctor.newInstance(1 /* TYPE_WIFI */, 0, "WIFI", "");
                        try {
                            Class<?> detailedStateClass = Class.forName("android.net.NetworkInfo$DetailedState");
                            @SuppressWarnings({"unchecked", "rawtypes"})
                            Object connectedState = Enum.valueOf((Class<Enum>)detailedStateClass, "CONNECTED");
                            Method setDetailed = niClass.getMethod("setDetailedState", detailedStateClass, String.class, String.class);
                            setDetailed.invoke(ni, connectedState, null, null);
                        } catch (Throwable ignored) {}
                        try {
                            Class<?> stateClass = Class.forName("android.net.NetworkInfo$State");
                            @SuppressWarnings({"unchecked", "rawtypes"})
                            Object connectedState = Enum.valueOf((Class<Enum>)stateClass, "CONNECTED");
                            Field stateField = niClass.getDeclaredField("mState");
                            stateField.setAccessible(true);
                            stateField.set(ni, connectedState);
                        } catch (Throwable ignored) {}
                        return ni;
                    }
                }
            } catch (Throwable t) {
                System.err.println("[Muplar/ART] buildMockNetworkInfo failed: " + t);
            }
            return null;
        }

        private Object connectivityManagerValue(Method method, Object[] args) {
            String name = method.getName();
            Class<?> returnType = method.getReturnType();
            if ("getActiveNetwork".equals(name) || "getActiveNetworkForUid".equals(name)) {
                return buildMockNetwork();
            }
            if ("getAllNetworks".equals(name)) {
                Object net = buildMockNetwork();
                if (net != null) {
                    Object array = Array.newInstance(net.getClass(), 1);
                    Array.set(array, 0, net);
                    return array;
                }
            }
            if ("getNetworkCapabilities".equals(name) || "getDefaultNetworkCapabilitiesForUser".equals(name)
                || "getNetworkCapabilitiesForUid".equals(name)) {
                if (returnType.isArray()) {
                    Object nc = buildMockNetworkCapabilities();
                    if (nc != null) {
                        Object array = Array.newInstance(nc.getClass(), 1);
                        Array.set(array, 0, nc);
                        return array;
                    }
                } else {
                    return buildMockNetworkCapabilities();
                }
            }
            if ("getActiveNetworkInfo".equals(name) || "getActiveNetworkInfoForUid".equals(name)
                || "getNetworkInfo".equals(name) || "getNetworkInfoForUid".equals(name)
                || "getNetworkInfoForNetwork".equals(name)) {
                return buildMockNetworkInfo();
            }
            if ("getAllNetworkInfo".equals(name)) {
                Object ni = buildMockNetworkInfo();
                if (ni != null) {
                    Object array = Array.newInstance(ni.getClass(), 1);
                    Array.set(array, 0, ni);
                    return array;
                }
            }
            if ("isActiveNetworkMetered".equals(name)) {
                return Boolean.FALSE;
            }
            if ("isDefaultNetworkActive".equals(name)) {
                return Boolean.TRUE;
            }
            if ("getRestrictBackgroundStatus".equals(name)) {
                return Integer.valueOf(1);
            }
            if ("getLinkProperties".equals(name) || "getLinkPropertiesForType".equals(name)) {
                try {
                    Class<?> lpClass = Class.forName("android.net.LinkProperties");
                    Constructor<?> ctor = lpClass.getDeclaredConstructor();
                    ctor.setAccessible(true);
                    Object lp = ctor.newInstance();
                    try {
                        Method setIface = lpClass.getMethod("setInterfaceName", String.class);
                        setIface.invoke(lp, "wlan0");
                    } catch (Throwable ignored) {}
                    return lp;
                } catch (Throwable ignored) {}
            }
            if ("android.net.NetworkRequest".equals(returnType.getName())) {
                if (args != null) {
                    for (Object arg : args) {
                        if (arg != null && "android.net.NetworkRequest".equals(arg.getClass().getName())) {
                            return arg;
                        }
                    }
                }
                try {
                    Class<?> nrClass = Class.forName("android.net.NetworkRequest");
                    Constructor<?>[] ctors = nrClass.getDeclaredConstructors();
                    for (Constructor<?> ctor : ctors) {
                        ctor.setAccessible(true);
                        if (ctor.getParameterTypes().length == 0) {
                            return ctor.newInstance();
                        }
                    }
                } catch (Throwable ignored) {}
            }
            return defaultValue(returnType);
        }

        private Object createSyntheticWallpaperColors() {
            try {
                Class<?> colorsCls = Class.forName("android.app.WallpaperColors");
                Class<?> colorCls = Class.forName("android.graphics.Color");
                Method valueOf = colorCls.getMethod("valueOf", Integer.TYPE);
                Object primaryColor = valueOf.invoke(null, Integer.valueOf(0xFF1E1E1E));
                Constructor<?> ctor = colorsCls.getConstructor(colorCls, colorCls, colorCls);
                ctor.setAccessible(true);
                return ctor.newInstance(primaryColor, null, null);
            } catch (Throwable ignored) {
                return null;
            }
        }

        private Object windowManagerValue(Method method, Object[] args)
            throws Exception {
            String name = method.getName();
            if ("openSession".equals(name)) {
                try {
                    Class<?> sessionInterface = Class.forName("android.view.IWindowSession");
                    IBinder sessionBinder = new Binder();
                    return Proxy.newProxyInstance(
                        sessionInterface.getClassLoader(),
                        new Class<?>[] { sessionInterface },
                        new LocalInterfaceHandler(sessionBinder, "android.view.IWindowSession")
                    );
                } catch (Throwable t) {
                    return null;
                }
            }
            if ("getPossibleDisplayInfo".equals(name)) {
                int displayId = args != null && args.length > 0
                    ? ((Integer)args[0]).intValue() : 0;
                if (displayId == 0) {
                    return Collections.singletonList(createDisplayInfo());
                }
                return Collections.emptyList();
            }
            if ("getWindowInsets".equals(name)) {
                return Boolean.TRUE;
            }
            return null;
        }

        private Object windowSessionValue(Method method, Object[] args) {
            String name = method.getName();
            if ("relayout".equals(name)) {
                if (args != null && args.length > 0) {
                    Object outResult = args[args.length - 1];
                    if (outResult != null) {
                        populateWindowRelayoutResult(outResult);
                    }
                }
                return Integer.valueOf(0); // RELAYOUT_RES_FIRST_TIME / SUCCESS
            }
            if ("relayoutAsync".equals(name)) {
                return null;
            }
            if ("addToDisplay".equals(name) || "addToDisplayAsUser".equals(name)
                || "addToDisplayWithoutInputChannel".equals(name)) {
                // Return ADD_OKAY (0) | ADD_FLAG_APP_VISIBLE (0x2) | ADD_FLAG_IN_TOUCH_MODE (0x1) = 3
                return Integer.valueOf(3);
            }
            if ("finishDrawing".equals(name)) {
                return null;
            }
            if ("performDrag".equals(name) || "performDragWithArea".equals(name)) {
                return Boolean.FALSE;
            }
            return null;
        }

        private void populateWindowRelayoutResult(Object outResult) {
            try {
                // Populate frames: ClientWindowFrames
                Object frames = getFieldIfPresent(outResult, "frames");
                if (frames == null) {
                    Class<?> framesCls = Class.forName("android.window.ClientWindowFrames");
                    try {
                        java.lang.reflect.Constructor<?> ctor = framesCls.getDeclaredConstructor();
                        ctor.setAccessible(true);
                        frames = ctor.newInstance();
                    } catch (Throwable t) {
                        frames = allocateWithoutConstructor(framesCls);
                    }
                    setFieldIfPresent(outResult, "frames", frames);
                }
                if (frames != null) {
                    android.graphics.Rect rect = new android.graphics.Rect(0, 0, MuplarDisplayConfig.widthPixels(), MuplarDisplayConfig.heightPixels());
                    setFieldIfPresent(frames, "frame", rect);
                    setFieldIfPresent(frames, "displayFrame", rect);
                    setFieldIfPresent(frames, "parentFrame", rect);
                    setFieldIfPresent(frames, "compatScale", Float.valueOf(1.0f));
                }

                Object insets = getFieldIfPresent(outResult, "insetsState");
                if (insets == null) {
                    try {
                        Class<?> insetsCls = Class.forName("android.view.InsetsState");
                        java.lang.reflect.Constructor<?> insetsCtor = insetsCls.getDeclaredConstructor();
                        insetsCtor.setAccessible(true);
                        insets = insetsCtor.newInstance();
                        setFieldIfPresent(outResult, "insetsState", insets);
                    } catch (Throwable ignored) {
                    }
                }

                // Populate surfaceControl: SurfaceControl
                Object sc = getFieldIfPresent(outResult, "surfaceControl");
                if (sc == null) {
                    Class<?> scCls = Class.forName("android.view.SurfaceControl");
                    try {
                        java.lang.reflect.Constructor<?> ctor = scCls.getDeclaredConstructor();
                        ctor.setAccessible(true);
                        sc = ctor.newInstance();
                    } catch (Throwable t) {
                        sc = allocateWithoutConstructor(scCls);
                    }
                    if (sc != null) {
                        setFieldIfPresent(sc, "mNativeObject", Long.valueOf(1001L));
                        setFieldIfPresent(sc, "mName", "muplar-window");
                        setFieldIfPresent(outResult, "surfaceControl", sc);
                    }
                } else {
                    setFieldIfPresent(sc, "mNativeObject", Long.valueOf(1001L));
                    setFieldIfPresent(sc, "mName", "muplar-window");
                }
            } catch (Throwable error) {
                System.err.println("[Muplar/Window] populateWindowRelayoutResult failed: " + error);
            }
        }

        private Object userManagerValue(Method method, Object[] args) {
            String name = method.getName();
            if ("isDemoUser".equals(name) || "isGuestUser".equals(name)
                || "isManagedProfile".equals(name) || "isRestricted".equals(name)
                || "isQuietModeEnabled".equals(name) || "isCloneProfile".equals(name)) {
                return Boolean.FALSE;
            }
            if ("isUserOfType".equals(name)) {
                return Boolean.valueOf(args != null && args.length == 2
                    && args[0] instanceof Number && ((Number) args[0]).intValue() == 0
                    && "android.os.usertype.full.SYSTEM".equals(args[1]));
            }
            if ("getProfileType".equals(name) || "getUserType".equals(name)) {
                return "android.os.usertype.full.SYSTEM";
            }
            if ("getUserName".equals(name)) {
                return "Owner";
            }
            if ("getUserInfo".equals(name) || "getPrimaryUser".equals(name)
                || "getProfiles".equals(name)) {
                if ("getUserInfo".equals(name) && (args == null || args.length == 0
                    || !(args[0] instanceof Number) || ((Number) args[0]).intValue() != 0)) {
                    return null;
                }
                try {
                    Class<?> userInfo = Class.forName("android.content.pm.UserInfo");
                    Object info = userInfo.getConstructor(Integer.TYPE, String.class, Integer.TYPE)
                        .newInstance(Integer.valueOf(0), "Owner", Integer.valueOf(0));
                    setFieldIfPresent(info, "userType", "android.os.usertype.full.SYSTEM");
                    setFieldIfPresent(info, "profileGroupId", Integer.valueOf(0));
                    setFieldIfPresent(info, "serialNumber", Integer.valueOf(0));
                    if ("getProfiles".equals(name)) {
                        List<Object> profiles = new ArrayList<>();
                        profiles.add(info);
                        return profiles;
                    }
                    return info;
                } catch (ReflectiveOperationException error) {
                    throw new IllegalStateException("Cannot construct the Owner user record", error);
                }
            }
            if ("getProfileIds".equals(name)
                || "getProfileIdsWithDisabled".equals(name)) {
                return new int[] { 0 };
            }
            if ("isUserUnlocked".equals(name)
                || "isUserRunning".equals(name)) {
                return Boolean.TRUE;
            }
            if ("getUserSerialNumber".equals(name)) {
                return Long.valueOf(0L);
            }
            if ("getUserHandle".equals(name)) {
                return Integer.valueOf(0);
            }
            return null;
        }

        private Object launcherAppsValue(Method method, Object[] args) {
            String name = method.getName();
            System.out.println("[Muplar/ART] launcherAppsValue enter name="
                + name);
            System.out.flush();
            try {
                if ("getActivityOverrides".equals(name)) {
                    return Collections.emptyMap();
                }
                if ("getAllSessions".equals(name)
                    || "getAllPackageInstallerSessions".equals(name)) {
                    return createParceledListSlice(Collections.emptyList());
                }
                if ("getShortcuts".equals(name)) {
                    return createParceledListSlice(Collections.emptyList());
                }
                if ("getUserProfiles".equals(name)) {
                    List<Object> profiles = new ArrayList<>();
                    Object user = buildUserHandle(0);
                    if (user != null) profiles.add(user);
                    return profiles;
                }
                if ("getLauncherUserInfo".equals(name)) {
                    return buildLauncherUserInfo();
                }
                if ("getLauncherActivities".equals(name)) {
                    String packageFilter = args != null && args.length > 1
                        && args[1] instanceof String
                        ? (String) args[1] : null;
                    List<Object> activities =
                        buildLauncherActivities(packageFilter);
                    System.out.println("[Muplar/ART] getLauncherActivities filter="
                        + packageFilter + " count=" + activities.size());
                    return createParceledListSlice(activities);
                }
                if ("addOnAppsChangedListener".equals(name)) {
                    System.out.println("[Muplar/ART] addOnAppsChangedListener args length=" + (args != null ? args.length : "null")
                        + " args=" + java.util.Arrays.toString(args));
                    Object listener = null;
                    if (args != null) {
                        for (Object arg : args) {
                            if (arg != null && ! (arg instanceof String)) {
                                listener = arg;
                                break;
                            }
                        }
                        if (listener == null && args.length > 0) {
                            listener = args[args.length - 1];
                        }
                    }
                    if (listener != null) {
                        synchronized (appChangedListeners) {
                            if (!appChangedListeners.contains(listener)) {
                                appChangedListeners.add(listener);
                            }
                        }
                        System.out.println("[Muplar/ART] registered onAppsChangedListener: " + listener);
                    }
                    return null;
                }
                if ("removeOnAppsChangedListener".equals(name)) {
                    if (args != null && args.length > 0 && args[0] != null) {
                        synchronized (appChangedListeners) {
                            appChangedListeners.remove(args[0]);
                        }
                    }
                    return null;
                }
                if ("isActivityEnabled".equals(name)
                    || "isPackageEnabled".equals(name)) {
                    return Boolean.TRUE;
                }
                if ("resolveLauncherActivityInternal".equals(name)) {
                    android.content.ComponentName component = null;
                    if (args != null) {
                        for (Object arg : args) {
                            if (arg instanceof android.content.ComponentName) {
                                component = (android.content.ComponentName) arg;
                                break;
                            }
                        }
                    }
                    if (component != null) {
                        InstalledPackage pkg = findInstalledPackage(component.getPackageName());
                        if (pkg != null) {
                            return buildLauncherActivityInfoInternal(pkg, component.getClassName());
                        }
                    }
                    return null;
                }
                if ("getApplicationInfo".equals(name)) {
                    String pkgName = null;
                    if (args != null && args.length > 1 && args[1] instanceof String) {
                        pkgName = (String) args[1];
                    }
                    if (pkgName != null) {
                        InstalledPackage pkg = findInstalledPackage(pkgName);
                        if (pkg != null) {
                            return buildApplicationInfo(pkg);
                        }
                    }
                    return null;
                }
                if ("startActivityAsUser".equals(name)) {
                    android.content.ComponentName component = null;
                    if (args != null && args.length > 3 && args[3] instanceof android.content.ComponentName) {
                        component = (android.content.ComponentName) args[3];
                    }
                    if (component != null) {
                        String pkgName = component.getPackageName();
                        String clsName = component.getClassName();
                        InstalledPackage pkg = findInstalledPackage(pkgName);
                        String apkPath = pkg != null ? pkg.apk : "";
                        String appClass = pkg != null ? pkg.application : "";
                        System.out.println("[Muplar/ART] launcherApps startActivityAsUser pkg="
                            + pkgName + " cls=" + clsName + " apk=" + apkPath);
                        FrameworkDeviceController.launchApp(apkPath, pkgName, clsName, appClass);
                    }
                    return null;
                }
            } catch (Throwable t) {
                System.err.println(
                    "[Muplar/ART] launcherAppsValue " + name + " failed: "
                    + t.getClass().getName() + ": " + t.getMessage());
                return defaultValue(method.getReturnType());
            }
            return null;
        }
    }

    private static Object createParceledListSlice(List<?> items) {
        try {
            Class<?> type = Class.forName("android.content.pm.ParceledListSlice");
            Constructor<?> ctor = type.getConstructor(List.class);
            return ctor.newInstance(items);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static InstalledPackage findInstalledPackage(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return null;
        }
        for (InstalledPackage pkg : queryInstalledPackages()) {
            if (packageName.equals(pkg.packageName)) {
                return pkg;
            }
        }
        return null;
    }

    private static List<Object> buildLauncherActivities(String packageFilter) {
        List<Object> result = new ArrayList<>();
        for (InstalledPackage pkg : queryInstalledPackages()) {
            if (packageFilter != null && !packageFilter.isEmpty()
                && !packageFilter.equals(pkg.packageName)) {
                continue;
            }
            try {
                Object info = buildLauncherActivityInfoInternal(pkg);
                if (info != null) result.add(info);
            } catch (Throwable t) {
                System.err.println(
                    "[Muplar/ART] launcher activity build failed package="
                    + pkg.packageName + " error=" + t.getClass().getName()
                    + ": " + t.getMessage());
            }
        }
        return result;
    }

    private static final List<Object> appChangedListeners = new ArrayList<>();

    public static void notifyPackageAdded(String packageName) {
        System.out.println("[Muplar/ART] notifyPackageAdded pkg=" + packageName);
        Object user;
        try {
            user = buildUserHandle(0);
        } catch (Throwable t) {
            System.err.println("[Muplar/ART] buildUserHandle failed: " + t);
            return;
        }

        List<Object> copy;
        synchronized (appChangedListeners) {
            copy = new ArrayList<>(appChangedListeners);
        }
        for (Object listener : copy) {
            try {
                Method targetMethod = null;
                for (Method m : listener.getClass().getMethods()) {
                    if ("onPackageAdded".equals(m.getName()) && m.getParameterTypes().length == 2) {
                        targetMethod = m;
                        break;
                    }
                }
                if (targetMethod != null) {
                    targetMethod.setAccessible(true);
                    targetMethod.invoke(listener, user, packageName);
                    System.out.println("[Muplar/ART] dispatched onPackageAdded to " + listener);
                }
            } catch (Throwable t) {
                System.err.println("[Muplar/ART] onPackageAdded callback failed: " + t);
            }
        }
    }

    static final class InstalledPackage {
        String packageName = "";
        String activity = "";
        String label = "";
        String apk = "";
        String application = "";
        int icon = 0;
        String iconPath = "";
    }

    /**
     * Reads the host-written package registry via muplard's QueryPackages
     * opcode. The host (PrefixManagerApp.mm) writes one record per
     * installed, non-launcher APK, "---"-separated, each a block of
     * "key=value" lines (package/activity/label/apk/application/icon/icon_path).
     */
    static List<InstalledPackage> queryInstalledPackages() {
        List<InstalledPackage> result = new ArrayList<>();
        String text = FrameworkServiceClient.request("query-packages", "");
        if (text == null || text.isEmpty()) return result;
        InstalledPackage current = new InstalledPackage();
        boolean any = false;
        for (String line : text.split("\n", -1)) {
            if ("---".equals(line.trim())) {
                if (any && !current.packageName.isEmpty())
                    result.add(current);
                current = new InstalledPackage();
                any = false;
                continue;
            }
            if (line.startsWith("package=")) {
                current.packageName = line.substring(8);
                any = true;
            } else if (line.startsWith("activity=")) {
                current.activity = line.substring(9);
                any = true;
            } else if (line.startsWith("label=")) {
                current.label = line.substring(6);
                any = true;
            } else if (line.startsWith("apk=")) {
                current.apk = line.substring(4);
                any = true;
            } else if (line.startsWith("application=")) {
                current.application = line.substring(12);
                any = true;
            } else if (line.startsWith("icon=")) {
                try {
                    current.icon = Integer.parseInt(line.substring(5).trim());
                    any = true;
                } catch (Throwable ignored) {}
            } else if (line.startsWith("icon_path=")) {
                current.iconPath = line.substring(10).trim();
                any = true;
            }
        }
        if (any && !current.packageName.isEmpty())
            result.add(current);
        return result;
    }

    private static Object buildUserHandle(int uid) throws Exception {
        Class<?> type = Class.forName("android.os.UserHandle");
        Method of = type.getMethod("of", Integer.TYPE);
        return of.invoke(null, Integer.valueOf(uid));
    }

    private static Object buildApplicationInfo(InstalledPackage pkg)
        throws Exception {
        Class<?> type = Class.forName("android.content.pm.ApplicationInfo");
        Object info = type.getDeclaredConstructor().newInstance();
        setFieldIfPresent(info, "packageName", pkg.packageName);
        setFieldIfPresent(info, "processName", pkg.packageName);
        setFieldIfPresent(info, "sourceDir", pkg.apk);
        setFieldIfPresent(info, "publicSourceDir", pkg.apk);
        setFieldIfPresent(info, "uid", Integer.valueOf(10000));
        setFieldIfPresent(info, "targetSdkVersion", Integer.valueOf(35));
        setFieldIfPresent(info, "flags", Integer.valueOf(0));
        if (pkg.icon != 0) {
            setFieldIfPresent(info, "icon", Integer.valueOf(pkg.icon));
        } else if (defaultIconResource != 0) {
            setFieldIfPresent(info, "icon", Integer.valueOf(defaultIconResource));
        }
        if (pkg.label != null && !pkg.label.isEmpty())
            setFieldIfPresent(info, "nonLocalizedLabel", pkg.label);
        return info;
    }

    private static Object buildLauncherActivityInfoInternal(
        InstalledPackage pkg) throws Exception {
        return buildLauncherActivityInfoInternal(pkg, null);
    }

    private static Object buildLauncherActivityInfoInternal(
        InstalledPackage pkg, String activityClass) throws Exception {
        Object appInfo = buildApplicationInfo(pkg);

        Class<?> activityInfoType =
            Class.forName("android.content.pm.ActivityInfo");
        Object activityInfo = activityInfoType.getDeclaredConstructor()
            .newInstance();
        setFieldIfPresent(activityInfo, "packageName", pkg.packageName);
        setFieldIfPresent(activityInfo, "name",
            (activityClass != null && !activityClass.isEmpty()) ? activityClass : pkg.activity);
        setFieldIfPresent(activityInfo, "processName", pkg.packageName);
        setFieldIfPresent(activityInfo, "applicationInfo", appInfo);
        setFieldIfPresent(activityInfo, "enabled", Boolean.TRUE);
        setFieldIfPresent(activityInfo, "exported", Boolean.TRUE);
        if (pkg.icon != 0) {
            setFieldIfPresent(activityInfo, "icon", Integer.valueOf(pkg.icon));
        } else if (defaultIconResource != 0) {
            setFieldIfPresent(activityInfo, "icon",
                Integer.valueOf(defaultIconResource));
        }
        if (pkg.label != null && !pkg.label.isEmpty())
            setFieldIfPresent(activityInfo, "nonLocalizedLabel", pkg.label);

        Class<?> incrementalType =
            Class.forName("android.content.pm.IncrementalStatesInfo");
        Constructor<?> incrementalCtor = incrementalType.getConstructor(
            Boolean.TYPE, Float.TYPE, Long.TYPE);
        Object incremental = incrementalCtor.newInstance(
            Boolean.FALSE, Float.valueOf(1.0f), Long.valueOf(0L));

        Object user = buildUserHandle(0);

        Class<?> internalType =
            Class.forName("android.content.pm.LauncherActivityInfoInternal");
        Constructor<?> ctor = internalType.getConstructor(
            activityInfoType, incrementalType,
            Class.forName("android.os.UserHandle"), Boolean.TYPE);
        return ctor.newInstance(activityInfo, incremental, user,
            Boolean.FALSE);
    }

    private static Object buildLauncherUserInfo() {
        try {
            Class<?> type = Class.forName("android.content.pm.LauncherUserInfo");
            Object info = null;
            try {
                Constructor<?> ctor = type.getConstructor(String.class,
                    Long.TYPE);
                info = ctor.newInstance("android.os.usertype.full.SYSTEM",
                    Long.valueOf(0L));
            } catch (Throwable ignored) {
                try {
                    Constructor<?> ctor = type.getDeclaredConstructor(
                        String.class, Long.TYPE);
                    ctor.setAccessible(true);
                    info = ctor.newInstance("android.os.usertype.full.SYSTEM",
                        Long.valueOf(0L));
                } catch (Throwable ignored2) {
                    info = allocateWithoutConstructor(type);
                }
            }
            if (info != null) {
                setFieldIfPresent(info, "mUserType",
                    "android.os.usertype.full.SYSTEM");
                setFieldIfPresent(info, "userType",
                    "android.os.usertype.full.SYSTEM");
                setFieldIfPresent(info, "mUserSerialNumber",
                    Long.valueOf(0L));
                setFieldIfPresent(info, "userSerialNumber",
                    Long.valueOf(0L));
            }
            return info;
        } catch (Throwable error) {
            System.err.println("[Muplar/ART] buildLauncherUserInfo failed: "
                + error.getClass().getName() + ": " + error.getMessage());
            return null;
        }
    }

    private static Object createDisplayInfo() throws Exception {
        Class<?> infoType = Class.forName("android.view.DisplayInfo");
        Object info = infoType.getDeclaredConstructor().newInstance();
        setFieldIfPresent(info, "displayId", Integer.valueOf(0));
        setFieldIfPresent(info, "displayGroupId", Integer.valueOf(0));
        setFieldIfPresent(info, "name", "Muplar Display");
        setFieldIfPresent(info, "uniqueId", "muplar:display:0");
        try {
            Class<?> addressType = Class.forName("android.view.DisplayAddress");
            java.lang.reflect.Method fromPhysicalDisplayId =
                addressType.getDeclaredMethod("fromPhysicalDisplayId", Long.TYPE);
            fromPhysicalDisplayId.setAccessible(true);
            setFieldIfPresent(info, "address",
                fromPhysicalDisplayId.invoke(null, Long.valueOf(1L)));
        } catch (Throwable ignored) {
        }
        setFieldIfPresent(info, "appWidth", Integer.valueOf(MuplarDisplayConfig.widthPixels()));
        setFieldIfPresent(info, "appHeight", Integer.valueOf(MuplarDisplayConfig.heightPixels()));
        setFieldIfPresent(info, "logicalWidth", Integer.valueOf(MuplarDisplayConfig.widthPixels()));
        setFieldIfPresent(info, "logicalHeight", Integer.valueOf(MuplarDisplayConfig.heightPixels()));
        setFieldIfPresent(info, "smallestNominalAppWidth", Integer.valueOf(MuplarDisplayConfig.widthPixels()));
        setFieldIfPresent(info, "smallestNominalAppHeight", Integer.valueOf(MuplarDisplayConfig.heightPixels()));
        setFieldIfPresent(info, "largestNominalAppWidth", Integer.valueOf(MuplarDisplayConfig.widthPixels()));
        setFieldIfPresent(info, "largestNominalAppHeight", Integer.valueOf(MuplarDisplayConfig.heightPixels()));
        setFieldIfPresent(info, "rotation", Integer.valueOf(0));
        setFieldIfPresent(info, "type", Integer.valueOf(1));
        setFieldIfPresent(info, "modeId", Integer.valueOf(1));
        setFieldIfPresent(info, "defaultModeId", Integer.valueOf(1));
        setFieldIfPresent(info, "logicalDensityDpi", Integer.valueOf(480));
        setFieldIfPresent(info, "renderFrameRate", Float.valueOf(60.0f));

        Class<?> modeType = Class.forName("android.view.Display$Mode");
        java.lang.reflect.Constructor<?> modeCtor =
            modeType.getDeclaredConstructor(
                Integer.TYPE, Integer.TYPE, Integer.TYPE, Float.TYPE);
        modeCtor.setAccessible(true);
        Object mode = modeCtor.newInstance(
            Integer.valueOf(1), Integer.valueOf(MuplarDisplayConfig.widthPixels()),
            Integer.valueOf(MuplarDisplayConfig.heightPixels()), Float.valueOf(60.0f));
        Object modes = java.lang.reflect.Array.newInstance(modeType, 1);
        java.lang.reflect.Array.set(modes, 0, mode);
        setFieldIfPresent(info, "supportedModes", modes);
        setFieldIfPresent(info, "supportedRefreshRates", new float[] { 60.0f });
        return info;
    }

    private static void setFieldIfPresent(Object target, String name, Object value) {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            } catch (Throwable ignored) {
                return;
            }
        }
    }

    private static Object getFieldIfPresent(Object target, String name) {
        if (target == null) return null;
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static Object allocateWithoutConstructor(Class<?> type) {
        try {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field field = unsafeClass.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            Object unsafe = field.get(null);
            Method allocateInstance = unsafeClass.getMethod("allocateInstance", Class.class);
            return allocateInstance.invoke(unsafe, type);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final class ServiceManagerHandler implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args)
            throws Throwable {
            String name = method.getName();
            Class<?> returnType = method.getReturnType();

            if ("addService".equals(name)) {
                if (args != null && args.length >= 2 && args[0] instanceof String
                    && args[1] instanceof IBinder) {
                    synchronized (MuplarServices.class) {
                        services.put((String)args[0], (IBinder)args[1]);
                    }
                }
                return null;
            }
            if ("getService".equals(name) || "checkService".equals(name)
                || "waitForService".equals(name)) {
                return getBinder(args != null && args.length > 0
                    ? String.valueOf(args[0]) : "");
            }
            if ("getService2".equals(name) || "checkService2".equals(name)) {
                return createService(
                    getBinder(args != null && args.length > 0
                        ? String.valueOf(args[0]) : ""));
            }
            if ("listServices".equals(name) || "getDeclaredInstances".equals(name)
                || "getUpdatableNames".equals(name)) {
                return Array.newInstance(returnType.getComponentType(), 0);
            }
            if ("isDeclared".equals(name)) {
                return Boolean.FALSE;
            }
            if ("updatableViaApex".equals(name)) {
                return null;
            }
            if ("asBinder".equals(name)) {
                return getBinder("servicemanager");
            }
            return defaultValue(returnType);
        }

        private Object createService(IBinder binder) throws Exception {
            Class<?> metadataClass = Class.forName("android.os.ServiceWithMetadata");
            Object metadata = metadataClass.getDeclaredConstructor().newInstance();
            Field serviceField = metadataClass.getField("service");
            serviceField.set(metadata, binder);
            Field lazyField = metadataClass.getField("isLazyService");
            lazyField.setBoolean(metadata, false);

            Class<?> serviceClass = Class.forName("android.os.Service");
            Method wrap = serviceClass.getMethod("serviceWithMetadata", metadataClass);
            return wrap.invoke(null, metadata);
        }
    }

    /** A real local Binder that reports unsupported transactions as errors. */
    private static final class UnavailableServiceBinder extends Binder {
        private final String descriptor;
        UnavailableServiceBinder(String descriptor) {
            this.descriptor = descriptor == null ? "" : descriptor;
        }
        @Override public String getInterfaceDescriptor() { return descriptor; }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == IBinder.INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(descriptor);
                return true;
            }
            if (reply != null && (flags & IBinder.FLAG_ONEWAY) == 0) {
                reply.writeException(new UnsupportedOperationException(
                    "System service " + descriptor + " transaction " + code + " is not implemented"));
                return true;
            }
            return false;
        }
    }
}
