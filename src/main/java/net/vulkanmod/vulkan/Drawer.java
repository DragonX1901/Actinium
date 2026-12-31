package net.vulkanmod.vulkan;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat.Mode;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.Arrays;
import net.vulkanmod.vulkan.memory.MemoryManager;
import net.vulkanmod.vulkan.memory.MemoryTypes;
import net.vulkanmod.vulkan.memory.buffer.Buffer;
import net.vulkanmod.vulkan.memory.buffer.IndexBuffer;
import net.vulkanmod.vulkan.memory.buffer.UniformBuffer;
import net.vulkanmod.vulkan.memory.buffer.VertexBuffer;
import net.vulkanmod.vulkan.memory.buffer.index.AutoIndexBuffer;
import net.vulkanmod.vulkan.util.VUtil;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;

public class Drawer {
   private static final int INITIAL_VB_SIZE = 4000000;
   private static final int INITIAL_IB_SIZE = 1000000;
   private static final int INITIAL_UB_SIZE = 200000;
   private static final LongBuffer buffers = MemoryUtil.memAllocLong(1);
   private static final LongBuffer offsets = MemoryUtil.memAllocLong(1);
   private static final long pBuffers = MemoryUtil.memAddress0(buffers);
   private static final long pOffsets = MemoryUtil.memAddress0(offsets);
   private int framesNum;
   private VertexBuffer[] vertexBuffers;
   private IndexBuffer[] indexBuffers;
   private final AutoIndexBuffer quadsIndexBuffer = new AutoIndexBuffer(65536, AutoIndexBuffer.DrawType.QUADS);
   private final AutoIndexBuffer quadsIntIndexBuffer = new AutoIndexBuffer(100000, AutoIndexBuffer.DrawType.QUADS);
   private final AutoIndexBuffer linesIndexBuffer = new AutoIndexBuffer(10000, AutoIndexBuffer.DrawType.LINES);
   private final AutoIndexBuffer debugLineStripIndexBuffer = new AutoIndexBuffer(10000, AutoIndexBuffer.DrawType.DEBUG_LINE_STRIP);
   private final AutoIndexBuffer triangleFanIndexBuffer = new AutoIndexBuffer(1000, AutoIndexBuffer.DrawType.TRIANGLE_FAN);
   private final AutoIndexBuffer triangleStripIndexBuffer = new AutoIndexBuffer(10000, AutoIndexBuffer.DrawType.TRIANGLE_STRIP);
   private UniformBuffer[] uniformBuffers;
   private int currentFrame;

   public void setCurrentFrame(int currentFrame) {
      this.currentFrame = currentFrame;
   }

   public void createResources(int framesNum) {
      this.framesNum = framesNum;
      if (this.vertexBuffers != null) {
         Arrays.stream(this.vertexBuffers).iterator().forEachRemaining(Buffer::scheduleFree);
      }

      this.vertexBuffers = new VertexBuffer[framesNum];
      Arrays.setAll(this.vertexBuffers, i -> new VertexBuffer(4000000, MemoryTypes.HOST_MEM));
      if (this.indexBuffers != null) {
         Arrays.stream(this.indexBuffers).iterator().forEachRemaining(Buffer::scheduleFree);
      }

      this.indexBuffers = new IndexBuffer[framesNum];
      Arrays.setAll(this.indexBuffers, i -> new IndexBuffer(1000000, MemoryTypes.HOST_MEM));
      if (this.uniformBuffers != null) {
         Arrays.stream(this.uniformBuffers).iterator().forEachRemaining(Buffer::scheduleFree);
      }

      this.uniformBuffers = new UniformBuffer[framesNum];
      Arrays.setAll(this.uniformBuffers, i -> new UniformBuffer(200000, MemoryTypes.HOST_MEM));
   }

   public void resetBuffers(int currentFrame) {
      this.vertexBuffers[currentFrame].reset();
      this.indexBuffers[currentFrame].reset();
      this.uniformBuffers[currentFrame].reset();
   }

   public void draw(ByteBuffer vertexData, Mode mode, VertexFormat vertexFormat, int vertexCount) {
      this.draw(vertexData, null, mode, vertexFormat, vertexCount);
   }

