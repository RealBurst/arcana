/*-
 * Copyright (c) 2003-2007 Tim Kientzle
 * Copyright (c) 2011 Andres Mejia
 * Copyright (c) 2026 Stephane BURY (Java port, solid archive support)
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
package be.stef.arcana.formats.rar.rar4.decompress;

import be.stef.arcana.formats.ppmd.Ppmd7;
import be.stef.arcana.formats.ppmd.RarRangeDecoder;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.CRC32;

import be.stef.arcana.formats.rar.rar4.Rar4Constants;
import be.stef.arcana.formats.rar.rar4.blocks.Rar4FileBlock;

/**
 * RAR 2.9 / 3.x (RAR4 archives, unpack version 29) unpacker: LZSS with
 * Huffman codes, standard filters, and PPMd variant H.
 *
 * <p>This class is a Java port of the RAR decompression code of libarchive
 * (libarchive/archive_read_support_format_rar.c, BSD 2-clause license,
 * written by Tim Kientzle and Andres Mejia). Solid archives, which libarchive
 * does not support, are handled here by keeping the window, the codes, the
 * filters and the PPMd model from one file to the next.</p>
 *
 * <p>Not thread safe: use one instance per thread.</p>
 */
public final class Rar4Unpacker implements Rar4Decompressor {

    /** Window size: the largest RAR 2.9/3.x dictionary (4 MB). */
    private static final int WINDOW_SIZE = 0x400000;
    private static final int WINDOW_MASK = WINDOW_SIZE - 1;

    /** Longest match, see the symbols >= 271 in expand(). */
    private static final int MAX_MATCH = 260;

    private static final int MAINCODE_SIZE = 299;
    private static final int OFFSETCODE_SIZE = 60;
    private static final int LOWOFFSETCODE_SIZE = 17;
    private static final int LENGTHCODE_SIZE = 28;
    private static final int HUFFMAN_TABLE_SIZE = MAINCODE_SIZE + OFFSETCODE_SIZE + LOWOFFSETCODE_SIZE + LENGTHCODE_SIZE;
    private static final int MAX_SYMBOL_LENGTH = 0xF;
    private static final int MAX_SYMBOLS = 20;

    /* Virtual machine memory layout */
    private static final int VM_MEMORY_SIZE = 0x40000;
    private static final int PROGRAM_WORK_SIZE = 0x3C000;
    private static final int PROGRAM_GLOBAL_SIZE = 0x2000;
    private static final int PROGRAM_SYSTEM_GLOBAL_ADDRESS = PROGRAM_WORK_SIZE;
    private static final int PROGRAM_SYSTEM_GLOBAL_SIZE = 0x40;
    private static final int PROGRAM_USER_GLOBAL_SIZE = PROGRAM_GLOBAL_SIZE - PROGRAM_SYSTEM_GLOBAL_SIZE;

    /* Fingerprints (length << 32 | CRC32) of the standard filter programs */
    private static final long FP_DELTA = 0x1D0E06077DL;
    private static final long FP_E8 = 0x35AD576887L;
    private static final long FP_E8E9 = 0x393CD7E57EL;
    private static final long FP_RGB = 0x951C2C5DC8L;
    private static final long FP_AUDIO = 0xD8BC85E701L;
    private static final long FP_ITANIUM = 0x783769893FL;

