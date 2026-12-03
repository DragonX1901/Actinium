package net.vulkanmod.gl;

import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.VRenderSystem;
import net.vulkanmod.vulkan.framebuffer.Framebuffer;
import net.vulkanmod.vulkan.framebuffer.RenderPass;
import net.vulkanmod.vulkan.texture.ImageUtil;
import net.vulkanmod.vulkan.texture.VulkanImage;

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
   int[] drawBuffers = {36064};
   VulkanImage depthAttachment;
   boolean needsUpdate;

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
            Renderer.setInvertedViewport(0, 0, viewWidth, viewHeight);
            Renderer.setScissor(0, 0, viewWidth, viewHeight);
            VRenderSystem.disableCull();
         }

         boundFramebuffer = glFramebuffer;
      }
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

         boundFramebuffer.cleanUp(true);
         boundFramebuffer = null;
      }
   }

   public static void framebufferTexture2D(int target, int attachment, int texTarget, int texture, int level) {
      if ((attachment < 36064 || attachment > 36071) && attachment != 36096) {
         throw new UnsupportedOperationException();
      }

      if (texTarget != 3553) {
         throw new UnsupportedOperationException();
      }

      if (level != 0) {
         throw new UnsupportedOperationException();
      }

      boundFramebuffer.setAttachmentTexture(attachment, texture);
      boundFramebuffer.create();
      if (boundFramebuffer.framebuffer != null) {
         beginRendering(boundFramebuffer);
      }
   }

   public static void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
      if (boundFramebuffer != null) {
         boundFramebuffer.setAttachmentRenderbuffer(attachment, renderbuffer);
         boundFramebuffer.create();
         if (boundFramebuffer.framebuffer != null) {
            beginRendering(boundFramebuffer);
         }
      }
   }

   public static boolean isKnown(int id) {
      return id == 0 || map.containsKey(id);
   }

   public static void glBlitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
      VkGlFramebuffer source = readFramebuffer != null ? readFramebuffer : boundFramebuffer;
      VkGlFramebuffer target = boundFramebuffer;
      if (source == null || target == null || source == target) {
         return;
      }

      if ((mask & 0x4000) != 0 && source.colorAttachment != null && target.colorAttachment != null) {
         ImageUtil.blitRegion(source.colorAttachment, target.colorAttachment, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1,
               filter == 9729 ? 1 : 0);
      }

      if ((mask & 0x100) != 0 && source.depthAttachment != null && target.depthAttachment != null
            && source.depthAttachment.format == target.depthAttachment.format) {
         ImageUtil.blitRegion(source.depthAttachment, target.depthAttachment, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, 0);
      }

      if (target.framebuffer != null) {
         beginRendering(target);
      }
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
            this.setColorAttachment(image);
            break;
         case 36096:
            this.setDepthAttachment(image);
            break;
         default:
            if (attachment > 36064 && attachment <= 36071) {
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
      if (boundFramebuffer != null && !java.util.Arrays.equals(boundFramebuffer.drawBuffers, buffers)) {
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
         if (this.framebuffer != null) {
            this.cleanUp(false);
         }

         boolean hasDepthImage = depthImage != null;
         this.framebuffer = Framebuffer.builder(first, depthImage)
            .setColorSlots(java.util.Arrays.copyOf(slots, used))
            .build();
         RenderPass.Builder builder = RenderPass.builder(this.framebuffer);
         if (builder.getColorAttachmentInfo() != null) {
            builder.getColorAttachmentInfo().setLoadOp(0).setFinalLayout(5);
         }
         if (hasDepthImage) {
            builder.getDepthAttachmentInfo().setOps(0, 0);
         }

         this.renderPass = builder.build();
         this.needsUpdate = false;
      }
   }

   public Framebuffer getFramebuffer() {
      return this.framebuffer;
   }

   public RenderPass getRenderPass() {
      return this.renderPass;
   }

   void cleanUp(boolean freeAttachments) {
      if (this.framebuffer != null) {
         this.framebuffer.cleanUp(freeAttachments);
         this.renderPass.cleanUp();
      }

      this.framebuffer = null;
      this.renderPass = null;
   }
}
