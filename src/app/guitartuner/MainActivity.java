package app.guitartuner;

/*
 * Guitar Tuner - listens on the microphone, detects the pitch (YIN algorithm)
 * and shows note, frequency, cents off and the nearest guitar string.
 * Standard tuning E2 A2 D3 G3 B3 E4, or tuned 1..12 semitones down; A4 = 440 Hz.
 * Second page: metronome (see Metronome.java).
 */

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.WindowManager;

public class MainActivity extends Activity {

    static final int SR = 44100;
    static final int WINDOW = 2048;                 // samples compared per lag
    static final int HOP = 2048;                    // new samples per estimate (~21 per second)
    static final int TAU_MIN = SR / 1000;           // highest pitch 1000 Hz
    static final int TAU_MAX = SR / 70;             // lowest pitch 70 Hz (below low E 82.4 Hz)
    static final int BUF = 4096;                    // >= WINDOW + TAU_MAX
    static final int REQ_MIC = 1;

    static final int MAX_DOWN = 12;

    TunerView view;
    TextView tuningLabel;
    final Metronome metro = new Metronome();
    final TonePlayer tone = new TonePlayer();
    MetroView metroView;
    TextView beatsLabel;
    SeekBar bpmBar;
    Button startStop, tabTuner, tabMetro;
    View tunerPage, metroPage;
    boolean metroShown;
    volatile boolean running;
    Thread audioThread;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new TunerView(this);
        // Tap a string circle: play its reference tone (in the selected tuning).
        view.onStringTap = i -> new Thread(() -> tone.play(TunerView.STRINGS[i] - view.down), "tone").start();
        view.down = getSharedPreferences("tuner", MODE_PRIVATE).getInt("down", 0);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(24, 24, 24));

        // Page switch: [Tuner] [Metronome]
        LinearLayout tabs = new LinearLayout(this);
        tabTuner = new Button(this);
        tabTuner.setText("Tuner");
        tabTuner.setOnClickListener(v -> showMetronome(false));
        tabMetro = new Button(this);
        tabMetro.setText("Metronome");
        tabMetro.setOnClickListener(v -> showMetronome(true));
        tabs.addView(tabTuner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        tabs.addView(tabMetro, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(tabs);

        FrameLayout pages = new FrameLayout(this);
        root.addView(pages, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout tunerLayout = new LinearLayout(this);
        tunerLayout.setOrientation(LinearLayout.VERTICAL);
        tunerLayout.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        tunerPage = tunerLayout;

        // Tuning selector: [-]  label  [+]
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        bar.setPadding(pad, pad / 2, pad, pad);
        Button minus = new Button(this);
        minus.setText("\u2212");
        minus.setTextSize(24);
        minus.setOnClickListener(v -> setDown(view.down - 1));
        Button plus = new Button(this);
        plus.setText("+");
        plus.setTextSize(24);
        plus.setOnClickListener(v -> setDown(view.down + 1));
        tuningLabel = new TextView(this);
        tuningLabel.setGravity(Gravity.CENTER);
        tuningLabel.setTextSize(16);
        tuningLabel.setTextColor(Color.LTGRAY);
        bar.addView(minus);
        bar.addView(tuningLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bar.addView(plus);
        tunerLayout.addView(bar);
        pages.addView(tunerPage);

        metroPage = buildMetronomePage();
        pages.addView(metroPage);

        setContentView(root);
        setDown(view.down);
        showMetronome(false);
    }

    LinearLayout buildMetronomePage() {
        android.content.SharedPreferences prefs = getSharedPreferences("tuner", MODE_PRIVATE);
        metro.bpm = prefs.getInt("bpm", 100);
        metro.beats = prefs.getInt("beats", 4);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(pad, 0, pad, pad);
        metroView = new MetroView(this, metro);
        page.addView(metroView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        bpmBar = new SeekBar(this);
        bpmBar.setMax(Metronome.MAX_BPM - Metronome.MIN_BPM);
        bpmBar.setPadding(pad * 2, pad, pad * 2, pad);
        bpmBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int v, boolean fromUser) {
                if (fromUser) setBpm(Metronome.MIN_BPM + v);
            }
            public void onStartTrackingTouch(SeekBar sb) {
            }
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });
        page.addView(bpmBar);

        LinearLayout steps = new LinearLayout(this);
        for (int d : new int[]{-5, -1, 1, 5}) {
            Button b = new Button(this);
            b.setText((d > 0 ? "+" : "\u2212") + Math.abs(d));
            b.setTextSize(20);
            b.setOnClickListener(v -> setBpm(metro.bpm + d));
            steps.addView(b, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        page.addView(steps);

        LinearLayout beatRow = new LinearLayout(this);
        beatRow.setGravity(Gravity.CENTER_VERTICAL);
        Button bm = new Button(this);
        bm.setText("\u2212");
        bm.setTextSize(24);
        bm.setOnClickListener(v -> setBeats(metro.beats - 1));
        Button bp = new Button(this);
        bp.setText("+");
        bp.setTextSize(24);
        bp.setOnClickListener(v -> setBeats(metro.beats + 1));
        beatsLabel = new TextView(this);
        beatsLabel.setGravity(Gravity.CENTER);
        beatsLabel.setTextSize(16);
        beatsLabel.setTextColor(Color.LTGRAY);
        beatRow.addView(bm);
        beatRow.addView(beatsLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        beatRow.addView(bp);
        page.addView(beatRow);

        startStop = new Button(this);
        startStop.setTextSize(24);
        startStop.setOnClickListener(v -> {
            if (metro.isPlaying()) metro.stop();
            else metro.start();
            updateStartStop();
            metroView.invalidate();
        });
        page.addView(startStop, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(72 * getResources().getDisplayMetrics().density)));

        setBpm(metro.bpm);
        setBeats(metro.beats);
        updateStartStop();
        return page;
    }

    void setBpm(int v) {
        v = Math.max(Metronome.MIN_BPM, Math.min(Metronome.MAX_BPM, v));
        metro.bpm = v;
        bpmBar.setProgress(v - Metronome.MIN_BPM);
        getSharedPreferences("tuner", MODE_PRIVATE).edit().putInt("bpm", v).apply();
        metroView.invalidate();
    }

    void setBeats(int v) {
        v = Math.max(1, Math.min(Metronome.MAX_BEATS, v));
        metro.beats = v;
        beatsLabel.setText(v + (v == 1 ? " beat" : " beats") + " per bar"
                + (v == 1 ? "\n(no accent)" : "\n(beat 1 accented)"));
        getSharedPreferences("tuner", MODE_PRIVATE).edit().putInt("beats", v).apply();
        metroView.invalidate();
    }

    void updateStartStop() {
        boolean on = metro.isPlaying();
        startStop.setText(on ? "Stop" : "Start");
        startStop.setTextColor(on ? TunerView.RED : TunerView.GREEN);
    }

    /** Switch page. The microphone is only used on the tuner page. */
    void showMetronome(boolean m) {
        metroShown = m;
        tunerPage.setVisibility(m ? View.GONE : View.VISIBLE);
        metroPage.setVisibility(m ? View.VISIBLE : View.GONE);
        tabTuner.setTextColor(m ? Color.GRAY : TunerView.ORANGE);
        tabMetro.setTextColor(m ? TunerView.ORANGE : Color.GRAY);
        if (m) {
            stopAudio();
        } else if (isResumed && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startAudio();
        }
    }

    boolean isResumed;

    @Override
    protected void onDestroy() {
        super.onDestroy();
        metro.stop();
        tone.stop();
    }

    /** Set how many semitones the guitar is tuned down (0 = standard). */
    void setDown(int n) {
        n = Math.max(0, Math.min(MAX_DOWN, n));
        view.down = n;
        getSharedPreferences("tuner", MODE_PRIVATE).edit().putInt("down", n).apply();
        StringBuilder notes = new StringBuilder();
        for (int i = 0; i < 6; i++) notes.append(i == 0 ? "" : " ").append(view.stringName(i));
        tuningLabel.setText((n == 0 ? "Standard tuning" : n + (n == 1 ? " semitone" : " semitones") + " down")
                + "\n" + notes);
        view.invalidate();
    }

    @Override
    protected void onResume() {
        super.onResume();
        isResumed = true;
        if (metroShown) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            view.message = "Allow microphone access to tune";
            view.invalidate();
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        } else {
            startAudio();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isResumed = false;
        stopAudio();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req != REQ_MIC) return;
        if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            if (!metroShown) startAudio();
        } else {
            view.message = "The tuner needs the microphone.\nAllow it in Settings > Apps > Guitar Tuner.";
            view.invalidate();
        }
    }

    void startAudio() {
        if (running) return;
        running = true;
        view.message = "Play a string";
        audioThread = new Thread(this::audioLoop, "tuner-audio");
        audioThread.start();
    }

    void stopAudio() {
        running = false;
        if (audioThread != null) {
            try {
                audioThread.join(500);
            } catch (InterruptedException ignored) {
            }
            audioThread = null;
        }
    }

    void audioLoop() {
        int minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec;
        try {
            // VOICE_RECOGNITION avoids most automatic gain / noise suppression on phones.
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SR,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf, BUF * 4));
        } catch (Exception e) {
            postMessage("Microphone not available");
            return;
        }
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
            rec.release();
            postMessage("Microphone not available");
            return;
        }
        short[] chunk = new short[HOP];
        float[] buf = new float[BUF];
        float[] d = new float[TAU_MAX + 2];
        float[] recent = new float[3];
        int nRecent = 0;
        rec.startRecording();
        try {
            while (running) {
                int got = 0;
                while (got < HOP && running) {
                    int n = rec.read(chunk, got, HOP - got);
                    if (n <= 0) break;
                    got += n;
                }
                if (got < HOP) continue;
                System.arraycopy(buf, HOP, buf, 0, BUF - HOP);
                double sq = 0;
                for (int i = 0; i < HOP; i++) {
                    float s = chunk[i] / 32768f;
                    buf[BUF - HOP + i] = s;
                    sq += s * s;
                }
                double rms = Math.sqrt(sq / HOP);
                float f = rms > 0.004 ? yin(buf, d) : -1;
                if (f > 0) {
                    // keep the last 3 estimates; use the median to drop single octave jumps
                    recent[nRecent % 3] = f;
                    nRecent++;
                    float shown = f;
                    if (nRecent >= 3) {
                        float a = recent[0], b2 = recent[1], c = recent[2];
                        shown = Math.max(Math.min(a, b2), Math.min(Math.max(a, b2), c));
                    }
                    final float ff = shown;
                    view.post(() -> view.setFrequency(ff));
                } else {
                    nRecent = 0;
                }
            }
        } finally {
            rec.stop();
            rec.release();
        }
    }

    void postMessage(String m) {
        view.post(() -> {
            view.message = m;
            view.invalidate();
        });
    }

    /** YIN pitch detection. Returns frequency in Hz, or -1 if no clear pitch. */
    static float yin(float[] x, float[] d) {
        d[0] = 1;
        float running = 0;
        for (int tau = 1; tau <= TAU_MAX; tau++) {
            float sum = 0;
            for (int j = 0; j < WINDOW; j++) {
                float diff = x[j] - x[j + tau];
                sum += diff * diff;
            }
            running += sum;
            d[tau] = running > 0 ? sum * tau / running : 1;  // cumulative mean normalised difference
        }
        int best = -1;
        for (int tau = TAU_MIN; tau < TAU_MAX; tau++) {
            if (d[tau] < 0.12f) {
                while (tau + 1 < TAU_MAX && d[tau + 1] < d[tau]) tau++;
                best = tau;
                break;
            }
        }
        if (best < 0) {
            float min = 1;
            for (int tau = TAU_MIN; tau < TAU_MAX; tau++) {
                if (d[tau] < min) {
                    min = d[tau];
                    best = tau;
                }
            }
            if (min > 0.25f) return -1;
        }
        float t = best;
        if (best > 1 && best < TAU_MAX) {  // parabolic interpolation around the minimum
            float a = d[best - 1], b = d[best], c = d[best + 1];
            float den = a - 2 * b + c;
            if (den != 0) t = best + 0.5f * (a - c) / den;
        }
        return SR / t;
    }

    // ------------------------------------------------------------------
    /** Big BPM number and one dot per beat; the current beat lights up. */
    static class MetroView extends View {
        final Metronome m;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        MetroView(Context c, Metronome m) {
            super(c);
            this.m = m;
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            float dens = getResources().getDisplayMetrics().density;
            p.setTextAlign(Paint.Align.CENTER);
            p.setStyle(Paint.Style.FILL);

            float numSize = Math.min(w * 0.32f, h * 0.38f);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(numSize);
            p.setColor(Color.WHITE);
            float numY = h * 0.10f + numSize;
            cv.drawText(String.valueOf(m.bpm), w / 2f, numY, p);
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(20 * dens);
            p.setColor(Color.GRAY);
            cv.drawText("BPM", w / 2f, numY + 30 * dens, p);

            int[] cur = m.isPlaying() ? m.current() : null;
            int n = m.beats;
            float cell = Math.min(w / (float) n, 64 * dens);
            float rad = cell * 0.32f;
            float y = Math.min(h - rad - 8 * dens, numY + 30 * dens + (h - numY - 30 * dens) / 2f);
            float x0 = w / 2f - cell * n / 2f + cell / 2f;
            for (int i = 0; i < n; i++) {
                boolean on = cur != null && cur[0] == i;
                boolean flash = on && cur[1] < 120;
                int col = i == 0 && n > 1 ? TunerView.ORANGE : TunerView.GREEN;
                if (!on) col = Color.rgb(55, 55, 55);
                p.setColor(col);
                cv.drawCircle(x0 + i * cell, y, flash ? rad * 1.2f : rad, p);
            }
            if (m.isPlaying()) postInvalidateOnAnimation();
        }
    }

    // ------------------------------------------------------------------
    static class TunerView extends View {
        static final String[] NAMES = {"C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"};
        static final int[] STRINGS = {40, 45, 50, 55, 59, 64};  // MIDI: E2 A2 D3 G3 B3 E4
        int down;                 // semitones the guitar is tuned down (0 = standard)
        java.util.function.IntConsumer onStringTap;
        float rowY = -1, rowRad;  // where the string circles were drawn
        int tapped = -1;          // string whose tone was just tapped
        long tappedAt;

        String stringName(int i) {
            return NAMES[(STRINGS[i] - down) % 12];
        }
        static final int ORANGE = Color.rgb(255, 152, 0);
        static final int GREEN = Color.rgb(76, 217, 100);
        static final int RED = Color.rgb(255, 82, 82);
        static final long HOLD_MS = 1500;

        String message = "Play a string";
        float freq = -1;
        int note = -1;            // MIDI note number
        float targetCents, cents; // needle animates towards targetCents
        long lastHeard;

        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF arc = new RectF();

        TunerView(Context c) {
            super(c);
            setBackgroundColor(Color.rgb(24, 24, 24));
        }

        void setFrequency(float f) {
            double midi = 69 + 12 * Math.log(f / 440.0) / Math.log(2);
            int n = (int) Math.round(midi);
            float c = (float) ((midi - n) * 100);
            if (n != note) cents = c;  // new note: jump, don't sweep
            note = n;
            freq = f;
            targetCents = c;
            lastHeard = SystemClock.uptimeMillis();
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            boolean active = note >= 0 && SystemClock.uptimeMillis() - lastHeard < HOLD_MS;
            float dens = getResources().getDisplayMetrics().density;

            // needle animation
            cents += (targetCents - cents) * 0.35f;
            boolean animating = Math.abs(targetCents - cents) > 0.2f;

            float inTune = Math.abs(targetCents);
            int stateColor = !active ? Color.GRAY : inTune <= 5 ? GREEN : inTune <= 15 ? ORANGE : RED;

            // --- note name ---
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            float noteSize = Math.min(w * 0.30f, h * 0.20f);
            p.setTextSize(noteSize);
            p.setColor(active ? stateColor : Color.DKGRAY);
            float noteY = h * 0.08f + noteSize;
            String name = note >= 0 ? NAMES[note % 12] : "-";
            cv.drawText(name, w / 2f, noteY, p);
            if (note >= 0) {
                p.setTextSize(noteSize * 0.35f);
                float nameW = paintWidth(name, noteSize);
                p.setTextAlign(Paint.Align.LEFT);
                cv.drawText(String.valueOf(note / 12 - 1), w / 2f + nameW / 2f + 6 * dens, noteY, p);
                p.setTextAlign(Paint.Align.CENTER);
            }

            // --- frequency / message ---
            p.setTypeface(Typeface.DEFAULT);
            p.setTextSize(18 * dens);
            p.setColor(Color.LTGRAY);
            float infoY = noteY + 34 * dens;
            if (active) {
                String dir = inTune <= 5 ? "In tune" : targetCents < 0 ? "Too low - tighten" : "Too high - loosen";
                cv.drawText(String.format("%.1f Hz   %+.0f cents", freq, targetCents), w / 2f, infoY, p);
                p.setColor(stateColor);
                p.setTextSize(20 * dens);
                cv.drawText(dir, w / 2f, infoY + 30 * dens, p);
            } else {
                String[] lines = message.split("\n");
                for (int i = 0; i < lines.length; i++) cv.drawText(lines[i], w / 2f, infoY + i * 26 * dens, p);
            }

            // --- gauge ---
            float cx = w / 2f;
            float r = Math.min(w * 0.42f, h * 0.30f);
            float cy = infoY + 60 * dens + r;
            arc.set(cx - r, cy - r, cx + r, cy + r);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(10 * dens);
            p.setColor(Color.rgb(60, 60, 60));
            cv.drawArc(arc, 210, 120, false, p);           // -50..+50 cents = 210..330 degrees
            p.setColor(Color.argb(170, 76, 217, 100));
            cv.drawArc(arc, 270 - 6, 12, false, p);         // green zone +-5 cents
            p.setStrokeWidth(2 * dens);
            p.setColor(Color.GRAY);
            for (int c = -50; c <= 50; c += 10) {
                double a = Math.toRadians(270 + c * 1.2);
                float r1 = r - 14 * dens, r2 = r - (c == 0 ? 30 : 22) * dens;
                cv.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                        cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setTextSize(13 * dens);
            p.setColor(Color.GRAY);
            cv.drawText("-50", cx + (float) Math.cos(Math.toRadians(210)) * (r + 22 * dens),
                    cy + (float) Math.sin(Math.toRadians(210)) * (r + 22 * dens), p);
            cv.drawText("+50", cx + (float) Math.cos(Math.toRadians(330)) * (r + 22 * dens),
                    cy + (float) Math.sin(Math.toRadians(330)) * (r + 22 * dens), p);
            // needle (only while a note is heard)
            if (active) {
                float shownCents = Math.max(-50, Math.min(50, cents));
                double a = Math.toRadians(270 + shownCents * 1.2);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(5 * dens);
                p.setColor(stateColor);
                cv.drawLine(cx, cy, cx + (float) Math.cos(a) * (r - 8 * dens), cy + (float) Math.sin(a) * (r - 8 * dens), p);
                p.setStyle(Paint.Style.FILL);
                cv.drawCircle(cx, cy, 9 * dens, p);
            }
            p.setStyle(Paint.Style.FILL);

            // --- guitar strings ---
            int nearest = -1;
            if (active) {
                double midi = note + targetCents / 100.0;
                double bestDist = 99;
                for (int i = 0; i < STRINGS.length; i++) {
                    double dist = Math.abs(midi - (STRINGS[i] - down));
                    if (dist < bestDist) {
                        bestDist = dist;
                        nearest = i;
                    }
                }
                if (bestDist > 3) nearest = -1;  // far from any open string
            }
            float rowY = Math.min(h - 36 * dens, cy + 70 * dens);
            float cell = w / 6f;
            float rad = Math.min(cell * 0.38f, 28 * dens);
            this.rowY = rowY;
            this.rowRad = rad;
            boolean toneOn = tapped >= 0 && SystemClock.uptimeMillis() - tappedAt < (long) (TonePlayer.SECONDS * 1000);
            p.setTextSize(rad * 1.0f);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            for (int i = 0; i < 6; i++) {
                float x = cell * (i + 0.5f);
                boolean on = i == nearest;
                p.setStyle(Paint.Style.FILL);
                p.setColor(on ? stateColor : Color.rgb(50, 50, 50));
                cv.drawCircle(x, rowY, rad, p);
                if (toneOn && i == tapped) {      // ring around the string being played
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(3 * dens);
                    p.setColor(Color.WHITE);
                    cv.drawCircle(x, rowY, rad + 5 * dens, p);
                    p.setStyle(Paint.Style.FILL);
                }
                p.setColor(on ? Color.BLACK : Color.LTGRAY);
                String sn = stringName(i);
                p.setTextSize(sn.length() > 1 ? rad * 0.8f : rad);
                cv.drawText(sn, x, rowY + rad * 0.35f, p);
            }

            if (animating || active || toneOn) postInvalidateOnAnimation();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (rowY < 0 || onStringTap == null) return false;
            float cell = getWidth() / 6f;
            boolean onRow = Math.abs(e.getY() - rowY) < Math.max(rowRad * 1.6f, cell / 2f);
            if (e.getAction() == MotionEvent.ACTION_DOWN) return onRow;
            if (e.getAction() == MotionEvent.ACTION_UP && onRow) {
                int i = Math.max(0, Math.min(5, (int) (e.getX() / cell)));
                tapped = i;
                tappedAt = SystemClock.uptimeMillis();
                onStringTap.accept(i);
                invalidate();
                return true;
            }
            return true;
        }

        float paintWidth(String s, float size) {
            float old = p.getTextSize();
            p.setTextSize(size);
            float wd = p.measureText(s);
            p.setTextSize(old);
            return wd;
        }
    }
}
