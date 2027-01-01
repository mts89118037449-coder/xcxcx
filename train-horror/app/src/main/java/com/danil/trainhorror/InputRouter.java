package com.danil.trainhorror;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Чистый Java-маршрутизатор касаний (без зависимостей Android — тестируется в TestMain и SelfAudit).
// Гарантии 1.0+12 (#27):
// 1. Кнопки имеют абсолютный приоритет касания + расширенную зону нажатия (+28px со всех сторон).
// 2. Полноценная карта мультитач-указателей (Map<Integer, String>): несколько одновременных
//    нажатий на кнопки никогда не теряются и не перетекают в ходьбу.
// 3. Касание, начавшееся на кнопке, HUD (y < 112), нижней правой панели или любом оверлее/меню,
//    НИКОГДА не двигает героя — даже если палец потом сдвинуть на свободный экран.
public class InputRouter {
    public static final float HIT_PAD = 28f;
    public static final float HUD_BLOCK_Y = 112f;
    public static final float DOCK_BLOCK_X = 632f;
    public static final float DOCK_BLOCK_Y = 556f;
    public static final float MOVE_SPLIT_X = 640f;

    public interface ActionSink {
        void onButtonPress(String id, Render.Btn btn);
        void onRipple(float x, float y, int color);
    }

    private int movePointerId = -1;
    private int moveDir = 0;
    private int uiPointerId = -1;
    private String uiBtnId = null;
    private final Map<Integer, String> uiPointers = new HashMap<>();

    public int getMovePointerId() { return movePointerId; }
    public int getMoveDir() { return moveDir; }
    public int getUiPointerId() { return uiPointerId; }
    public String getUiBtnId() { return uiBtnId; }
    public boolean isMoving() { return movePointerId != -1 && moveDir != 0; }

    public Render.Btn hitButton(Game g, float x, float y) {
        List<Render.Btn> btns = Render.buttons(g);
        // Проход 1: точное попадание в видимую кнопку (сверху вниз).
        for (int i = btns.size() - 1; i >= 0; i--) {
            Render.Btn b = btns.get(i);
            if (b.draw && b.hit(x, y)) return b;
        }
        // Проход 2: расширенная зона касания +28px вокруг видимой кнопки (ближайшая к центру).
        Render.Btn best = null;
        float bestD2 = Float.MAX_VALUE;
        for (int i = btns.size() - 1; i >= 0; i--) {
            Render.Btn b = btns.get(i);
            if (!b.draw) continue;
            if (x >= b.x - HIT_PAD && x <= b.x + b.w + HIT_PAD
                    && y >= b.y - HIT_PAD && y <= b.y + b.h + HIT_PAD) {
                float cx = b.x + b.w * 0.5f;
                float cy = b.y + b.h * 0.5f;
                float d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy);
                if (d2 < bestD2) {
                    bestD2 = d2;
                    best = b;
                }
            }
        }
        return best;
    }

    public boolean isUiBlockedZone(Game g, float x, float y) {
        if (g.state != Game.PLAY || g.hidden || g.hideBlend > 0.05f) return true;
        if (y < HUD_BLOCK_Y) return true;
        if (x >= DOCK_BLOCK_X && y >= DOCK_BLOCK_Y) return true;
        return false;
    }

    public boolean onPointerDown(Game g, int pointerId, float x, float y, ActionSink sink) {
        if (sink != null) sink.onRipple(x, y, 0xFFFFC95C);

        // Абсолютный приоритет UI-кнопок.
        Render.Btn b = hitButton(g, x, y);
        if (b != null) {
            uiPointers.put(pointerId, b.id);
            uiPointerId = pointerId;
            uiBtnId = b.id;
            g.onButtonDownVisual(b.id, b.style, b.disabled);
            if (sink != null) sink.onButtonPress(b.id, b);
            return true;
        }

        // Любая заблокированная зона интерфейса / HUD / оверлея / пряток не должна двигать героя.
        if (isUiBlockedZone(g, x, y)) {
            uiPointers.put(pointerId, "");
            return true;
        }

        // Свободная игровая область: непрерывная ходьба влево/вправо одним пальцем.
        if (movePointerId == -1) {
            movePointerId = pointerId;
            moveDir = (x < MOVE_SPLIT_X) ? -1 : 1;
            g.destX = -1;
            g.pendingAttack = false;
            g.move(moveDir, 0.016f);
        }
        return true;
    }

    public void onPointerMove(Game g, int pointerId, float x, float y) {
        if (pointerId == movePointerId && !uiPointers.containsKey(pointerId)
                && g.state == Game.PLAY && !g.hidden && g.hideBlend <= 0.05f) {
            moveDir = (x < MOVE_SPLIT_X) ? -1 : 1;
        }
    }

    public void onPointerUp(Game g, int pointerId) {
        uiPointers.remove(pointerId);
        if (pointerId == uiPointerId) {
            uiPointerId = -1;
            uiBtnId = null;
            for (Map.Entry<Integer, String> en : uiPointers.entrySet()) {
                if (!en.getValue().isEmpty()) {
                    uiPointerId = en.getKey();
                    uiBtnId = en.getValue();
                    break;
                }
            }
            if (uiPointerId == -1) g.onButtonUpVisual();
        }
        if (pointerId == movePointerId) {
            movePointerId = -1;
            moveDir = 0;
            g.clearMoving();
        }
    }

    public void onCancel(Game g) {
        movePointerId = -1;
        moveDir = 0;
        uiPointerId = -1;
        uiBtnId = null;
        uiPointers.clear();
        g.onButtonUpVisual();
        g.clearMoving();
    }

    public void tickMove(Game g, float dt) {
        if (movePointerId != -1 && moveDir != 0
                && g.state == Game.PLAY && !g.hidden && g.hideBlend <= 0.05f) {
            g.move(moveDir, dt);
        }
    }
}
