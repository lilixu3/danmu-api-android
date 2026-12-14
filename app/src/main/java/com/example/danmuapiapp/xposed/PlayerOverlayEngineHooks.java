package com.example.danmuapiapp.xposed;

import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedModule;

/** Adds event listeners to common ExoPlayer implementations without compiling against their libraries. */
final class PlayerOverlayEngineHooks {
    private static final String TAG = "PlayerOverlay";
    private static final ThreadLocal<Boolean> REGISTERING_OBSERVER = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> SCANNING_CLASS_LOADER = new ThreadLocal<>();
    private static final WeakHashMap<Object, Set<String>> OBSERVED_PLAYERS = new WeakHashMap<>();
    private static final Object OBSERVED_PLAYERS_LOCK = new Object();
    private static final Set<Method> HOOKED_METHODS = new HashSet<>();
    private static final Object HOOKED_METHODS_LOCK = new Object();

    private static final Adapter[] ADAPTERS = {
        new Adapter("Media3", new String[]{"androidx.media3.common.Player$Listener"}, new String[]{
            "androidx.media3.common.SimpleBasePlayer",
            "androidx.media3.exoplayer.ExoPlayerImpl",
            "androidx.media3.exoplayer.SimpleExoPlayer"
        }, new String[]{
            "androidx.media3.exoplayer.ExoPlayer$Builder"
        }),
        new Adapter("ExoPlayer", new String[]{
            "com.google.android.exoplayer2.Player$Listener",
            "com.google.android.exoplayer2.Player$EventListener"
        }, new String[]{
            "com.google.android.exoplayer2.BasePlayer",
            "com.google.android.exoplayer2.ExoPlayerImpl",
            "com.google.android.exoplayer2.SimpleExoPlayer"
        }, new String[]{
            "com.google.android.exoplayer2.ExoPlayer$Builder",
            "com.google.android.exoplayer2.SimpleExoPlayer$Builder"
        })
    };

    private PlayerOverlayEngineHooks() { }

    static void resetHooksForReload() {
        synchronized (HOOKED_METHODS_LOCK) {
            HOOKED_METHODS.clear();
        }
    }

    static int install(DanmuXposedModule module, ClassLoader classLoader) {
        installClassLoaderListener(module);
        return installKnownPlayers(module, classLoader);
    }

