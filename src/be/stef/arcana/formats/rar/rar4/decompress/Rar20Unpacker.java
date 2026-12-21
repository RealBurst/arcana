/*
 * Java port of KaitoKit Sources/KaitoKit/Codecs/RAR/RAR20Decoder.swift
 * (https://github.com/shunnag/kaitokit), MIT License:
 *
 * Copyright (c) 2026 shunnag
 * Copyright (c) 2026 Stephane BURY (Java port)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package be.stef.arcana.formats.rar.rar4.decompress;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import be.stef.arcana.formats.rar.rar4.blocks.Rar4FileBlock;

/**
 * RAR 2.0 unpacker (unpack versions 20 and 26): LZ77 with static Huffman
 * tables, 1 MB window, and the multimedia (audio) mode.
 */
public class Rar20Unpacker implements Rar4Decompressor {

    private static final int WINDOW_SIZE = 1 << 20;
    private static final int WINDOW_MASK = WINDOW_SIZE - 1;
    private static final int MAIN_COUNT = 298;
    private static final int DIST_COUNT = 48;
    private static final int LEN_COUNT = 28;
    private static final int LEVEL_COUNT = 19;
    private static final int COMBINED_COUNT = MAIN_COUNT + DIST_COUNT + LEN_COUNT;
    private static final int AUDIO_COUNT = 257;
    private static final int MAX_TABLE = 1028;

