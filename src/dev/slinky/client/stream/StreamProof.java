package dev.slinky.client.stream;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.JarURLConnection;
import java.net.URL;
import java.security.CodeSource;
import org.lwjgl.opengl.ARBFramebufferObject;
import org.lwjgl.opengl.GL11;

public final class StreamProof {
    private static final long RETRY_INTERVAL = 2_000_000_000L;
    private static CaptureFramebuffer clean;
    private static BridgeLoader bridgeLoader;
    private static Class<?> bridge;
    private static Method bridgeCreate;
    private static Method bridgeUsable;
    private static Method bridgeUpdate;
    private static Method bridgeHide;
    private static boolean bridgeReady;
    private static boolean bridgeLoadAttempted;
    private static long lastBridgeAttempt;
    private static boolean capturing;
    private static int target;
    private static int width;
    private static int height;
    private static boolean reported;
    private static boolean reflectionResolved;
    private static Method hasListeners;
    private static Field uiFrames;
    private static Method visible;

    private StreamProof() {
    }

    public static void beginUi(int width, int height) {
        capturing = false;
        if (width <= 0 || height <= 0 || !CaptureFramebuffer.supported()) {
            return;
        }

        try {
            if (!ensureBridge()) {
                return;
            }

            if (clean == null) {
                clean = new CaptureFramebuffer();
            }

            if (!clean.ensure(width, height)) {
                invokeHide();
                return;
            }

            int currentTarget = GL11.glGetInteger(ARBFramebufferObject.GL_DRAW_FRAMEBUFFER_BINDING);
            if (!clean.copyFrom(currentTarget)) {
                invokeHide();
                return;
            }

            target = currentTarget;
            StreamProof.width = width;
            StreamProof.height = height;
            capturing = true;
        } catch (Throwable throwable) {
            report(throwable);
        }
    }

    public static void endUi() {
        if (!capturing) {
            return;
        }

        capturing = false;
        try {
            if (bridgeUpdate != null) {
                bridgeUpdate.invoke(null, target, width, height, System.nanoTime());
            } else if (bridgeHide != null) {
                bridgeHide.invoke(null);
            }

            if (clean != null) {
                clean.copyTo(target);
            }
        } catch (Throwable throwable) {
            report(throwable);
        }
    }

    public static void setUiVisible(boolean visible) {
        if (!visible) {
            invokeHide();
        }
    }

    public static void syncUiVisibility() {
        try {
            if (!resolveReflection()) {
                setUiVisible(false);
                return;
            }

            Object listeners = hasListeners.invoke(null, 10);
            if (!Boolean.TRUE.equals(listeners)) {
                setUiVisible(false);
                return;
            }

            Object frames = uiFrames.get(null);
            if (frames == null) {
                setUiVisible(false);
                return;
            }

            setUiVisible(Boolean.TRUE.equals(visible.invoke(frames)));
        } catch (Throwable throwable) {
            report(throwable);
        }
    }

    private static boolean ensureBridge() throws Exception {
        if (!bridgeLoadAttempted) {
            loadBridge();
        }

        if (bridge == null) {
            return false;
        }

        if (bridgeReady) {
            if (Boolean.TRUE.equals(bridgeUsable.invoke(null))) {
                return true;
            }
            bridgeReady = false;
            invokeHide();
        }

        long now = System.nanoTime();
        if (now - lastBridgeAttempt < RETRY_INTERVAL) {
            return false;
        }

        lastBridgeAttempt = now;
        if (Boolean.TRUE.equals(bridgeCreate.invoke(null))) {
            bridgeReady = true;
            return true;
        }

        return false;
    }

    private static void loadBridge() {
        bridgeLoadAttempted = true;
        try {
            URL location = locateJar();
            if (location == null) {
                return;
            }

            bridgeLoader = new BridgeLoader(new URL[]{location}, StreamProof.class.getClassLoader());
            bridge = bridgeLoader.loadClass("dev.slinky.client.stream.bridge.Bridge");
            bridgeCreate = bridge.getMethod("create");
            bridgeUsable = bridge.getMethod("isUsable");
            bridgeUpdate = bridge.getMethod("update", int.class, int.class, int.class, long.class);
            bridgeHide = bridge.getMethod("hide");
        } catch (Throwable throwable) {
            report(throwable);
            bridge = null;
            bridgeLoader = null;
        }
    }

    private static URL locateJar() {
        try {
            CodeSource source = StreamProof.class.getProtectionDomain().getCodeSource();
            if (source != null && source.getLocation() != null) {
                URL location = source.getLocation();
                if ("jar".equals(location.getProtocol())) {
                    JarURLConnection connection = (JarURLConnection)location.openConnection();
                    return connection.getJarFileURL();
                }
                return location;
            }
        } catch (Throwable ignored) {
        }

        return null;
    }

    private static void invokeHide() {
        if (bridgeHide != null) {
            try {
                bridgeHide.invoke(null);
            } catch (Throwable throwable) {
                report(throwable);
            }
        }
    }

    private static boolean resolveReflection() {
        if (reflectionResolved) {
            return hasListeners != null;
        }

        reflectionResolved = true;
        try {
            Class<?> hooks = Class.forName("dev.slinky.client.hook.RenderHooks");
            hasListeners = hooks.getMethod("hasListeners", int.class);
            uiFrames = hooks.getDeclaredField("uiFrames");
            uiFrames.setAccessible(true);
            visible = Class.forName("dev.slinky.client.hook.UiFrameDriver").getMethod("visible");
            return true;
        } catch (Throwable throwable) {
            report(throwable);
            return false;
        }
    }

    private static void report(Throwable throwable) {
        if (reported) {
            return;
        }

        reported = true;
        System.out.println("[Slinky StreamProof] " + throwable);
    }
}
