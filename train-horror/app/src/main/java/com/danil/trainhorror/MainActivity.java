package com.danil.trainhorror;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import java.io.InputStream;
import java.util.*;

// Тонкая Android-обёртка: Canvas исполняет команды Render, касания — buttons + worldButtons.
// Также управляет SoundEngine, автосохранением забега и вибрацией.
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
        saveAll();
        if (sound != null) sound.stop();
    }

    @Override protected void onDestroy() {
        if (view != null) view.recycleBitmaps();
        if (sound != null) sound.stop();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (game.state == Game.PLAY) {
            game.state = Game.MENU;
            game.sfx("ui");
            saveAll();
        } else if (game.state == Game.HELP || game.state == Game.JOURNAL) {
            game.state = Game.MENU;
            game.sfx("ui");
        } else if (game.state == Game.INTRO) {
            game.state = Game.MENU;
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
            case "start":
                game.startRun();
                game.sfx("ui");
                break;
            case "continue":
                if (game.hasActiveRun) {
                    game.state = Game.PLAY;
                    game.sfx("ui");
                    if (game.cur() == null) game.genWagon(game.wagon);
                    game.banner("Возвращение: вагон " + game.wagon + (game.smoking ? " (курилка)" : (game.comp >= 0 ? " · купе " + (game.comp + 1) : "")));
                }
                break;
            case "help":
                game.state = Game.HELP;
                game.sfx("ui");
                break;
            case "back":
            case "pause":
            case "menu":
                game.state = Game.MENU;
                game.sfx("ui");
                break;
            case "go":
                game.state = Game.PLAY;
                game.enterWagon(game.wagon);
                game.sfx("door");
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
                game.attack();
                vibrate(30);
                break;
            case "attackbtn": {
                Game.Enemy near = nearestEnemy();
                if (near != null) game.tapEnemy(near);
                else { game.setAnim("no", 0.45f); game.sfx("no"); game.msg("Врага рядом нет."); }
                break;
            }
            case "blockbtn":
                game.block();
                vibrate(20);
                break;
            case "dodgebtn": {
                Game.Enemy near = nearestEnemy();
                game.dodge(near != null && near.x > game.px ? -1 : 1);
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
                if (game.state == Game.MENU) { game.state = Game.JOURNAL; game.sfx("ui"); break; }
                game.sfx("note");
                game.msg("Билет: вет. ✦" + game.meta.truth[0] + " · жена ✦" + game.meta.truth[1]
                    + " · дочь ✦" + game.meta.truth[2] + " · маш. ✦" + game.meta.truth[3]
                    + " · труп ✦" + game.meta.truth[4] + " | обрывки: " + game.meta.tickets);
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
                else if (id.startsWith("door")) game.enterComp(id.charAt(4) - '0');
                else if (id.equals("exit_right")) game.goTo(915f, true);
                else if (id.equals("exit_left")) game.goTo(74f, true);
                else if (id.equals("shortcut")) game.goTo(Game.SHORTCUT_X, true);
                else if (id.equals("comp_exit")) game.goTo(Game.EXIT_X, true);
                else if (id.equals("hide_icon")) game.hide();
                else if (id.equals("comp_action")) {
                    if (Math.abs(game.px - 500f) < 140f) game.doCompAction();
                    else game.goTo(500f, true);
                } else if (id.equals("note_icon")) {
                    if (Math.abs(game.px - 500f) < 140f) game.readNote();
                    else game.goTo(500f, true);
                } else if (id.equals("smoke_left")) game.goTo(110f, true);
                else if (id.equals("smoke_right")) game.goTo(880f, true);
                else if (id.equals("smoke_rest")) {
                    if (Math.abs(game.px - 500f) < 160f) game.action();
                    else game.goTo(500f, true);
                } else if (id.startsWith("loot")) {
                    int idx = parseIntSafe(id.substring(4), -1);
                    if (game.cur() != null && idx >= 0 && idx < game.cur().loot.size()) {
                        Game.Loot l = game.cur().loot.get(idx);
                        if (!l.taken && l.comp == game.comp) {
                            if (Math.abs(l.x - game.px) < 90f) game.action();
                            else game.goTo(l.x, true);
                        }
                    }
                } else if (id.startsWith("enemy")) {
                    int idx = parseIntSafe(id.substring(5), -1);
                    if (game.cur() != null && idx >= 0 && idx < game.cur().enemies.size()) {
                        game.tapEnemy(game.cur().enemies.get(idx));
                    }
                }
                break;
        }
        flushSounds();
        saveAll();
    }

    int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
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
        if (!any) {
            game.meta.chosenKeepsake = -1;
            game.sfx("no");
            return;
        }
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
        if (game.meta.upgrades[i] >= 3) {
            game.sfx("no");
            game.msg("Улучшение уже на максимуме.");
        } else if (game.meta.tickets >= cost) {
            game.meta.tickets -= cost;
            game.meta.upgrades[i]++;
            game.sfx("pickup");
            vibrate(40);
        } else {
            game.sfx("no");
            game.msg("Не хватает обрывков билета: нужно " + cost + ".");
        }
    }

    void buyVerb(int i) {
        if (i < 0 || i > 4) return;
        if (game.meta.verbs[i]) {
            game.sfx("no");
            game.msg("Навык уже открыт.");
        } else if (game.meta.tickets >= Game.VERB_COST[i]) {
            game.meta.tickets -= Game.VERB_COST[i];
            game.meta.verbs[i] = true;
            game.sfx("pickup");
            vibrate(40);
        } else {
            game.sfx("no");
            game.msg("Не хватает обрывков билета: нужно " + Game.VERB_COST[i] + ".");
        }
    }

    void vibrate(long ms) {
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
                        // Pixel-art crispness for character sprites when scaling up slightly
                        imgPaint.setFilterBitmap(d.text.startsWith("logo") || d.text.startsWith("bg_"));
                        tmpRect.set(d.x, d.y, d.x + d.w, d.y + d.h);
                        if (d.size == 1) {
                            cv.save();
                            cv.scale(-1, 1, d.x + d.w / 2f, 0);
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
                        paint.setTypeface(d.bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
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
                downX = x;
                downY = y;
                longFired = false;
                pressed = null;
                touchStartedOnUi = false;
                game.pressedId = null;
                game.addRipple(x, y, 0xFFE8B34B);

                // 1) Сначала видимые UI-кнопки (всегда приоритет).
                for (Render.Btn b : Render.buttons(game)) {
                    if (b.draw && b.hit(x, y)) {
                        touchStartedOnUi = true;
                        pressed = b.id;
                        game.pressedId = b.id;
                        press(b.id);
                        return true;
                    }
                }
                if (game.state != Game.PLAY) return true;

                // 2) Мировые интерактивные иконки (двери, лут, враги, укрытие, действие купе, курилка).
                for (Render.Btn wb : Render.worldButtons(game)) {
                    if (wb.hit(x, y)) {
                        touchStartedOnUi = true;
                        pressed = wb.id;
                        press(wb.id);
                        return true;
                    }
                }

                // 3) В прятках тап не выкидывает сразу: удержание задержит дыхание,
                // а короткий тап по силуэту под полкой выпустит.
                if (game.hidden) {
                    return true;
                }

                // 4) Ходьба удержанием левой/правой половины экрана.
                int dir = x < Render.W / 2f ? -1 : 1;
                pressed = dir < 0 ? "left" : "right";
                game.destX = -1;
                game.pendingAttack = false;
                game.move(dir, 0.045f);
            } else if (act == MotionEvent.ACTION_MOVE) {
                // Меняем направление ТОЛЬКО если жест начался с ходьбы (не с кнопки!).
                if ("left".equals(pressed) || "right".equals(pressed)) {
                    pressed = x < Render.W / 2f ? "left" : "right";
                }
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                if (act == MotionEvent.ACTION_UP && game.hidden && !touchStartedOnUi && !longFired
                        && downX < 460 && downY > 430 && downY < 650
                        && x < 460 && y > 430 && y < 650
                        && Math.hypot(x - downX, y - downY) < 60f) {
                    // Короткий тап рядом с героем под полкой вылезает.
                    game.action();
                }
                pressed = null;
                game.pressedId = null;
                touchStartedOnUi = false;
                downT = 0;
            }
            return true;
        }
    }
}
