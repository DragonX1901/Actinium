package net.actinium.perf;

import com.mojang.blaze3d.vertex.VertexSorting;
import org.joml.Vector3f;

import java.util.Arrays;

public final class DistanceSorter {
    private static final int RADIX_FROM = 256;
    private static final int DIGIT_BITS = 11;
    private static final int DIGITS = 1 << DIGIT_BITS;
    private static final int DIGIT_MASK = DIGITS - 1;

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private DistanceSorter() {
    }

    public static VertexSorting of(VertexSorting.DistanceFunction function) {
        return vectors -> sort(vectors, function);
    }

    public static int[] sort(Vector3f[] vectors, VertexSorting.DistanceFunction function) {
        int count = vectors.length;
        if (count >= RADIX_FROM) {
            return radixSort(vectors, function);
        }

        long[] keys = new long[count];
        for (int i = 0; i < count; i++) {
            keys[i] = ((long) descending(function.apply(vectors[i])) << 32) | i;
        }

        Arrays.sort(keys);

        int[] order = new int[count];
        for (int i = 0; i < count; i++) {
            order[i] = (int) keys[i];
        }
        return order;
    }

    private static int descending(float distance) {
        int bits = Float.floatToIntBits(distance);
        return ~(bits ^ (bits >> 31) & 0x7FFFFFFF);
    }

    private static int[] radixSort(Vector3f[] vectors, VertexSorting.DistanceFunction function) {
        int count = vectors.length;
        Scratch scratch = SCRATCH.get();
        scratch.reserve(count);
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
            int signed = descending(function.apply(vectors[i]));
            sorted &= previous <= signed;
            previous = signed;
            int key = signed ^ Integer.MIN_VALUE;
            from[i] = (long) key << 32 | i;
            low[key & DIGIT_MASK]++;
            middle[key >>> DIGIT_BITS & DIGIT_MASK]++;
            high[key >>> 2 * DIGIT_BITS]++;
        }

        if (!sorted) {
            scatter(from, to, count, low, 32);
            scatter(to, from, count, middle, 32 + DIGIT_BITS);
            scatter(from, to, count, high, 32 + 2 * DIGIT_BITS);
            from = to;
        }

        int[] order = new int[count];
        for (int i = 0; i < count; i++) {
            order[i] = (int) from[i];
        }
        return order;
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
        long[] keys = new long[0];
        long[] swap = new long[0];

        void reserve(int count) {
            if (this.keys.length < count) {
                int size = Math.max(count, this.keys.length * 2);
                this.keys = new long[size];
                this.swap = new long[size];
            }
        }
    }
}
