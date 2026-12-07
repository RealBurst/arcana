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
package be.stef.arcana.compressor;

import be.stef.arcana.formats.zstd.ZstdOutputStream;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Compressor for single Zstandard files (.zst): levels 1 to 22 and the fast
 * levels -1 to -131072, several threads, long distance matching (see
 * {@link ZstdOptions} and {@link ZstdOutputStream}). For directories, use
 * {@link TarZstdCompressor}.
 *
 * @author Stef
 * @since 1.2.0
 */
public class ZstdCompressor implements ArchiveCompressor, ZstdOptions {

    private static final int BUFFER_SIZE = 65536;

    private int level;
    private int threads = 1;
    private int longWindowLog;

    /** Level {@link ZstdOutputStream#DEFAULT_LEVEL}. */
    public ZstdCompressor() {
        this(ZstdOutputStream.DEFAULT_LEVEL);
    }

    /** @param level -131072 to -1, 1 to 22 (values out of range are brought into it) */
    public ZstdCompressor(final int level) {
        this.level = level;
    }

    @Override
    public ZstdCompressor setLevel(final int level) {
        this.level = level;
        return this;
    }

    @Override
    public ZstdCompressor setThreads(final int threads) {
        this.threads = threads;
        return this;
    }

    @Override
    public ZstdCompressor setLongWindowLog(final int windowLog) {
        this.longWindowLog = windowLog;
        return this;
    }

    @Override
    public boolean supportsDirectories() {
        return false;
    }

    @Override
    public void compress(final File source, final File target) throws IOException {
        try (OutputStream fos = new BufferedOutputStream(new FileOutputStream(target), BUFFER_SIZE)) {
            compress(source, fos);
            fos.flush();
        }
    }

    /** Writes the frame (with the content size) to {@code out}, which stays open. */
    @Override
    public void compress(final File source, final OutputStream out) throws IOException {
        if (source.isDirectory()) throw new IOException("Zstandard compresses a single file. Use TarZstdCompressor for directories.");
        final ZstdOutputStream zst = new ZstdOutputStream(out, level, source.length(), threads, longWindowLog);
        try (InputStream in = new BufferedInputStream(new FileInputStream(source), BUFFER_SIZE)) {
            final byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) >= 0) zst.write(buf, 0, n);
        }
        zst.finish();
    }
}
