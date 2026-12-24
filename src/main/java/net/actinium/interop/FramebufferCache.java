package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkAttachmentDescription;
import org.lwjgl.vulkan.VkAttachmentReference;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkFramebufferCreateInfo;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageCopy;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkImageResolve;
import org.lwjgl.vulkan.VkRenderPassCreateInfo;
import org.lwjgl.vulkan.VkSubpassDescription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;

final class FramebufferCache {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Framebuffers");
    private static final int TARGETS_PER_FRAMEBUFFER = 8;

    private record Target(long renderPass, long framebuffer, long[] views, long depthView, int width, int height, int layers) {
    }

    record PassInfo(int colours, int samples) {
    }

    private static final Map<Integer, ArrayDeque<Target>> CACHE = new HashMap<>();
    private static final Map<List<Integer>, Long> PASSES = new HashMap<>();
    private static final Map<Long, PassInfo> PASS_INFO = new HashMap<>();

    private FramebufferCache() {
    }

    static PassInfo passInfo(long renderPass) {
        return PASS_INFO.getOrDefault(renderPass, new PassInfo(1, 1));
    }

    static int signature(ActiniumGLState state, int framebufferName) {
        ActiniumGLState.GLFramebuffer framebuffer = framebufferName == 0 ? null : state.framebuffer(framebufferName);
        if (framebuffer == null) {
            return 0;
        }
        List<ActiniumGLState.GLTexture> colours = colours(framebuffer);
        ActiniumGLState.GLTexture reference = reference(framebuffer);
        if (reference == null) {
            return framebufferName;
        }
        ActiniumGLState.GLTexture depth = depthTexture(framebuffer);
        int hash = 17;
        for (ActiniumGLState.GLTexture colour : colours) {
            hash = hash * 31 + (colour != null ? colour.internalFormat : 0);
        }
        hash = hash * 31 + colours.size();
        hash = hash * 31 + (depth != null ? depth.internalFormat : 0);
        return hash * 31 + reference.samples;
    }

    private static ActiniumGLState.GLTexture attachment(ActiniumGLState.GLFramebuffer framebuffer, int buffer) {
        ActiniumGLState state = ActiniumGLState.get();
        int name = buffer == GLConstants.GL_COLOR_ATTACHMENT0 ? framebuffer.colorTexture
                : buffer > GLConstants.GL_COLOR_ATTACHMENT0 && buffer <= GLConstants.GL_COLOR_ATTACHMENT0 + 7
                ? framebuffer.extraColorTextures[buffer - GLConstants.GL_COLOR_ATTACHMENT0 - 1] : 0;
        ActiniumGLState.GLTexture texture = name == 0 ? null : state.texture(name);
        return texture == null || texture.vkImageView == VK_NULL_HANDLE ? null : texture;
    }

    static ActiniumGLState.GLTexture firstColour(List<ActiniumGLState.GLTexture> colours) {
        for (ActiniumGLState.GLTexture colour : colours) {
            if (colour != null) {
                return colour;
            }
        }
        return null;
    }

    static ActiniumGLState.GLTexture reference(ActiniumGLState.GLFramebuffer framebuffer) {
        ActiniumGLState.GLTexture colour = firstColour(colours(framebuffer));
        return colour != null ? colour : depthTexture(framebuffer);
    }

    static List<ActiniumGLState.GLTexture> colours(ActiniumGLState.GLFramebuffer framebuffer) {
        List<ActiniumGLState.GLTexture> colours = new ArrayList<>(framebuffer.drawBuffers.length);
        ActiniumGLState.GLTexture first = null;
        int used = 0;
        for (int buffer : framebuffer.drawBuffers) {
            ActiniumGLState.GLTexture texture = attachment(framebuffer, buffer);
            if (texture != null && first != null && (texture.width != first.width || texture.height != first.height
                    || texture.samples != first.samples)) {
                texture = null;
            }
            if (texture != null && first == null) {
                first = texture;
            }
            colours.add(texture);
            if (texture != null) {
                used = colours.size();
            }
        }
        return new ArrayList<>(colours.subList(0, used));
    }

    static int layers(ActiniumGLState.GLFramebuffer framebuffer) {
        int layers = Integer.MAX_VALUE;
        for (ActiniumGLState.GLTexture colour : colours(framebuffer)) {
            if (colour != null) {
                layers = Math.min(layers, colour.layers);
            }
        }
        ActiniumGLState.GLTexture depth = depthTexture(framebuffer);
        if (depth != null) {
            layers = Math.min(layers, depth.layers);
        }
        return layers == Integer.MAX_VALUE ? 1 : Math.max(1, layers);
    }

