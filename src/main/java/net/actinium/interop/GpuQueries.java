package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import net.actinium.core.VkContext;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.vulkan.EXTPrimitivesGeneratedQuery.VK_QUERY_TYPE_PRIMITIVES_GENERATED_EXT;
import static org.lwjgl.vulkan.EXTTransformFeedback.*;
import static org.lwjgl.vulkan.VK10.*;

public final class GpuQueries {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/Queries");

    private static final int GL_SAMPLES_PASSED = 0x8914;
    private static final int GL_ANY_SAMPLES_PASSED = 0x8C2F;
    private static final int GL_ANY_SAMPLES_PASSED_CONSERVATIVE = 0x8D6A;
    private static final int GL_TIME_ELAPSED = 0x88BF;
    private static final int GL_TIMESTAMP = 0x8E28;
    private static final int GL_PRIMITIVES_GENERATED = 0x8C87;
    private static final int GL_TRANSFORM_FEEDBACK_PRIMITIVES_WRITTEN = 0x8C88;

    private static final int SLOTS_PER_POOL = 128;
    private static final int POLLS_BEFORE_FLUSH = 64;
    private static final long TIMEOUT_NANOS = 2_000_000_000L;

    private record Slot(long pool, int index, int type) {
    }

    private static final class Segment {
        final Slot slot;
        final int stream;
        final long epoch = TransferQueue.epoch();
        int users;
        boolean resolved;
        long value;
        long needed;

        Segment(Slot slot, int stream) {
            this.slot = slot;
            this.stream = stream;
        }
    }

    private static final class Query {
        final int target;
        final int stream;
        final List<Segment> segments = new ArrayList<>();
        int polls;

        Query(int target, int stream) {
            this.target = target;
            this.stream = stream;
        }
    }

    private static final Map<Integer, Query> QUERIES = new HashMap<>();
    private static final Map<Integer, Integer> ACTIVE = new HashMap<>();
    private static final List<Query> COUNTING = new ArrayList<>();
    private static final Map<Integer, Deque<Slot>> FREE = new HashMap<>();
    private static final List<Long> POOLS = new ArrayList<>();

    private static final List<Segment> RUNNING = new ArrayList<>();
    private static int nextName = 1;
    private static double nanosPerTick;
    private static long timestampMask;
    private static long clockOffset;
    private static boolean clockKnown;

    private GpuQueries() {
    }

    public static int gen() {
        return nextName++;
    }

    public static void delete(int name) {
        if (ACTIVE.containsValue(name)) {
            Query running = QUERIES.get(name);
            end(running.target, running.stream);
        }
        forget(QUERIES.remove(name));
    }

    public static boolean exists(int name) {
        return QUERIES.containsKey(name);
    }

    private static boolean occlusion(int target) {
        return target == GL_SAMPLES_PASSED || target == GL_ANY_SAMPLES_PASSED || target == GL_ANY_SAMPLES_PASSED_CONSERVATIVE;
    }

    private static int activeKey(int target, int stream) {
        return stream << 16 | target;
    }

    private static int counterType(int target, int stream) {
        if (occlusion(target)) {
            return VK_QUERY_TYPE_OCCLUSION;
        }
        if (target == GL_PRIMITIVES_GENERATED && VkContext.supportsPrimitivesQuery(stream)) {
            return VK_QUERY_TYPE_PRIMITIVES_GENERATED_EXT;
        }
        boolean primitives = target == GL_PRIMITIVES_GENERATED || target == GL_TRANSFORM_FEEDBACK_PRIMITIVES_WRITTEN;
        return primitives && VkContext.supportsTransformFeedback() ? VK_QUERY_TYPE_TRANSFORM_FEEDBACK_STREAM_EXT : -1;
    }

    static boolean occlusionQuery(int name) {
        Query query = QUERIES.get(name);
        return query != null && occlusion(query.target);
    }

    static boolean singleSegment(int name) {
        Query query = QUERIES.get(name);
        return query != null && !ACTIVE.containsValue(name) && query.segments.size() == 1;
    }

    static void copyResult(VkCommandBuffer cmd, int name, ActiniumGLState.GLBuffer target) {
        Slot slot = QUERIES.get(name).segments.getFirst().slot;
        target.markUsed();
        vkCmdCopyQueryPoolResults(cmd, slot.pool(), slot.index(), 1, target.vkBuffer, 0L, Integer.BYTES, VK_QUERY_RESULT_WAIT_BIT);
    }

