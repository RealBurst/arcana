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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Multithreaded compression of one frame: the input is cut into jobs of
 * {@link #jobSize(ZstdMatchFinder.Params, int)} bytes (4 times the window of
 * the level, 1 to 64 MiB), compressed at the same time by several threads,
 * and their blocks are written in order in the same frame.
 * <p>
 * Each job sees, before its first byte, the history the match finder can
 * reach (one window): its positions are inserted first, so that matches can
 * cross the start of the job as in a single thread. The decoder's repeated
 * offsets at the start of a job are not known (they depend on the end of
 * the previous job): a job other than the first starts with them
 * "forgotten" ({@link ZstdMatchFinder#invalidateRep()}), they become usable
 * again after its first new offsets. The long distance matches
 * ({@link ZstdLongMatcher}) are found by the calling thread, in order, then
 * given to each job.
 * <p>
 * The input stays in a shared buffer (history + one job per thread + one
 * being filled); when it is full, a new buffer receives the history and the
 * job being filled, while the running jobs keep reading the old one. The
 * output only depends on the level, the window and the long distance mode,
 * not on the number of threads. The number of threads is lowered when the
 * memory of the Java heap would not be enough.
 *
 * @author Stef
 * @since 1.3.0
 */
final class ZstdJobs {

    private static final int BLOCK = Constants.MAX_BLOCK_SIZE;

    private final OutputStream out;
    private final ZstdMatchFinder.Params params;
    private final int finderWindow;
    private final int windowSize;
    private final int jobSize;
    /** Bytes kept before the job being filled. */
    private final int history;
    private final int threads;
    private final ZstdLongMatcher ldm;
    private final ExecutorService pool;
    private final LinkedBlockingQueue<ZstdBlockWriter> writers = new LinkedBlockingQueue<ZstdBlockWriter>();
    private int writersCreated;
    private final ArrayDeque<Future<byte[]>> pending = new ArrayDeque<Future<byte[]>>();

    private byte[] buf;
    private int fill;
    private int jobStart;
    private boolean first = true;
    private boolean finished;

    /**
     * @param threads     threads wanted (at least 1)
     * @param contentSize total size if known (smaller buffer), else -1
     */
    ZstdJobs(final OutputStream out, final ZstdMatchFinder.Params params, final int finderWindow, final int windowSize, final boolean longMatching, final int threads, final long contentSize) {
        this.out = out;
        this.params = params;
        this.finderWindow = finderWindow;
        this.windowSize = windowSize;
        this.jobSize = jobSize(params, finderWindow);
        this.ldm = longMatching ? new ZstdLongMatcher(windowSize) : null;
        this.history = longMatching ? windowSize : finderWindow;
        this.threads = threadsFor(threads, params, finderWindow, windowSize, longMatching, contentSize);
        long cap = (long) history + (long) jobSize * (this.threads + 1);
        if (contentSize >= 0) cap = Math.min(cap, Math.max(1, contentSize));
        this.buf = new byte[(int) cap];
        this.pool = Executors.newFixedThreadPool(this.threads, r -> {
            final Thread t = new Thread(r, "arcana-zstd");
            t.setDaemon(true);
            return t;
        });
    }

    /** Job size: 4 times the window of the match finder, 1 MiB to 64 MiB. */
    static int jobSize(final ZstdMatchFinder.Params params, final int finderWindow) {
        return (int) Math.max(1 << 20, Math.min(64L << 20, 4L * finderWindow));
    }

    /** Threads used: {@code wanted}, fewer if the Java heap could not hold them (at least 1). */
    static int threadsFor(final int wanted, final ZstdMatchFinder.Params params, final int finderWindow, final int windowSize, final boolean longMatching, final long contentSize) {
        final Runtime rt = Runtime.getRuntime();
        final long free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory());
        final long budget = free / 4 * 3;
        final long job = jobSize(params, finderWindow);
        final long hist = longMatching ? windowSize : finderWindow;
        final long perThread = ZstdMatchFinder.tableMemory(params, finderWindow) + (4L << 20) + job;
        final long fixed = longMatching ? ZstdLongMatcher.memory(windowSize) : 0;
        int n = Math.max(1, wanted);
        while (n > 1) {
            long bufBytes = hist + job * (n + 1);
            if (contentSize >= 0) bufBytes = Math.min(bufBytes, contentSize);
            if (fixed + 2 * bufBytes + n * perThread <= budget) break;
            n--;
        }
        return n;
    }

    int threads() {
        return threads;
    }

    void write(final byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            if (fill == buf.length) newBuffer();
            final int n = Math.min(len, Math.min(buf.length - fill, jobSize - (fill - jobStart)));
            System.arraycopy(b, off, buf, fill, n);
            fill += n;
            off += n;
            len -= n;
            if (fill - jobStart == jobSize) submit(false);
        }
    }

    /** Submits the last job (possibly empty) and writes all the blocks. */
    void finish() throws IOException {
        if (finished) return;
        finished = true;
        try {
            submit(true);
            while (!pending.isEmpty()) writeResult(pending.poll());
        } finally {
            pool.shutdownNow();
        }
    }

    /** Stops the threads without writing anything more (error path). */
    void abort() {
        finished = true;
        pool.shutdownNow();
    }

    /** The buffer is full: a new one receives the history and the job being filled. */
    private void newBuffer() {
        final int keep = Math.max(0, jobStart - history);
        final byte[] nb = new byte[buf.length];
        System.arraycopy(buf, keep, nb, 0, fill - keep);
        buf = nb;
        fill -= keep;
        jobStart -= keep;
        if (ldm != null) ldm.slide(keep);
    }

    private void submit(final boolean last) throws IOException {
        final byte[] data = buf;
        final int start = jobStart;
        final int end = fill;
        final int hist = Math.max(0, start - finderWindow);
        final boolean firstJob = first;
        ZstdLongMatcher.Matches m = null;
        if (ldm != null && end > start) {
            m = new ZstdLongMatcher.Matches();
            ldm.generate(data, start, end, Math.max(0, start - windowSize), m);
        }
        final ZstdLongMatcher.Matches matches = m;
        pending.add(pool.submit(() -> {
            final ZstdBlockWriter w = takeWriter();
            try {
                return compressJob(w, data, hist, start, end, firstJob, last, matches);
            } finally {
                writers.add(w);
            }
        }));
        first = false;
        jobStart = end;
        // write what is done, and keep the number of jobs waiting bounded
        while (!pending.isEmpty() && (pending.peek().isDone() || pending.size() > 2 * threads)) writeResult(pending.poll());
    }

    private ZstdBlockWriter takeWriter() throws InterruptedException {
        synchronized (this) {
            if (writers.isEmpty() && writersCreated < threads) {
                writersCreated++;
                return new ZstdBlockWriter(params, finderWindow);
            }
        }
        return writers.take();
    }

    private static byte[] compressJob(final ZstdBlockWriter w, final byte[] data, final int hist, final int start, final int end, final boolean first, final boolean last, final ZstdLongMatcher.Matches matches) throws IOException {
        w.finder.reset();
        if (!first) w.finder.invalidateRep();
        w.finder.loadHistory(data, hist, start);
        final ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(64, (end - start) / 2));
        if (end == start) {
            ZstdBlockWriter.writeBlockHeader(bos, last ? 1 : 0, Constants.RAW_BLOCK, 0);
            return bos.toByteArray();
        }
        for (int s = start; s < end; s += BLOCK) {
            final int e = Math.min(s + BLOCK, end);
            w.write(data, hist, s, e, last && e == end, matches, bos);
        }
        return bos.toByteArray();
    }

    private void writeResult(final Future<byte[]> f) throws IOException {
        final byte[] b;
        try {
            b = f.get();
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Zstandard compression interrupted");
        } catch (final ExecutionException e) {
            final Throwable c = e.getCause();
            if (c instanceof IOException) throw (IOException) c;
            if (c instanceof RuntimeException) throw (RuntimeException) c;
            if (c instanceof Error) throw (Error) c;
            throw new IOException(c);
        }
        out.write(b);
    }
}
