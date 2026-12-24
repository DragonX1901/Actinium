package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import net.actinium.core.VkContext;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineColorBlendAttachmentState;
import org.lwjgl.vulkan.VkPipelineColorBlendStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDynamicStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineInputAssemblyStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineMultisampleStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRasterizationStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPipelineVertexInputDivisorStateCreateInfoEXT;
import org.lwjgl.vulkan.VkPipelineVertexInputStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineViewportStateCreateInfo;
import org.lwjgl.vulkan.VkVertexInputAttributeDescription;
import org.lwjgl.vulkan.VkVertexInputBindingDescription;
import org.lwjgl.vulkan.VkVertexInputBindingDivisorDescriptionEXT;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;

final class PipelineBuilder {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Pipeline");

    private static long pipelineCacheObject = VK_NULL_HANDLE;

    private PipelineBuilder() {
    }

    static void destroy(VulkanBackend ctx) {
        if (pipelineCacheObject != VK_NULL_HANDLE) {
            vkDestroyPipelineCache(ctx.device(), pipelineCacheObject, null);
            pipelineCacheObject = VK_NULL_HANDLE;
        }
    }

    static long build(VulkanBackend ctx, ActiniumGLState.PipelineKey key, long renderPass, int subpass) {
        ActiniumGLState state = ActiniumGLState.get();
        ActiniumGLState.GLProgram program = state.program(key.program());
        if (program == null || program.vertexModule == VK_NULL_HANDLE) {
            throw new IllegalStateException(
                    "Pipeline requested for program " + key.program() + " which has no compiled SPIR-V. "
                            + "The mod's GLSL likely failed GlslPatcher and should run in BRIDGE mode.");
        }

        long start = System.nanoTime();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            boolean geometry = program.geometryModule != VK_NULL_HANDLE;
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(3, stack);
            int stage = 0;
            stages.get(stage++).sType$Default()
                    .stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(program.vertexModule)
                    .pName(stack.UTF8("main"));
            if (!key.discard()) {
                stages.get(stage++).sType$Default()
                        .stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                        .module(program.fragmentModule)
                        .pName(stack.UTF8("main"));
            }
            if (geometry) {
                stages.get(stage++).sType$Default()
                        .stage(VK_SHADER_STAGE_GEOMETRY_BIT)
                        .module(program.geometryModule)
                        .pName(stack.UTF8("main"));
            }

            stages.limit(stage);

            VkPipelineVertexInputStateCreateInfo vertexInput = vertexInputState(stack, state, program);

            VkPipelineInputAssemblyStateCreateInfo inputAssembly =
                    VkPipelineInputAssemblyStateCreateInfo.calloc(stack)
                            .sType$Default()
                            .topology(ActiniumTranslator.topology(key.topology()))
                            .primitiveRestartEnable(key.restart() && restartable(key.topology()));

            VkPipelineViewportStateCreateInfo viewportState = VkPipelineViewportStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .viewportCount(1)
                    .scissorCount(1);

            VkPipelineRasterizationStateCreateInfo raster = VkPipelineRasterizationStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .depthClampEnable(key.depthClamp() && VkContext.supportsDepthClamp())
                    .rasterizerDiscardEnable(key.discard())
                    .polygonMode(VkContext.supportsFillModeNonSolid() ? polygonMode(key.polygonMode()) : VK_POLYGON_MODE_FILL)
                    .cullMode(key.cull() ? cullMode(key.cullFace()) : VK_CULL_MODE_NONE)

                    .frontFace(frontFace(key))
                    .depthBiasEnable(key.depthBias())
                    .lineWidth(1.0f);

            VkPipelineMultisampleStateCreateInfo multisample = VkPipelineMultisampleStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .rasterizationSamples(FramebufferCache.passInfo(renderPass).samples())
                    .sampleShadingEnable(false);

            VkPipelineDepthStencilStateCreateInfo depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .depthTestEnable(key.depthTest())
                    .depthWriteEnable(key.depthWrite())
                    .depthCompareOp(compareOp(key.depthFunc()))
                    .depthBoundsTestEnable(false)
                    .stencilTestEnable(key.stencil() != null);
            if (key.stencil() != null) {
                ActiniumGLState.StencilOps stencil = key.stencil();
                depthStencil.front()
                        .compareOp(compareOp(stencil.frontFunc()))
                        .failOp(stencilOp(stencil.frontFail()))
                        .depthFailOp(stencilOp(stencil.frontDepthFail()))
                        .passOp(stencilOp(stencil.frontPass()));
                depthStencil.back()
                        .compareOp(compareOp(stencil.backFunc()))
                        .failOp(stencilOp(stencil.backFail()))
                        .depthFailOp(stencilOp(stencil.backDepthFail()))
                        .passOp(stencilOp(stencil.backPass()));
            }

            int colours = FramebufferCache.passInfo(renderPass).colours();
            VkPipelineColorBlendAttachmentState.Buffer blendAttachment =
                    VkPipelineColorBlendAttachmentState.calloc(colours, stack);
            java.util.List<Integer> perBuffer = key.bufferState();
            for (int i = 0; i < colours; i++) {
                int base = i * 6;
                boolean overridden = perBuffer != null && i < 8;
                int enable = overridden ? perBuffer.get(base) : -1;
                int mask = overridden ? perBuffer.get(base + 1) : -1;
                boolean ownFunc = overridden && perBuffer.get(base + 2) >= 0;
                blendAttachment.get(i)
                        .blendEnable(enable >= 0 ? enable == 1 : key.blend())
                        .srcColorBlendFactor(blendFactor(ownFunc ? perBuffer.get(base + 2) : key.blendSrcRgb()))
                        .dstColorBlendFactor(blendFactor(ownFunc ? perBuffer.get(base + 3) : key.blendDstRgb()))
                        .colorBlendOp(blendOp(key.blendEq()))
                        .srcAlphaBlendFactor(blendFactor(ownFunc ? perBuffer.get(base + 4) : key.blendSrcAlpha()))
                        .dstAlphaBlendFactor(blendFactor(ownFunc ? perBuffer.get(base + 5) : key.blendDstAlpha()))
                        .alphaBlendOp(blendOp(key.blendEqAlpha()))
                        .colorWriteMask(colorWriteMask(mask >= 0 ? mask : key.colorMask()));
            }

            VkPipelineColorBlendStateCreateInfo colorBlend = VkPipelineColorBlendStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .logicOpEnable(key.logicOp() >= 0 && VkContext.supportsLogicOp())
                    .logicOp(logicOp(key.logicOp()))
                    .pAttachments(blendAttachment);

            VkPipelineDynamicStateCreateInfo dynamic = VkPipelineDynamicStateCreateInfo.calloc(stack)
                    .sType$Default()
                    .pDynamicStates(stack.ints(
                            VK_DYNAMIC_STATE_VIEWPORT,
                            VK_DYNAMIC_STATE_SCISSOR,
                            VK_DYNAMIC_STATE_LINE_WIDTH,
                            VK_DYNAMIC_STATE_BLEND_CONSTANTS,
                            VK_DYNAMIC_STATE_DEPTH_BIAS,
                            VK_DYNAMIC_STATE_STENCIL_COMPARE_MASK,
                            VK_DYNAMIC_STATE_STENCIL_WRITE_MASK,
                            VK_DYNAMIC_STATE_STENCIL_REFERENCE));

            VkGraphicsPipelineCreateInfo.Buffer createInfo = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            createInfo.get(0)
                    .sType$Default()
                    .pStages(stages)
                    .pVertexInputState(vertexInput)
                    .pInputAssemblyState(inputAssembly)
                    .pViewportState(viewportState)
                    .pRasterizationState(raster)
                    .pMultisampleState(multisample)
                    .pDepthStencilState(depthStencil)
                    .pColorBlendState(colorBlend)
                    .pDynamicState(dynamic)
                    .layout(program.pipelineLayout)
                    .renderPass(renderPass)
                    .subpass(subpass);

            LongBuffer pPipeline = stack.mallocLong(1);
            int result = vkCreateGraphicsPipelines(
                    ctx.device(), pipelineCache(ctx), createInfo, null, pPipeline);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateGraphicsPipelines: "
                        + net.actinium.core.VkResults.describe(result));
            }

            long micros = (System.nanoTime() - start) / 1_000;
            LOGGER.debug("Built pipeline for program {} in {} us", key.program(), micros);
            return pPipeline.get(0);
        }
    }

    private record Attribute(int location, int binding, int format, long offset) {
    }

    private static VkPipelineVertexInputStateCreateInfo vertexInputState(MemoryStack stack, ActiniumGLState state,
                                                                         ActiniumGLState.GLProgram program) {
        ActiniumGLState.GLVertexArray vao = state.vertexArray(state.boundVertexArray());
        if (vao == null) {
            return VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
        }

        List<ActiniumGLState.VertexAttrib> bindingBuffers = new ArrayList<>();
        List<Attribute> attributes = new ArrayList<>();

        for (int location = 0; location < vao.attribs.length; location++) {
            ActiniumGLState.VertexAttrib attrib = vao.attribs[location];
            if (attrib == null || !attrib.enabled) {
                continue;
            }
            int binding = 0;
            while (binding < bindingBuffers.size() && !bindingBuffers.get(binding).sharesBinding(attrib)) {
                binding++;
            }
            if (binding == bindingBuffers.size()) {
                bindingBuffers.add(attrib);
            }
            attributes.add(new Attribute(location, binding, vertexFormat(attrib), attrib.offset));
        }

        if (!bindingBuffers.isEmpty()) {
            List<Attribute> original = new ArrayList<>(attributes);
            for (Map.Entry<Integer, String> semantic : program.vertexInputSemantics.entrySet()) {
                int source = -1;
                for (int index = 0; index < vao.elementNames.length; index++) {
                    if (semantic.getValue().equals(vao.elementNames[index]) && vao.attribs[index] != null && vao.attribs[index].enabled) {
                        source = index;
                        break;
                    }
                }
                if (source < 0 || source == semantic.getKey()) {
                    continue;
                }
                Attribute from = null;
                for (Attribute attribute : original) {
                    if (attribute.location() == source) {
                        from = attribute;
                    }
                }
                if (from == null) {
                    continue;
                }
                int target = semantic.getKey();
                attributes.removeIf(attribute -> attribute.location() == target);
                attributes.add(new Attribute(target, from.binding(), from.format(), from.offset()));
            }

            long firstOffset = attributes.get(0).offset();
            for (Map.Entry<Integer, String> input : program.vertexInputKinds.entrySet()) {
                boolean provided = false;
                for (Attribute attribute : attributes) {
                    if (attribute.location() == input.getKey()) {
                        provided = true;
                        break;
                    }
                }
                if (!provided) {
                    int format = switch (input.getValue()) {
                        case "i" -> VK_FORMAT_R32G32B32A32_SINT;
                        case "u" -> VK_FORMAT_R32G32B32A32_UINT;
                        default -> VK_FORMAT_R32G32B32A32_SFLOAT;
                    };
                    attributes.add(new Attribute(input.getKey(), CONSTANT_BINDING, format, "f".equals(input.getValue()) || input.getValue() == null ? 0 : 16));
                }
            }
        }

        for (int i = 0; i < attributes.size(); i++) {
            Attribute attribute = attributes.get(i);
            String kind = program.vertexInputKinds.get(attribute.location());
            int adjusted = "f".equals(kind) ? scaledFormat(attribute.format())
                    : "i".equals(kind) ? signedFormat(attribute.format())
                    : "u".equals(kind) ? unsignedFormat(attribute.format()) : attribute.format();
            if (adjusted != attribute.format()) {
                attributes.set(i, new Attribute(attribute.location(), attribute.binding(), adjusted, attribute.offset()));
            }
        }

        boolean constants = false;
        for (Attribute attribute : attributes) {
            constants |= attribute.binding() == CONSTANT_BINDING;
        }
        VkVertexInputBindingDescription.Buffer bindings =
                VkVertexInputBindingDescription.calloc(bindingBuffers.size() + (constants ? 1 : 0), stack);
        if (constants) {
            bindings.get(bindingBuffers.size()).binding(CONSTANT_BINDING).stride(0).inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
        }
        VkVertexInputBindingDivisorDescriptionEXT.Buffer divisors =
                VkVertexInputBindingDivisorDescriptionEXT.calloc(bindingBuffers.size(), stack);
        int divided = 0;
        for (int i = 0; i < bindingBuffers.size(); i++) {
            ActiniumGLState.VertexAttrib shared = bindingBuffers.get(i);
            if (shared.divisor > 1) {
                if (VkContext.supportsVertexDivisor()) {
                    divisors.get(divided++).binding(i).divisor(shared.divisor);
                } else {
                    ActiniumGL.reportOnce("vertex attribute divisor above 1 on this GPU");
                }
            }
            bindings.get(i)
                    .binding(i)
                    .stride(shared.effectiveStride())
                    .inputRate(shared.divisor > 0 ? VK_VERTEX_INPUT_RATE_INSTANCE : VK_VERTEX_INPUT_RATE_VERTEX);
        }

        if (Boolean.getBoolean("actinium.logPipelines") && program.attributeLocations.containsKey("mc_Entity")) {
            StringBuilder layout = new StringBuilder();
            for (Attribute attribute : attributes) {
                String name = "?";
                for (Map.Entry<String, Integer> entry : program.attributeLocations.entrySet()) {
                    if (entry.getValue() == attribute.location()) {
                        name = entry.getKey();
                    }
                }
                layout.append(name).append('@').append(attribute.location()).append(" fmt=").append(attribute.format())
                        .append(" off=").append(attribute.offset()).append(" kind=").append(program.vertexInputKinds.get(attribute.location())).append("; ");
            }
            LOGGER.info("Program {} vertex inputs: {}", program.name, layout);
        }

        VkVertexInputAttributeDescription.Buffer attrs =
                VkVertexInputAttributeDescription.calloc(attributes.size(), stack);
        for (int i = 0; i < attributes.size(); i++) {
            Attribute a = attributes.get(i);
            long offset = a.offset();
            if (offset > 0xFFFF_FFFFL) {
                LOGGER.warn("Vertex attribute offset {} exceeds Vulkan's 32-bit limit; clamped",
                        offset);
                offset = 0xFFFF_FFFFL;
            }
            attrs.get(i).location(a.location()).binding(a.binding()).format(a.format())
                    .offset((int) offset);
        }

        VkPipelineVertexInputStateCreateInfo inputState = VkPipelineVertexInputStateCreateInfo.calloc(stack)
                .sType$Default()
                .pVertexBindingDescriptions(bindings)
                .pVertexAttributeDescriptions(attrs);
        if (divided > 0) {
            inputState.pNext(VkPipelineVertexInputDivisorStateCreateInfoEXT.calloc(stack)
                    .sType$Default()
                    .pVertexBindingDivisors(divisors.limit(divided)));
        }
        return inputState;
    }

    static final int CONSTANT_BINDING = 15;

    private static int signedFormat(int format) {
        return switch (format) {
            case VK_FORMAT_R8_UINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8B8_UINT, VK_FORMAT_R8G8B8A8_UINT,
                 VK_FORMAT_R16_UINT, VK_FORMAT_R16G16_UINT, VK_FORMAT_R16G16B16_UINT, VK_FORMAT_R16G16B16A16_UINT,
                 VK_FORMAT_R32_UINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32B32_UINT, VK_FORMAT_R32G32B32A32_UINT -> format + 1;
            default -> format;
        };
    }

    private static int unsignedFormat(int format) {
        return switch (format) {
            case VK_FORMAT_R8_SINT, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8B8_SINT, VK_FORMAT_R8G8B8A8_SINT,
                 VK_FORMAT_R16_SINT, VK_FORMAT_R16G16_SINT, VK_FORMAT_R16G16B16_SINT, VK_FORMAT_R16G16B16A16_SINT,
                 VK_FORMAT_R32_SINT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32B32_SINT, VK_FORMAT_R32G32B32A32_SINT -> format - 1;
            default -> format;
        };
    }

    private static int scaledFormat(int format) {
        return switch (format) {
            case VK_FORMAT_R8_UINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8B8_UINT, VK_FORMAT_R8G8B8A8_UINT,
                 VK_FORMAT_R8_SINT, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8B8_SINT, VK_FORMAT_R8G8B8A8_SINT,
                 VK_FORMAT_R16_UINT, VK_FORMAT_R16G16_UINT, VK_FORMAT_R16G16B16_UINT, VK_FORMAT_R16G16B16A16_UINT,
                 VK_FORMAT_R16_SINT, VK_FORMAT_R16G16_SINT, VK_FORMAT_R16G16B16_SINT, VK_FORMAT_R16G16B16A16_SINT -> format - 2;
            default -> format;
        };
    }

    private static int vertexFormat(ActiniumGLState.VertexAttrib a) {
        int size = Math.clamp(a.size, 1, 4);
        return switch (a.type) {
            case GLConstants.GL_FLOAT -> switch (size) {
                case 1 -> VK_FORMAT_R32_SFLOAT;
                case 2 -> VK_FORMAT_R32G32_SFLOAT;
                case 3 -> VK_FORMAT_R32G32B32_SFLOAT;
                default -> VK_FORMAT_R32G32B32A32_SFLOAT;
            };
            case GLConstants.GL_UNSIGNED_BYTE -> a.normalized
                    ? switch (size) {
                        case 1 -> VK_FORMAT_R8_UNORM;
                        case 2 -> VK_FORMAT_R8G8_UNORM;
                        case 3 -> VK_FORMAT_R8G8B8_UNORM;
                        default -> VK_FORMAT_R8G8B8A8_UNORM;
                    }
                    : switch (size) {
                        case 1 -> VK_FORMAT_R8_UINT;
                        case 2 -> VK_FORMAT_R8G8_UINT;
                        case 3 -> VK_FORMAT_R8G8B8_UINT;
                        default -> VK_FORMAT_R8G8B8A8_UINT;
                    };
            case GLConstants.GL_BYTE -> a.normalized
                    ? switch (size) {
                        case 1 -> VK_FORMAT_R8_SNORM;
                        case 2 -> VK_FORMAT_R8G8_SNORM;
                        case 3 -> VK_FORMAT_R8G8B8_SNORM;
                        default -> VK_FORMAT_R8G8B8A8_SNORM;
                    }
                    : switch (size) {
                        case 1 -> VK_FORMAT_R8_SINT;
                        case 2 -> VK_FORMAT_R8G8_SINT;
                        case 3 -> VK_FORMAT_R8G8B8_SINT;
                        default -> VK_FORMAT_R8G8B8A8_SINT;
                    };
            case GLConstants.GL_UNSIGNED_SHORT -> a.normalized
                    ? switch (size) {
                        case 1 -> VK_FORMAT_R16_UNORM;
                        case 2 -> VK_FORMAT_R16G16_UNORM;
                        case 3 -> VK_FORMAT_R16G16B16_UNORM;
                        default -> VK_FORMAT_R16G16B16A16_UNORM;
                    }
                    : switch (size) {
                        case 1 -> VK_FORMAT_R16_UINT;
                        case 2 -> VK_FORMAT_R16G16_UINT;
                        case 3 -> VK_FORMAT_R16G16B16_UINT;
                        default -> VK_FORMAT_R16G16B16A16_UINT;
                    };
            case GLConstants.GL_SHORT -> a.normalized
                    ? switch (size) {
                        case 1 -> VK_FORMAT_R16_SNORM;
                        case 2 -> VK_FORMAT_R16G16_SNORM;
                        case 3 -> VK_FORMAT_R16G16B16_SNORM;
                        default -> VK_FORMAT_R16G16B16A16_SNORM;
                    }
                    : switch (size) {
                        case 1 -> VK_FORMAT_R16_SINT;
                        case 2 -> VK_FORMAT_R16G16_SINT;
                        case 3 -> VK_FORMAT_R16G16B16_SINT;
                        default -> VK_FORMAT_R16G16B16A16_SINT;
                    };
            case GLConstants.GL_INT -> switch (size) {
                case 1 -> VK_FORMAT_R32_SINT;
                case 2 -> VK_FORMAT_R32G32_SINT;
                case 3 -> VK_FORMAT_R32G32B32_SINT;
                default -> VK_FORMAT_R32G32B32A32_SINT;
            };
            case GLConstants.GL_UNSIGNED_INT -> switch (size) {
                case 1 -> VK_FORMAT_R32_UINT;
                case 2 -> VK_FORMAT_R32G32_UINT;
                case 3 -> VK_FORMAT_R32G32B32_UINT;
                default -> VK_FORMAT_R32G32B32A32_UINT;
            };
            default -> throw new IllegalArgumentException(
                    "Unsupported vertex attribute type 0x" + Integer.toHexString(a.type));
        };
    }

    private static boolean restartable(int glMode) {
        return glMode == GLConstants.GL_LINE_STRIP || glMode == GLConstants.GL_TRIANGLE_STRIP || glMode == GLConstants.GL_TRIANGLE_FAN;
    }

    private static int stencilOp(int glOp) {
        return switch (glOp) {
            case 0x0000 -> VK_STENCIL_OP_ZERO;
            case 0x1E01 -> VK_STENCIL_OP_REPLACE;
            case 0x1E02 -> VK_STENCIL_OP_INCREMENT_AND_CLAMP;
            case 0x1E03 -> VK_STENCIL_OP_DECREMENT_AND_CLAMP;
            case 0x150A -> VK_STENCIL_OP_INVERT;
            case 0x8507 -> VK_STENCIL_OP_INCREMENT_AND_WRAP;
            case 0x8508 -> VK_STENCIL_OP_DECREMENT_AND_WRAP;
            default -> VK_STENCIL_OP_KEEP;
        };
    }

    private static int logicOp(int glOp) {
        return glOp >= 0x1500 && glOp <= 0x150F ? glOp - 0x1500 : VK_LOGIC_OP_COPY;
    }

    private static int compareOp(int glFunc) {
        return switch (glFunc) {
            case GLConstants.GL_NEVER -> VK_COMPARE_OP_NEVER;
            case GLConstants.GL_LESS -> VK_COMPARE_OP_LESS;
            case GLConstants.GL_EQUAL -> VK_COMPARE_OP_EQUAL;
            case GLConstants.GL_LEQUAL -> VK_COMPARE_OP_LESS_OR_EQUAL;
            case GLConstants.GL_GREATER -> VK_COMPARE_OP_GREATER;
            case GLConstants.GL_NOTEQUAL -> VK_COMPARE_OP_NOT_EQUAL;
            case GLConstants.GL_GEQUAL -> VK_COMPARE_OP_GREATER_OR_EQUAL;
            default -> VK_COMPARE_OP_ALWAYS;
        };
    }

    private static int blendFactor(int glFactor) {
        return switch (glFactor) {
            case GLConstants.GL_ZERO -> VK_BLEND_FACTOR_ZERO;
            case GLConstants.GL_ONE -> VK_BLEND_FACTOR_ONE;
            case GLConstants.GL_SRC_COLOR -> VK_BLEND_FACTOR_SRC_COLOR;
            case GLConstants.GL_ONE_MINUS_SRC_COLOR -> VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
            case GLConstants.GL_SRC_ALPHA -> VK_BLEND_FACTOR_SRC_ALPHA;
            case GLConstants.GL_ONE_MINUS_SRC_ALPHA -> VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
            case GLConstants.GL_DST_ALPHA -> VK_BLEND_FACTOR_DST_ALPHA;
            case GLConstants.GL_ONE_MINUS_DST_ALPHA -> VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
            case GLConstants.GL_DST_COLOR -> VK_BLEND_FACTOR_DST_COLOR;
            case GLConstants.GL_ONE_MINUS_DST_COLOR -> VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
            case 0x0308 -> VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
            case 0x8001 -> VK_BLEND_FACTOR_CONSTANT_COLOR;
            case 0x8002 -> VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_COLOR;
            case 0x8003 -> VK_BLEND_FACTOR_CONSTANT_ALPHA;
            case 0x8004 -> VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_ALPHA;
            case 0x88F9 -> VK_BLEND_FACTOR_SRC1_COLOR;
            case 0x88FA -> VK_BLEND_FACTOR_ONE_MINUS_SRC1_COLOR;
            case 0x8589 -> VK_BLEND_FACTOR_SRC1_ALPHA;
            case 0x88FB -> VK_BLEND_FACTOR_ONE_MINUS_SRC1_ALPHA;
            default -> VK_BLEND_FACTOR_ONE;
        };
    }

    private static int blendOp(int glEquation) {
        return switch (glEquation) {
            case GLConstants.GL_FUNC_SUBTRACT -> VK_BLEND_OP_SUBTRACT;
            case GLConstants.GL_FUNC_REVERSE_SUBTRACT -> VK_BLEND_OP_REVERSE_SUBTRACT;
            case GLConstants.GL_MIN -> VK_BLEND_OP_MIN;
            case GLConstants.GL_MAX -> VK_BLEND_OP_MAX;
            default -> VK_BLEND_OP_ADD;
        };
    }

    private static int frontFace(ActiniumGLState.PipelineKey key) {
        boolean flipped = key.framebuffer() == 0;
        boolean counterClockwise = key.frontFace() == GLConstants.GL_CCW;
        if (!flipped) {
            counterClockwise = !counterClockwise;
        }
        return counterClockwise ? VK_FRONT_FACE_COUNTER_CLOCKWISE : VK_FRONT_FACE_CLOCKWISE;
    }

    private static int cullMode(int glFace) {
        return switch (glFace) {
            case GLConstants.GL_FRONT -> VK_CULL_MODE_FRONT_BIT;
            case GLConstants.GL_FRONT_AND_BACK -> VK_CULL_MODE_FRONT_AND_BACK;
            default -> VK_CULL_MODE_BACK_BIT;
        };
    }

    private static int polygonMode(int glMode) {
        return switch (glMode) {
            case GLConstants.GL_LINE -> VK_POLYGON_MODE_LINE;
            case GLConstants.GL_POINT -> VK_POLYGON_MODE_POINT;
            default -> VK_POLYGON_MODE_FILL;
        };
    }

    private static int colorWriteMask(int packed) {
        int mask = 0;
        if ((packed & 1) != 0) mask |= VK_COLOR_COMPONENT_R_BIT;
        if ((packed & 2) != 0) mask |= VK_COLOR_COMPONENT_G_BIT;
        if ((packed & 4) != 0) mask |= VK_COLOR_COMPONENT_B_BIT;
        if ((packed & 8) != 0) mask |= VK_COLOR_COMPONENT_A_BIT;
        return mask;
    }

    static long pipelineCache(VulkanBackend ctx) {
        if (pipelineCacheObject == VK_NULL_HANDLE) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                org.lwjgl.vulkan.VkPipelineCacheCreateInfo info =
                        org.lwjgl.vulkan.VkPipelineCacheCreateInfo.calloc(stack).sType$Default();
                LongBuffer pCache = stack.mallocLong(1);
                if (vkCreatePipelineCache(ctx.device(), info, null, pCache) == VK_SUCCESS) {
                    pipelineCacheObject = pCache.get(0);
                }
            }
        }
        return pipelineCacheObject;
    }
}