    static long renderPassFor(VulkanBackend ctx, ActiniumGLState.GLFramebuffer framebuffer) {
        Target target = resolve(ctx, framebuffer);
        return target == null ? VK_NULL_HANDLE : target.renderPass();
    }

    static boolean begin(VulkanBackend ctx, VkCommandBuffer cmd,
                         ActiniumGLState.GLFramebuffer framebuffer) {
        Target target = resolve(ctx, framebuffer);
        if (target == null) {
            return false;
        }

        List<ActiniumGLState.GLTexture> colours = colours(framebuffer);
        for (ActiniumGLState.GLTexture colour : colours) {
            keepGeneral(cmd, colour);
        }
        ActiniumGLState.GLTexture depth = depthTexture(framebuffer);
        if (depth != null) {
            keepGeneral(cmd, depth);
        }

        try (MemoryStack stack = MemoryStack.stackPush()) {
            org.lwjgl.vulkan.VkRenderPassBeginInfo info =
                    org.lwjgl.vulkan.VkRenderPassBeginInfo.calloc(stack)
                            .sType$Default()
                            .renderPass(target.renderPass())
                            .framebuffer(target.framebuffer());
            info.renderArea().offset().set(0, 0);
            info.renderArea().extent().set(target.width(), target.height());
            vkCmdBeginRenderPass(cmd, info, VK_SUBPASS_CONTENTS_INLINE);
        }
        return true;
    }

