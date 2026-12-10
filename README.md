# Guitar Tuner

Small Android guitar tuner. It listens on the microphone, detects the pitch with the
YIN algorithm and shows the note, the frequency, how many cents sharp or flat you
are (needle, green within ±5 cents) and the nearest open string in standard
tuning (E A D G B e, A4 = 440 Hz).

Plain Java, no libraries, UI drawn in code. Runs on Android 6 and later.

## Build (Windows, no Gradle)
Needs JDK 17 and Android SDK `platforms;android-34` + `build-tools;34.0.0`
(paths are set at the top of `build.sh`). From Git Bash:

```
sh build.sh            # builds GuitarTuner.apk
sh build.sh install    # builds and installs over USB (adb)
```

`build.sh` creates `debug.keystore` on first run. Keep it: updates only install
over the existing app when signed with the same key.

## Reference tones

Tap a string circle (E A D G B E) on the tuner page to hear that string's note for 3 seconds, in the selected tuning.

## Metronome

Second page (Metronome tab): 30-250 BPM (slider, -5/-1/+1/+5), 1-12 beats per bar with beat 1 accented, Start/Stop. Clicks are generated sample-exactly into an AudioTrack, so there is no timing drift. Tempo and beats are remembered.