   public void draw(ByteBuffer vertexData, ByteBuffer indexData, Mode mode, VertexFormat vertexFormat, int vertexCount) {
      VertexBuffer vertexBuffer = this.vertexBuffers[this.currentFrame];
      int size = vertexFormat.getVertexSize() * vertexCount;
      vertexBuffer.copyBuffer(vertexData, size);
      if (indexData != null) {
         IndexBuffer indexBuffer = this.indexBuffers[this.currentFrame];
         int indexCount = vertexCount * 3 / 2;
         indexBuffer.copyBuffer(indexData, indexData.remaining(), (int)((indexBuffer.getUsedBytes() + 3L) & ~3L));
         this.drawIndexed(vertexBuffer, indexBuffer, indexCount, IndexBuffer.IndexType.of(indexData, indexCount).value);
      } else {
         AutoIndexBuffer autoIndexBuffer = this.getAutoIndexBuffer(mode, vertexCount);
         if (autoIndexBuffer != null) {
            int indexCount = autoIndexBuffer.getIndexCount(vertexCount);
            autoIndexBuffer.checkCapacity(vertexCount);
            this.drawIndexed(vertexBuffer, autoIndexBuffer.getIndexBuffer(), indexCount);
         } else {
            this.draw(vertexBuffer, vertexCount);
         }
      }
   }

   public void drawRaw(ByteBuffer vertexData, int vertexBytes, ByteBuffer instanceData, int instances, ByteBuffer indexData, int indexCount, boolean wideIndices) {
      this.bindInstances(instanceData);
      VertexBuffer vertexBuffer = this.vertexBuffers[this.currentFrame];
      vertexBuffer.copyBuffer(vertexData, vertexBytes, (int)((vertexBuffer.getUsedBytes() + 15L) & ~15L));
      this.bindVertices(0, vertexBuffer, vertexBuffer.getOffset());
      IndexBuffer indexBuffer = this.indexBuffers[this.currentFrame];
      indexBuffer.copyBuffer(indexData, indexCount * (wideIndices ? 4 : 2), (int)((indexBuffer.getUsedBytes() + 3L) & ~3L));
      this.bindIndexBuffer(Renderer.getCommandBuffer(), indexBuffer, wideIndices ? 1 : 0);
      VK10.vkCmdDrawIndexed(Renderer.getCommandBuffer(), indexCount, instances, 0, 0, 0);
   }

   public void drawCached(Buffer vertices, ByteBuffer instanceData, int instances, int first, int count) {
      this.bindInstances(instanceData);
      this.bindVertices(0, vertices, 0L);
      VK10.vkCmdDraw(Renderer.getCommandBuffer(), count, instances, first, 0);
   }

   public void drawCachedIndexed(Buffer vertices, ByteBuffer instanceData, int instances, Buffer indices, long indexOffset, boolean wideIndices, int indexCount, int baseVertex) {
      this.bindInstances(instanceData);
      this.bindVertices(0, vertices, 0L);
      VkCommandBuffer commandBuffer = Renderer.getCommandBuffer();
      VK10.vkCmdBindIndexBuffer(commandBuffer, indices.getId(), indexOffset, wideIndices ? 1 : 0);
      VK10.vkCmdDrawIndexed(commandBuffer, indexCount, instances, 0, baseVertex, 0);
   }

   private void bindInstances(ByteBuffer instanceData) {
      if (instanceData != null) {
         VertexBuffer vertexBuffer = this.vertexBuffers[this.currentFrame];
         vertexBuffer.copyBuffer(instanceData, instanceData.limit(), (int)((vertexBuffer.getUsedBytes() + 15L) & ~15L));
         this.bindVertices(1, vertexBuffer, vertexBuffer.getOffset());
      }
   }

   private void bindVertices(int binding, Buffer buffer, long offset) {
      VUtil.UNSAFE.putLong(pBuffers, buffer.getId());
      VUtil.UNSAFE.putLong(pOffsets, offset);
      VK10.nvkCmdBindVertexBuffers(Renderer.getCommandBuffer(), binding, 1, pBuffers, pOffsets);
   }

