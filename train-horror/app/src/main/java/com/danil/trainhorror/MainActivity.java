package com.danil.trainhorror;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import java.io.InputStream;
import java.util.*;

// Тонкая Android-обёртка: Canvas исполняет команды Render, касания — через чистый InputRouter
// (мультитач, приоритет кнопок +22px, нулевой сдвиг героя от нажатий интерфейса).
// Управляет SoundEngine, вибрацией, замером времени кадра и мгновенным сохранением mid-action.
public class MainActivity extends Activity {
    Game game;
    GameView view;
    SharedPreferences prefs;
    SoundEngine sound;
    InputRouter router = new InputRouter();
    long lastT = 0;
    long createStartNs = 0;
    float frameMsAcc = 0f;
    int frameCountAcc = 0;

    @Override protected void onCreate(Bundle b) {
        createStartNs = System.nanoTime();
        super.onCreate(b);
        prefs = getSharedPreferences("train_horror", MODE_PRIVATE);
        Game.Meta meta = Game.Meta.parse(prefs.getString("meta", ""));
        game = new Game(meta, System.nanoTime());
        String savedRun = prefs.getString("run_state", "");
        if (!savedRun.isEmpty()) {
            game.restoreRun(savedRun);
        }
        sound = new SoundEngine();
        sound.setMuted(meta.muted);
        view = new GameView(this);
        setContentView(view);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemBars();
        game.coldStartMs = (System.nanoTime() - createStartNs) / 1_000_000L;
    }

    private void hideSystemBars() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    void saveAll() {
        SharedPreferences.Editor ed = prefs.edit();
        ed.putString("meta", game.meta.serialize());
        if (game.hasActiveRun) ed.putString("run_state", game.serializeRun());
        else ed.remove("run_state");
        ed.apply();
        game.saveDirty = false;
    }

    @Override protected void onResume() {
        super.onResume();
        hideSystemBars();
        if (sound != null) {
            sound.setMuted(game.meta.muted);
            sound.start();
        }
    }

    @Override protected void onPause() {
        super.onPause();
        if (game != null) router.onCancel(game);
        lastT = 0;
        saveAll();
        if (sound != null) sound.stop();
    }

    @Override protected void onDestroy() {
        if (view != null) view.recycleBitmaps();
        if (sound != null) sound.stop();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (game.state == Game.NOTE) {
            game.closeNote();
        } else if (game.state == Game.PLAY) {
            game.togglePause();
            saveAll();
        } else if (game.state == Game.PAUSE) {
            game.togglePause();
        } else if (game.state == Game.DIALOGUE) {
            game.activeNpcComp = -1;
            game.setState(Game.PLAY);
            game.sfx("ui_soft");
        } else if (game.state == Game.HELP || game.state == Game.JOURNAL || game.state == Game.BACKPACK || game.state == Game.SETTINGS) {
            game.handleButton("back");
            game.sfx("ui_soft");
        } else if (game.state == Game.INTRO) {
            game.setState(Game.MENU);
            game.sfx("ui_soft");
        } else {
            super.onBackPressed();
        }
    }

    void flushSounds() {
        if (sound == null) { game.sounds.clear(); return; }
        sound.updateState(game);
        if (!game.sounds.isEmpty()) {
            for (String s : game.sounds) sound.play(s);
            game.sounds.clear();
        }
    }

    void press(String id, Render.Btn btn) {
        if (id == null) return;
        if (btn != null && btn.disabled) {
            game.explainDisabled(id);
            flushSounds();
            if (game.vibrateMs > 0) { vibrate(game.vibrateMs); game.vibrateMs = 0; }
            return;
        }
        game.handleButton(id);
        if ("mute".equals(id) && sound != null) {
            sound.setMuted(game.meta.muted);
        }
        if ("vibrate".equals(id) && game.meta.vibrate) {
            vibrate(30);
        }
        flushSounds();
        if (game.vibrateMs > 0) { vibrate(game.vibrateMs); game.vibrateMs = 0; }
        saveAll();
    }

