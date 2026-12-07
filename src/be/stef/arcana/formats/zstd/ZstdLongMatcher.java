/*
 * Copyright 2026 Stephane Bury
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package be.stef.arcana.formats.zstd;

/**
 * Long distance matching ("--long"): finds matches of {@link #MIN_MATCH}
 * bytes or more anywhere in a large window (up to 128 MiB), far beyond the
 * reach of the level's match finder. The match finder then only parses the
 * bytes between these matches (see {@link ZstdBlockWriter}).
 * <p>
 * A "gear" hash runs over the data: each byte shifts the hash one bit left
 * and adds a constant for that byte, so the hash only depends on the last 64
 * bytes. A position is sampled when the top {@link #RATE_LOG} bits of the
 * hash are zero (one position in 128 on average): the choice depends on the
 * content only, so two copies of the same data are sampled at the same
 * places. Each sampled position (start of its 64 bytes) goes into a bucket
 * of 4 entries (position and a 32-bit check), the oldest one being replaced;
 * before that, the bucket is searched for an earlier copy, checked byte by
 * byte, extended forward and backward. After a match, the hash starts again
 * at its end.
 * <p>
 * Matches stop at the end of the data given; a match cut there is tried
 * again with the same offset at the start of the next call.
 *
 * @author Stef
 * @since 1.2.2
 */
final class ZstdLongMatcher {

    /** Shortest long distance match. */
    static final int MIN_MATCH = 64;
    /** One position in 2^RATE_LOG is sampled. */
    private static final int RATE_LOG = 7;
    private static final int BUCKET_LOG = 2;
    /** Shortest end of a match continued after a cut. */
    private static final int MIN_CONTINUATION = 32;

    private static final long[] GEAR = new long[256];

    static {
        long x = 0x9E3779B97F4A7C15L;
        for (int i = 0; i < 256; i++) {
            // splitmix64
            x += 0x9E3779B97F4A7C15L;
            long z = x;
            z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
            z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
            GEAR[i] = z ^ (z >>> 31);
        }
    }

    /** Matches found, in order (buffer index, length, offset). */
    static final class Matches {
        int[] start = new int[64];
        int[] length = new int[64];
        int[] offset = new int[64];
        int count;
        /** Next match to use (see {@link ZstdBlockWriter}). */
        int cursor;

        void reset() {
            count = 0;
            cursor = 0;
        }

        void add(final int s, final int len, final int off) {
            if (count == start.length) {
                start = java.util.Arrays.copyOf(start, count * 2);
                length = java.util.Arrays.copyOf(length, count * 2);
                offset = java.util.Arrays.copyOf(offset, count * 2);
            }
            start[count] = s;
            length[count] = len;
            offset[count] = off;
            count++;
        }
    }

    private final int hashLog;
    private final int[] pos;
    private final int[] check;
    private final byte[] nextSlot;
    private final int windowSize;

    /** Absolute position of buf[0]. */
    private int base;
    /** Next absolute position to hash. */
    private int next;
    /** Absolute position of the first byte in the hash. */
    private int hashFrom;
    private long hash;
    /** Absolute end of a match cut at the end of the data (-1: none), and its offset. */
    private int cutEnd = -1;
    private int cutOffset;

    /** @param windowSize the frame window: largest offset */
    ZstdLongMatcher(final int windowSize) {
        this.windowSize = windowSize;
        final int wlog = 31 - Integer.numberOfLeadingZeros(windowSize);
        this.hashLog = Math.max(8, wlog - RATE_LOG - BUCKET_LOG);
        this.pos = new int[1 << (hashLog + BUCKET_LOG)];
        this.check = new int[1 << (hashLog + BUCKET_LOG)];
        this.nextSlot = new byte[1 << hashLog];
    }

