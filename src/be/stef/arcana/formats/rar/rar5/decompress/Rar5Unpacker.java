/*-
 * Copyright (c) 2018 Grzegorz Antoniak (http://antoniak.org)
 * Copyright (c) 2026 Stephane BURY (Java port)
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 * 1. Redistributions of source code must retain the above copyright
 *    notice, this list of conditions and the following disclaimer.
 * 2. Redistributions in binary form must reproduce the above copyright
 *    notice, this list of conditions and the following disclaimer in the
 *    documentation and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE AUTHOR(S) ``AS IS'' AND ANY EXPRESS OR
 * IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES
 * OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED.
 * IN NO EVENT SHALL THE AUTHOR(S) BE LIABLE FOR ANY DIRECT, INDIRECT,
 * INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT
 * NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
 * DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY
 * THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF
 * THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package be.stef.arcana.formats.rar.rar5.decompress;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;

/**
 * RAR5 (compression algorithm version 0) unpacker.
 *
 * <p>This class is a Java port of the RAR5 decompression code of libarchive
 * (libarchive/archive_read_support_format_rar5.c, BSD 2-clause license,
 * written by Grzegorz Antoniak). The archive container, encryption and
 * checksums are handled elsewhere in unrar5j: this class only turns the
 * packed data of one file into its unpacked bytes.</p>
 *
 * <p>One instance keeps the LZ window, the Huffman tables and the distance
 * cache between files, which is what solid archives need. It is not thread
 * safe: use one instance per thread.</p>
 */
public final class Rar5Unpacker {

    /** Smallest window used by RAR5 (128 KB). */
    private static final long MIN_WINDOW = 0x20000L;

    /** Largest dictionary accepted (1 TB, the RAR 7.0 format limit). */
    private static final long MAX_DICTIONARY = 1L << 40;

    /**
     * Windows up to this size (1 GB) are one byte array and use the fast
     * decoding loop. Larger windows, needed by dictionaries above 1 GB and by
     * the RAR 7.0 algorithm (version 1), are split into segments.
     */
    private static final long FAST_WINDOW_LIMIT = Long.getLong("unrar5j.fastWindowLimit", 1L << 30);

    /** Size of one segment of a large window (log2, 1 GB by default). */
    private static final int SEGMENT_BITS = Integer.getInteger("unrar5j.segmentBits", 30);

    /** Huffman alphabet sizes (bit lengths, literals, distances, low distances, repeated lengths). */
    private static final int HUFF_BC = 20;
    private static final int HUFF_NC = 306;
    private static final int HUFF_DC = 64;
    private static final int HUFF_DC_V7 = 80;
    private static final int HUFF_LDC = 16;
    private static final int HUFF_RC = 44;
    private static final int HUFF_TABLE_SIZE_MAX = HUFF_NC + HUFF_DC_V7 + HUFF_RC + HUFF_LDC;

    /** Filter types. */
    private static final int FILTER_DELTA = 0;
    private static final int FILTER_E8 = 1;
    private static final int FILTER_E8E9 = 2;
    private static final int FILTER_ARM = 3;

    /**
     * Extra zero bytes after a block. One decoded symbol reads at most about
     * 13 bytes past its start, so bit reads never need a bounds check.
     */
    private static final int BLOCK_PADDING = 32;

    /**
     * Unpacked data is written in steps of this size (256 KB), so it is still
     * in the CPU cache when the output stream computes CRC32 and BLAKE2sp.
     */
    private static final int WRITE_STEP = 1 << 18;

    /* ---------------------------------------------------------------- */
    /* Huffman decode table                                              */
    /* ---------------------------------------------------------------- */

    private static final class DecodeTable {
        int size;
        final int[] decodeLen = new int[16];
        final int[] decodePos = new int[16];
        int quickBits;
        final byte[] quickLen = new byte[1 << 10];
        final short[] quickNum = new short[1 << 10];
        final short[] decodeNum = new short[HUFF_NC];
    }

    private static final class Filter {
        int type;
        int channels;
        long blockStart;
        int blockLength;
    }

    /* ---------------------------------------------------------------- */
    /* State kept between files (solid archives)                         */
    /* ---------------------------------------------------------------- */

    /* Window: one array (fast path) or segments (large windows). */
    private byte[] window;
    private int windowMask;
    private byte[][] segments;
    private long windowSize;
    private int segmentMask;
    private long solidOffset;
    private final int[] distCache = new int[4];
    /** Distance cache of the large-window loop (distances can exceed 32 bits). */
    private final long[] distCacheL = new long[4];
    private int lastLen;
    private boolean tablesReady;

    private final DecodeTable bd = new DecodeTable();
    private final DecodeTable ld = new DecodeTable();
    private final DecodeTable dd = new DecodeTable();
    private final DecodeTable ldd = new DecodeTable();
    private final DecodeTable rd = new DecodeTable();

    /* ---------------------------------------------------------------- */
    /* State of the current file                                         */
    /* ---------------------------------------------------------------- */

    private InputStream in;
    private OutputStream out;
    private long fileSize;
    private long writePtr;
    private long lastWritePtr;

    private final ArrayDeque<Filter> filters = new ArrayDeque<Filter>();
    private long lastFilterStart;
    private long lastFilterLength;
    private byte[] filteredBuf = new byte[0];

