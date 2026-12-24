package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.Vma;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkFenceCreateInfo;
import org.lwjgl.vulkan.VkMemoryBarrier;
import org.lwjgl.vulkan.VkSubmitInfo;

import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import static org.lwjgl.vulkan.VK10.*;

public final class TransferQueue {
    private static final long FLUSH_BYTES = 64L << 20;
    private static final boolean BATCH = Boolean.parseBoolean(System.getProperty("actinium.batchUploads", "true"));

    private record Staging(long buffer, long allocation) {
    }

    private record Batch(long fence, VkCommandBuffer cmd, List<Staging> staging) {
    }

    private static long pool = VK_NULL_HANDLE;
    private static final Deque<Batch> IN_FLIGHT = new ArrayDeque<>();
    private static final Deque<Long> FREE_FENCES = new ArrayDeque<>();
    private static final Deque<VkCommandBuffer> FREE_COMMANDS = new ArrayDeque<>();

    private static VkCommandBuffer open;
    private static List<Staging> openStaging = new ArrayList<>();
    private static long openBytes;
    private static long epoch;

    private TransferQueue() {
    }

    public static void flushPending() {
        if (open != null) {
            VulkanBackend ctx = VulkanBackend.get();
            if (ctx != null) {
                flush(ctx);
            }
        }
    }

    static void destroy(VulkanBackend ctx) {
        flush(ctx);
        vkDeviceWaitIdle(ctx.device());
        reclaim(ctx);
        for (Batch batch : IN_FLIGHT) {
            release(ctx, batch.staging());
            vkDestroyFence(ctx.device(), batch.fence(), null);
        }
        IN_FLIGHT.clear();
        for (long fence : FREE_FENCES) {
            vkDestroyFence(ctx.device(), fence, null);
        }
        FREE_FENCES.clear();
        FREE_COMMANDS.clear();
        if (pool != VK_NULL_HANDLE) {
            vkDestroyCommandPool(ctx.device(), pool, null);
            pool = VK_NULL_HANDLE;
        }
    }

    static long epoch() {
        return epoch;
    }

    static void advance() {
        epoch++;
    }

    static VkCommandBuffer begin(VulkanBackend ctx, long usedEpoch) {
        if (usedEpoch == epoch) {
            VkCommandBuffer frame = ActiniumTranslator.get().interruptPass();
            if (frame != null) {
                fullBarrier(frame);
                return frame;
            }
        }
        return begin(ctx);
    }

    static void fullBarrier(VkCommandBuffer cmd) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack)
                    .sType$Default()
                    .srcAccessMask(VK_ACCESS_MEMORY_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                    VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, barrier, null, null);
        }
    }

    static void finish(VulkanBackend ctx) {
        flush(ctx);
        Batch last = IN_FLIGHT.peekLast();
        if (last != null) {
            vkWaitForFences(ctx.device(), last.fence(), true, Long.MAX_VALUE);
        }
    }

    static VkCommandBuffer begin(VulkanBackend ctx) {
        if (open != null) {
            fullBarrier(open);
            return open;
        }
        reclaim(ctx);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkCommandBuffer cmd = FREE_COMMANDS.poll();
            if (cmd == null) {
                cmd = allocate(ctx, stack);
            } else {
                vkResetCommandBuffer(cmd, 0);
            }
            vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack)
                    .sType$Default()
                    .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT));
            open = cmd;
            return cmd;
        }
    }

    static void submitAndRetire(VulkanBackend ctx, VkCommandBuffer cmd, long stagingBuffer, long stagingAllocation) {
        submitAndRetire(ctx, cmd, stagingBuffer, stagingAllocation, 0L);
    }

    static void submitAndRetire(VulkanBackend ctx, VkCommandBuffer cmd, long stagingBuffer,
                                long stagingAllocation, long bytes) {
        if (cmd != open) {
            fullBarrier(cmd);
            DeferredDestroy.buffer(stagingBuffer, stagingAllocation);
            return;
        }
        if (stagingBuffer != VK_NULL_HANDLE) {
            openStaging.add(new Staging(stagingBuffer, stagingAllocation));
            openBytes += bytes;
        }
        if (!BATCH || openBytes >= FLUSH_BYTES) {
            flush(ctx);
        }
    }

    static void flush(VulkanBackend ctx) {
        if (open == null) {
            return;
        }
        VkCommandBuffer cmd = open;
        open = null;
        vkEndCommandBuffer(cmd);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            Long reused = FREE_FENCES.poll();
            long fence;
            if (reused != null) {
                fence = reused;
                vkResetFences(ctx.device(), fence);
            } else {
                LongBuffer pFence = stack.mallocLong(1);
                vkCreateFence(ctx.device(), VkFenceCreateInfo.calloc(stack).sType$Default(), null, pFence);
                fence = pFence.get(0);
            }
            VkSubmitInfo submit = VkSubmitInfo.calloc(stack)
                    .sType$Default()
                    .pCommandBuffers(stack.pointers(cmd));
            vkQueueSubmit(ctx.graphicsQueue(), submit, fence);
            IN_FLIGHT.add(new Batch(fence, cmd, openStaging));
        }
        openStaging = new ArrayList<>();
        openBytes = 0L;
    }

    private static VkCommandBuffer allocate(VulkanBackend ctx, MemoryStack stack) {
        if (pool == VK_NULL_HANDLE) {
            VkCommandPoolCreateInfo poolInfo = VkCommandPoolCreateInfo.calloc(stack)
                    .sType$Default()
                    .flags(VK_COMMAND_POOL_CREATE_TRANSIENT_BIT
                            | VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                    .queueFamilyIndex(ctx.graphicsFamily());
            LongBuffer pPool = stack.mallocLong(1);
            vkCreateCommandPool(ctx.device(), poolInfo, null, pPool);
            pool = pPool.get(0);
        }
        VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack)
                .sType$Default()
                .commandPool(pool)
                .level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                .commandBufferCount(1);
        PointerBuffer pCmd = stack.mallocPointer(1);
        vkAllocateCommandBuffers(ctx.device(), allocInfo, pCmd);
        return new VkCommandBuffer(pCmd.get(0), ctx.device());
    }

    private static void reclaim(VulkanBackend ctx) {
        while (!IN_FLIGHT.isEmpty()) {
            Batch head = IN_FLIGHT.peek();
            if (vkGetFenceStatus(ctx.device(), head.fence()) != VK_SUCCESS) {
                break;
            }
            IN_FLIGHT.poll();
            release(ctx, head.staging());
            FREE_FENCES.add(head.fence());
            FREE_COMMANDS.add(head.cmd());
        }
    }

    private static void release(VulkanBackend ctx, List<Staging> staging) {
        for (Staging s : staging) {
            Vma.vmaDestroyBuffer(ctx.allocator(), s.buffer(), s.allocation());
        }
    }
}
