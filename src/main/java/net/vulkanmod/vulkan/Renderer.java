package net.vulkanmod.vulkan;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.platform.GlStateManager;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.vulkanmod.Initializer;
import net.vulkanmod.gl.VkGlFramebuffer;
import net.vulkanmod.mixin.window.WindowAccessor;
import net.vulkanmod.render.chunk.WorldRenderer;
import net.vulkanmod.render.chunk.buffer.UploadManager;
import net.vulkanmod.render.profiling.GpuTimer;
import net.vulkanmod.render.profiling.Profiler;
import net.vulkanmod.render.shader.PipelineManager;
import net.vulkanmod.render.texture.ImageUploadHelper;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.framebuffer.Framebuffer;
import net.vulkanmod.vulkan.framebuffer.RenderPass;
import net.vulkanmod.vulkan.framebuffer.SwapChain;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.pass.DefaultMainPass;
import net.vulkanmod.vulkan.pass.MainPass;
import net.vulkanmod.vulkan.queue.CommandPool;
import net.vulkanmod.vulkan.queue.TransferQueue;
import net.vulkanmod.vulkan.shader.GraphicsPipeline;
import net.vulkanmod.vulkan.shader.Pipeline;
import net.vulkanmod.vulkan.shader.PipelineState;
import net.vulkanmod.vulkan.shader.Uniforms;
import net.vulkanmod.vulkan.shader.layout.PushConstants;
import net.vulkanmod.vulkan.texture.VTextureSelector;
import net.vulkanmod.vulkan.texture.VulkanImage;
import net.vulkanmod.vulkan.util.VkResult;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkClearAttachment;
import org.lwjgl.vulkan.VkClearRect;
import org.lwjgl.vulkan.VkClearValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkFenceCreateInfo;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.lwjgl.vulkan.VkViewport;
import org.lwjgl.vulkan.VkClearAttachment.Buffer;

public class Renderer {
   private static Renderer INSTANCE;
   private static VkDevice device;
   private static boolean swapChainUpdate = false;
   private final Set<Pipeline> usedPipelines = new ObjectOpenHashSet();
   private Pipeline boundPipeline;
   private long boundPipelineHandle;
   private GraphicsPipeline lastGraphicsPipeline;
   private Drawer drawer;
   private SwapChain swapChain;
   private int framesNum;
   private List<VkCommandBuffer> mainCommandBuffers;
   private ArrayList<Long> imageAvailableSemaphores;
   private ArrayList<Long> renderFinishedSemaphores;
   private ArrayList<Long> inFlightFences;
   private List<CommandPool.CommandBuffer> transferCbs;
   private Framebuffer boundFramebuffer;
   private VulkanImage readableDepth;
   private long readableDepthSegment;
   private RenderPass boundRenderPass;
   private static int currentFrame = 0;
   private static int imageIndex = 0;
   private static int lastReset = -1;
   private VkCommandBuffer currentCmdBuffer;
   private boolean recordingCmds = false;
   private long frameSegment;
   private long[] frameNumbers;
   private static long commandBufferGeneration;
   private boolean acquireWaited;
   private long flushFence;
   private int frameFlushes;
   private boolean resumePending;
   private RenderPass resumeRenderPass;
   private Framebuffer resumeFramebuffer;
   private VkGlFramebuffer resumeGlFramebuffer;
   private static boolean scissorSet;
   private static int scissorX;
   private static int scissorY;
   private static int scissorWidth;
   private static int scissorHeight;
   private static float depthBiasConstant;
   private static float depthBiasSlope;
   int recursion = 0;
   MainPass mainPass;
   private final List<Runnable> onResizeCallbacks = new ObjectArrayList();

   public static void initRenderer() {
      INSTANCE = new Renderer();
      INSTANCE.init();
   }

   public static Renderer getInstance() {
      return INSTANCE;
   }

   public static Drawer getDrawer() {
      return INSTANCE.drawer;
   }

   public static int getCurrentFrame() {
      return currentFrame;
   }

   public static int getCurrentImage() {
      return imageIndex;
   }

   public Renderer() {
      device = Vulkan.getVkDevice();
      this.framesNum = Initializer.CONFIG.frameQueueSize;
   }

   public static void setLineWidth(float width) {
      if (INSTANCE.boundFramebuffer != null) {
         VK10.vkCmdSetLineWidth(INSTANCE.currentCmdBuffer, width);
      }
   }

   private void init() {
      MemoryManager.createInstance(getFramesNum());
      Vulkan.createStagingBuffers();
      this.swapChain = new SwapChain();
      this.mainPass = DefaultMainPass.create();
      this.drawer = new Drawer();
      this.drawer.createResources(this.framesNum);
      Uniforms.setupDefaultUniforms();
      PipelineManager.init();
      UploadManager.createInstance();
      this.allocateCommandBuffers();
      this.createSyncObjects();
      GpuTimer.create(this.framesNum);
   }