    public static void begin(int target, int stream, int name) {
        if (name == 0 || ACTIVE.containsKey(activeKey(target, stream)) || ACTIVE.containsValue(name)) {
            return;
        }
        Query query = new Query(target, stream);
        forget(QUERIES.put(name, query));
        ACTIVE.put(activeKey(target, stream), name);
        if (counterType(target, stream) >= 0) {
            VkCommandBuffer cmd = ActiniumTranslator.get().openPass();
            passEnding(cmd);
            COUNTING.add(query);
            passStarted(cmd);
        } else if (target == GL_TIME_ELAPSED) {
            stamp(query);
        } else {
            ActiniumGL.reportOnce("GPU queries for target 0x" + Integer.toHexString(target));
        }
    }

    public static void end(int target, int stream) {
        Integer name = ACTIVE.remove(activeKey(target, stream));
        Query query = name == null ? null : QUERIES.get(name);
        if (query == null) {
            return;
        }
        if (counterType(target, stream) >= 0) {
            VkCommandBuffer cmd = ActiniumTranslator.get().openPass();
            passEnding(cmd);
            COUNTING.remove(query);
            passStarted(cmd);
        } else if (target == GL_TIME_ELAPSED) {
            stamp(query);
        }
    }

    public static void counter(int name) {
        if (name == 0 || ACTIVE.containsValue(name)) {
            return;
        }
        Query query = new Query(GL_TIMESTAMP, 0);
        forget(QUERIES.put(name, query));
        stamp(query);
    }

    public static int current(int target, int stream) {
        return ACTIVE.getOrDefault(activeKey(target, stream), 0);
    }

    static void passStarted(VkCommandBuffer cmd) {
        if (cmd == null || COUNTING.isEmpty()) {
            return;
        }
        boolean precise = false;
        for (Query query : COUNTING) {
            int type = counterType(query.target, query.stream);
            Segment segment = null;
            for (Segment started : RUNNING) {
                segment = started.slot.type() == type && started.stream == query.stream ? started : segment;
            }
            if (segment == null) {
                segment = new Segment(take(type), query.stream);
                RUNNING.add(segment);
            }
            query.segments.add(segment);
            segment.users++;
            precise |= query.target == GL_SAMPLES_PASSED;
        }
        for (Segment segment : RUNNING) {
            boolean exact = precise && segment.slot.type() == VK_QUERY_TYPE_OCCLUSION && VkContext.supportsPreciseOcclusion();
            if (segment.stream > 0) {
                vkCmdBeginQueryIndexedEXT(cmd, segment.slot.pool(), segment.slot.index(), 0, segment.stream);
            } else {
                vkCmdBeginQuery(cmd, segment.slot.pool(), segment.slot.index(), exact ? VK_QUERY_CONTROL_PRECISE_BIT : 0);
            }
        }
    }

    static void passEnding(VkCommandBuffer cmd) {
        if (cmd == null) {
            return;
        }
        for (Segment segment : RUNNING) {
            if (segment.stream > 0) {
                vkCmdEndQueryIndexedEXT(cmd, segment.slot.pool(), segment.slot.index(), segment.stream);
            } else {
                vkCmdEndQuery(cmd, segment.slot.pool(), segment.slot.index());
            }
        }
        RUNNING.clear();
    }

