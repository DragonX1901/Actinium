package net.vulkanmod.gl;

import com.mojang.blaze3d.platform.GlStateManager;
import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.actinium.interop.PixelTransfer;
import net.minecraft.client.Minecraft;
import net.vulkanmod.interfaces.ScreenTarget;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.framebuffer.Framebuffer;
import net.vulkanmod.vulkan.framebuffer.RenderPass;
import net.vulkanmod.vulkan.texture.ImageUtil;
import net.vulkanmod.vulkan.texture.VulkanImage;
import org.lwjgl.system.MemoryUtil;

public class VkGlFramebuffer {
   private static int idCounter = 1;
   private static final Int2ReferenceOpenHashMap<VkGlFramebuffer> map = new Int2ReferenceOpenHashMap();
   private static VkGlFramebuffer boundFramebuffer;
   private static VkGlFramebuffer readFramebuffer;
   public final int id;
   Framebuffer framebuffer;
   RenderPass renderPass;
   VulkanImage colorAttachment;
   final VulkanImage[] extraColorAttachments = new VulkanImage[7];
   private final int[] attachmentNames = new int[9];
   int[] drawBuffers = {36064};
   VulkanImage depthAttachment;
   boolean needsUpdate;
   private boolean topDown;
   private final Map<List<VulkanImage>, Target> targets = new HashMap<>();

   private record Target(Framebuffer framebuffer, RenderPass renderPass) {
      void destroy(boolean freeAttachments) {
         this.framebuffer.cleanUp(freeAttachments);
         this.renderPass.cleanUp();
      }
   }

   public static void resetBoundFramebuffer() {
      boundFramebuffer = null;
   }

   public static void beginRendering(VkGlFramebuffer glFramebuffer) {
      if (Renderer.isRecording()) {
         boolean begunRendering = glFramebuffer.beginRendering();
         if (begunRendering) {
            Framebuffer framebuffer = glFramebuffer.framebuffer;
            int viewWidth = framebuffer.getWidth();
            int viewHeight = framebuffer.getHeight();
            if (glFramebuffer.holdsTopDownImage()) {
               Renderer.setViewportState(0, 0, viewWidth, viewHeight);
            } else {
               Renderer.setInvertedViewport(0, 0, viewWidth, viewHeight);
            }

            Renderer.resetScissor();
         }

         boundFramebuffer = glFramebuffer;
         glFramebuffer.topDown = glFramebuffer.holdsTopDownImage();
      }
   }

   public static void viewport(int x, int y, int width, int height) {
      if (isMain(boundFramebuffer) || boundFramebuffer.holdsTopDownImage()) {
         GlStateManager._viewport(x, targetHeight() - y - height, width, height);
      } else {
         Renderer.setInvertedViewport(x, y, width, height);
      }
   }

   public static int viewportY() {
      int y = GlStateManager.Viewport.y();
      int height = GlStateManager.Viewport.height();
      return height < 0 ? y + height : targetHeight() - y - height;
   }

   private static int targetHeight() {
      if (isMain(boundFramebuffer)) {
         return Renderer.getInstance().getMainPass().getMainFramebuffer().getHeight();
      }

      return boundFramebuffer.framebuffer != null ? boundFramebuffer.framebuffer.getHeight() : Math.abs(GlStateManager.Viewport.height());
   }

   public static void viewportChanged(int height) {
      if (boundFramebuffer != null) {
         boundFramebuffer.topDown = height > 0;
      }
   }

   public static void setTopDown(boolean topDown) {
      if (boundFramebuffer != null) {
         boundFramebuffer.topDown = topDown;
      }
   }

   public boolean isTopDown() {
      return this.topDown;
   }

   public static int topDownHeight() {
      if (isMain(boundFramebuffer)) {
         return Renderer.getInstance().getMainPass().getMainFramebuffer().getHeight();
      }

      return boundFramebuffer.topDown && boundFramebuffer.framebuffer != null ? boundFramebuffer.framebuffer.getHeight() : 0;
   }

