package net.actinium.mixin.compat;

import com.mojang.blaze3d.vertex.VertexBuffer;
import java.util.Map;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SectionRenderDispatcher.RenderSection.class)
public interface ImmPtlRenderSectionAccessor {
    @Accessor("buffers")
    Map<RenderType, VertexBuffer> actinium$buffers();
}
