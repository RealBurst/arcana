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

import java.io.IOException;
import java.io.OutputStream;

/**
 * Compresses one block (at most 128 KiB) and writes it with its block
 * header: empty, RLE (one repeated byte), compressed (possibly cut by
 * {@link ZstdBlockSplitter}) or raw when compression does not help. Used by
 * {@link ZstdOutputStream} and by each thread of {@link ZstdJobs}.
 * <p>
 * With long distance matches ({@link ZstdLongMatcher}), each one becomes a
 * sequence of its own (written as a new offset) and the match finder only
 * parses the bytes between them; a gap shorter than {@link #MIN_GAP} bytes
 * is kept as literals of the next sequence. A match that goes past the end
 * of the block is cut, the rest is left for the next block.
 *
 * @author Stef
 * @since 1.2.2
 */
final class ZstdBlockWriter {

    private static final int BLOCK = Constants.MAX_BLOCK_SIZE;
    /** Gaps between long distance matches shorter than this are not parsed. */
    private static final int MIN_GAP = 32;
    /** Shortest piece of a long distance match used (the rest of a cut match may be shorter). */
    private static final int MIN_PIECE = 8;

    final ZstdMatchFinder finder;
    private final int finderWindow;
    private final ZstdSequenceStore store = new ZstdSequenceStore();
    private final ZstdSequenceStore part = new ZstdSequenceStore();
    private final ZstdBlockEncoder encoder = new ZstdBlockEncoder();
    private final ZstdBlockSplitter splitter;
    private final byte[] blockOut = new byte[3 + BLOCK + 16];

    /**
     * @param params       parameters of the level
     * @param finderWindow window of the match finder (the frame window may be larger with long distance matching)
     */
    ZstdBlockWriter(final ZstdMatchFinder.Params params, final int finderWindow) {
        this.finderWindow = finderWindow;
        this.finder = new ZstdMatchFinder(params, finderWindow);
        this.splitter = params.strategy >= ZstdMatchFinder.BTLAZY2 ? new ZstdBlockSplitter(encoder, params.strategy >= ZstdMatchFinder.BTOPT ? 8 : 4) : null;
    }

    /**
     * Writes the block {@code buf[start..end)}.
     *
     * @param history first byte the match finder may use (the job start in {@link ZstdJobs}, else 0)
     * @param last    last block of the frame
     * @param ldm     long distance matches (from their cursor on), or null
     */
    void write(final byte[] buf, final int history, final int start, final int end, final boolean last, final ZstdLongMatcher.Matches ldm, final OutputStream out) throws IOException {
        final int size = end - start;
        final int lastBit = last ? 1 : 0;
        if (size == 0) {
            writeBlockHeader(out, lastBit, Constants.RAW_BLOCK, 0);
            return;
        }
        boolean same = true;
        final byte first = buf[start];
        for (int i = start + 1; i < end; i++) {
            if (buf[i] != first) {
                same = false;
                break;
            }
        }
        if (same && size > 1) {
            skipLongMatches(ldm, end);
            writeBlockHeader(out, lastBit, Constants.RLE_BLOCK, size);
            out.write(first);
            return;
        }
        final int lowest = Math.max(history, start - finderWindow);
        int compressed = -1;
        if (size > 64) {
            final int[] savedRep = finder.rep.clone();
            if (ldm != null && ldm.cursor < ldm.count && ldm.start[ldm.cursor] < end) {
                findWithLongMatches(buf, lowest, start, end, ldm);
            } else {
                finder.find(buf, lowest, start, end, store);
            }
            compressed = encoder.encode(store, blockOut, 0, size - 1);
            if (splitter != null && splitter.split(store, compressed > 0 ? compressed : size) > 1) {
                // several compressed blocks: each one is smaller than its data (see ZstdBlockSplitter)
                for (int k = 0; k < splitter.parts; k++) {
                    final int c = splitter.encode(splitter.bounds[k], splitter.bounds[k + 1], blockOut);
                    if (c <= 0) throw new IllegalStateException("Zstandard: block part " + k + " does not compress (" + splitter.dataSize(k) + " bytes)");
                    writeBlockHeader(out, last && k == splitter.parts - 1 ? 1 : 0, Constants.COMPRESSED_BLOCK, c);
                    out.write(blockOut, 0, c);
                }
                return;
            }
            if (compressed < 0) {
                // stored raw: the decoder keeps its repeated offsets, so must the encoder
                System.arraycopy(savedRep, 0, finder.rep, 0, 3);
            }
        } else {
            skipLongMatches(ldm, end);
        }
        if (compressed > 0) {
            writeBlockHeader(out, lastBit, Constants.COMPRESSED_BLOCK, compressed);
            out.write(blockOut, 0, compressed);
        } else {
            writeBlockHeader(out, lastBit, Constants.RAW_BLOCK, size);
            out.write(buf, start, size);
        }
    }

