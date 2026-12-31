package net.actinium.perf;

import java.util.function.Consumer;
import java.util.function.Predicate;
import net.actinium.ActiniumMixinPlugin;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

public final class EntityCollisions {
    private static final ClassValue<Boolean> CAN_BLOCK = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return overrides(type, "canBeCollidedWith");
        }
    };

    private static final ClassValue<Boolean> OWN_RULES = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return overrides(type, "canCollideWith", Entity.class);
        }
    };

    private EntityCollisions() {
    }

    public static boolean canBlock(Object entity) {
        return CAN_BLOCK.get(entity.getClass());
    }

    public static Predicate<Entity> narrow(Entity mover, Predicate<Entity> predicate) {
        if (ActiniumMixinPlugin.entityCollisionsChanged() || mover != null && OWN_RULES.get(mover.getClass())) {
            return predicate;
        }
        return new BlockingOnly(predicate);
    }

    private static boolean overrides(Class<?> type, String method, Class<?>... parameters) {
        try {
            return type.getMethod(method, parameters).getDeclaringClass() != Entity.class;
        } catch (NoSuchMethodException | LinkageError e) {
            return true;
        }
    }

    public record BlockingOnly(Predicate<Entity> predicate) implements Predicate<Entity> {
        @Override
        public boolean test(Entity entity) {
            return this.predicate.test(entity);
        }
    }

    public interface Blockers {
        <T> void actinium$forEachBlocker(AABB box, Consumer<T> consumer);
    }
}
