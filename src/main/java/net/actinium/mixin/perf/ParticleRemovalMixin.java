package net.actinium.mixin.perf;

import com.google.common.collect.EvictingQueue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import java.util.Collection;
import java.util.Iterator;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ParticleEngine.class, priority = 500)
public abstract class ParticleRemovalMixin {
    @Unique
    private static final int ACTINIUM$SINGLE_REMOVALS = 256;

    @WrapOperation(method = "tickParticleList", at = @At(value = "INVOKE", target = "Ljava/util/Iterator;remove()V"), require = 0)
    private void actinium$removeLater(Iterator<Particle> iterator, Operation<Void> original,
                                      @Local(argsOnly = true) Collection<Particle> particles, @Share("removals") LocalIntRef removals) {
        if (removals.get() < ACTINIUM$SINGLE_REMOVALS || !(particles instanceof EvictingQueue)) {
            original.call(iterator);
        }
        removals.set(removals.get() + 1);
    }

    @Inject(method = "tickParticleList", at = @At("RETURN"), require = 0)
    private void actinium$removeTogether(Collection<Particle> particles, CallbackInfo ci, @Share("removals") LocalIntRef removals) {
        if (removals.get() <= ACTINIUM$SINGLE_REMOVALS || !(particles instanceof EvictingQueue<Particle> queue)) {
            return;
        }

        for (int left = queue.size(); left > 0; left--) {
            Particle particle = queue.poll();
            if (particle.isAlive()) {
                queue.add(particle);
            }
        }
    }
}