    void vibrate(long ms) {
        if (!game.meta.vibrate) return;
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception ignored) {}
    }

    class GameView extends View {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint imgPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        RectF tmpRect = new RectF();
        Path tmpPath = new Path();
        Map<String, Bitmap> bitmaps = new HashMap<>();

        private final InputRouter.ActionSink sink = new InputRouter.ActionSink() {
            @Override public void onButtonPress(String id, Render.Btn btn) { press(id, btn); }
            @Override public void onRipple(float x, float y, int color) { game.addRipple(x, y, color); }
        };

        Bitmap bmp(String name) {
            Bitmap b = bitmaps.get(name);
            if (b == null) {
                try (InputStream in = getAssets().open(name + ".png")) {
                    b = BitmapFactory.decodeStream(in);
                } catch (Exception e) {
                    b = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
                }
                bitmaps.put(name, b);
            }
            return b;
        }

        void recycleBitmaps() {
            for (Bitmap b : bitmaps.values()) {
                if (b != null && !b.isRecycled()) b.recycle();
            }
            bitmaps.clear();
        }

        GameView(Context c) { super(c); setFocusable(true); }

        @Override protected void onDraw(Canvas cv) {
            long frameStartNs = System.nanoTime();
            float dt = lastT == 0 ? 0.016f : Math.min(0.05f, (frameStartNs - lastT) / 1e9f);
            lastT = frameStartNs;

            router.tickMove(game, dt);
            game.tick(dt);
            flushSounds();
            if (game.saveDirty) saveAll();
            if (game.vibrateMs > 0) { vibrate(game.vibrateMs); game.vibrateMs = 0; }

            float scale = Math.min(getWidth() / (float) Render.W, getHeight() / (float) Render.H);
            float ox = (getWidth() - Render.W * scale) / 2f;
            float oy = (getHeight() - Render.H * scale) / 2f;

            cv.drawColor(0xFF05070A);
            cv.save();
            cv.translate(ox, oy);
            cv.scale(scale, scale);
            cv.clipRect(0, 0, Render.W, Render.H);

            for (DrawCmd d : Render.frame(game)) {
                paint.setColor(d.color);
                paint.setStyle(Paint.Style.FILL);
                switch (d.type) {
                    case DrawCmd.RECT:
                        cv.drawRect(d.x, d.y, d.x + d.w, d.y + d.h, paint);
                        break;
                    case DrawCmd.ROUND_RECT:
                        tmpRect.set(d.x, d.y, d.x + d.w, d.y + d.h);
                        cv.drawRoundRect(tmpRect, d.radius, d.radius, paint);
                        break;
                    case DrawCmd.ROUND_RECT_STROKE:
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setStrokeWidth(Math.max(1f, d.size));
                        tmpRect.set(d.x, d.y, d.x + d.w, d.y + d.h);
                        cv.drawRoundRect(tmpRect, d.radius, d.radius, paint);
                        break;
                    case DrawCmd.CIRCLE:
                        tmpRect.set(d.x - d.w, d.y - d.h, d.x + d.w, d.y + d.h);
                        cv.drawOval(tmpRect, paint);
                        break;
                    case DrawCmd.POLY:
                        if (d.pts != null && d.pts.length >= 6) {
                            tmpPath.reset();
                            tmpPath.moveTo(d.pts[0], d.pts[1]);
                            for (int i = 2; i < d.pts.length; i += 2) tmpPath.lineTo(d.pts[i], d.pts[i + 1]);
                            tmpPath.close();
                            cv.drawPath(tmpPath, paint);
                        }
                        break;
                    case DrawCmd.IMAGE: {
                        Bitmap b = bmp(d.text);
                        imgPaint.setAlpha(Math.max(0, Math.min(255, d.color)));
                        boolean smooth = d.text.startsWith("logo") || d.text.startsWith("bg_") || d.text.startsWith("paper_");
                        imgPaint.setFilterBitmap(smooth);
                        tmpRect.set(d.x, d.y, d.x + d.w, d.y + d.h);
                        boolean hasRot = Math.abs(d.rot) > 0.01f;
                        if (hasRot || d.size == 1) {
                            cv.save();
                            if (hasRot) cv.rotate(d.rot, d.pivotX, d.pivotY);
                            if (d.size == 1) cv.scale(-1, 1, d.x + d.w / 2f, 0);
                            cv.drawBitmap(b, null, tmpRect, imgPaint);
                            cv.restore();
                        } else {
                            cv.drawBitmap(b, null, tmpRect, imgPaint);
                        }
                        break;
                    }
                    case DrawCmd.LINE:
                        paint.setStrokeWidth(Math.max(1f, d.size));
                        paint.setStyle(Paint.Style.STROKE);
                        cv.drawLine(d.x, d.y, d.w, d.h, paint);
                        break;
                    case DrawCmd.TEXT:
                        paint.setTextSize(d.size);
                        Typeface tf = d.serif
                            ? (d.bold ? Typeface.create(Typeface.SERIF, Typeface.BOLD) : Typeface.SERIF)
                            : (d.bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                        paint.setTypeface(tf);
                        paint.setTextAlign(d.center ? Paint.Align.CENTER : Paint.Align.LEFT);
                        cv.drawText(d.text, d.x, d.y, paint);
                        break;
                    case DrawCmd.CLIP_PUSH:
                        cv.save();
                        cv.clipRect(d.x, d.y, d.x + d.w, d.y + d.h);
                        break;
                    case DrawCmd.CLIP_POP:
                        cv.restore();
                        break;
                }
            }
            cv.restore();

            // Замер длительности рендера кадра (#24).
            float fms = (System.nanoTime() - frameStartNs) / 1_000_000f;
            frameMsAcc += fms;
            frameCountAcc++;
            if (frameCountAcc >= 30) {
                game.avgFrameMs = frameMsAcc / frameCountAcc;
                frameMsAcc = 0f;
                frameCountAcc = 0;
            }
            postInvalidateDelayed(16);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float scale = Math.min(getWidth() / (float) Render.W, getHeight() / (float) Render.H);
            float ox = (getWidth() - Render.W * scale) / 2f;
            float oy = (getHeight() - Render.H * scale) / 2f;

            int act = e.getActionMasked();
            int idx = e.getActionIndex();
            switch (act) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN: {
                    int pid = e.getPointerId(idx);
                    float x = (e.getX(idx) - ox) / scale;
                    float y = (e.getY(idx) - oy) / scale;
                    router.onPointerDown(game, pid, x, y, sink);
                    break;
                }
                case MotionEvent.ACTION_MOVE: {
                    int count = e.getPointerCount();
                    for (int p = 0; p < count; p++) {
                        int pid = e.getPointerId(p);
                        float x = (e.getX(p) - ox) / scale;
                        float y = (e.getY(p) - oy) / scale;
                        router.onPointerMove(game, pid, x, y);
                    }
                    break;
                }
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_UP: {
                    int pid = e.getPointerId(idx);
                    router.onPointerUp(game, pid);
                    break;
                }
                case MotionEvent.ACTION_CANCEL:
                    router.onCancel(game);
                    break;
            }
            return true;
        }
    }
}
