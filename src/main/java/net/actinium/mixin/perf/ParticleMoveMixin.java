package net.actinium.mixin.perf;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import net.actinium.perf.ParticleCollisions;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = Particle.class, priority = 500)
public abstract class ParticleMoveMixin {
    @WrapOperation(
            method = "move",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;collideBoundingBox(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;"),
            require = 0)
    private Vec3 actinium$skipSearchInOpenAir(Entity entity, Vec3 movement, AABB box, Level level, List<VoxelShape> shapes,
                                              Operation<Vec3> original) {
        if (shapes.isEmpty() && ParticleCollisions.isPathClear(level, box, movement)) {
            return movement;
        }
        return original.call(entity, movement, box, level, shapes);
    }
}
