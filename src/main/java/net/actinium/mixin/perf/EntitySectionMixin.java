package net.actinium.mixin.perf;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.actinium.perf.EntityCollisions;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntitySection.class)
public abstract class EntitySectionMixin implements EntityCollisions.Blockers {
    @Unique
    private List<EntityAccess> actinium$blockers = List.of();

    @Inject(method = "add", at = @At("RETURN"))
    private void actinium$addBlocker(EntityAccess entity, CallbackInfo ci) {
        if (EntityCollisions.canBlock(entity)) {
            if (this.actinium$blockers.isEmpty()) {
                this.actinium$blockers = new ArrayList<>();
            }
            this.actinium$blockers.add(entity);
        }
    }

    @Inject(method = "remove", at = @At("RETURN"))
    private void actinium$removeBlocker(EntityAccess entity, CallbackInfoReturnable<Boolean> cir) {
        if (EntityCollisions.canBlock(entity)) {
            this.actinium$blockers.remove(entity);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <E> void actinium$forEachBlocker(AABB box, Consumer<E> consumer) {
        List<EntityAccess> blockers = this.actinium$blockers;
        for (int i = 0; i < blockers.size(); i++) {
            EntityAccess entity = blockers.get(i);
            if (entity.getBoundingBox().intersects(box)) {
                consumer.accept((E) entity);
            }
        }
    }
}
