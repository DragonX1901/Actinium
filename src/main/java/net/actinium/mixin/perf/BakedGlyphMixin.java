package net.actinium.mixin.perf;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.vulkanmod.interfaces.ExtendedVertexBuilder;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BakedGlyph.class)
public abstract class BakedGlyphMixin {
    @Shadow
    @Final
    private float u0;
    @Shadow
    @Final
    private float u1;
    @Shadow
    @Final
    private float v0;
    @Shadow
    @Final
    private float v1;
    @Shadow
    @Final
    private float left;
    @Shadow
    @Final
    private float right;
    @Shadow
    @Final
    private float up;
    @Shadow
    @Final
    private float down;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void actinium$writeQuad(boolean italic, float x, float y, Matrix4f matrix, VertexConsumer buffer,
                                    float red, float green, float blue, float alpha, int light, CallbackInfo ci) {
        ExtendedVertexBuilder builder = ExtendedVertexBuilder.of(buffer);
        long vertex = builder == null ? 0L : builder.beginTextQuad();
        if (vertex == 0L) {
            return;
        }

        float x0 = x + this.left;
        float x1 = x + this.right;
        float y0 = y + this.up;
        float y1 = y + this.down;
        float slantUp = italic ? 1.0F - 0.25F * this.up : 0.0F;
        float slantDown = italic ? 1.0F - 0.25F * this.down : 0.0F;
        int color = (int) (red * 255.0F) & 0xFF | ((int) (green * 255.0F) & 0xFF) << 8
                | ((int) (blue * 255.0F) & 0xFF) << 16 | ((int) (alpha * 255.0F) & 0xFF) << 24;
        actinium$putCorner(vertex, matrix, x0 + slantUp, y0, color, this.u0, this.v0, light);
        actinium$putCorner(vertex + 28L, matrix, x0 + slantDown, y1, color, this.u0, this.v1, light);
        actinium$putCorner(vertex + 56L, matrix, x1 + slantDown, y1, color, this.u1, this.v1, light);
        actinium$putCorner(vertex + 84L, matrix, x1 + slantUp, y0, color, this.u1, this.v0, light);
        ci.cancel();
    }

    @Unique
    private static void actinium$putCorner(long vertex, Matrix4f matrix, float x, float y, int color, float u, float v, int light) {
        MemoryUtil.memPutFloat(vertex, Math.fma(matrix.m00(), x, Math.fma(matrix.m10(), y, matrix.m30())));
        MemoryUtil.memPutFloat(vertex + 4L, Math.fma(matrix.m01(), x, Math.fma(matrix.m11(), y, matrix.m31())));
        MemoryUtil.memPutFloat(vertex + 8L, Math.fma(matrix.m02(), x, Math.fma(matrix.m12(), y, matrix.m32())));
        MemoryUtil.memPutInt(vertex + 12L, color);
        MemoryUtil.memPutFloat(vertex + 16L, u);
        MemoryUtil.memPutFloat(vertex + 20L, v);
        MemoryUtil.memPutInt(vertex + 24L, light);
    }
}
