package net.vulkanmod.render.chunk.buffer;

import java.util.Iterator;
import java.nio.ByteBuffer;
import java.util.EnumMap;
import net.vulkanmod.Initializer;
import net.vulkanmod.render.chunk.RenderSection;
import net.vulkanmod.render.chunk.build.UploadBuffer;
import net.vulkanmod.render.chunk.cull.OcclusionCuller;
import net.vulkanmod.render.chunk.cull.QuadFacing;
import net.vulkanmod.render.chunk.util.StaticQueue;
import net.vulkanmod.render.shader.PipelineManager;
import net.vulkanmod.render.vertex.CustomVertexFormat;
import net.vulkanmod.render.vertex.QuadSorter;
import net.vulkanmod.render.vertex.TerrainRenderType;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.memory.buffer.IndirectBuffer;
import net.vulkanmod.vulkan.shader.Pipeline;
import org.joml.Vector3d;
import org.joml.Vector3i;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;

public class DrawBuffers {
   public static final int INDEX_SIZE = 2;
   public static final float POS_OFFSET = CustomVertexFormat.getPositionOffset();
   private static final int CMD_STRIDE = 32;
   private static final int MERGED_GAP = 8 * 6;
   private static final DrawList DIRECT = new DrawList();
   private static final DrawList HIDDEN = new DrawList();
   private final int index;
   public final int vertexSize = PipelineManager.getTerrainVertexFormat().getVertexSize();
   private final Vector3i origin;
   private final int minHeight;
   private boolean allocated = false;
   AreaBuffer indexBuffer;
   private final EnumMap<TerrainRenderType, AreaBuffer> vertexBuffers = new EnumMap<>(TerrainRenderType.class);
   long drawParamsPtr;

   public DrawBuffers(int index, Vector3i origin, int minHeight) {
      this.index = index;
      this.origin = origin;
      this.minHeight = minHeight;
      this.drawParamsPtr = DrawParametersBuffer.allocateBuffer();
   }

   public void upload(RenderSection section, UploadBuffer buffer, TerrainRenderType renderType) {
      long paramsPtr = DrawParametersBuffer.getParamsPtr(this.drawParamsPtr, section.inAreaIndex, renderType.ordinal());
      if (!buffer.indexOnly) {
         this.uploadVertices(section, buffer, renderType, paramsPtr);
      }

      if (!buffer.autoIndices && buffer.indexCount == DrawParametersBuffer.getIndexCount(paramsPtr, QuadFacing.UNDEFINED.ordinal())) {
         this.uploadIndices(buffer, paramsPtr);
      }

      buffer.release();
   }

   private void uploadVertices(RenderSection section, UploadBuffer buffer, TerrainRenderType renderType, long paramsPtr) {
      ByteBuffer[] vertexBuffers = buffer.getVertexBuffers();
      this.clear(section, renderType);
      int size = 0;

      for (ByteBuffer vertexBuffer : vertexBuffers) {
         if (vertexBuffer != null) {
            size += vertexBuffer.remaining();
         }
      }

      if (size == 0) {
         return;
      }

      AreaBuffer areaBuffer = this.getAreaBufferOrAlloc(renderType);
      AreaBuffer.Segment segment = areaBuffer.allocateSegment(size);
      int offset = 0;

      for (int i = 0; i < vertexBuffers.length; i++) {
         ByteBuffer vertexBuffer = vertexBuffers[i];
         if (vertexBuffer != null) {
            areaBuffer.upload(segment, vertexBuffer, offset);
            offset += vertexBuffer.remaining();
            DrawParametersBuffer.setIndexCount(paramsPtr, i, vertexBuffer.remaining() / this.vertexSize * 6 / 4);
         }
      }

      DrawParametersBuffer.setVertexOffset(paramsPtr, segment.offset / this.vertexSize);
      DrawParametersBuffer.setBaseInstance(paramsPtr, this.encodeSectionOffset(section.xOffset(), section.yOffset(), section.zOffset()));
      if (buffer.autoIndices) {
         Renderer.getDrawer().getQuadsIndexBuffer().checkCapacity(size / this.vertexSize);
      }
   }

