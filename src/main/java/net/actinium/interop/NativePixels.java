package net.actinium.interop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

public final class NativePixels {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Native");
    private static final boolean AVAILABLE = load();

    private NativePixels() {
    }

    public static boolean available() {
        return AVAILABLE;
    }

    static native boolean convert(long src, int srcLength, int start, int stride,
                                  int width, int height, int format, int type, long dst);

    private static boolean load() {
        if (!Boolean.parseBoolean(System.getProperty("actinium.native", "true"))) {
            return false;
        }
        String platform = platform();
        if (platform == null) {
            return false;
        }
        String file = System.mapLibraryName("actinium_native");
        String resource = "/natives/" + platform + "/" + file;
        try (InputStream in = NativePixels.class.getResourceAsStream(resource)) {
            if (in == null) {
                LOGGER.info("No native pixel library for {}; using the Java converter", platform);
                return false;
            }
            Path dir = Files.createTempDirectory("actinium-native");
            Path library = dir.resolve(file);
            Files.copy(in, library, StandardCopyOption.REPLACE_EXISTING);
            library.toFile().deleteOnExit();
            dir.toFile().deleteOnExit();
            System.load(library.toAbsolutePath().toString());
            LOGGER.info("Loaded native pixel library for {}", platform);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("Native pixel library failed to load; using the Java converter", t);
            return false;
        }
    }

    private static String platform() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        String cpu = switch (arch) {
            case "amd64", "x86_64" -> "x86_64";
            case "aarch64", "arm64" -> "aarch64";
            default -> null;
        };
        if (cpu == null) {
            return null;
        }
        if (os.contains("win")) {
            return "windows-" + cpu;
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return "macos-" + cpu;
        }
        if (os.contains("linux")) {
            return "linux-" + cpu;
        }
        return null;
    }
}
