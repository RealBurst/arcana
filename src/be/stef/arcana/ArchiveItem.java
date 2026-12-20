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
package be.stef.arcana;

import be.stef.arcana.analyze.Identification;
import be.stef.arcana.exceptions.ArcanaLimitExceededException;
import be.stef.arcana.util.ExtractionLimits;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;

/**
 * One entry of an archive read with an {@link ArchiveReader}: its metadata
 * ({@link #getEntry()}) and, on demand, its content ({@link #openStream()}).
 *
 * <p>An item is valid until the reader moves to the next entry or is closed.
 * The content is decoded only if {@link #openStream()} is called: skipping an
 * entry costs nothing more than the format requires (a TAR entry is skipped,
 * an entry of a solid 7z block is decoded and discarded).</p>
 *
 * <p>Nested archives: {@link #identify()} tells what an entry is, with the same
 * result as {@link Arcana#identify(File)}, and {@link #toFile()} gives its
 * content as a file, for example to read it with {@link Arcana#read(File)}:</p>
 * <pre>
 *     for (ArchiveItem item : reader) {
 *         if (item.getEntry().isDirectory()) continue;
 *         if ("archive".equals(item.identify().category)) {
 *             try (ArchiveReader nested = Arcana.read(item.toFile())) { ... }
 *         }
 *     }
 * </pre>
 * <p>Each nested reader has its own limits: when going down into nested
 * archives, also limit the depth (for example 5 levels), so that an archive
 * holding itself again and again cannot keep the program busy.</p>
 *
 * @author Stef
 * @since 1.1.0
 */
public final class ArchiveItem {

    /** Opens the content of an entry (used by the readers). */
    public interface Opener {
        InputStream open() throws IOException;
    }

    private final ArcanaEntry entry;
    private final Opener opener;
    private boolean valid = true;
    private boolean opened;
    private InputStream stream;
    private File copy; // content copied by identify() / toFile(), deleted by invalidate()
    private Identification identification;
    /** Limits of the reader (null: the global ExtractionLimits), for the free space check of the copy. */
    ExtractionLimits.Values limits;

    /**
     * @param entry  metadata of the entry
     * @param opener opens its content; {@code null} for an entry without content (directory)
     */
    public ArchiveItem(final ArcanaEntry entry, final Opener opener) {
        if (entry == null) throw new IllegalArgumentException("entry must not be null");
        this.entry = entry;
        this.opener = opener;
    }

    /** @return the metadata of the entry (name as stored, sizes, dates, method, mode, link target...) */
    public ArcanaEntry getEntry() {
        return entry;
    }

    /**
     * Opens the decoded content of the entry: decrypted, decompressed, and
     * checked (CRC, size) when the stream reaches its end. A directory gives an
     * empty stream. Can be called once per item, while the item is valid.
     *
     * <p>The entry name is the name stored in the archive: sanitize it before
     * using it as a file path (see {@code be.stef.arcana.util.SafePathBuilder}).</p>
     *
     * @throws IllegalStateException if the reader has moved on or the stream was already opened
     */
    public synchronized InputStream openStream() throws IOException {
        if (!valid) throw new IllegalStateException("Entry '" + entry.getName() + "' is no longer readable: the reader has moved to the next entry or was closed");
        if (opened) throw new IllegalStateException("The content of entry '" + entry.getName() + "' was already opened");
        opened = true;
        final InputStream in = copy != null ? new FileInputStream(copy) : opener == null || entry.isDirectory() ? new ByteArrayInputStream(new byte[0]) : opener.open();
        stream = new ItemStream(in);
        return stream;
    }

    /**
     * Identifies the content of the entry, as {@link Arcana#identify(File)} does
     * for a file: category ("archive", "executable", "document"...), type,
     * version and details. The analyzers may read anywhere in the content (the
     * central directory at the end of a ZIP, for example), so the content is
     * first decoded into a temporary file, deleted when the reader moves on;
     * {@link #openStream()} and {@link #toFile()} then read that copy. The
     * bytes are counted once against the limits of the reader, and the copy
     * stops when the temporary folder's disk has less than
     * {@link ExtractionLimits#minFreeSpace} left, as an extraction does.
     *
     * <p>Call it before {@link #openStream()}. A directory is identified as
     * category and type "directory".</p>
     *
     * @return the identification, never null (category "data", type "unknown" when nothing matched)
     * @throws IllegalStateException if the reader has moved on or the content stream was already opened
     * @since 1.4.0
     */
    public synchronized Identification identify() throws IOException {
        if (identification != null) return identification;
        if (entry.isDirectory()) {
            checkReadable();
            identification = Identification.of("directory", "directory").description("directory").build();
            return identification;
        }
        identification = Arcana.identify(toFile());
        return identification;
    }

