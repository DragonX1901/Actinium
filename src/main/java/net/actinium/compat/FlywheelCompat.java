package net.actinium.compat;

import net.actinium.ActiniumMixinPlugin;
import net.actinium.interop.bridge.GLContextBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;

public final class FlywheelCompat {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Compat");

    private static Field backend;
    private static Object off;
    private static boolean reported;
    private static boolean broken;

    private FlywheelCompat() {
    }

    public static void forceOff(Class<?> manager) {
        if (broken || GLContextBridge.setting("flywheelBackend", !ActiniumMixinPlugin.rendererMode())) {
            return;
        }

        try {
            if (backend == null) {
                off = manager.getField("OFF_BACKEND").get(null);
                Field field = manager.getDeclaredField("backend");
                field.setAccessible(true);
                backend = field;
            }

            if (backend.get(null) == off) {
                return;
            }

            backend.set(null, off);
            if (!reported) {
                reported = true;
                LOGGER.info("Flywheel is off, so gears, shafts and belts are drawn one by one. Set flywheelBackend = true in "
                        + "actinium-client.toml to draw them in batches.");
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            LOGGER.warn("Could not switch Flywheel to its 'off' backend; moving parts may be invisible", e);
        }
    }
}
