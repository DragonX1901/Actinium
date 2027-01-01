package net.vulkanmod.vulkan.shader;

import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.blaze3d.vertex.VertexFormatElement.Type;
import com.mojang.blaze3d.vertex.VertexFormatElement.Usage;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.vulkanmod.Initializer;
import net.vulkanmod.interfaces.VertexFormatMixed;
import net.vulkanmod.render.vertex.CustomVertexFormat;
import net.vulkanmod.vulkan.Renderer;
import net.vulkanmod.vulkan.Vulkan;
import net.vulkanmod.vulkan.device.DeviceManager;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineColorBlendAttachmentState;
import org.lwjgl.vulkan.VkPipelineColorBlendStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDynamicStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineInputAssemblyStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineMultisampleStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRasterizationStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPipelineVertexInputStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineViewportStateCreateInfo;
import org.lwjgl.vulkan.VkVertexInputAttributeDescription;
import org.lwjgl.vulkan.VkVertexInputBindingDescription;
import org.lwjgl.vulkan.VkSpecializationInfo;
import org.lwjgl.vulkan.VkSpecializationMapEntry;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo.Buffer;

public class GraphicsPipeline extends Pipeline {
   private final Object2LongMap<PipelineState> graphicsPipelines = new Object2LongOpenHashMap();
   private int fragmentOutputs;
   private final boolean orientsSamplers;
   private final VertexFormat vertexFormat;
   private final GraphicsPipeline.VertexInputDescription vertexInputDescription;
   private final Map<Integer, VertexInputKind> vertexInputs;
   private final Map<VertexFormat, Boolean> otherFormats = new HashMap<>();
   private long vertShaderModule = 0L;
   private long fragShaderModule = 0L;
   private long geomShaderModule = 0L;

   GraphicsPipeline(Pipeline.Builder builder) {
      super(builder.name);
      this.buffers = builder.UBOs;
      this.imageDescriptors = builder.imageDescriptors;
      this.pushConstants = builder.pushConstants;
      this.vertexFormat = builder.vertexFormat;
      this.vertexInputs = builder.vertexInputs;
      this.orientsSamplers = builder.orientsSamplers;
      this.vertexInputDescription = builder.rawVertexLocations != null
         ? new GraphicsPipeline.VertexInputDescription(builder)
         : new GraphicsPipeline.VertexInputDescription(this.vertexFormat);
      this.createDescriptorSetLayout();
      this.createPipelineLayout();
      this.createShaderModules(builder);
      if (builder.renderPass != null) {
         this.graphicsPipelines.computeIfAbsent(PipelineState.DEFAULT, this::createGraphicsPipeline);
      }

      this.createDescriptorSets(Renderer.getFramesNum());
      PIPELINES.add(this);
   }

   public boolean selectFormat(VertexFormat drawn) {
      if (drawn.equals(this.vertexFormat)) {
         PipelineState.drawnFormat = null;
         return true;
      }

      if (!this.otherFormats.computeIfAbsent(drawn, this::canRead)) {
         return false;
      }

      PipelineState.drawnFormat = drawn;
      return true;
   }

   private boolean canRead(VertexFormat drawn) {
      boolean readable = this.vertexInputs != null && VertexInputKind.supplies(drawn, this.vertexInputs);
      if (!readable) {
         Initializer.LOGGER.warn("Shader {} cannot read vertices made of {}, so a draw with it may not show", this.name, drawn.getElementAttributeNames());
      }

      return readable;
   }

   public void selectOrientation() {
      PipelineState.drawnTopDown = this.orientsSamplers ? SamplerOrientation.current(this.imageDescriptors) : 0;
   }

   public long getHandle(PipelineState state) {
      return this.graphicsPipelines.computeIfAbsent(state, this::createGraphicsPipeline);
   }

   private long createGraphicsPipeline(PipelineState state) {
      if (state.vertexFormat == null) {
         return this.buildPipeline(state, this.vertexInputDescription);
      }

      GraphicsPipeline.VertexInputDescription description = new GraphicsPipeline.VertexInputDescription(state.vertexFormat);
      try {
         return this.buildPipeline(state, description);
      } finally {
         description.cleanUp();
      }
   }

