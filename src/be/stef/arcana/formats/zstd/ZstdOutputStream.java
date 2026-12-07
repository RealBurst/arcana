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
 * Writes one Zstandard frame (RFC 8878, section 3.1.1), written from the
 * specification:
 * <ul>
 *   <li>frame header with the window size, or with the content size when it
 *       is given (single segment when the content fits in the window);</li>
 *   <li>blocks of at most 128 KiB: compressed, raw when compression does not
 *       help, RLE when the block is one repeated byte; from level 13, a
 *       block whose statistics change is cut into several compressed blocks
 *       (see {@code ZstdBlockSplitter});</li>
 *   <li>content checksum (low 32 bits of XXH64).</li>
 * </ul>
 * Levels 1 to 22 (default 3, as the zstd tool): 1 "fast", 2 to 4 "double
 * fast", 5 "greedy", 6 and 7 "lazy", 8 to 12 "lazy2", 13 and 14 "btlazy2",
 * 15 to 17 "btopt", 18 and 19 "btultra", 20 to 22 "btultra2", windows of
 * 512 KiB to 32 MiB (see {@code ZstdMatchFinder}); negative levels -1 to
 * -131072 ("zstd --fast=N") are faster than level 1 and less compact; 0 is
 * level 1; other values are brought into that range. Output readable by
 * any Zstandard decoder (zstd 1.x, Arcana). Memory: about 38 MiB at level
 * 12, 45 to 105 MiB at levels 13 to 19, 180 MiB at level 20 and 350 MiB at
 * levels 21 and 22 (less for a small input whose size is given).
 * <p>
 * Options of the full constructor: several threads (see
 * {@code ZstdJobs}; the output then differs from a single thread, but not
 * with the number of threads), and long distance matching (window of up to
 * 128 MiB, see {@code ZstdLongMatcher}; "zstd --long", the decoder needs
 * that window: zstd 1.x decodes up to 128 MiB by default).
 *
 * <p>{@link #finish()} ends the frame without closing the underlying stream;
 * {@link #close()} finishes and closes it.</p>
 *
 * @author Stef
 * @since 1.2.0
 */
public class ZstdOutputStream extends OutputStream {

    /** Lowest level (fastest, as "zstd --fast=131072"). */
    public static final int MIN_LEVEL = ZstdMatchFinder.MIN_LEVEL;
    /** Highest level implemented. */
    public static final int MAX_LEVEL = ZstdMatchFinder.MAX_LEVEL;
    /** Default level (as the zstd tool). */
    public static final int DEFAULT_LEVEL = 3;
    /** Window log of long distance matching by default (128 MiB, as "zstd --long"). */
    public static final int DEFAULT_LONG_WINDOW_LOG = 27;
    /** Largest window log of long distance matching (the limit of the Arcana decoder, and the default limit of zstd). */
    public static final int MAX_LONG_WINDOW_LOG = 27;

    private static final int BLOCK = Constants.MAX_BLOCK_SIZE;

    private final OutputStream out;
    private final long contentSize;
    private final int windowLog;
    private final int windowSize;
    private final XxHash64 checksum = new XxHash64();
    private long total;
    private boolean headerWritten;
    private boolean finished;
    private boolean closed;

    // single thread
    private final byte[] buf;
    private int fill;
    private int blockStart;
    private final ZstdBlockWriter writer;
    private final ZstdLongMatcher ldm;
    private final ZstdLongMatcher.Matches ldmMatches;

    // several threads, else null
    private final ZstdJobs jobs;

    /** Level {@link #DEFAULT_LEVEL}, content size unknown. */
    public ZstdOutputStream(final OutputStream out) {
        this(out, DEFAULT_LEVEL, -1);
    }

    /** Content size unknown. */
    public ZstdOutputStream(final OutputStream out, final int level) {
        this(out, level, -1);
    }

    /**
     * @param out         destination
     * @param level       {@link #MIN_LEVEL} to -1, 1 to 22 (0 is 1; values out of range are brought into it)
     * @param contentSize number of bytes that will be written, stored in the frame header and checked by {@link #finish()}; -1 if unknown
     */
    public ZstdOutputStream(final OutputStream out, final int level, final long contentSize) {
        this(out, level, contentSize, 1, 0);
    }

    /**
     * @param out           destination
     * @param level         {@link #MIN_LEVEL} to -1, 1 to 22 (0 is 1; values out of range are brought into it)
     * @param contentSize   number of bytes that will be written, stored in the frame header and checked by {@link #finish()}; -1 if unknown
     * @param threads       1: this thread only; 0: one per processor; N: up to N threads (fewer if the Java heap is too small)
     * @param longWindowLog 0: no long distance matching; 10 to 27: its window (27 = 128 MiB, {@link #DEFAULT_LONG_WINDOW_LOG})
     */
    public ZstdOutputStream(final OutputStream out, final int level, final long contentSize, final int threads, final int longWindowLog) {
        this.out = out;
        this.contentSize = contentSize;
        final ZstdMatchFinder.Params params = ZstdMatchFinder.forLevel(level);
        int wlog = params.windowLog;
        if (longWindowLog > 0) wlog = Math.max(wlog, Math.max(Constants.MIN_WINDOW_LOG, Math.min(MAX_LONG_WINDOW_LOG, longWindowLog)));
        if (contentSize >= 0) {
            while (wlog > Constants.MIN_WINDOW_LOG && (1L << (wlog - 1)) >= contentSize) wlog--;
        }
        this.windowLog = wlog;
        this.windowSize = 1 << wlog;
        final int finderWindow = 1 << Math.min(params.windowLog, wlog);
        final boolean longMatching = windowSize > finderWindow;
        final int wanted = threads == 0 ? Runtime.getRuntime().availableProcessors() : threads;
        if (wanted != 1 && (contentSize < 0 || contentSize > ZstdJobs.jobSize(params, finderWindow))) {
            this.jobs = new ZstdJobs(out, params, finderWindow, windowSize, longMatching, wanted, contentSize);
            this.buf = null;
            this.writer = null;
            this.ldm = null;
            this.ldmMatches = null;
        } else {
            this.jobs = null;
            // with long distance matching, a larger margin makes the buffer slide less often
            this.buf = new byte[windowSize + (longMatching ? Math.max(BLOCK, windowSize >> 3) : BLOCK)];
            this.writer = new ZstdBlockWriter(params, finderWindow);
            this.ldm = longMatching ? new ZstdLongMatcher(windowSize) : null;
            this.ldmMatches = longMatching ? new ZstdLongMatcher.Matches() : null;
        }
    }

    @Override
    public void write(final int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(final byte[] b, int off, int len) throws IOException {
        if (finished) throw new IOException("Zstandard stream already finished");
        if (len <= 0) return;
        checksum.update(b, off, len);
        total += len;
        if (contentSize >= 0 && total > contentSize) throw new IOException("Zstandard: more data than the declared content size " + contentSize);
        if (jobs != null) {
            writeHeader();
            jobs.write(b, off, len);
            return;
        }
        while (len > 0) {
            if (fill - blockStart == BLOCK) {
                writeHeader();
                compressBlock(false);
            }
            if (fill == buf.length) slide();
            final int n = Math.min(len, Math.min(buf.length - fill, BLOCK - (fill - blockStart)));
            System.arraycopy(b, off, buf, fill, n);
            fill += n;
            off += n;
            len -= n;
        }
    }

    /** Keeps the last window before the next block, so that matches can still reach it. */
    private void slide() {
        final int shift = blockStart - windowSize;
        if (shift <= 0) return;
        System.arraycopy(buf, shift, buf, 0, fill - shift);
        fill -= shift;
        blockStart -= shift;
        writer.finder.slide(shift);
        if (ldm != null) ldm.slide(shift);
    }

    /** Writes the end of the frame; the underlying stream stays open. */
    public void finish() throws IOException {
        if (finished) return;
        if (contentSize >= 0 && total != contentSize) {
            if (jobs != null) jobs.abort();
            throw new IOException("Zstandard: " + total + " bytes written, " + contentSize + " declared");
        }
        writeHeader();
        if (jobs != null) {
            try {
                jobs.finish();
            } catch (final IOException | RuntimeException e) {
                jobs.abort();
                throw e;
            }
        } else {
            compressBlock(true);
        }
        final long h = checksum.hash();
        out.write(new byte[] {(byte) h, (byte) (h >>> 8), (byte) (h >>> 16), (byte) (h >>> 24)});
        finished = true;
        out.flush();
    }

    @Override
    public void flush() throws IOException {
        out.flush();
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        try {
            finish();
        } finally {
            closed = true;
            if (jobs != null) jobs.abort();
            out.close();
        }
    }

    private void writeHeader() throws IOException {
        if (headerWritten) return;
        headerWritten = true;
        final byte[] h = new byte[14];
        int p = 0;
        h[p++] = (byte) Constants.MAGIC_NUMBER;
        h[p++] = (byte) (Constants.MAGIC_NUMBER >>> 8);
        h[p++] = (byte) (Constants.MAGIC_NUMBER >>> 16);
        h[p++] = (byte) (Constants.MAGIC_NUMBER >>> 24);
        final int checksumFlag = 1 << 2;
        if (contentSize < 0) {
            h[p++] = (byte) checksumFlag;
            h[p++] = (byte) ((windowLog - 10) << 3); // exponent, mantissa 0
        } else {
            final boolean single = contentSize <= windowSize;
            final int fcsFlag;
            final int fcsBytes;
            if (contentSize < 256 && single) {
                fcsFlag = 0;
                fcsBytes = 1;
            } else if (contentSize >= 256 && contentSize < 65536 + 256) {
                fcsFlag = 1;
                fcsBytes = 2;
            } else if (contentSize <= 0xFFFFFFFFL) {
                fcsFlag = 2;
                fcsBytes = 4;
            } else {
                fcsFlag = 3;
                fcsBytes = 8;
            }
            h[p++] = (byte) ((fcsFlag << 6) | (single ? 1 << 5 : 0) | checksumFlag);
            if (!single) h[p++] = (byte) ((windowLog - 10) << 3);
            final long v = fcsBytes == 2 ? contentSize - 256 : contentSize;
            for (int i = 0; i < fcsBytes; i++) h[p++] = (byte) (v >>> (8 * i));
        }
        out.write(h, 0, p);
    }

    private void compressBlock(final boolean last) throws IOException {
        final int start = blockStart;
        final int end = fill;
        ZstdLongMatcher.Matches m = null;
        if (ldm != null && end > start) {
            ldmMatches.reset();
            ldm.generate(buf, start, end, Math.max(0, start - windowSize), ldmMatches);
            m = ldmMatches;
        }
        writer.write(buf, 0, start, end, last, m, out);
        blockStart = end;
    }
}
