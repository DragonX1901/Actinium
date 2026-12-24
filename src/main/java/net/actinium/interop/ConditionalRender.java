package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import net.actinium.core.VkContext;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkConditionalRenderingBeginInfoEXT;

import static org.lwjgl.vulkan.EXTConditionalRendering.*;

public final class ConditionalRender {
    private static final int GL_QUERY_WAIT_INVERTED = 0x8E17;

    private static boolean active;
    private static boolean discard;
    private static boolean inverted;
    private static boolean open;
    private static ActiniumGLState.GLBuffer predicate;

    private ConditionalRender() {
    }

    public static void begin(int query, int mode) {
        if (active || !GpuQueries.occlusionQuery(query)) {
            return;
        }
        active = true;
        inverted = mode >= GL_QUERY_WAIT_INVERTED;
        boolean waits = (mode & 1) != 0;
        if (!GpuQueries.available(query)) {
            if (VkContext.supportsConditionalRendering() && GpuQueries.singleSegment(query)) {
                startPredicate(query);
                return;
            }
            if (!waits) {
                return;
            }
        }
        discard = GpuQueries.result(query) == 0L != inverted;
    }

    public static void end() {
        if (predicate != null) {
            ActiniumTranslator.get().interruptPass();
            BufferUploader.destroy(VulkanBackend.require(), predicate);
            predicate = null;
        }
        active = false;
        discard = false;
    }

    static boolean discards() {
        return discard;
    }

    private static void startPredicate(int query) {
        VkCommandBuffer cmd = ActiniumTranslator.get().recording() == null ? null : ActiniumTranslator.get().interruptPass();
        if (cmd == null) {
            return;
        }
        ActiniumGLState.GLBuffer buffer = new ActiniumGLState.GLBuffer(-7);
        buffer.extraUsage = VK_BUFFER_USAGE_CONDITIONAL_RENDERING_BIT_EXT;
        BufferUploader.allocate(VulkanBackend.require(), buffer, Integer.BYTES);
        GpuQueries.copyResult(cmd, query, buffer);
        TransferQueue.fullBarrier(cmd);
        predicate = buffer;
    }

    static void open(VkCommandBuffer cmd) {
        if (predicate == null || cmd == null) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBeginConditionalRenderingEXT(cmd, VkConditionalRenderingBeginInfoEXT.calloc(stack)
                    .sType$Default()
                    .buffer(predicate.vkBuffer)
                    .flags(inverted ? VK_CONDITIONAL_RENDERING_INVERTED_BIT_EXT : 0));
        }
        open = true;
    }

    static void close(VkCommandBuffer cmd) {
        if (open && cmd != null) {
            vkCmdEndConditionalRenderingEXT(cmd);
            open = false;
        }
    }

    static void destroy(VulkanBackend ctx) {
        if (predicate != null) {
            BufferUploader.destroy(ctx, predicate);
            predicate = null;
        }
        active = false;
        discard = false;
        open = false;
    }
}