   private void uploadIndices(UploadBuffer buffer, long paramsPtr) {
      if (this.indexBuffer == null) {
         this.indexBuffer = new AreaBuffer(AreaBuffer.Usage.INDEX, 60000, INDEX_SIZE);
      }

      AreaBuffer.Segment segment = this.indexBuffer.upload(buffer.getIndexBuffer(), DrawParametersBuffer.getFirstIndex(paramsPtr), paramsPtr);
      DrawParametersBuffer.setFirstIndex(paramsPtr, segment.offset / INDEX_SIZE);
      DrawParametersBuffer.setFront(paramsPtr, buffer.front, buffer.frontLimit);
   }

   public void clear(RenderSection section, TerrainRenderType renderType) {
      long paramsPtr = DrawParametersBuffer.getParamsPtr(this.drawParamsPtr, section.inAreaIndex, renderType.ordinal());
      AreaBuffer areaBuffer = this.getAreaBuffer(renderType);
      if (areaBuffer != null) {
         areaBuffer.freeSegment(DrawParametersBuffer.getVertexOffset(paramsPtr));
      }

      if (this.indexBuffer != null) {
         this.indexBuffer.freeSegment(DrawParametersBuffer.getFirstIndex(paramsPtr));
      }

      DrawParametersBuffer.resetParameters(paramsPtr);
   }

   private AreaBuffer getAreaBufferOrAlloc(TerrainRenderType renderType) {
      this.allocated = true;

      int initialSize = switch (renderType) {
         case SOLID, CUTOUT -> 100000;
         case CUTOUT_MIPPED -> 250000;
         case TRANSLUCENT, TRIPWIRE -> 60000;
      };
      return this.vertexBuffers.computeIfAbsent(renderType, renderType1 -> new AreaBuffer(AreaBuffer.Usage.VERTEX, initialSize, this.vertexSize));
   }

   public AreaBuffer getAreaBuffer(TerrainRenderType r) {
      return this.vertexBuffers.get(r);
   }

   private boolean hasRenderType(TerrainRenderType r) {
      return this.vertexBuffers.containsKey(r);
   }

   private int encodeSectionOffset(int xOffset, int yOffset, int zOffset) {
      int xOffset1 = xOffset & 127;
      int zOffset1 = zOffset & 127;
      int yOffset1 = yOffset - this.minHeight & 127;
      return yOffset1 << 16 | zOffset1 << 8 | xOffset1;
   }

   private void updateChunkAreaOrigin(VkCommandBuffer commandBuffer, Pipeline pipeline, double camX, double camY, double camZ, MemoryStack stack) {
      float xOffset = (float)(this.origin.x + POS_OFFSET - camX);
      float yOffset = (float)(this.origin.y + POS_OFFSET - camY);
      float zOffset = (float)(this.origin.z + POS_OFFSET - camZ);
      ByteBuffer byteBuffer = stack.malloc(12);
      byteBuffer.putFloat(0, xOffset);
      byteBuffer.putFloat(4, yOffset);
      byteBuffer.putFloat(8, zOffset);
      VK10.vkCmdPushConstants(commandBuffer, pipeline.getLayout(), 1, 0, byteBuffer);
   }

   public void buildDrawBatchesIndirect(
      Vector3d cameraPos, IndirectBuffer indirectBuffer, StaticQueue<RenderSection> queue, TerrainRenderType terrainRenderType, OcclusionCuller culler
   ) {
      boolean isTranslucent = terrainRenderType == TerrainRenderType.TRANSLUCENT;
      boolean late = isTranslucent || terrainRenderType == TerrainRenderType.TRIPWIRE;
      if (culler != null && culler.isResolved()) {
         culler = null;
      }

      int hiddenFlag = culler != null ? OcclusionCuller.HIDDEN | culler.nextBatch() << 2 : 0;
      DrawList direct = DIRECT;
      DrawList hidden = HIDDEN;
      direct.clear();
      hidden.clear();

      for (Iterator<RenderSection> iterator = queue.iterator(isTranslucent); iterator.hasNext(); ) {
         RenderSection section = iterator.next();
         int flag = culler != null ? OcclusionCuller.flagFor(section, late) : OcclusionCuller.DRAWN_EARLY;
         DrawList list = flag == OcclusionCuller.HIDDEN ? hidden : direct;
         int firstCommand = list.count;
         this.putCommands(list, section, cameraPos, terrainRenderType);
         if (culler != null && list.count > firstCommand) {
            list.putSection(
               firstCommand,
               section,
               (float)(section.xOffset - cameraPos.x),
               (float)(section.yOffset - cameraPos.y),
               (float)(section.zOffset - cameraPos.z),
               flag == OcclusionCuller.HIDDEN ? hiddenFlag : flag
            );
         }
      }

      if (direct.count > 0) {
         long offset = direct.upload(indirectBuffer, culler);
         VK10.vkCmdDrawIndexedIndirect(Renderer.getCommandBuffer(), indirectBuffer.getId(), offset, direct.count, CMD_STRIDE);
      }

      if (hidden.count > 0) {
         long offset = hidden.upload(indirectBuffer, culler);
         culler.addHiddenBatch(terrainRenderType, this, offset, hidden.count);
      }
   }

