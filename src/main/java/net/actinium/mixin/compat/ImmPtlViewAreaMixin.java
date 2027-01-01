package net.actinium.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.vertex.VertexBuffer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Immersive Portals has its own ViewArea, which creates vanilla render sections for every loaded
 * column. Actinium draws terrain from its own sections, so their vertex buffers are never used and
 * piled up by the hundred thousand.
 */
@Mixin(targets = "qouteall.imm_ptl.core.render.ImmPtlViewArea", remap = false)
public class ImmPtlViewAreaMixin {
    @ModifyExpressionValue(method = "createColumnSections", require = 0, at = @At(value = "NEW",
            target = "net/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSection"))
    private SectionRenderDispatcher.RenderSection actinium$dropUnusedBuffers(
            SectionRenderDispatcher.RenderSection section) {
        var buffers = ((ImmPtlRenderSectionAccessor) section).actinium$buffers();
        buffers.values().forEach(VertexBuffer::close);
        buffers.clear();
        return section;
    }
}
