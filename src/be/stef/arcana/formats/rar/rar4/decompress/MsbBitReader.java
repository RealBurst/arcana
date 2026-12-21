/*
 * Copyright 2026 Stephane BURY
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
package be.stef.arcana.formats.rar.rar4.decompress;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;

/**
 * Most-significant-bit-first bit reader over an InputStream.
 *
 * <p>Peeking past the end of the data returns zero bits; consuming them
 * throws an EOFException.</p>
 */
final class MsbBitReader {

    private static final int MAX_PAD_BITS = 1024;

    private final byte[] buf = new byte[1 << 16];
    private InputStream in;
    private int pos;
    private int len;
    private boolean eof;
    private long cache;
    private int avail;
    private int padBits;

    void reset(InputStream input) {
        in = input;
        pos = 0;
        len = 0;
        eof = false;
        cache = 0;
        avail = 0;
        padBits = 0;
    }

    void release() {
        in = null;
    }

    private void fill(int n) throws IOException {
        while (avail < n) {
            if (pos >= len && !eof) {
                len = in.read(buf, 0, buf.length);
                while (len == 0) len = in.read(buf, 0, buf.length);
                pos = 0;
                if (len < 0) {
                    len = 0;
                    eof = true;
                }
            }
            if (eof) {
                if (padBits >= MAX_PAD_BITS) throw new EOFException("Truncated RAR data");
                cache <<= 8;
                padBits += 8;
            } else {
                cache = (cache << 8) | (buf[pos++] & 0xFF);
            }
            avail += 8;
        }
    }

    /** Returns the next n bits (1..32) without consuming them. */
    int peek(int n) throws IOException {
        if (avail < n) fill(n);
        return (int) (cache >>> (avail - n)) & (int) ((1L << n) - 1);
    }

    /** Consumes n bits (0..32). */
    void skip(int n) throws IOException {
        if (avail < n) fill(n);
        avail -= n;
        if (avail < padBits) throw new EOFException("Truncated RAR data");
    }

    /** Reads n bits (0..32). */
    int read(int n) throws IOException {
        if (n == 0) return 0;
        int v = peek(n);
        skip(n);
        return v;
    }
}
