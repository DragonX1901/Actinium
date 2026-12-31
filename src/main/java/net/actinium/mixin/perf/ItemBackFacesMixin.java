package net.actinium.mixin.perf;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.actinium.perf.BackFaces;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemStack;
import net.vulkanmod.interfaces.ExtendedVertexBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemRenderer.class)
public abstract class ItemBackFacesMixin {
    @WrapOperation(
            method = "render",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;renderModelLists(Lnet/minecraft/client/resources/model/BakedModel;Lnet/minecraft/world/item/ItemStack;IILcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;)V"),
            require = 0
    )
    private void actinium$skipBackFaces(ItemRenderer renderer, BakedModel model, ItemStack stack, int light, int overlay, PoseStack poseStack,
                                        VertexConsumer buffer, Operation<Void> original, @Local(argsOnly = true) MultiBufferSource source,
                                        @Local RenderType renderType) {
        ExtendedVertexBuilder builder = ExtendedVertexBuilder.of(buffer);
        if (builder == null || !BackFaces.canSkip(renderType, source)) {
            original.call(renderer, model, stack, light, overlay, poseStack, buffer);
            return;
        }

        builder.skipBackFaces(true);
        try {
            original.call(renderer, model, stack, light, overlay, poseStack, buffer);
        } finally {
            builder.skipBackFaces(false);
        }
    }
}
