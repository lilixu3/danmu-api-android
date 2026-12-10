package com.example.danmuapiapp.xposed;

import android.content.SharedPreferences;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import io.github.libxposed.api.XposedModule;
import static com.example.danmuapiapp.data.overlay.FilmlyClockKt.*;
import static com.example.danmuapiapp.data.overlay.OverlayPreferences.FILMLY_CLOCK_ENABLED;

/** Attach the public LibVLC clock to the player's own media session. */
final class FilmlyRatePublisher {
    static final String PACKAGE = FILMLY;
    private WeakReference<MediaSession> session = new WeakReference<>(null);
    private WeakReference<Object> player = new WeakReference<>(null);
    private Method getRate;
    private Method getTime;

    private final HandlerThread samplerThread = new HandlerThread("FilmlyDanmuClock");
    private Handler handler;
    private final Runnable sample = this::publish;
    private SharedPreferences preferences;
    private boolean playing;
    private boolean screenVisible;
    private float lastLoggedRate = Float.NaN;

    void install(XposedModule module, ClassLoader loader, SharedPreferences preferences) throws ReflectiveOperationException {
        this.preferences = preferences;
        samplerThread.start();
        handler = new Handler(samplerThread.getLooper());
        Class<?> vlc = Class.forName("org.videolan.libvlc.MediaPlayer", false, loader);
        getRate = vlc.getMethod("getRate");
        getTime = vlc.getMethod("getTime");
        module.hook(MediaSession.class.getMethod("setPlaybackState", PlaybackState.class)).intercept(chain -> {
            Object result = chain.proceed();
            PlaybackState state = (PlaybackState) chain.getArg(0);
            synchronized (this) {
                MediaSession target = (MediaSession) chain.getThisObject();
                if (state != null && (state.getState() == PlaybackState.STATE_PLAYING ||
                        state.getState() == PlaybackState.STATE_FAST_FORWARDING)) {
                    boolean started = !playing || target != session.get();
                    playing = true;
                    session = new WeakReference<>(target);
                    if (started && screenVisible) handler.post(sample);
                } else if (target == session.get()) {
                    playing = false;
                    handler.removeCallbacks(sample);
                }
            }
            return result;
        });
        module.hook(vlc.getMethod("setRate", float.class)).intercept(chain -> {
            Object result = chain.proceed();
            synchronized (this) {
                Object targetPlayer = chain.getThisObject();
                float requestedRate = ((Number) chain.getArg(0)).floatValue();
                player = new WeakReference<>(targetPlayer);
                handler.removeCallbacks(sample);
                if (playing && screenVisible) {
                    publishRequestedRate(targetPlayer, requestedRate);
                    handler.post(sample);
                }
            }
            return result;
        });
    }

    synchronized void onPlayerActivityResumed() {
        screenVisible = true;
        if (playing) {
            handler.removeCallbacks(sample);
            handler.post(sample);
        }
    }

    synchronized void onPlayerActivityPaused() {
        screenVisible = false;
        handler.removeCallbacks(sample);
    }

    synchronized void onOtherActivityResumed() {
        screenVisible = false;
        playing = false;
        session.clear();
        player.clear();
        handler.removeCallbacks(sample);
    }

    static boolean isPlayerActivity(android.app.Activity activity) {
        return FILMLY_PLAYER_ACTIVITY.equals(activity.getClass().getName());
    }

    private void publishRequestedRate(Object vlc, float rate) {
        MediaSession target = session.get();
        if (!screenVisible || !playing || target == null || preferences == null ||
                !preferences.getBoolean(FILMLY_CLOCK_ENABLED, false) ||
                !(rate >= 0.25f && rate <= 8f)) return;
        try {
            long position = ((Number) getTime.invoke(vlc)).longValue();
            if (position < 0) return;
            long sampledAt = SystemClock.elapsedRealtime();
            logRate(rate);
            PlayerOverlayRuntime.onFilmlyClock(target, position, sampledAt, rate);
        } catch (Exception e) {
            Log.w("FilmlyDanmu", "Cannot read VLC clock during rate change", e);
        }
    }

    private synchronized void publish() {
        handler.removeCallbacks(sample);
        Object vlc = player.get();
        MediaSession target = session.get();
        if (!screenVisible || !playing || vlc == null || target == null || preferences == null) return;
        try {
            if (!preferences.getBoolean(FILMLY_CLOCK_ENABLED, false)) return;
            float rate = ((Number) getRate.invoke(vlc)).floatValue();
            long position = ((Number) getTime.invoke(vlc)).longValue();
            if (!(rate >= 0.25f && rate <= 8f) || position < 0) return;
            long sampledAt = SystemClock.elapsedRealtime();
            Bundle original = target.getController().getExtras();
            Bundle extras = original == null ? new Bundle() : new Bundle(original);
            extras.putFloat(VLC_RATE, rate);
            extras.putLong(VLC_TIME, position);
            extras.putLong(VLC_STAMP, sampledAt);
            target.setExtras(extras);
            logRate(rate);
            PlayerOverlayRuntime.onFilmlyClock(target, position, sampledAt, rate);
            if (rate != 1f) handler.postDelayed(sample, 100);
        } catch (Exception e) {
            Log.w("FilmlyDanmu", "VLC clock sample failed", e);
        }
    }

    private void logRate(float rate) {
        if (Float.compare(lastLoggedRate, rate) == 0) return;
        lastLoggedRate = rate;
        Log.i("FilmlyDanmu", "VLC playback rate=" + rate);
    }
}