    private static final int[] LENGTH_BASES = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 10, 12, 14, 16, 20, 24, 28, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224 };
    private static final int[] LENGTH_BITS = { 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5 };
    private static final int[] DIST_BASES = { 0, 1, 2, 3, 4, 6, 8, 12, 16, 24, 32, 48, 64, 96, 128, 192, 256, 384, 512, 768, 1024, 1536, 2048, 3072, 4096, 6144, 8192, 12288, 16384, 24576, 32768, 49152, 65536, 98304, 131072, 196608, 262144, 327680, 393216, 458752, 524288, 589824, 655360, 720896, 786432, 851968, 917504, 983040 };
    private static final int[] DIST_BITS = { 0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13, 14, 14, 15, 15, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16, 16 };
    private static final int[] SHORT_BASES = { 0, 4, 8, 16, 32, 64, 128, 192 };
    private static final int[] SHORT_BITS = { 2, 2, 3, 4, 5, 6, 6, 6 };

    /* Solid state */
    private byte[] window;
    private long pos;
    private final int[] oldDist = new int[4];
    private int oldDistPtr;
    private int lastDist;
    private int lastLength;
    private final byte[] prevLengths = new byte[MAX_TABLE];
    private final Huffman mainTable = new Huffman();
    private final Huffman distTable = new Huffman();
    private final Huffman lenTable = new Huffman();
    private final Huffman levelTable = new Huffman();
    private final Huffman[] audioTables = { new Huffman(), new Huffman(), new Huffman(), new Huffman() };
    private final AudioChannel[] audio = { new AudioChannel(), new AudioChannel(), new AudioChannel(), new AudioChannel() };
    private int channelDelta;
    private int currentChannel;
    private boolean tablesRead;
    private int audioChannels;

    /* Per file */
    private final MsbBitReader bits = new MsbBitReader();
    private OutputStream out;
    private long flushed;
    private int pendingDist;
    private int pendingLength;

    private boolean nextIsSolid;

    @Override
    public boolean canHandle(int compressionMethod, int compressionVersion) {
        return compressionMethod >= 0x31 && compressionMethod <= 0x35 && (compressionVersion == 20 || compressionVersion == 26);
    }

    @Override
    public void resetState(boolean isSolid) {
        nextIsSolid = isSolid;
    }

    private void fullReset() {
        if (window == null) window = new byte[WINDOW_SIZE];
        else java.util.Arrays.fill(window, 0, (int) Math.min(pos, (long) WINDOW_SIZE), (byte) 0);
        pos = 0;
        oldDist[0] = oldDist[1] = oldDist[2] = oldDist[3] = 0;
        oldDistPtr = 0;
        lastDist = 0;
        lastLength = 0;
        java.util.Arrays.fill(prevLengths, (byte) 0);
        for (AudioChannel a : audio) a.reset();
        channelDelta = 0;
        currentChannel = 0;
        tablesRead = false;
        audioChannels = 0;
    }

    @Override
    public void decompress(InputStream input, OutputStream output, Rar4FileBlock file) throws IOException {
        boolean solid = nextIsSolid && window != null;
        nextIsSolid = false;
        if (!solid) fullReset();
        long size = file.getUnpackedSize();
        long end = pos + size;
        bits.reset(input);
        out = output;
        flushed = pos;
        pendingLength = 0;
        try {
            if (size > 0 && (!solid || !tablesRead)) readTables();
            decode(end);
            flush();
        } finally {
            bits.release();
            out = null;
        }
    }

    /* ---------------------------------------------------------------- */
    /* Output                                                            */
    /* ---------------------------------------------------------------- */

    private void flush() throws IOException {
        while (flushed < pos) {
            int start = (int) flushed & WINDOW_MASK;
            int n = (int) Math.min(pos - flushed, WINDOW_SIZE - start);
            out.write(window, start, n);
            flushed += n;
        }
    }

    private void appendMatch(int distance, int length) throws IOException {
        if (distance <= 0 || length <= 0) throw new IOException("Invalid RAR 2.0 match");
        oldDist[oldDistPtr] = distance;
        oldDistPtr = (oldDistPtr + 1) & 3;
        lastDist = distance;
        lastLength = length;
        pendingDist = distance;
        pendingLength = length;
    }

    /* ---------------------------------------------------------------- */
    /* Decoding                                                          */
    /* ---------------------------------------------------------------- */

    private void decode(long end) throws IOException {
        final byte[] win = window;
        while (pos < end) {
            if (pos - flushed >= WINDOW_SIZE - 0x1000) flush();
            if (pendingLength > 0) {
                /* A distance before the start of the data reads zeros, like UnRAR. */
                int n = (int) Math.min(pendingLength, Math.min(end - pos, 0x1000));
                pendingLength -= n;
                long p = pos;
                long src = p - pendingDist;
                for (int i = 0; i < n; i++) win[(int) (p + i) & WINDOW_MASK] = win[(int) (src + i) & WINDOW_MASK];
                pos = p + n;
                continue;
            }
            if (audioChannels > 0) {
                int channel = currentChannel;
                boolean newTables = false;
                while (pos < end && pos - flushed < WINDOW_SIZE - 0x1000) {
                    int number = audioTables[channel].decode(bits);
                    if (number == 256) {
                        newTables = true;
                        break;
                    }
                    win[(int) pos & WINDOW_MASK] = decodeAudio(number, audio[channel]);
                    pos++;
                    channel = channel + 1 == audioChannels ? 0 : channel + 1;
                }
                currentChannel = channel;
                if (newTables) readTables();
                continue;
            }
            int number = mainTable.decode(bits);
            if (number < 256) {
                win[(int) pos & WINDOW_MASK] = (byte) number;
                pos++;
            } else if (number == 256) {
                if (lastDist <= 0 || lastLength <= 0) throw new IOException("RAR 2.0 repeat match has no previous match");
                appendMatch(lastDist, lastLength);
            } else if (number <= 260) {
                int distance = oldDist[(oldDistPtr - (number - 256)) & 3];
                int lengthNumber = lenTable.decode(bits);
                int length = LENGTH_BASES[lengthNumber] + 2 + bits.read(LENGTH_BITS[lengthNumber]);
                if (distance >= 0x101) length++;
                if (distance >= 0x2000) length++;
                if (distance >= 0x40000) length++;
                appendMatch(distance, length);
            } else if (number <= 268) {
                int index = number - 261;
                int distance = SHORT_BASES[index] + 1 + bits.read(SHORT_BITS[index]);
                appendMatch(distance, 2);
            } else if (number == 269) {
                readTables();
            } else if (number <= 297) {
                int index = number - 270;
                int length = LENGTH_BASES[index] + 3 + bits.read(LENGTH_BITS[index]);
                int distanceNumber = distTable.decode(bits);
                int distance = DIST_BASES[distanceNumber] + 1 + bits.read(DIST_BITS[distanceNumber]);
                if (distance >= 0x2000) length++;
                if (distance >= 0x40000) length++;
                appendMatch(distance, length);
            } else {
                throw new IOException("Invalid RAR 2.0 main symbol " + number);
            }
        }
    }

    private void readTables() throws IOException {
        int field = bits.peek(16);
        bits.skip(2);
        boolean keepPrevious = (field & 0x4000) != 0;
        boolean isAudio = (field & 0x8000) != 0;
        int channels = isAudio ? ((field >> 12) & 3) + 1 : 1;
        int tableSize = isAudio ? channels * AUDIO_COUNT : COMBINED_COUNT;
        if (isAudio) {
            bits.skip(2);
            if (currentChannel >= channels) currentChannel = 0;
        }
        audioChannels = isAudio ? channels : 0;
        if (!keepPrevious) java.util.Arrays.fill(prevLengths, (byte) 0);
        byte[] levelLengths = new byte[LEVEL_COUNT];
        for (int i = 0; i < LEVEL_COUNT; i++) levelLengths[i] = (byte) bits.read(4);
        levelTable.build(levelLengths, 0, LEVEL_COUNT, true);
        int index = 0;
        while (index < tableSize) {
            int symbol = levelTable.decode(bits);
            if (symbol <= 15) {
                prevLengths[index] = (byte) ((prevLengths[index] + symbol) & 0x0f);
                index++;
            } else if (symbol == 16) {
                if (index == 0) throw new IOException("RAR 2.0 length repeat has no predecessor");
                int run = bits.read(2) + 3;
                if (run > tableSize - index) throw new IOException("RAR 2.0 length repeat exceeds the table");
                byte repeated = prevLengths[index - 1];
                for (int i = 0; i < run; i++) prevLengths[index++] = repeated;
            } else if (symbol == 17 || symbol == 18) {
                int run = symbol == 17 ? bits.read(3) + 3 : bits.read(7) + 11;
                if (run > tableSize - index) throw new IOException("RAR 2.0 zero run exceeds the table");
                for (int i = 0; i < run; i++) prevLengths[index++] = 0;
            } else {
                throw new IOException("Invalid RAR 2.0 level symbol " + symbol);
            }
        }
        if (isAudio) {
            for (int c = 0; c < channels; c++) audioTables[c].build(prevLengths, c * AUDIO_COUNT, AUDIO_COUNT, true);
        } else {
            mainTable.build(prevLengths, 0, MAIN_COUNT, true);
            distTable.build(prevLengths, MAIN_COUNT, DIST_COUNT, false);
            lenTable.build(prevLengths, MAIN_COUNT + DIST_COUNT, LEN_COUNT, false);
        }
        tablesRead = true;
    }

    /* ---------------------------------------------------------------- */
    /* Audio mode                                                        */
    /* ---------------------------------------------------------------- */

    private static final class AudioChannel {
        final short[] k = new short[8];
        final short[] f = new short[8];
        short lastDelta;
        short lastChar;
        int byteCount;
        final int[] dif = new int[16];

        void reset() {
            java.util.Arrays.fill(k, (short) 0);
            java.util.Arrays.fill(f, (short) 0);
            lastDelta = 0;
            lastChar = 0;
            byteCount = 0;
            java.util.Arrays.fill(dif, 0);
        }
    }

    private byte decodeAudio(int delta, AudioChannel v) {
        v.byteCount = (v.byteCount + 1) & 0xff;
        short f0 = v.lastDelta;
        short f1 = (short) (v.lastDelta - v.f[0]);
        short f2 = v.f[1];
        short f3 = v.f[2];
        short f4 = (short) channelDelta;
        short[] f = v.f;
        f[0] = f0;
        f[1] = f1;
        f[2] = f2;
        f[3] = f3;
        f[4] = f4;
        f[5] = 0;
        f[6] = 0;
        f[7] = 0;
        short sum = 0;
        for (int i = 0; i < 8; i++) sum = (short) (sum + (short) (v.k[i] * f[i]));
        short prediction = (short) ((short) (8 * v.lastChar) + sum);
        short decoded = (short) (((short) ((prediction >> 3) - delta)) & 0xff);
        short error = (short) (((byte) delta) << 3);
        for (int i = 0; i < 8; i++) {
            short lo = (short) (error - f[i]);
            short hi = (short) (error + f[i]);
            v.dif[i] = (v.dif[i] + (Math.abs((int) lo) & 0xffff)) & 0xffff;
            v.dif[i + 8] = (v.dif[i + 8] + (Math.abs((int) hi) & 0xffff)) & 0xffff;
        }
        short nextDelta = (byte) (decoded - v.lastChar);
        channelDelta = nextDelta;
        v.lastDelta = nextDelta;
        v.lastChar = decoded;
        if ((v.byteCount & 0x1f) == 0) {
            int minimum = v.dif[5];
            int winner = 0;
            for (int i = 0; i < 5; i++) {
                if (v.dif[i] < minimum) {
                    minimum = v.dif[i];
                    winner = 2 * i + 1;
                }
                if (v.dif[i + 8] < minimum) {
                    minimum = v.dif[i + 8];
                    winner = 2 * i + 2;
                }
            }
            java.util.Arrays.fill(v.dif, 0);
            if (winner > 0) {
                int index = (winner - 1) / 2;
                if ((winner & 1) == 1) {
                    if (v.k[index] >= -16) v.k[index]--;
                } else if (v.k[index] < 16) {
                    v.k[index]++;
                }
            }
        }
        return (byte) decoded;
    }

    /* ---------------------------------------------------------------- */
    /* Canonical Huffman table (10-bit primary lookup)                   */
    /* ---------------------------------------------------------------- */

    private static final class Huffman {
        private static final int PRIMARY_BITS = 10;
        private static final int PRIMARY_COUNT = 1 << PRIMARY_BITS;

        private final int[] primary = new int[PRIMARY_COUNT];
        private final int[] counts = new int[16];
        private final int[] firstCodes = new int[16];
        private final int[] firstSymbols = new int[16];
        private int[] symbols = new int[0];

        void build(byte[] lengths, int off, int n, boolean requireSymbol) throws IOException {
            java.util.Arrays.fill(counts, 0);
            int populated = 0;
            for (int i = 0; i < n; i++) {
                int len = lengths[off + i];
                if (len > 15) throw new IOException("RAR 2.0 Huffman length exceeds 15");
                if (len > 0) {
                    counts[len]++;
                    populated++;
                }
            }
            if (populated == 0 && requireSymbol) throw new IOException("RAR 2.0 Huffman table is empty");
            int available = 1;
            for (int len = 1; len <= 15; len++) {
                available = (available << 1) - counts[len];
                if (available < 0) throw new IOException("RAR 2.0 oversubscribed Huffman table");
            }
            int code = 0;
            int index = 0;
            counts[0] = 0;
            for (int len = 1; len <= 15; len++) {
                code = (code + counts[len - 1]) << 1;
                firstCodes[len] = code;
                firstSymbols[len] = index;
                index += counts[len];
            }
            int[] nextCodes = firstCodes.clone();
            int[] nextSymbols = firstSymbols.clone();
            if (symbols.length < populated) symbols = new int[populated];
            java.util.Arrays.fill(primary, 0);
            for (int symbol = 0; symbol < n; symbol++) {
                int len = lengths[off + symbol];
                if (len == 0) continue;
                int canonical = nextCodes[len];
                if (canonical >= 1 << len) throw new IOException("Invalid RAR 2.0 canonical Huffman code");
                symbols[nextSymbols[len]++] = symbol;
                nextCodes[len]++;
                if (len <= PRIMARY_BITS) {
                    int first = canonical << (PRIMARY_BITS - len);
                    int reps = 1 << (PRIMARY_BITS - len);
                    int record = (len << 16) | (symbol + 1);
                    java.util.Arrays.fill(primary, first, first + reps, record);
                }
            }
        }

        int decode(MsbBitReader bits) throws IOException {
            int record = primary[bits.peek(PRIMARY_BITS)];
            if (record != 0) {
                bits.skip(record >>> 16);
                return (record & 0xffff) - 1;
            }
            int prefix = bits.peek(15);
            for (int len = PRIMARY_BITS + 1; len <= 15; len++) {
                int code = prefix >> (15 - len);
                int relative = code - firstCodes[len];
                if (relative >= 0 && relative < counts[len]) {
                    bits.skip(len);
                    return symbols[firstSymbols[len] + relative];
                }
            }
            bits.skip(15);
            throw new IOException("Invalid RAR 2.0 Huffman code");
        }
    }
}
