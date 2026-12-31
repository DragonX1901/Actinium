package net.actinium.client.gui;

import net.actinium.client.gui.control.Control;
import net.actinium.client.gui.control.LinkControl;
import net.minecraft.network.chat.Component;

import java.util.Collection;
import java.util.List;

record ScreenLink(Component name, Component tooltip, Runnable action) implements Option<Runnable> {
    private static final LinkControl CONTROL = new LinkControl();

    @Override
    public OptionImpact impact() {
        return null;
    }

    @Override
    public Control<Runnable> control() {
        return CONTROL;
    }

    @Override
    public Runnable value() {
        return action;
    }

    @Override
    public void setValue(Runnable value) {
    }

    @Override
    public boolean isModified() {
        return false;
    }

    @Override
    public void applyChanges() {
    }

    @Override
    public void reset() {
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public Component unavailableReason() {
        return Component.empty();
    }

    @Override
    public Collection<OptionFlag> flags() {
        return List.of();
    }
}
