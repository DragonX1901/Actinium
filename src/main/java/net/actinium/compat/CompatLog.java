package net.actinium.compat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class CompatLog {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Compat");
    private static final Set<String> SAID = ConcurrentHashMap.newKeySet();

    private CompatLog() {
    }

    public static void debug(String message, Object... args) {
        LOGGER.debug(message, args);
    }

    public static void info(String message, Object... args) {
        LOGGER.info(message, args);
    }

    public static void warn(String message, Object... args) {
        LOGGER.warn(message, args);
    }

    public static void error(String message, Object... args) {
        LOGGER.error(message, args);
    }

    public static void debugOnce(String key, String message, Object... args) {
        if (SAID.add(key)) {
            LOGGER.debug(message, args);
        }
    }

    public static void warnOnce(String key, String message, Object... args) {
        if (SAID.add(key)) {
            LOGGER.warn(message, args);
        }
    }
}