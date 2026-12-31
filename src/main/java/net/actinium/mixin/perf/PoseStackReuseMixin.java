package net.actinium.mixin.perf;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayDeque;
import java.util.Deque;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Reuses popped poses instead of allocating one per push. Only the allocation and the removal are
 * wrapped: cancelling pushPose or popPose would skip what other mods run at the end of them, and
 * FancyMenu keeps its render scale in step there.
 */
@Mixin(PoseStack.class)
public abstract class PoseStackReuseMixin {
    @Unique
    private final Deque<PoseStack.Pose> actinium$spare = new ArrayDeque<>();

    @WrapOperation(method = "pushPose", require = 0,
            at = @At(value = "NEW", target = "(Lcom/mojang/blaze3d/vertex/PoseStack$Pose;)Lcom/mojang/blaze3d/vertex/PoseStack$Pose;"))
    private PoseStack.Pose actinium$reusePose(PoseStack.Pose previous, Operation<PoseStack.Pose> original) {
        PoseStack.Pose entry = this.actinium$spare.pollLast();
        if (entry == null) {
            return original.call(previous);
        }

        entry.pose().set(previous.pose());
        entry.normal().set(previous.normal());
        entry.trustedNormals = previous.trustedNormals;
        return entry;
    }

    @WrapOperation(method = "popPose", require = 0,
            at = @At(value = "INVOKE", target = "Ljava/util/Deque;removeLast()Ljava/lang/Object;"))
    private Object actinium$keepPose(Deque<PoseStack.Pose> poses, Operation<Object> original) {
        Object removed = original.call(poses);
        this.actinium$spare.addLast((PoseStack.Pose) removed);
        return removed;
    }
}
