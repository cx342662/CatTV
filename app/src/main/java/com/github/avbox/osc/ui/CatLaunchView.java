package com.github.avbox.osc.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Non-interactive launch art. Decode only the current and next sheets, never block first layout. */
public final class CatLaunchView extends View implements Runnable {
    private static final int SHEETS = 6, FRAMES = 8, COLUMNS = 4, FPS = 30;
    private static final int END = SHEETS * FRAMES * 1000 / FPS, FADE = END - 200;
    private static WeakReference<CatLaunchView> active = new WeakReference<>(null);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect source = new Rect(), target = new Rect();
    private final Runnable timeout = this::close;
    private final boolean wide;
    private Bitmap backdrop, current, next;
    private long start;
    private int index;
    private volatile boolean closed;

    static void show(Activity activity) {
        if (activity.isFinishing()) return;
        CatLaunchView previous = active.get();
        if (previous != null) previous.close();
        if (android.os.Build.VERSION.SDK_INT >= 26 ? !android.animation.ValueAnimator.areAnimatorsEnabled() :
                Settings.Global.getFloat(activity.getContentResolver(),
                        Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0) return;
        CatLaunchView view = new CatLaunchView(activity);
        active = new WeakReference<>(view);
        ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();
        root.addView(view, new ViewGroup.LayoutParams(-1, -1));
        view.ui.postDelayed(view.timeout, 2150);
        view.queue(0);
    }

    public static void dismiss(Activity activity) {
        CatLaunchView view = active.get();
        if (view != null && view.getContext() == activity) view.close();
    }

    private CatLaunchView(Context context) {
        super(context);
        wide = getResources().getConfiguration().orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setClickable(false);
        setFocusable(false);
    }

    private Bitmap load(String name) throws IOException {
        try (InputStream in = getContext().getAssets().open(name)) {
            Bitmap image = BitmapFactory.decodeStream(in);
            if (image == null) throw new IOException(name);
            return image;
        }
    }

    private void queue(int sheet) {
        if (sheet >= SHEETS || closed) return;
        decoder.execute(() -> {
            try {
                Bitmap sky = sheet == 0 ? load(wide ? "cattv_wide.jpg" : "cattv_tall.jpg") : null;
                if (closed) return;
                Bitmap frames = load("cattv_cat_" + sheet + ".webp");
                if (closed) return;
                ui.post(() -> {
                    if (closed) return;
                    if (sheet == 0) {
                        backdrop = sky;
                        current = frames;
                        queue(1);
                        invalidate();
                    } else {
                        next = frames;
                    }
                });
            } catch (IOException | RuntimeException | OutOfMemoryError unavailable) {
                if (!closed) ui.post(this::close);
            }
        });
    }

    @Override public void run() {
        if (closed) return;
        if (SystemClock.uptimeMillis() - start >= END) close();
        else invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (closed) return;
        if (current == null) { canvas.drawColor(0xff100e1d); return; }
        long now = SystemClock.uptimeMillis();
        if (start == 0) {
            start = now;
            ui.removeCallbacks(timeout);
            ui.postDelayed(timeout, END + 250);
        }
        int elapsed = (int)(now - start);
        int frame = Math.min(SHEETS * FRAMES - 1, elapsed * FPS / 1000);
        if (frame / FRAMES > index && next != null) {
            current = next;
            next = null;
            index++;
            queue(index + 1);
        }
        int tile = Math.min(FRAMES - 1, frame - index * FRAMES);
        int w = getWidth(), h = getHeight();
        float p = Math.max(0f, Math.min(1f, (elapsed - FADE) / (float)(END - FADE)));
        paint.setAlpha(Math.round(255f * (1f - p * p * (3f - 2f * p))));
        target.set(0, 0, w, h);
        canvas.drawBitmap(backdrop, null, target, paint);
        int size = Math.round(Math.min(w, h) * 900f / (w > h ? 1540 : 1200));
        int x = (w - size) / 2, y = Math.round(h * (w > h ? .498f : .472f)) - size / 2;
        target.set(x, y, x + size, y + size);
        int side = current.getWidth() / COLUMNS;
        int sx = (tile % COLUMNS) * side, sy = (tile / COLUMNS) * side;
        source.set(sx, sy, sx + side, sy + side);
        canvas.drawBitmap(current, source, target, paint);
        postOnAnimation(this);
    }

    private void close() {
        if (closed) return;
        dispose();
        if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
    }

    private void dispose() {
        closed = true;
        if (active.get() == this) active.clear();
        removeCallbacks(this);
        ui.removeCallbacksAndMessages(null);
        decoder.shutdownNow();
        current = next = backdrop = null;
    }

    @Override protected void onDetachedFromWindow() {
        if (!closed) dispose();
        super.onDetachedFromWindow();
    }
}
