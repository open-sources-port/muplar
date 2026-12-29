package com.muplar.runtime;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.List;

final class MuplarFramePresenter {
    private static final long LOOP_INTERVAL_MS = 500;
    private static final long FRAME_INTERVAL_MS = 33;
    private static final java.util.WeakHashMap<android.view.ViewTreeObserver, Boolean>
        observedTrees = new java.util.WeakHashMap<>();

    private static boolean nativeAvailable = true;
    private static long lastFrameUptime;
    private static long captureIntervalMs = FRAME_INTERVAL_MS;
    private static volatile boolean isPresenting;
    private static volatile WeakReference<View> currentRoot;
    private static boolean loopStarted;
    private static volatile int burstFrames;
    private static volatile boolean frameRequested;
    private static volatile boolean hasPresentedAny;
    private static Bitmap reusableBitmap;
    private static Canvas reusableCanvas;

    private MuplarFramePresenter() {
    }

    // 0 = failed, 1 = changed, 2 = unchanged.
    private static native int writeBitmapNative(Bitmap bitmap,
                                                    String path);

    /**
     * Schedules presentation for {@code root}, registers ViewTreeObserver
     * listeners for event-driven frame delivery upon invalidations/draws,
     * and starts a low-frequency idle heartbeat fallback.
     */
    static void schedule(final View root) {
        if (root == null) {
            return;
        }
        currentRoot = new WeakReference<>(root);
        captureIntervalMs = FRAME_INTERVAL_MS;
        burstFrames = 30;
        try {
            java.lang.reflect.Method getViewRootImpl =
                View.class.getDeclaredMethod("getViewRootImpl");
            getViewRootImpl.setAccessible(true);
            Object vri = getViewRootImpl.invoke(root);
            if (vri != null) {
                java.lang.reflect.Method dispatchAppVis =
                    vri.getClass().getMethod("dispatchAppVisibility", boolean.class);
                dispatchAppVis.invoke(vri, Boolean.TRUE);
            }
        } catch (Throwable ignored) {
        }
        try {
            android.os.Looper looper = android.os.Looper.getMainLooper();
            if (looper == null) {
                present(root);
                return;
            }
            final android.os.Handler handler = android.os.Handler.createAsync(looper);
            handler.post(new Runnable() {
                @Override public void run() {
                    if (!isCurrentRoot(root)) return;
                    present(root);
                    attachObserver(root, handler);
                }
            });
            startLoop(handler);
        } catch (Throwable error) {
            present(root);
        }
    }

    /**
     * Immediately schedules a frame presentation for the currently active root,
     * e.g. following input event dispatch or tab transitions.
     */
    static void requestImmediateFrame() {
        captureIntervalMs = FRAME_INTERVAL_MS;
        WeakReference<View> ref = currentRoot;
        View root = ref != null ? ref.get() : null;
        if (root != null) {
            try {
                android.os.Looper looper = android.os.Looper.getMainLooper();
                if (looper != null) {
                    android.os.Handler handler = android.os.Handler.createAsync(looper);
                    requestFrame(root, handler);
                } else {
                    present(root);
                }
            } catch (Throwable ignored) {
                present(root);
            }
        }
    }

    /**
     * Captures several frames after state changes that may animate without
     * going through a real hardware renderer invalidation path.
     */
    static void requestBurst() {
        WeakReference<View> ref = currentRoot;
        View root = ref != null ? ref.get() : null;
        if (root == null) {
            return;
        }
        burstFrames = Math.max(burstFrames, 12);
        requestImmediateFrame();
    }

