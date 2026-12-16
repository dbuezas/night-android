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
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;

/**
 * Volume keys while the display is off.
 *
 * With the display off, Android does not deliver volume keys to apps (not even
 * to accessibility services); it hands them to the volume handler of the
 * media session that most recently started "playing". So while the display is
 * off this keeps a silent, "playing" media session with remote (app-handled)
 * volume: each key press arrives as onAdjustVolume(+1 / -1), and 0 on release.
 *
 * - A +1 and a -1 within CHORD_WINDOW_MS is the chord: it toggles the torch.
 * - A short press steps the torch brightness to the next stop, and holding a
 *   key ramps it in fine steps, while the torch is on and that option is
 *   enabled; otherwise presses go to the music volume while music plays (and
 *   do nothing otherwise, like the system with the display off).
 *
 * A music app becomes the volume session each time it announces itself as
 * playing (start, resume, next track...), which an app cannot observe. So
 * while music plays the session re-announces itself as playing every
 * RECLAIM_INTERVAL_MS and shortly after every playback change, taking the keys
 * back. During calls the session is closed so the keys reach the call.
 */
final class ScreenOffChord {
    private static final String TAG = "NightChord";
    private static final long CHORD_WINDOW_MS = 150L;
    private static final long RECLAIM_INTERVAL_MS = 2000L;
    /** After a chord, events are ignored until both keys are released, or this long without events. */
    private static final long CHORD_LATCH_TIMEOUT_MS = 500L;

    private final NightService svc;
    private final AudioManager audio;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaSession session;
    private boolean registered = false;
    private boolean screenOff = false;
    private Object playbackCallback; // AudioManager.AudioPlaybackCallback, API 26+
    private final Runnable reclaimLoop = new Runnable() {
        @Override public void run() {
            if (!screenOff || session == null) return;
            if (audio != null && audio.isMusicActive()) reclaim();
            handler.postDelayed(this, RECLAIM_INTERVAL_MS);
        }
    };
    private final Runnable reclaimSoon = this::reclaimIfMusic;
    private final Runnable reclaimLater = this::reclaimIfMusic;

