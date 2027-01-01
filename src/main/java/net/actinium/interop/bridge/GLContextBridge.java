package net.actinium.interop.bridge;

import java.lang.reflect.Field;
import net.neoforged.neoforge.client.loading.NoVizFallback;
import net.neoforged.fml.loading.FMLPaths;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLCapabilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;

public final class GLContextBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/GLBridge");

    private static final int[] CONTEXT_VERSIONS = {46, 45, 43, 41, 33, 32};

    private static long contextWindow;
    private static GLCapabilities capabilities;
    private static boolean attempted;
    private static org.lwjgl.opengl.GLDebugMessageCallback debugCallback;
    private static boolean active;

    private GLContextBridge() {
    }

    public static boolean wanted() {
        return setting("glBridge", setting("glContextBridge", veilLoaded()));
    }

    private static boolean veilLoaded() {
        try {
            return net.neoforged.fml.loading.FMLLoader.getLoadingModList().getModFileById("veil") != null
                    || net.neoforged.fml.loading.FMLLoader.getLoadingModList().getModFileById("flywheel") != null;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isActive() {
        return active;
    }

    public static synchronized void install() {
        if (attempted) {
            return;
        }
        attempted = true;

        try {
            GLFW.glfwDefaultWindowHints();
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUS_ON_SHOW, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_OPENGL_API);

            GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
            GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_FORWARD_COMPAT, GLFW.GLFW_TRUE);
            if (Boolean.getBoolean("actinium.glDebug")) {
                GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_DEBUG_CONTEXT, GLFW.GLFW_TRUE);
            }

            contextWindow = createNewestContext();
            if (contextWindow == 0L) {
                LOGGER.warn("Could not create an OpenGL context. Mods calling LWJGL's GL "
                        + "directly will still fail; everything through GlStateManager is "
                        + "unaffected.");
                return;
            }

            GLFW.glfwMakeContextCurrent(contextWindow);
            capabilities = GL.createCapabilities();
            active = true;
            reportContextVersion();
            if (Boolean.getBoolean("actinium.glDebug") && capabilities.OpenGL43) {
                java.util.Set<String> seen = java.util.concurrent.ConcurrentHashMap.newKeySet();
                debugCallback = org.lwjgl.opengl.GLDebugMessageCallback.create((source, type, id, severity, length, message, user) -> {
                    String text = org.lwjgl.opengl.GLDebugMessageCallback.getMessage(length, message);
                    if (type == 0x824C && seen.size() < 200 && seen.add(text.replaceAll("[0-9]+", "#"))) {
                        LOGGER.warn("Driver GL error in the hidden context: {}", text);
                    }
                });
                org.lwjgl.opengl.GL43C.glDebugMessageCallback(debugCallback, 0L);
                GL11.glEnable(0x92E0);
                GL11.glEnable(0x8242);
            }
            if (setting("glTextureRouting", true)) {
                GLRouter.install(capabilities);
            }

            LOGGER.info("OpenGL bridge context ready: {} {} ({})",
                    safeGet(GL11.GL_VENDOR), safeGet(GL11.GL_RENDERER), safeGet(GL11.GL_VERSION));
            LOGGER.info("Raw org.lwjgl.opengl calls now resolve. Anything drawn to the default "
                    + "framebuffer goes to a hidden window and is not displayed.");
        } catch (Throwable t) {
            LOGGER.warn("OpenGL bridge context could not be created", t);
            active = false;
        } finally {
            GLFW.glfwDefaultWindowHints();
        }
    }

    private static void reportContextVersion() {
        try {
            Field window = NoVizFallback.class.getDeclaredField("WINDOW");
            window.setAccessible(true);
            window.setLong(null, contextWindow);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("Mods that ask NeoForge for the OpenGL version will be told 0.0", e);
        }
    }

    private static long createNewestContext() {
        GLFWErrorCallback callback = GLFW.glfwSetErrorCallback(null);
        try {
            for (int version : CONTEXT_VERSIONS) {
                GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, version / 10);
                GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, version % 10);
                long window = GLFW.glfwCreateWindow(1, 1, "Actinium GL bridge", 0L, 0L);
                if (window != 0L) {
                    return window;
                }
            }
            return 0L;
        } finally {
            GLFW.glfwSetErrorCallback(callback);
        }
    }

    private static boolean reportedLoss;
    private static int rebinds;

    public static void makeCurrent() {
        if (!active) {
            return;
        }
        if (GLFW.glfwGetCurrentContext() != contextWindow) {
            GLFW.glfwMakeContextCurrent(contextWindow);
            GL.setCapabilities(capabilities);
            rebinds++;
            if (!reportedLoss) {
                reportedLoss = true;
                LOGGER.info("The OpenGL context had been unbound from this thread and was "
                        + "rebound. Minecraft calls glfwMakeContextCurrent on its own window, "
                        + "which under Vulkan has no client API, so every GL call after that "
                        + "point silently reads zero.");
            }
        }
    }

    public static int rebindCount() {
        return rebinds;
    }

    public static void suspend() {
        if (!active || contextWindow == 0L) {
            return;
        }
        if (GLFW.glfwGetCurrentContext() == contextWindow) {
            GLFW.glfwMakeContextCurrent(0L);
        }
        GL.setCapabilities(null);
        LOGGER.info("Withdrew the OpenGL bridge context now that startup is past. Mods choosing "
                + "a rendering backend from here on will not find OpenGL, which is the truth "
                + "under a Vulkan renderer.");
    }

    public static void destroy() {
        if (contextWindow != 0L) {
            GLFW.glfwMakeContextCurrent(0L);
            GLFW.glfwDestroyWindow(contextWindow);
            contextWindow = 0L;
        }
        capabilities = null;
        active = false;
    }

    public static boolean setting(String key, boolean fallback) {
        String property = System.getProperty("actinium." + key);
        if (property != null) {
            return Boolean.parseBoolean(property);
        }

        try {
            Path file = FMLPaths.CONFIGDIR.get().resolve("actinium-client.toml");
            if (!Files.exists(file)) {
                return fallback;
            }
            for (String line : Files.readAllLines(file)) {
                String trimmed = line.trim();
                if (trimmed.startsWith(key + " ") || trimmed.startsWith(key + "=")) {
                    return trimmed.endsWith("true");
                }
            }
        } catch (Exception | LinkageError e) {
            LOGGER.debug("Could not read {}; using {}", key, fallback, e);
        }
        return fallback;
    }

    private static String safeGet(int name) {
        try {
            String value = GL11.glGetString(name);
            return value == null ? "unknown" : value;
        } catch (Throwable t) {
            return "unavailable";
        }
    }
}
