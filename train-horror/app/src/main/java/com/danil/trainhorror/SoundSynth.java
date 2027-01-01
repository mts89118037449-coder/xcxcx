package com.danil.trainhorror;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;

// Чистый Java-синтезатор (без зависимостей Android — тестируется в TestMain напрямую).
// Реализует:
// - Органический стук колёс (плавающий цикл 1.42..1.52с, без механической петли)
// - Настоящую тишину, когда она страшнее звука (аномалия «Тишина», пауза, победа, замирание перед Контролёром)
// - Плавные огибающие переходов (без щелчков) и мягкий лимитер tanh (без клиппинга)
// - Фактурные SFX для всех 27 событий, включая дальний гудок локомотива ("horn")
public class SoundSynth {
    public static final int RATE = 22050;
    public static final int CHUNK = 512;

    public volatile boolean muted = false;
    public volatile boolean inGame = false;
    public volatile boolean inComp = false;
    public volatile boolean inSmoking = false;
    public volatile boolean hidden = false;
    public volatile boolean paused = false;
    public volatile boolean silenceAnomaly = false;
    public volatile boolean trainStopped = false;
    public volatile boolean warnHush = false;
    public volatile int monsterDist = 99;
    public volatile int mState = Game.M_COOLDOWN;
    public volatile float sanity = 100f;
    public volatile int weather = Game.W_SNOW;
    public volatile float nightDepth = 0f;
    public volatile boolean quietMoment = false;

    private final ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<>();
    private final Random rnd = new Random(1337L);
    private final ArrayList<Voice> voices = new ArrayList<>();

    private long sample = 0;
    private float lpNoise = 0f, windLp = 0f, rainLp = 0f, dronePhase = 0f;
    private float curRailVol = 0.3f, curWindVol = 0.08f, curRainVol = 0f, curHeartVol = 0f;
    private double cycleTimer = 0.0, cycleLen = 1.46;

    static class Voice {
        String kind;
        int pos, len;
        float gain;
        Voice(String k, int l, float g) { kind = k; len = l; gain = g; }
    }

    public void updateState(Game g) {
        if (g == null) return;
        inGame = (g.state == Game.PLAY || g.state == Game.EVENT || g.state == Game.NOTE);
        paused = (g.state == Game.PAUSE);
        trainStopped = (g.state == Game.END && g.won);
        inComp = g.comp >= 0;
        inSmoking = g.smoking;
        hidden = g.hidden;
        monsterDist = g.monsterDistance();
        mState = g.mState;
        sanity = g.sanity;
        weather = g.weather;
        nightDepth = g.nightDepth();
        quietMoment = g.quietMomentT > 0f;
        Game.Wagon w = g.cur();
        silenceAnomaly = (g.state == Game.PLAY && w != null && w.anomaly == 0);
        warnHush = (g.state == Game.PLAY && !g.smoking && g.mState == Game.M_WARNING && g.mStateT < 2.2f);
    }

    public void play(String id) {
        if (muted || id == null || id.isEmpty()) return;
        if (queue.size() < 24) queue.offer(id);
    }

    public void clearVoices() {
        queue.clear();
        voices.clear();
    }

    public int activeVoiceCount() { return voices.size(); }

