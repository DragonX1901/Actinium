package net.actinium.mixin.renderer;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.actinium.interop.ActiniumGLState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VertexFormat.class)
public abstract class VertexFormatRendererMixin {
    @Inject(method = "setupBufferState", at = @At("HEAD"))
    private void actinium$recordElementNames(CallbackInfo ci) {
        ActiniumGLState.get().recordElementNames(((VertexFormat) (Object) this).getElementAttributeNames());
    }
}
