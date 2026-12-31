package net.actinium.perf;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;

public interface SortableMesh {
    boolean actinium$sortQuads(ByteBufferBuilder buffer, DistanceSorter sorter);
}
