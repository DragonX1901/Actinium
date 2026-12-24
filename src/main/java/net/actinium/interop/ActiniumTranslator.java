package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkViewport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;

public final class ActiniumTranslator {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Translator");

    private static final int GL_DEPTH_BUFFER_BIT = 0x100;
    private static final int GL_STENCIL_BUFFER_BIT = 0x400;
    private static final int GL_COLOR_BUFFER_BIT = 0x4000;

    private static final ActiniumTranslator INSTANCE = new ActiniumTranslator();

    public static ActiniumTranslator get() {
        return INSTANCE;
    }

    private final Map<ActiniumGLState.PipelineKey, Long> pipelineCache = new HashMap<>();

    private VkCommandBuffer currentCommandBuffer;
    private long currentRenderPass;
    private int currentSubpass;

    private int lastFrameIndex = -1;

    private int activeFramebuffer = -1;
    private boolean passOpen;
    private boolean reportedFirstDraw;
    private int swapchainDraws;
    private int offscreenDraws;

    private static final boolean FRAME_STATS = Boolean.getBoolean("actinium.frameStats");

    private int markedProgram = -1;
    private String markedTarget = "";

    private static final boolean IGNORE_FRAMEBUFFERS =Boolean.getBoolean("actinium.ignoreFramebuffers");

    private int frameCounter;
    private int drawsToScreen;
    private int drawsToTarget;
    private long statsSetsAllocated;
    private long statsSetsReused;

    private int drawsThisFrame;
    private int pipelineBindsThisFrame;
    private int cacheMissesThisFrame;

    private VkCommandBuffer boundCommandBuffer;
    private long boundPipeline;
    private long boundLayout;
    private long boundSet;
    private int boundDynamicOffset = -1;
    private final long[] boundVertexBuffers = new long[ActiniumGLState.MAX_VERTEX_ATTRIBS];
    private int boundVertexBufferCount = -1;
    private final long[] vertexBufferScratch = new long[ActiniumGLState.MAX_VERTEX_ATTRIBS];
    private final ActiniumGLState.VertexAttrib[] bindingScratch = new ActiniumGLState.VertexAttrib[ActiniumGLState.MAX_VERTEX_ATTRIBS];
    private final int[] boundViewport = new int[5];
    private final int[] boundScissor = new int[4];
    private boolean dynamicStateValid;
    private float boundLineWidth = Float.NaN;
    private final float[] boundDepthRange = new float[2];
    private final float[] boundBlendColour = new float[4];
    private boolean blendColourBound;
    private float boundOffsetFactor = Float.NaN;
    private float boundOffsetUnits = Float.NaN;
    private int boundStencil = -1;

    private ActiniumTranslator() {
    }

    private void invalidateBindings() {
        boundCommandBuffer = null;
        boundPipeline = VK_NULL_HANDLE;
        boundLayout = VK_NULL_HANDLE;
        boundSet = VK_NULL_HANDLE;
        boundDynamicOffset = -1;
        boundVertexBufferCount = -1;
        constantInputsBound = false;
        dynamicStateValid = false;
        boundLineWidth = Float.NaN;
        blendColourBound = false;
        boundOffsetFactor = Float.NaN;
        boundOffsetUnits = Float.NaN;
        boundStencil = -1;
    }

    private void trackBindings(VkCommandBuffer cmd) {
        VulkanBackend backend = VulkanBackend.get();
        if (cmd != boundCommandBuffer || backend == null || !backend.ownsRenderPasses()) {
            invalidateBindings();
            boundCommandBuffer = cmd;
        }
    }

    public void beginFrame(VkCommandBuffer cmd) {
        beginFrame(cmd, VK_NULL_HANDLE, 0);
        this.passOpen = false;
        this.activeFramebuffer = -1;
    }

    public void beginFrame(VkCommandBuffer cmd, long renderPass, int subpass) {
        DeferredDestroy.beginFrame(VulkanBackend.require());
        DescriptorAllocator.beginFrame(VulkanBackend.require());
        UniformRing.beginFrame(VulkanBackend.require());
        invalidateBindings();
        this.currentCommandBuffer = cmd;
        this.currentRenderPass = renderPass;
        this.currentSubpass = subpass;
        this.lastFrameIndex = VulkanBackend.require().currentFrameIndex();
        this.passOpen = true;
        this.activeFramebuffer = 0;
        this.drawsThisFrame = 0;
        this.pipelineBindsThisFrame = 0;
        this.cacheMissesThisFrame = 0;
    }

    public void endFrame() {
        endActivePass();
        if (RenderTargetDump.due()) {
            VulkanBackend backend = VulkanBackend.get();
            VkCommandBuffer cmd = resolveCommandBuffer();
            if (backend != null && cmd != null) {
                RenderTargetDump.dump(backend, cmd, ActiniumGLState.get().allTextures());
            }
        }
        if (FRAME_STATS && ++frameCounter % 60 == 0) {
            long allocated = DescriptorAllocator.setsAllocated();
            long reused = DescriptorAllocator.setsReused();
            LOGGER.info("frame {}: {} draw(s) to the screen, {} to render targets, {} pipeline(s) cached, "
                            + "{} pipeline bind(s), descriptor sets {} written / {} reused",
                    frameCounter, drawsToScreen, drawsToTarget, pipelineCache.size(),
                    pipelineBindsThisFrame, allocated - statsSetsAllocated, reused - statsSetsReused);
            statsSetsAllocated = allocated;
            statsSetsReused = reused;
            drawsToScreen = 0;
            drawsToTarget = 0;
        }
        if (drawsThisFrame > 0) {
            LOGGER.debug("Frame: {} draws, {} to the swapchain, {} to framebuffer objects",
                    drawsThisFrame, swapchainDraws, offscreenDraws);
        }
        swapchainDraws = 0;
        offscreenDraws = 0;
        if (cacheMissesThisFrame > 0) {
            LOGGER.warn("{} pipeline cache miss(es) this frame — expect a hitch. "
                    + "{} draws, {} pipeline binds.", cacheMissesThisFrame, drawsThisFrame, pipelineBindsThisFrame);
        }
        this.currentCommandBuffer = null;
    }

    public int drawsThisFrame() {
        return drawsThisFrame;
    }

    public void shutdown() {
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null) {
            pipelineCache.clear();
            return;
        }
        vkDeviceWaitIdle(backend.device());
        invalidateBindings();
        for (long pipeline : pipelineCache.values()) {
            vkDestroyPipeline(backend.device(), pipeline, null);
        }
        pipelineCache.clear();
        currentCommandBuffer = null;
        currentRenderPass = VK_NULL_HANDLE;
        lastFrameIndex = -1;

