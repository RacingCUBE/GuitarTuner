package app.guitartuner;

/*
 * Metronome sound engine. Generates the clicks itself into a streaming AudioTrack,
 * so the beats are placed sample-exactly (no timer drift). The first beat of each
 * bar is a higher "accent" click.
 */

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

class Metronome {
    static final int SR = 44100;
    static final int MIN_BPM = 30, MAX_BPM = 250;
    static final int MAX_BEATS = 12;

    volatile int bpm = 100;
    volatile int beats = 4;          // beats per bar; beat 1 is accented

    private volatile boolean playing;
    private Thread thread;
    private volatile AudioTrack track;

    // Ring of recently written beats, so the screen can flash in time with the sound.
    private final long[] beatFrame = new long[16];
    private final int[] beatIndex = new int[16];
    private volatile int beatCount;

    private final short[] accent = click(1600, 0.9);
    private final short[] normal = click(1000, 0.6);

    boolean isPlaying() {
        return playing;
    }

    void start() {
        if (playing) return;
        playing = true;
        beatCount = 0;
        thread = new Thread(this::loop, "metronome");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    void stop() {
        playing = false;
        if (thread != null) {
            try {
                thread.join(500);
            } catch (InterruptedException ignored) {
            }
            thread = null;
        }
    }

    /**
     * Beat currently heard (0-based within the bar) and how many ms ago it started,
     * or null if nothing is playing yet.
     */
    int[] current() {
        AudioTrack t = track;
        int n = beatCount;
        if (t == null || n == 0) return null;
        long head;
        try {
            head = t.getPlaybackHeadPosition() & 0xFFFFFFFFL;
        } catch (IllegalStateException e) {
            return null;
        }
        for (int k = n - 1; k >= Math.max(0, n - beatFrame.length); k--) {
            int i = k % beatFrame.length;
            if (beatFrame[i] <= head) {
                return new int[]{beatIndex[i], (int) ((head - beatFrame[i]) * 1000 / SR)};
            }
        }
        return null;
    }

    private void loop() {
        int minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack t;
        try {
            t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(SR)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(minBuf, 4096))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
        } catch (Exception e) {
            playing = false;
            return;
        }
        track = t;
        short[] out = new short[512];
        long frame = 0;          // frames written so far
        double nextBeat = 0;     // frame where the next click starts
        int beat = 0;            // beat within the bar
        short[] cur = null;      // click being played
        int curPos = 0;
        t.play();
        try {
            while (playing) {
                for (int i = 0; i < out.length; i++, frame++) {
                    if (frame >= (long) nextBeat) {
                        int b = beats;
                        if (beat >= b) beat = 0;
                        cur = beat == 0 && b > 1 ? accent : normal;
                        curPos = 0;
                        int slot = beatCount % beatFrame.length;
                        beatFrame[slot] = frame;
                        beatIndex[slot] = beat;
                        beatCount = beatCount + 1;
                        beat++;
                        nextBeat += SR * 60.0 / bpm;
                    }
                    out[i] = cur != null && curPos < cur.length ? cur[curPos++] : 0;
                }
                t.write(out, 0, out.length);
            }
        } finally {
            track = null;
            t.pause();
            t.flush();
            t.release();
        }
    }

    /** Short sine burst with a fast decay. */
    private static short[] click(double hz, double vol) {
        int n = SR * 35 / 1000;
        short[] s = new short[n];
        for (int i = 0; i < n; i++) {
            double env = Math.exp(-i / (SR * 0.006));
            if (i < 44) env *= i / 44.0;   // 1 ms fade-in to avoid a pop
            s[i] = (short) (Math.sin(2 * Math.PI * hz * i / SR) * env * vol * 32767);
        }
        return s;
    }
}