    /* Current compressed block */
    private byte[] blk = new byte[64 * 1024 + BLOCK_PADDING];
    private int blkSize;
    /* Bit reader: 64-bit buffer holding the next bits, left-aligned. */
    private long bitBuf;
    private int bitAvail;
    private int bitNext;
    private int bitPos;
    private int lastByteBits;
    private boolean blockFinished;
    private boolean lastBlockSeen;

    private final byte[] headerBuf = new byte[6];
    private final byte[] bitLength = new byte[HUFF_BC];
    private final byte[] table = new byte[HUFF_TABLE_SIZE_MAX];
    private int distTableSize = HUFF_DC;
    private byte[] filterSrc = new byte[0];
    private final int[] lc = new int[16];
    private final int[] decodePosClone = new int[16];

    /**
     * Unpacks one file.
     *
     * @param input          packed data of the file (already decrypted), positioned at its first byte
     * @param output         receives exactly {@code unpackedSize} bytes (not closed, not flushed)
     * @param unpackedSize   declared unpacked size, or a negative value if unknown
     * @param dictionarySize dictionary size declared in the file header
     * @param solid          true if the file continues the data of the previous file
     * @throws IOException on I/O error or corrupted data
     */
    public void unpack(InputStream input, OutputStream output, long unpackedSize, long dictionarySize, boolean solid) throws IOException {
        unpack(input, output, unpackedSize, dictionarySize, solid, false);
    }

    /**
     * Unpacks one file.
     *
     * @param input          packed data of the file (already decrypted), positioned at its first byte
     * @param output         receives exactly {@code unpackedSize} bytes (not closed, not flushed)
     * @param unpackedSize   declared unpacked size, or a negative value if unknown
     * @param dictionarySize dictionary size declared in the file header
     * @param solid          true if the file continues the data of the previous file
     * @param v7             true for the RAR 7.0 algorithm (version 1: 80 distance codes)
     * @throws IOException on I/O error or corrupted data
     */
    public void unpack(InputStream input, OutputStream output, long unpackedSize, long dictionarySize, boolean solid, boolean v7) throws IOException {
        distTableSize = v7 ? HUFF_DC_V7 : HUFF_DC;
        prepareFile(dictionarySize, unpackedSize, solid);
        if (unpackedSize == 0) return;
        in = input;
        out = output;
        fileSize = unpackedSize < 0 ? Long.MAX_VALUE : unpackedSize;
        try {
            unpackLoop(unpackedSize < 0);
        } catch (IOException | RuntimeException e) {
            salvage();
            throw e;
        } finally {
            in = null;
            out = null;
        }
    }

    /**
     * After a decoding error, writes what was decoded and not yet written (up
     * to the declared size, pending filters not applied), so that a forced
     * extraction keeps as much of the file as possible. The error is still
     * thrown by the caller.
     */
    private void salvage() {
        try {
            long to = Math.min(writePtr, fileSize);
            if (to > lastWritePtr) writeWindow(lastWritePtr, to);
        } catch (IOException | RuntimeException ignored) {
            // the original error is reported
        }
    }

    /** Forgets all solid state: the next file starts from an empty window. */
    public void reset() {
        tablesReady = false;
        solidOffset = 0;
        writePtr = 0;
        lastWritePtr = 0;
        lastLen = 0;
        distCache[0] = distCache[1] = distCache[2] = distCache[3] = 0;
        distCacheL[0] = distCacheL[1] = distCacheL[2] = distCacheL[3] = 0;
        filters.clear();
    }

    /** Releases the window and the work buffers. The instance stays usable. */
    public void releaseResources() {
        reset();
        window = null;
        windowMask = 0;
        segments = null;
        windowSize = 0;
        filteredBuf = new byte[0];
        filterSrc = new byte[0];
        blk = new byte[64 * 1024 + BLOCK_PADDING];
    }

    /* ---------------------------------------------------------------- */
    /* File setup                                                        */
    /* ---------------------------------------------------------------- */

    private void prepareFile(long dictionarySize, long unpackedSize, boolean solid) throws IOException {
        if (dictionarySize <= 0 || dictionarySize > MAX_DICTIONARY) {
            throw new IOException("Unsupported RAR5 dictionary size: " + dictionarySize);
        }
        boolean continued = solid && windowSize != 0;
        long size = requiredWindowSize(dictionarySize, unpackedSize, continued);

        if (!continued) {
            if (windowSize < size || (segments != null && size <= FAST_WINDOW_LIMIT)) allocateWindow(size);
            reset();
        } else {
            if (size > windowSize) growWindow(size);
            solidOffset += writePtr;
        }

        writePtr = 0;
        lastWritePtr = 0;
        filters.clear();
        lastFilterStart = 0;
        lastFilterLength = 0;
        blockFinished = true;
        lastBlockSeen = false;
    }

    /**
     * Memory in bytes that the window needs to unpack one file. A caller can
     * use it to enforce a memory limit before unpacking.
     *
     * <p>A non-solid file never looks further back than its own data, so its
     * window is limited to twice its size (rounded up). A solid file needs
     * the whole dictionary.</p>
     *
     * @param dictionarySize dictionary size declared in the file header
     * @param unpackedSize   declared unpacked size, or a negative value if unknown
     * @param solid          true if the file continues the data of the previous file
     * @return window size in bytes
     */
    public static long requiredWindowSize(long dictionarySize, long unpackedSize, boolean solid) {
        long size = windowSizeFor(dictionarySize);
        if (!solid && unpackedSize >= 0 && unpackedSize < size / 2) size = windowSizeFor(Math.max(MIN_WINDOW, powerOfTwoAtLeast(unpackedSize) << 1));
        return size;
    }

