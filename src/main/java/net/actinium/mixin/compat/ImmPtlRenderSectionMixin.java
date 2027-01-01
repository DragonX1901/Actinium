package net.actinium.mixin.compat;

import com.mojang.blaze3d.vertex.VertexBuffer;
import java.util.Map;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Gives a section its vertex buffers back when vanilla is about to build it after all, as it does
 * for the blocks of a Sable physics object.
 */
@Mixin(SectionRenderDispatcher.RenderSection.class)
public class ImmPtlRenderSectionMixin {
    @Shadow @Final private Map<RenderType, VertexBuffer> buffers;

    // Runs on the render thread, before the build task that asks for the buffers.
    @Inject(method = "createCompileTask", at = @At("HEAD"))
    private void actinium$restoreBuffers(CallbackInfoReturnable<?> cir) {
        if (this.buffers.isEmpty()) {
            for (RenderType type : RenderType.chunkBufferLayers()) {
                this.buffers.put(type, new VertexBuffer(VertexBuffer.Usage.STATIC));
            }
        }
    }
}
