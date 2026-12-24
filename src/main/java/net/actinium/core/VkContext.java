package net.actinium.core;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.util.vma.VmaVulkanFunctions;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkLayerProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures2;
import org.lwjgl.vulkan.VkPhysicalDeviceConditionalRenderingFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDevicePrimitivesGeneratedQueryFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties2;
import org.lwjgl.vulkan.VkPhysicalDeviceTransformFeedbackFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceTransformFeedbackPropertiesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.lwjgl.glfw.GLFWVulkan.glfwCreateWindowSurface;
import static org.lwjgl.glfw.GLFWVulkan.glfwGetRequiredInstanceExtensions;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.util.vma.Vma.vmaCreateAllocator;
import static org.lwjgl.util.vma.Vma.vmaDestroyAllocator;
import static org.lwjgl.vulkan.KHRSurface.vkDestroySurfaceKHR;
import static org.lwjgl.vulkan.KHRSurface.vkGetPhysicalDeviceSurfaceSupportKHR;
import static org.lwjgl.vulkan.KHRSwapchain.VK_KHR_SWAPCHAIN_EXTENSION_NAME;
import static org.lwjgl.vulkan.VK10.*;
import static org.lwjgl.vulkan.VK11.VK_API_VERSION_1_1;
import static org.lwjgl.vulkan.VK11.vkGetPhysicalDeviceFeatures2;
import static org.lwjgl.vulkan.VK11.vkGetPhysicalDeviceProperties2;
import static org.lwjgl.vulkan.VK12.VK_API_VERSION_1_2;

public final class VkContext {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/VkContext");

    private static final String VK_KHR_DYNAMIC_RENDERING = "VK_KHR_dynamic_rendering";
    private static final String VK_EXT_EXTERNAL_MEMORY_HOST = "VK_EXT_external_memory_host";

    private static final String VK_EXT_VERTEX_ATTRIBUTE_DIVISOR = "VK_EXT_vertex_attribute_divisor";
    private static final String VK_EXT_TRANSFORM_FEEDBACK = "VK_EXT_transform_feedback";
    private static final String VK_EXT_CONDITIONAL_RENDERING = "VK_EXT_conditional_rendering";
    private static final String VK_EXT_PRIMITIVES_GENERATED_QUERY = "VK_EXT_primitives_generated_query";
    private static final String VK_KHR_EXTERNAL_MEMORY = "VK_KHR_external_memory";
    private static final String VK_KHR_EXTERNAL_SEMAPHORE = "VK_KHR_external_semaphore";

    private static VkContext INSTANCE;

    private static boolean logicOp;
    private static boolean depthClamp;
    private static boolean fillModeNonSolid;
    private static boolean wideLines;
    private static boolean preciseOcclusion;
    private static boolean vertexDivisor;
    private static boolean transformFeedback;
    private static boolean transformFeedbackDraw;
    private static boolean geometryStreams;
    private static boolean conditionalRendering;
    private static boolean primitivesQueryStreams;
    private static boolean primitivesQuery;

    private final VkInstance instance;
    private final VkPhysicalDevice physicalDevice;
    private final VkDevice device;
    private final VkQueue graphicsQueue;
    private final VkQueue presentQueue;
    private final long surface;
    private final long allocator;
    private final int graphicsFamily;
    private final int presentFamily;
    private final Set<String> enabledDeviceExtensions;
    private final String deviceName;
    private final long debugMessenger;
    private final boolean headless;

    private VkContext(long windowHandle, boolean validation) {
        this.headless = windowHandle == NULL;
        this.instance = createInstance(validation);
        this.debugMessenger = validation ? VkDebug.install(instance) : NULL;
        this.surface = createSurface(windowHandle);

        PhysicalDeviceChoice choice = pickPhysicalDevice();
        this.physicalDevice = choice.device;
        this.graphicsFamily = choice.graphicsFamily;
        this.presentFamily = choice.presentFamily;
        this.enabledDeviceExtensions = choice.extensions;
        this.deviceName = choice.name;

        this.device = createLogicalDevice();

        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer pQueue = stack.mallocPointer(1);
            vkGetDeviceQueue(device, graphicsFamily, 0, pQueue);
            this.graphicsQueue = new VkQueue(pQueue.get(0), device);
            vkGetDeviceQueue(device, presentFamily, 0, pQueue);
            this.presentQueue = new VkQueue(pQueue.get(0), device);
        }

        this.allocator = createAllocator();

