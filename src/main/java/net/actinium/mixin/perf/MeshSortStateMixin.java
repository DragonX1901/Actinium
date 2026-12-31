package net.actinium.mixin.perf;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MeshData.SortState.class)
public abstract class MeshSortStateMixin {
    @Shadow
    @Final
    private Vector3f[] centroids;
    @Shadow
    @Final
    private VertexFormat.IndexType indexType;

    @Inject(method = "buildSortedIndexBuffer", at = @At("HEAD"), cancellable = true)
    private void actinium$writeIndices(ByteBufferBuilder buffer, VertexSorting sorting, CallbackInfoReturnable<ByteBufferBuilder.Result> cir) {
        int[] order = sorting.sort(this.centroids);
        long index = buffer.reserve(order.length * 6 * this.indexType.bytes);
        if (this.indexType == VertexFormat.IndexType.SHORT) {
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
        cir.setReturnValue(buffer.build());
    }
}