    /** Approximate memory, in bytes. */
    static long memory(final int windowSize) {
        final int wlog = 31 - Integer.numberOfLeadingZeros(windowSize);
        final int hlog = Math.max(8, wlog - RATE_LOG - BUCKET_LOG);
        return (8L << (hlog + BUCKET_LOG)) + (1L << hlog);
    }

    /** The buffer moved {@code shift} bytes to the left. */
    void slide(final int shift) {
        base += shift;
        if (base > (1 << 30)) {
            final int r = base;
            for (int i = 0; i < pos.length; i++) {
                final int v = pos[i] - r;
                pos[i] = v > 0 ? v : 0;
            }
            base = 0;
            next -= r;
            hashFrom -= r;
            if (cutEnd >= 0) cutEnd -= r;
        }
    }

    /**
     * Hashes {@code buf[next..to)} and adds to {@code out} the matches that
     * start at {@code from} or later (from is the first byte not compressed
     * yet; next is from, except for the first call).
     *
     * @param lowest first byte a match may copy from
     */
    void generate(final byte[] buf, final int from, final int to, final int lowest, final Matches out) {
        final int b = base;
        int floor = from;
        int p = next - b;
        if (p < from) p = from;
        if (p != next - b) {
            hashFrom = p + b;
            hash = 0;
        }
        // a match cut at the end of the previous call goes on
        if (cutEnd >= 0 && cutEnd - b == from) {
            final int src = from - cutOffset;
            if (src >= lowest) {
                final int len = ZstdMatchFinder.count(buf, from, src, to);
                if (len >= MIN_CONTINUATION) {
                    out.add(from, len, cutOffset);
                    floor = from + len;
                    p = floor;
                    hashFrom = p + b;
                    hash = 0;
                    if (floor == to) {
                        cutEnd = to + b;
                        next = to + b;
                        return;
                    }
                }
            }
        }
        cutEnd = -1;
        long h = hash;
        int hf = hashFrom - b;
        final int mask = (1 << hashLog) - 1;
        while (p < to) {
            h = (h << 1) + GEAR[buf[p] & 0xFF];
            if (p - hf < MIN_MATCH - 1 || (h >>> (64 - RATE_LOG)) != 0) {
                p++;
                continue;
            }
            final int a = p - (MIN_MATCH - 1);
            final int bucket = (int) (h >>> (64 - RATE_LOG - hashLog)) & mask;
            final int chk = (int) h;
            final int b0 = bucket << BUCKET_LOG;
            int bestLen = 0;
            int bestStart = 0;
            int bestOff = 0;
            for (int k = 0; k < (1 << BUCKET_LOG); k++) {
                final int c = pos[b0 + k] - 1 - b;
                if (pos[b0 + k] == 0 || check[b0 + k] != chk || c < lowest || c >= a || a - c > windowSize) continue;
                final int fwd = ZstdMatchFinder.count(buf, a, c, to);
                if (fwd < MIN_MATCH) continue;
                int back = 0;
                while (a - back > floor && c - back > lowest && buf[a - back - 1] == buf[c - back - 1]) back++;
                if (fwd + back > bestLen) {
                    bestLen = fwd + back;
                    bestStart = a - back;
                    bestOff = a - c;
                }
            }
            final int slot = b0 + (nextSlot[bucket]++ & ((1 << BUCKET_LOG) - 1));
            pos[slot] = a + b + 1;
            check[slot] = chk;
            if (bestLen > 0) {
                if (bestStart < floor) {
                    bestLen -= floor - bestStart;
                    bestStart = floor;
                }
                if (bestLen >= MIN_MATCH) {
                    out.add(bestStart, bestLen, bestOff);
                    final int me = bestStart + bestLen;
                    floor = me;
                    if (me >= to) {
                        cutEnd = to + b;
                        cutOffset = bestOff;
                        p = to;
                        break;
                    }
                    p = me;
                    hf = me;
                    h = 0;
                    continue;
                }
            }
            p++;
        }
        hash = h;
        hashFrom = hf + b;
        next = to + b;
    }
}
