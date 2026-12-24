package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

final class IndexExpander {
    private static final int MAX_ENTRIES = 256;
    private static final int LOOP_BUFFER = -1;

    record Expanded(ActiniumGLState.GLBuffer buffer, int count, long revision) {
    }

    private record Key(int buffer, int mode, int type, long offset, int count, boolean restart) {
    }

    private static final Map<Key, Expanded> CACHE = new LinkedHashMap<>(16, 0.75f, true);

    private IndexExpander() {
    }

    static boolean needed(int mode, int type) {
        return mode == GLConstants.GL_QUADS || mode == GLConstants.GL_LINE_LOOP || type == GLConstants.GL_UNSIGNED_BYTE;
    }

    static int topology(int mode) {
        return switch (mode) {
            case GLConstants.GL_QUADS -> GLConstants.GL_TRIANGLES;
            case GLConstants.GL_LINE_LOOP -> GLConstants.GL_LINE_STRIP;
            default -> mode;
        };
    }

    static Expanded loop(VulkanBackend ctx, int count) {
        Key key = new Key(LOOP_BUFFER, GLConstants.GL_LINE_LOOP, GLConstants.GL_UNSIGNED_INT, 0L, count, false);
        Expanded cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        int[] indices = new int[count + 1];
        for (int i = 0; i < count; i++) {
            indices[i] = i;
        }
        return store(ctx, key, indices, 0L);
    }

    static Expanded expand(VulkanBackend ctx, ActiniumGLState.GLBuffer source, int mode, int type, long offset, int count, boolean restart) {
        int size = switch (type) {
            case GLConstants.GL_UNSIGNED_BYTE -> 1;
            case GLConstants.GL_UNSIGNED_SHORT -> 2;
            default -> 4;
        };
        if (offset < 0 || count <= 0 || offset + (long) count * size > source.size) {
            return null;
        }
        Key key = new Key(source.name, mode, type, offset, count, restart);
        Expanded cached = CACHE.get(key);
        if (cached != null && cached.revision() == source.revision) {
            return cached;
        }
        if (cached != null) {
            CACHE.remove(key);
            BufferUploader.destroy(ctx, cached.buffer());
        }

        ByteBuffer raw = MemoryUtil.memAlloc(count * size);
        int[] indices = new int[count];
        try {
            if (!source.persistentlyMapped || BufferUploader.busy(source)) {
                ActiniumTranslator.get().flushForReadback();
            }
            if (!BufferUploader.read(ctx, source, offset, raw)) {
                return null;
            }
            for (int i = 0; i < count; i++) {
                indices[i] = switch (size) {
                    case 1 -> widen(raw.get(i) & 0xFF, 0xFF, restart);
                    case 2 -> widen(raw.getShort(i * 2) & 0xFFFF, 0xFFFF, restart);
                    default -> raw.getInt(i * 4);
                };
            }
        } finally {
            MemoryUtil.memFree(raw);
        }
        return store(ctx, key, assemble(mode, indices), source.revision);
    }

    private static int widen(int index, int restartIndex, boolean restart) {
        return restart && index == restartIndex ? -1 : index;
    }

    private static int[] assemble(int mode, int[] indices) {
        if (mode == GLConstants.GL_QUADS) {
            int quads = indices.length / 4;
            int[] triangles = new int[quads * 6];
            for (int quad = 0; quad < quads; quad++) {
                int from = quad * 4;
                int to = quad * 6;
                triangles[to] = indices[from];
                triangles[to + 1] = indices[from + 1];
                triangles[to + 2] = indices[from + 2];
                triangles[to + 3] = indices[from + 2];
                triangles[to + 4] = indices[from + 3];
                triangles[to + 5] = indices[from];
            }
            return triangles;
        }
        if (mode == GLConstants.GL_LINE_LOOP) {
            int[] strip = java.util.Arrays.copyOf(indices, indices.length + 1);
            strip[indices.length] = indices[0];
            return strip;
        }
        return indices;
    }

    private static Expanded store(VulkanBackend ctx, Key key, int[] indices, long revision) {
        if (indices.length == 0) {
            return null;
        }
        ActiniumGLState.GLBuffer buffer = new ActiniumGLState.GLBuffer(-6);
        IntBuffer data = MemoryUtil.memAllocInt(indices.length).put(0, indices);
        try {
            BufferUploader.upload(ctx, buffer, MemoryUtil.memByteBuffer(data), false);
        } finally {
            MemoryUtil.memFree(data);
        }
        Expanded expanded = new Expanded(buffer, indices.length, revision);
        CACHE.put(key, expanded);
        if (CACHE.size() > MAX_ENTRIES) {
            Key oldest = CACHE.keySet().iterator().next();
            BufferUploader.destroy(ctx, CACHE.remove(oldest).buffer());
        }
        return expanded;
    }

    static void forget(VulkanBackend ctx, int name) {
        CACHE.entrySet().removeIf(entry -> {
            if (entry.getKey().buffer() != name) {
                return false;
            }
            BufferUploader.destroy(ctx, entry.getValue().buffer());
            return true;
        });
    }

    static void destroy(VulkanBackend ctx) {
        for (Expanded expanded : CACHE.values()) {
            BufferUploader.destroy(ctx, expanded.buffer());
        }
        CACHE.clear();
    }
}
