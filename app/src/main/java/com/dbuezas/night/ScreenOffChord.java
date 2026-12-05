package com.dbuezas.night;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.VolumeProvider;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;

/**
 * Volume-key chord while the display is off.
 *
 * With the display off, Android does not deliver volume keys to apps (not even
 * to accessibility services); it hands them to the active media session's
 * volume handler instead. So while the display is off this keeps a silent,
 * "playing" media session with remote (app-handled) volume: each key press
 * arrives as onAdjustVolume(+1 / -1). A +1 and a -1 within CHORD_WINDOW_MS is
 * the chord and toggles the torch.
 *
 * Single presses (no chord) adjust the torch brightness while the torch is on
 * and that option is enabled; otherwise they do what the system would do with
 * the display off: change the call volume during a call, the music volume while
 * music plays, and nothing else.
 *
 * The session only exists while the display is off, nothing is playing and no
 * call is active, so it never takes the keys from a music app or a call. If
 * something starts playing while the display is off, the session is closed,
 * and opened again when playback stops.
 *
 * While music plays (no session), the keys change the music volume as usual,
 * and the chord is recognized from the volume-change broadcasts instead: one
 * step up and one step down within CHORD_WINDOW_MS. The volume ends where it
 * was. This misses the chord at maximum (or zero) volume, where one of the two
 * keys changes nothing.
 */
final class ScreenOffChord {
    private static final String TAG = "NightChord";
    private static final long CHORD_WINDOW_MS = 150L;

    private final NightService svc;
    private final AudioManager audio;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSession session;
    private boolean registered = false;
    private long lastUpAt = 0L;
    private long lastDownAt = 0L;
    private Runnable pendingForward;
    /** Direction of the key being held past the chord window (key repeat), or 0. */
    private int heldDirection = 0;
    private boolean screenOff = false;
    private Object playbackCallback; // AudioManager.AudioPlaybackCallback, API 26+
    private boolean volumeWatchRegistered = false;
    private long lastMusicUpAt = 0L;
    private long lastMusicDownAt = 0L;

    // Hidden but long-standing AudioManager broadcast and extras.
    private static final String VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION";
    private static final String EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";
    private static final String EXTRA_PREV_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE";