    private static int installKnownPlayers(DanmuXposedModule module, ClassLoader classLoader) {
        int installed = 0;
        for (Adapter adapter : ADAPTERS) {
            try {
                List<Class<?>> listenerTypes = new ArrayList<>();
                for (String listenerName : adapter.listenerClasses) {
                    Class<?> listenerClass = loadClass(listenerName, classLoader);
                    if (listenerClass != null) listenerTypes.add(listenerClass);
                }
                if (listenerTypes.isEmpty()) continue;

                for (String playerClassName : adapter.playerClasses) {
                    Class<?> playerClass = loadClass(playerClassName, classLoader);
                    if (playerClass == null) continue;
                    for (Class<?> listenerClass : listenerTypes) {
                        Method addListener = findConcreteMethod(playerClass, "addListener", listenerClass);
                        if (addListener == null || !markHooked(addListener)) continue;
                        try {
                            module.installPlayerEngineHook(
                                addListener,
                                hookId("listener", addListener),
                                chain -> {
                                    if (Boolean.TRUE.equals(REGISTERING_OBSERVER.get())) return chain.proceed();
                                    Object result = chain.proceed();
                                    attachObserver(chain.getThisObject(), listenerClass, addListener, module);
                                    return result;
                                }
                            );
                            installed++;
                        } catch (Throwable error) {
                            forgetHook(addListener);
                            throw error;
                        }
                    }
                }

                for (String builderClassName : adapter.builderClasses) {
                    Class<?> builderClass = loadClass(builderClassName, classLoader);
                    if (builderClass == null) continue;
                    Method build = findConcreteMethod(builderClass, "build");
                    if (build == null || !markHooked(build)) continue;
                    try {
                        module.installPlayerEngineHook(
                            build,
                            hookId("builder", build),
                            chain -> {
                                Object player = chain.proceed();
                                for (Class<?> listenerClass : listenerTypes) {
                                    attachObserver(
                                        player,
                                        listenerClass,
                                        findConcreteMethod(player.getClass(), "addListener", listenerClass),
                                        module
                                    );
                                }
                                return player;
                            }
                        );
                        installed++;
                    } catch (Throwable error) {
                        forgetHook(build);
                        throw error;
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, adapter.name + " event hook is unavailable", error);
            }
        }
        if (installed > 0) Log.i(TAG, "Installed " + installed + " common player event hooks");
        return installed;
    }

    private static void installClassLoaderListener(DanmuXposedModule module) {
        Method loadClass = findClassLoaderMethod();
        if (loadClass == null) return;
        try {
            if (!markHooked(loadClass)) return;
            module.installPlayerEngineHook(
                loadClass,
                hookId("classloader", loadClass),
                chain -> {
                    Object loadedClass = chain.proceed();
                    Object requestedName = chain.getArg(0);
                    if (!(loadedClass instanceof Class<?>) || !(requestedName instanceof String) ||
                        Boolean.TRUE.equals(SCANNING_CLASS_LOADER.get()) ||
                        !isPlayerEngineClass((String) requestedName)) {
                        return loadedClass;
                    }

                    Object loader = chain.getThisObject();
                    if (loader instanceof ClassLoader) {
                        SCANNING_CLASS_LOADER.set(true);
                        try {
                            installKnownPlayers(module, (ClassLoader) loader);
                        } finally {
                            SCANNING_CLASS_LOADER.remove();
                        }
                    }
                    return loadedClass;
                }
            );
        } catch (Throwable error) {
            forgetHook(loadClass);
            Log.w(TAG, "Class loader event hook is unavailable", error);
        }
    }

    private static Method findClassLoaderMethod() {
        try {
            return ClassLoader.class.getDeclaredMethod("loadClass", String.class, boolean.class);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private static boolean isPlayerEngineClass(String className) {
        for (Adapter adapter : ADAPTERS) {
            for (String candidate : adapter.listenerClasses) if (candidate.equals(className)) return true;
            for (String candidate : adapter.playerClasses) if (candidate.equals(className)) return true;
            for (String candidate : adapter.builderClasses) if (candidate.equals(className)) return true;
        }
        return false;
    }

    private static boolean markHooked(Method method) {
        synchronized (HOOKED_METHODS_LOCK) {
            return HOOKED_METHODS.add(method);
        }
    }

    private static void forgetHook(Method method) {
        synchronized (HOOKED_METHODS_LOCK) {
            HOOKED_METHODS.remove(method);
        }
    }

    private static Class<?> loadClass(String name, ClassLoader classLoader) {
        try {
            return Class.forName(name, false, classLoader);
        } catch (ClassNotFoundException ignored) {
            return null;
        }
    }

    private static Method findConcreteMethod(Class<?> type, String name, Class<?>... parameters) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method method = current.getDeclaredMethod(name, parameters);
                if (!Modifier.isAbstract(method.getModifiers()) && !Modifier.isStatic(method.getModifiers())) {
                    return method;
                }
            } catch (NoSuchMethodException ignored) { }
        }
        return null;
    }

    private static String hookId(String kind, Method method) {
        StringBuilder id = new StringBuilder("danmuapi.player.").append(kind).append('.')
            .append(method.getDeclaringClass().getName().replace('.', '_')).append('_')
            .append(method.getName());
        for (Class<?> parameter : method.getParameterTypes()) {
            id.append('_').append(parameter.getName().replace('.', '_').replace('$', '_'));
        }
        return id.toString();
    }

    private static void attachObserver(
        Object player, Class<?> listenerClass, Method addListener, DanmuXposedModule module
    ) {
        if (player == null || addListener == null) return;
        String listenerName = listenerClass.getName();
        synchronized (OBSERVED_PLAYERS_LOCK) {
            Set<String> observedListeners = OBSERVED_PLAYERS.computeIfAbsent(player, ignored -> new HashSet<>());
            if (!observedListeners.add(listenerName)) return;
        }

        WeakReference<Object> playerReference = new WeakReference<>(player);
        Object observer;
        try {
            observer = Proxy.newProxyInstance(listenerClass.getClassLoader(), new Class<?>[]{listenerClass},
                createListener(playerReference, module));
            REGISTERING_OBSERVER.set(true);
            addListener.invoke(player, observer);
        } catch (Throwable error) {
            synchronized (OBSERVED_PLAYERS_LOCK) {
                Set<String> observedListeners = OBSERVED_PLAYERS.get(player);
                if (observedListeners != null) observedListeners.remove(listenerName);
            }
            Log.w(TAG, "Could not observe " + player.getClass().getName(), error);
            return;
        } finally {
            REGISTERING_OBSERVER.remove();
        }
        if (module.isPlayerOverlayEnabled()) sample(player);
    }

    private static InvocationHandler createListener(
        WeakReference<Object> playerReference, DanmuXposedModule module
    ) {
        return (proxy, method, arguments) -> {
            String name = method.getName();
            if ("equals".equals(name)) return proxy == first(arguments);
            if ("hashCode".equals(name)) return System.identityHashCode(proxy);
            if ("toString".equals(name)) return "DanmuPlayerListener";
            if (isPlaybackEvent(name) && module.isPlayerOverlayEnabled()) {
                Object player = firstArgumentOfType(arguments, playerReference.get());
                if (player == null) player = playerReference.get();
                if (player != null) sample(player);
            }
            return defaultValue(method.getReturnType());
        };
    }

