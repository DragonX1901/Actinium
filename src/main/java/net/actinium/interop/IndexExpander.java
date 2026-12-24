package net.actinium.interop;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.actinium.backend.VulkanBackend;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

final class IndexExpander {
    private static final int MAX_ENTRIES = 256;
    private static final int LOOP_BUFFER = -1;
    private static final int GL_LINES_ADJACENCY = 0x000A;
    private static final int GL_TRIANGLES_ADJACENCY = 0x000C;
    private static final int RESTART = -1;
    static final long NO_RESTART = -1L;

    record Expanded(ActiniumGLState.GLBuffer buffer, int count, long revision) {
    }

    private record Key(int buffer, int mode, int type, long offset, int count, long restart) {
    }

    private static final Map<Key, Expanded> CACHE = new LinkedHashMap<>(16, 0.75f, true);

    private IndexExpander() {
    }

    static boolean needed(int mode, int type) {
        return mode == GLConstants.GL_QUADS || mode == GLConstants.GL_LINE_LOOP || type == GLConstants.GL_UNSIGNED_BYTE;
    }

    static boolean needed(ActiniumGLState state, int mode, int type) {
        return needed(mode, type) || state.customRestart() && state.restartIndex() != (type == GLConstants.GL_UNSIGNED_SHORT ? 0xFFFF : -1);
    }

    private static long restartIndex(ActiniumGLState state, int size) {
        if (!state.restartEnabled()) {
            return NO_RESTART;
        }
        return state.customRestart() ? state.restartIndex() & 0xFFFFFFFFL : 0xFFFFFFFFL >>> 32 - size * 8;
    }

    static int topology(int mode) {
        return switch (mode) {
            case GLConstants.GL_QUADS -> GLConstants.GL_TRIANGLES;
            case GLConstants.GL_LINE_LOOP -> GLConstants.GL_LINE_STRIP;
            default -> mode;
        };
    }

    static Expanded loop(VulkanBackend ctx, int count) {
        Key key = new Key(LOOP_BUFFER, GLConstants.GL_LINE_LOOP, GLConstants.GL_UNSIGNED_INT, 0L, count, NO_RESTART);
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

    static Expanded expand(VulkanBackend ctx, ActiniumGLState.GLBuffer source, int mode, int type, long offset, int count) {
        int size = switch (type) {
            case GLConstants.GL_UNSIGNED_BYTE -> 1;
            case GLConstants.GL_UNSIGNED_SHORT -> 2;
            default -> 4;
        };
        if (offset < 0 || count <= 0 || offset + (long) count * size > source.size) {
            return null;
        }
        long restart = restartIndex(ActiniumGLState.get(), size);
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
            if (!BufferUploader.readBack(ctx, source, offset, raw)) {
                return null;
            }
            for (int i = 0; i < count; i++) {
                int index = switch (size) {
                    case 1 -> raw.get(i) & 0xFF;
                    case 2 -> raw.getShort(i * 2) & 0xFFFF;
                    default -> raw.getInt(i * 4);
                };
                indices[i] = (index & 0xFFFFFFFFL) == restart ? RESTART : index;
            }
        } finally {
            MemoryUtil.memFree(raw);
        }
        return store(ctx, key, assemble(mode, indices, restart != NO_RESTART), source.revision);
    }

    private static int verticesPerPrimitive(int mode) {
        return switch (mode) {
            case GLConstants.GL_POINTS -> 1;
            case GLConstants.GL_LINES -> 2;
            case GLConstants.GL_TRIANGLES -> 3;
            case GLConstants.GL_QUADS, GL_LINES_ADJACENCY -> 4;
            case GL_TRIANGLES_ADJACENCY -> 6;
            default -> 0;
        };
    }

    private static int[] assemble(int mode, int[] indices, boolean restart) {
        int primitive = verticesPerPrimitive(mode);
        if (primitive == 0 && mode != GLConstants.GL_LINE_LOOP || !restart && primitive != 0 && mode != GLConstants.GL_QUADS) {
            return indices;
        }
        IntArrayList out = new IntArrayList(indices.length * 3 / 2 + 1);
        int start = 0;
        for (int i = 0; i <= indices.length; i++) {
            if (i < indices.length && !(restart && indices[i] == RESTART)) {
                continue;
            }
            if (mode == GLConstants.GL_LINE_LOOP) {
                closeLoop(indices, start, i, out);
            } else {
                for (int at = start; at + primitive <= i; at += primitive) {
                    appendPrimitive(mode, indices, at, primitive, out);
                }
            }
            start = i + 1;
        }
        return out.toIntArray();
    }

    private static void closeLoop(int[] indices, int start, int end, IntArrayList out) {
        if (end - start < 2) {
            return;
        }
        if (!out.isEmpty()) {
            out.add(RESTART);
        }
        out.addElements(out.size(), indices, start, end - start);
        out.add(indices[start]);
    }

    private static void appendPrimitive(int mode, int[] indices, int at, int size, IntArrayList out) {
        out.addElements(out.size(), indices, at, mode == GLConstants.GL_QUADS ? 3 : size);
        if (mode == GLConstants.GL_QUADS) {
            out.add(indices[at + 2]);
            out.add(indices[at + 3]);
            out.add(indices[at]);
        }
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