    /**
     * Window size for a dictionary: a power of two for a fast window, a whole
     * number of segments for a large one (5 GB stays 5 GB, not 8 GB).
     */
    private static long windowSizeFor(long dictionarySize) {
        long size = powerOfTwoAtLeast(dictionarySize);
        if (size <= FAST_WINDOW_LIMIT) return size;
        long seg = 1L << SEGMENT_BITS;
        return (dictionarySize + seg - 1) / seg * seg;
    }

    private static long powerOfTwoAtLeast(long n) {
        if (n <= MIN_WINDOW) return MIN_WINDOW;
        long p = Long.highestOneBit(n);
        return p == n ? p : p << 1;
    }

    /** Allocates an empty window of the given size (a power of two). */
    private void allocateWindow(long size) throws IOException {
        window = null;
        segments = null;
        windowSize = 0;
        try {
            if (size <= FAST_WINDOW_LIMIT) {
                window = new byte[(int) size];
                windowMask = (int) size - 1;
            } else {
                long segSize = 1L << SEGMENT_BITS;
                int count = (int) (size / segSize);
                byte[][] segs = new byte[count][];
                for (int i = 0; i < count; i++) segs[i] = new byte[(int) segSize];
                segments = segs;
                segmentMask = (int) segSize - 1;
            }
        } catch (OutOfMemoryError e) {
            window = null;
            segments = null;
            throw new IOException("Not enough memory for a RAR5 window of " + size + " bytes (increase the Java heap with -Xmx)");
        }
        windowSize = size;
    }

    /** Grows the window of a solid stream, keeping the history where the new mask expects it. */
    private void growWindow(long size) throws IOException {
        byte[] oldWindow = window;
        byte[][] oldSegments = segments;
        int oldMask = windowMask;
        int oldSegMask = segmentMask;
        long oldSize = windowSize;
        allocateWindow(size);
        if (oldWindow != null && segments != null) {
            for (int i = 0; i < 4; i++) distCacheL[i] = distCache[i] & 0xFFFFFFFFL;
        }
        long pos = solidOffset + writePtr;
        for (long i = 1; i <= oldSize; i++) {
            long p = pos - i;
            byte v = oldWindow != null ? oldWindow[(int) (p & oldMask)] : oldSegments[(int) (Math.floorMod(p, oldSize) >>> SEGMENT_BITS)][(int) (p & oldSegMask)];
            putByte(p, v);
        }
    }

    private void putByte(long p, byte v) {
        if (window != null) window[(int) (p & windowMask)] = v;
        else segments[(int) (Math.floorMod(p, windowSize) >>> SEGMENT_BITS)][(int) (p & segmentMask)] = v;
    }

    /** Copies window bytes [start, start + len) (absolute positions) to dst. */
    private void copyFromWindow(long start, byte[] dst, int off, int len) {
        while (len > 0) {
            byte[] src;
            int from;
            int avail;
            if (window != null) {
                src = window;
                from = (int) (start & windowMask);
                avail = window.length - from;
            } else {
                src = segments[(int) (Math.floorMod(start, windowSize) >>> SEGMENT_BITS)];
                from = (int) (start & segmentMask);
                avail = src.length - from;
            }
            int n = Math.min(len, avail);
            System.arraycopy(src, from, dst, off, n);
            start += n;
            off += n;
            len -= n;
        }
    }

    /* ---------------------------------------------------------------- */
    /* Main loop                                                         */
    /* ---------------------------------------------------------------- */

    private void unpackLoop(boolean unknownSize) throws IOException {
        while (true) {
            flush();
            if (lastWritePtr >= fileSize) return;

            if (blockFinished) {
                if (lastBlockSeen || !readBlock()) {
                    if (unknownSize && filters.isEmpty() && lastWritePtr == writePtr) return;
                    throw new EOFException("Truncated RAR5 data: " + lastWritePtr + " of " + fileSize + " bytes decoded");
                }
            }

            long writeBefore = writePtr;
            long flushedBefore = lastWritePtr;
            int filtersBefore = filters.size();
            decodeBlock();
            if (!blockFinished && writePtr == writeBefore && lastWritePtr == flushedBefore && filters.size() == filtersBefore) {
                throw new IOException("RAR5 decoder made no progress (corrupted data)");
            }
        }
    }

    /**
     * Reads the next block header and the whole block into {@link #blk}.
     *
     * @return false if the input ended before a block header
     */
    private boolean readBlock() throws IOException {
        if (readFully(headerBuf, 0, 2) < 2) return false;
        int flags = headerBuf[0] & 0xFF;
        int checksum = headerBuf[1] & 0xFF;
        int byteCount = (flags >> 3) & 7;
        if (byteCount > 2) {
            throw new IOException("Unsupported RAR5 block header size (was " + byteCount + ", max is 2)");
        }
        if (readFully(headerBuf, 2, byteCount + 1) < byteCount + 1) {
            throw new EOFException("Truncated RAR5 block header");
        }
        int blockSize = headerBuf[2] & 0xFF;
        if (byteCount >= 1) blockSize |= (headerBuf[3] & 0xFF) << 8;
        if (byteCount >= 2) blockSize |= (headerBuf[4] & 0xFF) << 16;

        int calculated = (0x5A ^ flags ^ blockSize ^ (blockSize >>> 8) ^ (blockSize >>> 16)) & 0xFF;
        if (calculated != checksum) {
            throw new IOException("RAR5 block checksum error");
        }

        if (blk.length < blockSize + BLOCK_PADDING) {
            blk = new byte[blockSize + BLOCK_PADDING];
        }
        if (readFully(blk, 0, blockSize) < blockSize) {
            throw new EOFException("Truncated RAR5 block");
        }
        for (int i = 0; i < BLOCK_PADDING; i++) blk[blockSize + i] = 0;

        blkSize = blockSize;
        setBitPos(0);
        lastByteBits = 1 + (flags & 7);
        blockFinished = false;
        lastBlockSeen = ((flags >> 6) & 1) != 0;

        if (((flags >> 7) & 1) != 0) {
            parseTables();
            tablesReady = true;
        } else if (!tablesReady) {
            throw new IOException("RAR5 block without Huffman tables");
        }
        return true;
    }

