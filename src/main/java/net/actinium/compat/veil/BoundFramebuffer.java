package net.actinium.compat.veil;

import net.actinium.compat.CompatLog;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Some Veil versions keep their own record of the bound framebuffers. It only exists in those
 * versions, so it is reached by reflection.
 */
public final class BoundFramebuffer {
    private static final String HELPER = "foundry.veil.mixinhelper.fbostate.client.FboStateGlStateManagerMixinHelper";
    private static final Field TRACKER = tracker();

    private BoundFramebuffer() {
    }

    private static Field tracker() {
        try {
            return Class.forName(HELPER, false, BoundFramebuffer.class.getClassLoader()).getField("tracker");
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    public static void bound(int target, int id) {
        Object veil = record();
        if (veil == null) {
            return;
        }
        if (target != 36009) {
            set(veil, "setReadFramebuffer", id);
        }
        if (target != 36008) {
            set(veil, "setDrawFramebuffer", id);
        }
    }

    public static void deleted(int id) {
        Object veil = record();
        if (veil == null) {
            return;
        }
        if (get(veil, "getReadFramebuffer") == id) {
            set(veil, "setReadFramebuffer", 0);
        }
        if (get(veil, "getDrawFramebuffer") == id) {
            set(veil, "setDrawFramebuffer", 0);
        }
    }

    private static Object record() {
        if (TRACKER == null) {
            return null;
        }
        try {
            return TRACKER.get(null);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static void set(Object veil, String name, int id) {
        try {
            Method method = veil.getClass().getMethod(name, int.class);
            method.setAccessible(true);
            method.invoke(veil, id);
        } catch (ReflectiveOperationException e) {
            CompatLog.warnOnce(name, "Could not tell Veil about the bound framebuffer", e);
        }
    }

    private static int get(Object veil, String name) {
        try {
            Method method = veil.getClass().getMethod(name);
            method.setAccessible(true);
            return (Integer) method.invoke(veil);
        } catch (ReflectiveOperationException e) {
            CompatLog.warnOnce(name, "Could not read Veil's bound framebuffer", e);
            return 0;
        }
    }
}