   public static void markDrawn() {
      if (!isMain(boundFramebuffer)) {
         boundFramebuffer.markAttachments();
      }
   }

   private void markAttachments() {
      if (this.colorAttachment != null) {
         this.colorAttachment.topDown = this.topDown;
      }

      if (this.depthAttachment != null) {
         this.depthAttachment.topDown = this.topDown;
      }

      for (VulkanImage image : this.extraColorAttachments) {
         if (image != null) {
            image.topDown = this.topDown;
         }
      }
   }

   private static boolean isMain(VkGlFramebuffer framebuffer) {
      if (framebuffer == null) {
         return true;
      }
      // Mods such as Vista swap the main render target for a canvas of their own, which is not the screen.
      RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
      return framebuffer.id == main.frameBufferId && ScreenTarget.isScreen(main);
   }

   private boolean holdsTopDownImage() {
      return this.depthAttachment != null && this.depthAttachment.topDown || this.colorAttachment != null && this.colorAttachment.topDown;
   }

   private static VulkanImage colorOf(VkGlFramebuffer framebuffer) {
      return isMain(framebuffer) ? Renderer.getInstance().getMainPass().getMainFramebuffer().getColorAttachment() : framebuffer.colorAttachment;
   }

   private static VulkanImage depthOf(VkGlFramebuffer framebuffer) {
      return isMain(framebuffer) ? Renderer.getInstance().getMainPass().getMainFramebuffer().getDepthAttachment() : framebuffer.depthAttachment;
   }

   public static void readPixels(int x, int y, int width, int height, int format, int type, long pixels) {
      VkGlFramebuffer source = readFramebuffer;
      VulkanImage image = format == 6402 ? depthOf(source) : colorOf(source);
      if (image == null || width <= 0 || height <= 0) {
         return;
      }

      boolean flip = isMain(source) || source.topDown;
      ByteBuffer whole = MemoryUtil.memAlloc(ImageUtil.downloadSize(image, 0));
      int texel = whole.capacity() / (image.width * image.height);
      ByteBuffer region = MemoryUtil.memCalloc(width * height * texel);
      try {
         ImageUtil.downloadTexture(image, 0, MemoryUtil.memAddress(whole));
         int left = Math.max(0, -x);
         int columns = Math.min(width, image.width - x) - left;
         for (int row = 0; row < height && columns > 0; row++) {
            int line = flip ? image.height - 1 - (y + row) : y + row;
            if (line >= 0 && line < image.height) {
               MemoryUtil.memCopy(MemoryUtil.memAddress(whole) + ((long)line * image.width + x + left) * texel,
                  MemoryUtil.memAddress(region) + ((long)row * width + left) * texel, (long)columns * texel);
            }
         }

         PixelTransfer.fromImage(image.format, region, width, height, format, type, pixels);
      } finally {
         MemoryUtil.memFree(region);
         MemoryUtil.memFree(whole);
      }
   }

   public static void copyToTexture(VulkanImage target, int targetX, int targetY, int x, int y, int width, int height) {
      VkGlFramebuffer source = readFramebuffer;
      if (target == null || !Renderer.isRecording()) {
         return;
      }

      VulkanImage image = VulkanImage.isDepthFormat(target.format) ? depthOf(source) : colorOf(source);
      if (image == null || image == target || VulkanImage.isDepthFormat(target.format) && image.format != target.format) {
         return;
      }

      int left = Math.max(0, Math.max(-x, -targetX));
      int bottom = Math.max(0, Math.max(-y, -targetY));
      int columns = Math.min(width, Math.min(image.width - x, target.width - targetX));
      int rows = Math.min(height, Math.min(image.height - y, target.height - targetY));
      if (columns <= left || rows <= bottom) {
         return;
      }

      boolean flip = isMain(source) || source.topDown;
      VkGlFramebuffer previous = boundFramebuffer;
      int[] viewport = {GlStateManager.Viewport.x(), GlStateManager.Viewport.y(), GlStateManager.Viewport.width(), GlStateManager.Viewport.height()};
      ImageUtil.blitRegion(image, target, x + left, flip ? y + bottom : image.height - y - bottom, x + columns, flip ? y + rows : image.height - y - rows,
         targetX + left, target.height - targetY - bottom, targetX + columns, target.height - targetY - rows, 0);
      if (previous != null && previous.framebuffer != null) {
         beginRendering(previous);
      } else {
         Renderer.getInstance().getMainPass().rebindMainTarget();
      }

      GlStateManager._viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
   }

