/*
 * Java port of KaitoKit Sources/KaitoKit/Codecs/RAR/RAR15Decoder.swift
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
 * RAR 1.5 unpacker (unpack version 15): adaptive Huffman coding with LZ77,
 * 64 KB window.
 */
public class Rar15Unpacker implements Rar4Decompressor {

    private static final int WINDOW_SIZE = 1 << 16;
    private static final int WINDOW_MASK = WINDOW_SIZE - 1;

    private static final int[] DEC_L1 = { 0x8000, 0xa000, 0xc000, 0xd000, 0xe000, 0xea00, 0xee00, 0xf000, 0xf200, 0xf200, 0xffff };
    private static final int[] POS_L1 = { 0, 0, 0, 2, 3, 5, 7, 11, 16, 20, 24, 32, 32 };
    private static final int[] DEC_L2 = { 0xa000, 0xc000, 0xd000, 0xe000, 0xea00, 0xee00, 0xf000, 0xf200, 0xf240, 0xffff };
    private static final int[] POS_L2 = { 0, 0, 0, 0, 5, 7, 9, 13, 18, 22, 26, 34, 36 };
    private static final int[] DEC_HF0 = { 0x8000, 0xc000, 0xe000, 0xf200, 0xf200, 0xf200, 0xf200, 0xf200, 0xffff };
    private static final int[] POS_HF0 = { 0, 0, 0, 0, 0, 8, 16, 24, 33, 33, 33, 33, 33 };
    private static final int[] DEC_HF1 = { 0x2000, 0xc000, 0xe000, 0xf000, 0xf200, 0xf200, 0xf7e0, 0xffff };
    private static final int[] POS_HF1 = { 0, 0, 0, 0, 0, 0, 4, 44, 60, 76, 80, 80, 127 };
    private static final int[] DEC_HF2 = { 0x1000, 0x2400, 0x8000, 0xc000, 0xfa00, 0xffff, 0xffff, 0xffff };
    private static final int[] POS_HF2 = { 0, 0, 0, 0, 0, 0, 2, 7, 53, 117, 233, 0, 0 };
    private static final int[] DEC_HF3 = { 0x0800, 0x2400, 0xee00, 0xfe80, 0xffff, 0xffff, 0xffff };
    private static final int[] POS_HF3 = { 0, 0, 0, 0, 0, 0, 0, 2, 16, 218, 251, 0, 0 };
    private static final int[] DEC_HF4 = { 0xff00, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff };
    private static final int[] POS_HF4 = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 255, 0, 0, 0 };
    private static final int[] SHORT_LEN1 = { 1, 3, 4, 4, 5, 6, 7, 8, 8, 4, 4, 5, 6, 6, 4, 0 };
    private static final int[] SHORT_XOR1 = { 0x00, 0xa0, 0xd0, 0xe0, 0xf0, 0xf8, 0xfc, 0xfe, 0xff, 0xc0, 0x80, 0x90, 0x98, 0x9c, 0xb0 };
    private static final int[] SHORT_LEN2 = { 2, 3, 3, 3, 4, 4, 5, 6, 6, 4, 4, 5, 6, 6, 4, 0 };
    private static final int[] SHORT_XOR2 = { 0x00, 0x40, 0x60, 0xa0, 0xd0, 0xe0, 0xf0, 0xf8, 0xfc, 0xc0, 0x80, 0x90, 0x98, 0x9c, 0xb0 };

    private static final char[] TABLE_L1 = makeTable(2, DEC_L1, POS_L1);
    private static final char[] TABLE_L2 = makeTable(3, DEC_L2, POS_L2);
    private static final char[] TABLE_HF0 = makeTable(4, DEC_HF0, POS_HF0);
    private static final char[] TABLE_HF1 = makeTable(5, DEC_HF1, POS_HF1);
    private static final char[] TABLE_HF2 = makeTable(5, DEC_HF2, POS_HF2);
    private static final char[] TABLE_HF3 = makeTable(6, DEC_HF3, POS_HF3);
    private static final char[] TABLE_HF4 = makeTable(8, DEC_HF4, POS_HF4);
    private static final byte[] SHORT_TABLE = makeShortTable();

    /* Solid state */
    private final int[] chSet = new int[256];
    private final int[] chSetA = new int[256];
    private final int[] chSetB = new int[256];
    private final int[] chSetC = new int[256];
    private final int[] nToPl = new int[256];
    private final int[] nToPlB = new int[256];
    private final int[] nToPlC = new int[256];
    private byte[] window;
    private long pos;
    private int avrPlc;
    private int avrPlcB;
    private int avrLn1;
    private int avrLn2;
    private int avrLn3;
    private int maxDist3;
    private int nhfb;
    private int nlzb;
    private int numHuf;
    private int buf60;
    private int stMode;
    private int lCount;
    private int flagBuf;
    private int flagsCnt;
    private final int[] oldDist = new int[4];
    private int oldDistPtr;
    private int lastDist;
    private int lastLength;

    /* Per file */
    private final MsbBitReader bits = new MsbBitReader();
    private OutputStream out;
    private long flushed;
    private int pendingDist;
    private int pendingLength;
    private boolean pendingZero;

    private boolean nextIsSolid;

    @Override
    public boolean canHandle(int compressionMethod, int compressionVersion) {
        return compressionMethod >= 0x31 && compressionMethod <= 0x35 && (compressionVersion == 15 || compressionVersion == 13);
    }

    @Override
    public void resetState(boolean isSolid) {
        nextIsSolid = isSolid;
    }

    private void fullReset() {
        if (window == null) window = new byte[WINDOW_SIZE];
        else java.util.Arrays.fill(window, 0, (int) Math.min(pos, (long) WINDOW_SIZE), (byte) 0);
        for (int i = 0; i < 256; i++) {
            chSet[i] = i << 8;
            chSetA[i] = i;
            chSetB[i] = i << 8;
            chSetC[i] = ((256 - i) & 0xff) << 8;
            nToPl[i] = 0;
            nToPlB[i] = 0;
            nToPlC[i] = 0;
        }
        corrHuff(chSetB, nToPlB);
        pos = 0;
        avrPlc = 0x3500;
        avrPlcB = 0;
        avrLn1 = 0;
        avrLn2 = 0;
        avrLn3 = 0;
        maxDist3 = 0x2001;
        nhfb = 0x80;
        nlzb = 0x80;
        numHuf = 0;
        buf60 = 0;
        oldDist[0] = oldDist[1] = oldDist[2] = oldDist[3] = -1;
        oldDistPtr = 0;
        lastDist = -1;
        lastLength = 0;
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
            flagBuf = 0;
            flagsCnt = 0;
            stMode = 0;
            lCount = 0;
            if (size > 0) {
                getFlagsBuf();
                flagsCnt = 8;
            }
            while (pos < end) {
                if (pendingLength > 0) {
                    copyMatch(end);
                    continue;
                }
                if (stMode != 0) {
                    huffDecode();
                    continue;
                }
                if (--flagsCnt < 0) {
                    getFlagsBuf();
                    flagsCnt = 7;
                }
                if ((flagBuf & 0x80) != 0) {
                    flagBuf <<= 1;
                    if (nlzb > nhfb) longLZ();
                    else huffDecode();
                } else {
                    flagBuf <<= 1;
                    if (--flagsCnt < 0) {
                        getFlagsBuf();
                        flagsCnt = 7;
                    }
                    if ((flagBuf & 0x80) != 0) {
                        flagBuf <<= 1;
                        if (nlzb > nhfb) huffDecode();
                        else longLZ();
                    } else {
                        flagBuf <<= 1;
                        shortLZ();
                    }
                }
            }
            flush();
        } finally {
            bits.release();
            out = null;
        }
    }

    /* ---------------------------------------------------------------- */
    /* Output                                                            */
    /* ---------------------------------------------------------------- */

    private void putByte(int b) throws IOException {
        if (pos - flushed == WINDOW_SIZE) flush();
        window[(int) pos & WINDOW_MASK] = (byte) b;
        pos++;
    }

    private void flush() throws IOException {
        while (flushed < pos) {
            int start = (int) flushed & WINDOW_MASK;
            int n = (int) Math.min(pos - flushed, WINDOW_SIZE - start);
            out.write(window, start, n);
            flushed += n;
        }
    }

    private void appendMatch(int distance, int length, boolean record) {
        if (record) {
            oldDist[oldDistPtr] = distance;
            oldDistPtr = (oldDistPtr + 1) & 3;
            lastDist = distance;
            lastLength = length;
        }
        pendingDist = distance;
        pendingLength = length;
        pendingZero = distance <= 0 || distance > WINDOW_SIZE || (pos < WINDOW_SIZE && distance > pos);
    }

    private void copyMatch(long end) throws IOException {
        int n = (int) Math.min(pendingLength, end - pos);
        pendingLength -= n;
        if (pendingZero) {
            while (n-- > 0) putByte(0);
        } else {
            while (n-- > 0) putByte(window[(int) (pos - pendingDist) & WINDOW_MASK]);
        }
    }

    /* ---------------------------------------------------------------- */
    /* Static Huffman tables                                             */
    /* ---------------------------------------------------------------- */

    private static char[] makeTable(int start, int[] dec, int[] pos) {
        char[] t = new char[4096];
        int index = 0;
        for (int prefix = 0; prefix < 4096; prefix++) {
            int num = prefix << 4;
            while (dec[index] <= num) index++;
            int width = start + index;
            int base = index > 0 ? dec[index - 1] : 0;
            int symbol = ((num - base) >> (16 - width)) + pos[width];
            t[prefix] = (char) ((symbol << 4) | width);
        }
        return t;
    }

    private static byte[] makeShortTable() {
        byte[] t = new byte[1024];
        for (int entry = 0; entry < 1024; entry++) {
            boolean first = entry < 512;
            int[] lengths = first ? SHORT_LEN1 : SHORT_LEN2;
            int[] codes = first ? SHORT_XOR1 : SHORT_XOR2;
            int prefix = entry & 255;
            for (int length = 0; length < codes.length; length++) {
                int width = length == (first ? 1 : 3) ? 3 + ((entry >> 8) & 1) : lengths[length];
                if (((prefix ^ codes[length]) & ~(0xff >> width) & 0xff) == 0) {
                    t[entry] = (byte) ((length << 4) | width);
                    break;
                }
            }
        }
        return t;
    }

    private int decodeNum(char[] table, int field) throws IOException {
        int record = table[field >> 4];
        bits.skip(record & 15);
        return record >> 4;
    }

    private int decodeNum(char[] table) throws IOException {
        return decodeNum(table, bits.peek(16));
    }

    /* ---------------------------------------------------------------- */
    /* Decoding                                                          */
    /* ---------------------------------------------------------------- */

    private void getFlagsBuf() throws IOException {
        int place = decodeNum(TABLE_HF2);
        if (place > 255) throw new IOException("Invalid RAR 1.5 flag position");
        int flags;
        int newPlace;
        while (true) {
            flags = chSetC[place];
            newPlace = nToPlC[flags & 0xff];
            if (newPlace > 255) throw new IOException("Invalid RAR 1.5 flag position");
            nToPlC[flags & 0xff]++;
            flags++;
            if ((flags & 0xff) == 0) {
                corrHuff(chSetC, nToPlC);
                continue;
            }
            break;
        }
        flagBuf = chSetC[place] >> 8;
        chSetC[place] = chSetC[newPlace];
        chSetC[newPlace] = flags;
    }

    private void huffDecode() throws IOException {
        int field = bits.peek(16);
        int place;
        if (avrPlc > 0x75ff) place = decodeNum(TABLE_HF4, field);
        else if (avrPlc > 0x5dff) place = decodeNum(TABLE_HF3, field);
        else if (avrPlc > 0x35ff) place = decodeNum(TABLE_HF2, field);
        else if (avrPlc > 0x0dff) place = decodeNum(TABLE_HF1, field);
        else place = decodeNum(TABLE_HF0, field);
        place &= 0xff;
        if (stMode != 0) {
            if (place == 0 && field > 0x0fff) place = 0x100;
            place--;
            if (place == -1) {
                int control = bits.peek(16);
                bits.skip(1);
                if ((control & 0x8000) != 0) {
                    numHuf = 0;
                    stMode = 0;
                    return;
                }
                int length = (control & 0x4000) != 0 ? 4 : 3;
                bits.skip(1);
                int distance = decodeNum(TABLE_HF2);
                distance = (distance << 5) | (bits.peek(16) >> 11);
                bits.skip(5);
                appendMatch(distance, length, false);
                return;
            }
        } else if (numHuf >= 16 && flagsCnt == 0) {
            stMode = 1;
        }
        avrPlc += place;
        avrPlc -= avrPlc >> 8;
        nhfb += 16;
        if (nhfb > 0xff) {
            nhfb = 0x90;
            nlzb >>= 1;
        }
        if (place < 0 || place > 255) throw new IOException("Invalid RAR 1.5 literal position");
        int literal = chSet[place] >> 8;
        if (literal < 0 || literal > 255) throw new IOException("Invalid RAR 1.5 literal state");
        putByte(literal);
        numHuf++;
        int current;
        int newPlace;
        while (true) {
            current = chSet[place];
            newPlace = nToPl[current & 0xff];
            if (newPlace > 255) throw new IOException("Invalid RAR 1.5 literal position");
            nToPl[current & 0xff]++;
            current++;
            if ((current & 0xff) <= 0xa1) break;
            corrHuff(chSet, nToPl);
        }
        chSet[place] = chSet[newPlace];
        chSet[newPlace] = current;
    }

    private void shortLZ() throws IOException {
        numHuf = 0;
        int field = bits.peek(16);
        if (lCount == 2) {
            bits.skip(1);
            if (field >= 0x8000) {
                appendMatch(lastDist, lastLength, false);
                return;
            }
            field = (field << 1) & 0xffff;
            lCount = 0;
        }
        int tableOffset = (avrLn1 < 37 ? 0 : 512) | (buf60 << 8);
        int record = SHORT_TABLE[tableOffset | (field >> 8)] & 0xff;
        if (record == 0) throw new IOException("Invalid RAR 1.5 short match code");
        bits.skip(record & 15);
        int length = record >> 4;
        if (length == 9) {
            lCount++;
            appendMatch(lastDist, lastLength, false);
            return;
        }
        if (length == 14) {
            lCount = 0;
            int matchLength = decodeNum(TABLE_L2) + 5;
            int distance = (bits.peek(16) >> 1) | 0x8000;
            bits.skip(15);
            lastDist = distance;
            lastLength = matchLength;
            appendMatch(distance, matchLength, false);
            return;
        }
        if (length >= 10) {
            lCount = 0;
            int distance = oldDist[(oldDistPtr - (length - 9)) & 3];
            int matchLength = decodeNum(TABLE_L1) + 2;
            if (matchLength == 0x101 && length == 10) {
                buf60 ^= 1;
                return;
            }
            if (distance > 256) matchLength++;
            if (distance >= maxDist3) matchLength++;
            appendMatch(distance, matchLength, true);
            return;
        }
        lCount = 0;
        avrLn1 += length;
        avrLn1 -= avrLn1 >> 4;
        int place = decodeNum(TABLE_HF2) & 0xff;
        int distance = chSetA[place];
        if (place > 0) {
            chSetA[place] = chSetA[place - 1];
            chSetA[place - 1] = distance;
        }
        appendMatch(distance + 1, length + 2, true);
    }

    private void longLZ() throws IOException {
        numHuf = 0;
        nlzb += 16;
        if (nlzb > 0xff) {
            nlzb = 0x90;
            nhfb >>= 1;
        }
        int oldAvr2 = avrLn2;
        int length;
        int field = bits.peek(16);
        if (avrLn2 >= 122) {
            length = decodeNum(TABLE_L2, field);
        } else if (avrLn2 >= 64) {
            length = decodeNum(TABLE_L1, field);
        } else if (field < 0x100) {
            length = field;
            bits.skip(16);
        } else {
            length = 0;
            while (((field << length) & 0x8000) == 0) {
                length++;
                if (length > 15) throw new IOException("Invalid RAR 1.5 long match length");
            }
            bits.skip(length + 1);
        }
        avrLn2 += length;
        avrLn2 -= avrLn2 >> 5;
        int distancePlace;
        if (avrPlcB > 0x28ff) distancePlace = decodeNum(TABLE_HF2);
        else if (avrPlcB > 0x6ff) distancePlace = decodeNum(TABLE_HF1);
        else distancePlace = decodeNum(TABLE_HF0);
        avrPlcB += distancePlace;
        avrPlcB -= avrPlcB >> 8;
        int place = distancePlace & 0xff;
        int packed;
        int newPlace;
        while (true) {
            packed = chSetB[place];
            newPlace = nToPlB[packed & 0xff];
            if (newPlace > 255) throw new IOException("Invalid RAR 1.5 distance position");
            nToPlB[packed & 0xff]++;
            packed++;
            if ((packed & 0xff) != 0) break;
            corrHuff(chSetB, nToPlB);
        }
        chSetB[place] = chSetB[newPlace];
        chSetB[newPlace] = packed;
        int distance = ((packed & 0xff00) | (bits.peek(16) >> 8)) >> 1;
        bits.skip(7);
        int oldAvr3 = avrLn3;
        if (length != 1 && length != 4) {
            if (length == 0 && distance <= maxDist3) {
                avrLn3++;
                avrLn3 -= avrLn3 >> 8;
            } else if (avrLn3 > 0) {
                avrLn3--;
            }
        }
        length += 3;
        if (distance >= maxDist3) length++;
        if (distance <= 256) length += 8;
        if (oldAvr3 > 0xb0 || (avrPlc >= 0x2a00 && oldAvr2 < 0x40)) maxDist3 = 0x7f00;
        else maxDist3 = 0x2001;
        appendMatch(distance, length, true);
    }

    private static void corrHuff(int[] chars, int[] places) {
        int index = 0;
        for (int rank = 7; rank >= 0; rank--) {
            for (int i = 0; i < 32; i++) {
                chars[index] = (chars[index] & 0xff00) | rank;
                index++;
            }
        }
        java.util.Arrays.fill(places, 0);
        for (int rank = 6; rank >= 0; rank--) places[rank] = (7 - rank) * 32;
    }
}