    private final BroadcastReceiver volumeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || session != null || !screenOff) return;
            if (intent.getIntExtra(EXTRA_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return;
            int value = intent.getIntExtra(EXTRA_VALUE, -1);
            int prev = intent.getIntExtra(EXTRA_PREV_VALUE, -1);
            if (value < 0 || prev < 0 || value == prev) return;
            onMusicVolumeStep(value > prev ? 1 : -1);
        }
    };

    ScreenOffChord(NightService svc) {
        this.svc = svc;
        this.audio = svc.getSystemService(AudioManager.class);
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                screenOff = true;
                watchPlayback(true);
                watchMusicVolume(true);
                start();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                screenOff = false;
                watchPlayback(false);
                watchMusicVolume(false);
                stop();
            }
        }
    };

    void register() {
        if (registered) return;
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        try {
            svc.registerReceiver(receiver, f);
            registered = true;
        } catch (Throwable t) {
            Log.w(TAG, "register failed", t);
        }
    }

    void unregister() {
        screenOff = false;
        watchPlayback(false);
        watchMusicVolume(false);
        stop();
        if (!registered) return;
        try { svc.unregisterReceiver(receiver); } catch (Throwable ignored) {}
        registered = false;
    }

    private void start() {
        if (session != null) return;
        if (!Prefs.torchKeysScreenOff(svc)) return;
        if (!Prefs.torchOnVolumeChord(svc) && !Prefs.torchVolumeBrightness(svc)) return;
        if (audio != null && (audio.isMusicActive() || inCall())) {
            Log.i(TAG, "music or call active, not taking volume keys");
            return;
        }
        try {
            MediaSession s = new MediaSession(svc, TAG);
            // Volume adjustments are delivered through the callback's handler:
            // without a callback set, onAdjustVolume is never called.
            s.setCallback(new MediaSession.Callback() {}, handler);
            s.setPlaybackToRemote(new VolumeProvider(VolumeProvider.VOLUME_CONTROL_RELATIVE, 100, 50) {
                @Override public void onAdjustVolume(int direction) {
                    handler.post(() -> onAdjust(direction));
                }
            });
            s.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0L, 1f)
                .build());
            s.setActive(true);
            session = s;
            Log.i(TAG, "session started");
        } catch (Throwable t) {
            Log.w(TAG, "session start failed", t);
        }
    }

    private void stop() {
        if (pendingForward != null) {
            handler.removeCallbacks(pendingForward);
            pendingForward = null;
        }
        lastUpAt = lastDownAt = 0L;
        heldDirection = 0;
        if (session == null) return;
        try {
            session.setActive(false);
            session.release();
        } catch (Throwable ignored) {}
        session = null;
        Log.i(TAG, "session stopped");
    }

    private void watchMusicVolume(boolean on) {
        if (on && !volumeWatchRegistered) {
            if (!Prefs.torchKeysScreenOff(svc) || !Prefs.torchOnVolumeChord(svc)) return;
            try {
                svc.registerReceiver(volumeReceiver, new IntentFilter(VOLUME_CHANGED_ACTION));
                volumeWatchRegistered = true;
            } catch (Throwable t) {
                Log.w(TAG, "volume watch failed", t);
            }
        } else if (!on && volumeWatchRegistered) {
            try { svc.unregisterReceiver(volumeReceiver); } catch (Throwable ignored) {}
            volumeWatchRegistered = false;
            lastMusicUpAt = lastMusicDownAt = 0L;
        }
    }

    /** Chord while music plays: a music-volume step up and one down close together. */
    private void onMusicVolumeStep(int direction) {
        long now = SystemClock.elapsedRealtime();
        long other;
        if (direction > 0) { lastMusicUpAt = now; other = lastMusicDownAt; }
        else { lastMusicDownAt = now; other = lastMusicUpAt; }
        if (other > 0 && now - other <= CHORD_WINDOW_MS) {
            lastMusicUpAt = lastMusicDownAt = 0L;
            boolean wasOn = svc.toggleTorchFromChord(false);
            Log.i(TAG, "music chord: torch " + (wasOn ? "off" : "on"));
        }
    }

    /** Close the session when something starts playing, reopen it when playback stops. */
    private void watchPlayback(boolean on) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || audio == null) return;
        if (on && playbackCallback == null) {
            AudioManager.AudioPlaybackCallback cb = new AudioManager.AudioPlaybackCallback() {
                @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                    if (!screenOff) return;
                    if (audio.isMusicActive() || inCall()) {
                        if (session != null) {
                            Log.i(TAG, "playback started, releasing volume keys");
                            stop();
                        }
                    } else if (session == null) {
                        start();
                    }
                }
            };
            audio.registerAudioPlaybackCallback(cb, handler);
            playbackCallback = cb;
        } else if (!on && playbackCallback != null) {
            audio.unregisterAudioPlaybackCallback((AudioManager.AudioPlaybackCallback) playbackCallback);
            playbackCallback = null;
        }
    }

    private void onAdjust(int direction) {
        if (direction == 0) { // a key was released
            heldDirection = 0;
            return;
        }
        if (direction == heldDirection) { // key repeat while held: no chord to wait for
            applySingle(direction);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long other;
        if (direction > 0) { lastUpAt = now; other = lastDownAt; }
        else { lastDownAt = now; other = lastUpAt; }

        if (Prefs.torchOnVolumeChord(svc) && other > 0 && now - other <= CHORD_WINDOW_MS) {
            if (pendingForward != null) {
                handler.removeCallbacks(pendingForward);
                pendingForward = null;
            }
            lastUpAt = lastDownAt = 0L;
            heldDirection = 0;
            boolean wasOn = svc.toggleTorchFromChord(false);
            Log.i(TAG, "chord: torch " + (wasOn ? "off" : "on"));
            return;
        }

        // A single press: wait out the chord window before acting on it.
        if (pendingForward != null) handler.removeCallbacks(pendingForward);
        pendingForward = () -> {
            pendingForward = null;
            heldDirection = direction;
            applySingle(direction);
        };
        handler.postDelayed(pendingForward, CHORD_WINDOW_MS);
    }

    private void applySingle(int direction) {
        boolean up = direction > 0;
        if (Prefs.torchOn(svc) && Prefs.torchVolumeBrightness(svc)) {
            svc.adjustTorchLevel(up);
            return;
        }
        if (audio == null) return;
        int adjust = up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
        if (inCall()) audio.adjustStreamVolume(AudioManager.STREAM_VOICE_CALL, adjust, 0);
        else if (audio.isMusicActive()) audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, adjust, 0);
    }

    private boolean inCall() {
        if (audio == null) return false;
        int mode = audio.getMode();
        return mode == AudioManager.MODE_IN_CALL
            || mode == AudioManager.MODE_IN_COMMUNICATION
            || mode == AudioManager.MODE_RINGTONE;
    }
}