    public void renderChunk(short[] pcm) {
        String ev;
        while ((ev = queue.poll()) != null) spawnVoice(ev);

        if (muted) {
            Arrays.fill(pcm, (short) 0);
            voices.clear();
            curRailVol = 0f; curWindVol = 0f; curHeartVol = 0f;
            return;
        }

        boolean quietWorld = silenceAnomaly || paused || trainStopped;
        float tgtRail = (quietWorld || warnHush) ? 0f : (inGame ? (inComp ? 0.44f : (inSmoking ? 0.34f : 0.72f)) : 0.28f);
        float tgtWind = quietWorld ? 0f : (inSmoking ? 0.16f : (!inGame ? 0.09f : (weather == Game.W_TUNNEL ? 0.10f : 0.015f)));
        float tgtRain = (quietWorld || !inGame || weather != Game.W_RAIN) ? 0f : (inComp ? 0.07f : 0.04f);
        boolean heartOn = inGame && !paused && !silenceAnomaly && !quietMoment && (monsterDist <= 1 || mState == Game.M_WARNING || mState >= Game.M_ENTER || sanity < 30f || hidden);
        float tgtHeart = heartOn ? ((mState >= Game.M_ENTER && mState != Game.M_LEAVE) ? 0.30f : (mState == Game.M_WARNING ? 0.22f : (monsterDist <= 1 ? 0.16f : 0.11f))) : 0f;
        double beatPeriod = (mState >= Game.M_ENTER && mState != Game.M_LEAVE) ? 0.48
            : (mState == Game.M_WARNING ? 0.68 : (sanity < 30f ? 0.88 : 1.24));

        float envLerp = 1.0f / (RATE * 0.08f); // плавное затухание ~80мс

        for (int i = 0; i < pcm.length; i++) {
            double t = sample / (double) RATE;
            float white = rnd.nextFloat() * 2f - 1f;
            lpNoise += 0.075f * (white - lpNoise);
            windLp += 0.016f * (white - windLp);
            rainLp += 0.26f * (white - rainLp);

            curRailVol += (tgtRail - curRailVol) * envLerp;
            curWindVol += (tgtWind - curWindVol) * envLerp;
            curRainVol += (tgtRain - curRainVol) * envLerp;
            curHeartVol += (tgtHeart - curHeartVol) * envLerp;

            cycleTimer += 1.0 / RATE;
            if (cycleTimer >= cycleLen) {
                cycleTimer -= cycleLen;
                cycleLen = 1.42 + rnd.nextDouble() * 0.10; // живой не-роботный ритм стыков
            }

            float out = 0f;

            // Низкий гул старого вагона (углубляется с ночью и в тоннеле).
            float baseDroneHz = (inSmoking ? 46f : (54f - nightDepth * 10f)) - (weather == Game.W_TUNNEL ? 4f : 0f);
            dronePhase += baseDroneHz / RATE;
            if (dronePhase >= 1f) dronePhase -= 1f;
            float hum = ((float) Math.sin(dronePhase * Math.PI * 2.0) * (weather == Game.W_TUNNEL ? 0.048f : 0.032f)
                + (float) Math.sin(dronePhase * Math.PI * 4.0) * 0.010f) * curRailVol;
            out += hum;

            // Стук колёс по рельсам.
            if (curRailVol > 0.002f) {
                float clack = 0f;
                clack += thump(cycleTimer, 0.00, 0.068, 88f) * 0.14f;
                clack += thump(cycleTimer, 0.14, 0.056, 114f) * 0.10f;
                clack += thump(cycleTimer, cycleLen * 0.50, 0.062, 82f) * 0.11f;
                clack += thump(cycleTimer, cycleLen * 0.50 + 0.13, 0.052, 108f) * 0.08f;
                out += (clack + lpNoise * 0.048f * (inSmoking ? 0.85f : 0.45f)) * curRailVol;
            }

            // Зимний ветер / тоннель за стенами.
            if (curWindVol > 0.002f) {
                float wMod = 0.62f + 0.38f * (float) Math.sin(t * 0.48 + 0.25 * Math.sin(t * 0.17));
                out += windLp * wMod * curWindVol;
            }

            // Стук дождя по стеклу (#14).
            if (curRainVol > 0.002f) {
                out += (rainLp - lpNoise) * curRainVol * (0.75f + 0.25f * (float) Math.sin(t * 1.3));
            }

            // Сердцебиение.
            if (curHeartVol > 0.002f) {
                double bt = t % beatPeriod;
                out += (thump(bt, 0.00, 0.11, 56f) + thump(bt, 0.18, 0.09, 46f) * 0.70f) * curHeartVol;
            }

            // Короткие SFX (работают даже в тишине — но не на паузе).
            if (!paused) {
                for (int vIdx = voices.size() - 1; vIdx >= 0; vIdx--) {
                    Voice v = voices.get(vIdx);
                    out += renderVoice(v, white, lpNoise);
                    v.pos++;
                    if (v.pos >= v.len) voices.remove(vIdx);
                }
            } else {
                // В меню паузы разрешён только тихий клик UI.
                for (int vIdx = voices.size() - 1; vIdx >= 0; vIdx--) {
                    Voice v = voices.get(vIdx);
                    if (v.kind.startsWith("ui")) {
                        out += renderVoice(v, white, lpNoise);
                        v.pos++;
                        if (v.pos >= v.len) voices.remove(vIdx);
                    } else voices.remove(vIdx);
                }
            }

            // Мягкий tanh-лимитер (никакого жёсткого клиппинга).
            float lim = (float) Math.tanh(out * 1.15) * 0.94f;
            pcm[i] = (short) Math.round(lim * 32767f);
            sample++;
        }
    }