    private static void stamp(Query query) {
        VkCommandBuffer cmd = ActiniumTranslator.get().recording();
        if (cmd == null || !timestamps()) {
            return;
        }
        Segment segment = new Segment(take(VK_QUERY_TYPE_TIMESTAMP), 0);
        segment.users = 1;
        query.segments.add(segment);
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, segment.slot.pool(), segment.slot.index());
    }

    private static boolean timestamps() {
        if (nanosPerTick == 0.0) {
            VulkanBackend backend = VulkanBackend.require();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkPhysicalDeviceProperties properties = VkPhysicalDeviceProperties.malloc(stack);
                vkGetPhysicalDeviceProperties(backend.physicalDevice(), properties);
                nanosPerTick = properties.limits().timestampPeriod();
                IntBuffer count = stack.mallocInt(1);
                vkGetPhysicalDeviceQueueFamilyProperties(backend.physicalDevice(), count, null);
                VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.malloc(count.get(0), stack);
                vkGetPhysicalDeviceQueueFamilyProperties(backend.physicalDevice(), count, families);
                int bits = families.get(backend.graphicsFamily()).timestampValidBits();
                timestampMask = bits >= 64 ? -1L : (1L << bits) - 1L;
            }
        }
        if (timestampMask == 0L) {
            ActiniumGL.reportOnce("timer queries on a queue without timestamps");
        }
        return timestampMask != 0L;
    }

    private static Slot take(int type) {
        VulkanBackend backend = VulkanBackend.require();
        Deque<Slot> free = FREE.computeIfAbsent(type, unused -> new ArrayDeque<>());
        if (free.isEmpty()) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                LongBuffer pPool = stack.mallocLong(1);
                VkContext.check(vkCreateQueryPool(backend.device(), VkQueryPoolCreateInfo.calloc(stack)
                        .sType$Default()
                        .queryType(type)
                        .queryCount(SLOTS_PER_POOL), null, pPool), "vkCreateQueryPool");
                long pool = pPool.get(0);
                POOLS.add(pool);
                for (int i = 0; i < SLOTS_PER_POOL; i++) {
                    free.add(new Slot(pool, i, type));
                }
            }
        }
        Slot slot = free.poll();
        VkCommandBuffer cmd = TransferQueue.begin(backend);
        vkCmdResetQueryPool(cmd, slot.pool(), slot.index(), 1);
        TransferQueue.submitAndRetire(backend, cmd, VK_NULL_HANDLE, VK_NULL_HANDLE);
        return slot;
    }

    private static void forget(Query query) {
        if (query == null) {
            return;
        }
        for (Segment segment : query.segments) {
            if (--segment.users == 0) {
                Slot slot = segment.slot;
                DeferredDestroy.run(() -> FREE.computeIfAbsent(slot.type(), unused -> new ArrayDeque<>()).add(slot));
            }
        }
    }

    public static boolean available(int name) {
        Query query = QUERIES.get(name);
        if (query == null) {
            return true;
        }
        if (ACTIVE.containsValue(name)) {
            return false;
        }
        for (Segment segment : query.segments) {
            if (segment.epoch == TransferQueue.epoch() && ++query.polls >= POLLS_BEFORE_FLUSH) {
                ActiniumTranslator.get().flushForReadback();
            }
            if (segment.epoch == TransferQueue.epoch() || !poll(segment)) {
                return false;
            }
        }
        return true;
    }

    public static long result(int name) {
        Query query = QUERIES.get(name);
        if (query == null || ACTIVE.containsValue(name)) {
            return 0L;
        }
        for (Segment segment : query.segments) {
            await(segment);
        }
        if (occlusion(query.target)) {
            long samples = 0L;
            for (Segment segment : query.segments) {
                samples += segment.value;
            }
            return query.target == GL_SAMPLES_PASSED ? samples : Math.min(1L, samples);
        }
        if (counterType(query.target, query.stream) >= 0) {
            long primitives = 0L;
            for (Segment segment : query.segments) {
                boolean needed = query.target == GL_PRIMITIVES_GENERATED && segment.slot.type() == VK_QUERY_TYPE_TRANSFORM_FEEDBACK_STREAM_EXT;
                primitives += needed ? segment.needed : segment.value;
            }
            return primitives;
        }
        if (query.segments.isEmpty()) {
            return 0L;
        }
        long first = query.segments.getFirst().value;
        if (query.target == GL_TIME_ELAPSED) {
            return query.segments.size() < 2 ? 0L : nanos(query.segments.get(1).value - first & timestampMask);
        }
        return nanos(first);
    }

    private static long nanos(long ticks) {
        return (long) (ticks * nanosPerTick);
    }

    public static long now() {
        if (!clockKnown) {
            int name = gen();
            counter(name);
            long gpu = result(name);
            clockOffset = gpu - System.nanoTime();
            clockKnown = true;
            delete(name);
        }
        return System.nanoTime() + clockOffset;
    }

    private static boolean poll(Segment segment) {
        if (segment.resolved) {
            return true;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer value = stack.callocLong(segment.slot.type() == VK_QUERY_TYPE_TRANSFORM_FEEDBACK_STREAM_EXT ? 2 : 1);
            int status = vkGetQueryPoolResults(VulkanBackend.require().device(), segment.slot.pool(), segment.slot.index(), 1,
                    value, (long) value.capacity() * Long.BYTES, VK_QUERY_RESULT_64_BIT);
            if (status == VK_SUCCESS) {
                segment.value = segment.slot.type() == VK_QUERY_TYPE_TIMESTAMP ? value.get(0) & timestampMask : value.get(0);
                segment.needed = value.get(value.capacity() - 1);
                segment.resolved = true;
            }
        }
        return segment.resolved;
    }

    private static void await(Segment segment) {
        if (!segment.resolved && segment.epoch == TransferQueue.epoch()) {
            ActiniumTranslator.get().flushForReadback();
        }
        long deadline = System.nanoTime() + TIMEOUT_NANOS;
        while (!poll(segment)) {
            if (System.nanoTime() > deadline) {
                LOGGER.warn("A GPU query never finished; answering zero");
                segment.resolved = true;
                return;
            }
            Thread.onSpinWait();
        }
    }

    static void destroy(VulkanBackend backend) {
        for (long pool : POOLS) {
            vkDestroyQueryPool(backend.device(), pool, null);
        }
        POOLS.clear();
        FREE.clear();
        QUERIES.clear();
        ACTIVE.clear();
        COUNTING.clear();
        RUNNING.clear();
        clockKnown = false;
    }
}
