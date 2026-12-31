package net.actinium.mixin.perf;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import java.util.function.Predicate;
import net.actinium.perf.EntityCollisions;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.EntityGetter;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityGetter.class)
public interface EntityGetterMixin {
    @WrapOperation(
            method = "getEntityCollisions",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/EntityGetter;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"),
            require = 0)
    private List<Entity> actinium$onlyAskBlockers(EntityGetter getter, Entity mover, AABB box, Predicate<Entity> predicate,
                                                  Operation<List<Entity>> original) {
        return original.call(getter, mover, box, EntityCollisions.narrow(mover, predicate));
    }
}
