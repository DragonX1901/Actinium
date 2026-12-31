package net.actinium.mixin.perf;

import java.util.function.Consumer;
import net.actinium.perf.EntityCollisions;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(LevelEntityGetterAdapter.class)
public abstract class LevelEntityGetterAdapterMixin<T extends EntityAccess> implements EntityCollisions.Blockers {
    @Shadow
    @Final
    private EntitySectionStorage<T> sectionStorage;

    @Override
    public <E> void actinium$forEachBlocker(AABB box, Consumer<E> consumer) {
        this.sectionStorage.forEachAccessibleNonEmptySection(box, section -> {
            ((EntityCollisions.Blockers) section).actinium$forEachBlocker(box, consumer);
            return AbortableIterationConsumer.Continuation.CONTINUE;
        });
    }
}