        IndexExpander.destroy(backend);
        InternalDraws.destroy(backend);
        ConditionalRender.destroy(backend);
        TransformFeedback.destroy(backend);
        FramebufferCache.destroy(backend);
        DepthResolver.destroy(backend);
        TextureUploader.release(resolved);
        ActiniumGLState.get().destroyObjects(backend);
        DeferredDestroy.drain(backend);
        DescriptorAllocator.destroy(backend);
        UniformRing.destroy(backend);
        QuadIndexBuffer.destroy(backend);
        SamplerCache.destroy(backend);
        TypedTextures.destroy(backend);
        TransferQueue.destroy(backend);
        GpuQueries.destroy(backend);
        PipelineBuilder.destroy(backend);
    }

    public void bindFramebuffer(int name) {
        if (passOpen && name != activeFramebuffer) {
            endActivePass();
        }
    }

    public void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        ActiniumGLState state = ActiniumGLState.get();
        ActiniumGLState.GLFramebuffer source = state.framebuffer(state.boundReadFramebuffer());
        ActiniumGLState.GLFramebuffer destination = state.framebuffer(state.boundDrawFramebuffer());
        ensureFrame();
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null || !backend.ownsRenderPasses() || source != null && source == destination) {
            return;
        }
        if (source == null && destination == null) {
            return;
        }
        endActivePass();
        if (source == null) {
            for (ActiniumGLState.GLTexture texture : FramebufferCache.colours(destination)) {
                if ((mask & GL_COLOR_BUFFER_BIT) != 0 && texture != null) {
                    blitFromScreen(backend, texture, 0, new int[]{srcX0, srcY0, srcX1, srcY1}, new int[]{dstX0, dstY0, dstX1, dstY1}, filter == 0x2601);
                }
            }
            return;
        }
        if (destination == null) {
            blitToScreen(backend, source, new int[]{srcX0, srcY0, srcX1, srcY1}, new int[]{dstX0, dstY0, dstX1, dstY1}, mask, filter);
            return;
        }
        VkCommandBuffer cmd = resolveCommandBuffer();
        if (cmd != null) {
            if (copiesLogged.size() < 24 && copiesLogged.add("blit" + (source != null ? source.name : -1) + ">" + (destination != null ? destination.name : -1) + ":" + mask)) {
                LOGGER.info("Blit {} -> {} mask {} {}x{}", source != null ? source.name : -1, destination != null ? destination.name : -1, mask, srcX1 - srcX0, srcY1 - srcY0);
            }
            FramebufferCache.blit(cmd, source, destination, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
        }
    }

    private final ActiniumGLState.GLTexture resolved = new ActiniumGLState.GLTexture(-6);

    private void blitFromScreen(VulkanBackend backend, ActiniumGLState.GLTexture texture, int level, int[] from, int[] to, boolean linear) {
        int[] screen = backend.screenSize();
        for (int i = 0; i < 4; i++) {
            from[i] = Math.clamp(from[i], 0, screen[i % 2]);
            to[i] = Math.clamp(to[i], 0, Math.max(1, (i % 2 == 0 ? texture.width : texture.height) >> level));
        }
        VkCommandBuffer cmd = resolveCommandBuffer();
        if (cmd == null || from[0] == from[2] || from[1] == from[3] || to[0] == to[2] || to[1] == to[3]) {
            return;
        }
        if (texture.samples > 1 || texture.volume) {
            ActiniumGLState.GLTexture single = FramebufferCache.scratch(backend, texture);
            blitFromScreen(backend, single, 0, from, to, linear);
            int x = Math.min(to[0], to[2]);
            int y = Math.min(to[1], to[3]);
            int width = Math.abs(to[2] - to[0]);
            int height = Math.abs(to[3] - to[1]);
            if (texture.samples > 1) {
                texture.markUsed();
                InternalDraws.spread(cmd, single, texture, x, y, x, y, width, height, org.lwjgl.vulkan.VK10.VK_IMAGE_ASPECT_COLOR_BIT);
            } else {
                FramebufferCache.copyImage(cmd, single, 0, texture, level, x, y, x, y, width, height);
            }
            return;
        }
        texture.markUsed();
        FramebufferCache.transition(cmd, texture, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        backend.blitFromScreen(texture.vkImage, texture.currentLayout, texture.baseLevel + level, texture.baseLayer, from, to, linear);
        FramebufferCache.transition(cmd, texture, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    }

    public void copyScreen(ActiniumGLState.GLTexture destination, int level, int x, int y, int destinationX, int destinationY, int width, int height) {
        ensureFrame();
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null || !backend.ownsRenderPasses() || destination.vkImage == VK_NULL_HANDLE) {
            return;
        }
        endActivePass();
        if (level > 0) {
            TextureUploader.enableMipmaps(backend, destination);
        }
        if (!destination.borrowed && level >= destination.mipLevels) {
            return;
        }
        destination.definedLevels = Math.max(destination.definedLevels, level + 1);
        int[] screen = backend.screenSize();
        int left = Math.max(0, Math.max(-x, -destinationX));
        int bottom = Math.max(0, Math.max(-y, -destinationY));
        int right = Math.min(width, Math.min(screen[0] - x, Math.max(1, destination.width >> level) - destinationX));
        int top = Math.min(height, Math.min(screen[1] - y, Math.max(1, destination.height >> level) - destinationY));
        if (left < right && bottom < top) {
            blitFromScreen(backend, destination, level, new int[]{x + left, y + bottom, x + right, y + top},
                    new int[]{destinationX + left, destinationY + bottom, destinationX + right, destinationY + top}, false);
        }
    }

    VkCommandBuffer openPass() {
        return passOpen ? resolveCommandBuffer() : null;
    }

    VkCommandBuffer recording() {
        ensureFrame();
        return resolveCommandBuffer();
    }

    private void blitToScreen(VulkanBackend backend, ActiniumGLState.GLFramebuffer source, int[] from, int[] to, int mask, int filter) {
        ActiniumGLState.GLTexture texture = FramebufferCache.readSource(source, false);
        VkCommandBuffer cmd = resolveCommandBuffer();
        if ((mask & GL_COLOR_BUFFER_BIT) == 0 || texture == null || cmd == null) {
            return;
        }
        if (texture.samples > 1 || texture.volume) {
            TextureUploader.resolveTarget(backend, resolved, texture);
            if (texture.volume) {
                FramebufferCache.copyImage(cmd, texture, 0, resolved, 0, 0, 0, 0, 0, texture.width, texture.height);
            } else {
                FramebufferCache.resolve(cmd, texture, resolved);
            }
            texture = resolved;
        }
        for (int i = 0; i < 4; i++) {
            from[i] = Math.clamp(from[i], 0, i % 2 == 0 ? texture.width : texture.height);
        }
        texture.markUsed();
        FramebufferCache.transition(cmd, texture, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
        backend.blitToScreen(texture.vkImage, texture.currentLayout, texture.baseLevel, texture.baseLayer, from, to, filter == 0x2601);
        FramebufferCache.transition(cmd, texture, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    }

    private final java.util.Set<String> copiesLogged = new java.util.HashSet<>();

    public void copyImage(ActiniumGLState.GLTexture source, int sourceLevel, ActiniumGLState.GLTexture destination, int destinationLevel,
                          int sourceX, int sourceY, int destinationX, int destinationY, int width, int height) {
        ensureFrame();
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null || !backend.ownsRenderPasses()) {
            return;
        }
        endActivePass();
        if (destinationLevel > 0) {
            TextureUploader.enableMipmaps(backend, destination);
        }
        if (source != null && !source.borrowed && sourceLevel >= source.mipLevels
                || !destination.borrowed && destinationLevel >= destination.mipLevels) {
            return;
        }
        destination.definedLevels = Math.max(destination.definedLevels, destinationLevel + 1);
        VkCommandBuffer cmd = resolveCommandBuffer();
        if (cmd != null) {
            if (copiesLogged.size() < 24 && copiesLogged.add((source != null ? source.name : -1) + ">" + destination.name)) {
                LOGGER.info("Image copy {} -> {}: formats {} -> {}, {}x{}", source != null ? source.name : -1, destination.name,
                        source != null ? source.internalFormat : -1, destination.internalFormat, width, height);
            }
            FramebufferCache.copyImage(cmd, source, sourceLevel, destination, destinationLevel, sourceX, sourceY, destinationX, destinationY, width, height);
        }
    }

    boolean copyTexels(FramebufferCache.CopySide source, int sourceX, int sourceY, int sourceZ, FramebufferCache.CopySide destination,
                       int destinationX, int destinationY, int destinationZ, int width, int height, int depth) {
        ensureFrame();
        VulkanBackend backend = VulkanBackend.get();
        VkCommandBuffer cmd = interruptPass();
        if (cmd == null) {
            return true;
        }
        ActiniumGLState.GLTexture plain = destination.plain();
        if (plain != null && destination.level() > 0) {
            TextureUploader.enableMipmaps(backend, plain);
        }
        if (!FramebufferCache.copyTexels(cmd, source, sourceX, sourceY, sourceZ, destination, destinationX, destinationY, destinationZ, width, height, depth)) {
            return false;
        }
        if (plain != null) {
            plain.definedLevels = Math.max(plain.definedLevels, destination.level() + 1);
        }
        return true;
    }

    public void generateMipmaps(ActiniumGLState.GLTexture texture) {
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null || !backend.ownsRenderPasses()) {
            return;
        }
        ensureFrame();
        if (!texture.mipmapped) {
            endActivePass();
            TextureUploader.enableMipmaps(backend, texture);
        }
        endActivePass();
        VkCommandBuffer cmd = resolveCommandBuffer();
        if (cmd != null) {
            FramebufferCache.generateMipmaps(cmd, texture);
            texture.definedLevels = texture.mipLevels;
        }
    }

    VkCommandBuffer interruptPass() {
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null || !backend.ownsRenderPasses()) {
            return null;
        }
        endActivePass();
        return resolveCommandBuffer();
    }

    public void framebufferChanged(int name) {
        if (passOpen && name == activeFramebuffer) {
            endActivePass();
        }
    }

    private boolean ensurePass() {
        if (passOpen) {
            return true;
        }
        ensureFrame();
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null || !backend.ownsRenderPasses()) {
            return currentRenderPass != VK_NULL_HANDLE || resolveRenderPass() != VK_NULL_HANDLE;
        }

        int target = IGNORE_FRAMEBUFFERS ? 0 : ActiniumGLState.get().boundDrawFramebuffer();
        ActiniumGLState.GLFramebuffer framebuffer = target == 0
                ? null : ActiniumGLState.get().framebuffer(target);

        if (framebuffer != null) {
            VkCommandBuffer cmd = resolveCommandBuffer();
            if (cmd == null) {
                return false;
            }
            long pass = FramebufferCache.renderPassFor(backend, framebuffer);
            if (net.actinium.core.GpuPassTimer.enabled()) {
                ActiniumGLState.GLTexture reference = FramebufferCache.reference(framebuffer);
                markedTarget = reference == null ? "?" : reference.width + "x" + reference.height
                        + " c" + FramebufferCache.colours(framebuffer).size();
                markedProgram = -1;
                net.actinium.core.GpuPassTimer.mark(cmd, "fb " + target + " " + markedTarget + " begin");
            }
            if (pass != VK_NULL_HANDLE && FramebufferCache.begin(backend, cmd, framebuffer)) {
                invalidateBindings();
                currentRenderPass = pass;
                activeFramebuffer = target;
                passOpen = true;
                startScopes(cmd);
                return true;
            }
        }

        long pass = backend.beginDefaultPass();
        if (pass == VK_NULL_HANDLE) {
            return false;
        }
        markedTarget = "screen";
        markedProgram = -1;
        invalidateBindings();
        currentRenderPass = pass;
        activeFramebuffer = 0;
        passOpen = true;
        startScopes(resolveCommandBuffer());
        return true;
    }

    private void endActivePass() {
        if (!passOpen) {
            return;
        }
        VulkanBackend backend = VulkanBackend.get();
        passOpen = false;
        invalidateBindings();
        if (backend == null || !backend.ownsRenderPasses()) {
            return;
        }
        VkCommandBuffer recording = resolveCommandBuffer();
        TransformFeedback.passEnding(recording);
        GpuQueries.passEnding(recording);
        ConditionalRender.close(recording);
        if (activeFramebuffer > 0) {
            VkCommandBuffer cmd = resolveCommandBuffer();
            ActiniumGLState.GLFramebuffer framebuffer =
                    ActiniumGLState.get().framebuffer(activeFramebuffer);
            if (cmd != null && framebuffer != null) {
                vkCmdEndRenderPass(cmd);
                FramebufferCache.endedPass(cmd, framebuffer);
            }
        } else {
            backend.endDefaultPass();
        }
        TransformFeedback.passEnded(recording);
        activeFramebuffer = -1;
    }

    private static void startScopes(VkCommandBuffer cmd) {
        ConditionalRender.open(cmd);
        GpuQueries.passStarted(cmd);
    }

    public void paintDebugFrame() {
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null) {
            return;
        }
        if (passOpen && activeFramebuffer > 0) {
            endActivePass();
        }
        if (!passOpen) {
            long pass = backend.beginDefaultPass();
            if (pass == VK_NULL_HANDLE) {
                return;
            }
            invalidateBindings();
            currentRenderPass = pass;
            activeFramebuffer = 0;
            passOpen = true;
        }
        clear(0x4000, 1.0f, 0.0f, 0.0f, 1.0f);
    }

    public void clear(int mask, float red, float green, float blue, float alpha) {
        ActiniumGLState state = ActiniumGLState.get();
        int[] colour = (mask & GL_COLOR_BUFFER_BIT) == 0 ? null : new int[]{Float.floatToRawIntBits(red),
                Float.floatToRawIntBits(green), Float.floatToRawIntBits(blue), Float.floatToRawIntBits(alpha)};
        clear(colour, -1, (mask & GL_DEPTH_BUFFER_BIT) != 0, state.clearDepth(), (mask & GL_STENCIL_BUFFER_BIT) != 0, state.clearStencil());
    }

    public void clearColourBuffer(int buffer, int[] bits) {
        clear(bits, buffer, false, 0.0f, false, 0);
    }

    public void clearDepthStencil(boolean depth, float depthValue, boolean stencil, int stencilValue) {
        clear(null, -1, depth, depthValue, stencil, stencilValue);
    }

    private void clear(int[] colour, int only, boolean depth, float depthValue, boolean stencil, int stencilValue) {
        ActiniumGLState state = ActiniumGLState.get();
        if (ConditionalRender.discards() || state.rasterizerDiscard()) {
            return;
        }
        VkCommandBuffer cmd = requireCommandBuffer("glClear");
        if (cmd == null || !ensurePass()) {
            return;
        }
        int[] viewport = state.viewportBox();
        ActiniumGLState.GLFramebuffer target = activeFramebuffer > 0 ? state.framebuffer(activeFramebuffer) : null;
        ActiniumGLState.GLTexture reference = target != null ? FramebufferCache.reference(target) : null;
        ActiniumGLState.GLTexture depthTexture = target != null ? FramebufferCache.depthTexture(target) : null;
        if (reference == null && (viewport[2] <= 0 || viewport[3] <= 0)) {
            return;
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            int colours = target != null ? FramebufferCache.colours(target).size() : 1;
            org.lwjgl.vulkan.VkClearAttachment.Buffer attachments = org.lwjgl.vulkan.VkClearAttachment.calloc(colours + 1, stack);
            int count = 0;
            List<Integer> masked = new ArrayList<>();
            for (int c = 0; colour != null && c < colours; c++) {
                int mask = state.colourMask(c);
                if (mask == 0 || only >= 0 && c != only) {
                    continue;
                }
                if (mask != 0xF) {
                    masked.add(c);
                    continue;
                }
                attachments.get(count).aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).colorAttachment(c)
                        .clearValue().color().int32(stack.ints(colour));
                count++;
            }
            int aspect = depth && state.depthWriteEnabled() && depthTexture != null ? VK_IMAGE_ASPECT_DEPTH_BIT : 0;
            int stencilMask = stencil && depthTexture != null && TextureUploader.hasStencil(depthTexture.internalFormat)
                    ? state.stencilFront().writeMask & 0xFF : 0;
            if (stencilMask == 0xFF) {
                aspect |= VK_IMAGE_ASPECT_STENCIL_BIT;
            }
            if (aspect != 0) {
                attachments.get(count).aspectMask(aspect).clearValue().depthStencil().set(depthValue, stencilValue);
                count++;
            }
            boolean partialStencil = stencilMask != 0 && stencilMask != 0xFF;
            if (count == 0 && masked.isEmpty() && !partialStencil) {
                return;
            }
            attachments.limit(count);

            int left = reference != null ? 0 : Math.max(0, viewport[0]);
            int top = reference != null ? 0 : Math.max(0, viewport[1]);
            int right = reference != null ? reference.width : viewport[0] + viewport[2];
            int bottom = reference != null ? reference.height : viewport[1] + viewport[3];
            if (state.scissorEnabled()) {
                int[] scissor = state.scissorBox();
                int y = reference != null ? scissor[1] : viewport[1] + viewport[3] - scissor[1] - scissor[3];
                left = Math.max(left, scissor[0]);
                top = Math.max(top, y);
                right = Math.min(right, scissor[0] + scissor[2]);
                bottom = Math.min(bottom, y + scissor[3]);
            }
            if (left >= right || top >= bottom) {
                return;
            }
            org.lwjgl.vulkan.VkClearRect.Buffer rect = org.lwjgl.vulkan.VkClearRect.calloc(1, stack)
                    .baseArrayLayer(0)
                    .layerCount(target != null ? FramebufferCache.layers(target) : 1);
            rect.rect().offset().set(left, top);
            rect.rect().extent().set(right - left, bottom - top);
            if (count > 0) {
                vkCmdClearAttachments(cmd, attachments, rect);
            }
            if (masked.isEmpty() && !partialStencil) {
                return;
            }
            if (TransformFeedback.recording()) {
                endActivePass();
                if (!ensurePass()) {
                    return;
                }
            }
            GpuQueries.passEnding(cmd);
            int layers = rect.layerCount();
            for (int c : masked) {
                int format = target != null ? FramebufferCache.colours(target).get(c).internalFormat : VulkanBackend.require().screenFormat();
                InternalDraws.clearColour(cmd, currentRenderPass, c, format, state.colourMask(c), colour, rect.rect(), layers);
            }
            if (partialStencil) {
                InternalDraws.clearStencil(cmd, currentRenderPass, stencilValue, stencilMask, rect.rect(), layers);
            }
            GpuQueries.passStarted(cmd);
            invalidateBindings();
        }
    }

    public void flushForReadback() {
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null) {
            return;
        }
        if (backend.ownsRenderPasses() && passOpen) {
            endActivePass();
        }
        if (!net.actinium.ActiniumClient.flushMidFrame()) {
            vkDeviceWaitIdle(backend.device());
        }
        TransferQueue.advance();
        invalidateBindings();
    }

    public void invalidateProgram(int program) {
        invalidateBindings();
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null) {
            pipelineCache.keySet().removeIf(key -> key.program() == program);
            return;
        }
        boolean waited = false;
        var iterator = pipelineCache.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<ActiniumGLState.PipelineKey, Long> entry = iterator.next();
            if (entry.getKey().program() != program) {
                continue;
            }
            if (!waited) {
                vkDeviceWaitIdle(backend.device());
                waited = true;
            }
            vkDestroyPipeline(backend.device(), entry.getValue(), null);
            iterator.remove();
        }
    }

    public void drawArrays(int mode, int first, int count) {
        drawArrays(mode, first, count, 1, 0);
    }

    public void drawArrays(int mode, int first, int count, int instances, int baseInstance) {
        if (count <= 0 || instances <= 0 || ConditionalRender.discards()) {
            return;
        }
        VkCommandBuffer cmd = requireCommandBuffer("glDrawArrays");
        if (cmd == null) {
            return;
        }
        IndexExpander.Expanded loop = mode == GLConstants.GL_LINE_LOOP ? IndexExpander.loop(VulkanBackend.require(), count) : null;
        if (!prepareDraw(cmd, IndexExpander.topology(mode))) {
            return;
        }
        if (mode == GLConstants.GL_QUADS) {
            int quads = count / 4;
            vkCmdBindIndexBuffer(cmd, QuadIndexBuffer.forQuadCount(quads), 0, VK_INDEX_TYPE_UINT32);
            vkCmdDrawIndexed(cmd, quads * 6, instances, 0, first, baseInstance);
        } else if (loop != null) {
            loop.buffer().markUsed();
            vkCmdBindIndexBuffer(cmd, loop.buffer().vkBuffer, 0, VK_INDEX_TYPE_UINT32);
            vkCmdDrawIndexed(cmd, loop.count(), instances, 0, first, baseInstance);
        } else {
            vkCmdDraw(cmd, count, instances, first, baseInstance);
        }
        drawsThisFrame++;
    }

    private boolean prepareDraw(VkCommandBuffer cmd, int mode) {
        ActiniumGLState state = ActiniumGLState.get();
        if (!ShaderConverter.finish(state.program(state.boundProgram()))) {
            return false;
        }
        if (cmd == null || !ensurePass()) {
            return false;
        }
        trackBindings(cmd);
        if (!bindPipeline(cmd, mode)) {
            return false;
        }
        bindVertexInputs(cmd);
        applyDynamicState(cmd);
        TransformFeedback.beforeDraw(cmd);
        return true;
    }

    public void drawElements(int mode, int count, int type, long indicesOffset) {
        drawElements(mode, count, type, indicesOffset, 1, 0, 0);
    }

    public void drawElementsBaseVertex(int mode, int count, int type, long indicesOffset, int baseVertex) {
        drawElements(mode, count, type, indicesOffset, 1, baseVertex, 0);
    }

    public void drawElementsInstanced(int mode, int count, int type, long indicesOffset, int instanceCount) {
        drawElements(mode, count, type, indicesOffset, instanceCount, 0, 0);
    }

    public void drawElements(int mode, int count, int type, long indicesOffset, int instances, int baseVertex, int baseInstance) {
        if (count <= 0 || instances <= 0 || ConditionalRender.discards()) {
            return;
        }
        VkCommandBuffer cmd = requireCommandBuffer("glDrawElements");
        if (cmd == null) {
            return;
        }
        ActiniumGLState state = ActiniumGLState.get();
        if (IndexExpander.needed(state, mode, type)) {
            ActiniumGLState.GLBuffer source = state.buffer(state.boundElementArrayBuffer());
            IndexExpander.Expanded expanded = source == null || source.vkBuffer == VK_NULL_HANDLE ? null
                    : IndexExpander.expand(VulkanBackend.require(), source, mode, type, indicesOffset, count);
            cmd = requireCommandBuffer("glDrawElements");
            if (expanded == null || !prepareDraw(cmd, IndexExpander.topology(mode))) {
                return;
            }
            expanded.buffer().markUsed();
            vkCmdBindIndexBuffer(cmd, expanded.buffer().vkBuffer, 0, VK_INDEX_TYPE_UINT32);
            vkCmdDrawIndexed(cmd, expanded.count(), instances, 0, baseVertex, baseInstance);
            drawsThisFrame++;
            return;
        }
        int indexSize = prepareIndexed(cmd, mode, type);
        if (indexSize <= 0) {
            return;
        }
        vkCmdDrawIndexed(cmd, count, instances, (int) (indicesOffset / indexSize), baseVertex, baseInstance);
        drawsThisFrame++;
    }

    public void drawIndirect(int mode, int type, ActiniumGLState.GLBuffer commands, long offset, int drawCount, int stride) {
        boolean indexed = type != 0;
        if (ConditionalRender.discards()) {
            return;
        }
        if (indexed ? IndexExpander.needed(ActiniumGLState.get(), mode, type) : IndexExpander.needed(mode, type)) {
            drawCommands(mode, type, commands, offset, drawCount, stride);
            return;
        }
        VkCommandBuffer cmd = requireCommandBuffer("glDrawIndirect");
        if (drawCount <= 0 || cmd == null) {
            return;
        }
        if (indexed ? prepareIndexed(cmd, mode, type) <= 0 : !prepareDraw(cmd, mode)) {
            return;
        }
        commands.markUsed();
        int size = indexed ? 20 : 16;
        if (indexed) {
            vkCmdDrawIndexedIndirect(cmd, commands.vkBuffer, offset, drawCount, stride == 0 ? size : stride);
        } else {
            vkCmdDrawIndirect(cmd, commands.vkBuffer, offset, drawCount, stride == 0 ? size : stride);
        }
        drawsThisFrame++;
    }

    private void drawCommands(int mode, int type, ActiniumGLState.GLBuffer commands, long offset, int drawCount, int stride) {
        boolean indexed = type != 0;
        int size = indexed ? 20 : 16;
        int step = stride == 0 ? size : stride;
        if (drawCount <= 0) {
            return;
        }
        java.nio.ByteBuffer raw = org.lwjgl.system.MemoryUtil.memAlloc(step * (drawCount - 1) + size);
        try {
            if (!BufferUploader.readBack(VulkanBackend.require(), commands, offset, raw)) {
                return;
            }
            int indexSize = type == GLConstants.GL_UNSIGNED_BYTE ? 1 : type == GLConstants.GL_UNSIGNED_SHORT ? 2 : 4;
            for (int i = 0; i < drawCount; i++) {
                int at = i * step;
                int count = raw.getInt(at);
                int instances = raw.getInt(at + 4);
                int first = raw.getInt(at + 8);
                if (indexed) {
                    drawElements(mode, count, type, (first & 0xFFFFFFFFL) * indexSize, instances, raw.getInt(at + 12), raw.getInt(at + 16));
                } else {
                    drawArrays(mode, first, count, instances, raw.getInt(at + 12));
                }
            }
        } finally {
            org.lwjgl.system.MemoryUtil.memFree(raw);
        }
    }

    void drawByteCount(int mode, int instances, long counterBuffer, long counterOffset, int stride) {
        VkCommandBuffer cmd = ConditionalRender.discards() ? null : requireCommandBuffer("glDrawTransformFeedback");
        if (cmd != null && prepareDraw(cmd, mode)) {
            org.lwjgl.vulkan.EXTTransformFeedback.vkCmdDrawIndirectByteCountEXT(cmd, instances, 0, counterBuffer, counterOffset, 0, stride);
            drawsThisFrame++;
        }
    }

    public void dispatchCompute(int groupsX, int groupsY, int groupsZ) {
        if (groupsX <= 0 || groupsY <= 0 || groupsZ <= 0) {
            return;
        }
        dispatch(groupsX, groupsY, groupsZ, VK_NULL_HANDLE, 0L);
    }

    public void dispatchComputeIndirect(ActiniumGLState.GLBuffer buffer, long offset) {
        ensureFrame();
        buffer.markUsed();
        dispatch(0, 0, 0, buffer.vkBuffer, offset);
    }

    private void dispatch(int groupsX, int groupsY, int groupsZ, long indirectBuffer, long indirectOffset) {
        ActiniumGLState state = ActiniumGLState.get();
        ActiniumGLState.GLProgram program = state.program(state.boundProgram());
        VulkanBackend backend = VulkanBackend.get();
        if (program == null || !program.compute || program.vertexModule == VK_NULL_HANDLE || backend == null
                || ConditionalRender.discards()) {
            return;
        }
        boolean indirect = indirectBuffer != VK_NULL_HANDLE;
        endActivePass();
        VkCommandBuffer cmd = requireCommandBuffer("glDispatchCompute");
        if (cmd == null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (program.computePipeline == VK_NULL_HANDLE) {
                org.lwjgl.vulkan.VkComputePipelineCreateInfo.Buffer info = org.lwjgl.vulkan.VkComputePipelineCreateInfo.calloc(1, stack);
                info.get(0).sType$Default().layout(program.pipelineLayout).basePipelineIndex(-1);
                info.get(0).stage().sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT).module(program.vertexModule).pName(stack.UTF8("main"));
                java.nio.LongBuffer pPipeline = stack.mallocLong(1);
                if (vkCreateComputePipelines(backend.device(), PipelineBuilder.pipelineCache(backend), info, null, pPipeline) != VK_SUCCESS) {
                    LOGGER.warn("Could not build a compute pipeline for program {}", program.name);
                    return;
                }
                program.computePipeline = pPipeline.get(0);
            }
            ShaderConverter.refreshBuiltins(program);
            long set = DescriptorAllocator.setFor(state);
            org.lwjgl.vulkan.VkMemoryBarrier.Buffer before = org.lwjgl.vulkan.VkMemoryBarrier.calloc(1, stack).sType$Default()
                    .srcAccessMask(VK_ACCESS_MEMORY_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT | (indirect ? VK_ACCESS_INDIRECT_COMMAND_READ_BIT : 0));
            int beforeStages = VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | (indirect ? VK_PIPELINE_STAGE_DRAW_INDIRECT_BIT : 0);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, beforeStages, 0, before, null, null);
            if (net.actinium.core.GpuPassTimer.enabled()) {
                String groups = indirect ? "indirect" : groupsX + "x" + groupsY + "x" + groupsZ;
                net.actinium.core.GpuPassTimer.mark(cmd, "compute prog " + program.name + " " + groups);
            }
            markedProgram = -1;
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, program.computePipeline);
            if (set != VK_NULL_HANDLE) {
                int dynamicOffset = program.uniformStaging != null ? program.dynamicOffset : -1;
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, program.pipelineLayout, 0, stack.longs(set),
                        dynamicOffset >= 0 ? stack.ints(dynamicOffset) : null);
            }
            ConditionalRender.open(cmd);
            if (indirect) {
                vkCmdDispatchIndirect(cmd, indirectBuffer, indirectOffset);
            } else {
                vkCmdDispatch(cmd, groupsX, groupsY, groupsZ);
            }
            ConditionalRender.close(cmd);
            org.lwjgl.vulkan.VkMemoryBarrier.Buffer after = org.lwjgl.vulkan.VkMemoryBarrier.calloc(1, stack).sType$Default()
                    .srcAccessMask(VK_ACCESS_SHADER_WRITE_BIT).dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, after, null, null);
        }
        invalidateBindings();
    }

    public void copyBuffer(ActiniumGLState.GLBuffer from, ActiniumGLState.GLBuffer to, long sourceOffset, long destinationOffset, long size) {
        long source = from.vkBuffer;
        long destination = to.vkBuffer;
        if (source == VK_NULL_HANDLE || destination == VK_NULL_HANDLE || size <= 0) {
            return;
        }
        endActivePass();
        VkCommandBuffer cmd = requireCommandBuffer("glCopyBufferSubData");
        if (cmd == null) {
            return;
        }
        from.markUsed();
        to.markUsed();
        to.stagedEpoch = TransferQueue.epoch();
        to.blank = false;
        to.revision++;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            org.lwjgl.vulkan.VkMemoryBarrier.Buffer before = org.lwjgl.vulkan.VkMemoryBarrier.calloc(1, stack).sType$Default()
                    .srcAccessMask(VK_ACCESS_MEMORY_WRITE_BIT).dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT | VK_ACCESS_TRANSFER_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, before, null, null);
            org.lwjgl.vulkan.VkBufferCopy.Buffer region = org.lwjgl.vulkan.VkBufferCopy.calloc(1, stack)
                    .srcOffset(sourceOffset).dstOffset(destinationOffset).size(size);
            vkCmdCopyBuffer(cmd, source, destination, region);
            org.lwjgl.vulkan.VkMemoryBarrier.Buffer after = org.lwjgl.vulkan.VkMemoryBarrier.calloc(1, stack).sType$Default()
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, after, null, null);
        }
    }

    private int prepareIndexed(VkCommandBuffer cmd, int mode, int type) {
        ActiniumGLState state = ActiniumGLState.get();
        ActiniumGLState.GLBuffer ebo = state.buffer(state.boundElementArrayBuffer());
        if (ebo == null || ebo.vkBuffer == VK_NULL_HANDLE) {
            LOGGER.warn("glDrawElements with no element array buffer bound; skipping draw");
            return -1;
        }
        int vkIndexType = indexType(type);
        if (vkIndexType < 0) {
            reportBadIndexType(type);
            return -1;
        }
        int indexSize = vkIndexType == VK_INDEX_TYPE_UINT16 ? 2 : 4;
        if (!prepareDraw(cmd, mode)) {
            return -1;
        }
        ebo.markUsed();
        vkCmdBindIndexBuffer(cmd, ebo.vkBuffer, 0, vkIndexType);
        return indexSize;
    }

    public void multiDrawElementsBaseVertex(int mode, long counts, int type, long offsets, int drawCount, long baseVertices) {
        if (drawCount <= 0 || ConditionalRender.discards()) {
            return;
        }
        boolean expand = IndexExpander.needed(ActiniumGLState.get(), mode, type);
        VkCommandBuffer cmd = expand ? null : requireCommandBuffer("glMultiDrawElementsBaseVertex");
        int indexSize = expand ? 0 : cmd == null ? -1 : prepareIndexed(cmd, mode, type);
        if (indexSize < 0) {
            return;
        }
        for (int i = 0; i < drawCount; i++) {
            int count = org.lwjgl.system.MemoryUtil.memGetInt(counts + 4L * i);
            if (count <= 0) {
                continue;
            }
            long offset = org.lwjgl.system.MemoryUtil.memGetAddress(offsets + (long) org.lwjgl.system.Pointer.POINTER_SIZE * i);
            int baseVertex = baseVertices == 0L ? 0 : org.lwjgl.system.MemoryUtil.memGetInt(baseVertices + 4L * i);
            if (expand) {
                drawElements(mode, count, type, offset, 1, baseVertex, 0);
                continue;
            }
            vkCmdDrawIndexed(cmd, count, 1, (int) (offset / indexSize), baseVertex, 0);
            drawsThisFrame++;
        }
    }

    private boolean bindPipeline(VkCommandBuffer cmd, int glTopology) {
        ActiniumGLState state = ActiniumGLState.get();
        ActiniumGLState.PipelineKey key = state.pipelineKey(glTopology);

        Long pipeline = pipelineCache.get(key);
        if (pipeline == null) {
            cacheMissesThisFrame++;
            long renderPass = resolveRenderPass();
            if (renderPass == VK_NULL_HANDLE) {
                LOGGER.warn("Draw with no render pass bound; skipped");
                return false;
            }
            pipeline = PipelineBuilder.build(VulkanBackend.require(), key, renderPass, currentSubpass);
            pipelineCache.put(key, pipeline);
        }
        if (pipeline != boundPipeline) {
            if (net.actinium.core.GpuPassTimer.enabled() && key.program() != markedProgram) {
                markedProgram = key.program();
                net.actinium.core.GpuPassTimer.mark(cmd, "fb " + activeFramebuffer + " " + markedTarget + " prog " + markedProgram);
            }
            if (TransformFeedback.recording()) {
                endActivePass();
                if (!ensurePass()) {
                    return false;
                }
                trackBindings(cmd);
            }
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
            boundPipeline = pipeline;
            pipelineBindsThisFrame++;
        }
        if (activeFramebuffer > 0) {
            drawsToTarget++;
        } else {
            drawsToScreen++;
        }
        if (activeFramebuffer > 0) {
            offscreenDraws++;
        } else {
            swapchainDraws++;
        }

        if (!reportedFirstDraw) {
            reportedFirstDraw = true;
            int[] vp = state.viewportBox();
            int[] sc = state.scissorBox();
            ActiniumGLState.GLProgram first = state.program(state.boundProgram());
            LOGGER.debug("First draw: viewport {}x{} at {},{}; scissor {} {}x{}; program {} with {} uniform byte(s), {} sampler(s)",
                    vp[2], vp[3], vp[0], vp[1], state.scissorEnabled(), sc[2], sc[3],
                    state.boundProgram(),
                    first == null || first.uniformStaging == null ? 0 : first.uniformStaging.capacity(),
                    first == null ? 0 : first.samplerBindings.size());
            if (first != null && first.uniformStaging != null) {
                StringBuilder values = new StringBuilder();
                for (int i = 0; i < Math.min(20, first.uniformStaging.capacity() / 4); i++) {
                    values.append(String.format("%.2f ", first.uniformStaging.getFloat(i * 4)));
                }
                LOGGER.debug("First draw uniforms: {}", values);
                LOGGER.debug("First draw uniform names: {}", first.uniformOffsets);
            }
        }

        ActiniumGLState.GLProgram bound = state.program(state.boundProgram());
        if (bound != null) {
            ShaderConverter.refreshBuiltins(bound);
        }

        long descriptorSet = DescriptorAllocator.setFor(state);
        int dynamicOffset = bound != null && bound.uniformStaging != null ? bound.dynamicOffset : -1;
        if (descriptorSet != VK_NULL_HANDLE && bound != null
                && (descriptorSet != boundSet || bound.pipelineLayout != boundLayout || dynamicOffset != boundDynamicOffset)) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS,
                        bound.pipelineLayout, 0, stack.longs(descriptorSet), dynamicOffset >= 0 ? stack.ints(dynamicOffset) : null);
            }
            boundSet = descriptorSet;
            boundDynamicOffset = dynamicOffset;
            boundLayout = bound.pipelineLayout;
        }
        return true;
    }

    private boolean constantInputsBound;
    private ActiniumGLState.GLBuffer constantInputs;

    private void bindConstantInputs(VkCommandBuffer cmd) {
        if (constantInputsBound) {
            return;
        }
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null) {
            return;
        }
        if (constantInputs == null) {
            constantInputs = new ActiniumGLState.GLBuffer(-3);
            java.nio.ByteBuffer data = org.lwjgl.system.MemoryUtil.memCalloc(32);
            data.putFloat(12, 1.0f).putInt(28, 1);
            try {
                BufferUploader.upload(backend, constantInputs, data, false);
            } finally {
                org.lwjgl.system.MemoryUtil.memFree(data);
            }
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBindVertexBuffers(cmd, PipelineBuilder.CONSTANT_BINDING, stack.longs(constantInputs.vkBuffer), stack.longs(0L));
        }
        constantInputsBound = true;
    }

    private void bindVertexInputs(VkCommandBuffer cmd) {
        bindConstantInputs(cmd);
        ActiniumGLState state = ActiniumGLState.get();
        ActiniumGLState.GLVertexArray vao = state.vertexArray(state.boundVertexArray());
        if (vao == null) {
            return;
        }
        long[] handles = vertexBufferScratch;
        ActiniumGLState.VertexAttrib[] shared = bindingScratch;
        int bindingCount = 0;
        for (ActiniumGLState.VertexAttrib attrib : vao.attribs) {
            if (attrib == null || !attrib.enabled) {
                continue;
            }
            boolean seen = false;
            for (int i = 0; i < bindingCount; i++) {
                if (shared[i].sharesBinding(attrib)) {
                    seen = true;
                    break;
                }
            }
            if (seen) {
                continue;
            }
            ActiniumGLState.GLBuffer vbo = state.buffer(attrib.buffer);
            boolean missing = vbo == null || vbo.vkBuffer == VK_NULL_HANDLE;
            if (!missing) {
                vbo.markUsed();
            }
            shared[bindingCount] = attrib;
            handles[bindingCount++] = missing ? constantInputs.vkBuffer : vbo.vkBuffer;
        }
        if (bindingCount == 0) {
            return;
        }
        if (bindingCount <= boundVertexBufferCount
                && java.util.Arrays.equals(handles, 0, bindingCount, boundVertexBuffers, 0, bindingCount)) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            java.nio.LongBuffer pBuffers = stack.mallocLong(bindingCount);
            java.nio.LongBuffer pOffsets = stack.callocLong(bindingCount);
            pBuffers.put(0, handles, 0, bindingCount);
            vkCmdBindVertexBuffers(cmd, 0, pBuffers, pOffsets);
        }
        System.arraycopy(handles, 0, boundVertexBuffers, 0, bindingCount);
        boundVertexBufferCount = bindingCount;
    }

    private void applyDynamicState(VkCommandBuffer cmd) {
        ActiniumGLState state = ActiniumGLState.get();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int[] vp = state.viewportBox();

            boolean toScreen = activeFramebuffer <= 0;
            int screenFlag = toScreen ? 1 : 0;
            int[] sc = state.scissorEnabled() ? state.scissorBox() : vp;
            int scissorX = Math.max(0, sc[0]);
            int scissorY = state.scissorEnabled() && toScreen
                    ? Math.max(0, vp[1] + vp[3] - sc[1] - sc[3])
                    : Math.max(0, sc[1]);
            int scissorW = Math.max(0, sc[2]);
            int scissorH = Math.max(0, sc[3]);

            boolean viewportSame = dynamicStateValid
                    && boundViewport[0] == vp[0] && boundViewport[1] == vp[1]
                    && boundViewport[2] == vp[2] && boundViewport[3] == vp[3]
                    && boundViewport[4] == screenFlag
                    && boundDepthRange[0] == state.depthRange()[0] && boundDepthRange[1] == state.depthRange()[1];
            if (!viewportSame) {
                VkViewport.Buffer viewport = VkViewport.calloc(1, stack)
                        .x(vp[0])
                        .y(toScreen ? vp[1] + (float) vp[3] : vp[1])
                        .width(vp[2])
                        .height(toScreen ? -(float) vp[3] : vp[3])
                        .minDepth(state.depthRange()[0])
                        .maxDepth(state.depthRange()[1]);
                vkCmdSetViewport(cmd, 0, viewport);
                boundViewport[0] = vp[0];
                boundViewport[1] = vp[1];
                boundViewport[2] = vp[2];
                boundViewport[3] = vp[3];
                boundViewport[4] = screenFlag;
                boundDepthRange[0] = state.depthRange()[0];
                boundDepthRange[1] = state.depthRange()[1];
            }

            boolean scissorSame = dynamicStateValid
                    && boundScissor[0] == scissorX && boundScissor[1] == scissorY
                    && boundScissor[2] == scissorW && boundScissor[3] == scissorH;
            if (!scissorSame) {
                VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
                scissor.offset().set(scissorX, scissorY);
                scissor.extent().set(scissorW, scissorH);
                vkCmdSetScissor(cmd, 0, scissor);
                boundScissor[0] = scissorX;
                boundScissor[1] = scissorY;
                boundScissor[2] = scissorW;
                boundScissor[3] = scissorH;
            }
            dynamicStateValid = true;

            float lineWidth = net.actinium.core.VkContext.supportsWideLines() ? Math.clamp(state.lineWidth(), 1.0f, 10.0f) : 1.0f;
            if (lineWidth != boundLineWidth) {
                vkCmdSetLineWidth(cmd, lineWidth);
                boundLineWidth = lineWidth;
            }
            if (!state.rasterizerDiscard()) {
                applyBlendColour(cmd, state, stack);
            }
            if (state.polygonOffsetEnabled()
                    && (state.offsetFactor() != boundOffsetFactor || state.offsetUnits() != boundOffsetUnits)) {
                boundOffsetFactor = state.offsetFactor();
                boundOffsetUnits = state.offsetUnits();
                vkCmdSetDepthBias(cmd, boundOffsetUnits, 0.0f, boundOffsetFactor);
            }
            if (state.stencilEnabled() && !state.rasterizerDiscard() && state.stencilRevision() != boundStencil) {
                boundStencil = state.stencilRevision();
                applyStencil(cmd, VK_STENCIL_FACE_FRONT_BIT, state.stencilFront());
                applyStencil(cmd, VK_STENCIL_FACE_BACK_BIT, state.stencilBack());
            }

            if (FRAME_STATS && drawsToScreen + drawsToTarget == 1) {
                LOGGER.info("first draw: viewport {}x{} at {},{} scissor {} {}x{} at {},{} "
                                + "colourMask {} blend {} depth {} program {}",
                        vp[2], vp[3], vp[0], vp[1],
                        state.scissorEnabled(), sc[2], sc[3], sc[0], scissorY,
                        Integer.toBinaryString(state.pipelineKey(4).colorMask()),
                        state.blendEnabled(), state.depthTestEnabled(), state.boundProgram());

                ActiniumGLState.GLProgram program = state.program(state.boundProgram());
                if (program != null) {
                    StringBuilder head = new StringBuilder();
                    if (program.uniformStaging != null) {
                        for (int i = 0; i < Math.min(8, program.uniformStaging.capacity() / 4); i++) {
                            head.append(program.uniformStaging.getFloat(i * 4)).append(' ');
                        }
                    }
                    LOGGER.info("  program {}: {} uniform(s) in {} bytes, {} sampler(s), first floats: {}",
                            program.name, program.uniformOffsets.size(),
                            program.uniformStaging == null ? 0 : program.uniformStaging.capacity(),
                            program.samplerBindings.size(), head.toString().strip());
                    LOGGER.info("  attributes {} samplers {} units {}", program.attributeLocations,
                            program.samplerBindings, java.util.Arrays.toString(program.samplerUnits));

                }

                ActiniumGLState.GLVertexArray vao = state.vertexArray(state.boundVertexArray());
                if (vao != null) {
                    StringBuilder attribs = new StringBuilder();
                    for (int i = 0; i < vao.attribs.length; i++) {
                        ActiniumGLState.VertexAttrib attrib = vao.attribs[i];
                        if (attrib == null || !attrib.enabled) {
                            continue;
                        }
                        ActiniumGLState.GLBuffer vbo = state.buffer(attrib.buffer);
                        attribs.append(i).append(":size").append(attrib.size)
                                .append(" stride").append(attrib.stride)
                                .append(" buf").append(attrib.buffer)
                                .append('(').append(vbo == null ? -1 : vbo.size).append(") ");
                    }
                    ActiniumGLState.GLBuffer ebo = state.buffer(state.boundElementArrayBuffer());
                    LOGGER.info("  vao {}: {} index buffer {} ({} bytes)", vao.name,
                            attribs.toString().strip(), state.boundElementArrayBuffer(),
                            ebo == null ? -1 : ebo.size);
                }
            }
        }
    }

    private void applyBlendColour(VkCommandBuffer cmd, ActiniumGLState state, MemoryStack stack) {
        if (!blendColourBound || !java.util.Arrays.equals(boundBlendColour, state.blendColour())) {
            System.arraycopy(state.blendColour(), 0, boundBlendColour, 0, 4);
            vkCmdSetBlendConstants(cmd, stack.floats(boundBlendColour));
            blendColourBound = true;
        }
    }

    private static void applyStencil(VkCommandBuffer cmd, int face, ActiniumGLState.StencilFace side) {
        vkCmdSetStencilCompareMask(cmd, face, side.readMask);
        vkCmdSetStencilWriteMask(cmd, face, side.writeMask);
        vkCmdSetStencilReference(cmd, face, side.reference);
    }

    private VkCommandBuffer resolveCommandBuffer() {
        if (currentCommandBuffer != null) {
            return currentCommandBuffer;
        }
        VulkanBackend backend = VulkanBackend.get();
        return backend == null ? null : backend.currentCommandBuffer();
    }

    private long resolveRenderPass() {
        if (currentRenderPass != VK_NULL_HANDLE) {
            return currentRenderPass;
        }
        VulkanBackend backend = VulkanBackend.get();
        return backend == null ? VK_NULL_HANDLE : backend.currentRenderPass();
    }

    private void ensureFrame() {
        VulkanBackend backend = VulkanBackend.get();
        if (backend == null) {
            return;
        }
        if (backend.ownsRenderPasses()) {
            backend.currentCommandBuffer();
            return;
        }
        int frame = backend.currentFrameIndex();
        if (frame == lastFrameIndex) {
            return;
        }
        lastFrameIndex = frame;
        DeferredDestroy.beginFrame(backend);
        DescriptorAllocator.beginFrame(backend);
        UniformRing.beginFrame(backend);
        drawsThisFrame = 0;
        pipelineBindsThisFrame = 0;
        cacheMissesThisFrame = 0;
    }

    private VkCommandBuffer requireCommandBuffer(String call) {
        ensureFrame();
        VkCommandBuffer cmd = resolveCommandBuffer();
        if (cmd == null) {
            LOGGER.warn("{} outside an active frame; dropped", call);
        }
        return cmd;
    }

    private static int indexType(int glType) {
        return switch (glType) {
            case GLConstants.GL_UNSIGNED_SHORT -> VK_INDEX_TYPE_UINT16;
            case GLConstants.GL_UNSIGNED_INT -> VK_INDEX_TYPE_UINT32;

            default -> -1;
        };
    }

    private boolean reportedBadIndexType;

    private void reportBadIndexType(int glType) {
        if (!reportedBadIndexType) {
            reportedBadIndexType = true;
            LOGGER.warn("Index type 0x{} has no Vulkan equivalent; draws using it are skipped",
                    Integer.toHexString(glType));
        }
    }

    static int topology(int glMode) {
        return switch (glMode) {
            case GLConstants.GL_POINTS -> VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
            case GLConstants.GL_LINES -> VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
            case GLConstants.GL_LINE_STRIP, GLConstants.GL_LINE_LOOP -> VK_PRIMITIVE_TOPOLOGY_LINE_STRIP;
            case GLConstants.GL_TRIANGLES, GLConstants.GL_QUADS -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
            case GLConstants.GL_TRIANGLE_STRIP -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
            case GLConstants.GL_TRIANGLE_FAN -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN;
            default -> throw new IllegalArgumentException("Bad primitive mode 0x" + Integer.toHexString(glMode));
        };
    }

    public void uploadBuffer(ActiniumGLState.GLBuffer buffer, ByteBuffer data, int usage) {
        boolean streaming = usage == GLConstants.GL_STREAM_DRAW || usage == GLConstants.GL_DYNAMIC_DRAW;
        BufferUploader.upload(VulkanBackend.require(), buffer, data, streaming);
    }

    public void updateBuffer(ActiniumGLState.GLBuffer buffer, long offset, ByteBuffer data) {
        BufferUploader.update(VulkanBackend.require(), buffer, offset, data);
    }

    public void uploadTexture(ActiniumGLState.GLTexture texture, int level, int internalFormat,
                              int width, int height, int format, int type, ByteBuffer pixels) {
        TextureUploader.upload(VulkanBackend.require(), texture, level, internalFormat, width, height, format, type, pixels);
    }

    public void uploadTextureRegion(ActiniumGLState.GLTexture texture, int level, int x, int y,
                                    int width, int height, int format, int type, ByteBuffer pixels) {
        TextureUploader.uploadRegion(VulkanBackend.require(), texture, level, x, y, width, height,
                format, type, pixels);
    }

    public void invalidateSampler(ActiniumGLState.GLTexture texture) {
        texture.vkSampler = VK_NULL_HANDLE;
    }
}