    /** Sequences of the block with the long distance matches that start in it. */
    private void findWithLongMatches(final byte[] buf, final int lowest, final int start, final int end, final ZstdLongMatcher.Matches ldm) {
        store.reset();
        boolean newBlock = true;
        int s = start; // first byte not covered yet, also the first literal of the next sequence
        while (ldm.cursor < ldm.count && ldm.start[ldm.cursor] < end) {
            final int c = ldm.cursor;
            int ms = ldm.start[c];
            int ml = ldm.length[c];
            final int off = ldm.offset[c];
            if (ms < s) {
                ml -= s - ms;
                ms = s;
            }
            if (ms + ml > end) {
                // the rest goes to the next block
                ldm.start[c] = end;
                ldm.length[c] = ms + ml - end;
                ml = end - ms;
            } else {
                ldm.cursor++;
            }
            if (ml < MIN_PIECE) continue; // left to the match finder
            int litStart = s;
            if (ms - s >= MIN_GAP) {
                finder.find(buf, lowest, s, ms, part, newBlock);
                newBlock = false;
                litStart = ms - append(part);
            }
            store.add(buf, litStart, ms - litStart, off + 3, ml);
            finder.newOffset(off);
            s = ms + ml;
        }
        if (end - s >= MIN_GAP) {
            finder.find(buf, lowest, s, end, part, newBlock);
            final int trailing = append(part);
            store.addLastLiterals(part.literals, part.literalCount - trailing, trailing);
        } else {
            store.addLastLiterals(buf, s, end - s);
        }
    }

    /** Appends the sequences of {@code p} (not its last literals); returns the number of its last literals. */
    private int append(final ZstdSequenceStore p) {
        int lits = 0;
        for (int i = 0; i < p.count; i++) lits += p.literalLengths[i];
        System.arraycopy(p.literals, 0, store.literals, store.literalCount, lits);
        store.literalCount += lits;
        System.arraycopy(p.literalLengths, 0, store.literalLengths, store.count, p.count);
        System.arraycopy(p.offsetValues, 0, store.offsetValues, store.count, p.count);
        System.arraycopy(p.matchLengths, 0, store.matchLengths, store.count, p.count);
        store.count += p.count;
        return p.literalCount - lits;
    }

    /** Drops the long distance matches (or their part) before {@code end}: the block is written raw or RLE. */
    private static void skipLongMatches(final ZstdLongMatcher.Matches ldm, final int end) {
        if (ldm == null) return;
        while (ldm.cursor < ldm.count && ldm.start[ldm.cursor] < end) {
            final int c = ldm.cursor;
            final int me = ldm.start[c] + ldm.length[c];
            if (me > end) {
                ldm.start[c] = end;
                ldm.length[c] = me - end;
                return;
            }
            ldm.cursor++;
        }
    }

    static void writeBlockHeader(final OutputStream out, final int last, final int type, final int size) throws IOException {
        final int v = last | (type << 1) | (size << 3);
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write((v >>> 16) & 0xFF);
    }
}
