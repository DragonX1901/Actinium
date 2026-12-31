package net.actinium.perf;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.lwjgl.system.MemoryUtil;

public final class QuadIndices {
    private QuadIndices() {
    }

    public static ByteBufferBuilder.Result write(ByteBufferBuilder buffer, int[] order, VertexFormat.IndexType type) {
        long index = buffer.reserve(order.length * 6 * type.bytes);
        if (type == VertexFormat.IndexType.SHORT) {
            for (int quad : order) {
                int first = quad * 4;
                MemoryUtil.memPutShort(index, (short) first);
                MemoryUtil.memPutShort(index + 2L, (short) (first + 1));
                MemoryUtil.memPutShort(index + 4L, (short) (first + 2));
                MemoryUtil.memPutShort(index + 6L, (short) (first + 2));
                MemoryUtil.memPutShort(index + 8L, (short) (first + 3));
                MemoryUtil.memPutShort(index + 10L, (short) first);
                index += 12L;
            }
        } else {
            for (int quad : order) {
                int first = quad * 4;
                MemoryUtil.memPutInt(index, first);
                MemoryUtil.memPutInt(index + 4L, first + 1);
                MemoryUtil.memPutInt(index + 8L, first + 2);
                MemoryUtil.memPutInt(index + 12L, first + 2);
                MemoryUtil.memPutInt(index + 16L, first + 3);
                MemoryUtil.memPutInt(index + 20L, first);
                index += 24L;
            }
        }
        return buffer.build();
    }
}