    private int readFully(byte[] buf, int off, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, off + total, len - total);
            if (n < 0) break;
            total += n;
        }
        return total;
    }

    /* ---------------------------------------------------------------- */
    /* Bit reader (MSB first, inside the current block)                  */
    /* ---------------------------------------------------------------- */

    /** Positions the bit reader at an absolute bit offset of the current block. */
    private void setBitPos(int pos) {
        int i = pos >>> 3;
        bitBuf = loadBE64(blk, i) << (pos & 7);
        bitAvail = 64 - (pos & 7);
        bitNext = i + 8;
        bitPos = pos;
    }

    /** Makes sure at least 32 bits are in the buffer (the block is padded). */
    private void refill() {
        if (bitAvail < 32) {
            bitBuf |= (loadBE32(blk, bitNext) & 0xFFFFFFFFL) << (32 - bitAvail);
            bitAvail += 32;
            bitNext += 4;
        }
    }

    private int readBits16() {
        refill();
        return (int) (bitBuf >>> 48);
    }

    private void skipBits(int bits) {
        bitBuf <<= bits;
        bitAvail -= bits;
        bitPos += bits;
    }

    /** Reads and consumes n bits (1..16). */
    private int readConsumeBits(int n) throws IOException {
        int value = readBits16() >>> (16 - n);
        skipBits(n);
        return value;
    }

    /* ---------------------------------------------------------------- */
    /* Huffman tables                                                    */
    /* ---------------------------------------------------------------- */

    private void createDecodeTables(byte[] lengths, int offset, DecodeTable t, int size) throws IOException {
        java.util.Arrays.fill(lc, 0);
        for (int i = 0; i < size; i++) lc[lengths[offset + i] & 15]++;
        lc[0] = 0;

        /* Reject an over-subscribed code before touching the table. */
        int upperLimit = 0;
        for (int i = 1; i < 16; i++) upperLimit = (upperLimit + lc[i]) << 1;
        if (upperLimit > 65536) throw new IOException("Invalid RAR5 Huffman table");
        upperLimit = 0;

        java.util.Arrays.fill(t.decodeNum, (short) 0);
        t.size = size;
        t.quickBits = size == HUFF_NC ? 10 : 7;
        t.decodePos[0] = 0;
        t.decodeLen[0] = 0;
        for (int i = 1; i < 16; i++) {
            upperLimit += lc[i];
            t.decodeLen[i] = upperLimit << (16 - i);
            t.decodePos[i] = t.decodePos[i - 1] + lc[i - 1];
            upperLimit <<= 1;
        }

        System.arraycopy(t.decodePos, 0, decodePosClone, 0, 16);
        for (int i = 0; i < size; i++) {
            int clen = lengths[offset + i] & 15;
            if (clen > 0) {
                t.decodeNum[decodePosClone[clen]] = (short) i;
                decodePosClone[clen]++;
            }
        }

        int quickSize = 1 << t.quickBits;
        int curLen = 1;
        for (int code = 0; code < quickSize; code++) {
            int bitField = code << (16 - t.quickBits);
            while (curLen < 16 && bitField >= t.decodeLen[curLen]) curLen++;
            t.quickLen[code] = (byte) curLen;
            int dist = (bitField - t.decodeLen[curLen - 1]) >> (16 - curLen);
            int pos = t.decodePos[curLen & 15] + dist;
            t.quickNum[code] = (curLen < 16 && pos < size) ? t.decodeNum[pos] : 0;
        }
    }

    private int decodeNumber(DecodeTable t) throws IOException {
        int bitField = readBits16() & 0xFFFE;
        if (bitField < t.decodeLen[t.quickBits]) {
            int code = bitField >> (16 - t.quickBits);
            skipBits(t.quickLen[code]);
            return t.quickNum[code];
        }
        int bits = 15;
        for (int i = t.quickBits + 1; i < 15; i++) {
            if (bitField < t.decodeLen[i]) {
                bits = i;
                break;
            }
        }
        skipBits(bits);
        int dist = (bitField - t.decodeLen[bits - 1]) >> (16 - bits);
        int pos = t.decodePos[bits] + dist;
        if (pos >= t.size) pos = 0;
        return t.decodeNum[pos];
    }

    private void parseTables() throws IOException {
        final int escape = 15;
        int nibbleMask = 0xF0;
        int nibbleShift = 4;
        int i = 0;

        /* Bit lengths of the bit-length code, stored as nibbles with a simple zero run escape. */
        for (int w = 0; w < HUFF_BC;) {
            if (i >= blkSize) throw new EOFException("Truncated data in RAR5 Huffman tables");
            int value = (blk[i] & nibbleMask) >> nibbleShift;
            if (nibbleMask == 0x0F) ++i;
            nibbleMask ^= 0xFF;
            nibbleShift ^= 4;

            if (value == escape) {
                value = (blk[i] & nibbleMask) >> nibbleShift;
                if (nibbleMask == 0x0F) ++i;
                nibbleMask ^= 0xFF;
                nibbleShift ^= 4;
                if (value == 0) {
                    bitLength[w++] = escape;
                } else {
                    for (int k = 0; k < value + 2 && w < HUFF_BC; k++) bitLength[w++] = 0;
                }
            } else {
                bitLength[w++] = (byte) value;
            }
        }

        setBitPos(i * 8 + (nibbleShift ^ 4));
        createDecodeTables(bitLength, 0, bd, HUFF_BC);

        final int tableSize = HUFF_NC + distTableSize + HUFF_LDC + HUFF_RC;
        for (i = 0; i < tableSize;) {
            if (bitPos >= blkSize * 8) throw new EOFException("Truncated data in RAR5 Huffman tables");
            int num = decodeNumber(bd);
            if (num < 16) {
                table[i++] = (byte) num;
            } else if (num < 18) {
                int n = readBits16();
                if (num == 16) {
                    n = (n >>> 13) + 3;
                    skipBits(3);
                } else {
                    n = (n >>> 9) + 11;
                    skipBits(7);
                }
                if (i == 0) throw new IOException("Invalid RAR5 Huffman tables");
                while (n-- > 0 && i < tableSize) {
                    table[i] = table[i - 1];
                    i++;
                }
            } else {
                int n = readBits16();
                if (num == 18) {
                    n = (n >>> 13) + 3;
                    skipBits(3);
                } else {
                    n = (n >>> 9) + 11;
                    skipBits(7);
                }
                while (n-- > 0 && i < tableSize) table[i++] = 0;
            }
        }

        int idx = 0;
        createDecodeTables(table, idx, ld, HUFF_NC);
        idx += HUFF_NC;
        createDecodeTables(table, idx, dd, distTableSize);
        idx += distTableSize;
        createDecodeTables(table, idx, ldd, HUFF_LDC);
        idx += HUFF_LDC;
        createDecodeTables(table, idx, rd, HUFF_RC);
    }

    /* ---------------------------------------------------------------- */
    /* Filters                                                           */
    /* ---------------------------------------------------------------- */

    private int parseFilterData() throws IOException {
        int bytes = readConsumeBits(2) + 1;
        int data = 0;
        for (int i = 0; i < bytes; i++) {
            data += (readBits16() >>> 8) << (i * 8);
            skipBits(8);
        }
        return data;
    }

    private void parseFilter() throws IOException {
        long blockStart = parseFilterData() & 0xFFFFFFFFL;
        long blockLength = parseFilterData() & 0xFFFFFFFFL;
        int type = readBits16() >>> 13;
        skipBits(3);

        long start = writePtr + blockStart;
        boolean validStart = lastFilterStart == 0 || lastFilterLength == 0 || start >= lastFilterStart + lastFilterLength;
        if (blockLength < 4 || blockLength > 0x400000 || !validStart || blockLength > (windowSize >> 1)) {
            throw new IOException("Invalid RAR5 filter");
        }

        Filter f = new Filter();
        f.type = type;
        f.blockStart = start;
        f.blockLength = (int) blockLength;
        lastFilterStart = f.blockStart;
        lastFilterLength = f.blockLength;
        if (type == FILTER_DELTA) {
            f.channels = readConsumeBits(5) + 1;
        }
        filters.addLast(f);
    }

    private static int readLE32(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8) | ((b[i + 2] & 0xFF) << 16) | ((b[i + 3] & 0xFF) << 24);
    }

    private void writeFilteredLE32(int offset, int value) {
        filteredBuf[offset] = (byte) value;
        filteredBuf[offset + 1] = (byte) (value >>> 8);
        filteredBuf[offset + 2] = (byte) (value >>> 16);
        filteredBuf[offset + 3] = (byte) (value >>> 24);
    }

    private void runFilter(Filter f) throws IOException {
        if (filteredBuf.length < f.blockLength) filteredBuf = new byte[f.blockLength];
        long base = solidOffset + f.blockStart;
        int len = f.blockLength;

        switch (f.type) {
            case FILTER_DELTA: {
                if (filterSrc.length < len) filterSrc = new byte[len];
                copyFromWindow(base, filterSrc, 0, len);
                int srcPos = 0;
                for (int i = 0; i < f.channels; i++) {
                    int prevByte = 0;
                    for (int destPos = i; destPos < len; destPos += f.channels) {
                        int b = filterSrc[srcPos];
                        prevByte = (prevByte - b) & 0xFF;
                        filteredBuf[destPos] = (byte) prevByte;
                        srcPos++;
                    }
                }
                break;
            }
            case FILTER_E8:
            case FILTER_E8E9: {
                final int fileSizeConst = 0x1000000;
                boolean extended = f.type == FILTER_E8E9;
                copyFromWindow(base, filteredBuf, 0, len);
                for (int i = 0; i < len - 4;) {
                    int b = filteredBuf[i++] & 0xFF;
                    if (b == 0xE8 || (extended && b == 0xE9)) {
                        int offset = (int) ((i + f.blockStart) % fileSizeConst);
                        int addr = readLE32(filteredBuf, i);
                        if ((addr & 0x80000000) != 0) {
                            if (((addr + offset) & 0x80000000) == 0) writeFilteredLE32(i, addr + fileSizeConst);
                        } else {
                            if (((addr - fileSizeConst) & 0x80000000) != 0) writeFilteredLE32(i, addr - offset);
                        }
                        i += 4;
                    }
                }
                break;
            }
            case FILTER_ARM: {
                copyFromWindow(base, filteredBuf, 0, len);
                for (int i = 0; i < len - 3; i += 4) {
                    int b = filteredBuf[i + 3] & 0xFF;
                    if (b == 0xEB) {
                        int offset = readLE32(filteredBuf, i) & 0x00FFFFFF;
                        offset -= (int) ((i + f.blockStart) / 4);
                        offset = (offset & 0x00FFFFFF) | 0xEB000000;
                        writeFilteredLE32(i, offset);
                    }
                }
                break;
            }
            default:
                throw new IOException("Unsupported RAR5 filter type: " + f.type);
        }

        out.write(filteredBuf, 0, len);
        lastWritePtr += len;
    }

    /* ---------------------------------------------------------------- */
    /* Output                                                            */
    /* ---------------------------------------------------------------- */

    /** Writes window data for file positions [from, to). */
    private void writeWindow(long from, long to) throws IOException {
        int len = (int) (to - from);
        if (len <= 0) return;
        long start = solidOffset + from;
        while (len > 0) {
            byte[] src;
            int off;
            if (window != null) {
                src = window;
                off = (int) (start & windowMask);
            } else {
                src = segments[(int) (Math.floorMod(start, windowSize) >>> SEGMENT_BITS)];
                off = (int) (start & segmentMask);
            }
            int n = Math.min(len, src.length - off);
            out.write(src, off, n);
            start += n;
            len -= n;
        }
        lastWritePtr = to;
    }

    /** Writes everything that is ready, running the filters whose data is complete. */
    private void flush() throws IOException {
        while (true) {
            Filter f = filters.peekFirst();
            if (f == null) {
                writeWindow(lastWritePtr, writePtr);
                return;
            }
            long end = f.blockStart + f.blockLength;
            if (writePtr > f.blockStart && writePtr >= end) {
                if (lastWritePtr < f.blockStart) writeWindow(lastWritePtr, f.blockStart);
                if (lastWritePtr != f.blockStart) throw new IOException("Invalid RAR5 filter position");
                runFilter(f);
                filters.removeFirst();
                continue;
            }
            writeWindow(lastWritePtr, Math.min(f.blockStart, writePtr));
            return;
        }
    }

    /* ---------------------------------------------------------------- */
    /* LZ decoding                                                       */
    /* ---------------------------------------------------------------- */

    /**
     * Returns the write position after which decoding pauses so the data can be
     * written: one write step, or the end of the first pending filter if it is
     * further, never more than half of the window.
     */
    private long computeStopAt() {
        long limit = WRITE_STEP;
        Filter f = filters.peekFirst();
        if (f != null) {
            long need = f.blockStart + f.blockLength - lastWritePtr;
            if (need > limit) limit = need;
        }
        long half = windowSize >> 1;
        if (limit > half) limit = half;
        return lastWritePtr + limit;
    }

    private void decodeBlock() throws IOException {
        if (segments != null) decodeBlockLarge();
        else decodeBlockFast();
    }

    /** Decoding loop for a window that is one array (up to 1 GB). */
    private void decodeBlockFast() throws IOException {
        long stopAt = computeStopAt();

        /* Hot loop state kept in locals: bit position, write position, window index. */
        final byte[] b = blk;
        final byte[] w = window;
        final int mask = windowMask;
        final DecodeTable t = ld;
        final int quickBits = t.quickBits;
        final int quickLimit = t.decodeLen[quickBits];
        final int quickShift = 16 - quickBits;
        final byte[] quickLen = t.quickLen;
        final short[] quickNum = t.quickNum;
        final int endBitPos = (blkSize - 1) * 8 + lastByteBits;
        final long size = fileSize;

        long wp = writePtr;
        int wpos = (int) ((solidOffset + wp) & mask);

        /* Bit reader state copied to locals for the hot loop. */
        int bitPos = this.bitPos;
        long buf = bitBuf;
        int avail = bitAvail;
        int nextByte = bitNext;

        while (true) {
            if (wp > stopAt) {
                /* Pause so the decoded data is written while it is still in the cache. */
                break;
            }
            if (bitPos >= endBitPos) {
                blockFinished = true;
                break;
            }

            if (avail < 16) {
                buf |= (loadBE32(b, nextByte) & 0xFFFFFFFFL) << (32 - avail);
                avail += 32;
                nextByte += 4;
            }
            int bits = (int) (buf >>> 48) & 0xFFFE;
            int num;
            if (bits < quickLimit) {
                int code = bits >>> quickShift;
                int n = quickLen[code];
                bitPos += n;
                buf <<= n;
                avail -= n;
                num = quickNum[code];
            } else {
                int n = 15;
                for (int k = quickBits + 1; k < 15; k++) {
                    if (bits < t.decodeLen[k]) {
                        n = k;
                        break;
                    }
                }
                bitPos += n;
                buf <<= n;
                avail -= n;
                int pos = t.decodePos[n] + ((bits - t.decodeLen[n - 1]) >> (16 - n));
                if (pos >= t.size) pos = 0;
                num = t.decodeNum[pos];
            }

            if (num < 256) {
                if (wp >= size) {
                    writePtr = wp;
                    throw new IOException("RAR5 data exceeds the declared size");
                }
                w[wpos] = (byte) num;
                wpos = (wpos + 1) & mask;
                wp++;
                continue;
            }

            if (num != 256) {
                /* Matches: decoded here with the local bit buffer. */
                int len;
                int dist = 0;
                if (num == 257) {
                    if (lastLen == 0) continue;
                    len = lastLen;
                    dist = distCache[0];
                } else {
                    int code;
                    if (num >= 262) {
                        code = num - 262;
                    } else {
                        int idx = num - 258;
                        dist = distCache[idx];
                        for (int i = idx; i > 0; i--) distCache[i] = distCache[i - 1];
                        distCache[0] = dist;
                        if (avail < 16) {
                            buf |= (loadBE32(b, nextByte) & 0xFFFFFFFFL) << (32 - avail);
                            avail += 32;
                            nextByte += 4;
                        }
                        int hs = huff(rd, (int) (buf >>> 48));
                        int hn = hs & 31;
                        buf <<= hn;
                        avail -= hn;
                        bitPos += hn;
                        code = hs >>> 5;
                    }

                    /* Length. */
                    if (code < 8) {
                        len = 2 + code;
                    } else {
                        int lbits = code / 4 - 1;
                        len = 2 + ((4 | (code & 3)) << lbits);
                        if (avail < 16) {
                            buf |= (loadBE32(b, nextByte) & 0xFFFFFFFFL) << (32 - avail);
                            avail += 32;
                            nextByte += 4;
                        }
                        len += (int) (buf >>> (64 - lbits));
                        buf <<= lbits;
                        avail -= lbits;
                        bitPos += lbits;
                    }

                    if (num >= 262) {
                        /* Distance. */
                        if (avail < 32) {
                            buf |= (loadBE32(b, nextByte) & 0xFFFFFFFFL) << (32 - avail);
                            avail += 32;
                            nextByte += 4;
                        }
                        int hs = huff(dd, (int) (buf >>> 48));
                        int hn = hs & 31;
                        buf <<= hn;
                        avail -= hn;
                        bitPos += hn;
                        int distSlot = hs >>> 5;
                        int dbits;
                        dist = 1;
                        if (distSlot < 4) {
                            dbits = 0;
                            dist += distSlot;
                        } else {
                            dbits = distSlot / 2 - 1;
                            dist += (2 | (distSlot & 1)) << dbits;
                        }
                        if (dbits > 0) {
                            if (avail < 32) {
                                buf |= (loadBE32(b, nextByte) & 0xFFFFFFFFL) << (32 - avail);
                                avail += 32;
                                nextByte += 4;
                            }
                            if (dbits >= 4) {
                                if (dbits > 4) {
                                    int add = (int) (buf >>> (68 - dbits)) << 4;
                                    buf <<= dbits - 4;
                                    avail -= dbits - 4;
                                    bitPos += dbits - 4;
                                    dist += add;
                                    if (avail < 16) {
                                        buf |= (loadBE32(b, nextByte) & 0xFFFFFFFFL) << (32 - avail);
                                        avail += 32;
                                        nextByte += 4;
                                    }
                                }
                                int ls = huff(ldd, (int) (buf >>> 48));
                                int ln = ls & 31;
                                buf <<= ln;
                                avail -= ln;
                                bitPos += ln;
                                int lowDist = ls >>> 5;
                                if (dist >= Integer.MAX_VALUE - lowDist - 1) throw new IOException("RAR5 distance overflow");
                                dist += lowDist;
                            } else {
                                dist += (int) (buf >>> (64 - dbits));
                                buf <<= dbits;
                                avail -= dbits;
                                bitPos += dbits;
                            }
                        }
                        if (dist > 0x100) {
                            len++;
                            if (dist > 0x2000) {
                                len++;
                                if (dist > 0x40000) len++;
                            }
                        }
                        distCache[3] = distCache[2];
                        distCache[2] = distCache[1];
                        distCache[1] = distCache[0];
                        distCache[0] = dist;
                    }
                    lastLen = len;
                }

                /* Copy, refusing to go past the declared size. */
                if (wp > size || len > size - wp) {
                    writePtr = wp;
                    throw new IOException("RAR5 data exceeds the declared size");
                }
                int src = (wpos - dist) & mask;
                if (wpos + len <= w.length && src + len <= w.length) {
                    if (dist >= len && len >= 64) {
                        System.arraycopy(w, src, w, wpos, len);
                    } else {
                        for (int i = 0; i < len; i++) w[wpos + i] = w[src + i];
                    }
                } else {
                    for (int i = 0; i < len; i++) w[(wpos + i) & mask] = w[(src + i) & mask];
                }
                wpos = (wpos + len) & mask;
                wp += len;
                continue;
            }

            /* Filter: hand the state back to the fields and use the general code. */
            this.bitPos = bitPos;
            bitBuf = buf;
            bitAvail = avail;
            bitNext = nextByte;
            writePtr = wp;
            parseFilter();
            stopAt = computeStopAt();
            bitPos = this.bitPos;
            buf = bitBuf;
            avail = bitAvail;
            nextByte = bitNext;
            wp = writePtr;
            wpos = (int) ((solidOffset + wp) & mask);
        }

        this.bitPos = bitPos;
        bitBuf = buf;
        bitAvail = avail;
        bitNext = nextByte;
        writePtr = wp;
    }

    /**
     * Decoding loop for large (segmented) windows: dictionaries above 1 GB
     * and the RAR 7.0 algorithm, whose distances can exceed 32 bits. It uses
     * the general bit reader and long positions; speed matters less here.
     */
    private void decodeBlockLarge() throws IOException {
        long stopAt = computeStopAt();
        final int endBitPos = (blkSize - 1) * 8 + lastByteBits;
        final long size = fileSize;
        final long winSize = windowSize;
        final int sm = segmentMask;
        final byte[][] segs = segments;

        while (true) {
            if (writePtr > stopAt) break;
            if (bitPos >= endBitPos) {
                blockFinished = true;
                break;
            }
            int num = decodeNumber(ld);
            if (num < 256) {
                if (writePtr >= size) throw new IOException("RAR5 data exceeds the declared size");
                long p = solidOffset + writePtr;
                segs[(int) (Math.floorMod(p, winSize) >>> SEGMENT_BITS)][(int) (p & sm)] = (byte) num;
                writePtr++;
                continue;
            }
            if (num == 256) {
                parseFilter();
                stopAt = computeStopAt();
                continue;
            }
            int len;
            long dist;
            if (num == 257) {
                if (lastLen == 0) continue;
                len = lastLen;
                dist = distCacheL[0];
            } else if (num < 262) {
                int idx = num - 258;
                dist = distCacheL[idx];
                for (int i = idx; i > 0; i--) distCacheL[i] = distCacheL[i - 1];
                distCacheL[0] = dist;
                len = decodeLength(decodeNumber(rd));
                lastLen = len;
            } else {
                len = decodeLength(num - 262);
                int slot = decodeNumber(dd);
                int dbits;
                dist = 1;
                if (slot < 4) {
                    dbits = 0;
                    dist += slot;
                } else {
                    dbits = slot / 2 - 1;
                    dist += (long) (2 | (slot & 1)) << dbits;
                }
                if (dbits > 0) {
                    if (dbits >= 4) {
                        if (dbits > 4) dist += readBitsLong(dbits - 4) << 4;
                        dist += decodeNumber(ldd);
                    } else {
                        dist += readConsumeBits(dbits);
                    }
                }
                if (dist > 0x100) {
                    len++;
                    if (dist > 0x2000) {
                        len++;
                        if (dist > 0x40000) len++;
                    }
                }
                distCacheL[3] = distCacheL[2];
                distCacheL[2] = distCacheL[1];
                distCacheL[1] = distCacheL[0];
                distCacheL[0] = dist;
                lastLen = len;
            }

            if (writePtr > size || len > size - writePtr) throw new IOException("RAR5 data exceeds the declared size");
            if (dist > winSize) throw new IOException("RAR5 distance exceeds the window");
            long dst = solidOffset + writePtr;
            long src = dst - dist;
            int dOff = (int) (dst & sm);
            int sOff = (int) (src & sm);
            byte[] dSeg = segs[(int) (Math.floorMod(dst, winSize) >>> SEGMENT_BITS)];
            byte[] sSeg = segs[(int) (Math.floorMod(src, winSize) >>> SEGMENT_BITS)];
            if (dist >= len && dOff + len <= dSeg.length && sOff + len <= sSeg.length) {
                System.arraycopy(sSeg, sOff, dSeg, dOff, len);
            } else {
                for (int i = 0; i < len; i++) {
                    long d = dst + i;
                    long q = src + i;
                    segs[(int) (Math.floorMod(d, winSize) >>> SEGMENT_BITS)][(int) (d & sm)] = segs[(int) (Math.floorMod(q, winSize) >>> SEGMENT_BITS)][(int) (q & sm)];
                }
            }
            writePtr += len;
        }
    }

    private int decodeLength(int code) throws IOException {
        if (code < 8) return 2 + code;
        int lbits = code / 4 - 1;
        return 2 + ((4 | (code & 3)) << lbits) + readConsumeBits(lbits);
    }

    /** Reads and consumes n bits (0..48). */
    private long readBitsLong(int n) throws IOException {
        long v = 0;
        while (n > 0) {
            int k = Math.min(n, 16);
            v = (v << k) | readConsumeBits(k);
            n -= k;
        }
        return v;
    }

    /**
     * Decodes one Huffman symbol from 16 left-aligned bits.
     *
     * @return (symbol &lt;&lt; 5) | code length
     */
    private static int huff(DecodeTable t, int bits) {
        bits &= 0xFFFE;
        if (bits < t.decodeLen[t.quickBits]) {
            int code = bits >>> (16 - t.quickBits);
            return (t.quickNum[code] << 5) | t.quickLen[code];
        }
        int n = 15;
        for (int k = t.quickBits + 1; k < 15; k++) {
            if (bits < t.decodeLen[k]) {
                n = k;
                break;
            }
        }
        int pos = t.decodePos[n] + ((bits - t.decodeLen[n - 1]) >> (16 - n));
        if (pos >= t.size) pos = 0;
        return (t.decodeNum[pos] << 5) | n;
    }

    private static int loadBE32(byte[] b, int i) {
        return ((b[i] & 0xFF) << 24) | ((b[i + 1] & 0xFF) << 16) | ((b[i + 2] & 0xFF) << 8) | (b[i + 3] & 0xFF);
    }

    private static long loadBE64(byte[] b, int i) {
        return ((long) loadBE32(b, i) << 32) | (loadBE32(b, i + 4) & 0xFFFFFFFFL);
    }
}
