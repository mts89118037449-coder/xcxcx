package com.danil.trainhorror;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import java.io.InputStream;
import java.util.*;

// Тонкая Android-обёртка: Canvas исполняет команды Render (включая imageXform и serif),
// касания — только видимые кнопки Render.buttons(game) + зоны непрерывной ходьбы.
// Управляет SoundEngine, вибрацией (настройка в Meta), автосохранением забега.
public class MainActivity extends Activity {
    Game game;
    GameView view;
    SharedPreferences prefs;
    SoundEngine sound;
    String pressed = null;
    long lastT = 0, downT = 0;
    float downX = 0, downY = 0;
    boolean longFired = false;
    boolean touchStartedOnUi = false;

    @Override protected void onCreate(Bundle b) {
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
        pressed = null;
        if (game != null) { game.pressedId = null; game.clearMoving(); }
        touchStartedOnUi = false;
        downT = 0; lastT = 0;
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
        } else if (game.state == Game.HELP || game.state == Game.JOURNAL) {
            game.setState(game.prevState == Game.PAUSE ? Game.PAUSE : Game.MENU);
            game.sfx("ui");
        } else if (game.state == Game.INTRO) {
            game.setState(Game.MENU);
            game.sfx("ui");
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

    void press(String id) {
        if (id == null) return;
        switch (id) {
            case "mute":
                game.meta.muted = !game.meta.muted;
                if (sound != null) sound.setMuted(game.meta.muted);
                vibrate(15);
                saveAll();
                return;
            case "vibrate":
                game.meta.vibrate = !game.meta.vibrate;
                if (game.meta.vibrate) vibrate(30);
                game.sfx("ui");
                saveAll();
                return;
            case "pause":
                game.togglePause();
                break;
            case "resume":
                if (game.state == Game.PAUSE) game.togglePause();
                break;
            case "start":
            case "retry":
                game.startRun();
                game.sfx("ui");
                break;
            case "continue":
                if (game.hasActiveRun) {
                    game.setState(Game.PLAY);
                    game.sfx("ui");
                    if (game.cur() == null) game.genWagon(game.wagon);
                    game.banner("Возвращение: вагон " + game.wagon + (game.smoking ? " (курилка)" : (game.comp >= 0 ? " · купе " + (game.comp + 1) : "")));
                }
                break;
            case "help":
                game.prevState = game.state;
                game.setState(Game.HELP);
                game.sfx("ui");
                break;
            case "back":
                game.setState(game.prevState == Game.PAUSE ? Game.PAUSE : (game.prevState == Game.PLAY ? Game.PLAY : Game.MENU));
                game.sfx("ui");
                break;
            case "menu":
                game.setState(Game.MENU);
                game.sfx("ui");
                break;
            case "go":
                game.setState(Game.PLAY);
                game.enterWagon(game.wagon);
                game.sfx("door");
                break;
            case "close_note":
                game.closeNote();
                break;
            case "keepsake":
                cycleKeepsake();
                break;
            case "wagon0":
                game.wagonZero();
                break;
            case "action":
                game.action();
                break;
            case "unhide":
                if (game.hidden) game.action();
                break;
            case "breath":
                game.holdBreath();
                vibrate(18);
                break;
            case "attack":
            case "attackbtn": {
                Game.Enemy near = nearestEnemy();
                if (near != null && Math.abs(near.x - game.px) <= 155f) game.attack();
                else if (near != null) game.tapEnemy(near);
                else game.attack();
                vibrate(30);
                break;
            }
            case "blockbtn":
                game.block();
                vibrate(20);
                break;
            case "dodgebtn": {
                Game.Enemy near = nearestEnemy();
                int dir = near != null ? (near.x > game.px ? -1 : 1) : -game.facing;
                game.dodge(dir);
                vibrate(25);
                break;
            }
            case "shoot":
                game.shoot();
                vibrate(70);
                break;
            case "flash":
                game.toggleFlashlight();
                vibrate(15);
                break;
            case "battery":
                game.swapBattery();
                break;
            case "hide":
                game.hide();
                break;
            case "listen":
                game.listen();
                break;
            case "lock":
                game.lockDoor();
                break;
            case "barricade":
                game.barricade();
                break;
            case "journal":
                if (game.state == Game.MENU || game.state == Game.PAUSE) {
                    game.prevState = game.state;
                    game.setState(Game.JOURNAL);
                    game.sfx("scroll");
                } else {
                    String tip = game.sc().enemyHints[Math.min(game.sc().enemyHints.length - 1, game.meta.truth[game.scenario] >= 2 ? 0 : 1)];
                    String ks = game.meta.chosenKeepsake >= 0
                        ? Game.KEEPSAKE_NAMES[game.meta.chosenKeepsake] + " (" + Game.KEEPSAKE_BONUS[game.meta.chosenKeepsake] + ")"
                        : "нет";
                    String omen = game.delayWagons > 0 ? ("\nПредчувствие: через " + game.delayWagons + " ваг. поезд ответит.") : "";
                    game.openNote("Журнал · " + game.sc().title,
                        "Память: Вет. " + game.meta.truth[0] + "/5 · Жена " + game.meta.truth[1]
                        + "/5 · Дочь " + game.meta.truth[2] + "/5 · Маш. " + game.meta.truth[3]
                        + "/5 · Труп " + game.meta.truth[4] + "/5\n"
                        + "Обрывков: " + game.meta.tickets + "  |  Ключи: " + game.keys + "  |  Вещь: " + ks + "\n\n"
                        + "Совет проводника:\n" + tip + "\n"
                        + game.sc().enemyHints[1] + omen);
                }
                break;
            case "food":
                game.useFood();
                break;
            case "med":
                game.useMed();
                break;
            case "ev0":
                game.chooseEvent(0);
                break;
            case "ev1":
                game.chooseEvent(1);
                break;
            case "ev2":
                game.chooseEvent(2);
                break;
            default:
                if (id.startsWith("up")) buyUpgrade(id.charAt(2) - '0');
                else if (id.startsWith("verb")) buyVerb(id.charAt(4) - '0');
                break;
        }
        flushSounds();
        saveAll();
    }

    Game.Enemy nearestEnemy() {
        Game.Enemy near = null;
        float bd = 1e9f;
        if (game.cur() != null) {
            for (Game.Enemy e : game.cur().enemies) {
                if (!e.dead && e.loc == game.comp && Math.abs(e.x - game.px) < bd) {
                    bd = Math.abs(e.x - game.px);
                    near = e;
                }
            }
        }
        return near;
    }

    void cycleKeepsake() {
        int cur = game.meta.chosenKeepsake;
        boolean any = false;
        for (boolean k : game.meta.keepsake) if (k) any = true;
        if (!any) { game.meta.chosenKeepsake = -1; game.sfx("no"); return; }
        for (int i = 1; i <= 6; i++) {
            int n = cur + i;
            if (n > 4) n = -1;
            if (n == -1 || game.meta.keepsake[n]) {
                game.meta.chosenKeepsake = n;
                game.sfx("ui");
                break;
            }
        }
    }

    void buyUpgrade(int i) {
        if (i < 0 || i > 3) return;
        int cost = 5 + game.meta.upgrades[i] * 5;
        if (game.meta.upgrades[i] >= 3) { game.sfx("no"); game.msg("Улучшение уже на максимуме."); }
        else if (game.meta.tickets >= cost) { game.meta.tickets -= cost; game.meta.upgrades[i]++; game.sfx("pickup"); vibrate(40); }
        else { game.sfx("no"); game.msg("Не хватает обрывков билета: нужно " + cost + "."); }
    }

    void buyVerb(int i) {
        if (i < 0 || i > 4) return;
        if (game.meta.verbs[i]) { game.sfx("no"); game.msg("Навык уже открыт."); }
        else if (game.meta.tickets >= Game.VERB_COST[i]) { game.meta.tickets -= Game.VERB_COST[i]; game.meta.verbs[i] = true; game.sfx("pickup"); vibrate(40); }
        else { game.sfx("no"); game.msg("Не хватает обрывков билета: нужно " + Game.VERB_COST[i] + "."); }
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
        Map<String, Bitmap> bitmaps = new HashMap<>();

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
            long now = System.nanoTime();
            float dt = lastT == 0 ? 0.016f : Math.min(0.05f, (now - lastT) / 1e9f);
            lastT = now;

            if (downT > 0 && !longFired && game.state == Game.PLAY
                    && System.currentTimeMillis() - downT > 350) {
                if (game.hidden) {
                    longFired = true;
                    game.holdBreath();
                    vibrate(15);
                } else if (!touchStartedOnUi && pressed == null && game.enemyHere()) {
                    longFired = true;
                    game.block();
                }
            }
            if ("left".equals(pressed)) game.move(-1, dt);
            else if ("right".equals(pressed)) game.move(1, dt);
            else if ("breath".equals(pressed) && game.hidden && game.breathT < 0.8f) game.holdBreath();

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
                    case DrawCmd.POLY: {
                        if (d.pts != null && d.pts.length >= 6) {
                            Path path = new Path();
                            path.moveTo(d.pts[0], d.pts[1]);
                            for (int i = 2; i < d.pts.length; i += 2) path.lineTo(d.pts[i], d.pts[i + 1]);
                            path.close();
                            cv.drawPath(path, paint);
                        }
                        break;
                    }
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
                }
            }
            cv.restore();
            postInvalidateDelayed(16);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            float scale = Math.min(getWidth() / (float) Render.W, getHeight() / (float) Render.H);
            float ox = (getWidth() - Render.W * scale) / 2f;
            float oy = (getHeight() - Render.H * scale) / 2f;
            float x = (e.getX() - ox) / scale;
            float y = (e.getY() - oy) / scale;

            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                downT = System.currentTimeMillis();
                downX = x; downY = y;
                longFired = false;
                pressed = null;
                touchStartedOnUi = false;
                game.pressedId = null;
                game.addRipple(x, y, 0xFFE8B34B);

                // ТОЛЬКО видимые UI-кнопки (никаких невидимых зон!).
                for (Render.Btn b : Render.buttons(game)) {
                    if (b.draw && b.hit(x, y)) {
                        touchStartedOnUi = true;
                        pressed = b.id;
                        game.pressedId = b.id;
                        press(b.id);
                        return true;
                    }
                }
                if (game.state != Game.PLAY || game.hidden) return true;

                // Свободная область экрана: непрерывная ходьба влево/вправо (никогда не заходит в двери!).
                int dir = x < Render.W / 2f ? -1 : 1;
                pressed = dir < 0 ? "left" : "right";
                game.destX = -1;
                game.pendingAttack = false;
                game.move(dir, 0.045f);
            } else if (act == MotionEvent.ACTION_MOVE) {
                if ("left".equals(pressed) || "right".equals(pressed)) {
                    pressed = x < Render.W / 2f ? "left" : "right";
                }
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                pressed = null;
                game.pressedId = null;
                touchStartedOnUi = false;
                downT = 0;
            }
            return true;
        }
    }
}
