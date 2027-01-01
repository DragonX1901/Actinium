package net.actinium;

import net.actinium.client.hud.FpsOverlay;
import net.actinium.interop.ActiniumGL;
import net.actinium.interop.GLRedirectTransformer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.vulkanmod.Initializer;
import net.vulkanmod.vulkan.device.DeviceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = Actinium.MODID, dist = Dist.CLIENT)
public class Actinium {
    public static final String MODID = "actinium";

    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium");

    public Actinium(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.CLIENT, ActiniumConfig.SPEC);
        modEventBus.addListener(this::onClientSetup);
        modEventBus.addListener(this::onRegisterGuiLayers);
    }

    private void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(MODID, "fps_counter"), new FpsOverlay());
    }

    private void onClientSetup(FMLClientSetupEvent event) {
        if (ActiniumMixinPlugin.rendererMode()) {
            LOGGER.info("Rendering through Actinium's own renderer; the built-in VulkanMod renderer is off");
        } else {
            LOGGER.info("Rendering through the built-in Vulkan renderer (VulkanMod {}) on {}",
                    Initializer.getVersion(),
                    DeviceManager.device != null ? DeviceManager.device.deviceName : "an unknown device");
        }

        if (net.actinium.compat.CompatFeature.FLYWHEEL_LIGHTING.active()) {
            event.enqueueWork(net.actinium.compat.flywheel.FlywheelBuffers::init);
        }

        if (!ActiniumClient.isActive()) {
            return;
        }

        for (String prefix : ActiniumConfig.interopOptOut.get()) {
            GLRedirectTransformer.optOut(prefix);
            LOGGER.info("Interop opt-out: {} keeps the real GL driver", prefix);
        }

        LOGGER.info("Interop mode {} | {} GL call site(s) rewritten across {} class(es) | {} unsupported call(s)",
                ActiniumClient.interopMode(),
                GLRedirectTransformer.rewrittenCallCount(),
                GLRedirectTransformer.rewrittenClassCount(),
                ActiniumGL.unsupportedCallCount());
    }
}