   public void buildDrawBatchesDirect(Vector3d cameraPos, StaticQueue<RenderSection> queue, TerrainRenderType terrainRenderType) {
      DrawList list = DIRECT;
      list.clear();

      for (Iterator<RenderSection> iterator = queue.iterator(terrainRenderType == TerrainRenderType.TRANSLUCENT); iterator.hasNext(); ) {
         this.putCommands(list, iterator.next(), cameraPos, terrainRenderType);
      }

      list.draw(Renderer.getCommandBuffer());
   }

   private void putCommands(DrawList list, RenderSection section, Vector3d cameraPos, TerrainRenderType terrainRenderType) {
      int layer = terrainRenderType.ordinal();
      if ((section.layerMask & 1 << layer) == 0) {
         return;
      }

      long paramsPtr = DrawParametersBuffer.getParamsPtr(this.drawParamsPtr, section.inAreaIndex, layer);
      if (terrainRenderType == TerrainRenderType.TRANSLUCENT) {
         list.putSorted(paramsPtr, cameraPos.y - section.yOffset);
      } else {
         int mask = Initializer.CONFIG.backFaceCulling
            ? QuadFacing.visibleFrom(cameraPos.x - section.xOffset, cameraPos.y - section.yOffset, cameraPos.z - section.zOffset)
            : QuadFacing.ALL;
         list.putVisible(paramsPtr, mask);
      }
   }