   private void allocateCommandBuffers() {
      if (this.mainCommandBuffers != null) {
         this.mainCommandBuffers.forEach(commandBuffer -> VK10.vkFreeCommandBuffers(device, Vulkan.getCommandPool(), commandBuffer));
      }

      this.mainCommandBuffers = new ArrayList<>(this.framesNum);
      MemoryStack stack = MemoryStack.stackPush();

      try {
         VkCommandBufferAllocateInfo allocInfo = VkCommandBufferAllocateInfo.calloc(stack);
         allocInfo.sType(40);
         allocInfo.commandPool(Vulkan.getCommandPool());
         allocInfo.level(0);
         allocInfo.commandBufferCount(this.framesNum);
         PointerBuffer pCommandBuffers = stack.mallocPointer(this.framesNum);
         int vkResult = VK10.vkAllocateCommandBuffers(device, allocInfo, pCommandBuffers);
         if (vkResult != 0) {
            throw new RuntimeException("Failed to allocate command buffers: %s".formatted(VkResult.decode(vkResult)));
         }

         for (int i = 0; i < this.framesNum; i++) {
            this.mainCommandBuffers.add(new VkCommandBuffer(pCommandBuffers.get(i), device));
         }
      } catch (Throwable var7) {
         if (stack != null) {
            try {
               stack.close();
            } catch (Throwable var6) {
               var7.addSuppressed(var6);
            }
         }

         throw var7;
      }

      if (stack != null) {
         stack.close();
      }

      if (this.transferCbs != null) {
         this.transferCbs.forEach(commandBuffer -> {
            VK10.vkResetCommandBuffer(commandBuffer.handle, 0);
            commandBuffer.reset();
         });
      }

      this.transferCbs = new ArrayList<>(this.framesNum);

      for (int i = 0; i < this.framesNum; i++) {
         this.transferCbs.add(DeviceManager.getTransferQueue().getCommandPool().getCommandBuffer());
      }
   }

   private void createSyncObjects() {
      int swapChainImages = this.swapChain.getImagesNum();
      this.renderFinishedSemaphores = new ArrayList<>(swapChainImages);
      this.imageAvailableSemaphores = new ArrayList<>(this.framesNum);
      this.inFlightFences = new ArrayList<>(this.framesNum);
      this.frameNumbers = new long[this.framesNum];
      MemoryStack stack = MemoryStack.stackPush();

      try {
         VkSemaphoreCreateInfo semaphoreInfo = VkSemaphoreCreateInfo.calloc(stack);
         semaphoreInfo.sType(9);
         VkFenceCreateInfo fenceInfo = VkFenceCreateInfo.calloc(stack);
         fenceInfo.sType(8);
         fenceInfo.flags(1);
         LongBuffer pImageAvailableSemaphore = stack.mallocLong(1);
         LongBuffer pRenderFinishedSemaphore = stack.mallocLong(1);
         LongBuffer pFence = stack.mallocLong(1);

         for (int i = 0; i < this.framesNum; i++) {
            if (VK10.vkCreateSemaphore(device, semaphoreInfo, null, pImageAvailableSemaphore) != 0 || VK10.vkCreateFence(device, fenceInfo, null, pFence) != 0) {
               throw new RuntimeException("Failed to create synchronization objects for the frame: " + i);
            }

            this.imageAvailableSemaphores.add(pImageAvailableSemaphore.get(0));
            this.inFlightFences.add(pFence.get(0));
         }

         for (int i = 0; i < this.swapChain.getImagesNum(); i++) {
            if (VK10.vkCreateSemaphore(device, semaphoreInfo, null, pRenderFinishedSemaphore) != 0) {
               throw new RuntimeException("Failed to create synchronization objects for the image: " + i);
            }

            this.renderFinishedSemaphores.add(pRenderFinishedSemaphore.get(0));
         }
      } catch (Throwable var10) {
         if (stack != null) {
            try {
               stack.close();
            } catch (Throwable var9) {
               var10.addSuppressed(var9);
            }
         }

         throw var10;
      }

      if (stack != null) {
         stack.close();
      }
   }

   public void preInitFrame() {
      Profiler p = Profiler.getMainProfiler();
      p.pop();
      p.round();
      p.push("Frame_ops");
      this.drawer.resetBuffers(currentFrame);
      WorldRenderer.uploadAllSections();
      UploadManager.INSTANCE.submitUploads();
   }

   public void beginFrame() {
      this.frameSegment++;
      this.acquireWaited = false;
      this.resumePending = false;
      this.recursion++;
      if (swapChainUpdate && this.recursion <= 1) {
         this.recreateSwapChain();
         swapChainUpdate = false;
      }

      if (this.recursion > 1) {
         this.endFrame();
         if (swapChainUpdate) {
            this.recreateSwapChain();
            swapChainUpdate = false;
         }
      }

      Profiler p = Profiler.getMainProfiler();
      p.pop();
      p.push("Frame_fence");
      VK10.vkWaitForFences(device, this.inFlightFences.get(currentFrame), true, -1L);
      p.pop();
      p.push("Begin_rendering");
      this.submitUploads();
      MemoryManager.getInstance().initFrame(currentFrame);
      this.frameNumbers[currentFrame] = MemoryManager.getFrameNumber();
      this.drawer.setCurrentFrame(currentFrame);
      Vulkan.getStagingBuffers().beginFrame(currentFrame);
      this.preInitFrame();
      this.resetDescriptors();
      this.currentCmdBuffer = this.mainCommandBuffers.get(currentFrame);
      VK10.vkResetCommandBuffer(this.currentCmdBuffer, 0);
      MemoryStack stack = MemoryStack.stackPush();

      try {
         if (this.swapChain.hasImages()) {
            IntBuffer pImageIndex = stack.mallocInt(1);
            long semaphore = this.imageAvailableSemaphores.get(currentFrame);
            int vkResult = KHRSwapchain.vkAcquireNextImageKHR(device, this.swapChain.getId(), -1L, semaphore, 0L, pImageIndex);
            if (vkResult != 1000001003 && vkResult != -1000001004 && !swapChainUpdate) {
               if (vkResult != 0) {
                  throw new RuntimeException("Cannot acquire next swap chain image: %s".formatted(VkResult.decode(vkResult)));
               }
            } else {
               swapChainUpdate = true;
            }

            imageIndex = pImageIndex.get(0);
            this.swapChain.setAcquired(true);
         }

         this.beginMainRenderPass(stack);
      } catch (Throwable var8) {
         if (stack != null) {
            try {
               stack.close();
            } catch (Throwable var7) {
               var8.addSuppressed(var7);
            }
         }

         throw var8;
      }

      if (stack != null) {
         stack.close();
      }

      p.pop();
   }

