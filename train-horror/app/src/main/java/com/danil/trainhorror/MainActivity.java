package com.danil.trainhorror;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;

// Thin Android host shell (~145 lines): zero game logic, zero rendering, zero audio synthesis.
// Everything runs inside Rust `libvagon0.so` (GLES2 + AAudio + pure-Rust simulation/UI/input).
public class MainActivity extends Activity implements SurfaceHolder.Callback, Choreographer.FrameCallback {
    static {
        System.loadLibrary("vagon0");
    }

    private static native void nativeInit(AssetManager assets, String meta, String run, long seed);
    private static native void nativeSurfaceCreated(Surface surface);
    private static native void nativeSurfaceChanged(int w, int h);
    private static native void nativeSurfaceDestroyed();
    private static native void nativeResume();
    private static native void nativePause();
    private static native int nativeTouch(int action, int pointerId, float x, float y);
    private static native int nativeBack();
    private static native int nativeFrame(float dt);
    private static native String nativeExportMeta();
    private static native String nativeExportRun();

    private SharedPreferences prefs;
    private SurfaceView surfaceView;
    private boolean surfaceReady = false;
    private boolean running = false;
    private long lastFrameNs = 0L;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("train_horror", MODE_PRIVATE);
        nativeInit(
            getAssets(),
            prefs.getString("meta", ""),
            prefs.getString("run_state", ""),
            System.nanoTime()
        );
        surfaceView = new SurfaceView(this) {
            @Override public boolean onTouchEvent(MotionEvent e) {
                int mask = e.getActionMasked();
                int idx = e.getActionIndex();
                int flags = 0;
                switch (mask) {
                    case MotionEvent.ACTION_DOWN:
                    case MotionEvent.ACTION_POINTER_DOWN:
                        flags = nativeTouch(0, e.getPointerId(idx), e.getX(idx), e.getY(idx));
                        break;
                    case MotionEvent.ACTION_MOVE:
                        for (int p = 0; p < e.getPointerCount(); p++) {
                            flags |= nativeTouch(1, e.getPointerId(p), e.getX(p), e.getY(p));
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_POINTER_UP:
                        flags = nativeTouch(2, e.getPointerId(idx), e.getX(idx), e.getY(idx));
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        flags = nativeTouch(3, -1, 0f, 0f);
                        break;
                }
                int vibMs = flags >>> 1;
                if (vibMs > 0) vibrate(vibMs);
                if ((flags & 1) != 0) saveAll();
                return true;
            }
        };
        surfaceView.getHolder().addCallback(this);
        setContentView(surfaceView);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemBars();
    }

    private void hideSystemBars() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
        );
    }

    private void saveAll() {
        SharedPreferences.Editor ed = prefs.edit();
        ed.putString("meta", nativeExportMeta());
        String run = nativeExportRun();
        if (run != null && !run.isEmpty()) ed.putString("run_state", run);
        else ed.remove("run_state");
        ed.apply();
    }

    private void vibrate(int ms) {
        if (ms <= 0) return;
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception ignored) {}
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    @Override protected void onResume() {
        super.onResume();
        hideSystemBars();
        running = true;
        lastFrameNs = 0L;
        nativeResume();
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override protected void onPause() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        nativePause();
        saveAll();
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (nativeBack() == 0) super.onBackPressed();
    }

    @Override public void doFrame(long frameTimeNanos) {
        if (!running) return;
        float dt = lastFrameNs == 0L ? 0.016f : Math.min(0.05f, (frameTimeNanos - lastFrameNs) / 1e9f);
        lastFrameNs = frameTimeNanos;
        if (surfaceReady) {
            int flags = nativeFrame(dt);
            int vibMs = flags >>> 1;
            if (vibMs > 0) vibrate(vibMs);
            if ((flags & 1) != 0) saveAll();
        }
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        nativeSurfaceCreated(holder.getSurface());
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        nativeSurfaceChanged(width, height);
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        nativeSurfaceDestroyed();
    }
}