    private static void attachObserver(final View root, final android.os.Handler handler) {
        try {
            android.view.ViewTreeObserver vto = root.getViewTreeObserver();
            if (vto == null || !vto.isAlive() || observedTrees.containsKey(vto)) {
                return;
            }
            observedTrees.put(vto, Boolean.TRUE);
            vto.addOnDrawListener(new android.view.ViewTreeObserver.OnDrawListener() {
                @Override public void onDraw() {
                    if (isPresenting) {
                        return;
                    }
                    requestFrame(root, handler);
                }
            });
            vto.addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                @Override public void onGlobalLayout() {
                    if (isPresenting) {
                        return;
                    }
                    requestFrame(root, handler);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static void requestFrame(final View root, final android.os.Handler handler) {
        if (!isCurrentRoot(root) || frameRequested || isPresenting) {
            return;
        }
        frameRequested = true;
        long delay = Math.max(0, captureIntervalMs -
            (android.os.SystemClock.uptimeMillis() - lastFrameUptime));
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                frameRequested = false;
                if (isCurrentRoot(root)) present(root);
            }
        }, delay);
    }

    private static boolean isCurrentRoot(View root) {
        WeakReference<View> ref = currentRoot;
        return root != null && ref != null && ref.get() == root;
    }

    /**
     * Stops the presenter loop from re-drawing whatever root it last had.
     */
    static void clear() {
        currentRoot = null;
        burstFrames = 0;
        frameRequested = false;
        hasPresentedAny = false;
        isPresenting = false;
        if (reusableBitmap != null && !reusableBitmap.isRecycled()) {
            try {
                reusableBitmap.recycle();
            } catch (Throwable ignored) {
            }
            reusableBitmap = null;
            reusableCanvas = null;
        }
    }