   public static int genFramebufferId() {
      int id = idCounter;
      map.put(id, new VkGlFramebuffer(id));
      idCounter++;
      return id;
   }

   public static void bindFramebuffer(int target, int id) {
      if (id == 0) {
         if (target == 36008) {
            readFramebuffer = null;
            return;
         }

         Renderer.getInstance().endRenderPass();
         if (Renderer.isRecording()) {
            Renderer.getInstance().getMainPass().rebindMainTarget();
         }

         boundFramebuffer = null;
         if (target == 36160) {
            readFramebuffer = null;
         }
      } else {
         VkGlFramebuffer glFramebuffer = (VkGlFramebuffer)map.get(id);
         if (glFramebuffer == null) {
            throw new NullPointerException("No Framebuffer with ID: %d ".formatted(id));
         }

         if (glFramebuffer.needsUpdate) {
            glFramebuffer.create();
         }

         switch (target) {
            case 36008:
               readFramebuffer = glFramebuffer;
               break;
            case 36160:
               readFramebuffer = glFramebuffer;
            case 36009:
               if (glFramebuffer.framebuffer != null) {
                  beginRendering(glFramebuffer);
               }

               boundFramebuffer = glFramebuffer;
         }
      }
   }

   public static void deleteFramebuffer(int id) {
      if (id != 0) {
         boundFramebuffer = (VkGlFramebuffer)map.remove(id);
         if (boundFramebuffer == null) {
            throw new NullPointerException("bound framebuffer is null");
         }

         if (readFramebuffer == boundFramebuffer) {
            readFramebuffer = null;
         }

         boundFramebuffer.cleanUp(true);
         boundFramebuffer = null;
      }
   }

   public static void framebufferTexture2D(int target, int attachment, int texTarget, int texture, int level) {
      if (attachment == 36128) {
         return;
      }

      if ((attachment < 36064 || attachment > 36071) && attachment != 36096 && attachment != 33306) {
         throw new UnsupportedOperationException();
      }

      if (texTarget != 3553) {
         throw new UnsupportedOperationException();
      }

      if (level != 0) {
         throw new UnsupportedOperationException();
      }

      boundFramebuffer.setAttachmentTexture(attachment, texture);
      boundFramebuffer.attachmentNames[slot(attachment)] = texture;
      boundFramebuffer.create();
      if (boundFramebuffer.framebuffer != null) {
         beginRendering(boundFramebuffer);
      }
   }

