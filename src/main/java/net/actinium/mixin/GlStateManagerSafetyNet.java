package net.actinium.mixin;

import com.mojang.blaze3d.platform.GlStateManager;
import net.actinium.interop.bridge.GLContextBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GlStateManager.class)
public class GlStateManagerSafetyNet {
    private static final Logger ACTINIUM$LOGGER = LoggerFactory.getLogger("Actinium/GL");

    private static boolean actinium$reported;

    private static boolean actinium$noContext(String what) {
        if (GLContextBridge.isActive()) {
            return false;
        }
        if (!actinium$reported) {
            actinium$reported = true;
            ACTINIUM$LOGGER.warn("A mod called GlStateManager.{} with no OpenGL context. Under a "
                    + "Vulkan renderer these calls have nowhere to go, so they are ignored rather "
                    + "than allowed to throw. Whatever the mod expected to draw this way will be "
                    + "missing. Turn on compat.glContextBridge to give them a real context.", what);
        }
        return true;
    }

    @Inject(method = "_stencilFunc", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$stencilFunc(int func, int ref, int mask, CallbackInfo ci) {
        if (actinium$noContext("_stencilFunc")) {
            ci.cancel();
        }
    }

    @Inject(method = "_stencilMask", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$stencilMask(int mask, CallbackInfo ci) {
        if (actinium$noContext("_stencilMask")) {
            ci.cancel();
        }
    }

    @Inject(method = "_stencilOp", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$stencilOp(int fail, int zfail, int zpass, CallbackInfo ci) {
        if (actinium$noContext("_stencilOp")) {
            ci.cancel();
        }
    }

    @Inject(method = "_clearStencil", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$clearStencil(int value, CallbackInfo ci) {
        if (actinium$noContext("_clearStencil")) {
            ci.cancel();
        }
    }

    @Inject(method = "_getString", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$getString(int name, CallbackInfoReturnable<String> cir) {
        if (actinium$noContext("_getString")) {
            cir.setReturnValue("Vulkan (no OpenGL context)");
        }
    }

    @Inject(method = "_genTextures", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$genTextures(int[] names, CallbackInfo ci) {
        if (actinium$noContext("_genTextures")) {
            ci.cancel();
        }
    }

    @Inject(method = "_deleteTextures", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$deleteTextures(int[] names, CallbackInfo ci) {
        if (actinium$noContext("_deleteTextures")) {
            ci.cancel();
        }
    }

    @Inject(method = "glActiveTexture", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$activeTexture(int unit, CallbackInfo ci) {
        if (actinium$noContext("glActiveTexture")) {
            ci.cancel();
        }
    }

    @Inject(method = "_getActiveTexture", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$getActiveTexture(CallbackInfoReturnable<Integer> cir) {
        if (actinium$noContext("_getActiveTexture")) {
            cir.setReturnValue(0x84C0);
        }
    }

    @Inject(method = "getBoundFramebuffer", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$boundFramebuffer(CallbackInfoReturnable<Integer> cir) {
        if (actinium$noContext("getBoundFramebuffer")) {
            cir.setReturnValue(0);
        }
    }

    @Inject(method = "_glBlitFrameBuffer", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1,
                                                 int dstX0, int dstY0, int dstX1, int dstY1,
                                                 int mask, int filter, CallbackInfo ci) {
        if (actinium$noContext("_glBlitFrameBuffer")) {
            ci.cancel();
        }
    }

    @Inject(method = "_glDrawPixels", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$drawPixels(int width, int height, int format, int type,
                                            long pixels, CallbackInfo ci) {
        if (actinium$noContext("_glDrawPixels")) {
            ci.cancel();
        }
    }

    @Inject(method = "_readPixels(IIIIIILjava/nio/ByteBuffer;)V", at = @At("HEAD"),
            cancellable = true, remap = false)
    private static void actinium$readPixels(int x, int y, int width, int height, int format,
                                            int type, java.nio.ByteBuffer pixels,
                                            CallbackInfo ci) {
        if (actinium$noContext("_readPixels")) {
            ci.cancel();
        }
    }

    @Inject(method = "_readPixels(IIIIIIJ)V", at = @At("HEAD"), cancellable = true, remap = false)
    private static void actinium$readPixelsPointer(int x, int y, int width, int height,
                                                   int format, int type, long pixels,
                                                   CallbackInfo ci) {
        if (actinium$noContext("_readPixels")) {
            ci.cancel();
        }
    }
}
