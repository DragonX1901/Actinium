package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import net.actinium.core.VkContext;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkAttachmentDescription2;
import org.lwjgl.vulkan.VkAttachmentReference2;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkFramebufferCreateInfo;
import org.lwjgl.vulkan.VkRenderPassBeginInfo;
import org.lwjgl.vulkan.VkRenderPassCreateInfo2;
import org.lwjgl.vulkan.VkSubpassDescription2;
import org.lwjgl.vulkan.VkSubpassDescriptionDepthStencilResolve;

import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK12.VK_RESOLVE_MODE_SAMPLE_ZERO_BIT;
import static org.lwjgl.vulkan.VK12.vkCreateRenderPass2;

final class DepthResolver {
    private static final Map<Long, Long> PASSES = new HashMap<>();

    private DepthResolver() {
    }

    static void resolve(VkCommandBuffer cmd, ActiniumGLState.GLTexture source, ActiniumGLState.GLTexture destination,
                        int x, int y, int width, int height) {
        VulkanBackend ctx = VulkanBackend.require();
        long pass = PASSES.computeIfAbsent((long) source.internalFormat << 32 | source.samples,
                key -> createPass(ctx, source.internalFormat, source.samples));
        FramebufferCache.transition(cmd, source, VK_IMAGE_LAYOUT_GENERAL);
        FramebufferCache.transition(cmd, destination, VK_IMAGE_LAYOUT_GENERAL);
        TransferQueue.fullBarrier(cmd);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer pFramebuffer = stack.mallocLong(1);
            VkContext.check(vkCreateFramebuffer(ctx.device(), VkFramebufferCreateInfo.calloc(stack)
                    .sType$Default()
                    .renderPass(pass)
                    .pAttachments(stack.longs(FramebufferCache.attachmentViewOf(source), FramebufferCache.attachmentViewOf(destination)))
                    .width(Math.min(source.width, destination.width))
                    .height(Math.min(source.height, destination.height))
                    .layers(1), null, pFramebuffer), "vkCreateFramebuffer");
            long framebuffer = pFramebuffer.get(0);
            VkRenderPassBeginInfo begin = VkRenderPassBeginInfo.calloc(stack)
                    .sType$Default()
                    .renderPass(pass)
                    .framebuffer(framebuffer);
            begin.renderArea().offset().set(x, y);
            begin.renderArea().extent().set(width, height);
            vkCmdBeginRenderPass(cmd, begin, VK_SUBPASS_CONTENTS_INLINE);
            vkCmdEndRenderPass(cmd);
            DeferredDestroy.run(() -> vkDestroyFramebuffer(ctx.device(), framebuffer, null));
        }
        TransferQueue.fullBarrier(cmd);
        FramebufferCache.transition(cmd, source, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        FramebufferCache.transition(cmd, destination, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    }

    private static long createPass(VulkanBackend ctx, int format, int samples) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkAttachmentDescription2.Buffer attachments = VkAttachmentDescription2.calloc(2, stack);
            for (int i = 0; i < 2; i++) {
                attachments.get(i)
                        .sType$Default()
                        .format(format)
                        .samples(i == 0 ? samples : VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                        .stencilStoreOp(VK_ATTACHMENT_STORE_OP_STORE)
                        .initialLayout(VK_IMAGE_LAYOUT_GENERAL)
                        .finalLayout(VK_IMAGE_LAYOUT_GENERAL);
            }
            int aspect = TextureUploader.aspect(format);
            VkAttachmentReference2 from = VkAttachmentReference2.calloc(stack).sType$Default()
                    .attachment(0).layout(VK_IMAGE_LAYOUT_GENERAL).aspectMask(aspect);
            VkAttachmentReference2 to = VkAttachmentReference2.calloc(stack).sType$Default()
                    .attachment(1).layout(VK_IMAGE_LAYOUT_GENERAL).aspectMask(aspect);
            VkSubpassDescriptionDepthStencilResolve resolve = VkSubpassDescriptionDepthStencilResolve.calloc(stack)
                    .sType$Default()
                    .depthResolveMode(VK_RESOLVE_MODE_SAMPLE_ZERO_BIT)
                    .stencilResolveMode(VK_RESOLVE_MODE_SAMPLE_ZERO_BIT)
                    .pDepthStencilResolveAttachment(to);
            VkSubpassDescription2.Buffer subpass = VkSubpassDescription2.calloc(1, stack);
            subpass.get(0)
                    .sType$Default()
                    .pNext(resolve)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .pDepthStencilAttachment(from);
            LongBuffer pPass = stack.mallocLong(1);
            VkContext.check(vkCreateRenderPass2(ctx.device(), VkRenderPassCreateInfo2.calloc(stack)
                    .sType$Default()
                    .pAttachments(attachments)
                    .pSubpasses(subpass), null, pPass), "vkCreateRenderPass2");
            return pPass.get(0);
        }
    }

    static void destroy(VulkanBackend ctx) {
        for (long pass : PASSES.values()) {
            vkDestroyRenderPass(ctx.device(), pass, null);
        }
        PASSES.clear();
    }
}