    private long lastUpAt = 0L;
    private long lastDownAt = 0L;
    private static final long RAMP_INITIAL_DELAY_MS = 300L;
    private static final long RAMP_INTERVAL_MS = 100L;
    /** Direction of the key currently pressed (0 once released). */
    private int pressDirection = 0;
    private long pressAt = 0L;
    /** The pressed key is held past RAMP_INITIAL_DELAY_MS and ramping in fine steps. */
    private boolean ramping = false;
    /** A released short press, applied once the chord window has passed. */
    private Runnable pendingTap;
    private final Runnable ramp = new Runnable() {
        @Override public void run() {
            if (pressDirection == 0) return;
            ramping = true;
            applyStep(pressDirection, true);
            handler.postDelayed(this, RAMP_INTERVAL_MS);
        }
    };
    private PowerManager.WakeLock rampWakeLock;
    /**
     * Key releases still expected after a chord. Holding both keys sends key
     * repeats of both, which must not be read as further chords.
     */
    private int chordReleasesPending = 0;
    private final Runnable chordLatchTimeout = () -> chordReleasesPending = 0;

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
                start();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                screenOff = false;
                watchPlayback(false);
                stop();
            }
        }
    };

    /** True while the display-off session handles the volume keys. */
    boolean isActive() {
        return session != null;
    }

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
        stop();
        if (!registered) return;
        try { svc.unregisterReceiver(receiver); } catch (Throwable ignored) {}
        registered = false;
    }

    private void start() {
        if (session != null) return;
        if (!Prefs.torchKeysScreenOff(svc)) return;
        if (!Prefs.torchOnVolumeChord(svc) && !Prefs.torchVolumeBrightness(svc)) return;
        if (inCall()) {
            Log.i(TAG, "call active, not taking volume keys");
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
            s.setPlaybackState(playing());
            s.setActive(true);
            session = s;
            handler.removeCallbacks(reclaimLoop);
            handler.postDelayed(reclaimLoop, RECLAIM_INTERVAL_MS);
            Log.i(TAG, "session started");
        } catch (Throwable t) {
            Log.w(TAG, "session start failed", t);
        }
    }

    private static PlaybackState playing() {
        return new PlaybackState.Builder().setState(PlaybackState.STATE_PLAYING, 0L, 1f).build();
    }

    /** Become the most recently playing session again, so the volume keys come back here. */
    private void reclaim() {
        if (session == null) return;
        try {
            session.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PAUSED, 0L, 0f).build());
            session.setPlaybackState(playing());
        } catch (Throwable t) {
            Log.w(TAG, "reclaim failed", t);
        }
    }

    private void reclaimIfMusic() {
        if (screenOff && audio != null && audio.isMusicActive()) reclaim();
    }

    private void stop() {
        handler.removeCallbacks(reclaimLoop);
        handler.removeCallbacks(reclaimSoon);
        handler.removeCallbacks(reclaimLater);
        cancelPress();
        lastUpAt = lastDownAt = 0L;
        chordReleasesPending = 0;
        handler.removeCallbacks(chordLatchTimeout);
        if (session == null) return;
        try {
            session.setActive(false);
            session.release();
        } catch (Throwable ignored) {}
        session = null;
        Log.i(TAG, "session stopped");
    }

    /** Follow playback while the display is off: reclaim the keys from music, step aside for calls. */
    private void watchPlayback(boolean on) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || audio == null) return;
        if (on && playbackCallback == null) {
            AudioManager.AudioPlaybackCallback cb = new AudioManager.AudioPlaybackCallback() {
                @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                    if (!screenOff) return;
                    if (inCall()) {
                        if (session != null) {
                            Log.i(TAG, "call started, releasing volume keys");
                            stop();
                        }
                        return;
                    }
                    if (session == null) {
                        start();
                        return;
                    }
                    // The music app may just have announced itself as playing:
                    // take the keys back once it has settled.
                    handler.removeCallbacks(reclaimSoon);
                    handler.removeCallbacks(reclaimLater);
                    handler.postDelayed(reclaimSoon, 300L);
                    handler.postDelayed(reclaimLater, 1000L);
                }
            };
            audio.registerAudioPlaybackCallback(cb, handler);
            playbackCallback = cb;
        } else if (!on && playbackCallback != null) {
            audio.unregisterAudioPlaybackCallback((AudioManager.AudioPlaybackCallback) playbackCallback);
            playbackCallback = null;
        }
    }

    /** Forgets the current press: no pending tap, no ramp. */
    private void cancelPress() {
        if (pendingTap != null) {
            handler.removeCallbacks(pendingTap);
            pendingTap = null;
        }
        handler.removeCallbacks(ramp);
        pressDirection = 0;
        ramping = false;
        holdAwake(false);
    }

    /** Keep the CPU awake while a key is held, so the ramp keeps ticking with the display off. */
    private void holdAwake(boolean on) {
        try {
            if (on) {
                if (rampWakeLock == null) {
                    PowerManager pm = svc.getSystemService(PowerManager.class);
                    if (pm == null) return;
                    rampWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Night:volumeKeyRamp");
                    rampWakeLock.setReferenceCounted(false);
                }
                rampWakeLock.acquire(10_000L);
            } else if (rampWakeLock != null && rampWakeLock.isHeld()) {
                rampWakeLock.release();
            }
        } catch (Throwable ignored) {}
    }

    private void onAdjust(int direction) {
        Log.i(TAG, "key " + direction + (chordReleasesPending > 0 ? " (ignored after chord)" : ""));
        if (chordReleasesPending > 0) {
            handler.removeCallbacks(chordLatchTimeout);
            if (direction == 0) chordReleasesPending--;
            if (chordReleasesPending > 0) handler.postDelayed(chordLatchTimeout, CHORD_LATCH_TIMEOUT_MS);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (direction == 0) { // a key was released
            if (pressDirection != 0 && !ramping) {
                // A short press: one stop, once a chord can no longer follow.
                int d = pressDirection;
                long delay = Math.max(0L, pressAt + CHORD_WINDOW_MS - now);
                handler.removeCallbacks(ramp);
                pressDirection = 0;
                holdAwake(false);
                pendingTap = () -> {
                    pendingTap = null;
                    applyStep(d, false);
                };
                handler.postDelayed(pendingTap, delay);
            } else {
                cancelPress();
            }
            return;
        }
        if (direction == pressDirection) return; // system key repeat: the ramp handles holding

        long other;
        if (direction > 0) { lastUpAt = now; other = lastDownAt; }
        else { lastDownAt = now; other = lastUpAt; }

        if (Prefs.torchOnVolumeChord(svc) && other > 0 && now - other <= CHORD_WINDOW_MS) {
            cancelPress();
            lastUpAt = lastDownAt = 0L;
            chordReleasesPending = 2;
            handler.removeCallbacks(chordLatchTimeout);
            handler.postDelayed(chordLatchTimeout, CHORD_LATCH_TIMEOUT_MS);
            boolean wasOn = svc.toggleTorchFromChord(false);
            Log.i(TAG, "chord: torch " + (wasOn ? "off" : "on"));
            return;
        }

        // A new press: a tap if released soon, a fine ramp if held.
        cancelPress();
        pressDirection = direction;
        pressAt = now;
        holdAwake(true);
        handler.postDelayed(ramp, RAMP_INITIAL_DELAY_MS);
    }

    /** A short press (a stop) or one ramp tick (a fine step): torch brightness, else music volume. */
    private void applyStep(int direction, boolean fine) {
        boolean up = direction > 0;
        if (Prefs.torchOn(svc) && Prefs.torchVolumeBrightness(svc)) {
            svc.adjustTorchLevel(up, fine);
            return;
        }
        if (audio != null && audio.isMusicActive()) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        }
    }

    private boolean inCall() {
        if (audio == null) return false;
        int mode = audio.getMode();
        return mode == AudioManager.MODE_IN_CALL
            || mode == AudioManager.MODE_IN_COMMUNICATION
            || mode == AudioManager.MODE_RINGTONE;
    }
}