        LOGGER.info("Vulkan device: {} (graphics family {}, present family {})",
                deviceName, graphicsFamily, presentFamily);
        LOGGER.info("Device extensions enabled: {}", enabledDeviceExtensions);
    }

    public static synchronized VkContext bootstrap(long windowHandle, boolean validation) {
        if (INSTANCE != null) {
            throw new IllegalStateException("VkContext already bootstrapped");
        }
        MemoryStackSize.verify();
        INSTANCE = new VkContext(windowHandle, validation);
        return INSTANCE;
    }

    public static VkContext get() {
        VkContext ctx = INSTANCE;
        if (ctx == null) {
            throw new IllegalStateException(
                    "Vulkan context not initialised. Actinium's Window mixin did not run — "
                            + "another mod probably replaced com.mojang.blaze3d.platform.Window construction.");
        }
        return ctx;
    }

    public static boolean isInitialised() {
        return INSTANCE != null;
    }

    public void destroy() {
        vkDeviceWaitIdle(device);
        vmaDestroyAllocator(allocator);
        vkDestroyDevice(device, null);
        if (surface != NULL) {
            vkDestroySurfaceKHR(instance, surface, null);
        }
        if (debugMessenger != NULL) {
            VkDebug.remove(instance, debugMessenger);
        }
        vkDestroyInstance(instance, null);
        INSTANCE = null;
    }

    private VkInstance createInstance(boolean validation) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
        VkApplicationInfo appInfo = VkApplicationInfo.calloc(stack)
                .sType$Default()
                .pApplicationName(stack.UTF8("Minecraft"))
                .applicationVersion(VK_MAKE_VERSION(1, 21, 1))
                .pEngineName(stack.UTF8("Actinium"))
                .engineVersion(VK_MAKE_VERSION(1, 0, 0))

                .apiVersion(VK_API_VERSION_1_2);

        List<String> wanted = new ArrayList<>();
        if (!headless) {
            PointerBuffer glfwExtensions = glfwGetRequiredInstanceExtensions();
            if (glfwExtensions == null) {
                throw new IllegalStateException(
                        "GLFW reports no Vulkan surface extensions. The platform has no usable Vulkan loader.");
            }
            for (int i = 0; i < glfwExtensions.capacity(); i++) {
                wanted.add(glfwExtensions.getStringUTF8(i));
            }
        }
        if (validation) {
            wanted.add("VK_EXT_debug_utils");
        }

        PointerBuffer ppExtensions = stack.mallocPointer(wanted.size());
        for (String ext : wanted) {
            ppExtensions.put(stack.UTF8(ext));
        }
        ppExtensions.flip();

        VkInstanceCreateInfo createInfo = VkInstanceCreateInfo.calloc(stack)
                .sType$Default()
                .pApplicationInfo(appInfo)
                .ppEnabledExtensionNames(ppExtensions);

        if (validation && hasValidationLayer(stack)) {
            createInfo.ppEnabledLayerNames(stack.pointers(stack.UTF8("VK_LAYER_KHRONOS_validation")));
        } else if (validation) {
            LOGGER.warn("Validation requested but VK_LAYER_KHRONOS_validation is not installed; continuing without.");
        }

        PointerBuffer pInstance = stack.mallocPointer(1);
        check(vkCreateInstance(createInfo, null, pInstance), "vkCreateInstance");
        long handle = pInstance.get(0);

        return new VkInstance(handle, createInfo);
        }
    }

    private static boolean hasValidationLayer(MemoryStack stack) {
        IntBuffer pCount = stack.mallocInt(1);
        vkEnumerateInstanceLayerProperties(pCount, null);
        VkLayerProperties.Buffer layers = VkLayerProperties.malloc(pCount.get(0), stack);
        vkEnumerateInstanceLayerProperties(pCount, layers);
        for (VkLayerProperties layer : layers) {
            if ("VK_LAYER_KHRONOS_validation".equals(layer.layerNameString())) {
                return true;
            }
        }
        return false;
    }

    private long createSurface(long windowHandle) {
        if (headless) {
            LOGGER.info("No window handle given; bringing the device up without a surface");
            return NULL;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer pSurface = stack.mallocLong(1);
            check(glfwCreateWindowSurface(instance, windowHandle, null, pSurface),
                    "glfwCreateWindowSurface");
            return pSurface.get(0);
        }
    }

    private record PhysicalDeviceChoice(
            VkPhysicalDevice device, int graphicsFamily, int presentFamily,
            Set<String> extensions, String name, int score) {
    }

    private PhysicalDeviceChoice pickPhysicalDevice() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
        IntBuffer pCount = stack.mallocInt(1);
        check(vkEnumeratePhysicalDevices(instance, pCount, null), "vkEnumeratePhysicalDevices");
        int count = pCount.get(0);
        if (count == 0) {
            throw new IllegalStateException("No Vulkan-capable GPU found.");
        }
        PointerBuffer pDevices = stack.mallocPointer(count);
        vkEnumeratePhysicalDevices(instance, pCount, pDevices);

        PhysicalDeviceChoice best = null;
        for (int i = 0; i < count; i++) {
            VkPhysicalDevice candidate = new VkPhysicalDevice(pDevices.get(i), instance);
            PhysicalDeviceChoice evaluated;

            try (MemoryStack inner = MemoryStack.stackPush()) {
                evaluated = evaluate(inner, candidate);
            }
            if (evaluated != null && (best == null || evaluated.score > best.score)) {
                best = evaluated;
            }
        }
        if (best == null) {
            throw new IllegalStateException(headless
                    ? "No Vulkan device exposes a graphics queue."
                    : "No GPU exposes a graphics+present queue with VK_KHR_swapchain.");
        }
        return best;
        }
    }

    private PhysicalDeviceChoice evaluate(MemoryStack stack, VkPhysicalDevice candidate) {
        Set<String> available = deviceExtensions(candidate);
        if (!headless && !available.contains(VK_KHR_SWAPCHAIN_EXTENSION_NAME)) {
            return null;
        }

        IntBuffer pCount = stack.mallocInt(1);
        vkGetPhysicalDeviceQueueFamilyProperties(candidate, pCount, null);
        VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.malloc(pCount.get(0), stack);
        vkGetPhysicalDeviceQueueFamilyProperties(candidate, pCount, families);

        int graphics = -1;
        int present = -1;
        IntBuffer pSupported = stack.mallocInt(1);
        for (int i = 0; i < families.capacity(); i++) {
            boolean graphicsCapable = (families.get(i).queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0;
            if (graphics < 0 && graphicsCapable) {
                graphics = i;
            }
            if (headless) {
                if (graphics >= 0) {
                    present = graphics;
                    break;
                }
                continue;
            }

            vkGetPhysicalDeviceSurfaceSupportKHR(candidate, i, surface, pSupported);
            if (present < 0 && pSupported.get(0) == VK_TRUE) {
                present = i;
            }

            if (graphicsCapable && pSupported.get(0) == VK_TRUE) {
                graphics = i;
                present = i;
                break;
            }
        }
        if (graphics < 0 || present < 0) {
            return null;
        }

        VkPhysicalDeviceProperties props = VkPhysicalDeviceProperties.malloc(stack);
        vkGetPhysicalDeviceProperties(candidate, props);

        int score = switch (props.deviceType()) {
            case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU -> 1000;
            case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU -> 500;
            case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU -> 100;
            default -> 10;
        };
        score += props.limits().maxImageDimension2D() / 1024;
        if (graphics == present) {
            score += 50;
        }

        Set<String> enable = new HashSet<>();
        if (!headless) {
            enable.add(VK_KHR_SWAPCHAIN_EXTENSION_NAME);
        }
        for (String opt : List.of(VK_KHR_DYNAMIC_RENDERING, VK_EXT_EXTERNAL_MEMORY_HOST, VK_EXT_VERTEX_ATTRIBUTE_DIVISOR,
                VK_EXT_TRANSFORM_FEEDBACK, VK_EXT_CONDITIONAL_RENDERING,
                VK_EXT_PRIMITIVES_GENERATED_QUERY, VK_KHR_EXTERNAL_MEMORY, VK_KHR_EXTERNAL_SEMAPHORE)) {
            if (available.contains(opt)) {
                enable.add(opt);
            }
        }

        return new PhysicalDeviceChoice(candidate, graphics, present, enable, props.deviceNameString(), score);
    }

    private static Set<String> deviceExtensions(VkPhysicalDevice pd) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer pCount = stack.mallocInt(1);
            vkEnumerateDeviceExtensionProperties(pd, (String) null, pCount, null);
            int count = pCount.get(0);

            VkExtensionProperties.Buffer props = VkExtensionProperties.malloc(count);
            try {
                vkEnumerateDeviceExtensionProperties(pd, (String) null, pCount, props);
                Set<String> names = new HashSet<>(count);
                for (VkExtensionProperties p : props) {
                    names.add(p.extensionNameString());
                }
                return names;
            } finally {
                props.free();
            }
        }
    }

    private VkDevice createLogicalDevice() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
        int[] uniqueFamilies = graphicsFamily == presentFamily
                ? new int[]{graphicsFamily}
                : new int[]{graphicsFamily, presentFamily};

        VkDeviceQueueCreateInfo.Buffer queueInfos = VkDeviceQueueCreateInfo.calloc(uniqueFamilies.length, stack);
        for (int i = 0; i < uniqueFamilies.length; i++) {
            queueInfos.get(i)
                    .sType$Default()
                    .queueFamilyIndex(uniqueFamilies[i])
                    .pQueuePriorities(stack.floats(1.0f));
        }

        VkPhysicalDeviceFeatures supported = VkPhysicalDeviceFeatures.calloc(stack);
        vkGetPhysicalDeviceFeatures(physicalDevice, supported);
        VkPhysicalDeviceFeatures features = VkPhysicalDeviceFeatures.calloc(stack)
                .geometryShader(supported.geometryShader())
                .independentBlend(supported.independentBlend())
                .dualSrcBlend(supported.dualSrcBlend())
                .logicOp(supported.logicOp())
                .depthClamp(supported.depthClamp())
                .fillModeNonSolid(supported.fillModeNonSolid())
                .wideLines(supported.wideLines())
                .largePoints(supported.largePoints())
                .occlusionQueryPrecise(supported.occlusionQueryPrecise())
                .fragmentStoresAndAtomics(supported.fragmentStoresAndAtomics())
                .vertexPipelineStoresAndAtomics(supported.vertexPipelineStoresAndAtomics())
                .shaderStorageImageReadWithoutFormat(supported.shaderStorageImageReadWithoutFormat())
                .shaderStorageImageWriteWithoutFormat(supported.shaderStorageImageWriteWithoutFormat())

                .multiDrawIndirect(true)
                .drawIndirectFirstInstance(true)
                .samplerAnisotropy(true)

                .shaderSampledImageArrayDynamicIndexing(true);

        logicOp = supported.logicOp();
        depthClamp = supported.depthClamp();
        fillModeNonSolid = supported.fillModeNonSolid();
        wideLines = supported.wideLines();
        preciseOcclusion = supported.occlusionQueryPrecise();

        VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT divisor = VkPhysicalDeviceVertexAttributeDivisorFeaturesEXT.calloc(stack).sType$Default();
        if (enabledDeviceExtensions.contains(VK_EXT_VERTEX_ATTRIBUTE_DIVISOR)) {
            vkGetPhysicalDeviceFeatures2(physicalDevice, VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(divisor));
            divisor.vertexAttributeInstanceRateZeroDivisor(false);
        }
        vertexDivisor = divisor.vertexAttributeInstanceRateDivisor();

        VkPhysicalDeviceTransformFeedbackFeaturesEXT feedback = VkPhysicalDeviceTransformFeedbackFeaturesEXT.calloc(stack).sType$Default();
        if (enabledDeviceExtensions.contains(VK_EXT_TRANSFORM_FEEDBACK)) {
            vkGetPhysicalDeviceFeatures2(physicalDevice, VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(feedback));
            VkPhysicalDeviceTransformFeedbackPropertiesEXT limits = VkPhysicalDeviceTransformFeedbackPropertiesEXT.calloc(stack).sType$Default();
            vkGetPhysicalDeviceProperties2(physicalDevice, VkPhysicalDeviceProperties2.calloc(stack).sType$Default().pNext(limits));
            transformFeedbackDraw = feedback.transformFeedback() && limits.transformFeedbackDraw();
        }
        transformFeedback = feedback.transformFeedback();
        geometryStreams = transformFeedback && feedback.geometryStreams();

        VkPhysicalDeviceConditionalRenderingFeaturesEXT conditional = VkPhysicalDeviceConditionalRenderingFeaturesEXT.calloc(stack).sType$Default();
        if (enabledDeviceExtensions.contains(VK_EXT_CONDITIONAL_RENDERING)) {
            vkGetPhysicalDeviceFeatures2(physicalDevice, VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(conditional));
            conditional.inheritedConditionalRendering(false);
        }
        conditionalRendering = conditional.conditionalRendering();

        VkPhysicalDevicePrimitivesGeneratedQueryFeaturesEXT primitives = VkPhysicalDevicePrimitivesGeneratedQueryFeaturesEXT.calloc(stack).sType$Default();
        if (transformFeedback && enabledDeviceExtensions.contains(VK_EXT_PRIMITIVES_GENERATED_QUERY)) {
            vkGetPhysicalDeviceFeatures2(physicalDevice, VkPhysicalDeviceFeatures2.calloc(stack).sType$Default().pNext(primitives));
        }
        primitivesQuery = primitives.primitivesGeneratedQuery() && primitives.primitivesGeneratedQueryWithRasterizerDiscard();
        primitivesQueryStreams = primitivesQuery && primitives.primitivesGeneratedQueryWithNonZeroStreams();

        PointerBuffer ppExtensions = stack.mallocPointer(enabledDeviceExtensions.size());
        for (String ext : enabledDeviceExtensions) {
            ppExtensions.put(stack.UTF8(ext));
        }
        ppExtensions.flip();

        VkDeviceCreateInfo createInfo = VkDeviceCreateInfo.calloc(stack)
                .sType$Default()
                .pQueueCreateInfos(queueInfos)
                .pEnabledFeatures(features)
                .ppEnabledExtensionNames(ppExtensions);
        if (vertexDivisor) {
            createInfo.pNext(divisor);
        }
        if (transformFeedback) {
            createInfo.pNext(feedback);
        }
        if (conditionalRendering) {
            createInfo.pNext(conditional);
        }
        if (primitivesQuery) {
            createInfo.pNext(primitives);
        }

        PointerBuffer pDevice = stack.mallocPointer(1);
        check(vkCreateDevice(physicalDevice, createInfo, null, pDevice), "vkCreateDevice");
        return new VkDevice(pDevice.get(0), physicalDevice, createInfo, VK_API_VERSION_1_2);
        }
    }

    private long createAllocator() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
        VmaVulkanFunctions functions = VmaVulkanFunctions.calloc(stack)
                .set(instance, device);

        VmaAllocatorCreateInfo createInfo = VmaAllocatorCreateInfo.calloc(stack)
                .physicalDevice(physicalDevice)
                .device(device)
                .instance(instance)
                .pVulkanFunctions(functions)
                .vulkanApiVersion(VK_API_VERSION_1_2);

        PointerBuffer pAllocator = stack.mallocPointer(1);
        check(vmaCreateAllocator(createInfo, pAllocator), "vmaCreateAllocator");
        return pAllocator.get(0);
        }
    }

    public static boolean supportsLogicOp() {
        return logicOp;
    }

    public static boolean supportsDepthClamp() {
        return depthClamp;
    }

    public static boolean supportsFillModeNonSolid() {
        return fillModeNonSolid;
    }

    public static boolean supportsPreciseOcclusion() {
        return preciseOcclusion;
    }

    public static boolean supportsTransformFeedback() {
        return transformFeedback;
    }

    public static boolean supportsTransformFeedbackDraw() {
        return transformFeedbackDraw;
    }

    public static boolean supportsConditionalRendering() {
        return conditionalRendering;
    }

    public static boolean supportsGeometryStreams() {
        return geometryStreams;
    }

    public static boolean supportsPrimitivesQuery(int stream) {
        return stream == 0 ? primitivesQuery : primitivesQueryStreams;
    }

    public static boolean supportsVertexDivisor() {
        return vertexDivisor;
    }

    public static boolean supportsWideLines() {
        return wideLines;
    }

    public VkInstance instance() {
        return instance;
    }

    public VkPhysicalDevice physicalDevice() {
        return physicalDevice;
    }

    public VkDevice device() {
        return device;
    }

    public VkQueue graphicsQueue() {
        return graphicsQueue;
    }

    public VkQueue presentQueue() {
        return presentQueue;
    }

    public long surface() {
        return surface;
    }

    public long allocator() {
        return allocator;
    }

    public int graphicsFamily() {
        return graphicsFamily;
    }

    public int presentFamily() {
        return presentFamily;
    }

    public String deviceName() {
        return deviceName;
    }

    public boolean isHeadless() {
        return headless;
    }

    public boolean supportsExternalInterop() {
        return enabledDeviceExtensions.contains(VK_KHR_EXTERNAL_MEMORY)
                && enabledDeviceExtensions.contains(VK_KHR_EXTERNAL_SEMAPHORE);
    }

    public boolean hasExtension(String name) {
        return enabledDeviceExtensions.contains(name);
    }

    public static void check(int result, String call) {
        if (result != VK_SUCCESS) {
            throw new IllegalStateException(call + " failed: " + VkResults.describe(result));
        }
    }

    @SuppressWarnings("unused")
    private static int minApi() {
        return VK_API_VERSION_1_1;
    }
}
