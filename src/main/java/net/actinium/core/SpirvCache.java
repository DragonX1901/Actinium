package net.actinium.core;

import org.lwjgl.Version;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

public final class SpirvCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/SpirvCache");
    private static final int SPIRV_MAGIC = 0x07230203;
    private static final int CHECKSUM_BYTES = 32;
    private static final long MAX_BYTES = 128L << 20;
    private static final String SUFFIX = ".spv";

    private final Path directory;
    private volatile boolean writable = true;

    private SpirvCache(Path directory) {
        this.directory = directory;
    }

    public static SpirvCache open(Path root) {
        Path directory = root.resolve("lwjgl-" + Version.getVersion().replaceAll("[^A-Za-z0-9.]+", "_"));
        try {
            Files.createDirectories(directory);
            trim(root);
            return new SpirvCache(directory);
        } catch (IOException e) {
            LOGGER.warn("Shader cache at {} is unavailable: {}", root, e.toString());
            return null;
        }
    }

    ByteBuffer load(String key) {
        Path file = directory.resolve(key + SUFFIX);
        try {
            byte[] bytes = Files.readAllBytes(file);
            int length = bytes.length - CHECKSUM_BYTES;
            if (!valid(bytes, length)) {
                Files.deleteIfExists(file);
                return null;
            }
            Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
            ByteBuffer spirv = MemoryUtil.memAlloc(length);
            spirv.put(bytes, 0, length).flip();
            return spirv;
        } catch (NoSuchFileException e) {
            return null;
        } catch (IOException e) {
            LOGGER.debug("Could not read {}", file, e);
            return null;
        }
    }

    void store(String key, ByteBuffer spirv) {
        if (!writable) {
            return;
        }
        int length = spirv.remaining();
        byte[] bytes = new byte[length + CHECKSUM_BYTES];
        spirv.duplicate().get(bytes, 0, length);
        System.arraycopy(checksum(bytes, length), 0, bytes, length, CHECKSUM_BYTES);
        Path temp = null;
        try {
            temp = Files.createTempFile(directory, "spirv", ".tmp");
            Files.write(temp, bytes);
            Files.move(temp, directory.resolve(key + SUFFIX), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            writable = false;
            LOGGER.warn("Shader cache writes disabled: {}", e.toString());
            if (temp != null) {
                temp.toFile().delete();
            }
        }
    }

    private static boolean valid(byte[] bytes, int length) {
        return length >= 20 && length % 4 == 0
                && ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).getInt(0) == SPIRV_MAGIC
                && Arrays.equals(checksum(bytes, length), Arrays.copyOfRange(bytes, length, bytes.length));
    }

    private static byte[] checksum(byte[] bytes, int length) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(bytes, 0, length);
            return md.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("SHA-256 is mandatory on every JRE", e);
        }
    }

    private static void trim(Path root) throws IOException {
        record Entry(Path path, long size, long modified) {
        }
        List<Entry> entries = new ArrayList<>();
        long total = 0L;
        try (Stream<Path> files = Files.walk(root, 2)) {
            for (Path path : (Iterable<Path>) files.filter(p -> p.toString().endsWith(SUFFIX))::iterator) {
                Entry entry = new Entry(path, Files.size(path), Files.getLastModifiedTime(path).toMillis());
                entries.add(entry);
                total += entry.size();
            }
        }
        if (total <= MAX_BYTES) {
            return;
        }
        entries.sort(Comparator.comparingLong(Entry::modified));
        for (Entry entry : entries) {
            if (total <= MAX_BYTES / 2) {
                break;
            }
            Files.deleteIfExists(entry.path());
            total -= entry.size();
        }
    }
}
