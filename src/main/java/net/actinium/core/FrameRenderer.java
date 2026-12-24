package net.actinium.core;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkAttachmentDescription;
import org.lwjgl.vulkan.VkAttachmentReference;
import org.lwjgl.vulkan.VkClearValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkFenceCreateInfo;
import org.lwjgl.vulkan.VkFramebufferCreateInfo;
import org.lwjgl.vulkan.VkRenderPassBeginInfo;
import org.lwjgl.vulkan.VkRenderPassCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.lwjgl.vulkan.VkSubpassDependency;
import org.lwjgl.vulkan.VkSubpassDescription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.LongBuffer;

import static org.lwjgl.vulkan.KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
import static org.lwjgl.vulkan.VK10.*;

public final class FrameRenderer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Frame");

    private static final int FRAMES_IN_FLIGHT = 2;

    private final VkContext ctx;
    private VkSwapchain swapchain;

    private long renderPass = VK_NULL_HANDLE;
    private long loadRenderPass = VK_NULL_HANDLE;
    private boolean passOpen;
    private boolean swapchainTouched;
    private final float[] clearColour = {0.0f, 0.0f, 0.0f, 1.0f};
    private long presentedFrames;
    private long[] framebuffers = new long[0];
    private long commandPool = VK_NULL_HANDLE;
    private VkCommandBuffer[] commandBuffers;

    private final long[] imageAvailable = new long[FRAMES_IN_FLIGHT];
    private final long[] renderFinished = new long[FRAMES_IN_FLIGHT];
    private final long[] inFlightFences = new long[FRAMES_IN_FLIGHT];

    private int frameIndex;
    private int acquiredImage = -1;
    private boolean frameActive;
    private boolean needsRecreate;

    public FrameRenderer(VkContext ctx, int width, int height, boolean vsync) {
        this.ctx = ctx;
        this.swapchain = new VkSwapchain(ctx, width, height, vsync);
        createRenderPass();
        createFramebuffers();
        createCommandBuffers();
        createSyncObjects();
        if (FRAME_STATS) {
            gpuTimer = GpuPassTimer.create(ctx, FRAMES_IN_FLIGHT);
        }
        LOGGER.info("Frame renderer ready ({} frames in flight)", FRAMES_IN_FLIGHT);
    }

    private static final boolean FRAME_STATS = Boolean.getBoolean("actinium.frameStats");
    private long statWait;
    private long statPresent;
    private long statFrames;
    private long statLastEnd;
    private long statWindowStart;
    private long statFlushes;
    private long statFlushWait;

    private void recordFrame(long presentStart, long presentEnd) {
        if (statLastEnd == 0L) {
            statLastEnd = presentEnd;
            statWindowStart = presentEnd;
            statWait = 0L;
            return;
        }
        statPresent += presentEnd - presentStart;
        statLastEnd = presentEnd;
        if (++statFrames == 600) {
            double frames = statFrames;
            double total = (presentEnd - statWindowStart) / frames / 1e6;
            double present = statPresent / frames / 1e6;
            double wait = statWait / frames / 1e6;
            double flushWait = statFlushWait / frames / 1e6;
            LOGGER.info("frame timing over {} frames: {} ms total, {} ms cpu, {} ms gpu wait, {} ms present, {} flushes, {} ms flush wait",
                    statFrames, String.format("%.2f", total), String.format("%.2f", total - present - wait - flushWait),
                    String.format("%.2f", wait), String.format("%.2f", present), statFlushes, String.format("%.2f", flushWait));
            statFlushes = 0L;
            statFlushWait = 0L;
            statFrames = 0L;
            statPresent = 0L;
            statWait = 0L;
            statWindowStart = presentEnd;
        }
    }

    private GpuPassTimer gpuTimer;
    private long flushFence = VK_NULL_HANDLE;
    private boolean acquireWaited;

    public boolean flushMidFrame() {
        if (!frameActive) {
            return false;
        }
        endPass();
        VkCommandBuffer cmd = commandBuffers[frameIndex];
        vkEndCommandBuffer(cmd);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (flushFence == VK_NULL_HANDLE) {
                java.nio.LongBuffer pFence = stack.mallocLong(1);
                VkContext.check(vkCreateFence(ctx.device(), org.lwjgl.vulkan.VkFenceCreateInfo.calloc(stack).sType$Default(), null, pFence), "vkCreateFence");
                flushFence = pFence.get(0);
            }
            boolean waitAcquire = swapchainTouched && !acquireWaited;
            VkSubmitInfo submit = VkSubmitInfo.calloc(stack)
                    .sType$Default()
                    .pCommandBuffers(stack.pointers(cmd));
            if (waitAcquire) {
                submit.waitSemaphoreCount(1)
                        .pWaitSemaphores(stack.longs(imageAvailable[frameIndex]))
                        .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT));
                acquireWaited = true;
            }
            net.actinium.interop.TransferQueue.flushPending();
            vkResetFences(ctx.device(), flushFence);
            int result = vkQueueSubmit(ctx.graphicsQueue(), submit, flushFence);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("vkQueueSubmit: " + VkResults.describe(result));
            }
            long flushStart = System.nanoTime();
            vkWaitForFences(ctx.device(), flushFence, true, Long.MAX_VALUE);
            statFlushWait += System.nanoTime() - flushStart;
            statFlushes++;
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default()
                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
        }
        return true;
    }

    public VkCommandBuffer beginFrame(float r, float g, float b, float a) {
        if (needsRecreate) {
            return null;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long waitStart = System.nanoTime();
            vkWaitForFences(ctx.device(), inFlightFences[frameIndex], true, Long.MAX_VALUE);

            acquiredImage = swapchain.acquire(imageAvailable[frameIndex], VK_NULL_HANDLE);
            statWait += System.nanoTime() - waitStart;
            if (acquiredImage < 0) {
                needsRecreate = true;
                return null;
            }
            vkResetFences(ctx.device(), inFlightFences[frameIndex]);

            VkCommandBuffer cmd = commandBuffers[frameIndex];
            vkResetCommandBuffer(cmd, 0);
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default()
                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
            if (gpuTimer != null) {
                gpuTimer.begin(cmd, frameIndex);
            }

            clearColour[0] = r;
            clearColour[1] = g;
            clearColour[2] = b;
            clearColour[3] = a;
            swapchainTouched = false;
            acquireWaited = false;
            passOpen = false;
            frameActive = true;
            return cmd;
        }
    }

    public void beginSwapchainPass() {
        if (!frameActive || passOpen) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkClearValue.Buffer clear = VkClearValue.calloc(1, stack);
            clear.get(0).color()
                    .float32(0, clearColour[0]).float32(1, clearColour[1])
                    .float32(2, clearColour[2]).float32(3, clearColour[3]);

            VkRenderPassBeginInfo beginInfo = VkRenderPassBeginInfo.calloc(stack)
                    .sType$Default()
                    .renderPass(swapchainTouched ? loadRenderPass : renderPass)
                    .framebuffer(framebuffers[acquiredImage])
                    .pClearValues(clear);
            beginInfo.renderArea().offset().set(0, 0);
            beginInfo.renderArea().extent().set(swapchain.width(), swapchain.height());

            GpuPassTimer.mark(commandBuffers[frameIndex], "swapchain");
            vkCmdBeginRenderPass(commandBuffers[frameIndex], beginInfo, VK_SUBPASS_CONTENTS_INLINE);
            passOpen = true;
            swapchainTouched = true;
        }
    }

    public void blitToSwapchain(long image, int layout, int level, int layer, int[] source, int[] target, boolean linear) {
        if (!swapchainTouched) {
            beginSwapchainPass();
        }
        endPass();
        VkCommandBuffer cmd = commandBuffers[frameIndex];
        long destination = swapchain.images()[acquiredImage];
        int width = swapchain.width();
        int height = swapchain.height();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            swapchainBarrier(stack, cmd, destination, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
            org.lwjgl.vulkan.VkImageBlit.Buffer region = org.lwjgl.vulkan.VkImageBlit.calloc(1, stack);
            region.srcSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(level).baseArrayLayer(layer).layerCount(1);
            region.srcOffsets(0).set(source[0], source[1], 0);
            region.srcOffsets(1).set(source[2], source[3], 1);
            region.dstSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
            region.dstOffsets(0).set(Math.clamp(target[0], 0, width), height - Math.clamp(target[1], 0, height), 0);
            region.dstOffsets(1).set(Math.clamp(target[2], 0, width), height - Math.clamp(target[3], 0, height), 1);
            vkCmdBlitImage(cmd, image, layout, destination, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region,
                    linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST);
            swapchainBarrier(stack, cmd, destination, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
        }
    }

    public void blitFromSwapchain(long image, int layout, int level, int layer, int[] source, int[] target, boolean linear) {
        int height = swapchain.height();
        readSwapchain((stack, cmd, screen) -> {
            org.lwjgl.vulkan.VkImageBlit.Buffer region = org.lwjgl.vulkan.VkImageBlit.calloc(1, stack);
            region.srcSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
            region.srcOffsets(0).set(source[0], height - source[1], 0);
            region.srcOffsets(1).set(source[2], height - source[3], 1);
            region.dstSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).mipLevel(level).baseArrayLayer(layer).layerCount(1);
            region.dstOffsets(0).set(target[0], target[1], 0);
            region.dstOffsets(1).set(target[2], target[3], 1);
            vkCmdBlitImage(cmd, screen, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, image, layout, region,
                    linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST);
        });
    }

    public void copySwapchain(long buffer, int x, int top, int width, int height) {
        readSwapchain((stack, cmd, screen) -> {
            org.lwjgl.vulkan.VkBufferImageCopy.Buffer region = org.lwjgl.vulkan.VkBufferImageCopy.calloc(1, stack);
            region.imageSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
            region.imageOffset().set(x, top, 0);
            region.imageExtent().set(width, height, 1);
            vkCmdCopyImageToBuffer(cmd, screen, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer, region);
        });
    }

    private interface SwapchainRead {
        void record(MemoryStack stack, VkCommandBuffer cmd, long image);
    }

    private void readSwapchain(SwapchainRead read) {
        if (!swapchainTouched) {
            beginSwapchainPass();
        }
        endPass();
        VkCommandBuffer cmd = commandBuffers[frameIndex];
        long image = swapchain.images()[acquiredImage];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            swapchainBarrier(stack, cmd, image, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
            read.record(stack, cmd, image);
            swapchainBarrier(stack, cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
        }
    }

    private static void swapchainBarrier(MemoryStack stack, VkCommandBuffer cmd, long image, int from, int to) {
        org.lwjgl.vulkan.VkImageMemoryBarrier.Buffer barrier = org.lwjgl.vulkan.VkImageMemoryBarrier.calloc(1, stack)
                .sType$Default()
                .oldLayout(from)
                .newLayout(to)
                .srcAccessMask(VK_ACCESS_MEMORY_WRITE_BIT)
                .dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(image);
        barrier.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
        vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, null, null, barrier);
    }

    public long swapchainPass() {
        return swapchainTouched ? loadRenderPass : renderPass;
    }

    public void endPass() {
        if (passOpen) {
            vkCmdEndRenderPass(commandBuffers[frameIndex]);
            passOpen = false;
        }
    }

    public void notePassOpened() {
        passOpen = true;
    }

    public boolean frameActive() {
        return frameActive;
    }

    public int frameIndex() {
        return frameIndex;
    }

    public VkCommandBuffer currentCommandBuffer() {
        return commandBuffers == null ? null : commandBuffers[frameIndex];
    }

    public void endFrameAndPresent() {
        if (!frameActive) {
            return;
        }
        endPass();
        if (!swapchainTouched) {
            beginSwapchainPass();
            endPass();
        }

        VkCommandBuffer cmd = commandBuffers[frameIndex];
        boolean capture = FrameCapture.wanted() && presentedFrames % 60 == 0;
        if (capture) {
            FrameCapture.record(ctx, cmd, swapchain.images()[acquiredImage],
                    swapchain.width(), swapchain.height());
        }
        if (gpuTimer != null) {
            gpuTimer.end();
        }
        vkEndCommandBuffer(cmd);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSubmitInfo submit = VkSubmitInfo.calloc(stack)
                    .sType$Default()
                    .pCommandBuffers(stack.pointers(cmd))
                    .pSignalSemaphores(stack.longs(renderFinished[frameIndex]));
            if (!acquireWaited) {
                submit.waitSemaphoreCount(1)
                        .pWaitSemaphores(stack.longs(imageAvailable[frameIndex]))
                        .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT));
            }

            net.actinium.interop.TransferQueue.flushPending();
            int result = vkQueueSubmit(ctx.graphicsQueue(), submit, inFlightFences[frameIndex]);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("vkQueueSubmit: " + VkResults.describe(result));
            }
        }

        if (capture) {
            vkQueueWaitIdle(ctx.graphicsQueue());
            FrameCapture.write(ctx, swapchain.width(), swapchain.height(),
                    swapchain.imageFormat() == VK_FORMAT_B8G8R8A8_UNORM
                            || swapchain.imageFormat() == VK_FORMAT_B8G8R8A8_SRGB);
        }

        long presentStart = System.nanoTime();
        if (!swapchain.present(acquiredImage, renderFinished[frameIndex])) {
            needsRecreate = true;
        }
        long presentEnd = System.nanoTime();
        if (FRAME_STATS) {
            recordFrame(presentStart, presentEnd);
        }

        frameActive = false;
        acquiredImage = -1;
        presentedFrames++;
        frameIndex = (frameIndex + 1) % FRAMES_IN_FLIGHT;
    }

    public boolean vsync() {
        return swapchain.vsync();
    }

    public void resize(int width, int height, boolean vsync) {
        if (width == 0 || height == 0) {
            return;
        }
        vkDeviceWaitIdle(ctx.device());
        destroyFramebuffers();
        swapchain.recreate(width, height, vsync);
        createFramebuffers();
        needsRecreate = false;
    }

    public boolean needsRecreate() {
        return needsRecreate;
    }

    public VkSwapchain swapchain() {
        return swapchain;
    }

    public long renderPass() {
        return renderPass;
    }

    private void createRenderPass() {
        renderPass = createRenderPass(VK_ATTACHMENT_LOAD_OP_CLEAR, VK_IMAGE_LAYOUT_UNDEFINED);
        loadRenderPass = createRenderPass(VK_ATTACHMENT_LOAD_OP_LOAD, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
    }

    private long createRenderPass(int loadOp, int initialLayout) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(1, stack);
            attachments.get(0)
                    .format(swapchain.imageFormat())
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .loadOp(loadOp)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(initialLayout)
                    .finalLayout(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);

            VkAttachmentReference.Buffer colorRef = VkAttachmentReference.calloc(1, stack)
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
            subpass.get(0)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(1)
                    .pColorAttachments(colorRef);

            VkSubpassDependency.Buffer dependency = VkSubpassDependency.calloc(1, stack);
            dependency.get(0)
                    .srcSubpass(VK_SUBPASS_EXTERNAL)
                    .dstSubpass(0)
                    .srcStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .srcAccessMask(0)
                    .dstStageMask(VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT)
                    .dstAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT);

            VkRenderPassCreateInfo info = VkRenderPassCreateInfo.calloc(stack)
                    .sType$Default()
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependency);

            LongBuffer pRenderPass = stack.mallocLong(1);
            VkContext.check(vkCreateRenderPass(ctx.device(), info, null, pRenderPass), "vkCreateRenderPass");
            return pRenderPass.get(0);
        }
    }

    private void createFramebuffers() {
        long[] views = swapchain.imageViews();
        framebuffers = new long[views.length];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            for (int i = 0; i < views.length; i++) {
                VkFramebufferCreateInfo info = VkFramebufferCreateInfo.calloc(stack)
                        .sType$Default()
                        .renderPass(renderPass)
                        .pAttachments(stack.longs(views[i]))
                        .width(swapchain.width())
                        .height(swapchain.height())
                        .layers(1);
                LongBuffer pFramebuffer = stack.mallocLong(1);
                VkContext.check(vkCreateFramebuffer(ctx.device(), info, null, pFramebuffer),
                        "vkCreateFramebuffer");
                framebuffers[i] = pFramebuffer.get(0);
            }
        }
    }

    private void createCommandBuffers() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc(stack)
                    .sType$Default()
                    .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                    .queueFamilyIndex(ctx.graphicsFamily());
            LongBuffer pPool = stack.mallocLong(1);
            VkContext.check(vkCreateCommandPool(ctx.device(), poolInfo, null, pPool), "vkCreateCommandPool");
            commandPool = pPool.get(0);

            VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack)
                    .sType$Default()
                    .commandPool(commandPool)
                    .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandBufferCount(FRAMES_IN_FLIGHT);
            PointerBuffer pBuffers = stack.mallocPointer(FRAMES_IN_FLIGHT);
            VkContext.check(vkAllocateCommandBuffers(ctx.device(), allocInfo, pBuffers),
                    "vkAllocateCommandBuffers");

            commandBuffers = new VkCommandBuffer[FRAMES_IN_FLIGHT];
            for (int i = 0; i < FRAMES_IN_FLIGHT; i++) {
                commandBuffers[i] = new VkCommandBuffer(pBuffers.get(i), ctx.device());
            }
        }
    }

    private void createSyncObjects() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack).sType$Default();

            VkFenceCreateInfo fenceInfo = VkFenceCreateInfo.calloc(stack)
                    .sType$Default()
                    .flags(VK_FENCE_CREATE_SIGNALED_BIT);

            LongBuffer p = stack.mallocLong(1);
            for (int i = 0; i < FRAMES_IN_FLIGHT; i++) {
                VkContext.check(vkCreateSemaphore(ctx.device(), semaphoreInfo, null, p), "vkCreateSemaphore");
                imageAvailable[i] = p.get(0);
                VkContext.check(vkCreateSemaphore(ctx.device(), semaphoreInfo, null, p), "vkCreateSemaphore");
                renderFinished[i] = p.get(0);
                VkContext.check(vkCreateFence(ctx.device(), fenceInfo, null, p), "vkCreateFence");
                inFlightFences[i] = p.get(0);
            }
        }
    }

    private void destroyFramebuffers() {
        for (long fb : framebuffers) {
            if (fb != VK_NULL_HANDLE) {
                vkDestroyFramebuffer(ctx.device(), fb, null);
            }
        }
        framebuffers = new long[0];
    }

    public void destroy() {
        vkDeviceWaitIdle(ctx.device());
        if (gpuTimer != null) {
            gpuTimer.destroy();
            gpuTimer = null;
        }
        for (int i = 0; i < FRAMES_IN_FLIGHT; i++) {
            vkDestroySemaphore(ctx.device(), imageAvailable[i], null);
            vkDestroySemaphore(ctx.device(), renderFinished[i], null);
            vkDestroyFence(ctx.device(), inFlightFences[i], null);
        }
        if (commandPool != VK_NULL_HANDLE) {
            vkDestroyCommandPool(ctx.device(), commandPool, null);
        }
        destroyFramebuffers();
        if (loadRenderPass != VK_NULL_HANDLE) {
            vkDestroyRenderPass(ctx.device(), loadRenderPass, null);
            loadRenderPass = VK_NULL_HANDLE;
        }
        if (renderPass != VK_NULL_HANDLE) {
            vkDestroyRenderPass(ctx.device(), renderPass, null);
        }
        swapchain.destroy();
    }
}