    private static boolean isPlaybackEvent(String name) {
        return name.equals("onEvents") || name.equals("onMediaItemTransition") ||
            name.equals("onMediaMetadataChanged") || name.equals("onPlaybackStateChanged") ||
            name.equals("onPlayerStateChanged") || name.equals("onLoadingChanged") ||
            name.equals("onTracksChanged") ||
            name.equals("onIsPlayingChanged") || name.equals("onPlayWhenReadyChanged") ||
            name.equals("onPlaybackParametersChanged") || name.equals("onPositionDiscontinuity") ||
            name.equals("onTimelineChanged") || name.equals("onPlayerError");
    }

    private static Object firstArgumentOfType(Object[] arguments, Object fallback) {
        if (arguments == null || fallback == null) return null;
        Class<?> playerType = fallback.getClass();
        for (Object argument : arguments) {
            if (argument != null && playerType.isInstance(argument)) return argument;
        }
        return null;
    }

    private static Object first(Object[] arguments) {
        return arguments == null || arguments.length == 0 ? null : arguments[0];
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }

    private static void sample(Object player) {
        try {
            Object item = invoke(player, "getCurrentMediaItem");
            if (item == null) item = invoke(player, "getCurrentTag");
            Object metadata = invoke(player, "getMediaMetadata");
            Object itemMetadata = read(item, "mediaMetadata");
            if (readText(metadata, "title", "displayTitle").isEmpty()) metadata = itemMetadata;

            String title = mediaTitle(metadata, item);
            long position = number(invoke(player, "getCurrentPosition"), -1L);
            Object parameters = invoke(player, "getPlaybackParameters");
            float speed = (float) number(read(parameters, "speed"), 1L);
            boolean playing = bool(invoke(player, "isPlaying"), false);
            boolean playWhenReady = bool(invoke(player, "getPlayWhenReady"), false);
            int state = (int) number(invoke(player, "getPlaybackState"), 0L);
            boolean available = playing || (playWhenReady && state == 2);
            boolean hasMedia = item != null || !title.isEmpty() || state == 2 || state == 3;
            PlayerOverlayRuntime.onPlayerSample(
                player, title, position, SystemClock.elapsedRealtime(), playing ? speed : 0f, available, hasMedia,
                !playing && state == 3
            );
        } catch (Throwable error) {
            Log.d(TAG, "Common player sample unavailable", error);
        }
    }

    private static String mediaTitle(Object metadata, Object item) {
        if (item instanceof CharSequence) return item.toString().trim();
        String display = readText(metadata, "displayTitle");
        String title = readText(metadata, "title");
        String subtitle = firstNonBlank(
            readText(metadata, "subtitle"), readText(metadata, "artist"), readText(metadata, "albumTitle")
        );
        String result;
        if (!display.isEmpty() && !title.isEmpty() && !display.contains(title) && !title.contains(display)) {
            result = title + " " + display;
        } else {
            result = firstNonBlank(display, title);
        }
        if (!subtitle.isEmpty() && !result.contains(subtitle)) result = (result + " " + subtitle).trim();
        if (result.isEmpty()) result = readText(item, "mediaId");
        if (result.isEmpty()) {
            Object localConfiguration = read(item, "localConfiguration");
            Object uri = read(localConfiguration, "uri");
            if (uri != null) {
                String segment = Uri.parse(uri.toString()).getLastPathSegment();
                if (segment != null) result = segment;
            }
        }
        return result;
    }

    private static Object invoke(Object target, String name) {
        if (target == null) return null;
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object read(Object target, String name) {
        if (target == null) return null;
        String suffix = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        Object value = invoke(target, "get" + suffix);
        if (value != null) return value;
        for (Class<?> current = target.getClass(); current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getField(name);
                return field.get(target);
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private static String readText(Object target, String... names) {
        for (String name : names) {
            Object value = read(target, name);
            if (value != null && !value.toString().trim().isEmpty()) return value.toString().trim();
        }
        return "";
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) if (value != null && !value.trim().isEmpty()) return value.trim();
        return "";
    }

    private static long number(Object value, long fallback) {
        return value instanceof Number ? ((Number) value).longValue() : fallback;
    }

    private static boolean bool(Object value, boolean fallback) {
        return value instanceof Boolean ? (Boolean) value : fallback;
    }

    private static final class Adapter {
        final String name;
        final String[] listenerClasses;
        final String[] playerClasses;
        final String[] builderClasses;

        Adapter(String name, String[] listenerClasses, String[] playerClasses, String[] builderClasses) {
            this.name = name;
            this.listenerClasses = listenerClasses;
            this.playerClasses = playerClasses;
            this.builderClasses = builderClasses;
        }
    }
}
