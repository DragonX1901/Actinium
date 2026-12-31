package net.actinium.client.gui.control;

import net.actinium.client.gui.Option;
import net.actinium.client.gui.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

public final class LinkControl implements Control<Runnable> {
    private static final Component LABEL = Component.translatable("actinium.options.modSettings.open");

    @Override
    public ControlElement<Runnable> createElement(Option<Runnable> option, int x, int y, int width, int height) {
        return new Element(option, x, y, width, height);
    }

    @Override
    public int valueWidth() {
        return Minecraft.getInstance().font.width(LABEL);
    }

    private final class Element extends ControlElement<Runnable> {
        Element(Option<Runnable> option, int x, int y, int width, int height) {
            super(option, x, y, width, height);
        }

        @Override
        protected void renderValue(GuiGraphics guiGraphics, int mouseX, int mouseY, boolean enabled) {
            guiGraphics.drawString(Minecraft.getInstance().font, LABEL, valueX(), getY() + (height - 8) / 2,
                    isHoveredOrFocused() ? Theme.ACCENT : Theme.TEXT_DIM, false);
        }

        @Override
        protected int valueWidth() {
            return LinkControl.this.valueWidth();
        }

        @Override
        protected void onActivate(double mouseX) {
            option.value().run();
        }

        @Override
        protected Component valueText() {
            return LABEL;
        }
    }
}