    /**
     * Gives the content of the entry as a temporary file named like the entry
     * (same base name and extension), deleted when the reader moves to the
     * next entry or is closed: read it, or open a nested reader on it and close
     * that reader, before moving on. The content is decoded once, even if
     * {@link #identify()} is called too.
     *
     * @return the temporary file holding the decoded content
     * @throws IllegalStateException if the reader has moved on, the content stream was already opened, or the entry is a directory
     * @throws ArcanaLimitExceededException if a limit of the reader is exceeded or the disk is nearly full
     * @since 1.4.0
     */
    public synchronized File toFile() throws IOException {
        if (copy != null) {
            checkReadable();
            return copy;
        }
        if (entry.isDirectory()) throw new IllegalStateException("Entry '" + entry.getName() + "' is a directory: it has no content");
        checkReadable();
        if (opened) throw new IllegalStateException("The content of entry '" + entry.getName() + "' was already opened: call identify() or toFile() before openStream()");
        final File dir = Files.createTempDirectory("arcana-item-").toFile();
        final File f = new File(dir, baseName(entry.getName()));
        try (InputStream in = opener == null ? new ByteArrayInputStream(new byte[0]) : opener.open(); OutputStream out = new FileOutputStream(f)) {
            final long minFree = limits != null ? limits.getMinFreeSpace() : ExtractionLimits.minFreeSpace;
            final long interval = Math.max(1L << 20, limits != null ? limits.getFreeSpaceCheckInterval() : ExtractionLimits.freeSpaceCheckInterval);
            final byte[] buf = new byte[65536];
            long sinceCheck = interval; // check before the first bytes
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (minFree > 0 && sinceCheck >= interval) {
                    final long free = dir.getUsableSpace();
                    if (free > 0 && free < minFree) throw new ArcanaLimitExceededException("Copy of entry '" + entry.getName() + "' stopped: only " + free + " bytes left on the disk of " + dir.getParent() + " (ExtractionLimits.minFreeSpace = " + minFree + ")");
                    sinceCheck = 0;
                }
                out.write(buf, 0, n);
                sinceCheck += n;
            }
        } catch (final IOException | RuntimeException e) {
            f.delete();
            dir.delete();
            throw e;
        }
        copy = f;
        return f;
    }

    private void checkReadable() {
        if (!valid) throw new IllegalStateException("Entry '" + entry.getName() + "' is no longer readable: the reader has moved to the next entry or was closed");
    }

    /** Last part of the entry name, usable as a file name on any system. */
    private static String baseName(final String name) {
        String n = name.replace('\\', '/');
        while (n.endsWith("/")) n = n.substring(0, n.length() - 1);
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\x00-\\x1F<>:\"|?*]", "_").trim();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "entry";
        return n.length() > 200 ? n.substring(n.length() - 200) : n;
    }

    /** Called by the reader when it moves on: the content can no longer be read. */
    synchronized void invalidate() {
        valid = false;
        if (stream != null) {
            try {
                stream.close();
            } catch (final IOException ignored) {
                // the next entry is read anyway
            }
        }
        if (copy != null) {
            final File dir = copy.getParentFile();
            if (!copy.delete()) copy.deleteOnExit();
            if (!dir.delete()) dir.deleteOnExit();
            copy = null;
        }
    }

    @Override
    public String toString() {
        return entry.toString();
    }

    /** Refuses to read once the item is no longer valid. */
    private final class ItemStream extends FilterInputStream {
        private boolean closed;

        ItemStream(final InputStream in) {
            super(in);
        }

        private void check() throws IOException {
            if (closed || !valid) throw new IOException("Entry '" + entry.getName() + "' is no longer readable: the reader has moved to the next entry or was closed");
        }

        @Override
        public int read() throws IOException {
            check();
            return super.read();
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException {
            check();
            return super.read(b, off, len);
        }

        @Override
        public long skip(final long n) throws IOException {
            check();
            return super.skip(n);
        }

        @Override
        public int available() throws IOException {
            return closed || !valid ? 0 : super.available();
        }

        @Override
        public void close() throws IOException {
            if (!closed) {
                closed = true;
                super.close();
            }
        }
    }
}