   private void beginMainRenderPass(MemoryStack stack) {
      VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack);
      beginInfo.sType(42);
      beginInfo.flags(1);
      VkCommandBuffer commandBuffer = this.currentCmdBuffer;
      commandBufferGeneration++;
      int vkResult = VK10.vkBeginCommandBuffer(commandBuffer, beginInfo);
      if (vkResult != 0) {
         throw new RuntimeException("Failed to begin recording command buffer: %s".formatted(VkResult.decode(vkResult)));
      }

      this.recordingCmds = true;
      GpuTimer.beginFrame(commandBuffer, currentFrame);
      this.mainPass.begin(commandBuffer, stack);
      GpuTimer.markStart(commandBuffer, currentFrame);
      resetDynamicState(commandBuffer);
      depthBiasConstant = 0.0F;
      depthBiasSlope = 0.0F;
      scissorSet = false;
   }

   public void endFrame() {
      if (this.recordingCmds) {
         if (this.recursion != 0) {
            this.recursion--;
            Profiler p = Profiler.getMainProfiler();
            p.push("End_rendering");
            GpuTimer.endFrame(this.currentCmdBuffer, currentFrame);
            this.mainPass.end(this.currentCmdBuffer);
            this.submitUploads();
            this.waitFences();
            this.submitFrame();
            this.recordingCmds = false;
            this.boundRenderPass = null;
            this.boundFramebuffer = null;
            p.pop();
            p.push("Post_rendering");
         }
      }
   }

   private void submitFrame() {
      MemoryStack stack = MemoryStack.stackPush();

      label80: {
         try {
            VkSubmitInfo submitInfo = VkSubmitInfo.calloc(stack);
            submitInfo.sType(4);
            int waitSemaphoreCount = Synchronization.INSTANCE.getWaitSemaphoreCount();
            int totalWaitSemaphores = waitSemaphoreCount;
            boolean waitAcquire = this.swapChain.isAcquired() && !this.acquireWaited;
            if (waitAcquire) {
               totalWaitSemaphores++;
            }

            LongBuffer waitSemaphores = stack.mallocLong(totalWaitSemaphores);
            IntBuffer waitDstStageMask = stack.mallocInt(totalWaitSemaphores);
            Synchronization.INSTANCE.getWaitSemaphores(waitSemaphores);

            for (int i = 0; i < waitSemaphoreCount; i++) {
               waitDstStageMask.put(i, 1);
            }

            if (waitAcquire) {
               waitSemaphores.put(totalWaitSemaphores - 1, this.imageAvailableSemaphores.get(currentFrame));
               waitDstStageMask.put(totalWaitSemaphores - 1, 1024);
            }

            waitSemaphores.position(0);
            waitSemaphores.limit(totalWaitSemaphores);
            submitInfo.pWaitSemaphores(waitSemaphores);
            submitInfo.waitSemaphoreCount(waitSemaphores.limit());
            submitInfo.pWaitDstStageMask(waitDstStageMask);
            submitInfo.pCommandBuffers(stack.pointers(this.currentCmdBuffer));
            if (this.swapChain.isAcquired()) {
               submitInfo.pSignalSemaphores(stack.longs(this.renderFinishedSemaphores.get(imageIndex)));
            }

            VK10.vkResetFences(device, this.inFlightFences.get(currentFrame));
            int vkResult;
            net.actinium.interop.TransferQueue.flushPending();
            if ((vkResult = VK10.vkQueueSubmit(DeviceManager.getGraphicsQueue().vkQueue(), submitInfo, this.inFlightFences.get(currentFrame))) != 0) {
               VK10.vkResetFences(device, this.inFlightFences.get(currentFrame));
               throw new RuntimeException("Failed to submit draw command buffer: %s".formatted(VkResult.decode(vkResult)));
            }

            Synchronization.INSTANCE.scheduleCbReset();
            if (this.swapChain.isAcquired()) {
               VkPresentInfoKHR presentInfo = VkPresentInfoKHR.calloc(stack);
               presentInfo.sType(1000001001);
               presentInfo.pWaitSemaphores(stack.longs(this.renderFinishedSemaphores.get(imageIndex)));
               presentInfo.swapchainCount(1);
               presentInfo.pSwapchains(stack.longs(this.swapChain.getId()));
               presentInfo.pImageIndices(stack.ints(imageIndex));
               vkResult = KHRSwapchain.vkQueuePresentKHR(DeviceManager.getPresentQueue().vkQueue(), presentInfo);
               if (vkResult == -1000001004 || vkResult == 1000001003 || swapChainUpdate) {
                  swapChainUpdate = true;
                  break label80;
               }

               if (vkResult != 0) {
                  throw new RuntimeException("Failed to present rendered frame: %s".formatted(VkResult.decode(vkResult)));
               }
            }

            Vulkan.getStagingBuffers().endFrame(currentFrame);
            currentFrame = (currentFrame + 1) % this.framesNum;
            this.swapChain.setAcquired(false);
         } catch (Throwable var10) {
            if (stack != null) {
               try {
                  stack.close();
               } catch (Throwable var9) {
                  var10.addSuppressed(var9);
               }
            }

            throw var10;
         }

         if (stack != null) {
            stack.close();
         }

         return;
      }

      if (stack != null) {
         stack.close();
      }
   }

   public void flushCmds() {
      if (this.recordingCmds) {
         MemoryStack stack = MemoryStack.stackPush();

         try {
            this.endRenderPass(this.currentCmdBuffer);
            VK10.vkEndCommandBuffer(this.currentCmdBuffer);
            VkSubmitInfo submitInfo = VkSubmitInfo.calloc(stack);
            submitInfo.sType(4);
            submitInfo.pCommandBuffers(stack.pointers(this.currentCmdBuffer));
            int waitSemaphoreCount = Synchronization.INSTANCE.getWaitSemaphoreCount();
            LongBuffer waitSemaphores = stack.mallocLong(waitSemaphoreCount);
            IntBuffer waitDstStageMask = stack.mallocInt(waitSemaphoreCount);
            Synchronization.INSTANCE.getWaitSemaphores(waitSemaphores);

            for (int i = 0; i < waitSemaphoreCount; i++) {
               waitDstStageMask.put(i, 1);
            }

            waitSemaphores.position(0);
            waitSemaphores.limit(waitSemaphoreCount);
            submitInfo.pWaitSemaphores(waitSemaphores);
            submitInfo.waitSemaphoreCount(waitSemaphores.limit());
            submitInfo.pWaitDstStageMask(waitDstStageMask);
            this.submitUploads();
            this.waitFences();
            VK10.vkResetFences(device, this.inFlightFences.get(currentFrame));
            int vkResult;
            net.actinium.interop.TransferQueue.flushPending();
            if ((vkResult = VK10.vkQueueSubmit(DeviceManager.getGraphicsQueue().vkQueue(), submitInfo, this.inFlightFences.get(currentFrame))) != 0) {
               VK10.vkResetFences(device, this.inFlightFences.get(currentFrame));
               throw new RuntimeException("Failed to submit draw command buffer: %s".formatted(VkResult.decode(vkResult)));
            }

            VK10.vkWaitForFences(device, this.inFlightFences.get(currentFrame), true, -1L);
            this.beginMainRenderPass(stack);
         } catch (Throwable var9) {
            if (stack != null) {
               try {
                  stack.close();
               } catch (Throwable var8) {
                  var9.addSuppressed(var8);
               }
            }

            throw var9;
         }

         if (stack != null) {
            stack.close();
         }
      }
   }

   public static long getCommandBufferGeneration() {
      return commandBufferGeneration;
   }

   public static long getFrameSegment() {
      return INSTANCE.frameSegment;
   }

   public boolean prepareImageAccess(VulkanImage image) {
      if (image != null && image.isUsedInFrameSegment()) {
         return this.flushFrame();
      }

      ImageUploadHelper.INSTANCE.submitCommands();
      return false;
   }

   public void awaitFrame(long frameNumber) {
      if (this.recordingCmds && frameNumber == MemoryManager.getFrameNumber()) {
         this.flushFrame();
         this.resumeAfterFlush();
         return;
      }

      for (int i = 0; i < this.framesNum; i++) {
         if (this.frameNumbers[i] == frameNumber) {
            VK10.vkWaitForFences(device, this.inFlightFences.get(i), true, -1L);
         }
      }
   }

   public boolean flushFrame() {
      if (!this.recordingCmds) {
         this.submitUploads();
         return false;
      }

      this.rememberRenderPass();
      this.endRenderPass(this.currentCmdBuffer);
      VK10.vkEndCommandBuffer(this.currentCmdBuffer);
      this.submitUploads();

      try (MemoryStack stack = MemoryStack.stackPush()) {
         boolean waitAcquire = this.swapChain.isAcquired() && !this.acquireWaited;
         int uploadSemaphores = Synchronization.INSTANCE.getWaitSemaphoreCount();
         int totalWaitSemaphores = uploadSemaphores + (waitAcquire ? 1 : 0);
         LongBuffer waitSemaphores = stack.mallocLong(totalWaitSemaphores);
         IntBuffer waitDstStageMask = stack.mallocInt(totalWaitSemaphores);
         Synchronization.INSTANCE.getWaitSemaphores(waitSemaphores);

         for (int i = 0; i < uploadSemaphores; i++) {
            waitDstStageMask.put(i, 1);
         }

         if (waitAcquire) {
            waitSemaphores.put(totalWaitSemaphores - 1, this.imageAvailableSemaphores.get(currentFrame));
            waitDstStageMask.put(totalWaitSemaphores - 1, 1024);
            this.acquireWaited = true;
         }

         waitSemaphores.position(0);
         waitSemaphores.limit(totalWaitSemaphores);
         VkSubmitInfo submitInfo = VkSubmitInfo.calloc(stack);
         submitInfo.sType(4);
         submitInfo.pWaitSemaphores(waitSemaphores);
         submitInfo.waitSemaphoreCount(totalWaitSemaphores);
         submitInfo.pWaitDstStageMask(waitDstStageMask);
         submitInfo.pCommandBuffers(stack.pointers(this.currentCmdBuffer));
         if (this.flushFence == 0L) {
            LongBuffer pFence = stack.mallocLong(1);
            VK10.vkCreateFence(device, VkFenceCreateInfo.calloc(stack).sType(8), null, pFence);
            this.flushFence = pFence.get(0);
         }

         VK10.vkResetFences(device, this.flushFence);
         net.actinium.interop.TransferQueue.flushPending();
         int vkResult = VK10.vkQueueSubmit(DeviceManager.getGraphicsQueue().vkQueue(), submitInfo, this.flushFence);
         if (vkResult != 0) {
            throw new RuntimeException("Failed to submit part of a frame: %s".formatted(VkResult.decode(vkResult)));
         }

         VK10.vkWaitForFences(device, this.flushFence, true, -1L);
         Synchronization.INSTANCE.scheduleCbReset();
         VK10.vkResetCommandBuffer(this.currentCmdBuffer, 0);
         VkCommandBufferBeginInfo beginInfo = VkCommandBufferBeginInfo.calloc(stack);
         beginInfo.sType(42);
         beginInfo.flags(1);
         commandBufferGeneration++;
         VK10.vkBeginCommandBuffer(this.currentCmdBuffer, beginInfo);
      }

      this.frameSegment++;
      this.boundPipeline = null;
      this.boundPipelineHandle = 0L;
      resetDynamicState(this.currentCmdBuffer);
      VK10.vkCmdSetDepthBias(this.currentCmdBuffer, depthBiasConstant, 0.0F, depthBiasSlope);
      this.resumePending = true;
      if (this.frameFlushes++ == 0) {
         Initializer.LOGGER.info("Submitted a frame in two parts so an image could be uploaded to or read back after this frame had already drawn into it, the order OpenGL guarantees");
      }

      return true;
   }

   private void rememberRenderPass() {
      if (!this.resumePending) {
         this.resumeRenderPass = this.boundRenderPass;
         this.resumeFramebuffer = this.boundFramebuffer;
         this.resumeGlFramebuffer = VkGlFramebuffer.getBoundFramebuffer();
      }
   }

   public VkCommandBuffer pauseRenderPass() {
      this.ensureFrame();
      this.rememberRenderPass();
      this.endRenderPass(this.currentCmdBuffer);
      this.resumePending = true;
      return this.currentCmdBuffer;
   }

   public void resumeAfterFlush() {
      if (!this.resumePending) {
         return;
      }

      this.resumePending = false;
      VkGlFramebuffer glFramebuffer = this.resumeGlFramebuffer;
      Framebuffer framebuffer = this.resumeFramebuffer;
      RenderPass renderPass = this.resumeRenderPass;
      this.resumeGlFramebuffer = null;
      this.resumeFramebuffer = null;
      this.resumeRenderPass = null;
      int viewportX = GlStateManager.Viewport.x();
      int viewportY = GlStateManager.Viewport.y();
      int viewportWidth = GlStateManager.Viewport.width();
      int viewportHeight = GlStateManager.Viewport.height();
      boolean topDown = glFramebuffer != null && glFramebuffer.isTopDown();
      boolean cull = VRenderSystem.cull;
      boolean restoreScissor = scissorSet;
      int[] scissorBox = {scissorX, scissorY, scissorWidth, scissorHeight};
      if (glFramebuffer != null) {
         VkGlFramebuffer.beginRendering(glFramebuffer);
      } else if (framebuffer != null && framebuffer == this.mainPass.getMainFramebuffer()) {
         this.mainPass.rebindMainTarget();
      } else if (framebuffer != null && renderPass != null) {
         this.beginRenderPass(renderPass, framebuffer);
      }

      setViewportState(viewportX, viewportY, viewportWidth, viewportHeight);
      if (glFramebuffer != null) {
         VkGlFramebuffer.setTopDown(topDown);
      }

      VRenderSystem.cull = cull;
      if (restoreScissor) {
         setScissor(scissorBox[0], scissorBox[1], scissorBox[2], scissorBox[3]);
      } else {
         resetScissor();
      }
   }

   public void submitUploads() {
      CommandPool.CommandBuffer transferCb = this.transferCbs.get(currentFrame);
      if (transferCb.isRecording()) {
         TransferQueue transferQueue = DeviceManager.getTransferQueue();
         MemoryStack stack = MemoryStack.stackPush();

         try {
            transferCb.submitCommands(stack, transferQueue.vkQueue(), true);
         } catch (Throwable var7) {
            if (stack != null) {
               try {
                  stack.close();
               } catch (Throwable var6) {
                  var7.addSuppressed(var6);
               }
            }

            throw var7;
         }

         if (stack != null) {
            stack.close();
         }

         Synchronization.INSTANCE.addCommandBuffer(transferCb, true);
         this.transferCbs.set(currentFrame, transferQueue.getCommandPool().getCommandBuffer());
      }

      ImageUploadHelper.INSTANCE.submitCommands();
   }

   public void endRenderPass() {
      this.endRenderPass(this.currentCmdBuffer);
   }

   public void endRenderPass(VkCommandBuffer commandBuffer) {
      if (this.recordingCmds && this.boundFramebuffer != null) {
         this.boundRenderPass.endRenderPass(commandBuffer);
         this.boundRenderPass = null;
         this.boundFramebuffer = null;
         VkGlFramebuffer.resetBoundFramebuffer();
      }
   }

   public boolean beginRenderPass(RenderPass renderPass, Framebuffer framebuffer) {
      this.ensureFrame();

      if (this.boundFramebuffer != framebuffer) {
         this.endRenderPass(this.currentCmdBuffer);
         MemoryStack stack = MemoryStack.stackPush();

         try {
            framebuffer.beginRenderPass(this.currentCmdBuffer, renderPass, stack);
         } catch (Throwable var7) {
            if (stack != null) {
               try {
                  stack.close();
               } catch (Throwable var6) {
                  var7.addSuppressed(var6);
               }
            }

            throw var7;
         }

         if (stack != null) {
            stack.close();
         }

         this.boundFramebuffer = framebuffer;
         this.boundRenderPass = renderPass;
         setViewportState(0, 0, framebuffer.getWidth(), framebuffer.getHeight());
         setScissor(0, 0, framebuffer.getWidth(), framebuffer.getHeight());
      }

      return true;
   }

   public void addUsedPipeline(Pipeline pipeline) {
      this.usedPipelines.add(pipeline);
   }

   public void removeUsedPipeline(Pipeline pipeline) {
      this.usedPipelines.remove(pipeline);
   }

   private void waitFences() {
      Synchronization.INSTANCE.waitFences();
      Vulkan.getStagingBuffer().reset();
   }

   private void resetDescriptors() {
      for (Pipeline pipeline : this.usedPipelines) {
         pipeline.resetDescriptorPool(currentFrame);
      }

      this.usedPipelines.clear();
      this.boundPipeline = null;
      this.boundPipelineHandle = 0L;
      this.lastGraphicsPipeline = null;
   }

   void waitForSwapChain() {
      VK10.vkResetFences(device, this.inFlightFences.get(currentFrame));
      MemoryStack stack = MemoryStack.stackPush();

      try {
         VkSubmitInfo info = VkSubmitInfo.calloc(stack)
            .sType$Default()
            .pWaitSemaphores(stack.longs(this.imageAvailableSemaphores.get(currentFrame)))
            .pWaitDstStageMask(stack.ints(65536));
         net.actinium.interop.TransferQueue.flushPending();
         VK10.vkQueueSubmit(DeviceManager.getGraphicsQueue().vkQueue(), info, this.inFlightFences.get(currentFrame));
         VK10.vkWaitForFences(device, this.inFlightFences.get(currentFrame), true, -1L);
      } catch (Throwable var5) {
         if (stack != null) {
            try {
               stack.close();
            } catch (Throwable var4) {
               var5.addSuppressed(var4);
            }
         }

         throw var5;
      }

      if (stack != null) {
         stack.close();
      }
   }

   private void recreateSwapChain() {
      this.submitUploads();
      this.waitFences();
      Vulkan.waitIdle();
      this.mainCommandBuffers.forEach(commandBuffer -> VK10.vkResetCommandBuffer(commandBuffer, 0));
      this.recordingCmds = false;
      this.swapChain.recreate();
      this.destroySyncObjects();
      int newFramesNum = Initializer.CONFIG.frameQueueSize;
      if (this.framesNum != newFramesNum) {
         UploadManager.INSTANCE.submitUploads();
         this.framesNum = newFramesNum;
         MemoryManager.getInstance().freeAllBuffers();
         MemoryManager.createInstance(newFramesNum);
         Vulkan.createStagingBuffers();
         this.allocateCommandBuffers();
         Pipeline.recreateDescriptorSets(this.framesNum);
         this.drawer.createResources(this.framesNum);
         GpuTimer.create(this.framesNum);
      }

      this.createSyncObjects();
      this.mainPass.onResize();
      this.onResizeCallbacks.forEach(Runnable::run);
      ((WindowAccessor)(Object)Minecraft.getInstance().getWindow()).getEventHandler().resizeDisplay();
      currentFrame = 0;
   }

   public void cleanUpResources() {
      WorldRenderer.cleanUpAll();
      this.destroySyncObjects();
      this.drawer.cleanUpResources();
      this.mainPass.cleanUp();
      this.swapChain.cleanUp();
      PipelineManager.destroyPipelines();
      VTextureSelector.getWhiteTexture().free();
   }

   private void destroySyncObjects() {
      for (int i = 0; i < this.framesNum; i++) {
         VK10.vkDestroyFence(device, this.inFlightFences.get(i), null);
         VK10.vkDestroySemaphore(device, this.imageAvailableSemaphores.get(i), null);
      }

      for (int i = 0; i < this.swapChain.getImagesNum(); i++) {
         VK10.vkDestroySemaphore(device, this.renderFinishedSemaphores.get(i), null);
      }
   }

   public void addOnResizeCallback(Runnable runnable) {
      this.onResizeCallbacks.add(runnable);
   }

   public void removeOnResizeCallback(Runnable runnable) {
      this.onResizeCallbacks.remove(runnable);
   }

   private void ensureFrame() {
      if (!this.recordingCmds) {
         this.beginFrame();
      }
   }

   public void bindGraphicsPipeline(GraphicsPipeline pipeline) {
      this.ensureFrame();
      VkCommandBuffer commandBuffer = this.currentCmdBuffer;
      pipeline.selectOrientation();
      PipelineState currentState = PipelineState.getCurrentPipelineState(this.boundRenderPass);
      long handle = pipeline.getHandle(currentState);
      if (this.boundPipelineHandle != handle) {
         VK10.vkCmdBindPipeline(commandBuffer, 0, handle);
         this.boundPipelineHandle = handle;
         this.boundPipeline = pipeline;
         this.addUsedPipeline(pipeline);
      }

      this.lastGraphicsPipeline = pipeline;
      if (VRenderSystem.depthTest && VRenderSystem.depthMask) {
         this.readableDepth = null;
      }
   }

   public void clearDrawPipeline() {
      this.boundPipeline = null;
      this.boundPipelineHandle = 0L;
      this.lastGraphicsPipeline = null;
   }

   public boolean bindForDraw(VertexFormat.Mode mode, VertexFormat format) {
      GraphicsPipeline pipeline = this.lastGraphicsPipeline;
      if (pipeline == null || format == null || !pipeline.selectFormat(format)) {
         return false;
      }

      VRenderSystem.setPrimitiveTopologyGL(mode.asGLMode);
      this.bindGraphicsPipeline(pipeline);
      this.uploadAndBindUBOs(pipeline);
      PipelineState.drawnFormat = null;
      return true;
   }

   public void uploadAndBindUBOs(Pipeline pipeline) {
      VkGlFramebuffer.markDrawn();
      VkCommandBuffer commandBuffer = this.currentCmdBuffer;
      pipeline.bindDescriptorSets(commandBuffer, currentFrame);
   }

   public void pushConstants(Pipeline pipeline) {
      VkCommandBuffer commandBuffer = this.currentCmdBuffer;
      PushConstants pushConstants = pipeline.getPushConstants();
      MemoryStack stack = MemoryStack.stackPush();

      try {
         ByteBuffer buffer = stack.malloc(pushConstants.getSize());
         long ptr = MemoryUtil.memAddress0(buffer);
         pushConstants.update(ptr);
         VK10.nvkCmdPushConstants(commandBuffer, pipeline.getLayout(), 1, 0, pushConstants.getSize(), ptr);
      } catch (Throwable var9) {
         if (stack != null) {
            try {
               stack.close();
            } catch (Throwable var8) {
               var9.addSuppressed(var8);
            }
         }

         throw var9;
      }

      if (stack != null) {
         stack.close();
      }
   }

   public Pipeline getBoundPipeline() {
      return this.boundPipeline;
   }

   public void setBoundFramebuffer(Framebuffer framebuffer) {
      this.boundFramebuffer = framebuffer;
   }

   public boolean isAttached(VulkanImage image) {
      if (this.boundFramebuffer == null) {
         return false;
      }

      if (this.boundFramebuffer.getDepthAttachment() == image) {
         return true;
      }

      for (VulkanImage slot : this.boundFramebuffer.getColorSlots()) {
         if (slot == image) {
            return true;
         }
      }

      return false;
   }

   public boolean isDepthReadable(VulkanImage image) {
      return VRenderSystem.depthTest && VRenderSystem.depthMask || this.readableDepth == image && this.readableDepthSegment == this.frameSegment;
   }

   public void markDepthReadable(VulkanImage image) {
      this.readableDepth = this.isAttached(image) ? image : null;
      this.readableDepthSegment = this.frameSegment;
   }

   public Framebuffer getBoundFramebuffer() {
      return this.boundFramebuffer;
   }

   public void setBoundRenderPass(RenderPass boundRenderPass) {
      this.boundRenderPass = boundRenderPass;
   }

   public RenderPass getBoundRenderPass() {
      return this.boundRenderPass;
   }

   public void setMainPass(MainPass mainPass) {
      this.mainPass = mainPass;
   }

   public MainPass getMainPass() {
      return this.mainPass;
   }

   public SwapChain getSwapChain() {
      return this.swapChain;
   }

   public CommandPool.CommandBuffer getTransferCb() {
      return this.transferCbs.get(currentFrame);
   }

   private static void resetDynamicState(VkCommandBuffer commandBuffer) {
      VK10.vkCmdSetDepthBias(commandBuffer, 0.0F, 0.0F, 0.0F);
      VK10.vkCmdSetLineWidth(commandBuffer, 1.0F);
   }

   public static void setDepthBias(float constant, float slope) {
      depthBiasConstant = constant;
      depthBiasSlope = slope;
      if (INSTANCE.recordingCmds) {
         VK10.vkCmdSetDepthBias(INSTANCE.currentCmdBuffer, constant, 0.0F, slope);
      }
   }

   public static void clearColorAttachment(int slot, FloatBuffer colour) {
      INSTANCE.ensureFrame();
      Framebuffer framebuffer = INSTANCE.boundFramebuffer;
      if (framebuffer == null || slot < 0 || slot >= framebuffer.getColorSlots().length) {
         return;
      }

      try (MemoryStack stack = MemoryStack.stackPush()) {
         VkClearAttachment.Buffer attachment = VkClearAttachment.calloc(1, stack);
         attachment.aspectMask(1).colorAttachment(slot);
         attachment.clearValue().color().float32(colour);
         VkClearRect.Buffer area = VkClearRect.calloc(1, stack).layerCount(1);
         area.rect().extent().set(framebuffer.getWidth(), framebuffer.getHeight());
         VK10.vkCmdClearAttachments(INSTANCE.currentCmdBuffer, attachment, area);
      }
   }

   public static void clearAttachments(int attachments) {
      INSTANCE.ensureFrame();
      clearAttachments(INSTANCE.currentCmdBuffer, attachments);
   }

   public static void clearAttachments(VkCommandBuffer commandBuffer, int attachments) {
      Framebuffer framebuffer = getInstance().boundFramebuffer;
      if (framebuffer != null) {
         clearAttachments(commandBuffer, attachments, framebuffer.getWidth(), framebuffer.getHeight());
      }
   }

   public static void clearAttachments(int attachments, int width, int height) {
      INSTANCE.ensureFrame();
      clearAttachments(INSTANCE.currentCmdBuffer, attachments, width, height);
   }

   public static void clearAttachments(int attachments, int x, int y, int width, int height) {
      INSTANCE.ensureFrame();
      clearAttachments(INSTANCE.currentCmdBuffer, attachments, x, y, width, height);
   }

   public static void clearAttachments(VkCommandBuffer commandBuffer, int attachments, int width, int height) {
      clearAttachments(commandBuffer, attachments, 0, 0, width, height);
   }

   public static void clearAttachments(VkCommandBuffer commandBuffer, int attachments, int x, int y, int width, int height) {
      MemoryStack stack = MemoryStack.stackPush();

      try {
         VkClearValue colorValue = VkClearValue.calloc(stack);
         colorValue.color().float32(VRenderSystem.clearColor);
         VkClearValue depthValue = VkClearValue.calloc(stack);
         depthValue.depthStencil().set(VRenderSystem.clearDepthValue, 0);
         Framebuffer bound = getInstance().boundFramebuffer;
         boolean color = (attachments & 16384) != 0;
         boolean depth = (attachments & 256) != 0;
         int colorCount = color ? (bound != null ? bound.getColorSlots().length : 1) : 0;
         int attachmentsCount = colorCount + (depth ? 1 : 0);
         if (attachmentsCount == 0) {
            return;
         }

         Buffer pAttachments = VkClearAttachment.malloc(attachmentsCount, stack);
         for (int c = 0; c < colorCount; c++) {
            VkClearAttachment clearColor = (VkClearAttachment)pAttachments.get(c);
            clearColor.aspectMask(1);
            clearColor.colorAttachment(c);
            clearColor.clearValue(colorValue);
         }

         if (depth) {
            VkClearAttachment clearDepth = (VkClearAttachment)pAttachments.get(colorCount);
            clearDepth.aspectMask(2);
            clearDepth.colorAttachment(0);
            clearDepth.clearValue(depthValue);
         }

         VkRect2D renderArea = VkRect2D.malloc(stack);
         renderArea.offset().set(x, y);
         renderArea.extent().set(width, height);
         org.lwjgl.vulkan.VkClearRect.Buffer pRect = VkClearRect.malloc(1, stack);
         pRect.rect(renderArea);
         pRect.baseArrayLayer(0);
         pRect.layerCount(bound != null ? Math.max(1, bound.getLayers()) : 1);
         VK10.vkCmdClearAttachments(commandBuffer, pAttachments, pRect);
      } catch (Throwable var14) {
         if (stack != null) {
            try {
               stack.close();
            } catch (Throwable var13) {
               var14.addSuppressed(var13);
            }
         }

         throw var14;
      }

      if (stack != null) {
         stack.close();
      }
   }

   public static void setInvertedViewport(int x, int y, int width, int height) {
      setViewportState(x, y + height, width, -height);
   }

   public static void resetViewport() {
      Framebuffer framebuffer = INSTANCE.getMainPass().getMainFramebuffer();
      if (framebuffer != null) {
         int width = framebuffer.getWidth();
         int height = framebuffer.getHeight();
         if (width > 0 && height > 0) {
            setViewportState(0, 0, width, height);
         }
      }
   }

   public static void setViewportState(int x, int y, int width, int height) {
      GlStateManager._viewport(x, y, width, height);
   }

   public static void setViewport(int x, int y, int width, int height) {
      MemoryStack stack = MemoryStack.stackPush();

      try {
         setViewport(x, y, width, height, stack);
      } catch (Throwable var8) {
         if (stack != null) {
            try {
               stack.close();
            } catch (Throwable var7) {
               var8.addSuppressed(var7);
            }
         }

         throw var8;
      }

      if (stack != null) {
         stack.close();
      }
   }

   public static void setViewport(int x, int y, int width, int height, MemoryStack stack) {
      if (INSTANCE.recordingCmds) {
         org.lwjgl.vulkan.VkViewport.Buffer viewport = VkViewport.malloc(1, stack);
         viewport.x(x);
         viewport.y(height + y);
         viewport.width(width);
         viewport.height(-height);
         viewport.minDepth(0.0F);
         viewport.maxDepth(1.0F);
         VK10.vkCmdSetViewport(INSTANCE.currentCmdBuffer, 0, viewport);
      }
   }

   public static void setScissor(int x, int y, int width, int height) {
      scissorSet = true;
      scissorX = x;
      scissorY = y;
      scissorWidth = width;
      scissorHeight = height;
      if (INSTANCE.recordingCmds && INSTANCE.boundFramebuffer != null) {
         MemoryStack stack = MemoryStack.stackPush();

         try {
            Framebuffer framebuffer = INSTANCE.boundFramebuffer;
            int framebufferHeight = framebuffer.getHeight();
            x = Math.max(0, x);
            width = Math.min(width, framebuffer.getWidth());
            org.lwjgl.vulkan.VkRect2D.Buffer scissor = VkRect2D.malloc(1, stack);
            scissor.offset().set(x, framebufferHeight - (y + height));
            scissor.extent().set(width, height);
            VK10.vkCmdSetScissor(INSTANCE.currentCmdBuffer, 0, scissor);
         } catch (Throwable var9) {
            if (stack != null) {
               try {
                  stack.close();
               } catch (Throwable var8) {
                  var9.addSuppressed(var8);
               }
            }

            throw var9;
         }

         if (stack != null) {
            stack.close();
         }
      }
   }

   public static void applyDefaultScissor() {
      if (!scissorSet) {
         resetScissor();
      }
   }

   public static void resetScissor() {
      scissorSet = false;
      if (INSTANCE.boundFramebuffer != null) {
         MemoryStack stack = MemoryStack.stackPush();

         try {
            org.lwjgl.vulkan.VkRect2D.Buffer scissor = INSTANCE.boundFramebuffer.scissor(stack);
            VK10.vkCmdSetScissor(INSTANCE.currentCmdBuffer, 0, scissor);
         } catch (Throwable var4) {
            if (stack != null) {
               try {
                  stack.close();
               } catch (Throwable var3) {
                  var4.addSuppressed(var3);
               }
            }

            throw var4;
         }

         if (stack != null) {
            stack.close();
         }
      }
   }

   public static void pushDebugSection(String s) {
   }

   public static void popDebugSection() {
   }

   public static void popPushDebugSection(String s) {
      popDebugSection();
      pushDebugSection(s);
   }

   public static int getFramesNum() {
      return INSTANCE.framesNum;
   }

   public static VkCommandBuffer getCommandBuffer() {
      return INSTANCE.currentCmdBuffer;
   }

   public static boolean isRecording() {
      return INSTANCE.recordingCmds;
   }

   public static void scheduleSwapChainUpdate() {
      swapChainUpdate = true;
   }
}
