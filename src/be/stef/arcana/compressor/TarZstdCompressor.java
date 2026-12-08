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

import be.stef.arcana.formats.tar.TarOutputStream;
import be.stef.arcana.formats.zstd.ZstdOutputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Compressor for TAR + Zstandard archives (.tar.zst): files and directories,
 * levels 1 to 22 and the fast levels -1 to -131072, several threads, long
 * distance matching (see {@link ZstdOptions} and {@link ZstdOutputStream}).
 *
 * @author Stef
 * @since 1.2.0
 */
public class TarZstdCompressor implements ArchiveCompressor, ZstdOptions {

    private static final int BUFFER_SIZE = 65536;

    private final TarCompressor tar = new TarCompressor();
    private int level;
    private int threads = 1;
    private int longWindowLog;

    /** Level {@link ZstdOutputStream#DEFAULT_LEVEL}. */
    public TarZstdCompressor() {
        this(ZstdOutputStream.DEFAULT_LEVEL);
    }

    /** @param level -131072 to -1, 1 to 22 (values out of range are brought into it) */
    public TarZstdCompressor(final int level) {
        this.level = level;
    }

    @Override
    public TarZstdCompressor setLevel(final int level) {
        this.level = level;
        return this;
    }

    @Override
    public TarZstdCompressor setThreads(final int threads) {
        this.threads = threads;
        return this;
    }

    @Override
    public TarZstdCompressor setLongWindowLog(final int windowLog) {
        this.longWindowLog = windowLog;
        return this;
    }

    @Override
    public boolean supportsDirectories() {
        return true;
    }

    @Override
    public void compress(final File source, final File target) throws IOException {
        try (OutputStream fos = new BufferedOutputStream(new FileOutputStream(target), BUFFER_SIZE)) {
            compress(source, fos);
            fos.flush();
        }
    }

    /** Writes the archive to {@code out}, which stays open. */
    @Override
    public void compress(final File source, final OutputStream out) throws IOException {
        write(java.util.Collections.singletonList(source), out);
    }

    @Override
    public boolean supportsSeveralSources() {
        return true;
    }

    @Override
    public void compress(final java.util.List<File> sources, final File target) throws IOException {
        try (OutputStream fos = new BufferedOutputStream(new FileOutputStream(target), BUFFER_SIZE)) {
            write(sources, fos);
            fos.flush();
        }
    }

    private void write(final java.util.List<File> sources, final OutputStream out) throws IOException {
        final ZstdOutputStream zst = new ZstdOutputStream(out, level, -1, threads, longWindowLog);
        final TarOutputStream tos = new TarOutputStream(zst);
        tar.addSources(sources, tos);
        tos.finish(); // TAR end-of-archive inside the Zstandard frame
        zst.finish(); // last block and checksum; the underlying stream stays open
    }
}
