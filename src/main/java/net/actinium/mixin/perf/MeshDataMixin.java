package net.actinium.mixin.perf;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import java.nio.ByteBuffer;
import net.actinium.perf.DistanceSorter;
import net.actinium.perf.QuadIndices;
import net.actinium.perf.SortableMesh;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MeshData.class)
public abstract class MeshDataMixin implements SortableMesh {
    @Shadow
    @Final
    private ByteBufferBuilder.Result vertexBuffer;
    @Shadow
    @Final
    private MeshData.DrawState drawState;
    @Shadow
    private ByteBufferBuilder.Result indexBuffer;

    @Override
    public boolean actinium$sortQuads(ByteBufferBuilder buffer, DistanceSorter sorter) {
        VertexFormat format = this.drawState.format();
        if (this.drawState.mode() != VertexFormat.Mode.QUADS || format.getOffset(VertexFormatElement.POSITION) != 0) {
            return false;
        }

        long vertices = MemoryUtil.memAddress(this.vertexBuffer.byteBuffer());
        int[] order = sorter.sortQuads(vertices, format.getVertexSize(), this.drawState.vertexCount() / 4);
        this.indexBuffer = QuadIndices.write(buffer, order, this.drawState.indexType());
        return true;
    }

    @Inject(method = "unpackQuadCentroids", at = @At("HEAD"), cancellable = true)
    private static void actinium$readCentroids(ByteBuffer vertices, int vertexCount, VertexFormat format, CallbackInfoReturnable<Vector3f[]> cir) {
        if (format.getOffset(VertexFormatElement.POSITION) != 0) {
            return;
        }

        int stride = format.getVertexSize();
        long opposite = stride * 2L;
        Vector3f[] centroids = new Vector3f[vertexCount / 4];
        long quad = MemoryUtil.memAddress(vertices);
        for (int i = 0; i < centroids.length; i++) {
            centroids[i] = new Vector3f(
                    (MemoryUtil.memGetFloat(quad) + MemoryUtil.memGetFloat(quad + opposite)) / 2.0F,
                    (MemoryUtil.memGetFloat(quad + 4L) + MemoryUtil.memGetFloat(quad + opposite + 4L)) / 2.0F,
                    (MemoryUtil.memGetFloat(quad + 8L) + MemoryUtil.memGetFloat(quad + opposite + 8L)) / 2.0F);
            quad += stride * 4L;
        }
        cir.setReturnValue(centroids);
    }
}