    static void endedPass(VkCommandBuffer cmd, ActiniumGLState.GLFramebuffer framebuffer) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            org.lwjgl.vulkan.VkMemoryBarrier.Buffer barrier = org.lwjgl.vulkan.VkMemoryBarrier.calloc(1, stack).sType$Default()
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT | VK_ACCESS_SHADER_WRITE_BIT)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT
                            | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_READ_BIT);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, barrier, null, null);
        }
        List<ActiniumGLState.GLTexture> colours = colours(framebuffer);
        for (ActiniumGLState.GLTexture colour : colours) {
            transition(cmd, colour, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        }
        ActiniumGLState.GLTexture depth = depthTexture(framebuffer);
        if (depth != null) {
            transition(cmd, depth, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        }
    }

    static ActiniumGLState.GLTexture depthTexture(ActiniumGLState.GLFramebuffer framebuffer) {
        if (framebuffer.depthTexture == 0) {
            return null;
        }
        ActiniumGLState.GLTexture depth = ActiniumGLState.get().texture(framebuffer.depthTexture);
        if (depth == null || depth.vkImageView == VK_NULL_HANDLE || !TextureUploader.isDepth(depth.internalFormat)) {
            return null;
        }
        ActiniumGLState.GLTexture colour = firstColour(colours(framebuffer));
        if (colour != null && (depth.width != colour.width || depth.height != colour.height || depth.samples != colour.samples)) {
            return null;
        }
        return depth;
    }

    private static Target resolve(VulkanBackend ctx, ActiniumGLState.GLFramebuffer framebuffer) {
        List<ActiniumGLState.GLTexture> colours = colours(framebuffer);
        ActiniumGLState.GLTexture first = reference(framebuffer);
        if (first == null) {
            return null;
        }

        ActiniumGLState.GLTexture depth = depthTexture(framebuffer);
        long depthView = depth != null ? attachmentViewOf(depth) : VK_NULL_HANDLE;
        long[] views = new long[colours.size()];
        int[] formats = new int[colours.size()];
        for (int i = 0; i < views.length; i++) {
            ActiniumGLState.GLTexture colour = colours.get(i);
            views[i] = colour != null ? attachmentViewOf(colour) : VK_NULL_HANDLE;
            formats[i] = colour != null ? colour.internalFormat : VK_FORMAT_UNDEFINED;
        }
        int layers = layers(framebuffer);

        ArrayDeque<Target> targets = CACHE.computeIfAbsent(framebuffer.name, n -> new ArrayDeque<>());
        for (Target cached : targets) {
            if (Arrays.equals(cached.views(), views) && cached.depthView() == depthView
                    && cached.width() == first.width && cached.height() == first.height && cached.layers() == layers) {
                return cached;
            }
        }
        while (targets.size() >= TARGETS_PER_FRAMEBUFFER) {
            long stale = targets.pollFirst().framebuffer();
            DeferredDestroy.run(() -> vkDestroyFramebuffer(ctx.device(), stale, null));
        }

        long pass = passFor(ctx, formats, depth != null ? depth.internalFormat : VK_FORMAT_UNDEFINED, first.samples);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int used = 0;
            for (long view : views) {
                used += view != VK_NULL_HANDLE ? 1 : 0;
            }
            LongBuffer attachments = stack.mallocLong(used + (depth != null ? 1 : 0));
            for (long view : views) {
                if (view != VK_NULL_HANDLE) {
                    attachments.put(view);
                }
            }
            if (depth != null) {
                attachments.put(depthView);
            }
            attachments.flip();
            VkFramebufferCreateInfo info = VkFramebufferCreateInfo.calloc(stack)
                    .sType$Default()
                    .renderPass(pass)
                    .pAttachments(attachments)
                    .width(first.width)
                    .height(first.height)
                    .layers(layers);
            LongBuffer pFramebuffer = stack.mallocLong(1);
            if (vkCreateFramebuffer(ctx.device(), info, null, pFramebuffer) != VK_SUCCESS) {
                LOGGER.warn("Could not build a framebuffer for GL name {}", framebuffer.name);
                return null;
            }
            Target target = new Target(pass, pFramebuffer.get(0), views, depthView, first.width, first.height, layers);
            targets.addLast(target);
            return target;
        }
    }

    static long passFor(VulkanBackend ctx, int[] formats, int depthFormat, int samples) {
        List<Integer> key = new ArrayList<>(formats.length + 2);
        for (int format : formats) {
            key.add(format);
        }
        key.add(depthFormat);
        key.add(samples);
        Long existing = PASSES.get(key);
        if (existing != null) {
            return existing;
        }
        boolean hasDepth = depthFormat != VK_FORMAT_UNDEFINED;
        int colours = formats.length;
        int used = 0;
        for (int format : formats) {
            used += format != VK_FORMAT_UNDEFINED ? 1 : 0;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkAttachmentDescription.Buffer attachment = VkAttachmentDescription.calloc(used + (hasDepth ? 1 : 0), stack);
            VkAttachmentReference.Buffer colour = VkAttachmentReference.calloc(Math.max(1, colours), stack);
            int index = 0;
            for (int i = 0; i < colours; i++) {
                if (formats[i] == VK_FORMAT_UNDEFINED) {
                    colour.get(i).attachment(VK_ATTACHMENT_UNUSED).layout(VK_IMAGE_LAYOUT_UNDEFINED);
                    continue;
                }
                attachment.get(index)
                        .format(formats[i])
                        .samples(samples)
                        .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                        .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                        .initialLayout(VK_IMAGE_LAYOUT_GENERAL)
                        .finalLayout(VK_IMAGE_LAYOUT_GENERAL);
                colour.get(i).attachment(index).layout(VK_IMAGE_LAYOUT_GENERAL);
                index++;
            }
            if (hasDepth) {
                attachment.get(used)
                        .format(depthFormat)
                        .samples(samples)
                        .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                        .stencilStoreOp(VK_ATTACHMENT_STORE_OP_STORE)
                        .initialLayout(VK_IMAGE_LAYOUT_GENERAL)
                        .finalLayout(VK_IMAGE_LAYOUT_GENERAL);
            }

            VkSubpassDescription.Buffer subpass = VkSubpassDescription.calloc(1, stack);
            subpass.get(0)
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                    .colorAttachmentCount(colours)
                    .pColorAttachments(colours == 0 ? null : colour.limit(colours));
            if (hasDepth) {
                subpass.get(0).pDepthStencilAttachment(VkAttachmentReference.calloc(stack)
                        .attachment(used)
                        .layout(VK_IMAGE_LAYOUT_GENERAL));
            }

            VkRenderPassCreateInfo info = VkRenderPassCreateInfo.calloc(stack)
                    .sType$Default()
                    .pAttachments(attachment)
                    .pSubpasses(subpass);

            LongBuffer pPass = stack.mallocLong(1);
            vkCreateRenderPass(ctx.device(), info, null, pPass);
            PASSES.put(key, pPass.get(0));
            PASS_INFO.put(pPass.get(0), new PassInfo(colours, samples));
            return pPass.get(0);
        }
    }

    static void blit(VkCommandBuffer cmd, ActiniumGLState.GLFramebuffer source, ActiniumGLState.GLFramebuffer destination,
                     int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        ActiniumGLState.GLTexture selected = readSource(source, false);
        ActiniumGLState.GLTexture sourceColour = selected != null ? selected : firstColour(colours(source));
        for (ActiniumGLState.GLTexture colour : colours(destination)) {
            if ((mask & 0x4000) != 0 && sourceColour != null && colour != null && sameKind(sourceColour, colour)) {
                copy(cmd, sourceColour, colour, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, filter, VK_IMAGE_ASPECT_COLOR_BIT);
            }
        }
        if ((mask & 0x500) != 0) {
            ActiniumGLState.GLTexture sourceDepth = depthTexture(source);
            ActiniumGLState.GLTexture destinationDepth = depthTexture(destination);
            if (sourceDepth != null && destinationDepth != null && sourceDepth.internalFormat == destinationDepth.internalFormat) {
                copy(cmd, sourceDepth, destinationDepth, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, 0x2600,
                        TextureUploader.aspect(sourceDepth.internalFormat)
                                & (((mask & 0x100) != 0 ? VK_IMAGE_ASPECT_DEPTH_BIT : 0) | ((mask & 0x400) != 0 ? VK_IMAGE_ASPECT_STENCIL_BIT : 0)));
            }
        }
    }

    static void resolve(VkCommandBuffer cmd, ActiniumGLState.GLTexture source, ActiniumGLState.GLTexture destination) {
        copy(cmd, source, destination, 0, 0, source.width, source.height, 0, 0, source.width, source.height, 0x2600,
                TextureUploader.aspect(source.internalFormat));
    }

    private static void copyMultisampled(VkCommandBuffer cmd, ActiniumGLState.GLTexture source, ActiniumGLState.GLTexture destination,
                                         int srcX, int srcY, int dstX, int dstY, int width, int height, int aspects) {
        boolean same = source.internalFormat == destination.internalFormat;
        boolean depth = TextureUploader.isDepth(source.internalFormat);
        if (source.samples == 1) {
            InternalDraws.spread(cmd, source, destination, srcX, srcY, dstX, dstY, width, height, aspects);
            return;
        }
        if (same && source.samples == destination.samples) {
            copyRegion(cmd, source, destination, srcX, srcY, dstX, dstY, width, height, aspects, false);
            return;
        }
        if (destination.samples == 1 && same) {
            if (!depth) {
                copyRegion(cmd, source, destination, srcX, srcY, dstX, dstY, width, height, aspects, true);
                return;
            }
            if (srcX == dstX && srcY == dstY && aspects == TextureUploader.aspect(source.internalFormat)) {
                DepthResolver.resolve(cmd, source, destination, srcX, srcY, width, height);
                return;
            }
        }
        ActiniumGLState.GLTexture single = scratch(VulkanBackend.require(), source);
        single.markUsed();
        if (depth) {
            DepthResolver.resolve(cmd, source, single, srcX, srcY, width, height);
        } else {
            copyRegion(cmd, source, single, srcX, srcY, srcX, srcY, width, height, aspects, true);
        }
        if (destination.samples > 1) {
            InternalDraws.spread(cmd, single, destination, srcX, srcY, dstX, dstY, width, height, aspects);
        } else {
            copy(cmd, single, destination, srcX, srcY, srcX + width, srcY + height, dstX, dstY, dstX + width, dstY + height, 0x2600, aspects);
        }
    }

    private static void copyRegion(VkCommandBuffer cmd, ActiniumGLState.GLTexture source, ActiniumGLState.GLTexture destination,
                                   int srcX, int srcY, int dstX, int dstY, int width, int height, int aspects, boolean resolve) {
        transition(cmd, source, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
        transition(cmd, destination, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageResolve.Buffer region = VkImageResolve.calloc(1, stack);
            region.srcSubresource().aspectMask(aspects).mipLevel(source.baseLevel).baseArrayLayer(source.baseLayer).layerCount(1);
            region.srcOffset().set(srcX, srcY, 0);
            region.dstSubresource().aspectMask(aspects).mipLevel(destination.baseLevel).baseArrayLayer(destination.baseLayer).layerCount(1);
            region.dstOffset().set(dstX, dstY, 0);
            region.extent().set(width, height, 1);
            if (resolve) {
                vkCmdResolveImage(cmd, source.vkImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        destination.vkImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
            } else {
                VkImageCopy.Buffer copy = VkImageCopy.calloc(1, stack);
                copy.srcSubresource(region.srcSubresource()).srcOffset(region.srcOffset())
                        .dstSubresource(region.dstSubresource()).dstOffset(region.dstOffset()).extent(region.extent());
                vkCmdCopyImage(cmd, source.vkImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        destination.vkImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, copy);
            }
        }
        transition(cmd, source, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        transition(cmd, destination, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    }

    record CopySide(ActiniumGLState.GLTexture plain, TypedTextures.Texture typed, int level) {
        int format() {
            return plain != null ? plain.internalFormat : typed.format();
        }

        int samples() {
            return plain != null ? plain.samples : typed.samples();
        }

        long image() {
            return plain != null ? plain.vkImage : typed.image();
        }

        int width() {
            return plain != null ? Math.max(1, plain.width >> level) : typed.levelWidth(level);
        }

        int height() {
            return plain != null ? Math.max(1, plain.height >> level) : typed.levelHeight(level);
        }

        int slices() {
            return plain != null ? 1 : typed.layerCount(level);
        }

        boolean volume() {
            return typed != null && typed.target == net.vulkanmod.gl.TypedImage.GL_TEXTURE_3D;
        }

        boolean line() {
            return typed != null && typed.oneDimensional();
        }

        boolean holds() {
            return image() != VK_NULL_HANDLE && level >= 0
                    && level < (plain == null ? typed.levels() : plain.borrowed ? 1 : plain.mipLevels);
        }

        void prepare(VkCommandBuffer cmd) {
            if (plain != null) {
                plain.markUsed();
                transition(cmd, plain, VK_IMAGE_LAYOUT_GENERAL);
            } else {
                typed.prepareTransfer(true);
            }
        }

        void finish(VkCommandBuffer cmd) {
            if (plain != null) {
                transition(cmd, plain, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            }
        }

        void describe(org.lwjgl.vulkan.VkImageSubresourceLayers layers, org.lwjgl.vulkan.VkOffset3D offset, int x, int y, int z, int depth) {
            layers.aspectMask(TextureUploader.aspect(format()))
                    .mipLevel(level + (plain != null ? plain.baseLevel : 0))
                    .baseArrayLayer(plain != null ? plain.baseLayer : volume() ? 0 : z)
                    .layerCount(volume() ? 1 : depth);
            offset.set(x, y, volume() ? z : 0);
        }
    }

    static boolean copyTexels(VkCommandBuffer cmd, CopySide source, int sourceX, int sourceY, int sourceZ,
                              CopySide destination, int destinationX, int destinationY, int destinationZ, int width, int height, int depth) {
        boolean compatible = source.format() == destination.format()
                || !TextureUploader.isDepth(source.format()) && !TextureUploader.isDepth(destination.format())
                && net.vulkanmod.gl.TypedImage.texelBytes(source.format()) == net.vulkanmod.gl.TypedImage.texelBytes(destination.format());
        if (!source.holds() || !destination.holds() || !compatible
                || source.samples() != destination.samples()) {
            return false;
        }
        int w = Math.min(width, Math.min(source.width() - sourceX, destination.width() - destinationX));
        int h = Math.min(height, Math.min(source.height() - sourceY, destination.height() - destinationY));
        int d = Math.min(depth, Math.min(source.slices() - sourceZ, destination.slices() - destinationZ));
        if (w <= 0 || h <= 0 || d <= 0 || Math.min(Math.min(sourceX, sourceY), sourceZ) < 0
                || Math.min(Math.min(destinationX, destinationY), destinationZ) < 0) {
            return true;
        }
        source.prepare(cmd);
        destination.prepare(cmd);
        TransferQueue.fullBarrier(cmd);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCopy.Buffer region = VkImageCopy.calloc(1, stack);
            source.describe(region.srcSubresource(), region.srcOffset(), sourceX, sourceY, sourceZ, d);
            destination.describe(region.dstSubresource(), region.dstOffset(), destinationX, destinationY, destinationZ, d);
            region.extent().set(w, h, source.volume() || destination.volume() ? d : 1);
            if (source.line() != destination.line()) {
                copyThroughBuffer(cmd, stack, source, destination, region.get(0), w, h, d);
            } else {
                vkCmdCopyImage(cmd, source.image(), VK_IMAGE_LAYOUT_GENERAL, destination.image(), VK_IMAGE_LAYOUT_GENERAL, region);
            }
        }
        TransferQueue.fullBarrier(cmd);
        source.finish(cmd);
        destination.finish(cmd);
        return true;
    }

    private static void copyThroughBuffer(VkCommandBuffer cmd, MemoryStack stack, CopySide source, CopySide destination,
                                          VkImageCopy region, int width, int height, int depth) {
        VulkanBackend ctx = VulkanBackend.require();
        ActiniumGLState.GLBuffer texels = new ActiniumGLState.GLBuffer(-10);
        BufferUploader.allocate(ctx, texels, (long) width * height * depth * net.vulkanmod.gl.TypedImage.texelBytes(source.format()));
        texels.markUsed();
        VkBufferImageCopy.Buffer part = VkBufferImageCopy.calloc(1, stack);
        part.imageSubresource(region.srcSubresource()).imageOffset(region.srcOffset());
        part.imageExtent().set(width, height, source.volume() ? depth : 1);
        vkCmdCopyImageToBuffer(cmd, source.image(), VK_IMAGE_LAYOUT_GENERAL, texels.vkBuffer, part);
        TransferQueue.fullBarrier(cmd);
        part.imageSubresource(region.dstSubresource()).imageOffset(region.dstOffset());
        part.imageExtent().set(width, height, destination.volume() ? depth : 1);
        vkCmdCopyBufferToImage(cmd, texels.vkBuffer, destination.image(), VK_IMAGE_LAYOUT_GENERAL, part);
        BufferUploader.destroy(ctx, texels);
    }

    private static int prepareCopy(VkCommandBuffer cmd, ActiniumGLState.GLTexture source, ActiniumGLState.GLTexture destination) {
        source.markUsed();
        destination.markUsed();
        if (source.vkImage == destination.vkImage) {
            transition(cmd, source, VK_IMAGE_LAYOUT_GENERAL);
            TransferQueue.fullBarrier(cmd);
            return VK_IMAGE_LAYOUT_GENERAL;
        }
        transition(cmd, source, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
        transition(cmd, destination, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        return VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    }

    private static void finishCopy(VkCommandBuffer cmd, ActiniumGLState.GLTexture source, ActiniumGLState.GLTexture destination) {
        if (source.vkImage == destination.vkImage) {
            TransferQueue.fullBarrier(cmd);
        }
        transition(cmd, source, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        transition(cmd, destination, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
    }

    private static void copy(VkCommandBuffer cmd, ActiniumGLState.GLTexture source, ActiniumGLState.GLTexture destination,
                             int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int filter, int aspects) {
        if (source == destination || aspects == 0) {
            return;
        }
        if (source.samples > 1 || destination.samples > 1) {
            int sx = clamp(Math.min(srcX0, srcX1), source.width);
            int sy = clamp(Math.min(srcY0, srcY1), source.height);
            int dx = clamp(Math.min(dstX0, dstX1), destination.width);
            int dy = clamp(Math.min(dstY0, dstY1), destination.height);
            int width = Math.min(Math.min(Math.abs(srcX1 - srcX0), source.width - sx), Math.min(Math.abs(dstX1 - dstX0), destination.width - dx));
            int height = Math.min(Math.min(Math.abs(srcY1 - srcY0), source.height - sy), Math.min(Math.abs(dstY1 - dstY0), destination.height - dy));
            if (width > 0 && height > 0) {
                source.markUsed();
                destination.markUsed();
                copyMultisampled(cmd, source, destination, sx, sy, dx, dy, width, height, aspects);
            }
            return;
        }
        int target = prepareCopy(cmd, source, destination);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
            region.srcSubresource().aspectMask(aspects).mipLevel(source.baseLevel).baseArrayLayer(source.baseLayer).layerCount(1);
            region.srcOffsets(0).set(clamp(srcX0, source.width), clamp(srcY0, source.height), source.slice);
            region.srcOffsets(1).set(clamp(srcX1, source.width), clamp(srcY1, source.height), source.slice + 1);
            region.dstSubresource().aspectMask(aspects).mipLevel(destination.baseLevel).baseArrayLayer(destination.baseLayer).layerCount(1);
            region.dstOffsets(0).set(clamp(dstX0, destination.width), clamp(dstY0, destination.height), destination.slice);
            region.dstOffsets(1).set(clamp(dstX1, destination.width), clamp(dstY1, destination.height), destination.slice + 1);
            boolean linear = filter == 0x2601 && aspects == VK_IMAGE_ASPECT_COLOR_BIT && net.vulkanmod.gl.TypedImage.kindOf(source.internalFormat) == 'f';
            vkCmdBlitImage(cmd, source.vkImage, source.currentLayout, destination.vkImage, target, region,
                    linear ? VK_FILTER_LINEAR : VK_FILTER_NEAREST);
        }
        finishCopy(cmd, source, destination);
    }

    static void copyImage(VkCommandBuffer cmd, ActiniumGLState.GLTexture source, int sourceLevel,
                          ActiniumGLState.GLTexture destination, int destinationLevel, int sourceX, int sourceY, int destinationX, int destinationY, int width, int height) {
        if (source == null || destination == null || source.samples > 1 || destination.samples > 1 || source.vkImage == VK_NULL_HANDLE
                || destination.vkImage == VK_NULL_HANDLE) {
            return;
        }
        if (source.vkImage == destination.vkImage && source.baseLayer == destination.baseLayer
                && source.baseLevel + sourceLevel == destination.baseLevel + destinationLevel) {
            return;
        }
        int w = Math.min(width, Math.min(Math.max(1, source.width >> sourceLevel) - sourceX,
                Math.max(1, destination.width >> destinationLevel) - destinationX));
        int h = Math.min(height, Math.min(Math.max(1, source.height >> sourceLevel) - sourceY,
                Math.max(1, destination.height >> destinationLevel) - destinationY));
        if (w <= 0 || h <= 0 || sourceX < 0 || sourceY < 0 || destinationX < 0 || destinationY < 0) {
            return;
        }
        int target = prepareCopy(cmd, source, destination);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCopy.Buffer region = VkImageCopy.calloc(1, stack);
            region.srcSubresource().aspectMask(TextureUploader.aspect(source.internalFormat)).mipLevel(source.baseLevel + sourceLevel)
                    .baseArrayLayer(source.baseLayer).layerCount(1);
            region.srcOffset().set(sourceX, sourceY, source.slice);
            region.dstSubresource().aspectMask(TextureUploader.aspect(destination.internalFormat)).mipLevel(destination.baseLevel + destinationLevel)
                    .baseArrayLayer(destination.baseLayer).layerCount(1);
            region.dstOffset().set(destinationX, destinationY, destination.slice);
            region.extent().set(w, h, 1);
            if (source.internalFormat == destination.internalFormat && oneDimensional(source) == oneDimensional(destination)) {
                vkCmdCopyImage(cmd, source.vkImage, source.currentLayout, destination.vkImage, target, region);
            } else if (!TextureUploader.isDepth(source.internalFormat) && !TextureUploader.isDepth(destination.internalFormat)
                    && sameKind(source, destination)) {
                VkImageBlit.Buffer blit = VkImageBlit.calloc(1, stack);
                blit.srcSubresource().set(region.srcSubresource());
                blit.srcOffsets(0).set(sourceX, sourceY, source.slice);
                blit.srcOffsets(1).set(sourceX + w, sourceY + h, source.slice + 1);
                blit.dstSubresource().set(region.dstSubresource());
                blit.dstOffsets(0).set(destinationX, destinationY, destination.slice);
                blit.dstOffsets(1).set(destinationX + w, destinationY + h, destination.slice + 1);
                vkCmdBlitImage(cmd, source.vkImage, source.currentLayout, destination.vkImage, target, blit, VK_FILTER_NEAREST);
            }
        }
        finishCopy(cmd, source, destination);
    }

    static boolean sameKind(ActiniumGLState.GLTexture a, ActiniumGLState.GLTexture b) {
        return net.vulkanmod.gl.TypedImage.kindOf(a.internalFormat) == net.vulkanmod.gl.TypedImage.kindOf(b.internalFormat);
    }

    private static boolean oneDimensional(ActiniumGLState.GLTexture texture) {
        return texture.owner != null && texture.owner.oneDimensional();
    }

    private static final Map<Integer, ActiniumGLState.GLTexture> SCRATCH = new HashMap<>();

    static ActiniumGLState.GLTexture scratch(VulkanBackend ctx, ActiniumGLState.GLTexture like) {
        ActiniumGLState.GLTexture texture = SCRATCH.computeIfAbsent(like.internalFormat, unused -> new ActiniumGLState.GLTexture(-9));
        TextureUploader.resolveTarget(ctx, texture, like);
        return texture;
    }

    static ActiniumGLState.GLTexture readSource(ActiniumGLState.GLFramebuffer framebuffer, boolean depth) {
        if (framebuffer == null) {
            return null;
        }
        if (depth) {
            return depthTexture(framebuffer);
        }
        ActiniumGLState state = ActiniumGLState.get();
        int buffer = framebuffer.readBuffer;
        int name = buffer == GLConstants.GL_COLOR_ATTACHMENT0 || buffer == 0 ? framebuffer.colorTexture
                : buffer > GLConstants.GL_COLOR_ATTACHMENT0 && buffer <= GLConstants.GL_COLOR_ATTACHMENT0 + 7
                ? framebuffer.extraColorTextures[buffer - GLConstants.GL_COLOR_ATTACHMENT0 - 1] : framebuffer.colorTexture;
        ActiniumGLState.GLTexture texture = name == 0 ? null : state.texture(name);
        return texture == null || texture.vkImageView == VK_NULL_HANDLE ? null : texture;
    }

    static long attachmentViewOf(ActiniumGLState.GLTexture texture) {
        return texture.attachmentView != VK_NULL_HANDLE ? texture.attachmentView : texture.vkImageView;
    }

    static void generateMipmaps(VkCommandBuffer cmd, ActiniumGLState.GLTexture texture) {
        if (texture.vkImage == VK_NULL_HANDLE || texture.mipLevels < 2) {
            return;
        }
        texture.markUsed();
        int restore = texture.storageGeneral ? VK_IMAGE_LAYOUT_GENERAL : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
        transition(cmd, texture, VK_IMAGE_LAYOUT_GENERAL);
        int aspect = TextureUploader.aspect(texture.internalFormat);
        int filter = TextureUploader.isDepth(texture.internalFormat) ? VK_FILTER_NEAREST : VK_FILTER_LINEAR;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int w = texture.width;
            int h = texture.height;
            for (int level = 1; level < texture.mipLevels; level++) {
                int nw = Math.max(1, w / 2);
                int nh = Math.max(1, h / 2);
                VkImageBlit.Buffer blit = VkImageBlit.calloc(1, stack);
                blit.srcSubresource().aspectMask(aspect).mipLevel(level - 1).baseArrayLayer(0).layerCount(1);
                blit.srcOffsets(0).set(0, 0, 0);
                blit.srcOffsets(1).set(w, h, 1);
                blit.dstSubresource().aspectMask(aspect).mipLevel(level).baseArrayLayer(0).layerCount(1);
                blit.dstOffsets(0).set(0, 0, 0);
                blit.dstOffsets(1).set(nw, nh, 1);
                vkCmdBlitImage(cmd, texture.vkImage, VK_IMAGE_LAYOUT_GENERAL, texture.vkImage, VK_IMAGE_LAYOUT_GENERAL, blit, filter);
                org.lwjgl.vulkan.VkMemoryBarrier.Buffer barrier = org.lwjgl.vulkan.VkMemoryBarrier.calloc(1, stack).sType$Default()
                        .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT).dstAccessMask(VK_ACCESS_TRANSFER_READ_BIT | VK_ACCESS_SHADER_READ_BIT);
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                        0, barrier, null, null);
                w = nw;
                h = nh;
            }
        }
        if (restore != VK_IMAGE_LAYOUT_GENERAL) {
            transition(cmd, texture, restore);
        }
    }

    private static void keepGeneral(VkCommandBuffer cmd, ActiniumGLState.GLTexture texture) {
        if (texture == null) {
            return;
        }
        texture.markUsed();
        texture.storageGeneral = true;
        transition(cmd, texture, VK_IMAGE_LAYOUT_GENERAL);
    }

    private static int clamp(int value, int max) {
        return Math.max(0, Math.min(value, max));
    }

    static void transition(VkCommandBuffer cmd, ActiniumGLState.GLTexture texture, int requested) {
        int layout = texture != null && texture.storageGeneral && requested == VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL
                ? VK_IMAGE_LAYOUT_GENERAL : requested;
        if (texture == null || texture.vkImage == VK_NULL_HANDLE || texture.currentLayout == layout) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack)
                    .sType$Default()
                    .oldLayout(texture.currentLayout)
                    .newLayout(layout)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(texture.vkImage)
                    .srcAccessMask(VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT
                            | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT)
                    .dstAccessMask(switch (layout) {
                        case VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL -> VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
                        case VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL ->
                                VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT;
                        case VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL -> VK_ACCESS_TRANSFER_READ_BIT;
                        case VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL -> VK_ACCESS_TRANSFER_WRITE_BIT;
                        default -> VK_ACCESS_SHADER_READ_BIT;
                    });
            barrier.subresourceRange()
                    .aspectMask(TextureUploader.aspect(texture.internalFormat))
                    .baseMipLevel(texture.baseLevel).levelCount(texture.borrowed ? 1 : VK_REMAINING_MIP_LEVELS)
                    .baseArrayLayer(texture.baseLayer).layerCount(texture.volume ? 1 : Math.max(1, texture.layers));

            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                    0, null, null, barrier);
            texture.currentLayout = layout;
        }
    }

    static void forgetView(long view) {
        if (view == VK_NULL_HANDLE) {
            return;
        }
        VulkanBackend ctx = VulkanBackend.get();
        for (ArrayDeque<Target> targets : CACHE.values()) {
            targets.removeIf(target -> {
                boolean uses = target.depthView() == view;
                for (long colour : target.views()) {
                    uses |= colour == view;
                }
                if (!uses) {
                    return false;
                }
                long framebuffer = target.framebuffer();
                if (ctx != null) {
                    DeferredDestroy.run(() -> vkDestroyFramebuffer(ctx.device(), framebuffer, null));
                }
                return true;
            });
        }
    }

    static void forget(int name) {
        VulkanBackend ctx = VulkanBackend.get();
        ArrayDeque<Target> targets = CACHE.remove(name);
        if (targets == null || ctx == null) {
            return;
        }
        for (Target target : targets) {
            DeferredDestroy.run(() -> vkDestroyFramebuffer(ctx.device(), target.framebuffer(), null));
        }
    }

    static void destroy(VulkanBackend ctx) {
        SCRATCH.values().forEach(TextureUploader::release);
        SCRATCH.clear();
        for (ArrayDeque<Target> targets : CACHE.values()) {
            for (Target target : targets) {
                vkDestroyFramebuffer(ctx.device(), target.framebuffer(), null);
            }
        }
        CACHE.clear();
        for (long pass : PASSES.values()) {
            vkDestroyRenderPass(ctx.device(), pass, null);
        }
        PASSES.clear();
        PASS_INFO.clear();
    }
}
