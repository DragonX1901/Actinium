package net.actinium.core;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.*;

public final class GpuPassTimer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Actinium/GpuPassTimer");
    private static final int QUERIES = 512;
    private static final int REPORT_FRAMES = 600;

    private static GpuPassTimer active;

    private final VkContext ctx;
    private final long[] pools;
    private final List<List<String>> labels = new ArrayList<>();
    private final double nanosPerTick;
    private final Map<String, double[]> totals = new HashMap<>();
    private int frame = -1;
    private VkCommandBuffer cmd;
    private int frames;
    private double frameTotal;

    private GpuPassTimer(VkContext ctx, int framesInFlight) {
        this.ctx = ctx;
        this.pools = new long[framesInFlight];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDeviceProperties properties = VkPhysicalDeviceProperties.malloc(stack);
            vkGetPhysicalDeviceProperties(ctx.physicalDevice(), properties);
            this.nanosPerTick = properties.limits().timestampPeriod();
            for (int i = 0; i < framesInFlight; i++) {
                LongBuffer pool = stack.mallocLong(1);
                VkContext.check(vkCreateQueryPool(ctx.device(), VkQueryPoolCreateInfo.calloc(stack)
                        .sType$Default()
                        .queryType(VK_QUERY_TYPE_TIMESTAMP)
                        .queryCount(QUERIES), null, pool), "vkCreateQueryPool");
                pools[i] = pool.get(0);
                labels.add(new ArrayList<>());
            }
        }
    }

    static GpuPassTimer create(VkContext ctx, int framesInFlight) {
        active = new GpuPassTimer(ctx, framesInFlight);
        return active;
    }

    public static boolean enabled() {
        return active != null;
    }

    public static void mark(VkCommandBuffer commandBuffer, String label) {
        GpuPassTimer timer = active;
        if (timer != null && timer.frame >= 0 && timer.cmd == commandBuffer) {
            timer.write(label);
        }
    }

    void begin(VkCommandBuffer commandBuffer, int frameIndex) {
        collect(frameIndex);
        frame = frameIndex;
        cmd = commandBuffer;
        labels.get(frameIndex).clear();
        vkCmdResetQueryPool(commandBuffer, pools[frameIndex], 0, QUERIES);
        write("frame start");
    }

    void end() {
        write("frame end");
        frame = -1;
        cmd = null;
    }

    private void write(String label) {
        List<String> used = labels.get(frame);
        if (used.size() >= QUERIES) {
            return;
        }
        vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pools[frame], used.size());
        used.add(label);
    }

    private void collect(int frameIndex) {
        List<String> used = labels.get(frameIndex);
        int count = used.size();
        if (count < 2) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer results = stack.mallocLong(count);
            if (vkGetQueryPoolResults(ctx.device(), pools[frameIndex], 0, count, results, 8L,
                    VK_QUERY_RESULT_64_BIT) != VK_SUCCESS) {
                return;
            }
            for (int i = 1; i < count; i++) {
                double ms = (results.get(i) - results.get(i - 1)) * nanosPerTick / 1e6;
                double[] entry = totals.computeIfAbsent(used.get(i - 1), k -> new double[2]);
                entry[0] += ms;
                entry[1]++;
            }
            frameTotal += (results.get(count - 1) - results.get(0)) * nanosPerTick / 1e6;
        }
        if (++frames == REPORT_FRAMES) {
            report();
        }
    }

    private void report() {
        StringBuilder out = new StringBuilder(String.format("gpu time over %d frames: %.2f ms/frame", frames, frameTotal / frames));
        totals.entrySet().stream()
                .sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0]))
                .limit(30)
                .forEach(e -> out.append(String.format("%n  %7.3f ms  x%5.1f  %s", e.getValue()[0] / frames,
                        e.getValue()[1] / frames, e.getKey())));
        LOGGER.info(out.toString());
        totals.clear();
        frames = 0;
        frameTotal = 0;
    }

    void destroy() {
        active = null;
        for (long pool : pools) {
            vkDestroyQueryPool(ctx.device(), pool, null);
        }
    }
}