   public void bindBuffers(VkCommandBuffer commandBuffer, Pipeline pipeline, TerrainRenderType terrainRenderType, double camX, double camY, double camZ) {
      MemoryStack stack = MemoryStack.stackPush();

      try {
         AreaBuffer vertexBuffer = this.getAreaBuffer(terrainRenderType);
         VK10.nvkCmdBindVertexBuffers(commandBuffer, 0, 1, stack.npointer(vertexBuffer.getId()), stack.npointer(0L));
         this.updateChunkAreaOrigin(commandBuffer, pipeline, camX, camY, camZ, stack);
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

      if (terrainRenderType == TerrainRenderType.TRANSLUCENT && this.indexBuffer != null) {
         VK10.vkCmdBindIndexBuffer(commandBuffer, this.indexBuffer.getId(), 0L, 0);
      }
   }

   public void releaseBuffers() {
      if (this.allocated) {
         this.vertexBuffers.values().forEach(AreaBuffer::freeBuffer);
         this.vertexBuffers.clear();
         if (this.indexBuffer != null) {
            this.indexBuffer.freeBuffer();
         }

         this.indexBuffer = null;
         this.allocated = false;
      }
   }

   public void free() {
      this.releaseBuffers();
      DrawParametersBuffer.freeBuffer(this.drawParamsPtr);
   }

   public boolean isAllocated() {
      return !this.vertexBuffers.isEmpty();
   }

   public EnumMap<TerrainRenderType, AreaBuffer> getVertexBuffers() {
      return this.vertexBuffers;
   }

   public AreaBuffer getIndexBuffer() {
      return this.indexBuffer;
   }

   public long getDrawParamsPtr() {
      return this.drawParamsPtr;
   }

   private static class DrawList {
      private static final int CAPACITY = 512 * QuadFacing.COUNT;
      final long commands = MemoryUtil.nmemAlignedAlloc(32L, (long)CAPACITY * CMD_STRIDE);
      final long sectionData = MemoryUtil.nmemAlignedAlloc(16L, (long)CAPACITY * OcclusionCuller.SECTION_STRIDE);
      final RenderSection[] sectionRefs = new RenderSection[CAPACITY];
      final int[] slotSection = new int[CAPACITY];
      int count;
      int sectionCount;

      void clear() {
         this.count = 0;
         this.sectionCount = 0;
      }

      void putSorted(long paramsPtr, double cameraY) {
         int indexCount = DrawParametersBuffer.getIndexCount(paramsPtr, QuadFacing.UNDEFINED.ordinal());
         int front = DrawParametersBuffer.getFront(paramsPtr);
         if (QuadSorter.isFrontEnough(front, DrawParametersBuffer.getFrontLimit(paramsPtr), cameraY)) {
            indexCount = QuadSorter.frontIndices(front);
         }

         if (indexCount > 0) {
            this.putCommand(
               indexCount,
               DrawParametersBuffer.getFirstIndex(paramsPtr),
               DrawParametersBuffer.getVertexOffset(paramsPtr),
               DrawParametersBuffer.getBaseInstance(paramsPtr)
            );
         }
      }

      void putVisible(long paramsPtr, int mask) {
         int vertexOffset = DrawParametersBuffer.getVertexOffset(paramsPtr);
         int baseInstance = DrawParametersBuffer.getBaseInstance(paramsPtr);
         int position = 0;
         int start = 0;
         int indexCount = 0;
         int skipped = 0;

         for (int i = 0; i < QuadFacing.COUNT; i++) {
            int count = DrawParametersBuffer.getIndexCount(paramsPtr, i);
            if ((mask & 1 << i) == 0) {
               skipped += count;
            } else if (count > 0) {
               if (indexCount > 0 && skipped <= MERGED_GAP) {
                  indexCount += skipped + count;
               } else {
                  if (indexCount > 0) {
                     this.putCommand(indexCount, 0, vertexOffset + start * 4 / 6, baseInstance);
                  }

                  start = position;
                  indexCount = count;
               }

               skipped = 0;
            }

            position += count;
         }

         if (indexCount > 0) {
            this.putCommand(indexCount, 0, vertexOffset + start * 4 / 6, baseInstance);
         }
      }

      void draw(VkCommandBuffer commandBuffer) {
         for (int i = 0; i < this.count; i++) {
            long ptr = this.commands + (long)i * CMD_STRIDE;
            VK10.vkCmdDrawIndexed(
               commandBuffer,
               MemoryUtil.memGetInt(ptr),
               1,
               MemoryUtil.memGetInt(ptr + 8L),
               MemoryUtil.memGetInt(ptr + 12L),
               MemoryUtil.memGetInt(ptr + 16L)
            );
         }
      }

      void putCommand(int indexCount, int firstIndex, int vertexOffset, int baseInstance) {
         long ptr = this.commands + (long)this.count * CMD_STRIDE;
         MemoryUtil.memPutInt(ptr, indexCount);
         MemoryUtil.memPutInt(ptr + 4L, 1);
         MemoryUtil.memPutInt(ptr + 8L, firstIndex);
         MemoryUtil.memPutInt(ptr + 12L, vertexOffset);
         MemoryUtil.memPutInt(ptr + 16L, baseInstance);
         this.count++;
      }

      void putSection(int from, RenderSection section, float x, float y, float z, int flags) {
         int ref = this.sectionCount++;
         this.sectionRefs[ref] = section;
         for (int k = from; k < this.count; k++) {
            long ptr = this.sectionData + (long)k * OcclusionCuller.SECTION_STRIDE;
            MemoryUtil.memPutFloat(ptr, x);
            MemoryUtil.memPutFloat(ptr + 4L, y);
            MemoryUtil.memPutFloat(ptr + 8L, z);
            MemoryUtil.memPutInt(ptr + 12L, flags);
            this.slotSection[k] = ref;
         }
      }

      long upload(IndirectBuffer indirectBuffer, OcclusionCuller culler) {
         indirectBuffer.recordCopyCmd(MemoryUtil.memByteBuffer(this.commands, this.count * CMD_STRIDE));
         long offset = indirectBuffer.getOffset();
         if (culler != null) {
            culler.addCommands((int)(offset / CMD_STRIDE), this.count, this.sectionData, this.commands, this.sectionRefs, this.sectionCount, this.slotSection);
         }

         return offset;
      }
   }
}
