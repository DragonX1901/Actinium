package net.actinium.interop;

import net.actinium.backend.VulkanBackend;
import net.actinium.core.VkContext;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.vulkan.EXTTransformFeedback.*;
import static org.lwjgl.vulkan.VK10.*;

public final class TransformFeedback {
    static final int GL_TRANSFORM_FEEDBACK_BUFFER = 0x8C8E;
    static final int MAX_BUFFERS = 4;

    private static final class Feedback {
        final long[][] buffers = new long[MAX_BUFFERS][];
        ActiniumGLState.GLBuffer counters;
        int[] strides = new int[0];
        int[] streams = new int[0];
        boolean active;
        boolean paused;
        boolean started;
    }

    private static final Map<Integer, Feedback> OBJECTS = new HashMap<>();
    private static int nextName = 1;
    private static int boundName;
    private static Feedback bound = new Feedback();
    private static boolean recording;
    private static boolean unsettled;

    private TransformFeedback() {
    }

    public static int gen() {
        int name = nextName++;
        OBJECTS.put(name, new Feedback());
        return name;
    }

    public static boolean exists(int name) {
        return OBJECTS.containsKey(name);
    }

    public static void bind(int name) {
        if (name == boundName || bound.active && !bound.paused) {
            return;
        }
        if (boundName == 0) {
            OBJECTS.put(0, bound);
        }
        bound = OBJECTS.computeIfAbsent(name, unused -> new Feedback());
        boundName = name;
    }

    public static void delete(int name) {
        if (name == 0 || !OBJECTS.containsKey(name) || OBJECTS.get(name).active) {
            return;
        }
        if (name == boundName) {
            bind(0);
        }
        Feedback feedback = OBJECTS.remove(name);
        if (feedback.counters != null) {
            BufferUploader.destroy(VulkanBackend.require(), feedback.counters);
        }
    }

    public static int boundName() {
        return boundName;
    }

    static void bindBuffer(int index, int name, long offset, long size) {
        if (index >= 0 && index < MAX_BUFFERS) {
            bound.buffers[index] = name == 0 ? null : new long[]{name, offset, size};
        }
    }

    public static void begin() {
        ActiniumGLState state = ActiniumGLState.get();
        ActiniumGLState.GLProgram program = state.program(state.boundProgram());
        if (bound.active || program == null) {
            return;
        }
        if (program.feedbackStrides.length == 0) {
            ActiniumGL.reportOnce(VkContext.supportsTransformFeedback() ? "transform feedback with a program that captures nothing"
                    : "transform feedback on this GPU");
            return;
        }
        if (bound.counters == null) {
            bound.counters = new ActiniumGLState.GLBuffer(-8);
            bound.counters.extraUsage = VK_BUFFER_USAGE_TRANSFORM_FEEDBACK_COUNTER_BUFFER_BIT_EXT;
            BufferUploader.allocate(VulkanBackend.require(), bound.counters, MAX_BUFFERS * Integer.BYTES);
        }
        VkCommandBuffer cmd = ActiniumTranslator.get().interruptPass();
        if (cmd != null) {
            TransferQueue.fullBarrier(cmd);
        }
        bound.strides = program.feedbackStrides;
        bound.streams = program.feedbackStreams;
        bound.active = true;
        bound.paused = false;
        bound.started = false;
    }

    public static void end() {
        if (bound.active) {
            interrupt();
            bound.active = false;
            bound.paused = false;
        }
    }

    public static void pause() {
        if (bound.active) {
            interrupt();
            bound.paused = true;
        }
    }

    public static void resume() {
        bound.paused = false;
    }

    private static void interrupt() {
        if (recording) {
            ActiniumTranslator.get().interruptPass();
        }
    }

    static boolean recording() {
        return recording;
    }