   private long buildPipeline(PipelineState state, GraphicsPipeline.VertexInputDescription vertexInput) {
      MemoryStack stack = MemoryStack.stackPush();

      long var21;
      try {
         ByteBuffer entryPoint = stack.UTF8("main");
         Buffer shaderStages = VkPipelineShaderStageCreateInfo.calloc(this.geomShaderModule != 0L ? 3 : 2, stack);
         VkPipelineShaderStageCreateInfo vertShaderStageInfo = (VkPipelineShaderStageCreateInfo)shaderStages.get(0);
         vertShaderStageInfo.sType(18);
         vertShaderStageInfo.stage(1);
         vertShaderStageInfo.module(this.vertShaderModule);
         vertShaderStageInfo.pName(entryPoint);
         VkPipelineShaderStageCreateInfo fragShaderStageInfo = (VkPipelineShaderStageCreateInfo)shaderStages.get(1);
         fragShaderStageInfo.sType(18);
         fragShaderStageInfo.stage(16);
         fragShaderStageInfo.module(this.fragShaderModule);
         fragShaderStageInfo.pName(entryPoint);
         if (state.topDownSamplers != 0) {
            fragShaderStageInfo.pSpecializationInfo(VkSpecializationInfo.calloc(stack)
               .pMapEntries(VkSpecializationMapEntry.calloc(1, stack).constantID(SamplerOrientation.CONSTANT_ID).offset(0).size(4))
               .pData(stack.malloc(4).putInt(0, state.topDownSamplers)));
         }
         if (this.geomShaderModule != 0L) {
            VkPipelineShaderStageCreateInfo geomShaderStageInfo = (VkPipelineShaderStageCreateInfo)shaderStages.get(2);
            geomShaderStageInfo.sType(18);
            geomShaderStageInfo.stage(8);
            geomShaderStageInfo.module(this.geomShaderModule);
            geomShaderStageInfo.pName(entryPoint);
         }
         VkPipelineVertexInputStateCreateInfo vertexInputInfo = VkPipelineVertexInputStateCreateInfo.calloc(stack);
         vertexInputInfo.sType(19);
         if (vertexInput != null) {
            vertexInputInfo.pVertexBindingDescriptions(vertexInput.bindingDescriptions);
            vertexInputInfo.pVertexAttributeDescriptions(vertexInput.attributeDescriptions);
         }

         int topology = PipelineState.AssemblyRasterState.decodeTopology(state.assemblyRasterState);
         VkPipelineInputAssemblyStateCreateInfo inputAssembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack);
         inputAssembly.sType(20);
         inputAssembly.topology(topology);
         inputAssembly.primitiveRestartEnable(false);
         VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack);
         viewportState.sType(22);
         viewportState.viewportCount(1);
         viewportState.scissorCount(1);
         int polygonMode = PipelineState.AssemblyRasterState.decodePolygonMode(state.assemblyRasterState);
         int cullMode = PipelineState.AssemblyRasterState.decodeCullMode(state.assemblyRasterState);
         VkPipelineRasterizationStateCreateInfo rasterizer = VkPipelineRasterizationStateCreateInfo.calloc(stack);
         rasterizer.sType(23);
         rasterizer.depthClampEnable(false);
         rasterizer.rasterizerDiscardEnable(false);
         rasterizer.polygonMode(polygonMode);
         rasterizer.lineWidth(1.0F);
         rasterizer.cullMode(cullMode);
         rasterizer.frontFace(PipelineState.AssemblyRasterState.decodeFrontFace(state.assemblyRasterState));
         rasterizer.depthBiasEnable(true);
         VkPipelineMultisampleStateCreateInfo multisampling = VkPipelineMultisampleStateCreateInfo.calloc(stack);
         multisampling.sType(24);
         multisampling.sampleShadingEnable(false);
         multisampling.rasterizationSamples(state.renderPass != null ? Math.max(1, state.renderPass.samples()) : 1);
         VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack);
         depthStencil.sType(25);
         depthStencil.depthTestEnable(PipelineState.DepthState.depthTest(state.depthState_i));
         depthStencil.depthWriteEnable(PipelineState.DepthState.depthMask(state.depthState_i));
         depthStencil.depthCompareOp(PipelineState.DepthState.decodeDepthFun(state.depthState_i));
         depthStencil.depthBoundsTestEnable(false);
         depthStencil.minDepthBounds(0.0F);
         depthStencil.maxDepthBounds(1.0F);
         depthStencil.stencilTestEnable(false);
         int colorCount = state.renderPass != null ? state.renderPass.colorAttachmentCount() : 1;
         org.lwjgl.vulkan.VkPipelineColorBlendAttachmentState.Buffer colorBlendAttachment = VkPipelineColorBlendAttachmentState.calloc(colorCount, stack);
         for (int attachmentIndex = 0; attachmentIndex < colorCount; attachmentIndex++) {
            VkPipelineColorBlendAttachmentState attachment = colorBlendAttachment.get(attachmentIndex);
            attachment.colorWriteMask(state.colorMask_i);
            int blend = state.blendState(attachmentIndex);
            if (PipelineState.BlendState.enable(blend)) {
               attachment.blendEnable(true);
               attachment.srcColorBlendFactor(PipelineState.BlendState.getSrcRgbFactor(blend));
               attachment.dstColorBlendFactor(PipelineState.BlendState.getDstRgbFactor(blend));
               attachment.colorBlendOp(PipelineState.BlendState.blendOp(blend));
               attachment.srcAlphaBlendFactor(PipelineState.BlendState.getSrcAlphaFactor(blend));
               attachment.dstAlphaBlendFactor(PipelineState.BlendState.getDstAlphaFactor(blend));
               attachment.alphaBlendOp(PipelineState.BlendState.blendOp(blend));
            } else {
               attachment.blendEnable(false);
            }
         }

         if (this.fragmentOutputs != 0) {
            for (int i = 1; i < colorBlendAttachment.capacity(); i++) {
               if ((this.fragmentOutputs & 1 << i) == 0) {
                  colorBlendAttachment.get(i).colorWriteMask(0);
               }
            }
         }

         VkPipelineColorBlendStateCreateInfo colorBlending = VkPipelineColorBlendStateCreateInfo.calloc(stack);
         colorBlending.sType(26);
         colorBlending.logicOpEnable(PipelineState.LogicOpState.enable(state.logicOp_i));
         colorBlending.logicOp(PipelineState.LogicOpState.decodeFun(state.logicOp_i));
         colorBlending.pAttachments(colorBlendAttachment);
         colorBlending.blendConstants(stack.floats(0.0F, 0.0F, 0.0F, 0.0F));
         VkPipelineDynamicStateCreateInfo dynamicStates = VkPipelineDynamicStateCreateInfo.calloc(stack);
         dynamicStates.sType(27);
         dynamicStates.pDynamicStates(stack.ints(3, 0, 1, 2));
         org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo.Buffer pipelineInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack);
         pipelineInfo.sType(28);
         pipelineInfo.pStages(shaderStages);
         pipelineInfo.pVertexInputState(vertexInputInfo);
         pipelineInfo.pInputAssemblyState(inputAssembly);
         pipelineInfo.pViewportState(viewportState);
         pipelineInfo.pRasterizationState(rasterizer);
         pipelineInfo.pMultisampleState(multisampling);
         pipelineInfo.pDepthStencilState(depthStencil);
         pipelineInfo.pColorBlendState(colorBlending);
         pipelineInfo.pDynamicState(dynamicStates);
         pipelineInfo.layout(this.pipelineLayout);
         pipelineInfo.basePipelineHandle(0L);
         pipelineInfo.basePipelineIndex(-1);
         pipelineInfo.renderPass(state.renderPass.getId());
         pipelineInfo.subpass(0);
         LongBuffer pGraphicsPipeline = stack.mallocLong(1);
         Vulkan.checkResult(
            VK10.vkCreateGraphicsPipelines(DeviceManager.vkDevice, PIPELINE_CACHE, pipelineInfo, null, pGraphicsPipeline),
            "Failed to create graphics pipeline " + this.name
         );
         var21 = pGraphicsPipeline.get(0);
      } catch (Throwable var24) {
         if (stack != null) {
            try {
               stack.close();
            } catch (Throwable var23) {
               var24.addSuppressed(var23);
            }
         }

         throw var24;
      }

      if (stack != null) {
         stack.close();
      }

      return var21;
   }

   void dropPipelines(net.vulkanmod.vulkan.framebuffer.RenderPass renderPass) {
      this.graphicsPipelines.object2LongEntrySet().removeIf(entry -> {
         if (entry.getKey().renderPass != renderPass) {
            return false;
         }

         long handle = entry.getLongValue();
         net.vulkanmod.vulkan.memory.MemoryManager.getInstance()
            .addFrameOp(() -> VK10.vkDestroyPipeline(DeviceManager.vkDevice, handle, null));
         return true;
      });
   }

   private void createShaderModules(Pipeline.Builder builder) {
      String vsh = builder.shadersSrc.get(SPIRVUtils.ShaderKind.VERTEX_SHADER);
      SPIRVUtils.SPIRV vertShaderSPIRV = SPIRVUtils.compileShader(String.format("%s.vsh", this.name), vsh, SPIRVUtils.ShaderKind.VERTEX_SHADER);
      String fsh = builder.shadersSrc.get(SPIRVUtils.ShaderKind.FRAGMENT_SHADER);
      SPIRVUtils.SPIRV fragShaderSPIRV = SPIRVUtils.compileShader(String.format("%s.fsh", this.name), fsh, SPIRVUtils.ShaderKind.FRAGMENT_SHADER);
      this.vertShaderModule = createShaderModule(vertShaderSPIRV.bytecode());
      this.fragShaderModule = createShaderModule(fragShaderSPIRV.bytecode());
      int outputs = SpirvOutputs.scan(fragShaderSPIRV.bytecode());
      if (outputs != SpirvOutputs.UNKNOWN) {
         this.fragmentOutputs = outputs;
      }
      vertShaderSPIRV.free();
      fragShaderSPIRV.free();
      String gsh = builder.shadersSrc.get(SPIRVUtils.ShaderKind.GEOMETRY_SHADER);
      if (gsh != null) {
         SPIRVUtils.SPIRV geomShaderSPIRV = SPIRVUtils.compileShader(String.format("%s.gsh", this.name), gsh, SPIRVUtils.ShaderKind.GEOMETRY_SHADER);
         this.geomShaderModule = createShaderModule(geomShaderSPIRV.bytecode());
         geomShaderSPIRV.free();
      }
   }

   @Override
   public void cleanUp() {
      VK10.vkDestroyShaderModule(DeviceManager.vkDevice, this.vertShaderModule, null);
      VK10.vkDestroyShaderModule(DeviceManager.vkDevice, this.fragShaderModule, null);
      if (this.geomShaderModule != 0L) {
         VK10.vkDestroyShaderModule(DeviceManager.vkDevice, this.geomShaderModule, null);
      }
      this.vertexInputDescription.cleanUp();
      this.destroyDescriptorSets();
      this.graphicsPipelines.forEach((state, pipeline) -> VK10.vkDestroyPipeline(DeviceManager.vkDevice, pipeline, null));
      this.graphicsPipelines.clear();
      VK10.vkDestroyDescriptorSetLayout(DeviceManager.vkDevice, this.descriptorSetLayout, null);
      VK10.vkDestroyPipelineLayout(DeviceManager.vkDevice, this.pipelineLayout, null);
      PIPELINES.remove(this);
      Renderer.getInstance().removeUsedPipeline(this);
   }

   private static org.lwjgl.vulkan.VkVertexInputBindingDescription.Buffer getBindingDescription(VertexFormat vertexFormat) {
      org.lwjgl.vulkan.VkVertexInputBindingDescription.Buffer bindingDescription = VkVertexInputBindingDescription.calloc(1);
      bindingDescription.binding(0);
      bindingDescription.stride(vertexFormat.getVertexSize());
      bindingDescription.inputRate(0);
      return bindingDescription;
   }

   private static org.lwjgl.vulkan.VkVertexInputAttributeDescription.Buffer getAttributeDescriptions(VertexFormat vertexFormat) {
      List<VertexFormatElement> elements = vertexFormat.getElements();
      int size = elements.size();
      org.lwjgl.vulkan.VkVertexInputAttributeDescription.Buffer attributeDescriptions = VkVertexInputAttributeDescription.calloc(size);
      int offset = 0;

      for (int i = 0; i < size; i++) {
         VkVertexInputAttributeDescription posDescription;
         posDescription = (VkVertexInputAttributeDescription)attributeDescriptions.get(i);
         posDescription.binding(0);
         posDescription.location(i);
         VertexFormatElement formatElement = elements.get(i);
         Usage usage = formatElement.usage();
         Type type = formatElement.type();
         int elementCount = formatElement.count();
         label58:
         switch (usage) {
            case POSITION:
               switch (type) {
                  case FLOAT:
                     posDescription.format(106);
                     posDescription.offset(offset);
                     offset += 12;
                     break label58;
                  case SHORT:
                     posDescription.format(96);
                     posDescription.offset(offset);
                     offset += 8;
                     break label58;
                  case BYTE:
                     posDescription.format(42);
                     posDescription.offset(offset);
                     offset += 4;
                  default:
                     break label58;
               }
            case COLOR:
               switch (type) {
                  case UBYTE:
                     posDescription.format(37);
                     posDescription.offset(offset);
                     offset += 4;
                     break label58;
                  case UINT:
                     posDescription.format(98);
                     posDescription.offset(offset);
                     offset += 4;
                  default:
                     break label58;
               }
            case UV:
               switch (type) {
                  case FLOAT:
                     posDescription.format(103);
                     posDescription.offset(offset);
                     offset += 8;
                     break label58;
                  case SHORT:
                     posDescription.format(82);
                     posDescription.offset(offset);
                     offset += 4;
                  case BYTE:
                  case UBYTE:
                  default:
                     break label58;
                  case UINT:
                     posDescription.format(98);
                     posDescription.offset(offset);
                     offset += 4;
                     break label58;
                  case USHORT:
                     posDescription.format(81);
                     posDescription.offset(offset);
                     offset += 4;
                     break label58;
               }
            case NORMAL:
               posDescription.format(38);
               posDescription.offset(offset);
               offset += 4;
               break;
            case GENERIC:
               if (type == Type.SHORT && elementCount == 1) {
                  posDescription.format(75);
                  posDescription.offset(offset);
                  offset += 2;
               } else {
                  if (type == Type.INT && elementCount == 1) {
                     posDescription.format(99);
                     posDescription.offset(offset);
                     offset += 4;
                     break;
                  }

                  if (type != Type.FLOAT || elementCount != 1) {
                     throw new RuntimeException(String.format("Unknown type: %s", type));
                  }

                  posDescription.format(100);
                  posDescription.offset(offset);
                  offset += 4;
               }
               break;
            default:
               throw new RuntimeException(String.format("Unknown format: %s", usage));
         }

         posDescription.offset(((VertexFormatMixed)vertexFormat).getOffset(i));
      }

      return (org.lwjgl.vulkan.VkVertexInputAttributeDescription.Buffer)attributeDescriptions.rewind();
   }

   static class VertexInputDescription {
      final org.lwjgl.vulkan.VkVertexInputAttributeDescription.Buffer attributeDescriptions;
      final org.lwjgl.vulkan.VkVertexInputBindingDescription.Buffer bindingDescriptions;

      VertexInputDescription(VertexFormat vertexFormat) {
         if (vertexFormat != CustomVertexFormat.NONE) {
            this.bindingDescriptions = GraphicsPipeline.getBindingDescription(vertexFormat);
            this.attributeDescriptions = GraphicsPipeline.getAttributeDescriptions(vertexFormat);
         } else {
            this.bindingDescriptions = null;
            this.attributeDescriptions = null;
         }
      }

      VertexInputDescription(Pipeline.Builder builder) {
         int[] locations = builder.rawVertexLocations;
         this.bindingDescriptions = VkVertexInputBindingDescription.calloc(builder.rawInstanceStride > 0 ? 2 : 1);
         this.bindingDescriptions.get(0).binding(0).stride(builder.rawVertexStride).inputRate(0);
         if (builder.rawInstanceStride > 0) {
            this.bindingDescriptions.get(1).binding(1).stride(builder.rawInstanceStride).inputRate(1);
         }

         this.attributeDescriptions = VkVertexInputAttributeDescription.calloc(locations.length);
         for (int i = 0; i < locations.length; i++) {
            this.attributeDescriptions.get(i).binding(builder.rawPerInstance[i] ? 1 : 0).location(locations[i]).format(builder.rawVertexFormats[i]).offset(builder.rawVertexOffsets[i]);
         }
      }

      void cleanUp() {
         if (this.bindingDescriptions != null) {
            MemoryUtil.memFree(this.bindingDescriptions);
            MemoryUtil.memFree(this.attributeDescriptions);
         }
      }
   }
}
