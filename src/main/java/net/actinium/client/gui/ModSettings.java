package net.actinium.client.gui;

import net.actinium.Actinium;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.config.ModConfigs;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

final class ModSettings {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/ModSettings");
    private static final int NAME_WIDTH = 180;

    private ModSettings() {
    }

    static OptionPage page() {
        List<Option<?>> links = ModList.get().getSortedMods().stream()
                .filter(mod -> !mod.getModId().equals(Actinium.MODID))
                .sorted(Comparator.comparing(mod -> mod.getModInfo().getDisplayName(), String.CASE_INSENSITIVE_ORDER))
                .<Option<?>>map(ModSettings::link)
                .filter(Objects::nonNull)
                .toList();
        return new OptionPage(Component.translatable("actinium.options.pages.mods"),
                List.of(new OptionGroup(Component.translatable("actinium.options.group.modSettings"), links)));
    }

    private static ScreenLink link(ModContainer mod) {
        IConfigScreenFactory own = mod.getCustomExtension(IConfigScreenFactory.class).orElse(null);
        if (own != null) {
            return link(mod, own, "actinium.options.modSettings.own");
        }
        return hasReadableConfigs(mod)
                ? link(mod, ConfigurationScreen::new, "actinium.options.modSettings.files")
                : null;
    }

    private static ScreenLink link(ModContainer mod, IConfigScreenFactory factory, String tooltipKey) {
        return new ScreenLink(shorten(mod.getModInfo().getDisplayName()), Component.translatable(tooltipKey),
                () -> open(mod, factory));
    }

    private static boolean hasReadableConfigs(ModContainer mod) {
        List<ModConfig> configs = ModConfigs.getModConfigs(mod.getModId());
        return !configs.isEmpty() && configs.stream().allMatch(config -> config.getSpec() instanceof ModConfigSpec);
    }

    private static Component shorten(String name) {
        Font font = Minecraft.getInstance().font;
        return Component.literal(font.width(name) <= NAME_WIDTH
                ? name
                : font.plainSubstrByWidth(name, NAME_WIDTH - font.width("...")) + "...");
    }

    private static void open(ModContainer mod, IConfigScreenFactory factory) {
        Minecraft minecraft = Minecraft.getInstance();
        try {
            Screen screen = factory.createScreen(mod, minecraft.screen);
            if (screen != null) {
                minecraft.setScreen(screen);
            }
        } catch (RuntimeException | LinkageError e) {
            LOGGER.error("The settings screen of {} did not open", mod.getModId(), e);
        }
    }
}
