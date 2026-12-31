package net.actinium.mixin.perf;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.actinium.perf.QuadIndices;
import org.joml.Vector3f;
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
        cir.setReturnValue(QuadIndices.write(buffer, sorting.sort(this.centroids), this.indexType));
    }
}