   public void drawIndexed(Buffer vertexBuffer, IndexBuffer indexBuffer, int indexCount) {
      this.drawIndexed(vertexBuffer, indexBuffer, indexCount, indexBuffer.indexType.value);
   }

   public void drawIndexed(Buffer vertexBuffer, Buffer indexBuffer, int indexCount, int indexType) {
            VkCommandBuffer commandBuffer = Renderer.getCommandBuffer();
      VUtil.UNSAFE.putLong(pBuffers, vertexBuffer.getId());
      VUtil.UNSAFE.putLong(pOffsets, vertexBuffer.getOffset());
      VK10.nvkCmdBindVertexBuffers(commandBuffer, 0, 1, pBuffers, pOffsets);
      this.bindIndexBuffer(commandBuffer, indexBuffer, indexType);
      VK10.vkCmdDrawIndexed(commandBuffer, indexCount, 1, 0, 0, 0);
   }

   public void draw(VertexBuffer vertexBuffer, int vertexCount) {
      VkCommandBuffer commandBuffer = Renderer.getCommandBuffer();
      VUtil.UNSAFE.putLong(pBuffers, vertexBuffer.getId());
      VUtil.UNSAFE.putLong(pOffsets, vertexBuffer.getOffset());
      VK10.nvkCmdBindVertexBuffers(commandBuffer, 0, 1, pBuffers, pOffsets);
      VK10.vkCmdDraw(commandBuffer, vertexCount, 1, 0, 0);
   }

   public void bindIndexBuffer(VkCommandBuffer commandBuffer, Buffer indexBuffer, int indexType) {
      VK10.vkCmdBindIndexBuffer(commandBuffer, indexBuffer.getId(), indexBuffer.getOffset(), indexType);
   }

   public void cleanUpResources() {
      for (int i = 0; i < this.framesNum; i++) {
         Buffer buffer = this.vertexBuffers[i];
         MemoryManager.freeBuffer(buffer.getId(), buffer.getAllocation());
         buffer = this.indexBuffers[i];
         MemoryManager.freeBuffer(buffer.getId(), buffer.getAllocation());
         Buffer var4 = this.uniformBuffers[i];
         MemoryManager.freeBuffer(var4.getId(), var4.getAllocation());
      }

      this.quadsIndexBuffer.freeBuffer();
      this.quadsIntIndexBuffer.freeBuffer();
      this.linesIndexBuffer.freeBuffer();
      this.triangleFanIndexBuffer.freeBuffer();
      this.triangleStripIndexBuffer.freeBuffer();
      this.debugLineStripIndexBuffer.freeBuffer();
   }

   public AutoIndexBuffer getQuadsIndexBuffer() {
      return this.quadsIndexBuffer;
   }

   public AutoIndexBuffer getLinesIndexBuffer() {
      return this.linesIndexBuffer;
   }

   public AutoIndexBuffer getTriangleFanIndexBuffer() {
      return this.triangleFanIndexBuffer;
   }

   public AutoIndexBuffer getTriangleStripIndexBuffer() {
      return this.triangleStripIndexBuffer;
   }

   public AutoIndexBuffer getDebugLineStripIndexBuffer() {
      return this.debugLineStripIndexBuffer;
   }

   public UniformBuffer getUniformBuffer() {
      return this.uniformBuffers[this.currentFrame];
   }

   public AutoIndexBuffer getAutoIndexBuffer(Mode mode, int vertexCount) {
      return switch (mode) {
         case QUADS -> {
            int indexCount = vertexCount * 3 / 2;
            yield indexCount > 65536 ? this.quadsIntIndexBuffer : this.quadsIndexBuffer;
         }
         case LINES -> this.linesIndexBuffer;
         case TRIANGLE_FAN -> this.triangleFanIndexBuffer;
         case TRIANGLE_STRIP, LINE_STRIP -> this.triangleStripIndexBuffer;
         case DEBUG_LINE_STRIP -> this.debugLineStripIndexBuffer;
         case TRIANGLES, DEBUG_LINES -> null;
         default -> throw new MatchException(null, null);
      };
   }
}