    private static float thump(double t, double start, double dur, float freq) {
        double d = t - start;
        if (d < 0 || d > dur) return 0f;
        float env = (float) Math.exp(-d / (dur * 0.30));
        return (float) Math.sin(2.0 * Math.PI * freq * d) * env;
    }

    private void spawnVoice(String id) {
        if (voices.size() > 8) voices.remove(0);
        switch (id) {
            case "step": voices.add(new Voice("step", (int) (RATE * 0.09), 0.24f)); break;
            case "door": voices.add(new Voice("door", (int) (RATE * 0.42), 0.38f)); break;
            case "hit": voices.add(new Voice("hit", (int) (RATE * 0.20), 0.60f)); break;
            case "miss": voices.add(new Voice("miss", (int) (RATE * 0.16), 0.30f)); break;
            case "gun": voices.add(new Voice("gun", (int) (RATE * 0.44), 0.72f)); break;
            case "hurt": voices.add(new Voice("hurt", (int) (RATE * 0.28), 0.52f)); break;
            case "block": voices.add(new Voice("block", (int) (RATE * 0.18), 0.44f)); break;
            case "dodge": voices.add(new Voice("dodge", (int) (RATE * 0.20), 0.30f)); break;
            case "pickup": voices.add(new Voice("pickup", (int) (RATE * 0.28), 0.34f)); break;
            case "flash": voices.add(new Voice("flash", (int) (RATE * 0.07), 0.34f)); break;
            case "hide": voices.add(new Voice("hide", (int) (RATE * 0.22), 0.28f)); break;
            case "eat": voices.add(new Voice("eat", (int) (RATE * 0.24), 0.26f)); break;
            case "med": voices.add(new Voice("med", (int) (RATE * 0.36), 0.34f)); break;
            case "note": voices.add(new Voice("note", (int) (RATE * 0.18), 0.28f)); break;
            case "lock": voices.add(new Voice("lock", (int) (RATE * 0.24), 0.36f)); break;
            case "smoke": voices.add(new Voice("smoke", (int) (RATE * 0.50), 0.22f)); break;
            case "no": voices.add(new Voice("no", (int) (RATE * 0.18), 0.28f)); break;
            case "ui": voices.add(new Voice("ui", (int) (RATE * 0.06), 0.22f)); break;
            case "ui_main": voices.add(new Voice("ui_main", (int) (RATE * 0.075), 0.26f)); break;
            case "ui_combat": voices.add(new Voice("ui_combat", (int) (RATE * 0.065), 0.28f)); break;
            case "ui_toggle": voices.add(new Voice("ui_toggle", (int) (RATE * 0.055), 0.22f)); break;
            case "ui_soft": voices.add(new Voice("ui_soft", (int) (RATE * 0.045), 0.18f)); break;
            case "step_ctrl": voices.add(new Voice("step_ctrl", (int) (RATE * 0.24), 0.34f)); break;
            case "step_pass": voices.add(new Voice("step_pass", (int) (RATE * 0.14), 0.16f)); break;
            case "step_enemy": voices.add(new Voice("step_enemy", (int) (RATE * 0.22), 0.28f)); break;
            case "bell": voices.add(new Voice("bell", (int) (RATE * 0.72), 0.22f)); break;
            case "tea": voices.add(new Voice("tea", (int) (RATE * 0.48), 0.26f)); break;
            case "glass": voices.add(new Voice("glass", (int) (RATE * 0.32), 0.38f)); break;
            case "hum": voices.add(new Voice("hum", (int) (RATE * 1.10), 0.20f)); break;
            case "monster_catch": voices.add(new Voice("monster_catch", (int) (RATE * 0.78), 0.70f)); break;
            case "win": voices.add(new Voice("win", (int) (RATE * 1.15), 0.44f)); break;
            case "death": voices.add(new Voice("death", (int) (RATE * 1.20), 0.50f)); break;
            case "monster_warn": voices.add(new Voice("monster_warn", (int) (RATE * 0.90), 0.38f)); break;
            case "door_locked": voices.add(new Voice("door_locked", (int) (RATE * 0.30), 0.44f)); break;
            case "scroll": voices.add(new Voice("scroll", (int) (RATE * 0.36), 0.32f)); break;
            case "battery": voices.add(new Voice("battery", (int) (RATE * 0.26), 0.38f)); break;
            case "windup": voices.add(new Voice("windup", (int) (RATE * 0.44), 0.36f)); break;
            case "horn": voices.add(new Voice("horn", (int) (RATE * 1.35), 0.34f)); break;
            case "counter": voices.add(new Voice("counter", (int) (RATE * 0.34), 0.68f)); break;
            case "gasp": voices.add(new Voice("gasp", (int) (RATE * 0.42), 0.48f)); break;
            case "knock": voices.add(new Voice("knock", (int) (RATE * 0.46), 0.42f)); break;
            case "fuse": voices.add(new Voice("fuse", (int) (RATE * 0.38), 0.38f)); break;
            default: break;
        }
    }