    private static void startLoop(final android.os.Handler handler) {
        if (loopStarted) {
            return;
        }
        String path = System.getenv("MUPLAR_ANDROID_SOFTWARE_FRAME_PATH");
        if (path == null || path.isEmpty()) {
            return;
        }
        loopStarted = true;
        System.out.println("[Muplar/Window] frame presenter event-driven loop active interval="
            + LOOP_INTERVAL_MS);
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                WeakReference<View> ref = currentRoot;
                View root = ref != null ? ref.get() : null;
                if (root != null) {
                    boolean dirty = false;
                    try {
                        dirty = root.isDirty();
                    } catch (Throwable ignored) {
                    }
                    if (burstFrames > 0 || dirty || !hasPresentedAny) {
                        if (burstFrames > 0) {
                            burstFrames--;
                        }
                        present(root);
                    }
                }
                handler.postDelayed(this, LOOP_INTERVAL_MS);
            }
        }, LOOP_INTERVAL_MS);
    }

    static void present(View root) {
        present(root, false);
    }

    static void present(View root, boolean force) {
        String path = System.getenv("MUPLAR_ANDROID_SOFTWARE_FRAME_PATH");
        if (root == null || !nativeAvailable) {
            return;
        }
        if (path == null || path.isEmpty()) {
            return;
        }
        if (isPresenting) {
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (!force && now - lastFrameUptime < captureIntervalMs) {
            return;
        }
        lastFrameUptime = now;
        isPresenting = true;
        try {
            if (root.getVisibility() != View.VISIBLE) {
                try {
                    root.setVisibility(View.VISIBLE);
                } catch (Throwable ignored) {
                }
            }
            int width = root.getWidth();
            int height = root.getHeight();
            if (width <= 0 || height <= 0) {
                width = MuplarDisplayConfig.widthPixels();
                height = MuplarDisplayConfig.heightPixels();
            }
            if (root.isLayoutRequested() || root.getWidth() <= 0 || root.getHeight() <= 0) {
                try {
                    int wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
                    int hSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY);
                    root.measure(wSpec, hSpec);
                    root.layout(0, 0, width, height);
                } catch (Throwable ignored) {
                }
            }
            width = Math.max(1, root.getWidth());
            height = Math.max(1, root.getHeight());
            if (reusableBitmap == null || reusableBitmap.isRecycled()
                || reusableBitmap.getWidth() != width
                || reusableBitmap.getHeight() != height) {
                if (reusableBitmap != null && !reusableBitmap.isRecycled()) {
                    try {
                        reusableBitmap.recycle();
                    } catch (Throwable ignored) {
                    }
                }
                reusableBitmap = Bitmap.createBitmap(width, height,
                    Bitmap.Config.ARGB_8888);
            }
            if (reusableCanvas == null) {
                reusableCanvas = new Canvas(reusableBitmap);
            } else {
                reusableCanvas.setBitmap(reusableBitmap);
            }
            reusableBitmap.eraseColor(Color.TRANSPARENT);
            if (System.getenv("MUPLAR_DEBUG_VIEWS") != null) {
                debugDumpViews(root, 0);
            }
            fixBubbleTextViews(root);
            root.draw(reusableCanvas);
            int result = writeBitmapNative(reusableBitmap, path);
            nativeAvailable = result != 0;
            captureIntervalMs = result == 2
                ? Math.min(LOOP_INTERVAL_MS, captureIntervalMs * 2) : FRAME_INTERVAL_MS;
            if (!nativeAvailable) {
                System.err.println("[Muplar/Window] software frame bridge disabled");
            } else {
                hasPresentedAny = true;
                if (result == 1) {
                    System.out.println("[Muplar/Window] software frame presented w="
                        + width + " h=" + height + " path=" + path);
                }
            }
        } catch (Throwable error) {
            System.err.println("[Muplar/Window] software frame failed: " +
                error.getClass().getName() + ": " + error.getMessage());
        } finally {
            lastFrameUptime = android.os.SystemClock.uptimeMillis();
            isPresenting = false;
        }
    }


    private static void fixBubbleTextViews(View v) {
        if (v == null) return;
        String cls = v.getClass().getSimpleName();
        if (cls.equals("AppsSearchContainerLayout")) {
            MuplarLayoutInflater.layoutSearchContainer(v);
        }
        if (cls.contains("BubbleTextView")) {
            if (v instanceof TextView) {
                TextView label = (TextView) v;
                float density = v.getResources().getDisplayMetrics().scaledDensity;
                float textSize = 13 * density;
                if (label.getPaddingLeft() != 0 || label.getPaddingTop() != 0 ||
                    label.getPaddingRight() != 0 || label.getPaddingBottom() != 0) {
                    label.setPadding(0, 0, 0, 0);
                }
                int iconGap = Math.round(4 * density);
                if (label.getCompoundDrawablePadding() != iconGap) {
                    label.setCompoundDrawablePadding(iconGap);
                }
                if (label.getTextSize() < textSize) {
                    label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, textSize);
                }
            }
            try {
                java.lang.reflect.Field fIcon = v.getClass().getDeclaredField("mIcon");
                fIcon.setAccessible(true);
                Object icon = fIcon.get(v);
                int iconSize = 144;
                if (icon != null) {
                    try {
                        java.lang.reflect.Field fBitmap = icon.getClass().getDeclaredField("mBitmap");
                        fBitmap.setAccessible(true);
                        Bitmap bmp = (Bitmap) fBitmap.get(icon);
                        if (bmp != null && bmp.getWidth() > 1) {
                            iconSize = bmp.getWidth();
                        }
                    } catch (Throwable ignored) {
                    }
                    android.graphics.drawable.Drawable d = (android.graphics.drawable.Drawable) icon;
                    android.graphics.Rect bounds = d.getBounds();
                    if (bounds.left != 0 || bounds.top != 0 ||
                        bounds.right != iconSize || bounds.bottom != iconSize) {
                        d.setBounds(0, 0, iconSize, iconSize);
                    }
                }
                java.lang.reflect.Field fIconSize = v.getClass().getDeclaredField("mIconSize");
                fIconSize.setAccessible(true);
                fIconSize.setInt(v, iconSize);

                java.lang.reflect.Field fDp = v.getClass().getDeclaredField("mDeviceProfile");
                fDp.setAccessible(true);
                Object dp = fDp.get(v);
                if (dp != null) {
                    try {
                        java.lang.reflect.Field fAllAppsIconSize = dp.getClass().getField("allAppsIconSizePx");
                        fAllAppsIconSize.setInt(dp, iconSize);
                    } catch (Throwable ignored) {
                    }
                    try {
                        java.lang.reflect.Field fCellW = dp.getClass().getField("allAppsCellWidthPx");
                        java.lang.reflect.Field fCellH = dp.getClass().getField("allAppsCellHeightPx");
                        if (fCellW.getInt(dp) < iconSize) {
                            fCellW.setInt(dp, 216);
                        }
                        if (fCellH.getInt(dp) < iconSize + 60) {
                            fCellH.setInt(dp, 216);
                        }
                    } catch (Throwable ignored) {
                    }
                }
                android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
                if (lp != null && lp.height > 0 && lp.height < iconSize + 60) {
                    lp.height = iconSize + 60;
                }
                if (v instanceof TextView && icon instanceof android.graphics.drawable.Drawable) {
                    TextView tv = (TextView) v;
                    android.graphics.drawable.Drawable[] cds = tv.getCompoundDrawables();
                    if (cds == null || cds[1] == null) {
                        try {
                            java.lang.reflect.Field fDisable = v.getClass().getDeclaredField("mDisableRelayout");
                            fDisable.setAccessible(true);
                            fDisable.setBoolean(v, true);
                            tv.setCompoundDrawables(null, (android.graphics.drawable.Drawable) icon, null, null);
                            fDisable.setBoolean(v, false);
                        } catch (Throwable t) {
                            tv.setCompoundDrawables(null, (android.graphics.drawable.Drawable) icon, null, null);
                        }
                    } else {
                        android.graphics.Rect bounds = cds[1].getBounds();
                        if (bounds.left != 0 || bounds.top != 0 ||
                            bounds.right != iconSize || bounds.bottom != iconSize) {
                            cds[1].setBounds(0, 0, iconSize, iconSize);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (cls.contains("BubbleTextView") && v instanceof TextView &&
            ((TextView) v).getLayout() == null && v.getWidth() > 0 && v.getHeight() > 0) {
            // Build the missing text layout directly. BubbleTextView can
            // suppress relayout requests while rebinding its compound icon.
            try {
                java.lang.reflect.Method assumeLayout = TextView.class.getDeclaredMethod("assumeLayout");
                assumeLayout.setAccessible(true);
                assumeLayout.invoke(v);
            } catch (ReflectiveOperationException error) {
                v.forceLayout();
                v.measure(View.MeasureSpec.makeMeasureSpec(v.getWidth(), View.MeasureSpec.EXACTLY),
                          View.MeasureSpec.makeMeasureSpec(v.getHeight(), View.MeasureSpec.EXACTLY));
                v.layout(v.getLeft(), v.getTop(), v.getRight(), v.getBottom());
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                fixBubbleTextViews(vg.getChildAt(i));
            }
        }
    }

    private static void debugDumpViews(View v, int depth) {
        if (v == null || depth > 10) return;
        String cls = v.getClass().getSimpleName();
        if ("all".equals(System.getenv("MUPLAR_DEBUG_VIEWS")) ||
            cls.contains("BubbleTextView") || cls.contains("AllApps") ||
            cls.contains("PredictionRow") || cls.contains("AppsSearchContainerLayout")) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < depth; i++) sb.append("  ");
            sb.append(cls).append(" w=").append(v.getWidth()).append(" h=").append(v.getHeight())
              .append(" vis=").append(v.getVisibility())
              .append(" x=").append(v.getLeft()).append(" y=").append(v.getTop())
              .append(" alpha=").append(v.getAlpha())
              .append(" translationY=").append(v.getTranslationY());
            if (v instanceof TextView) {
                try {
                    TextView textView = (TextView) v;
                    CharSequence text = textView.getText();
                    sb.append(" text=");
                    appendDebugText(sb, text, 256, 512);
                    sb.append(" textLength=").append(text == null ? 0 : text.length())
                      .append(" currentTextColor=")
                      .append(String.format(java.util.Locale.ROOT, "#%08X",
                          textView.getCurrentTextColor()))
                      .append(" textSizePx=").append(textView.getTextSize())
                      .append(" typeface=");
                    android.graphics.Typeface typeface = textView.getTypeface();
                    appendDebugText(sb, typeface == null ? null : typeface.toString(), 128, 256);
                    sb.append(" maxLines=").append(textView.getMaxLines());
                    android.text.Layout layout = textView.getLayout();
                    if (layout != null) {
                        sb.append(" layout=").append(layout.getClass().getSimpleName())
                          .append(" lines=").append(layout.getLineCount());
                        if (layout.getLineCount() > 0) {
                            sb.append(" firstLine=").append(layout.getLineStart(0))
                              .append(':').append(layout.getLineEnd(0))
                              .append(" lineWidth=").append(layout.getLineWidth(0))
                              .append(" ellipsis=").append(layout.getEllipsisCount(0));
                        }
                    }
                } catch (Throwable error) {
                    sb.append(" textDebugError=").append(error.getClass().getName());
                }
            }
            if (cls.contains("BubbleTextView")) {
                try {
                    java.lang.reflect.Field fIconSize = v.getClass().getDeclaredField("mIconSize");
                    fIconSize.setAccessible(true);
                    int iconSize = fIconSize.getInt(v);
                    java.lang.reflect.Field fIcon = v.getClass().getDeclaredField("mIcon");
                    fIcon.setAccessible(true);
                    Object icon = fIcon.get(v);
                    Object bounds = icon != null ? ((android.graphics.drawable.Drawable) icon).getBounds() : null;
                    sb.append(" mIconSize=").append(iconSize)
                      .append(" iconBounds=").append(bounds);
                    java.lang.reflect.Field fDp = v.getClass().getDeclaredField("mDeviceProfile");
                    fDp.setAccessible(true);
                    Object dp = fDp.get(v);
                    if (dp != null) {
                        java.lang.reflect.Field fAllAppsIconSize = dp.getClass().getField("allAppsIconSizePx");
                        java.lang.reflect.Field fIconSizePx = dp.getClass().getField("iconSizePx");
                        java.lang.reflect.Field fCellW = dp.getClass().getField("allAppsCellWidthPx");
                        java.lang.reflect.Field fCellH = dp.getClass().getField("allAppsCellHeightPx");
                        sb.append(" dp.allAppsIconSizePx=").append(fAllAppsIconSize.getInt(dp))
                          .append(" dp.iconSizePx=").append(fIconSizePx.getInt(dp))
                          .append(" dp.allAppsCell=").append(fCellW.getInt(dp)).append("x").append(fCellH.getInt(dp));
                    }
                } catch (Throwable t) {
                    sb.append(" err=").append(t.getMessage());
                }
            }
            System.out.println("[Muplar/ViewTree] " + sb.toString());
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                debugDumpViews(vg.getChildAt(i), depth + 1);
            }
        }
    }

    private static void appendDebugText(StringBuilder out, CharSequence value,
                                        int maxChars, int maxEscapedChars) {
        if (value == null) {
            out.append("null");
            return;
        }
        out.append('"');
        int escapedLength = 0;
        int index = 0;
        int length = value.length();
        while (index < length && index < maxChars) {
            char c = value.charAt(index);
            String escaped;
            switch (c) {
                case '\\': escaped = "\\\\"; break;
                case '"': escaped = "\\\""; break;
                case '\n': escaped = "\\n"; break;
                case '\r': escaped = "\\r"; break;
                case '\t': escaped = "\\t"; break;
                default:
                    escaped = c < 0x20 || c == 0x7f || c == 0x2028 || c == 0x2029
                        ? String.format(java.util.Locale.ROOT, "\\u%04X", (int) c)
                        : String.valueOf(c);
            }
            if (escapedLength + escaped.length() > maxEscapedChars) break;
            out.append(escaped);
            escapedLength += escaped.length();
            index++;
        }
        out.append('"');
        if (index < length) out.append("(truncated)");
    }
}
