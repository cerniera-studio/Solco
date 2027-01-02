package com.fergusonconsultancy.solco;

import android.app.WallpaperColors;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.wallpaper.WallpaperService;
import android.view.MotionEvent;
import android.view.SurfaceHolder;

/**
 * The live wallpaper. Android hands each screen a drawing surface; a GLSurfaceView is pointed at
 * it (the same host Fusion Dial runs on the Fold) and a SolcoRenderer draws into it on request.
 *
 * Forces it listens for, only while visible: the fold (which screen arrives), the hinge's speed,
 * a finger, and the minute (for the sun). Hidden, it listens to nothing and draws nothing.
 */
public class SolcoWallpaperService extends WallpaperService {

    private final Handler handler = new Handler(Looper.getMainLooper());

    /** Crinale's record: one sample a minute, only while the service lives. Asleep, nothing runs. */
    private final Runnable growth = new Runnable() {
        @Override
        public void run() {
            Growth.tick(SolcoWallpaperService.this);
            handler.postDelayed(this, 60_000L);
        }
    };

    /**
     * Orma's record: the phone's step counter, heard for as long as Solco is set and physical
     * activity is allowed. The hardware counts on its own and hands over its total in batches
     * (at most every five minutes), so listening costs next to nothing.
     */
    private final SensorEventListener stepListener = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent e) {
            if (e.values.length > 0) Steps.reading(SolcoWallpaperService.this, e.values[0], e.timestamp);
        }

        @Override
        public void onAccuracyChanged(Sensor s, int accuracy) {
        }
    };
    private boolean counting;

    /** Starts the step counter once it is allowed; safe to call often. */
    void countSteps() {
        if (counting || !Steps.INSTANCE.allowed(this)) return;
        Sensor s = Steps.INSTANCE.sensor(this);
        SensorManager sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (s == null || sm == null) return;
        counting = sm.registerListener(stepListener, s, SensorManager.SENSOR_DELAY_NORMAL, 300_000_000);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Growth.start(this);
        handler.postDelayed(growth, 60_000L);
        // Delta was retired on 5 Dec 2026: its week of charges is no longer kept
        Prefs.of(this).edit().remove("charges").remove("charge_open").apply();
        countSteps();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(growth);
        if (counting) {
            SensorManager sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            if (sm != null) sm.unregisterListener(stepListener);
            counting = false;
        }
        Steps.save(this);
        super.onDestroy();
    }

    @Override
    public Engine onCreateEngine() {
        return new SolcoEngine();
    }

    private class SolcoEngine extends Engine implements SharedPreferences.OnSharedPreferenceChangeListener {

        /** A GLSurfaceView that draws into the wallpaper's surface instead of its own. */
        private class GLView extends GLSurfaceView {
            GLView(Context context) {
                super(context);
            }

            @Override
            public SurfaceHolder getHolder() {
                return getSurfaceHolder();
            }

            void destroy() {
                super.onDetachedFromWindow();
            }
        }

        private GLView view;
        private SolcoRenderer renderer;
        private boolean visible;
        private boolean tall = true;
        private boolean listening;
        private int rotation;

        /** Marea and Scia: the battery's level and charging, as they change. */
        private final BroadcastReceiver battery = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (view == null) return;
                kotlin.Pair<Float, Boolean> p = Power.INSTANCE.from(i);
                final float level = p.getFirst();
                final boolean charging = p.getSecond();
                view.queueEvent(() -> renderer.power(level, charging));
                view.requestRender();
            }
        };

        /** Velatura's cloud, and Scia's, Deserto's and Orma's wind: asked for while on screen, at most every 20 minutes (see [Weather]). */
        private void weather() {
            Context c = SolcoWallpaperService.this;
            if (view == null || !visible || !Weather.wanted(c, Prefs.style(c)) || !Weather.INSTANCE.due(c)) return;
            Weather.INSTANCE.fetch(c, changed -> {
                GLView v = view;
                if (v != null) { v.queueEvent(() -> renderer.refresh()); v.requestRender(); }
                return kotlin.Unit.INSTANCE;
            });
        }

        /**
         * The phone locking and unlocking, so the family's still is never taken from the lock screen.
         * Heard for as long as the engine lives, since the screen goes dark first.
         */
        private final BroadcastReceiver lock = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                GLView v = view;
                if (v == null) return;
                final boolean locked = !Intent.ACTION_USER_PRESENT.equals(i.getAction()) && keyguardLocked();
                v.queueEvent(() -> renderer.locked(locked));
                v.requestRender();
                if (Intent.ACTION_USER_PRESENT.equals(i.getAction())) handler.removeCallbacks(unlocking);
                else if (locked) { handler.removeCallbacks(unlocking); handler.postDelayed(unlocking, 300); }
            }
        };

        /**
         * Android's word that the phone is unlocked can come seconds late, with the home screen already in
         * view. So while the lock screen shows this wallpaper, and only then, it is asked three times a second.
         */
        private final Runnable unlocking = new Runnable() {
            @Override
            public void run() {
                GLView v = view;
                if (v == null || !visible) return;
                if (keyguardLocked()) { handler.postDelayed(this, 300); return; }
                v.queueEvent(() -> renderer.locked(false));
                v.requestRender();
            }
        };

        private boolean keyguardLocked() {
            android.app.KeyguardManager k = (android.app.KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            return k != null && k.isKeyguardLocked();
        }

        /** Copertina: the sleeve changed (or the music stopped). The renderer reads the colours again on refresh. */
        private final BroadcastReceiver copertina = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                GLView v = view;
                if (v == null) return;
                v.queueEvent(() -> renderer.refresh());
                v.requestRender();
            }
        };

        /** Quiete: Battery Saver or Riserva's reserve lamp has come on, or gone. */
        private final Quiete.Heard quiete = still -> {
            GLView v = view;
            if (v == null) return;
            v.queueEvent(() -> renderer.hush(still));
            v.requestRender();
        };

        /** Whether a frame has been asked for and not yet drawn. */
        private final java.util.concurrent.atomic.AtomicBoolean asked = new java.util.concurrent.atomic.AtomicBoolean();

        /**
         * The next frame, asked for on the screen's own beat (25 Dec 2026). Asked for as soon as the last was
         * drawn, frames queue up behind the screen, and Scia, which draws without a pause, could be left waiting
         * on a picture no longer shown: black for as long as that lasted. One a beat never queues, and flows evenly.
         */
        private final android.view.Choreographer.FrameCallback beat = t -> {
            asked.set(false);
            GLView v = view;
            if (v != null && visible) v.requestRender();
        };

        /** Called from the drawing thread, or the one that builds the grain. */
        private void next() {
            if (asked.compareAndSet(false, true)) handler.post(() -> android.view.Choreographer.getInstance().postFrameCallback(beat));
        }

        private final BroadcastReceiver clock = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                if (view == null) return;
                final boolean locked = keyguardLocked();
                view.queueEvent(() -> { renderer.locked(locked); renderer.refresh(); });
                view.requestRender();
                weather();
                turno();
            }
        };

        /** Turno: the pairing last worn, so the system hears of a new finish's colours when dawn brings it. */
        private String worn;

        private void turno() {
            String w = Turno.wornKey(SolcoWallpaperService.this);
            if (worn != null && !worn.equals(w)) notifyColorsChanged();
            worn = w;
        }

        /** Sveglia's dawn: its see-through alarm screen says how far the dawn has come, about once a second. */
        private final BroadcastReceiver dawn = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                DawnGlow.INSTANCE.set(i.getFloatExtra(DawnGlow.EXTRA_P, -1f));
                if (view == null) return;
                view.requestRender();
            }
        };

        @Override
        public void onCreate(SurfaceHolder surfaceHolder) {
            super.onCreate(surfaceHolder);
            setTouchEventsEnabled(true);
            Context c = SolcoWallpaperService.this;
            renderer = new SolcoRenderer(c, this::next);
            view = new GLView(c);
            view.setEGLContextClientVersion(2);
            view.setPreserveEGLContextOnPause(true);
            view.setRenderer(renderer);
            view.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
            Prefs.of(c).registerOnSharedPreferenceChangeListener(this);
            renderer.setPreview(isPreview());
            renderer.locked(keyguardLocked());
            Quiete.listen(c, quiete);
            view.queueEvent(() -> renderer.hush(Quiete.getNow()));
            IntentFilter lf = new IntentFilter();
            lf.addAction(Intent.ACTION_SCREEN_OFF);
            lf.addAction(Intent.ACTION_SCREEN_ON);
            lf.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(lock, lf, Context.RECEIVER_NOT_EXPORTED);
            else c.registerReceiver(lock, lf);
            // The hinge (the Kit's) is heard for as long as the wallpaper is set: the screen goes dark
            // before the hinge finishes moving, so a visible-only listener never had a fold's readings
            Diag.hinge(c, FoldWatch.listen(c));
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            // Before the renderer hears of the new size, so a turned screen is built the right way round
            rotation = rotation();
            if (renderer != null) renderer.setRotation(rotation);
            super.onSurfaceChanged(holder, format, width, height);
            // One UI hands over a zero-size surface mid-fold: neither screen, so not an arrival
            if (width <= 0 || height <= 0) return;
            // Cover or main from the shape, either way round: turning the cover is not a fold
            tall = FoldWatch.tall(width, height);
            Diag.seen(SolcoWallpaperService.this, tall, width, height, displayId());
            if (visible) arrive();
        }

        /** The display's rotation (Surface.ROTATION_*), for which way a turned screen faces. */
        private int rotation() {
            try {
                Context d = getDisplayContext();
                return d != null && d.getDisplay() != null ? d.getDisplay().getRotation() : 0;
            } catch (Throwable t) {
                return 0;
            }
        }

        private int displayId() {
            try {
                Context d = getDisplayContext();
                return d != null && d.getDisplay() != null ? d.getDisplay().getDisplayId() : -1;
            } catch (Throwable t) {
                return -1;
            }
        }

        /** A screen arrived. If it is not the one that was last seen, the phone folded or opened. */
        private void arrive() {
            if (view == null) return;
            final int dir = FoldWatch.arrive(tall);
            if (dir != 0) {
                final boolean fast = FoldWatch.fast(SolcoWallpaperService.this);
                view.queueEvent(() -> renderer.stir(dir, fast));
            }
            view.requestRender();
        }

        @Override
        public void onVisibilityChanged(boolean v) {
            super.onVisibilityChanged(v);
            visible = v;
            if (view == null) return;
            // Alba rises only where it can be seen
            renderer.setVisible(v);
            if (v) {
                view.onResume();
                // Before the fold is heard of, so a still wallpaper never starts to move
                Quiete.look(SolcoWallpaperService.this);
                listen(true);
                // Orma: physical activity may have been allowed in Settings since the service began
                countSteps();
                final boolean locked = keyguardLocked();
                view.queueEvent(() -> { renderer.locked(locked); renderer.refresh(); });
                handler.removeCallbacks(unlocking);
                if (locked) handler.postDelayed(unlocking, 300);
                arrive();
                weather();
                turno();
            } else {
                // Sentiero's trail, written once on the way out of sight rather than on every touch
                Trail.INSTANCE.save(SolcoWallpaperService.this);
                Steps.save(SolcoWallpaperService.this);
                listen(false);
                view.onPause();
            }
        }

        private void listen(boolean on) {
            if (on == listening) return;
            listening = on;
            Context c = SolcoWallpaperService.this;
            if (on) {
                IntentFilter f = new IntentFilter();
                f.addAction(Intent.ACTION_TIME_TICK);
                f.addAction(Intent.ACTION_TIME_CHANGED);
                f.addAction(Intent.ACTION_TIMEZONE_CHANGED);
                if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(clock, f, Context.RECEIVER_NOT_EXPORTED);
                else c.registerReceiver(clock, f);
                if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED);
                else c.registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                // Sveglia is another app, so this one is exported; it only carries the dawn's progress
                if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(dawn, new IntentFilter(DawnGlow.ACTION), Context.RECEIVER_EXPORTED);
                else c.registerReceiver(dawn, new IntentFilter(DawnGlow.ACTION));
                // Copertina (26 Nov 2026): Fold Widgets says the sleeve's colours changed; only ever a re-read
                if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(copertina, new IntentFilter(Copertina.CHANGED), Context.RECEIVER_EXPORTED);
                else c.registerReceiver(copertina, new IntentFilter(Copertina.CHANGED));
            } else {
                try {
                    c.unregisterReceiver(clock);
                } catch (IllegalArgumentException ignored) {
                }
                try {
                    c.unregisterReceiver(battery);
                } catch (IllegalArgumentException ignored) {
                }
                try {
                    c.unregisterReceiver(dawn);
                } catch (IllegalArgumentException ignored) {
                }
                try {
                    c.unregisterReceiver(copertina);
                } catch (IllegalArgumentException ignored) {
                }
            }
        }

        @Override
        public void onTouchEvent(MotionEvent e) {
            if (view != null) {
                final float x = e.getX(), y = e.getY();
                final int a = e.getActionMasked();
                final boolean down = a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE;
                // Every place the finger has been since the last event, so a quick curve stays a curve
                final int n = a == MotionEvent.ACTION_MOVE ? e.getHistorySize() : 0;
                final float[] was = new float[2 * n];
                for (int i = 0; i < n; i++) { was[2 * i] = e.getHistoricalX(i); was[2 * i + 1] = e.getHistoricalY(i); }
                view.queueEvent(() -> {
                    for (int i = 0; i < n; i++) renderer.touch(was[2 * i], was[2 * i + 1], true);
                    renderer.touch(x, y, down);
                });
                view.requestRender();
            }
            super.onTouchEvent(e);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences p, String key) {
            // Velatura on or off: only the disc changes, and it glides there
            if (Velatura.KEY.equals(key) && view != null) {
                weather();
                view.queueEvent(() -> renderer.refresh());
                view.requestRender();
                return;
            }
            if (!Prefs.isLook(key) || view == null) return;
            weather();
            view.queueEvent(() -> renderer.rebuild());
            view.requestRender();
            notifyColorsChanged();
        }

        @Override
        public WallpaperColors onComputeColors() {
            return Look.colors(SolcoWallpaperService.this);
        }

        @Override
        public void onDestroy() {
            Prefs.of(SolcoWallpaperService.this).unregisterOnSharedPreferenceChangeListener(this);
            Trail.INSTANCE.save(SolcoWallpaperService.this);
            try { SolcoWallpaperService.this.unregisterReceiver(lock); } catch (IllegalArgumentException ignored) { }
            handler.removeCallbacks(unlocking);
            Quiete.unlisten(quiete);
            listen(false);
            FoldWatch.unlisten();
            if (view != null) {
                view.destroy();
                view = null;
            }
            super.onDestroy();
        }
    }
}