    private float renderVoice(Voice v, float white, float lp) {
        float t = v.pos / (float) RATE;
        float p = v.pos / (float) v.len;
        float s = 0f;
        switch (v.kind) {
            case "step":
                s = lp * (float) Math.exp(-p * 9f) * 1.2f + (float) Math.sin(t * 2 * Math.PI * 118f) * (float) Math.exp(-p * 14f) * 0.45f;
                break;
            case "door": {
                float latch = t < 0.045f ? white * (float) Math.exp(-t * 95f) * 0.65f : 0f;
                float slide = lp * (float) Math.sin(p * Math.PI) * 0.72f;
                float creak = (float) Math.sin(t * 2 * Math.PI * (225f + 85f * (float) Math.sin(p * 11f))) * (float) Math.sin(p * Math.PI) * 0.20f;
                float thud = t > 0.27f ? (float) Math.sin((t - 0.27f) * 2 * Math.PI * 76f) * (float) Math.exp(-(t - 0.27f) * 24f) * 0.85f : 0f;
                s = latch + slide + creak + thud;
                break;
            }
            case "hit":
                s = ((float) Math.sin(t * 2 * Math.PI * (145f - 95f * p)) + white * 0.75f) * (float) Math.exp(-p * 8f);
                break;
            case "miss":
                s = lp * (float) Math.sin(p * Math.PI) * 1.4f;
                break;
            case "gun":
                s = (white * (float) Math.exp(-p * 7.2f) + (float) Math.sin(t * 2 * Math.PI * (112f - 78f * p)) * (float) Math.exp(-p * 10f)) * 1.15f;
                break;
            case "hurt":
                s = ((float) Math.sin(t * 2 * Math.PI * (185f - 120f * p)) * 0.72f + lp * 0.68f) * (float) Math.exp(-p * 6f);
                break;
            case "block":
                s = ((float) Math.sin(t * 2 * Math.PI * 490f) + (float) Math.sin(t * 2 * Math.PI * 820f) * 0.55f + white * 0.35f) * (float) Math.exp(-p * 12f);
                break;
            case "dodge":
                s = white * 0.42f * (float) Math.sin(p * Math.PI) + lp * 0.65f * (1f - p);
                break;
            case "pickup": {
                // Тёплый щелчок сумки + мягкий латунный аккорд.
                float cloth = t < 0.06f ? lp * (float) Math.exp(-t * 48f) * 0.9f : 0f;
                float bell = ((float) Math.sin(t * 2 * Math.PI * 523f) * 0.45f + (float) Math.sin(t * 2 * Math.PI * 659f) * 0.30f) * (float) Math.exp(-p * 6f);
                s = cloth + bell;
                break;
            }
            case "flash":
                s = white * (float) Math.exp(-p * 22f) + (float) Math.sin(t * 2 * Math.PI * 1360f) * (float) Math.exp(-p * 28f) * 0.45f;
                break;
            case "hide":
                s = lp * (float) Math.sin(p * Math.PI) * 1.15f;
                break;
            case "eat":
                s = lp * (0.4f + 0.6f * (float) Math.abs(Math.sin(p * Math.PI * 3.5f))) * (1f - p);
                break;
            case "med": {
                // Щелчок склянки + спокойный тёплый пэд.
                float pop = t < 0.03f ? white * (float) Math.exp(-t * 120f) * 0.7f : 0f;
                float pad = ((float) Math.sin(t * 2 * Math.PI * 330f) * 0.38f + (float) Math.sin(t * 2 * Math.PI * 494f) * 0.32f) * (float) Math.sin(p * Math.PI);
                s = pop + pad;
                break;
            }
            case "note":
                s = white * 0.50f * (float) Math.sin(p * Math.PI) * (0.5f + 0.5f * (float) Math.sin(t * 54f));
                break;
            case "lock":
                s = (float) Math.sin(t * 2 * Math.PI * (p < 0.4f ? 680f : 420f)) * (float) Math.exp(-((p < 0.4f ? p : p - 0.4f) * 18f));
                break;
            case "smoke":
                s = white * 0.35f * (float) Math.sin(p * Math.PI);
                break;
            case "no":
                s = ((float) Math.sin(t * 2 * Math.PI * 155f) * 0.6f + (float) Math.sin(t * 2 * Math.PI * 142f) * 0.4f) * (float) Math.exp(-p * 6f);
                break;
            case "ui":
                // Механический щелчок латунного тумблера.
                s = white * (float) Math.exp(-p * 20f) * 0.55f + (float) Math.sin(t * 2 * Math.PI * 740f) * (float) Math.exp(-p * 28f) * 0.45f;
                break;
            case "ui_main":
                // Уверенный латунный щелчок главной кнопки.
                s = white * (float) Math.exp(-p * 18f) * 0.42f + (float) Math.sin(t * 2 * Math.PI * 520f) * (float) Math.exp(-p * 22f) * 0.55f
                    + (float) Math.sin(t * 2 * Math.PI * 880f) * (float) Math.exp(-p * 32f) * 0.22f;
                break;
            case "ui_combat":
                // Жёсткий низкий удар-щелчок боевой кнопки.
                s = white * (float) Math.exp(-p * 15f) * 0.65f + (float) Math.sin(t * 2 * Math.PI * (240f - 110f * p)) * (float) Math.exp(-p * 18f) * 0.65f;
                break;
            case "ui_toggle":
                // Сухой двойной клик тумблера.
                s = white * (float) Math.exp(-p * 26f) * 0.48f + (float) Math.sin(t * 2 * Math.PI * 1040f) * (float) Math.exp(-p * 32f) * 0.42f;
                break;
            case "ui_soft":
                // Тихий мягкий тап вспомогательной кнопки.
                s = lp * (float) Math.exp(-p * 18f) * 0.45f + (float) Math.sin(t * 2 * Math.PI * 440f) * (float) Math.exp(-p * 26f) * 0.35f;
                break;
            case "step_ctrl": {
                // Тяжёлый сапог Контролёра + тихий звон ключей на поясе.
                float boot = (float) Math.sin(t * 2 * Math.PI * 68f) * (float) Math.exp(-p * 11f) * 0.9f + lp * (float) Math.exp(-p * 9f) * 0.65f;
                float keys = ((float) Math.sin(t * 2 * Math.PI * 1760f) + (float) Math.sin(t * 2 * Math.PI * 2420f) * 0.4f)
                    * (float) Math.exp(-p * 12f) * (t > 0.04f ? 0.22f : 0f);
                s = boot + keys;
                break;
            }
            case "step_pass":
                // Мягкое шарканье пассажира.
                s = lp * (float) Math.sin(p * Math.PI) * 0.65f;
                break;
            case "step_enemy":
                // Тяжёлый волочащийся шаг врага.
                s = (float) Math.sin(t * 2 * Math.PI * 52f) * (float) Math.exp(-p * 8f) * 0.75f + lp * (1f - p) * 0.65f;
                break;
            case "bell": {
                // Далёкий звон железнодорожного переезда.
                float env = (float) Math.exp(-p * 3.4f);
                s = ((float) Math.sin(t * 2 * Math.PI * 698f) * 0.55f + (float) Math.sin(t * 2 * Math.PI * 1396f) * 0.26f) * env;
                break;
            }
            case "tea": {
                // Тёплый звон подстаканника и тихий плеск.
                float clink = ((float) Math.sin(t * 2 * Math.PI * 1180f) + (float) Math.sin(t * 2 * Math.PI * 1790f) * 0.35f) * (float) Math.exp(-p * 10f) * 0.38f;
                float pour = lp * (float) Math.sin(p * Math.PI) * 0.65f;
                s = clink + pour;
                break;
            }
            case "glass": {
                // Звон разбитой бутылки/стекла.
                float shards = white * (float) Math.exp(-p * 10f) * 0.75f;
                float ring = ((float) Math.sin(t * 2 * Math.PI * 2240f) * 0.30f + (float) Math.sin(t * 2 * Math.PI * 3180f) * 0.22f)
                    * (float) Math.exp(-p * 6.5f);
                s = shards + ring;
                break;
            }
            case "hum": {
                // Тихое далёкое напевание пассажира в спокойный момент.
                float env = (float) Math.sin(p * Math.PI);
                float mel = p < 0.45f ? 293.7f : (p < 0.75f ? 329.6f : 261.6f);
                s = ((float) Math.sin(t * 2 * Math.PI * mel) * 0.42f + (float) Math.sin(t * 2 * Math.PI * (mel * 2f)) * 0.10f) * env;
                break;
            }
            case "monster_catch": {
                // Щелчок компостера + глубокий удар в грудь.
                float snap = t < 0.04f ? white * (float) Math.exp(-t * 110f) * 1.1f : 0f;
                float sub = ((float) Math.sin(t * 2 * Math.PI * (76f - 28f * p)) + (float) Math.sin(t * 2 * Math.PI * 226f) * 0.32f + lp * 0.5f) * (float) Math.exp(-p * 2.5f);
                s = snap + sub;
                break;
            }
            case "win": {
                // Скрип тормозов -> тёплый мажорный аккорд облегчения.
                float brake = p < 0.35f ? lp * (1f - p / 0.35f) * 0.45f : 0f;
                float env = (float) Math.sin(Math.min(1f, p) * Math.PI);
                float chord = ((float) Math.sin(t * 2 * Math.PI * 261.6f) * 0.34f
                    + (float) Math.sin(t * 2 * Math.PI * 329.6f) * 0.28f
                    + (float) Math.sin(t * 2 * Math.PI * 392.0f) * 0.28f) * env;
                s = brake + chord;
                break;
            }
            case "death": {
                // Тяжёлый щелчок компостера + уходящий низкий тон.
                float punch = t < 0.05f ? white * (float) Math.exp(-t * 90f) * 1.0f : 0f;
                float toll = ((float) Math.sin(t * 2 * Math.PI * (128f - 78f * p)) * 0.7f
                    + (float) Math.sin(t * 2 * Math.PI * 64f) * 0.45f + lp * 0.35f) * (float) Math.exp(-p * 2.0f);
                s = punch + toll;
                break;
            }
            case "monster_warn": {
                float tremor = (float) Math.sin(t * 2 * Math.PI * 80f) * (float) Math.exp(-p * 3.8f) * 0.55f;
                float keys = ((float) Math.sin(t * 2 * Math.PI * 1480f) + (float) Math.sin(t * 2 * Math.PI * 2120f) * 0.5f)
                    * (float) Math.exp(-p * 7.5f) * (0.5f + 0.5f * (float) Math.sin(t * 36f)) * 0.24f;
                s = tremor + keys + lp * 0.20f;
                break;
            }
            case "door_locked": {
                float c1 = (float) Math.exp(-((p < 0.5f ? p : p - 0.5f) * 26f));
                s = (white * 0.5f + (float) Math.sin(t * 2 * Math.PI * 335f) * 0.55f) * c1;
                break;
            }
            case "scroll":
                s = (white * 0.65f + lp * 0.45f) * (float) Math.sin(p * Math.PI) * (0.65f + 0.35f * (float) Math.sin(t * 48f));
                break;
            case "battery": {
                float click = t < 0.028f ? white * (float) Math.exp(-t * 140f) * 0.9f : 0f;
                float hum = (float) Math.sin(t * 2 * Math.PI * (320f + 420f * p)) * (float) Math.sin(p * Math.PI) * 0.38f;
                s = click + hum;
                break;
            }
            case "windup":
                s = ((float) Math.sin(t * 2 * Math.PI * (250f - 130f * p)) * 0.55f + lp * 0.6f) * (float) Math.sin(p * Math.PI);
                break;
            case "horn": {
                // Далёкий мрачный двухтоновый гудок ночного локомотива.
                float env = (float) Math.sin(Math.min(1f, p) * Math.PI);
                float det = (float) Math.sin(t * 2 * Math.PI * 196f) * 0.52f
                    + (float) Math.sin(t * 2 * Math.PI * 233.1f) * 0.42f
                    + (float) Math.sin(t * 2 * Math.PI * 98f) * 0.25f;
                s = (det + windLp * 0.25f) * env;
                break;
            }
            case "counter": {
                float punch = ((float) Math.sin(t * 2 * Math.PI * (165f - 105f * p)) + white * 0.7f) * (float) Math.exp(-p * 9f);
                float ring = ((float) Math.sin(t * 2 * Math.PI * 840f) + (float) Math.sin(t * 2 * Math.PI * 1260f) * 0.5f) * (float) Math.exp(-p * 5.5f) * 0.45f;
                s = punch + ring;
                break;
            }
            case "gasp": {
                float env = (float) Math.pow(Math.sin(Math.min(1f, p) * Math.PI), 0.7);
                float breath = (white * 0.55f + lp * 0.85f) * (0.65f + 0.35f * (float) Math.sin(t * 38f));
                s = breath * env;
                break;
            }
            case "knock": {
                float k1 = (float) Math.exp(-Math.abs(t - 0.04f) * 75f);
                float k2 = (float) Math.exp(-Math.abs(t - 0.18f) * 75f);
                float k3 = (float) Math.exp(-Math.abs(t - 0.32f) * 75f);
                float tap = (k1 + k2 + k3) * (float) (Math.sin(t * 2 * Math.PI * 190f) * 0.7f + lp * 0.55f);
                s = tap;
                break;
            }
            case "fuse": {
                float snap = t < 0.03f ? white * (float) Math.exp(-t * 140f) * 1.0f : 0f;
                float buzz = ((float) Math.sin(t * 2 * Math.PI * 120f) + (float) Math.sin(t * 2 * Math.PI * 240f) * 0.4f) * (float) Math.sin(p * Math.PI) * 0.35f;
                s = snap + buzz;
                break;
            }
            default:
                break;
        }
        return s * v.gain;
    }
}
