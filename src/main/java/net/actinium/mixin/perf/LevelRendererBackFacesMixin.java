package net.actinium.mixin.perf;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.actinium.perf.BackFaces;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererBackFacesMixin {
    @WrapMethod(method = "renderLevel")
    private void actinium$trackLevel(DeltaTracker deltaTracker, boolean blockOutline, Camera camera, GameRenderer gameRenderer,
                                     LightTexture lightTexture, Matrix4f frustumMatrix, Matrix4f projection, Operation<Void> original) {
        BackFaces.enterLevel();
        try {
            original.call(deltaTracker, blockOutline, camera, gameRenderer, lightTexture, frustumMatrix, projection);
        } finally {
            BackFaces.leaveLevel();
        }
    }
}
