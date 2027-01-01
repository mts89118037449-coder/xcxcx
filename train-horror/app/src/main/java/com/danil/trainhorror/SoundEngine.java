package com.danil.trainhorror;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;

// Процедурный звуковой движок без внешних mp3/ogg:
// фон — стук колёс, гул поезда (тише в купе, с ветром в курилке) и сердцебиение,
// когда Контролёр рядом; эффекты — шаги, двери, удары, выстрел, бумага, лечение и т.д.
public class SoundEngine {
    private static final int RATE = 22050;
    private static final int CHUNK = 512;

    private volatile boolean running = false;
    private volatile boolean muted = false;
    private volatile boolean inGame = false;
    private volatile boolean inComp = false;
    private volatile boolean inSmoking = false;
    private volatile boolean hidden = false;
    private volatile int monsterDist = 99;
    private volatile float sanity = 100f;

    private final ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<>();
    private final Random rnd = new Random();
    private Thread thread;
    private AudioTrack track;

    // Активные короткие звуки (миксуются поверх фона).
    private static class Voice {
        String kind;
        int pos;
        int len;
        float gain;
        Voice(String k, int l, float g) { kind = k; len = l; gain = g; }
    }
    private final java.util.ArrayList<Voice> voices = new java.util.ArrayList<>();

    public void setMuted(boolean m) { muted = m; }
    public boolean isMuted() { return muted; }

    public void updateState(Game g) {
        if (g == null) return;
        inGame = (g.state == Game.PLAY || g.state == Game.EVENT);
        inComp = g.comp >= 0;
        inSmoking = g.smoking;
        hidden = g.hidden;
        monsterDist = g.monsterDistance();
        sanity = g.sanity;
    }

