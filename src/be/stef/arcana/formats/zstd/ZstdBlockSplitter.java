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
 * Cuts the sequences of one block into several smaller blocks when their
 * statistics change inside the block (levels 13 to 22): each part gets its
 * own Huffman and FSE tables. The range of sequences is cut at 1/4, 2/4 and
 * 3/4 (levels 13 and 14) or at each eighth (15 to 22); the cut whose two
 * parts, encoded for real, are the smallest is kept when they are smaller
 * than the whole (block header of 3 bytes included), then each part is cut
 * again, down to {@link #MIN_SEQUENCES} sequences or {@link #MAX_DEPTH}
 * levels (32 parts).
 * <p>
 * Every part must be written as a compressed block: a raw block would not
 * update the repeated offsets of the decoder, and the sequences of the next
 * part were chosen with them. A cut where one half does not compress is not
 * kept.
 *
 * @author Stef
 * @since 1.3.0
 */
final class ZstdBlockSplitter {

    private static final int MIN_SEQUENCES = 300;
    private static final int MAX_DEPTH = 5;

    private final ZstdBlockEncoder encoder;
    /** The cut is tried at 1/tries, 2/tries... of the range. */
    private final int tries;
    private final ZstdSequenceStore part = new ZstdSequenceStore();
    private final byte[] scratch = new byte[Constants.MAX_BLOCK_SIZE + 1024];
    /** Literal offset and decompressed offset of each sequence (index count = end of the sequences). */
    private final int[] litStart = new int[Constants.MAX_BLOCK_SIZE / 3 + 2];
    private final int[] dataStart = new int[Constants.MAX_BLOCK_SIZE / 3 + 2];
    private ZstdSequenceStore src;

    /** First sequence of each part, then the sequence count: bounds[0..parts]. */
    final int[] bounds = new int[(1 << MAX_DEPTH) + 1];
    int parts;

    /** @param tries number of slices of a range: the cut is tried between each of them (2 = the middle only) */
    ZstdBlockSplitter(final ZstdBlockEncoder encoder, final int tries) {
        this.encoder = encoder;
        this.tries = tries;
    }

    /**
     * Plans the parts of {@code store}.
     *
     * @param wholeSize size of the block written whole (compressed, or raw when it does not compress)
     * @return the number of parts (1: no cut)
     */
    int split(final ZstdSequenceStore store, final int wholeSize) {
        src = store;
        final int n = store.count;
        int lit = 0;
        int data = 0;
        for (int i = 0; i < n; i++) {
            litStart[i] = lit;
            dataStart[i] = data;
            lit += store.literalLengths[i];
            data += store.literalLengths[i] + store.matchLengths[i];
        }
        litStart[n] = lit;
        dataStart[n] = data;
        parts = 0;
        bounds[0] = 0;
        if (n < 2 * MIN_SEQUENCES) {
            bounds[++parts] = n;
            return parts;
        }
        best(0, n, wholeSize, 0);
        return parts;
    }

    /** Cuts {@code [from, to)} (of size {@code cost} as one block) while it pays. */
    private void best(final int from, final int to, final int cost, final int depth) {
        if (depth < MAX_DEPTH && to - from >= 2 * MIN_SEQUENCES) {
            int bestMid = -1;
            int bestC1 = 0;
            int bestC2 = 0;
            int bestCost = cost - 3;
            for (int j = 1; j < tries; j++) {
                final int mid = from + (int) ((long) (to - from) * j / tries);
                if (mid - from < MIN_SEQUENCES || to - mid < MIN_SEQUENCES) continue;
                final int c1 = encode(from, mid, scratch);
                if (c1 < 0) continue;
                final int c2 = encode(mid, to, scratch);
                if (c2 < 0) continue;
                if (c1 + c2 < bestCost) {
                    bestCost = c1 + c2;
                    bestMid = mid;
                    bestC1 = c1;
                    bestC2 = c2;
                }
            }
            if (bestMid >= 0) {
                best(from, bestMid, bestC1, depth + 1);
                best(bestMid, to, bestC2, depth + 1);
                return;
            }
        }
        bounds[++parts] = to;
    }

    /**
     * Encodes the sequences {@code [from, to)} as one block in {@code dst}
     * (the last part also takes the literals after the last sequence).
     *
     * @return the compressed size, or -1 if not smaller than the data
     */
    int encode(final int from, final int to, final byte[] dst) {
        final ZstdSequenceStore s = src;
        final boolean last = to == s.count;
        final int litFrom = litStart[from];
        final int litTo = last ? s.literalCount : litStart[to];
        final int rawSize = dataStart[to] - dataStart[from] + (last ? s.literalCount - litStart[to] : 0);
        part.reset();
        System.arraycopy(s.literals, litFrom, part.literals, 0, litTo - litFrom);
        part.literalCount = litTo - litFrom;
        final int k = to - from;
        System.arraycopy(s.literalLengths, from, part.literalLengths, 0, k);
        System.arraycopy(s.offsetValues, from, part.offsetValues, 0, k);
        System.arraycopy(s.matchLengths, from, part.matchLengths, 0, k);
        part.count = k;
        return encoder.encode(part, dst, 0, rawSize - 1);
    }

    /** Decompressed size of part {@code k}. */
    int dataSize(final int k) {
        final int from = bounds[k];
        final int to = bounds[k + 1];
        return dataStart[to] - dataStart[from] + (to == src.count ? src.literalCount - litStart[to] : 0);
    }
}
