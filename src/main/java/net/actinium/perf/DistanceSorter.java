package net.actinium.perf;

import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

import java.util.Arrays;

public final class DistanceSorter implements VertexSorting {
    private static final int RADIX_FROM = 256;
    private static final int DIGIT_BITS = 11;
    private static final int DIGITS = 1 << DIGIT_BITS;
    private static final int DIGIT_MASK = DIGITS - 1;

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private final DistanceFunction function;

    public DistanceSorter(DistanceFunction function) {
        this.function = function;
    }

    @Override
    public int[] sort(Vector3f[] points) {
        int count = points.length;
        Scratch scratch = SCRATCH.get();
        scratch.reserve(count);
        int[] distances = scratch.distances;
        for (int i = 0; i < count; i++) {
            distances[i] = descending(this.function.apply(points[i]));
        }
        return order(scratch, count);
    }

    public int[] sortQuads(long vertices, int stride, int count) {
        Scratch scratch = SCRATCH.get();
        scratch.reserve(count);
        int[] distances = scratch.distances;
        Vector3f center = scratch.center;
        long opposite = stride * 2L;
        long quad = vertices;
        for (int i = 0; i < count; i++) {
            center.set(
                    (MemoryUtil.memGetFloat(quad) + MemoryUtil.memGetFloat(quad + opposite)) / 2.0F,
                    (MemoryUtil.memGetFloat(quad + 4L) + MemoryUtil.memGetFloat(quad + opposite + 4L)) / 2.0F,
                    (MemoryUtil.memGetFloat(quad + 8L) + MemoryUtil.memGetFloat(quad + opposite + 8L)) / 2.0F);
            distances[i] = descending(this.function.apply(center));
            quad += stride * 4L;
        }
        return order(scratch, count);
    }

    private static int descending(float distance) {
        int bits = Float.floatToIntBits(distance);
        return ~(bits ^ (bits >> 31) & 0x7FFFFFFF);
    }

    private static int[] order(Scratch scratch, int count) {
        long[] sorted = count < RADIX_FROM ? compareSort(scratch, count) : radixSort(scratch, count);
        int[] order = new int[count];
        for (int i = 0; i < count; i++) {
            order[i] = (int) sorted[i];
        }
        return order;
    }

    private static long[] compareSort(Scratch scratch, int count) {
        int[] distances = scratch.distances;
        long[] keys = scratch.keys;
        for (int i = 0; i < count; i++) {
            keys[i] = (long) distances[i] << 32 | i;
        }
        Arrays.sort(keys, 0, count);
        return keys;
    }

    private static long[] radixSort(Scratch scratch, int count) {
        int[] distances = scratch.distances;
        long[] from = scratch.keys;
        long[] to = scratch.swap;
        int[] low = scratch.low;
        int[] middle = scratch.middle;
        int[] high = scratch.high;
        Arrays.fill(low, 0);
        Arrays.fill(middle, 0);
        Arrays.fill(high, 0);

        boolean sorted = true;
        int previous = Integer.MIN_VALUE;
        for (int i = 0; i < count; i++) {
            int signed = distances[i];
            sorted &= previous <= signed;
            previous = signed;
            int key = signed ^ Integer.MIN_VALUE;
            from[i] = (long) key << 32 | i;
            low[key & DIGIT_MASK]++;
            middle[key >>> DIGIT_BITS & DIGIT_MASK]++;
            high[key >>> 2 * DIGIT_BITS]++;
        }

        if (sorted) {
            return from;
        }

        scatter(from, to, count, low, 32);
        scatter(to, from, count, middle, 32 + DIGIT_BITS);
        scatter(from, to, count, high, 32 + 2 * DIGIT_BITS);
        return to;
    }

    private static void scatter(long[] from, long[] to, int count, int[] counts, int shift) {
        int start = 0;
        for (int i = 0; i < DIGITS; i++) {
            int size = counts[i];
            counts[i] = start;
            start += size;
        }

        for (int i = 0; i < count; i++) {
            long key = from[i];
            to[counts[(int) (key >>> shift) & DIGIT_MASK]++] = key;
        }
    }

    private static final class Scratch {
        final int[] low = new int[DIGITS];
        final int[] middle = new int[DIGITS];
        final int[] high = new int[DIGITS];
        final Vector3f center = new Vector3f();
        int[] distances = new int[0];
        long[] keys = new long[0];
        long[] swap = new long[0];

        void reserve(int count) {
            if (this.keys.length < count) {
                int size = Math.max(count, this.keys.length * 2);
                this.distances = new int[size];
                this.keys = new long[size];
                this.swap = new long[size];
            }
        }
    }
}