    static void beforeDraw(VkCommandBuffer cmd) {
        if (recording || !bound.active || bound.paused) {
            return;
        }
        int count = bound.strides.length;
        ActiniumGLState state = ActiniumGLState.get();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer buffers = stack.mallocLong(count);
            LongBuffer offsets = stack.mallocLong(count);
            LongBuffer sizes = stack.mallocLong(count);
            for (int i = 0; i < count; i++) {
                long[] range = bound.buffers[i];
                ActiniumGLState.GLBuffer buffer = range == null ? null : state.buffer((int) range[0]);
                if (buffer == null || buffer.vkBuffer == VK_NULL_HANDLE || range[1] >= buffer.size) {
                    return;
                }
                buffer.markUsed();
                buffer.stagedEpoch = TransferQueue.epoch();
                buffer.blank = false;
                buffer.revision++;
                buffers.put(i, buffer.vkBuffer);
                offsets.put(i, range[1]);
                sizes.put(i, (range[2] > 0 ? Math.min(range[2], buffer.size - range[1]) : buffer.size - range[1]) & -4L);
            }
            vkCmdBindTransformFeedbackBuffersEXT(cmd, 0, buffers, offsets, sizes);
            bound.counters.markUsed();
            LongBuffer counters = counters(stack, count);
            vkCmdBeginTransformFeedbackEXT(cmd, 0, bound.started ? counters : null, bound.started ? counterOffsets(stack, count) : null);
        }
        recording = true;
    }

    static void passEnding(VkCommandBuffer cmd) {
        if (!recording || cmd == null) {
            return;
        }
        int count = bound.strides.length;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdEndTransformFeedbackEXT(cmd, 0, counters(stack, count), counterOffsets(stack, count));
        }
        recording = false;
        bound.started = true;
        unsettled = true;
    }

    static void passEnded(VkCommandBuffer cmd) {
        if (unsettled && cmd != null) {
            TransferQueue.fullBarrier(cmd);
            unsettled = false;
        }
    }

    private static LongBuffer counters(MemoryStack stack, int count) {
        LongBuffer counters = stack.mallocLong(count);
        for (int i = 0; i < count; i++) {
            counters.put(i, bound.counters.vkBuffer);
        }
        return counters;
    }

    private static LongBuffer counterOffsets(MemoryStack stack, int count) {
        LongBuffer offsets = stack.mallocLong(count);
        for (int i = 0; i < count; i++) {
            offsets.put(i, (long) i * Integer.BYTES);
        }
        return offsets;
    }

    public static void draw(int mode, int name, int stream, int instances) {
        Feedback feedback = name == boundName ? bound : OBJECTS.get(name);
        if (feedback == null || !feedback.started || feedback.active || instances <= 0) {
            return;
        }
        int buffer = 0;
        while (buffer < feedback.strides.length && (feedback.streams[buffer] != stream || feedback.strides[buffer] == 0)) {
            buffer++;
        }
        if (buffer == feedback.strides.length) {
            return;
        }
        long counter = (long) buffer * Integer.BYTES;
        int stride = feedback.strides[buffer];
        if (!VkContext.supportsTransformFeedbackDraw() || IndexExpander.needed(mode, 0)) {
            ActiniumTranslator.get().drawArrays(mode, 0, capturedBytes(feedback, counter) / stride, instances, 0);
            return;
        }
        feedback.counters.markUsed();
        ActiniumTranslator.get().drawByteCount(mode, instances, feedback.counters.vkBuffer, counter, stride);
    }

    private static int capturedBytes(Feedback feedback, long counter) {
        ByteBuffer value = MemoryUtil.memAlloc(Integer.BYTES);
        try {
            return BufferUploader.readBack(VulkanBackend.require(), feedback.counters, counter, value) ? value.getInt(0) : 0;
        } finally {
            MemoryUtil.memFree(value);
        }
    }

    static void destroy(VulkanBackend ctx) {
        OBJECTS.put(boundName, bound);
        for (Feedback feedback : OBJECTS.values()) {
            if (feedback.counters != null) {
                BufferUploader.destroy(ctx, feedback.counters);
            }
        }
        OBJECTS.clear();
        bound = new Feedback();
        boundName = 0;
        recording = false;
        unsettled = false;
    }
}
