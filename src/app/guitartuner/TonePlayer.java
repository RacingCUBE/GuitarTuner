package app.guitartuner;

/*
 * Plays a reference tone for a string: a guitar-like tone built from harmonics
 * (higher harmonics fade faster), about 3 seconds long.
 */

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

class TonePlayer {
    static final int SR = 44100;
    static final double SECONDS = 3.0;

    private AudioTrack track;

    /** Play the tone for a MIDI note number (A4 = 69 = 440 Hz). Stops any tone still playing. */
    synchronized void play(int midi) {
        stop();
        double f = 440.0 * Math.pow(2, (midi - 69) / 12.0);
        int n = (int) (SR * SECONDS);
        short[] s = new short[n];
        double[] amp = {1.0, 0.6, 0.45, 0.3, 0.2, 0.12, 0.08};
        double norm = 0;
        for (double a : amp) norm += a;
        for (int i = 0; i < n; i++) {
            double t = (double) i / SR;
            double v = 0;
            for (int h = 0; h < amp.length; h++) {
                double decay = Math.exp(-t * (0.9 + h * 0.7));
                v += amp[h] * decay * Math.sin(2 * Math.PI * f * (h + 1) * t);
            }
            double env = Math.min(1, i / 220.0);                 // 5 ms attack, no click
            if (i > n - 2205) env *= (n - i) / 2205.0;           // 50 ms fade-out
            s[i] = (short) (v / norm * env * 0.9 * 32767);
        }
        try {
            AudioTrack t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(SR)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(n * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();
            t.write(s, 0, n);
            t.play();
            track = t;
        } catch (Exception ignored) {
        }
    }

    synchronized void stop() {
        if (track != null) {
            try {
                track.stop();
            } catch (IllegalStateException ignored) {
            }
            track.release();
            track = null;
        }
    }
}