    private static final int[] LENGTH_BASES = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 10, 12, 14, 16, 20, 24, 28, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224 };
    private static final int[] LENGTH_BITS = { 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5 };
    private static final int[] OFFSET_BASES = { 0, 1, 2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 64, 96, 128, 192, 256, 384, 512, 768, 1024, 1536, 2048, 3072, 4096, 6144, 8192, 12288, 16384, 24576, 32768, 49152, 65536, 98304, 131072, 196608, 262144, 327680, 393216, 458752, 524288, 589824, 655360, 720896, 786432, 851968, 917504, 983040, 1048576, 1310720, 1572864, 1835008, 2097152, 2359296, 2621440, 2883584, 3145728, 3407872, 3670016, 3932160 };
    private static final int[] OFFSET_BITS = { 0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13, 14, 14, 15, 15, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18, 18 };
    private static final int[] SHORT_BASES = { 0, 4, 8, 16, 32, 64, 128, 192 };
    private static final int[] SHORT_BITS = { 2, 2, 3, 4, 5, 6, 6, 6 };

    /* ---------------------------------------------------------------- */
    /* Huffman code: binary tree plus a lookup table                     */
    /* ---------------------------------------------------------------- */

    private static final class HuffmanCode {
        int[] tree = new int[0];   /* 2 ints per node: branch 0, branch 1 */
        int numEntries;
        int minLength;
        int maxLength;
        int tableSize;
        int[] tableLength;         /* null until built */
        int[] tableValue;

        void clear() {
            numEntries = 0;
            tableLength = null;
            tableValue = null;
        }
    }

    private static final class ProgramCode {
        byte[] staticData;
        long fingerprint;
        int usageCount;
        int oldFilterLength;
        ProgramCode next;
    }

    private static final class Filter {
        ProgramCode prog;
        final int[] initialRegisters = new int[8];
        byte[] globalData;
        long blockStartPos;
        int blockLength;
        int filteredBlockAddress;
        int filteredBlockLength;
        Filter next;
    }

    /** Bit reader over a byte array (filter code). */
    private static final class MemoryBitReader {
        final byte[] bytes;
        final int length;
        int offset;
        long bits;
        int available;
        boolean atEof;

        MemoryBitReader(byte[] bytes, int length) {
            this.bytes = bytes;
            this.length = length;
        }

        int bits(int n) {
            if (n > available && (atEof || !fill(n))) return 0;
            available -= n;
            return (int) ((bits >>> available) & ((1L << n) - 1));
        }

        private boolean fill(int n) {
            while (available < n && offset < length) {
                bits = (bits << 8) | (bytes[offset++] & 0xFF);
                available += 8;
            }
            if (n > available) {
                atEof = true;
                return false;
            }
            return true;
        }

        int nextRarVmNumber() {
            switch (bits(2)) {
                case 0:
                    return bits(4);
                case 1: {
                    int val = bits(8);
                    if (val >= 16) return val;
                    return 0xFFFFFF00 | (val << 4) | bits(4);
                }
                case 2:
                    return bits(16);
                default:
                    return bits(32);
            }
        }
    }

    /* ---------------------------------------------------------------- */
    /* State kept between files of a solid archive                       */
    /* ---------------------------------------------------------------- */

    private byte[] window;
    private long position;          /* absolute LZSS position */
    private long written;           /* absolute position of the next byte to output */

    private final HuffmanCode mainCode = new HuffmanCode();
    private final HuffmanCode offsetCode = new HuffmanCode();
    private final HuffmanCode lowOffsetCode = new HuffmanCode();
    private final HuffmanCode lengthCode = new HuffmanCode();
    private final byte[] lengthTable = new byte[HUFFMAN_TABLE_SIZE];
    private boolean codesReady;
    private boolean startNewTable = true;

    private int lastLength;
    private int lastOffset;
    private final int[] oldOffset = new int[4];
    private int lastLowOffset;
    private int numLowOffsetRepeats;

    /* Filters */
    private ProgramCode progs;
    private Filter stack;
    private long filterStart = Long.MAX_VALUE;
    private int lastFilterNum;
    private byte[] vmMemory;

    /* PPMd */
    private boolean isPpmdBlock;
    private boolean ppmdValid;
    private boolean ppmdEod;
    private int ppmdEscape;
    private int dictionarySize;
    private Ppmd7 ppmd;
    private RarRangeDecoder rangeDecoder;

    private boolean nextIsSolid;

    /* ---------------------------------------------------------------- */
    /* State of the current file                                         */
    /* ---------------------------------------------------------------- */

    private OutputStream out;
    private long fileStart;
    private long fileEnd;
    private boolean endOfStream;    /* end-of-file marker seen in the data */

    /* Bit reader over the packed stream (MSB first) */
    private InputStream in;
    private final byte[] inBuf = new byte[64 * 1024];
    private int inPos;
    private int inLen;
    private long cache;
    private int cacheAvail;
    private int zeroPadBytes;

    @Override
    public boolean canHandle(int method, int version) {
        return method >= Rar4Constants.COMPRESS_METHOD_FASTEST && method <= Rar4Constants.COMPRESS_METHOD_BEST && version >= Rar4Constants.COMPRESS_VERSION_29;
    }

    @Override
    public void resetState(boolean isSolid) {
        nextIsSolid = isSolid;
    }

    @Override
    public void decompress(InputStream input, OutputStream output, Rar4FileBlock file) throws IOException {
        boolean solid = nextIsSolid && window != null;
        nextIsSolid = false;
        if (!solid) fullReset();

        in = input;
        out = output;
        inPos = 0;
        inLen = 0;
        cache = 0;
        cacheAvail = 0;
        zeroPadBytes = 0;
        endOfStream = false;
        ppmdEod = false;
        fileStart = position;
        written = position;
        fileEnd = position + file.getUnpackedSize();
        try {
            if (fileEnd > fileStart) {
                if (startNewTable || !codesReady && !ppmdValid) parseCodes();
                decodeFile();
            }
            if (isPpmdBlock) readPpmdEndOfFileMarker();
            else readEndOfFileMarker();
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
            long to = Math.min(Math.min(position, fileEnd), written + WINDOW_SIZE);
            if (to > written) writeWindow(written, to);
        } catch (IOException | RuntimeException ignored) {
            // the original error is reported
        }
    }

    private void fullReset() {
        if (window == null) window = new byte[WINDOW_SIZE];
        position = 0;
        written = 0;
        mainCode.clear();
        offsetCode.clear();
        lowOffsetCode.clear();
        lengthCode.clear();
        java.util.Arrays.fill(lengthTable, (byte) 0);
        codesReady = false;
        startNewTable = true;
        lastLength = 0;
        lastOffset = 0;
        oldOffset[0] = oldOffset[1] = oldOffset[2] = oldOffset[3] = 0;
        lastLowOffset = 0;
        numLowOffsetRepeats = 0;
        progs = null;
        stack = null;
        filterStart = Long.MAX_VALUE;
        lastFilterNum = 0;
        isPpmdBlock = false;
        ppmdValid = false;
        ppmdEscape = 2;
        ppmdEod = false;
        dictionarySize = 0;
    }

    /* ---------------------------------------------------------------- */
    /* Main loop                                                         */
    /* ---------------------------------------------------------------- */

    private void decodeFile() throws IOException {
        while (written < fileEnd) {
            if (stack != null && filterStart == written) {
                runFilters();
                continue;
            }

            long before = position;
            long beforeWritten = written;

            if (isPpmdBlock) {
                long end = written + WINDOW_SIZE - MAX_MATCH;
                if (filterStart < end) end = filterStart;
                if (fileEnd < end) end = fileEnd;
                decodePpmd(end);
            } else if (!endOfStream) {
                long end = written + WINDOW_SIZE - MAX_MATCH;
                if (filterStart < end) end = filterStart;
                if (fileEnd < end) end = fileEnd;
                if (position < end) expand(end);
            }

            if (position > fileEnd) throw new IOException("RAR4 data exceeds the declared size");
            long flushTo = Math.min(position, Math.min(filterStart, fileEnd));
            if (flushTo > written) writeWindow(written, flushTo);

            if (position == before && written == beforeWritten && !(stack != null && filterStart == written)) {
                throw new EOFException("Truncated RAR4 data: " + (written - fileStart) + " of " + (fileEnd - fileStart) + " bytes decoded");
            }
        }
    }

    /**
     * After the last byte of a file, the LZSS stream normally carries an
     * end-of-file marker (symbol 256 with a 0 bit) followed by one bit that
     * tells whether the next solid file starts with new Huffman tables.
     */
    private void readEndOfFileMarker() {
        if (endOfStream) return;
        if (!codesReady) return;
        try {
            if (!hasMoreRealBits(8)) return;
            int symbol = readNextSymbol(mainCode);
            if (symbol == 256) {
                ensure(2);
                boolean newFile = bits(1) == 0;
                consume(1);
                if (newFile) {
                    startNewTable = bits(1) != 0;
                    consume(1);
                }
            }
        } catch (IOException e) {
            /* No marker: keep the current state. */
        }
    }

    /**
     * In PPMd mode a file ends with the escape symbol followed by code 2.
     * The next solid file then starts with a new table header (PPMd flags,
     * possibly without a model reset).
     */
    private void readPpmdEndOfFileMarker() {
        startNewTable = true;
        if (ppmdEod || !ppmdValid) return;
        try {
            if (!hasMoreRealBits(8)) return;
            if (ppmd.decodeSymbol(rangeDecoder) == ppmdEscape && ppmd.decodeSymbol(rangeDecoder) == 2) ppmdEod = true;
        } catch (IOException e) {
            /* No marker: keep the current state. */
        }
    }
    private void writeWindow(long from, long to) throws IOException {
        int len = (int) (to - from);
        int start = (int) (from & WINDOW_MASK);
        int first = Math.min(len, WINDOW_SIZE - start);
        out.write(window, start, first);
        if (first < len) out.write(window, 0, len - first);
        written = to;
    }

    /* ---------------------------------------------------------------- */
    /* Bit reader                                                        */
    /* ---------------------------------------------------------------- */

    /** Makes at least n bits (n <= 57) available, padding with zero bytes after the end. */
    private void ensure(int n) throws IOException {
        while (cacheAvail < n) {
            if (inPos >= inLen) {
                inLen = readSome(inBuf);
                inPos = 0;
                if (inLen <= 0) {
                    inLen = 0;
                    if (++zeroPadBytes > 64) throw new EOFException("Truncated RAR4 data");
                    cache <<= 8;
                    cacheAvail += 8;
                    continue;
                }
            }
            cache = (cache << 8) | (inBuf[inPos++] & 0xFF);
            cacheAvail += 8;
        }
    }

    private int readSome(byte[] buf) throws IOException {
        int n = in.read(buf, 0, buf.length);
        while (n == 0) n = in.read(buf, 0, buf.length);
        return n;
    }

    /** True if at least n bits of real data (not padding) remain. */
    private boolean hasMoreRealBits(int n) throws IOException {
        if (inPos >= inLen) {
            inLen = readSome(inBuf);
            inPos = 0;
            if (inLen < 0) inLen = 0;
        }
        long real = (long) cacheAvail - zeroPadBytes * 8L + (long) (inLen - inPos) * 8L;
        return real >= n;
    }

    private int bits(int n) {
        return (int) ((cache >>> (cacheAvail - n)) & ((1L << n) - 1));
    }

    private void consume(int n) {
        cacheAvail -= n;
    }

    private int readBits(int n) throws IOException {
        ensure(n);
        int v = bits(n);
        cacheAvail -= n;
        return v;
    }

    private int readByte() throws IOException {
        return readBits(8);
    }

    /* ---------------------------------------------------------------- */
    /* Huffman codes                                                     */
    /* ---------------------------------------------------------------- */

    private void parseCodes() throws IOException {
        mainCode.clear();
        offsetCode.clear();
        lowOffsetCode.clear();
        lengthCode.clear();
        codesReady = false;

        /* Skip to the next byte */
        cacheAvail &= ~7;

        ensure(1);
        isPpmdBlock = bits(1) != 0;
        if (isPpmdBlock) {
            consume(1);
            int ppmdFlags = readBits(7);

            /* Memory is allocated in MB */
            if ((ppmdFlags & 0x20) != 0) {
                dictionarySize = (readBits(8) + 1) << 20;
            }
            /* Without flag 0x40 the escape symbol keeps its previous value (2 initially). */
            if ((ppmdFlags & 0x40) != 0) ppmdEscape = readBits(8);

            if ((ppmdFlags & 0x20) != 0) {
                int maxOrder = (ppmdFlags & 0x1F) + 1;
                if (maxOrder > 16) maxOrder = 16 + (maxOrder - 16) * 3;
                if (maxOrder == 1) throw new IOException("Invalid RAR4 PPMd order");
                if (dictionarySize == 0) throw new IOException("Invalid zero RAR4 PPMd memory size");

                if (dictionarySize < Ppmd7.MIN_MEM_SIZE || dictionarySize > Ppmd7.MAX_MEM_SIZE) throw new IOException("Invalid RAR4 PPMd memory size: " + dictionarySize);
                if (ppmd == null || ppmd.getSize() != dictionarySize) ppmd = new Ppmd7(dictionarySize);
                if ((ppmdFlags & 0x40) != 0) ppmd.setInitEsc(ppmdEscape);
                if (rangeDecoder == null) rangeDecoder = new RarRangeDecoder(this::readPpmdByte);
                if (!rangeDecoder.init()) throw new IOException("Unable to initialize the RAR4 PPMd range decoder");
                ppmd.init(maxOrder);
                ppmdValid = true;
            } else {
                if (!ppmdValid) throw new IOException("Invalid RAR4 PPMd sequence");
                if (!rangeDecoder.init()) throw new IOException("Unable to initialize the RAR4 PPMd range decoder");
            }
        } else {
            consume(1);

            /* Low-distance repeat state belongs to the current table. */
            lastLowOffset = 0;
            numLowOffsetRepeats = 0;

            /* Keep existing table flag */
            ensure(1);
            if (bits(1) == 0) java.util.Arrays.fill(lengthTable, (byte) 0);
            consume(1);

            byte[] bitLengths = new byte[MAX_SYMBOLS];
            for (int i = 0; i < MAX_SYMBOLS;) {
                bitLengths[i++] = (byte) readBits(4);
                if (bitLengths[i - 1] == 0xF) {
                    int zeroCount = readBits(4);
                    if (zeroCount != 0) {
                        i--;
                        for (int j = 0; j < zeroCount + 2 && i < MAX_SYMBOLS; j++) bitLengths[i++] = 0;
                    }
                }
            }

            HuffmanCode precode = new HuffmanCode();
            createCode(precode, bitLengths, 0, MAX_SYMBOLS, MAX_SYMBOL_LENGTH);

            for (int i = 0; i < HUFFMAN_TABLE_SIZE;) {
                int val = readNextSymbol(precode);
                if (val < 16) {
                    lengthTable[i] = (byte) ((lengthTable[i] + val) & 0xF);
                    i++;
                } else if (val < 18) {
                    if (i == 0) throw new IOException("Invalid RAR4 Huffman tables");
                    int n = val == 16 ? readBits(3) + 3 : readBits(7) + 11;
                    for (int j = 0; j < n && i < HUFFMAN_TABLE_SIZE; j++) {
                        lengthTable[i] = lengthTable[i - 1];
                        i++;
                    }
                } else {
                    int n = val == 18 ? readBits(3) + 3 : readBits(7) + 11;
                    for (int j = 0; j < n && i < HUFFMAN_TABLE_SIZE; j++) lengthTable[i++] = 0;
                }
            }

            createCode(mainCode, lengthTable, 0, MAINCODE_SIZE, MAX_SYMBOL_LENGTH);
            createCode(offsetCode, lengthTable, MAINCODE_SIZE, OFFSETCODE_SIZE, MAX_SYMBOL_LENGTH);
            createCode(lowOffsetCode, lengthTable, MAINCODE_SIZE + OFFSETCODE_SIZE, LOWOFFSETCODE_SIZE, MAX_SYMBOL_LENGTH);
            createCode(lengthCode, lengthTable, MAINCODE_SIZE + OFFSETCODE_SIZE + LOWOFFSETCODE_SIZE, LENGTHCODE_SIZE, MAX_SYMBOL_LENGTH);
            codesReady = true;
        }

        startNewTable = false;
    }

    private int readNextSymbol(HuffmanCode code) throws IOException {
        if (code.tableLength == null) makeTable(code);

        ensure(code.tableSize);
        int b = bits(code.tableSize);
        int length = code.tableLength[b];
        int value = code.tableValue[b];

        if (length < 0) throw new IOException("Invalid prefix code in RAR4 bitstream");
        if (length <= code.tableSize) {
            consume(length);
            return value;
        }

        consume(code.tableSize);
        int node = value;
        int[] tree = code.tree;
        while (tree[node * 2] != tree[node * 2 + 1]) {
            int bit = readBits(1);
            int nextNode = tree[node * 2 + bit];
            if (nextNode < 0) throw new IOException("Invalid prefix code in RAR4 bitstream");
            node = nextNode;
        }
        return tree[node * 2];
    }

    private void createCode(HuffmanCode code, byte[] lengths, int offset, int numSymbols, int maxLength) throws IOException {
        code.numEntries = 0;
        code.tableLength = null;
        code.tableValue = null;
        newNode(code);
        code.numEntries = 1;
        code.minLength = Integer.MAX_VALUE;
        code.maxLength = Integer.MIN_VALUE;
        int codeBits = 0;
        int symbolsLeft = numSymbols;
        for (int i = 1; i <= maxLength; i++) {
            for (int j = 0; j < numSymbols; j++) {
                if (lengths[offset + j] != i) continue;
                addValue(code, j, codeBits, i);
                codeBits++;
                if (--symbolsLeft <= 0) break;
            }
            if (symbolsLeft <= 0) break;
            codeBits <<= 1;
        }
    }

    private void addValue(HuffmanCode code, int value, int codeBits, int length) throws IOException {
        code.tableLength = null;
        code.tableValue = null;
        if (length > code.maxLength) code.maxLength = length;
        if (length < code.minLength) code.minLength = length;

        int lastNode = 0;
        for (int bitPos = length - 1; bitPos >= 0; bitPos--) {
            int bit = (codeBits >> bitPos) & 1;

            /* Leaf node check */
            if (code.tree[lastNode * 2] == code.tree[lastNode * 2 + 1]) throw new IOException("Invalid RAR4 Huffman code (prefix found)");

            /* Open branch check */
            if (code.tree[lastNode * 2 + bit] < 0) {
                newNode(code);
                code.tree[lastNode * 2 + bit] = code.numEntries++;
            }
            lastNode = code.tree[lastNode * 2 + bit];
        }

        if (!(code.tree[lastNode * 2] == -1 && code.tree[lastNode * 2 + 1] == -2)) throw new IOException("Invalid RAR4 Huffman code (prefix found)");

        /* Set leaf value */
        code.tree[lastNode * 2] = value;
        code.tree[lastNode * 2 + 1] = value;
    }

    private void newNode(HuffmanCode code) {
        if (code.tree.length < (code.numEntries + 1) * 2) {
            int entries = code.numEntries == 0 ? 256 : code.numEntries * 2;
            code.tree = java.util.Arrays.copyOf(code.tree, entries * 2);
        }
        code.tree[code.numEntries * 2] = -1;
        code.tree[code.numEntries * 2 + 1] = -2;
    }

    private void makeTable(HuffmanCode code) throws IOException {
        if (code.maxLength < code.minLength || code.maxLength > 10) code.tableSize = 10;
        else code.tableSize = code.maxLength;
        int size = 1 << code.tableSize;
        code.tableLength = new int[size];
        code.tableValue = new int[size];
        makeTableRecurse(code, 0, 0, 0, code.tableSize);
    }

    private void makeTableRecurse(HuffmanCode code, int node, int tableOffset, int depth, int maxDepth) throws IOException {
        if (node < 0 || node >= code.numEntries) throw new IOException("Invalid location in RAR4 Huffman tree");
        int currTableSize = 1 << (maxDepth - depth);
        if (code.tree[node * 2] == code.tree[node * 2 + 1]) {
            for (int i = 0; i < currTableSize; i++) {
                code.tableLength[tableOffset + i] = depth;
                code.tableValue[tableOffset + i] = code.tree[node * 2];
            }
        } else if (depth == maxDepth) {
            code.tableLength[tableOffset] = maxDepth + 1;
            code.tableValue[tableOffset] = node;
        } else {
            makeTableRecurse(code, code.tree[node * 2], tableOffset, depth + 1, maxDepth);
            makeTableRecurse(code, code.tree[node * 2 + 1], tableOffset + currTableSize / 2, depth + 1, maxDepth);
        }
    }

    /* ---------------------------------------------------------------- */
    /* LZSS                                                              */
    /* ---------------------------------------------------------------- */

    private void emitMatch(int offset, int length) {
        final byte[] w = window;
        int dst = (int) (position & WINDOW_MASK);
        int src = (dst - offset) & WINDOW_MASK;
        if (dst + length <= WINDOW_SIZE && src + length <= WINDOW_SIZE) {
            for (int i = 0; i < length; i++) w[dst + i] = w[src + i];
        } else {
            for (int i = 0; i < length; i++) w[(dst + i) & WINDOW_MASK] = w[(src + i) & WINDOW_MASK];
        }
        position += length;
    }

    private void expand(long end) throws IOException {
        if (filterStart < end) end = filterStart;

        while (true) {
            if (position >= end) return;
            if (isPpmdBlock) return;

            int symbol = readNextSymbol(mainCode);
            int offs;
            int len;

            if (symbol < 256) {
                window[(int) (position & WINDOW_MASK)] = (byte) symbol;
                position++;
                continue;
            } else if (symbol == 256) {
                ensure(1);
                boolean newFile = bits(1) == 0;
                consume(1);
                if (newFile) {
                    ensure(1);
                    startNewTable = bits(1) != 0;
                    consume(1);
                    endOfStream = true;
                    return;
                } else {
                    parseCodes();
                    continue;
                }
            } else if (symbol == 257) {
                readFilter();
                if (filterStart < end) end = filterStart;
                continue;
            } else if (symbol == 258) {
                if (lastLength == 0) continue;
                offs = lastOffset;
                len = lastLength;
            } else if (symbol <= 262) {
                int offsIndex = symbol - 259;
                offs = oldOffset[offsIndex];

                int lenSymbol = readNextSymbol(lengthCode);
                if (lenSymbol >= LENGTH_BASES.length) throw new IOException("Bad RAR4 data");
                len = LENGTH_BASES[lenSymbol] + 2;
                if (LENGTH_BITS[lenSymbol] > 0) len += readBits(LENGTH_BITS[lenSymbol]);

                for (int i = offsIndex; i > 0; i--) oldOffset[i] = oldOffset[i - 1];
                oldOffset[0] = offs;
            } else if (symbol <= 270) {
                offs = SHORT_BASES[symbol - 263] + 1;
                if (SHORT_BITS[symbol - 263] > 0) offs += readBits(SHORT_BITS[symbol - 263]);
                len = 2;
                for (int i = 3; i > 0; i--) oldOffset[i] = oldOffset[i - 1];
                oldOffset[0] = offs;
            } else {
                if (symbol - 271 >= LENGTH_BASES.length) throw new IOException("Bad RAR4 data");
                len = LENGTH_BASES[symbol - 271] + 3;
                if (LENGTH_BITS[symbol - 271] > 0) len += readBits(LENGTH_BITS[symbol - 271]);

                int offsSymbol = readNextSymbol(offsetCode);
                if (offsSymbol >= OFFSET_BASES.length) throw new IOException("Bad RAR4 data");
                offs = OFFSET_BASES[offsSymbol] + 1;
                if (OFFSET_BITS[offsSymbol] > 0) {
                    if (offsSymbol > 9) {
                        if (OFFSET_BITS[offsSymbol] > 4) offs += readBits(OFFSET_BITS[offsSymbol] - 4) << 4;
                        if (numLowOffsetRepeats > 0) {
                            numLowOffsetRepeats--;
                            offs += lastLowOffset;
                        } else {
                            int lowOffsetSymbol = readNextSymbol(lowOffsetCode);
                            if (lowOffsetSymbol == 16) {
                                numLowOffsetRepeats = 15;
                                offs += lastLowOffset;
                            } else {
                                offs += lowOffsetSymbol;
                                lastLowOffset = lowOffsetSymbol;
                            }
                        }
                    } else {
                        offs += readBits(OFFSET_BITS[offsSymbol]);
                    }
                }

                if (offs >= 0x40000) len++;
                if (offs >= 0x2000) len++;

                for (int i = 3; i > 0; i--) oldOffset[i] = oldOffset[i - 1];
                oldOffset[0] = offs;
            }

            lastOffset = offs;
            lastLength = len;
            emitMatch(offs, len);
        }
    }

    /* ---------------------------------------------------------------- */
    /* PPMd                                                              */
    /* ---------------------------------------------------------------- */

    private int readPpmdByte() throws IOException {
        return readByte();
    }

    private int decodePpmdSymbol() throws IOException {
        int sym = ppmd.decodeSymbol(rangeDecoder);
        if (sym < 0) throw new IOException("Invalid RAR4 PPMd symbol");
        return sym;
    }

    /**
     * Decodes PPMd symbols until {@code end} (filter start, window limit, file
     * end), or until a filter defined in the PPMd data starts before it.
     */
    private void decodePpmd(long end) throws IOException {
        while (position < end) {
            if (ppmdEod) {
                endOfStream = true;
                return;
            }
            int sym = decodePpmdSymbol();
            if (sym != ppmdEscape) {
                window[(int) (position & WINDOW_MASK)] = (byte) sym;
                position++;
                continue;
            }
            int code = decodePpmdSymbol();
            switch (code) {
                case 0:
                    startNewTable = true;
                    parseCodes();
                    if (!isPpmdBlock) return;
                    break;
                case 2:
                    ppmdEod = true;
                    break;
                case 3:
                    readPpmdFilter();
                    if (filterStart < end) end = filterStart;
                    break;
                case 4: {
                    int lzssOffset = 0;
                    for (int i = 2; i >= 0; i--) lzssOffset |= decodePpmdSymbol() << (i * 8);
                    int length = decodePpmdSymbol();
                    emitMatch(lzssOffset + 2, length + 32);
                    break;
                }
                case 5: {
                    int length = decodePpmdSymbol();
                    emitMatch(1, length + 4);
                    break;
                }
                default:
                    window[(int) (position & WINDOW_MASK)] = (byte) sym;
                    position++;
            }
        }
    }

    /* ---------------------------------------------------------------- */
    /* Filters                                                           */
    /* ---------------------------------------------------------------- */

    /** A filter defined in PPMd data (unrar ReadVMCodePPM): same layout as readFilter, bytes from the PPMd model. */
    private void readPpmdFilter() throws IOException {
        int flags = decodePpmdSymbol();
        int length = (flags & 0x07) + 1;
        if (length == 7) {
            length = decodePpmdSymbol() + 7;
        } else if (length == 8) {
            length = decodePpmdSymbol() << 8;
            length |= decodePpmdSymbol();
        }
        byte[] code = new byte[length];
        for (int i = 0; i < length; i++) code[i] = (byte) decodePpmdSymbol();
        parseFilter(code, length, flags);
    }

    private void readFilter() throws IOException {
        int flags = readByte();
        int length = (flags & 0x07) + 1;
        if (length == 7) {
            length = readByte() + 7;
        } else if (length == 8) {
            length = readByte() << 8;
            length |= readByte();
        }
        byte[] code = new byte[length];
        for (int i = 0; i < length; i++) code[i] = (byte) readByte();
        parseFilter(code, length, flags);
    }

    private void parseFilter(byte[] bytes, int length, int flags) throws IOException {
        MemoryBitReader br = new MemoryBitReader(bytes, length);

        int numProgs = 0;
        for (ProgramCode p = progs; p != null; p = p.next) numProgs++;

        int num;
        if ((flags & 0x80) != 0) {
            num = br.nextRarVmNumber();
            if (num == 0) {
                stack = null;
                progs = null;
                filterStart = Long.MAX_VALUE;
            } else {
                num--;
            }
            if (Integer.compareUnsigned(num, numProgs) > 0) throw new IOException("Invalid RAR4 filter");
            lastFilterNum = num;
        } else {
            num = lastFilterNum;
        }

        ProgramCode prog = progs;
        for (int i = 0; i < num && prog != null; i++) prog = prog.next;
        if (prog != null) prog.usageCount++;

        long blockStartPos = (br.nextRarVmNumber() & 0xFFFFFFFFL) + position;
        if ((flags & 0x40) != 0) blockStartPos += 258;
        int blockLength;
        if ((flags & 0x20) != 0) blockLength = br.nextRarVmNumber();
        else blockLength = prog != null ? prog.oldFilterLength : 0;

        if (blockLength < 0 || blockLength > WINDOW_SIZE) throw new IOException("Invalid RAR4 filter length");

        int[] registers = new int[8];
        registers[3] = PROGRAM_SYSTEM_GLOBAL_ADDRESS;
        registers[4] = blockLength;
        registers[5] = prog != null ? prog.usageCount : 0;
        registers[7] = VM_MEMORY_SIZE;

        if ((flags & 0x10) != 0) {
            int mask = br.bits(7);
            for (int i = 0; i < 7; i++) {
                if ((mask & (1 << i)) != 0) registers[i] = br.nextRarVmNumber();
            }
        }

        if (prog == null) {
            int len = br.nextRarVmNumber();
            if (len == 0 || Integer.compareUnsigned(len, 0x10000) > 0) throw new IOException("Invalid RAR4 filter program");
            byte[] bytecode = new byte[len];
            for (int i = 0; i < len; i++) bytecode[i] = (byte) br.bits(8);
            prog = compileProgram(bytecode, len);
            if (prog == null) throw new IOException("Invalid RAR4 filter program");
            if (progs == null) {
                progs = prog;
            } else {
                ProgramCode last = progs;
                while (last.next != null) last = last.next;
                last.next = prog;
            }
        }
        prog.oldFilterLength = blockLength;

        byte[] globalData = null;
        int globalDataLen = 0;
        if ((flags & 0x08) != 0) {
            globalDataLen = br.nextRarVmNumber();
            if (Integer.compareUnsigned(globalDataLen, PROGRAM_USER_GLOBAL_SIZE) > 0) throw new IOException("Invalid RAR4 filter data");
            globalData = new byte[globalDataLen + PROGRAM_SYSTEM_GLOBAL_SIZE];
            for (int i = 0; i < globalDataLen; i++) globalData[i + PROGRAM_SYSTEM_GLOBAL_SIZE] = (byte) br.bits(8);
        }

        if (br.atEof) throw new IOException("Truncated RAR4 filter");

        Filter filter = new Filter();
        filter.prog = prog;
        int gLen = Math.max(globalDataLen, PROGRAM_SYSTEM_GLOBAL_SIZE);
        filter.globalData = new byte[gLen];
        if (globalData != null) System.arraycopy(globalData, 0, filter.globalData, 0, Math.min(globalDataLen, gLen));
        System.arraycopy(registers, 0, filter.initialRegisters, 0, 8);
        filter.blockStartPos = blockStartPos;
        filter.blockLength = blockLength;

        for (int i = 0; i < 7; i++) writeLE32(filter.globalData, i * 4, registers[i]);
        writeLE32(filter.globalData, 0x1C, blockLength);
        writeLE32(filter.globalData, 0x20, 0);
        writeLE32(filter.globalData, 0x2C, prog.usageCount);

        if (stack == null) {
            stack = filter;
            filterStart = blockStartPos;
        } else {
            Filter last = stack;
            while (last.next != null) last = last.next;
            last.next = filter;
        }
    }

    private static ProgramCode compileProgram(byte[] bytes, int length) {
        int xor = 0;
        for (int i = 1; i < length; i++) xor ^= bytes[i];
        if (length == 0 || (xor & 0xFF) != (bytes[0] & 0xFF)) return null;

        MemoryBitReader br = new MemoryBitReader(bytes, length);
        br.offset = 1;

        ProgramCode prog = new ProgramCode();
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, length);
        prog.fingerprint = ((long) length << 32) | crc.getValue();

        if (br.bits(1) != 0) {
            int staticDataLen = br.nextRarVmNumber();
            if (Integer.compareUnsigned(staticDataLen, VM_MEMORY_SIZE) >= 0) return null;
            prog.staticData = new byte[staticDataLen + 1];
            for (int i = 0; i < prog.staticData.length; i++) prog.staticData[i] = (byte) br.bits(8);
        }
        return prog;
    }

    private void runFilters() throws IOException {
        Filter filter = stack;
        long start = filterStart;
        long end = start + filter.blockLength;

        /*
         * Decode the whole filtered block. A block may go past the end of the
         * file (the encoder does not shorten the last filter): only the bytes of
         * the file are decoded, the filter runs on the whole block as unrar and
         * 7-Zip do, and only the bytes of the file are written.
         */
        long limit = Math.min(end, fileEnd);
        filterStart = Long.MAX_VALUE;
        while (position < limit) {
            long before = position;
            boolean wasPpmd = isPpmdBlock;
            if (endOfStream) break;
            if (isPpmdBlock) decodePpmd(limit);
            else expand(limit);
            if (position == before && isPpmdBlock == wasPpmd) break; // no progress (a switch between LZ and PPMd is progress)
        }
        if (position < limit) throw new EOFException("Truncated RAR4 data in a filtered block");
        if (position > end + MAX_MATCH) throw new IOException("Bad RAR4 data: filter block was not decoded exactly");
        if (stack != filter) throw new IOException("Bad RAR4 data: filter stack changed");

        if (vmMemory == null) vmMemory = new byte[VM_MEMORY_SIZE + 4];
        if (filter.blockLength > VM_MEMORY_SIZE) throw new IOException("Bad RAR4 filter length");
        copyFromWindow(vmMemory, start, filter.blockLength);

        long filePos = start - fileStart;
        executeFilter(filter, filePos);

        int lastFilterAddress = filter.filteredBlockAddress;
        int lastFilterLength = filter.filteredBlockLength;
        stack = filter.next;

        /* Chained filters on the same block */
        while ((filter = stack) != null && filter.blockStartPos == start && filter.blockLength == lastFilterLength) {
            System.arraycopy(vmMemory, lastFilterAddress, vmMemory, 0, lastFilterLength);
            executeFilter(filter, filePos);
            lastFilterAddress = filter.filteredBlockAddress;
            lastFilterLength = filter.filteredBlockLength;
            stack = filter.next;
        }

        if (stack != null) {
            if (stack.blockStartPos < end) throw new IOException("Bad RAR4 data: overlapping filters");
            filterStart = stack.blockStartPos;
        }

        int length = (int) Math.min(lastFilterLength, fileEnd - start);
        out.write(vmMemory, lastFilterAddress, length);
        written = Math.min(end, fileEnd);
    }

    private void copyFromWindow(byte[] dst, long startPos, int length) {
        int windowOffs = (int) (startPos & WINDOW_MASK);
        int firstPart = WINDOW_SIZE - windowOffs;
        if (firstPart < length) {
            System.arraycopy(window, windowOffs, dst, 0, firstPart);
            System.arraycopy(window, 0, dst, firstPart, length - firstPart);
        } else {
            System.arraycopy(window, windowOffs, dst, 0, length);
        }
    }

    private void executeFilter(Filter filter, long pos) throws IOException {
        long fp = filter.prog.fingerprint;
        boolean ok;
        if (fp == FP_DELTA) ok = executeFilterDelta(filter);
        else if (fp == FP_E8) ok = executeFilterE8(filter, pos, false);
        else if (fp == FP_E8E9) ok = executeFilterE8(filter, pos, true);
        else if (fp == FP_RGB) ok = executeFilterRgb(filter);
        else if (fp == FP_AUDIO) ok = executeFilterAudio(filter);
        else if (fp == FP_ITANIUM) ok = executeFilterItanium(filter, pos);
        else throw new IOException("No support for this RAR4 VM program filter");
        if (!ok) throw new IOException("Bad RAR4 filter data");
    }

    /*
     * ITANIUM filter, written from the description of the transform in
     * bitplane/rar-research (doc/FILTER_TRANSFORMS.md, section 6): in each
     * 16-byte bundle whose template selects branch slots, the 20-bit offset
     * of every branch instruction (opcode 5) is reduced by the bundle index.
     */
    private static final byte[] ITANIUM_MASKS = { 4, 4, 6, 6, 0, 0, 7, 7, 4, 4, 0, 0, 4, 4, 0, 0 };

    private boolean executeFilterItanium(Filter filter, long pos) {
        int length = filter.initialRegisters[4];
        if (length < 0 || length > PROGRAM_WORK_SIZE) return false;
        byte[] m = vmMemory;
        int bundleIndex = (int) (pos >>> 4);
        for (int p = 0; p + 21 < length; p += 16, bundleIndex++) {
            int template = (m[p] & 0x1F) - 0x10;
            if (template < 0) continue;
            int mask = ITANIUM_MASKS[template];
            if (mask == 0) continue;
            for (int slot = 0; slot < 3; slot++) {
                if ((mask & (1 << slot)) == 0) continue;
                int start = slot * 41 + 5;
                if (itaniumGetBits(m, p, start + 37, 4) != 5) continue;
                int offset = itaniumGetBits(m, p, start + 13, 20);
                itaniumSetBits(m, p, (offset - bundleIndex) & 0xFFFFF, start + 13, 20);
            }
        }
        filter.filteredBlockAddress = 0;
        filter.filteredBlockLength = length;
        return true;
    }

    private static int itaniumGetBits(byte[] m, int base, int bitPos, int count) {
        int i = base + (bitPos >>> 3);
        int v = (m[i] & 0xFF) | ((m[i + 1] & 0xFF) << 8) | ((m[i + 2] & 0xFF) << 16) | ((m[i + 3] & 0xFF) << 24);
        return (v >>> (bitPos & 7)) & (int) ((1L << count) - 1);
    }

    private static void itaniumSetBits(byte[] m, int base, int value, int bitPos, int count) {
        int i = base + (bitPos >>> 3);
        int shift = bitPos & 7;
        int andMask = ~((int) ((1L << count) - 1) << shift);
        int v = (m[i] & 0xFF) | ((m[i + 1] & 0xFF) << 8) | ((m[i + 2] & 0xFF) << 16) | ((m[i + 3] & 0xFF) << 24);
        v = (v & andMask) | (value << shift);
        m[i] = (byte) v;
        m[i + 1] = (byte) (v >>> 8);
        m[i + 2] = (byte) (v >>> 16);
        m[i + 3] = (byte) (v >>> 24);
    }

    private boolean executeFilterDelta(Filter filter) {
        int length = filter.initialRegisters[4];
        int numChannels = filter.initialRegisters[0];
        if (length < 0 || length > PROGRAM_WORK_SIZE / 2 || numChannels <= 0 || numChannels > 128) return false;

        byte[] m = vmMemory;
        int src = 0;
        int dst = length;
        for (int i = 0; i < numChannels; i++) {
            int lastByte = 0;
            for (int idx = i; idx < length; idx += numChannels) {
                if (src >= dst) return false;
                lastByte = (lastByte - m[src++]) & 0xFF;
                m[dst + idx] = (byte) lastByte;
            }
        }
        filter.filteredBlockAddress = length;
        filter.filteredBlockLength = length;
        return true;
    }

    private boolean executeFilterE8(Filter filter, long pos, boolean e9also) {
        int length = filter.initialRegisters[4];
        final int fileSize = 0x1000000;
        if (length < 0 || length > PROGRAM_WORK_SIZE || length <= 4) return false;

        byte[] m = vmMemory;
        for (int i = 0; i <= length - 5; i++) {
            int b = m[i] & 0xFF;
            if (b == 0xE8 || (e9also && b == 0xE9)) {
                long currPos = (pos + i + 1) & 0xFFFFFFFFL;
                int address = readLE32(m, i + 1);
                if (address < 0 && currPos >= ((~address + 1) & 0xFFFFFFFFL)) {
                    writeLE32(m, i + 1, address + fileSize);
                } else if (address >= 0 && address < fileSize) {
                    writeLE32(m, i + 1, (int) (address - currPos));
                }
                i += 4;
            }
        }
        filter.filteredBlockAddress = 0;
        filter.filteredBlockLength = length;
        return true;
    }

    private boolean executeFilterRgb(Filter filter) {
        int stride = filter.initialRegisters[0];
        int byteOffset = filter.initialRegisters[1];
        int blockLength = filter.initialRegisters[4];
        if (blockLength < 3 || blockLength > PROGRAM_WORK_SIZE / 2 || stride < 0 || stride > blockLength || byteOffset < 0 || byteOffset > 2) return false;

        byte[] m = vmMemory;
        int src = 0;
        int dst = blockLength;
        for (int i = 0; i < 3; i++) {
            int b = 0;
            int prev = dst + i - stride;
            for (int j = i; j < blockLength; j += 3) {
                if (src >= dst) return false;
                if (prev >= dst) {
                    int p0 = m[prev] & 0xFF;
                    int p3 = m[prev + 3] & 0xFF;
                    int delta1 = Math.abs(p3 - p0);
                    int delta2 = Math.abs(b - p0);
                    int delta3 = Math.abs(p3 - p0 + b - p0);
                    if (delta1 > delta2 || delta1 > delta3) b = delta2 <= delta3 ? p3 : p0;
                }
                b = (b - m[src++]) & 0xFF;
                m[dst + j] = (byte) b;
                prev += 3;
            }
        }
        for (int i = byteOffset; i < blockLength - 2; i += 3) {
            m[dst + i] = (byte) (m[dst + i] + m[dst + i + 1]);
            m[dst + i + 2] = (byte) (m[dst + i + 2] + m[dst + i + 1]);
        }
        filter.filteredBlockAddress = blockLength;
        filter.filteredBlockLength = blockLength;
        return true;
    }

    private boolean executeFilterAudio(Filter filter) {
        int length = filter.initialRegisters[4];
        int numChannels = filter.initialRegisters[0];
        if (length < 0 || length > PROGRAM_WORK_SIZE / 2 || numChannels <= 0 || numChannels > 128) return false;

        byte[] m = vmMemory;
        int src = 0;
        int dst = length;
        for (int i = 0; i < numChannels; i++) {
            int[] weight = new int[5];
            int[] delta = new int[4];
            int lastDelta = 0;
            int[] error = new int[11];
            int count = 0;
            int lastByte = 0;
            for (int j = i; j < length; j += numChannels) {
                if (src >= dst) return false;
                int d = m[src++];                      /* signed */
                delta[2] = delta[1];
                delta[1] = (short) (lastDelta - delta[0]);
                delta[0] = lastDelta;
                int predByte = ((8 * lastByte + weight[0] * delta[0] + weight[1] * delta[1] + weight[2] * delta[2]) >> 3) & 0xFF;
                int b = (predByte - d) & 0xFF;
                int predError = d * 8;
                error[0] += Math.abs(predError);
                error[1] += Math.abs(predError - delta[0]);
                error[2] += Math.abs(predError + delta[0]);
                error[3] += Math.abs(predError - delta[1]);
                error[4] += Math.abs(predError + delta[1]);
                error[5] += Math.abs(predError - delta[2]);
                error[6] += Math.abs(predError + delta[2]);
                lastDelta = (byte) (b - lastByte);
                lastByte = b;
                m[dst + j] = (byte) b;
                if ((count++ & 0x1F) == 0) {
                    int idx = 0;
                    for (int k = 1; k < 7; k++) {
                        if (error[k] < error[idx]) idx = k;
                    }
                    java.util.Arrays.fill(error, 0);
                    switch (idx) {
                        case 1: if (weight[0] >= -16) weight[0]--; break;
                        case 2: if (weight[0] < 16) weight[0]++; break;
                        case 3: if (weight[1] >= -16) weight[1]--; break;
                        case 4: if (weight[1] < 16) weight[1]++; break;
                        case 5: if (weight[2] >= -16) weight[2]--; break;
                        case 6: if (weight[2] < 16) weight[2]++; break;
                        default: break;
                    }
                }
            }
        }
        filter.filteredBlockAddress = length;
        filter.filteredBlockLength = length;
        return true;
    }

    private static int readLE32(byte[] b, int i) {
        return (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8) | ((b[i + 2] & 0xFF) << 16) | ((b[i + 3] & 0xFF) << 24);
    }

    private static void writeLE32(byte[] b, int i, int v) {
        b[i] = (byte) v;
        b[i + 1] = (byte) (v >>> 8);
        b[i + 2] = (byte) (v >>> 16);
        b[i + 3] = (byte) (v >>> 24);
    }
}
