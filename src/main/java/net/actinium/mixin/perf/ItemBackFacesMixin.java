package net.actinium.mixin.perf;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.actinium.perf.BackFaces;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.vulkanmod.interfaces.ExtendedVertexBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemRenderer.class)
public abstract class ItemBackFacesMixin {
    @Unique
    private static final String RENDER_MODEL = "Lnet/minecraft/client/renderer/entity/ItemRenderer;renderModelLists(Lnet/minecraft/client/resources/model/BakedModel;Lnet/minecraft/world/item/ItemStack;IILcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;)V";

    @Unique
    private ExtendedVertexBuilder actinium$modelBuilder;

    @Inject(method = "render", at = @At(value = "INVOKE", target = RENDER_MODEL), require = 0)
    private void actinium$beginModel(CallbackInfo ci, @Local(argsOnly = true) PoseStack poseStack, @Local(argsOnly = true) MultiBufferSource source,
                                     @Local RenderType renderType, @Local VertexConsumer buffer) {
        ExtendedVertexBuilder builder = ExtendedVertexBuilder.of(buffer);
        this.actinium$modelBuilder = builder;
        if (builder != null) {
            PoseStack.Pose pose = poseStack.last();
            builder.beginModel(pose, BackFaces.canSkip(renderType, source) && BackFaces.enterModel(pose.pose()));
        }
    }

    @Inject(method = "render", at = @At(value = "INVOKE", target = RENDER_MODEL, shift = At.Shift.AFTER), require = 0)
    private void actinium$endModel(CallbackInfo ci) {
        ExtendedVertexBuilder builder = this.actinium$modelBuilder;
        this.actinium$modelBuilder = null;
        if (builder != null) {
            builder.endModel();
        }
    }
}
