package net.vulkanmod.vulkan.shader;

import java.util.List;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.device.DeviceManager;
import net.vulkanmod.vulkan.shader.descriptor.ImageDescriptor;
import net.vulkanmod.vulkan.shader.descriptor.UBO;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkMemoryBarrier;

public final class DispatchPipeline extends Pipeline {
   private final long handle;

   public DispatchPipeline(String name, String source, List<UBO> buffers, List<ImageDescriptor> images) {
      super(name);
      this.buffers = buffers;
      this.imageDescriptors = images;
      this.createDescriptorSetLayout();
      this.createPipelineLayout();
      this.handle = ComputePipeline.createHandle(name, source, this.pipelineLayout);
      this.createDescriptorSets(Renderer.getFramesNum());
      PIPELINES.add(this);
   }

   public void bind(VkCommandBuffer commandBuffer) {
      VK10.vkCmdBindPipeline(commandBuffer, VK10.VK_PIPELINE_BIND_POINT_COMPUTE, this.handle);
      this.descriptorSets[Renderer.getCurrentFrame()].bindSets(commandBuffer, Renderer.getDrawer().getUniformBuffer(), VK10.VK_PIPELINE_BIND_POINT_COMPUTE);
      Renderer.getInstance().addUsedPipeline(this);
   }

   public static void barrier(VkCommandBuffer commandBuffer) {
      try (MemoryStack stack = MemoryStack.stackPush()) {
         VkMemoryBarrier.Buffer barrier = VkMemoryBarrier.calloc(1, stack)
            .sType$Default()
            .srcAccessMask(VK10.VK_ACCESS_MEMORY_WRITE_BIT)
            .dstAccessMask(VK10.VK_ACCESS_MEMORY_READ_BIT | VK10.VK_ACCESS_MEMORY_WRITE_BIT);
         VK10.vkCmdPipelineBarrier(commandBuffer, VK10.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
            VK10.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT | VK10.VK_PIPELINE_STAGE_HOST_BIT, 0, barrier, null, null);
      }
   }

   @Override
   public void cleanUp() {
      this.destroyDescriptorSets();
      VK10.vkDestroyPipeline(DeviceManager.vkDevice, this.handle, null);
      VK10.vkDestroyDescriptorSetLayout(DeviceManager.vkDevice, this.descriptorSetLayout, null);
      VK10.vkDestroyPipelineLayout(DeviceManager.vkDevice, this.pipelineLayout, null);
      PIPELINES.remove(this);
      Renderer.getInstance().removeUsedPipeline(this);
   }
}