    public void play(String id) {
        if (muted || id == null || id.isEmpty()) return;
        if (queue.size() < 24) queue.offer(id);
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "Vagon0-Audio");
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        thread.start();
    }

    public synchronized void stop() {
        running = false;
        if (thread != null) {
            try { thread.join(350); } catch (InterruptedException ignored) {}
            thread = null;
        }
        releaseTrack();
    }

    private void releaseTrack() {
        if (track != null) {
            try { track.pause(); track.flush(); track.release(); } catch (Exception ignored) {}
            track = null;
        }
    }

    private void loop() {
        try {
            int minBuf = AudioTrack.getMinBufferSize(
                RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) return;
            int bufBytes = Math.max(minBuf, CHUNK * 4);
            track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
                .setAudioFormat(new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build())
                .setBufferSizeInBytes(bufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
            track.play();
        } catch (Throwable t) {
            running = false;
            releaseTrack();
            return;
        }

        short[] pcm = new short[CHUNK];
        long sample = 0;
        float lpNoise = 0f;
        float windLp = 0f;
        float dronePhase = 0f;

        while (running) {
            String ev;
            while ((ev = queue.poll()) != null) spawnVoice(ev);

            if (muted) {
                java.util.Arrays.fill(pcm, (short) 0);
                voices.clear();
                try {
                    track.write(pcm, 0, CHUNK);
                    Thread.sleep(15);
                } catch (Throwable ignored) {}
                continue;
            }

            boolean game = inGame;
            boolean comp = inComp;
            boolean smoke = inSmoking;
            boolean hid = hidden;
            int md = monsterDist;
            float san = sanity;

            // Ритм стука колёс: тук-тук ... тук-тук (1.45с цикл).
            double cycleSec = 1.45;
            double beatPeriod = md == 0 ? 0.52 : (md == 1 ? 0.78 : (san < 30 ? 0.90 : 1.35));
            boolean heartOn = game && (md <= 1 || san < 30 || hid);

            for (int i = 0; i < CHUNK; i++) {
                double t = sample / (double) RATE;
                float white = rnd.nextFloat() * 2f - 1f;
                lpNoise += 0.08f * (white - lpNoise);
                windLp += 0.018f * (white - windLp);

                float out = 0f;

                // Низкий гул старого вагона.
                dronePhase += (smoke ? 48f : 56f) / RATE;
                if (dronePhase >= 1f) dronePhase -= 1f;
                float hum = (float) Math.sin(dronePhase * Math.PI * 2.0) * (comp ? 0.025f : 0.038f);
                out += hum;

                // Стук колёс по рельсам.
                if (game || true) {
                    double ct = t % cycleSec;
                    float clack = 0f;
                    clack += thump(ct, 0.00, 0.065, 92f) * 0.14f;
                    clack += thump(ct, 0.14, 0.055, 118f) * 0.10f;
                    clack += thump(ct, 0.72, 0.060, 86f) * 0.11f;
                    clack += thump(ct, 0.85, 0.050, 112f) * 0.08f;
                    float vol = game ? (comp ? 0.50f : (smoke ? 0.38f : 0.78f)) : 0.32f;
                    out += (clack + lpNoise * 0.05f * (smoke ? 0.8f : 0.5f)) * vol;
                }

                // Лёгкий зимний ветер в курилке и меню.
                if (smoke || !game) {
                    float wMod = 0.6f + 0.4f * (float) Math.sin(t * 0.55);
                    out += windLp * wMod * (smoke ? 0.16f : 0.09f);
                }

                // Сердцебиение при близости Контролёра или низком рассудке.
                if (heartOn) {
                    double bt = t % beatPeriod;
                    float hGain = md == 0 ? 0.28f : (md == 1 ? 0.18f : 0.11f);
                    out += (thump(bt, 0.00, 0.11, 58f) + thump(bt, 0.19, 0.09, 48f) * 0.72f) * hGain;
                }

                // Активные SFX.
                for (int vIdx = voices.size() - 1; vIdx >= 0; vIdx--) {
                    Voice v = voices.get(vIdx);
                    out += renderVoice(v, white, lpNoise);
                    v.pos++;
                    if (v.pos >= v.len) voices.remove(vIdx);
                }

                if (out > 0.95f) out = 0.95f;
                else if (out < -0.95f) out = -0.95f;
                pcm[i] = (short) (out * 32767f);
                sample++;
            }

            try {
                track.write(pcm, 0, CHUNK);
            } catch (Throwable t) {
                break;
            }
        }
        releaseTrack();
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
            case "door": voices.add(new Voice("door", (int) (RATE * 0.36), 0.36f)); break;
            case "hit": voices.add(new Voice("hit", (int) (RATE * 0.19), 0.58f)); break;
            case "miss": voices.add(new Voice("miss", (int) (RATE * 0.16), 0.30f)); break;
            case "gun": voices.add(new Voice("gun", (int) (RATE * 0.42), 0.72f)); break;
            case "hurt": voices.add(new Voice("hurt", (int) (RATE * 0.28), 0.52f)); break;
            case "block": voices.add(new Voice("block", (int) (RATE * 0.16), 0.44f)); break;
            case "dodge": voices.add(new Voice("dodge", (int) (RATE * 0.20), 0.28f)); break;
            case "pickup": voices.add(new Voice("pickup", (int) (RATE * 0.24), 0.34f)); break;
            case "flash": voices.add(new Voice("flash", (int) (RATE * 0.07), 0.32f)); break;
            case "hide": voices.add(new Voice("hide", (int) (RATE * 0.22), 0.26f)); break;
            case "eat": voices.add(new Voice("eat", (int) (RATE * 0.22), 0.26f)); break;
            case "med": voices.add(new Voice("med", (int) (RATE * 0.32), 0.32f)); break;
            case "note": voices.add(new Voice("note", (int) (RATE * 0.18), 0.28f)); break;
            case "lock": voices.add(new Voice("lock", (int) (RATE * 0.22), 0.36f)); break;
            case "smoke": voices.add(new Voice("smoke", (int) (RATE * 0.48), 0.22f)); break;
            case "no": voices.add(new Voice("no", (int) (RATE * 0.16), 0.26f)); break;
            case "ui": voices.add(new Voice("ui", (int) (RATE * 0.06), 0.20f)); break;
            case "monster_catch": voices.add(new Voice("monster_catch", (int) (RATE * 0.75), 0.68f)); break;
            case "win": voices.add(new Voice("win", (int) (RATE * 0.90), 0.40f)); break;
            case "death": voices.add(new Voice("death", (int) (RATE * 1.10), 0.48f)); break;
            default: break;
        }
    }

    private float renderVoice(Voice v, float white, float lp) {
        float t = v.pos / (float) RATE;
        float p = v.pos / (float) v.len;
        float s = 0f;
        switch (v.kind) {
            case "step":
                s = lp * (float) Math.exp(-p * 9f) * 1.2f + (float) Math.sin(t * 2 * Math.PI * 125f) * (float) Math.exp(-p * 14f) * 0.4f;
                break;
            case "door": {
                float creak = (float) Math.sin(t * 2 * Math.PI * (240f + 90f * (float) Math.sin(p * 10f))) * (float) Math.sin(p * Math.PI) * 0.22f;
                float latch = t < 0.05f ? white * (float) Math.exp(-t * 90f) * 0.6f : 0f;
                float thud = t > 0.22f ? (float) Math.sin((t - 0.22f) * 2 * Math.PI * 82f) * (float) Math.exp(-(t - 0.22f) * 26f) * 0.8f : 0f;
                s = creak + latch + thud;
                break;
            }
            case "hit":
                s = ((float) Math.sin(t * 2 * Math.PI * (150f - 95f * p)) + white * 0.7f) * (float) Math.exp(-p * 8f);
                break;
            case "miss":
                s = lp * (float) Math.sin(p * Math.PI) * 1.4f;
                break;
            case "gun":
                s = (white * (float) Math.exp(-p * 7.5f) + (float) Math.sin(t * 2 * Math.PI * (115f - 80f * p)) * (float) Math.exp(-p * 11f)) * 1.1f;
                break;
            case "hurt":
                s = ((float) Math.sin(t * 2 * Math.PI * (190f - 120f * p)) * 0.7f + lp * 0.7f) * (float) Math.exp(-p * 6f);
                break;
            case "block":
                s = ((float) Math.sin(t * 2 * Math.PI * 520f) + (float) Math.sin(t * 2 * Math.PI * 810f) * 0.5f) * (float) Math.exp(-p * 12f);
                break;
            case "dodge":
                s = white * 0.45f * (float) Math.sin(p * Math.PI) + lp * 0.6f * (1f - p);
                break;
            case "pickup":
                float freq = p < 0.45f ? 520f : 760f;
                s = (float) Math.sin(t * 2 * Math.PI * freq) * (float) Math.exp(-((p < 0.45f ? p : p - 0.45f) * 9f));
                break;
            case "flash":
                s = white * (float) Math.exp(-p * 22f) + (float) Math.sin(t * 2 * Math.PI * 1400f) * (float) Math.exp(-p * 30f) * 0.5f;
                break;
            case "hide":
                s = lp * (float) Math.sin(p * Math.PI) * 1.1f;
                break;
            case "eat":
                s = lp * (0.4f + 0.6f * (float) Math.abs(Math.sin(p * Math.PI * 3f))) * (1f - p);
                break;
            case "med":
                s = ((float) Math.sin(t * 2 * Math.PI * 440f) + (float) Math.sin(t * 2 * Math.PI * 660f) * 0.5f) * (float) Math.sin(p * Math.PI) * 0.65f;
                break;
            case "note":
                s = white * 0.55f * (float) Math.sin(p * Math.PI) * (0.5f + 0.5f * (float) Math.sin(t * 60f));
                break;
            case "lock":
                s = (float) Math.sin(t * 2 * Math.PI * (p < 0.4f ? 680f : 420f)) * (float) Math.exp(-((p < 0.4f ? p : p - 0.4f) * 18f));
                break;
            case "smoke":
                s = white * 0.35f * (float) Math.sin(p * Math.PI);
                break;
            case "no":
                s = (float) Math.sin(t * 2 * Math.PI * 165f) * (float) Math.exp(-p * 6f);
                break;
            case "ui":
                s = (float) Math.sin(t * 2 * Math.PI * 640f) * (float) Math.exp(-p * 20f);
                break;
            case "monster_catch":
                s = ((float) Math.sin(t * 2 * Math.PI * (78f - 30f * p)) + (float) Math.sin(t * 2 * Math.PI * 233f) * 0.35f + lp * 0.6f) * (float) Math.exp(-p * 2.5f);
                break;
            case "win":
                float wf = p < 0.33f ? 330f : (p < 0.66f ? 440f : 554f);
                s = (float) Math.sin(t * 2 * Math.PI * wf) * (float) Math.exp(-((p % 0.33f) * 5f)) * 0.7f;
                break;
            case "death":
                s = ((float) Math.sin(t * 2 * Math.PI * (140f - 88f * p)) + lp * 0.4f) * (float) Math.exp(-p * 2.0f);
                break;
            default:
                break;
        }
        return s * v.gain;
    }
}