   public static void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
      if (boundFramebuffer != null) {
         boundFramebuffer.setAttachmentRenderbuffer(attachment, renderbuffer);
         boundFramebuffer.attachmentNames[slot(attachment)] = -renderbuffer;
         boundFramebuffer.create();
         if (boundFramebuffer.framebuffer != null) {
            beginRendering(boundFramebuffer);
         }
      }
   }

   private static int slot(int attachment) {
      return attachment >= 36064 && attachment <= 36071 ? attachment - 36064 : 8;
   }

   public static int attachmentName(int target, int attachment) {
      VkGlFramebuffer framebuffer = target == 36008 ? readFramebuffer : boundFramebuffer;
      return framebuffer != null ? framebuffer.attachmentNames[slot(attachment)] : 0;
   }

   public static VulkanImage attachmentImage(int target, int attachment) {
      VkGlFramebuffer framebuffer = target == 36008 ? readFramebuffer : boundFramebuffer;
      return framebuffer == null ? null : slot(attachment) == 8 ? framebuffer.depthAttachment : framebuffer.attachmentFor(attachment);
   }

   public static boolean isKnown(int id) {
      return id == 0 || map.containsKey(id);
   }

   public static void glBlitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
      VkGlFramebuffer source = readFramebuffer;
      VkGlFramebuffer target = boundFramebuffer;
      if (source == target || isMain(source) && isMain(target) || !Renderer.isRecording()) {
         return;
      }

      if ((mask & 0x4000) != 0) {
         blitImage(colorOf(source), colorOf(target), srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, filter == 9729 ? 1 : 0);
      }

      VulkanImage sourceDepth = depthOf(source);
      VulkanImage targetDepth = depthOf(target);
      if ((mask & 0x100) != 0 && sourceDepth != null && targetDepth != null && sourceDepth.format == targetDepth.format) {
         blitImage(sourceDepth, targetDepth, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, 0);
      }

      if (isMain(target)) {
         Renderer.getInstance().getMainPass().rebindMainTarget();
      } else if (target.framebuffer != null) {
         beginRendering(target);
      }
   }

   private static void blitImage(VulkanImage source, VulkanImage target, int srcX0, int srcY0, int srcX1, int srcY1,
                                 int dstX0, int dstY0, int dstX1, int dstY1, int filter) {
      if (source == null || target == null) {
         return;
      }

      if (source.samples > 1) {
         target.topDown = source.topDown;
      }

      ImageUtil.blitRegion(source, target, srcX0, fromTop(source, srcY0), srcX1, fromTop(source, srcY1),
         dstX0, fromTop(target, dstY0), dstX1, fromTop(target, dstY1), filter);
   }

   private static int fromTop(VulkanImage image, int y) {
      return image.topDown ? y : image.height - y;
   }

   public static int glCheckFramebufferStatus(int target) {
      return 36053;
   }

   public static VkGlFramebuffer getBoundFramebuffer() {
      return boundFramebuffer;
   }

   public static VkGlFramebuffer getFramebuffer(int id) {
      return (VkGlFramebuffer)map.get(id);
   }

   VkGlFramebuffer(int i) {
      this.id = i;
   }

   boolean beginRendering() {
      return Renderer.getInstance().beginRenderPass(this.renderPass, this.framebuffer);
   }

   public void setAttachmentTexture(int attachment, int id) {
      VkGlTexture vkGlTexture = VkGlTexture.getTexture(id);
      if (vkGlTexture == null) {
         throw new NullPointerException(String.format("Texture %d is null", id));
      }

      this.setAttachmentImage(attachment, vkGlTexture.getVulkanImage());
   }

   public void setAttachmentRenderbuffer(int attachment, int id) {
      VkGlRenderbuffer renderbuffer = VkGlRenderbuffer.getRenderbuffer(id);
      if (renderbuffer == null) {
         throw new NullPointerException(String.format("Texture %d is null", id));
      }

      this.setAttachmentImage(attachment, renderbuffer.getVulkanImage());
   }

   public void setAttachmentImage(int attachment, VulkanImage image) {
      if (image == null) {
         throw new NullPointerException("Image is null");
      }

      switch (attachment) {
         case 36064:
            this.forget(this.colorAttachment, image);
            this.setColorAttachment(image);
            break;
         case 36096:
         case 33306:
            this.forget(this.depthAttachment, image);
            this.setDepthAttachment(image);
            break;
         case 36128:
            return;
         default:
            if (attachment > 36064 && attachment <= 36071) {
               this.forget(this.extraColorAttachments[attachment - 36065], image);
               this.extraColorAttachments[attachment - 36065] = image;
               break;
            }

            throw new IllegalStateException("Unexpected value: " + attachment);
      }

      this.needsUpdate = true;
   }

   void setColorAttachment(VulkanImage image) {
      this.colorAttachment = image;
   }

   void setDepthAttachment(VulkanImage image) {
      this.depthAttachment = image;
   }

   public static void drawBuffers(int[] buffers) {
      if (boundFramebuffer != null && !Arrays.equals(boundFramebuffer.drawBuffers, buffers)) {
         boundFramebuffer.drawBuffers = buffers.clone();
         boundFramebuffer.create();
         if (boundFramebuffer.framebuffer != null) {
            beginRendering(boundFramebuffer);
         }
      }
   }

   private VulkanImage attachmentFor(int buffer) {
      if (buffer == 36064) {
         return this.colorAttachment;
      }

      return buffer > 36064 && buffer <= 36071 ? this.extraColorAttachments[buffer - 36065] : null;
   }

   public void create() {
      VulkanImage[] slots = new VulkanImage[this.drawBuffers.length];
      VulkanImage first = null;
      int used = 0;
      for (int i = 0; i < slots.length; i++) {
         VulkanImage image = this.attachmentFor(this.drawBuffers[i]);
         if (image != null && first != null && (image.width != first.width || image.height != first.height || image.samples != first.samples)) {
            image = null;
         }

         if (image != null) {
            first = first == null ? image : first;
            slots[i] = image;
            used = i + 1;
         }
      }

      VulkanImage depthImage = this.depthAttachment;
      if (depthImage != null && first != null && (depthImage.width != first.width || depthImage.height != first.height || depthImage.samples != first.samples)) {
         depthImage = null;
      }

      if (first != null || depthImage != null) {
         List<VulkanImage> images = new ArrayList<>(Arrays.asList(slots).subList(0, used));
         images.add(depthImage);
         Target target = this.targets.get(images);
         if (target == null) {
            target = createTarget(Arrays.copyOf(slots, used), first, depthImage);
            this.targets.put(images, target);
         }

         this.framebuffer = target.framebuffer;
         this.renderPass = target.renderPass;
         this.needsUpdate = false;
      }
   }

   private static Target createTarget(VulkanImage[] slots, VulkanImage first, VulkanImage depthImage) {
      Framebuffer framebuffer = Framebuffer.builder(first, depthImage).setColorSlots(slots).build();
      RenderPass.Builder builder = RenderPass.builder(framebuffer);
      if (builder.getColorAttachmentInfo() != null) {
         builder.getColorAttachmentInfo().setLoadOp(0).setFinalLayout(5);
      }

      if (depthImage != null) {
         builder.getDepthAttachmentInfo().setOps(0, 0);
      }

      return new Target(framebuffer, builder.build());
   }

   /**
    * GL attaches the texture, not its storage: when a texture is given new storage,
    * every framebuffer holding it draws into the new one from then on.
    */
   static void textureReallocated(VulkanImage previous, VulkanImage replacement) {
      if (previous == null || replacement == null || previous == replacement) {
         return;
      }

      for (VkGlFramebuffer glFramebuffer : map.values()) {
         boolean changed = false;
         if (glFramebuffer.colorAttachment == previous) {
            glFramebuffer.colorAttachment = replacement;
            changed = true;
         }

         if (glFramebuffer.depthAttachment == previous) {
            glFramebuffer.depthAttachment = replacement;
            changed = true;
         }

         for (int i = 0; i < glFramebuffer.extraColorAttachments.length; i++) {
            if (glFramebuffer.extraColorAttachments[i] == previous) {
               glFramebuffer.extraColorAttachments[i] = replacement;
               changed = true;
            }
         }

         if (changed) {
            glFramebuffer.forget(previous, replacement);
            glFramebuffer.framebuffer = null;
            glFramebuffer.renderPass = null;
            glFramebuffer.create();
         }
      }
   }

   private void forget(VulkanImage previous, VulkanImage replacement) {
      if (previous == null || previous == replacement) {
         return;
      }

      this.targets.entrySet().removeIf(entry -> {
         if (!entry.getKey().contains(previous)) {
            return false;
         }

         entry.getValue().destroy(false);
         return true;
      });
   }

   public Framebuffer getFramebuffer() {
      return this.framebuffer;
   }

   public RenderPass getRenderPass() {
      return this.renderPass;
   }

   public void cleanUp(boolean freeAttachments) {
      for (Target target : this.targets.values()) {
         target.destroy(freeAttachments && target.framebuffer == this.framebuffer);
      }

      this.targets.clear();
      this.framebuffer = null;
      this.renderPass = null;
   }
}
