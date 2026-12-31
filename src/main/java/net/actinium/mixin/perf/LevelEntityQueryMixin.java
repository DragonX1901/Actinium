package net.actinium.mixin.perf;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.actinium.perf.EntityCollisions;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Level.class)
public abstract class LevelEntityQueryMixin {
    @WrapOperation(
            method = "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/LevelEntityGetter;get(Lnet/minecraft/world/phys/AABB;Ljava/util/function/Consumer;)V"),
            require = 0)
    private void actinium$visitBlockers(LevelEntityGetter<Entity> entities, AABB box, Consumer<Entity> consumer, Operation<Void> original,
                                        @Local(argsOnly = true) Predicate<Entity> predicate) {
        if (predicate instanceof EntityCollisions.BlockingOnly && entities instanceof EntityCollisions.Blockers blockers) {
            blockers.actinium$forEachBlocker(box, consumer);
        } else {
            original.call(entities, box, consumer);
        }
    }
}
