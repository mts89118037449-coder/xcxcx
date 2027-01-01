package com.danil.trainhorror;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

// Тонкая Android-обёртка вокруг чистого SoundSynth (AudioTrack в фоновом потоке).
public class SoundEngine {
    private final SoundSynth synth = new SoundSynth();
    private volatile boolean running = false;
    private Thread thread;
    private AudioTrack track;

    public void setMuted(boolean m) { synth.muted = m; }
    public boolean isMuted() { return synth.muted; }
    public void updateState(Game g) { synth.updateState(g); }
    public void play(String id) { synth.play(id); }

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
        synth.clearVoices();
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
                SoundSynth.RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) return;
            int bufBytes = Math.max(minBuf, SoundSynth.CHUNK * 4);
            track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build())
                .setAudioFormat(new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SoundSynth.RATE)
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

        short[] pcm = new short[SoundSynth.CHUNK];
        while (running) {
            synth.renderChunk(pcm);
            try {
                track.write(pcm, 0, SoundSynth.CHUNK);
                if (synth.muted) Thread.sleep(15);
            } catch (Throwable t) {
                break;
            }
        }
        releaseTrack();
    }
}
