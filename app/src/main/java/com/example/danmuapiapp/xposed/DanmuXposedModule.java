package com.example.danmuapiapp.xposed;

import static com.example.danmuapiapp.xposed.DanmuXposedPlaybackControls.*;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam;
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam;

/**
 * LSPosed API 102 target / API 101+ compatible entry point. It runs inside the hooked OK影视/FongMi process.
 */
@SuppressLint("SetTextI18n") // Hook 端注入宿主进程 UI，不需要国际化
public class DanmuXposedModule extends XposedModule {
    private static final String TAG = "DanmuAppXposed";
    private static final String MODULE_PACKAGE = "com.example.danmuapiapp";
    private static final int API_102_VERSION = 102;
    private static final String HOOK_ID_ON_RESUME = "danmuapi.instrumentation.callActivityOnResume";
    private static final String HOOK_ID_ON_WINDOW_FOCUS_CHANGED = "danmuapi.activity.onWindowFocusChanged";
    private static final String HOOK_ID_ON_PAUSE = "danmuapi.instrumentation.callActivityOnPause";
    private static final String HOOK_ID_ON_STOP = "danmuapi.instrumentation.callActivityOnStop";
    private static final String HOOK_ID_ON_DESTROY = "danmuapi.instrumentation.callActivityOnDestroy";
    private static final String KEY_OVERLAY_ENABLED = "overlay_enabled";
    private static final String KEY_OVERLAY_WORK_MODE = "overlay_work_mode";
    private static final java.util.Set<String> NATIVE_HOST_PACKAGES = new java.util.HashSet<>(java.util.Arrays.asList(
        "com.fongmi.android.tv", "com.fongmi.android.tw", "com.github.tvbox.osc",
        "com.newbox.mobile", "com.truthvision.homecare.nb.bn"));
    private String packageName = "";
    private FilmlyRatePublisher filmlyRatePublisher;
    private Application.ActivityLifecycleCallbacks targetLifecycleCallbacks;
    private boolean nativeHostPackage = false;
    private boolean lifecycleHooked = false;
    private volatile boolean moduleGenerationActive = true;
    private final List<XposedInterface.HookHandle> activityHookHandles = Collections.synchronizedList(new ArrayList<>());
    private final Map<Integer, android.view.ViewTreeObserver.OnGlobalLayoutListener> injectionWatchers = new ConcurrentHashMap<>();
    private final DanmuXposedEpisodeRepository episodeRepository = new DanmuXposedEpisodeRepository(this::readInjectionSettings);
    private final DanmuXposedPushCoordinator pushCoordinator = new DanmuXposedPushCoordinator(new DanmuXposedPushCoordinator.Host() {
        @Override
        public InjectionSettings readInjectionSettings(Context context, int fallbackPort) {
            return DanmuXposedModule.this.readInjectionSettings(context, fallbackPort);
        }

        @Override
        public boolean isModuleGenerationActive() {
            return moduleGenerationActive;
        }

        @Override
        public void log(int level, String message) {
            DanmuXposedModule.this.log(level, TAG, message);
        }

        @Override
        public void log(int level, String message, Throwable throwable) {
            DanmuXposedModule.this.log(level, TAG, message, throwable);
        }
    }, episodeRepository);
    private final DanmuXposedSettingsDialog settingsDialog = new DanmuXposedSettingsDialog(new DanmuXposedSettingsDialog.Host() {
        @Override
        public InjectionSettings readInjectionSettings(Context context, int fallbackPort) {
            return DanmuXposedModule.this.readInjectionSettings(context, fallbackPort);
        }

        @Override
        public boolean saveInjectionSettings(Context context, InjectionSettings settings) {
            return DanmuXposedModule.this.saveInjectionSettings(context, settings);
        }

        @Override
        public boolean readEpisodeShowTitles(Context context) {
            return DanmuXposedModule.this.readEpisodeShowTitles(context);
        }

        @Override
        public boolean saveEpisodeShowTitles(Context context, boolean showTitles) {
            return DanmuXposedModule.this.saveEpisodeShowTitles(context, showTitles);
        }

        @Override
        public void warn(String message) {
            log(Log.WARN, TAG, message);
        }
    });
    private final DanmuXposedManualSearchDialog manualSearchDialog = new DanmuXposedManualSearchDialog(new DanmuXposedManualSearchDialog.Host() {
        @Override
        public InjectionSettings readInjectionSettings(Context context, int fallbackPort) {
            return DanmuXposedModule.this.readInjectionSettings(context, fallbackPort);
        }

        @Override
        public boolean readEpisodeShowTitles(Context context) {
            return DanmuXposedModule.this.readEpisodeShowTitles(context);
        }

        @Override
        public boolean saveEpisodeShowTitles(Context context, boolean showTitles) {
            return DanmuXposedModule.this.saveEpisodeShowTitles(context, showTitles);
        }

        @Override
        public BridgeResult queryBridgeAnimeSearch(Activity activity, String title) {
            return DanmuXposedModule.this.queryBridgeAnimeSearch(activity, title);
        }

        @Override
        public BridgeResult loadAnimeDetailDirect(CandidateHandle animeHandle, String episodeHint) {
            return DanmuXposedModule.this.loadAnimeDetailDirect(animeHandle, episodeHint);
        }

        @Override
        public void pushCandidate(Activity activity, CandidateHandle candidate, int shellPort, PushFeedback feedback) {
            pushCoordinator.pushCandidate(activity, candidate, shellPort, feedback);
        }

        @Override
        public void autoPushCurrent(Activity activity, int fallbackPort, PushFeedback feedback) {
            pushCoordinator.autoPushCurrent(activity, fallbackPort, feedback);
        }

        @Override
        public ShellMedia readShellMedia(int preferredPort) {
            return pushCoordinator.readShellMedia(preferredPort);
        }

        @Override
        public String formatLastPushInfo(Context context) {
            return pushCoordinator.formatLastPushInfo(context);
        }

        @Override
        public boolean hasUnviewedPush() {
            return pushCoordinator.hasUnviewedPush();
        }

        @Override
        public void markPushHistoryViewed() {
            pushCoordinator.markPushHistoryViewed();
        }

        @Override
        public void showPushHistoryDialog(Activity activity, DanmuTheme theme) {
            DanmuXposedPushHistoryDialog.show(activity, theme, pushCoordinator.pushHistorySnapshot());
            pushCoordinator.markPushHistoryViewed();
        }

        @Override
        public void showSettingsDialog(Activity activity, DanmuTheme theme, int shellPort, Runnable onChanged) {
            settingsDialog.show(activity, theme, shellPort, onChanged);
        }

        @Override
        public EpisodeCandidate episodeCandidate(CandidateHandle handle) {
            return DanmuXposedModule.this.episodeCandidate(handle);
        }

        @Override
        public void logError(String message, Throwable throwable) {
            log(Log.ERROR, TAG, message, throwable);
        }
    });

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        log(Log.INFO, TAG, "module loaded in " + param.getProcessName());
    }

    @Override
    public boolean onHotReloading(HotReloadingParam param) {
        if (FilmlyRatePublisher.PACKAGE.equals(packageName)) return false;
        try {
            moduleGenerationActive = false;
            Activity currentActivity = pushCoordinator.currentActivity();
            if (currentActivity != null) clearInjectionWatch(currentActivity);
            Bundle outState = new Bundle();
            outState.putString("packageName", packageName == null ? "" : packageName);
            pushCoordinator.prepareForHotReload(outState);
            param.setSavedInstanceState(outState);
            log(Log.INFO, TAG, "api102 hot reload accepted; old generation is stopping");
            return true;
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "api102 hot reload prepare failed: " + throwable.getMessage());
            return false;
        }
    }

    @Override
    public void onHotReloaded(HotReloadedParam param) {
        moduleGenerationActive = true;
        restoreHotReloadState(param);
        unhookOldHotReloadHandles(param);
        PlayerOverlayEngineHooks.resetHooksForReload();
        if (MODULE_PACKAGE.equals(packageName)) {
            log(Log.INFO, TAG, "api102 hot reloaded in module app; skip target hooks");
            return;
        }
        lifecycleHooked = false;
        try {
            nativeHostPackage = NATIVE_HOST_PACKAGES.contains(packageName);
            if (!shouldHookProcess()) {
                lifecycleHooked = true;
                log(Log.INFO, TAG, "no applicable hooks for " + packageName);
                return;
            }
            boolean filmlyPackage = FilmlyRatePublisher.PACKAGE.equals(packageName);
            if (isPlayerOverlayTarget()) hookMediaSessionState();
            hookActivityLifecycle();
            if (filmlyPackage) registerTargetLifecycleCallbacksFromCurrentApplication();
            if (isPlayerOverlayTarget() && !filmlyPackage) installPlayerEngineHooks(currentTargetClassLoader());
            lifecycleHooked = true;
            log(Log.INFO, TAG, "api102 hot reloaded in " + param.getProcessName() + "; activity lifecycle re-hooked");
        } catch (Throwable throwable) {
            log(Log.ERROR, TAG, "api102 hot reload re-hook failed", throwable);
        }
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        String loadedPackage = param.getPackageName();
        if (!lifecycleHooked) {
            packageName = loadedPackage;
        }
        if (!MODULE_PACKAGE.equals(loadedPackage)) {
            log(Log.INFO, TAG, "package loaded: " + loadedPackage);
        }
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (lifecycleHooked) return;
        String readyPackage = param.getPackageName();
        packageName = readyPackage == null ? "" : readyPackage;
        if (MODULE_PACKAGE.equals(packageName)) return;
        try {
            nativeHostPackage = NATIVE_HOST_PACKAGES.contains(packageName);
            if (!shouldHookProcess()) {
                lifecycleHooked = true;
                log(Log.INFO, TAG, "no applicable hooks for " + packageName);
                return;
            }
            boolean filmlyPackage = FilmlyRatePublisher.PACKAGE.equals(packageName);
            if (filmlyPackage) {
                try {
                    filmlyRatePublisher = new FilmlyRatePublisher();
                    filmlyRatePublisher.install(this, param.getClassLoader(), getRemotePreferencesOrNull());
                } catch (Throwable throwable) {
                    log(Log.WARN, TAG, "Filmly VLC clock hook unavailable", throwable);
                }
            }
            if (isPlayerOverlayTarget()) hookMediaSessionState();
            hookActivityLifecycle();
            if (filmlyPackage) registerTargetLifecycleCallbacksFromCurrentApplication();
            if (isPlayerOverlayTarget() && !filmlyPackage) installPlayerEngineHooks(param.getClassLoader());
            lifecycleHooked = true;
            log(Log.INFO, TAG, "activity lifecycle hooked for " + packageName);
        } catch (Throwable throwable) {
            log(Log.ERROR, TAG, "failed to hook activity lifecycle", throwable);
        }
    }

    private void hookActivityLifecycle() throws NoSuchMethodException {
        activityHookHandles.clear();
        if (FilmlyRatePublisher.PACKAGE.equals(packageName)) {
            try {
                Method applicationAttach = Application.class.getDeclaredMethod("attach", Context.class);
                installActivityHook(applicationAttach, "danmuapi.application.attach", chain -> {
                    Object result = chain.proceed();
                    Object application = chain.getThisObject();
                    if (application instanceof Application) {
                        registerTargetLifecycleCallbacks((Application) application);
                    }
                    return result;
                });
            } catch (Throwable throwable) {
                log(Log.WARN, TAG, "Application.attach hook unavailable: " + throwable.getMessage());
            }
            try {
                Method applicationOnCreate = Application.class.getDeclaredMethod("onCreate");
                installActivityHook(applicationOnCreate, "danmuapi.application.onCreate", chain -> {
                    Object result = chain.proceed();
                    Object application = chain.getThisObject();
                    if (application instanceof Application) {
                        registerTargetLifecycleCallbacks((Application) application);
                    }
                    return result;
                });
            } catch (Throwable throwable) {
                log(Log.WARN, TAG, "Application.onCreate hook unavailable: " + throwable.getMessage());
            }
        }
        Method callActivityOnResume = Instrumentation.class.getDeclaredMethod("callActivityOnResume", Activity.class);
        installActivityHook(callActivityOnResume, HOOK_ID_ON_RESUME, chain -> {
            Activity activity = chain.getArg(0) instanceof Activity ? (Activity) chain.getArg(0) : null;
            if (activity != null) {
                PlayerOverlayRuntime.prepareActivity(activity, packageName);
            }
            Object result = chain.proceed();
            if (activity != null) onActivityResumed(activity);
            return result;
        });

        Method onWindowFocusChanged = Activity.class.getDeclaredMethod("onWindowFocusChanged", boolean.class);
        installActivityHook(onWindowFocusChanged, HOOK_ID_ON_WINDOW_FOCUS_CHANGED, chain -> {
            Object result = chain.proceed();
            Object thisObject = chain.getThisObject();
            Object hasFocus = chain.getArg(0);
            if (thisObject instanceof Activity && Boolean.TRUE.equals(hasFocus)) {
                onActivityResumed((Activity) thisObject);
            }
            return result;
        });

        Method callActivityOnPause = Instrumentation.class.getDeclaredMethod("callActivityOnPause", Activity.class);
        installActivityHook(callActivityOnPause, HOOK_ID_ON_PAUSE, chain -> {
            Activity activity = chain.getArg(0) instanceof Activity ? (Activity) chain.getArg(0) : null;
            if (activity != null) {
                if (FilmlyRatePublisher.PACKAGE.equals(packageName)) {
                    if (filmlyRatePublisher != null) filmlyRatePublisher.onPlayerActivityPaused();
                }
                if (isPlayerOverlayTarget()) PlayerOverlayRuntime.pause(activity);
            }
            Object result = chain.proceed();
            if (activity != null) {
                pushCoordinator.markActivityPaused(activity);
                clearInjectionWatch(activity);
            }
            return result;
        });

        Method callActivityOnStop = Instrumentation.class.getDeclaredMethod("callActivityOnStop", Activity.class);
        installActivityHook(callActivityOnStop, HOOK_ID_ON_STOP, chain -> {
            Object result = chain.proceed();
            Activity activity = chain.getArg(0) instanceof Activity ? (Activity) chain.getArg(0) : null;
            if (activity != null) {
                if (isPlayerOverlayTarget()) PlayerOverlayRuntime.stop(activity);
            }
            return result;
        });

        Method callActivityOnDestroy = Instrumentation.class.getDeclaredMethod("callActivityOnDestroy", Activity.class);
        installActivityHook(callActivityOnDestroy, HOOK_ID_ON_DESTROY, chain -> {
            Object result = chain.proceed();
            Activity activity = chain.getArg(0) instanceof Activity ? (Activity) chain.getArg(0) : null;
            if (activity != null) {
                pushCoordinator.markActivityDestroyed(activity);
                clearInjectionWatch(activity);
                if (isPlayerOverlayTarget()) PlayerOverlayRuntime.detach(activity);
            }
            return result;
        });
    }

    private void onActivityResumed(Activity activity) {
        registerTargetLifecycleCallbacks(activity.getApplication());
        if (FilmlyRatePublisher.PACKAGE.equals(packageName) && filmlyRatePublisher != null) {
            if (FilmlyRatePublisher.isPlayerActivity(activity)) filmlyRatePublisher.onPlayerActivityResumed();
            else filmlyRatePublisher.onOtherActivityResumed();
        }
        if (isPlayerOverlayTarget() && !FilmlyRatePublisher.PACKAGE.equals(packageName)) {
            installPlayerEngineHooks(activity.getClassLoader());
        }
        SharedPreferences remote = getRemotePreferencesOrNull();
        if (nativeHostPackage) {
            pushCoordinator.markActivityResumed(activity);
            scheduleInject(activity);
            return;
        }
        if (!isPlayerOverlayTarget()) return;
        if (remote == null) return;
        PlayerOverlayRuntime.attach(activity, packageName, remote, getModuleApplicationInfo());
    }

    private boolean isPlayerOverlayTarget() {
        return !MODULE_PACKAGE.equals(packageName) && !nativeHostPackage &&
            !"android".equals(packageName) && !"com.android.systemui".equals(packageName);
    }

    private boolean shouldHookProcess() {
        return nativeHostPackage || isPlayerOverlayTarget();
    }

    private ClassLoader currentTargetClassLoader() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method currentApplication = activityThread.getDeclaredMethod("currentApplication");
            currentApplication.setAccessible(true);
            Application application = (Application) currentApplication.invoke(null);
            return application == null ? null : application.getClassLoader();
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "Target class loader lookup failed: " + throwable.getMessage());
            return null;
        }
    }

    private void installPlayerEngineHooks(ClassLoader classLoader) {
        if (classLoader == null) return;
        try {
            int installed = PlayerOverlayEngineHooks.install(this, classLoader);
            if (installed > 0) log(Log.INFO, TAG, "installed " + installed + " common player engine hooks");
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "Common player engine hooks unavailable for " + packageName, throwable);
        }
    }

    XposedInterface.HookHandle installPlayerEngineHook(
        Method method, String hookId, XposedInterface.Hooker hooker
    ) {
        return installActivityHook(method, hookId, hooker);
    }

    private void registerTargetLifecycleCallbacksFromCurrentApplication() {
        if (!isPlayerOverlayTarget()) return;
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Method currentApplication = activityThread.getDeclaredMethod("currentApplication");
            currentApplication.setAccessible(true);
            Application application = (Application) currentApplication.invoke(null);
            if (application == null) {
                log(Log.INFO, TAG, "Application not ready at package hook; waiting for attach/onCreate");
            } else {
                registerTargetLifecycleCallbacks(application);
            }
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "Target current Application lookup failed: " + throwable.getMessage());
        }
    }

    private void registerTargetLifecycleCallbacks(Application application) {
        if (!FilmlyRatePublisher.PACKAGE.equals(packageName) || application == null || targetLifecycleCallbacks != null) {
            return;
        }
        Application.ActivityLifecycleCallbacks callbacks = new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, Bundle state) { }
            @Override public void onActivityStarted(Activity activity) { }

            @Override
            public void onActivityResumed(Activity activity) {
                traceTargetLifecycle("resume", activity, "Application");
                PlayerOverlayRuntime.prepareActivity(activity, packageName);
                DanmuXposedModule.this.onActivityResumed(activity);
            }

            @Override
            public void onActivityPaused(Activity activity) {
                traceTargetLifecycle("pause", activity, "Application");
                if (filmlyRatePublisher != null) filmlyRatePublisher.onPlayerActivityPaused();
                if (isPlayerOverlayTarget()) PlayerOverlayRuntime.pause(activity);
                pushCoordinator.markActivityPaused(activity);
                clearInjectionWatch(activity);
            }

            @Override
            public void onActivityStopped(Activity activity) {
                traceTargetLifecycle("stop", activity, "Application");
                if (isPlayerOverlayTarget()) PlayerOverlayRuntime.stop(activity);
            }

            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }

            @Override
            public void onActivityDestroyed(Activity activity) {
                traceTargetLifecycle("destroy", activity, "Application");
                pushCoordinator.markActivityDestroyed(activity);
                clearInjectionWatch(activity);
                if (isPlayerOverlayTarget()) PlayerOverlayRuntime.detach(activity);
            }
        };
        application.registerActivityLifecycleCallbacks(callbacks);
        targetLifecycleCallbacks = callbacks;
        log(Log.INFO, TAG, "Target Application lifecycle callbacks registered for " + packageName);
    }

    private void traceTargetLifecycle(String event, Activity activity, String source) {
        log(Log.INFO, TAG, "Target lifecycle package=" + packageName + " event=" + event + " activity=" +
            activity.getClass().getName() + " source=" + source);
    }

    private void hookMediaSessionState() throws NoSuchMethodException {
        hook(MediaSession.class.getMethod("setMetadata", MediaMetadata.class)).intercept(chain -> {
            Object result = chain.proceed();
            if (!isOverlayEnabled()) return result;
            MediaMetadata metadata = (MediaMetadata) chain.getArg(0);
            if (metadata != null) {
                String title = metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                if (title == null || title.trim().isEmpty()) title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
                String subtitle = metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
                if (title == null || title.trim().isEmpty()) {
                    title = subtitle;
                } else if (!FilmlyRatePublisher.PACKAGE.equals(packageName) &&
                    subtitle != null && !subtitle.trim().isEmpty() && !title.contains(subtitle)) {
                    title = title + " " + subtitle;
                }
                PlayerOverlayRuntime.onMediaMetadata((MediaSession) chain.getThisObject(), title);
            } else {
                PlayerOverlayRuntime.onMediaMetadata((MediaSession) chain.getThisObject(), null);
            }
            return result;
        });
        hook(MediaSession.class.getMethod("setPlaybackState", PlaybackState.class)).intercept(chain -> {
            Object result = chain.proceed();
            if (!isOverlayEnabled()) return result;
            PlaybackState state = (PlaybackState) chain.getArg(0);
            if (state == null) {
                PlayerOverlayRuntime.onPlaybackState((MediaSession) chain.getThisObject(), 0L,
                    android.os.SystemClock.elapsedRealtime(), 0f, false, false);
                return result;
            }
            int stateValue = state.getState();
            boolean available = stateValue == PlaybackState.STATE_PLAYING ||
                stateValue == PlaybackState.STATE_FAST_FORWARDING ||
                stateValue == PlaybackState.STATE_REWINDING ||
                stateValue == PlaybackState.STATE_BUFFERING;
            PlayerOverlayRuntime.onPlaybackState(
                (MediaSession) chain.getThisObject(), state.getPosition(), state.getLastPositionUpdateTime(),
                stateValue == PlaybackState.STATE_PLAYING || stateValue == PlaybackState.STATE_FAST_FORWARDING ||
                    stateValue == PlaybackState.STATE_REWINDING ? state.getPlaybackSpeed() : 0f,
                available, stateValue == PlaybackState.STATE_PAUSED
            );
            return result;
        });
    }

    private boolean isOverlayEnabled() {
        SharedPreferences remote = getRemotePreferencesOrNull();
        return remote != null && "Lsposed".equals(remote.getString(KEY_OVERLAY_WORK_MODE, "Lsposed")) &&
            remote.getBoolean(KEY_OVERLAY_ENABLED, false);
    }

    boolean isPlayerOverlayEnabled() {
        return isOverlayEnabled();
    }

    private XposedInterface.HookHandle installActivityHook(Method method, String hookId, XposedInterface.Hooker hooker) {
        XposedInterface.HookBuilder builder = hook(method);
        if (getApiVersion() >= API_102_VERSION) {
            try {
                builder.setId(hookId);
            } catch (Throwable throwable) {
                log(Log.WARN, TAG, "api102 hook id unavailable for " + hookId + ": " + throwable.getMessage());
            }
        }
        XposedInterface.HookHandle handle = builder.intercept(hooker);
        activityHookHandles.add(handle);
        return handle;
    }

    private void restoreHotReloadState(HotReloadedParam param) {
        try {
            if (getApiVersion() < API_102_VERSION) return;
            Object state = param.getSavedInstanceState();
            if (!(state instanceof Bundle)) return;
            Bundle bundle = (Bundle) state;
            packageName = bundle.getString("packageName", packageName == null ? "" : packageName);
            pushCoordinator.restoreHotReloadState(bundle);
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "api102 hot reload state restore failed: " + throwable.getMessage());
        }
    }

    private void unhookOldHotReloadHandles(HotReloadedParam param) {
        try {
            if (getApiVersion() < API_102_VERSION) return;
            List<XposedInterface.HookHandle> oldHandles = param.getOldHookHandles();
            if (oldHandles == null) return;
            for (XposedInterface.HookHandle handle : oldHandles) {
                if (handle == null) continue;
                try {
                    handle.unhook();
                } catch (Throwable throwable) {
                    log(Log.WARN, TAG, "api102 old hook unhook failed: " + throwable.getMessage());
                }
            }
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "api102 old hook cleanup failed: " + throwable.getMessage());
        }
    }

    private void scheduleInject(Activity activity) {
        try {
            if (!nativeHostPackage) return;
            if (activity == null) return;
            if (readInjectionSettings(activity, 9978).injectionEnabled && isKnownPlaybackActivity(activity)) {
                pushCoordinator.startAutoPushLoopOnce(activity);
            }
            installInjectionWatch(activity);
            Window window = activity.getWindow();
            if (window == null) return;
            View decor = window.getDecorView();
            if (decor == null) return;
            decor.post(() -> injectButton(activity));
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "schedule inject failed: " + throwable.getMessage());
        }
    }


    private void installInjectionWatch(Activity activity) {
        try {
            if (activity == null) return;
            int identity = System.identityHashCode(activity);
            if (injectionWatchers.containsKey(identity)) return;
            Window window = activity.getWindow();
            if (window == null) return;
            View decor = window.getDecorView();
            if (decor == null) return;
            android.view.ViewTreeObserver observer = decor.getViewTreeObserver();
            if (observer == null || !observer.isAlive()) return;
            android.view.ViewTreeObserver.OnGlobalLayoutListener listener = new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                @Override
                public void onGlobalLayout() {
                    try {
                        if (activity.isFinishing() || activity.isDestroyed()) {
                            clearInjectionWatch(activity);
                            return;
                        }
                        Window currentWindow = activity.getWindow();
                        View currentDecor = currentWindow == null ? null : currentWindow.getDecorView();
                        if (!(currentDecor instanceof ViewGroup)) return;
                        ViewGroup currentGroup = (ViewGroup) currentDecor;
                        if (findTaggedButton(currentGroup) != null) {
                            pushCoordinator.startAutoPushLoopOnce(activity);
                            clearInjectionWatch(activity);
                            return;
                        }
                        injectButton(activity);
                        if (findTaggedButton(currentGroup) != null) {
                            pushCoordinator.startAutoPushLoopOnce(activity);
                            clearInjectionWatch(activity);
                        }
                    } catch (Throwable throwable) {
                        log(Log.WARN, TAG, "injection layout watch failed: " + throwable.getMessage());
                    }
                }
            };
            injectionWatchers.put(identity, listener);
            observer.addOnGlobalLayoutListener(listener);
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "install injection watch failed: " + throwable.getMessage());
        }
    }

    private void clearInjectionWatch(Activity activity) {
        try {
            if (activity == null) return;
            int identity = System.identityHashCode(activity);
            android.view.ViewTreeObserver.OnGlobalLayoutListener listener = injectionWatchers.remove(identity);
            if (listener == null) return;
            Window window = activity.getWindow();
            if (window == null) return;
            View decor = window.getDecorView();
            if (decor == null) return;
            android.view.ViewTreeObserver observer = decor.getViewTreeObserver();
            if (observer != null && observer.isAlive()) {
                observer.removeOnGlobalLayoutListener(listener);
            }
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "clear injection watch failed: " + throwable.getMessage());
        }
    }


    private void injectButton(Activity activity) {
        try {
            if (activity.isFinishing()) return;
            if (activity.isDestroyed()) return;
            if (!pushCoordinator.isActivityActiveForInjection(activity)) {
                return;
            }

            Window window = activity.getWindow();
            if (window == null) return;
            View decorView = window.getDecorView();
            if (!(decorView instanceof ViewGroup)) return;
            ViewGroup decor = (ViewGroup) decorView;
            InjectionSettings injectSettings = readInjectionSettings(activity, 9978);
            View existingButton = findTaggedButton(decor);
            if (!injectSettings.injectionEnabled) {
                if (existingButton != null && existingButton.getParent() instanceof ViewGroup) {
                    ((ViewGroup) existingButton.getParent()).removeView(existingButton);
                }
                clearInjectionWatch(activity);
                return;
            }
            if (existingButton != null) {
                pushCoordinator.startAutoPushLoopOnce(activity);
                clearInjectionWatch(activity);
                return;
            }

            Anchor anchor = findAnchor(decor);
            if (!looksLikePlaybackPage(activity, decor, anchor)) {
                return;
            }
            pushCoordinator.startAutoPushLoopOnce(activity);

            if (anchor == null || anchor.parent == null) {
                log(Log.WARN, TAG, "playback page found but no control-bar anchor yet");
                return;
            }

            View button = createButton(activity, anchor.view);
            button.setOnClickListener(v -> showManualSearchDialog(activity));
            button.setOnLongClickListener(v -> {
                Toast.makeText(activity, "APP弹幕：自动推送已随 LSPosed 启用，点击可手动搜索", Toast.LENGTH_SHORT).show();
                return true;
            });
            if (addButtonToDecor(decor, button, anchor)) {
                attachButtonReinjectGuard(activity, button);
                log(Log.INFO, TAG, "APP danmu button injected into " + activity.getClass().getName());
                clearInjectionWatch(activity);
            }
            pushCoordinator.startAutoPushLoopOnce(activity);
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "inject button failed: " + throwable.getMessage());
        }
    }


    private void attachButtonReinjectGuard(Activity activity, View button) {
        if (activity == null || button == null) return;
        button.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                try {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    Window window = activity.getWindow();
                    View decor = window == null ? null : window.getDecorView();
                    if (decor != null) {
                        decor.postDelayed(() -> scheduleInject(activity), 120L);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void showManualSearchDialog(Activity activity) {
        manualSearchDialog.show(activity);
    }

    private EpisodeCandidate episodeCandidate(CandidateHandle handle) {
        return episodeRepository.loadEpisodeCandidate(handle);
    }

    private BridgeResult queryBridgeAnimeSearch(Activity activity, String title) {
        return episodeRepository.queryAnimeSearch(activity, title);
    }

    private BridgeResult loadAnimeDetailDirect(CandidateHandle animeHandle, String episodeHint) {
        return episodeRepository.loadAnimeDetail(animeHandle, episodeHint);
    }

    private SharedPreferences getRemotePreferencesOrNull() {
        try {
            if ((getFrameworkProperties() & PROP_CAP_REMOTE) == 0L) return null;
            return getRemotePreferences(DanmuXposedSettingsStore.PREFS_INJECTION);
        } catch (Throwable throwable) {
            log(Log.WARN, TAG, "remote preferences unavailable: " + throwable.getMessage());
            return null;
        }
    }

    private InjectionSettings readInjectionSettings(Context context, int fallbackPort) {
        return DanmuXposedSettingsStore.readInjectionSettings(context, fallbackPort, this::getRemotePreferencesOrNull);
    }

    private boolean saveInjectionSettings(Context context, InjectionSettings settings) {
        return DanmuXposedSettingsStore.saveInjectionSettings(
            context,
            settings,
            this::getRemotePreferencesOrNull,
            message -> log(Log.WARN, TAG, message)
        );
    }

    private boolean readEpisodeShowTitles(Context context) {
        return DanmuXposedSettingsStore.readEpisodeShowTitles(context, this::getRemotePreferencesOrNull);
    }

    private boolean saveEpisodeShowTitles(Context context, boolean showTitles) {
        return DanmuXposedSettingsStore.saveEpisodeShowTitles(
            context,
            showTitles,
            this::getRemotePreferencesOrNull,
            message -> log(Log.WARN, TAG, message)
        );
    }

    private boolean addButtonToDecor(ViewGroup decor, View button, Anchor anchor) {
        Activity activity = (Activity) button.getContext();
        if (anchor != null && anchor.parent != null && anchor.view != null) {
            ViewGroup parent = anchor.parent;
            ViewGroup.LayoutParams lp = cloneLayoutParamsForInsert(activity, anchor.view, button);
            int index = parent.indexOfChild(anchor.view);
            parent.addView(button, index >= 0 ? Math.min(index + 1, parent.getChildCount()) : parent.getChildCount(), lp);
            log(Log.INFO, TAG, "APP danmu button injected near anchor: " + anchor.text);
            return true;
        } else {
            log(Log.WARN, TAG, "no valid control-bar anchor, wait for control row");
            return false;
        }
    }

}
