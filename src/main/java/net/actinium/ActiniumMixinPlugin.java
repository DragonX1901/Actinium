package net.actinium;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

public class ActiniumMixinPlugin implements IMixinConfigPlugin {
    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("Actinium/Mixins");

    private static final String STACK_SIZE_PROPERTY = "org.lwjgl.system.stackSize";
    private static final String STACK_SIZE_KB = "1024";

    @Override
    public void onLoad(String mixinPackage) {
        if (System.getProperty(STACK_SIZE_PROPERTY) == null) {
            System.setProperty(STACK_SIZE_PROPERTY, STACK_SIZE_KB);
        }
        disableEarlyWindowControl();
    }

    private static void disableEarlyWindowControl() {
        try {
            Class<?> config = Class.forName("net.neoforged.fml.loading.FMLConfig");
            Class<?> values = Class.forName("net.neoforged.fml.loading.FMLConfig$ConfigValue");
            Object earlyWindowControl = Enum.valueOf(values.asSubclass(Enum.class),
                    "EARLY_WINDOW_CONTROL");
            boolean enabled = (Boolean) config
                    .getMethod("getBoolConfigValue", values)
                    .invoke(null, earlyWindowControl);
            if (!enabled) {
                return;
            }
            config.getMethod("updateConfig", values, Object.class)
                    .invoke(null, earlyWindowControl, Boolean.FALSE);
            LOGGER.info("Turned off FML's OpenGL loading screen (earlyWindowControl). It draws "
                    + "into a context the Vulkan backend destroys while mods are still loading, "
                    + "and the process dies without a crash report when it does.");
            silenceEarlyWindow();
        } catch (ClassNotFoundException absent) {
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("Could not turn off FML's OpenGL loading screen; if the game dies during "
                    + "mod loading with no crash report, set earlyWindowControl = false in "
                    + "config/fml.toml", e);
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    private static final String COMPATIBILITY_PACKAGE = "net.actinium.mixin.vulkanmod.";

    private static final java.util.Set<String> RENDERER_MIXINS = java.util.Set.of(
            "net.actinium.mixin.client.WindowMixin",
            "net.actinium.mixin.client.RenderSystemMixin",
            "net.actinium.mixin.renderer.RenderStateMixin",
            "net.actinium.mixin.renderer.TextureMixin",
            "net.actinium.mixin.renderer.GeometryMixin",
            "net.actinium.mixin.renderer.ShaderMixin",
            "net.actinium.mixin.renderer.FramebufferMixin",
            "net.actinium.mixin.renderer.BooleanStateRendererMixin",
            "net.actinium.mixin.renderer.VertexFormatRendererMixin");

    private static final java.util.Set<String> COMPATIBILITY_ONLY = java.util.Set.of(
            "net.actinium.mixin.perf.BakedGlyphMixin",
            "net.actinium.mixin.GlStateManagerSafetyNet",
            "net.actinium.mixin.GlBridgeMixin",
            "net.actinium.mixin.GlBridgeFrameMixin");

    private static final java.util.Set<String> LITHIUM_COVERS = java.util.Set.of(
            "net.actinium.mixin.perf.EntityMixin",
            "net.actinium.mixin.perf.EntityGetterMixin",
            "net.actinium.mixin.perf.LevelEntityQueryMixin",
            "net.actinium.mixin.perf.LevelEntityGetterAdapterMixin",
            "net.actinium.mixin.perf.EntitySectionMixin");

    public static boolean rendererMode() {
        return Boolean.getBoolean("actinium.renderer");
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (LITHIUM_COVERS.contains(mixinClassName)) {
            return !modLoaded("lithium");
        }
        if (mixinClassName.startsWith("net.actinium.mixin.compat.ImmediatelyFast")) {
            return modLoaded("immediatelyfast");
        }
        if (mixinClassName.startsWith("net.actinium.mixin.compat.ImmPtl")) {
            return modLoaded("immersive_portals_core") && !rendererMode();
        }
        if (mixinClassName.startsWith("net.actinium.mixin.compat.FlywheelLighting")) {
            return modLoaded("flywheel") && modLoaded("veil") && !rendererMode();
        }
        if (mixinClassName.startsWith("net.actinium.mixin.compat.Flywheel")) {
            return modLoaded("flywheel") && !rendererMode();
        }
        if (mixinClassName.startsWith("net.actinium.mixin.compat.Xaero")) {
            return modLoaded("xaerominimap") && !rendererMode();
        }
        if (mixinClassName.startsWith("net.actinium.mixin.compat.Veil")) {
            return modLoaded("veil") && !rendererMode();
        }
        if (RENDERER_MIXINS.contains(mixinClassName)) {
            return rendererMode();
        }
        if (COMPATIBILITY_ONLY.contains(mixinClassName) || mixinClassName.startsWith(COMPATIBILITY_PACKAGE)) {
            return !rendererMode();
        }
        return true;
    }

    private static void silenceEarlyWindow() {
        try {
            Class<?> handler = Class.forName("net.neoforged.fml.loading.ImmediateWindowHandler");
            java.lang.reflect.Field providerField = handler.getDeclaredField("provider");
            providerField.setAccessible(true);
            Object provider = providerField.get(null);
            Object owner = null;
            java.lang.reflect.Field ownerField = null;
            if (provider != null && !isEarlyDisplay(provider)) {
                for (java.lang.reflect.Field field : provider.getClass().getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    field.setAccessible(true);
                    Object wrapped = field.get(provider);
                    if (wrapped != null && isEarlyDisplay(wrapped)) {
                        owner = provider;
                        ownerField = field;
                        provider = wrapped;
                        break;
                    }
                }
            }
            if (provider == null || !isEarlyDisplay(provider)) {
                return;
            }
            Class<?> dummy = Class.forName(
                    "net.neoforged.fml.loading.ImmediateWindowHandler$DummyProvider");
            java.lang.reflect.Constructor<?> constructor = dummy.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object replacement = constructor.newInstance();

            ModuleLayer layer = ActiniumMixinPlugin.class.getModule().getLayer();
            java.lang.reflect.Method updateModuleReads =
                    dummy.getDeclaredMethod("updateModuleReads", ModuleLayer.class);
            updateModuleReads.setAccessible(true);
            updateModuleReads.invoke(replacement, layer != null ? layer : ModuleLayer.boot());
            java.lang.reflect.Field handoff = dummy.getDeclaredField("NV_HANDOFF");
            handoff.setAccessible(true);
            if (handoff.get(null) == null) {
                LOGGER.warn("FML's no-op provider could not resolve its window handoff; leaving "
                        + "the loading screen in place. Restart to pick up the setting.");
                return;
            }

            if (ownerField != null) {
                ownerField.set(owner, replacement);
            } else {
                providerField.set(null, replacement);
            }
            stopEarlyDisplay(provider);
            LOGGER.info("Swapped the loading screen for FML's own no-op provider, which is what "
                    + "the setting selects. This launch does not need a restart.");
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("Could not stop the loading screen repainting. This launch may end "
                    + "without a crash report; the next one will not.", e);
        }
    }

    private static boolean isEarlyDisplay(Object provider) {
        return provider.getClass().getName().equals("net.neoforged.fml.earlydisplay.DisplayWindow");
    }

    private static void stopEarlyDisplay(Object provider) {
        try {
            java.lang.reflect.Field schedulerField = provider.getClass().getDeclaredField("renderScheduler");
            schedulerField.setAccessible(true);
            java.util.concurrent.ExecutorService scheduler = (java.util.concurrent.ExecutorService) schedulerField.get(provider);
            scheduler.shutdownNow();
            if (!scheduler.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS)) {
                LOGGER.warn("FML's loading screen thread did not stop; leaving its window open.");
                return;
            }

            java.lang.reflect.Field windowField = provider.getClass().getDeclaredField("window");
            windowField.setAccessible(true);
            long window = windowField.getLong(provider);
            if (window != 0L) {
                org.lwjgl.glfw.GLFW.glfwDestroyWindow(window);
                windowField.setLong(provider, 0L);
            }
            LOGGER.info("Closed FML's loading screen window and stopped its repaint thread, which "
                    + "would otherwise keep drawing into a dead OpenGL context until the game exits.");
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("Could not close FML's loading screen window", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
        net.actinium.compat.MixinPreflight.run();
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo info) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo info) {
        if (mixinClassName.equals("net.actinium.mixin.perf.EntityMixin")) {
            entityCollisionsChanged = longerThan(targetClass, "canBeCollidedWith", 2) || longerThan(targetClass, "canCollideWith", 11);
        }
    }

    private static boolean entityCollisionsChanged = true;

    public static boolean entityCollisionsChanged() {
        return entityCollisionsChanged;
    }

    private static boolean longerThan(ClassNode type, String method, int vanillaLength) {
        for (var node : type.methods) {
            if (node.name.equals(method)) {
                int length = 0;
                for (var instruction : node.instructions) {
                    if (instruction.getOpcode() >= 0) {
                        length++;
                    }
                }
                return length > vanillaLength;
            }
        }
        return true;
    }

    private static boolean modLoaded(String modId) {
        try {
            return net.neoforged.fml.loading.FMLLoader.getLoadingModList().getModFileById(modId) != null;
        } catch (Throwable t) {
            return false;
        }
    }
}
