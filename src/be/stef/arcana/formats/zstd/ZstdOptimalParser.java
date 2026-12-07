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

/**
 * Optimal parsing (levels 15 to 22): instead of taking the first good match,
 * the cheapest way to encode the next bytes is searched, in bits, over a
 * window of up to {@link #OPT_NUM} positions.
 * <p>
 * Each position {@code cur} of the window is a node: the cheapest price to
 * reach it, how it was reached (a literal, or a match of {@code mLen} bytes
 * with its offset value), the length of the literal run that ends there and
 * the three repeated offsets on that path. From each node, a literal goes to
 * {@code cur + 1}, and each match (repeated offsets first, then the binary
 * tree matches, shortest first) to {@code cur + length} for every length it
 * allows. Once the last node is passed, the best path is followed back and
 * its matches are written. A match of {@code targetLength} bytes or more is
 * taken at once.
 * <p>
 * Prices are in 1/256 bit, from the statistics of the symbols already
 * chosen: price = log2(total) - log2(count), plus the extra bits of the
 * code. The node price includes the literal length code of its literal run,
 * so a match can start from any node. The statistics start from the bytes of
 * the first block (literals) and the predefined distributions (codes), then
 * follow every sequence written; at each new block they are divided by 16.
 * <p>
 * Repeated offsets follow RFC 8878 section 3.1.2.5, including a match right
 * after another one (no literal): offset values 1, 2, 3 then mean the second
 * and third repeated offsets and the first one minus 1.
 * <p>
 * Strategies: "btopt" skips the positions whose next node is already
 * cheaper and uses repeated offsets from 4 bytes; "btultra" searches every
 * position and takes 3-byte repeated matches; "btultra2" also parses the
 * first block twice, the first pass only to learn the statistics.
 *
 * @author Stef
 * @since 1.2.2
 */
final class ZstdOptimalParser {

    /** Positions of one parsing window. */
    static final int OPT_NUM = 1 << 12;

    private static final int INF = Integer.MAX_VALUE / 4;

    /** Literal length 0, match length 3 and offset code distributions to start from (predefined distributions + 1). */
    private static final int[] LL_START = {5, 4, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 2, 2, 2, 3, 3, 3, 3, 3, 3, 3, 3, 3, 4, 3, 2, 2, 2, 2, 2, 1, 1, 1, 1};
    private static final int[] ML_START = {2, 5, 4, 3, 3, 3, 3, 3, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1};
    private static final int[] OF_START = {2, 2, 2, 2, 2, 2, 3, 3, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1};

    private final ZstdMatchFinder finder;
    private final ZstdBinaryTree bt;
    private final int strategy;
    private final int sufficient;
    private final int repMin;

    // nodes
    private final int[] price = new int[OPT_NUM + 1];
    private final int[] litLen = new int[OPT_NUM + 1];
    private final int[] mLen = new int[OPT_NUM + 1];
    private final int[] offVal = new int[OPT_NUM + 1];
    private final int[] rep0 = new int[OPT_NUM + 1];
    private final int[] rep1 = new int[OPT_NUM + 1];
    private final int[] rep2 = new int[OPT_NUM + 1];
    private int lastPos;
    /** Match taken at once by {@link #expand} (0 = none). */
    private int immLen;
    private int immOff;

    // path followed back
    private final int[] pathStart = new int[OPT_NUM + 1];
    private final int[] pathLen = new int[OPT_NUM + 1];
    private final int[] pathOff = new int[OPT_NUM + 1];

    // statistics and their log2 (1/256 bit)
    private final int[] litFreq = new int[256];
    private final int[] llFreq = new int[36];
    private final int[] mlFreq = new int[53];
    private final int[] ofFreq = new int[32];
    private final int[] litW = new int[256];
    private final int[] llW = new int[36];
    private final int[] mlW = new int[53];
    private final int[] ofW = new int[32];
    private int litSum;
    private int llSum;
    private int mlSum;
    private int ofSum;
    private int litSumW;
    private int llSumW;
    private int mlSumW;
    private int ofSumW;
    private boolean statsReady;
    private int llPrice0;

    private ZstdSequenceStore scratch;

    ZstdOptimalParser(final ZstdMatchFinder finder, final ZstdBinaryTree bt, final ZstdMatchFinder.Params params) {
        this.finder = finder;
        this.bt = bt;
        this.strategy = params.strategy;
        this.sufficient = Math.min(params.targetLength, OPT_NUM - 1);
        this.repMin = params.strategy >= ZstdMatchFinder.BTULTRA ? 3 : 4;
    }

    void reset() {
        statsReady = false;
    }

    /**
     * Finds the sequences of {@code buf[start..end)}; the window is
     * {@code buf[lowest..start)}. {@code newBlock}: divide the statistics by
     * 16 first (false for the next part of the same block).
     */
    void parse(final byte[] buf, final int lowest, final int start, final int end, final ZstdSequenceStore store, final boolean newBlock) {
        final boolean first = !statsReady && start == 0 && bt.base == 0;
        if (newBlock || !statsReady) initStats(buf, start, end);
        if (strategy == ZstdMatchFinder.BTULTRA2 && first && end - start > 1024) {
            // first pass: only to learn the statistics of this block
            if (scratch == null) scratch = new ZstdSequenceStore();
            scratch.reset();
            final int[] saved = finder.rep.clone();
            run(buf, lowest, start, end, scratch);
            bt.reset();
            System.arraycopy(saved, 0, finder.rep, 0, 3);
        }
        run(buf, lowest, start, end, store);
    }

    // =========================================================================
    // Parsing
    // =========================================================================

    private void run(final byte[] buf, final int lowest, final int start, final int end, final ZstdSequenceStore store) {
        final int[] rep = finder.rep;
        final int ilimit = end - 16;
        final boolean skipUnpromising = strategy == ZstdMatchFinder.BTOPT;
        int anchor = start;
        int ip = start;
        if (ip == lowest) ip++;
        while (ip < ilimit) {
            // node 0: the literals since the last match
            final int ll = ip - anchor;
            price[0] = llPrice(ll);
            litLen[0] = ll;
            mLen[0] = 0;
            rep0[0] = rep[0];
            rep1[0] = rep[1];
            rep2[0] = rep[2];
            lastPos = 0;
            immLen = 0;
            llPrice0 = llPrice(0);
            expand(buf, lowest, end, ip, 0);
            int immCur = -1;
            if (immLen > 0) {
                immCur = 0;
            } else if (lastPos == 0) {
                ip++;
                continue;
            } else {
                for (int cur = 1; cur <= lastPos; cur++) {
                    // reached by a literal
                    final int prevLl = litLen[cur - 1];
                    final int p = price[cur - 1] + litPrice(buf[ip + cur - 1]) + llPrice(prevLl + 1) - llPrice(prevLl);
                    if (p <= price[cur]) {
                        price[cur] = p;
                        mLen[cur] = 0;
                        litLen[cur] = prevLl + 1;
                        rep0[cur] = rep0[cur - 1];
                        rep1[cur] = rep1[cur - 1];
                        rep2[cur] = rep2[cur - 1];
                    }
                    if (cur == lastPos) break;
                    if (ip + cur >= ilimit) continue;
                    if (skipUnpromising && price[cur + 1] <= price[cur] + 128) continue;
                    expand(buf, lowest, end, ip, cur);
                    if (immLen > 0) {
                        immCur = cur;
                        break;
                    }
                }
            }
            // follow the best path back
            int pos;
            if (immCur >= 0) {
                pos = immCur;
            } else {
                pos = lastPos;
                while (pos > 0 && mLen[pos] == 0) pos--;
                if (pos == 0) {
                    ip++;
                    continue;
                }
            }
            int n = 0;
            while (pos > 0) {
                if (mLen[pos] > 0) {
                    pathLen[n] = mLen[pos];
                    pathOff[n] = offVal[pos];
                    pos -= mLen[pos];
                    pathStart[n] = pos;
                    n++;
                } else {
                    pos--;
                }
            }
            for (int i = n - 1; i >= 0; i--) {
                anchor = emit(buf, store, anchor, ip + pathStart[i], pathOff[i], pathLen[i]);
            }
            if (immCur >= 0) anchor = emit(buf, store, anchor, ip + immCur, immOff, immLen);
            ip = anchor;
        }
        store.addLastLiterals(buf, anchor, end - anchor);
    }

    /** Writes one sequence and follows it in the repeated offsets and the statistics; returns the new anchor. */
    private int emit(final byte[] buf, final ZstdSequenceStore store, final int anchor, final int matchStart, final int ov, final int len) {
        final int ll = matchStart - anchor;
        store.add(buf, anchor, ll, ov, len);
        updateRep(finder.rep, ov, ll == 0);
        for (int i = anchor; i < matchStart; i++) {
            final int b = buf[i] & 0xFF;
            litFreq[b] += 2;
            litW[b] = weight(litFreq[b]);
        }
        litSum += 2 * ll;
        litSumW = weight(litSum);
        int c = ZstdBlockEncoder.literalLengthCode(ll);
        llFreq[c]++;
        llW[c] = weight(llFreq[c]);
        llSumW = weight(++llSum);
        c = ZstdBlockEncoder.matchLengthCode(len);
        mlFreq[c]++;
        mlW[c] = weight(mlFreq[c]);
        mlSumW = weight(++mlSum);
        c = Util.highestBit(ov);
        ofFreq[c]++;
        ofW[c] = weight(ofFreq[c]);
        ofSumW = weight(++ofSum);
        llPrice0 = llPrice(0);
        return matchStart + len;
    }

    /** Repeated offsets after a match with offset value {@code ov} (RFC 8878 section 3.1.2.5). */
    private static void updateRep(final int[] rep, final int ov, final boolean ll0) {
        if (ov > 3) {
            rep[2] = rep[1];
            rep[1] = rep[0];
            rep[0] = ov - 3;
            return;
        }
        final int k = ll0 ? ov + 1 : ov;
        if (k == 1) return;
        final int r0 = rep[0];
        if (k == 2) {
            rep[0] = rep[1];
            rep[1] = r0;
        } else if (k == 3) {
            rep[0] = rep[2];
            rep[2] = rep[1];
            rep[1] = r0;
        } else {
            rep[2] = rep[1];
            rep[1] = r0;
            rep[0] = r0 - 1;
        }
    }

    /**
     * Searches the matches at {@code ip + cur} and updates the nodes they
     * reach. Sets {@link #immLen} when a match is to be taken at once.
     */
    private void expand(final byte[] buf, final int lowest, final int end, final int ip, final int cur) {
        final int pos = ip + cur;
        final boolean ll0 = litLen[cur] == 0;
        final int r0 = rep0[cur];
        final int r1 = rep1[cur];
        final int r2 = rep2[cur];
        final int basePrice = price[cur];
        // repeated offsets (after a match: second, third, first - 1)
        final int o0 = ll0 ? r1 : r0;
        final int o1 = ll0 ? r2 : r1;
        final int o2 = ll0 ? r0 - 1 : r2;
        for (int k = 0; k < 3; k++) {
            final int off = k == 0 ? o0 : k == 1 ? o1 : o2;
            if (off <= 0 || pos - off < lowest) continue;
            if ((k >= 1 && off == o0) || (k == 2 && off == o1)) continue; // same offset as a cheaper code
            final int src = pos - off;
            if (buf[pos] != buf[src] || buf[pos + 1] != buf[src + 1] || buf[pos + 2] != buf[src + 2]) continue;
            final int len = 3 + ZstdMatchFinder.count(buf, pos + 3, src + 3, end);
            if (len < repMin) continue;
            final int ov = k + 1;
            if (len >= sufficient || cur + len >= OPT_NUM) {
                immLen = len;
                immOff = ov;
                return;
            }
            final int p = basePrice + ofPrice(ov);
            for (int l = repMin; l <= len; l++) relax(cur, l, ov, p + mlPrice(l), ll0, r0, r1, r2);
        }
        // binary tree matches, by increasing length
        final int n = bt.find(buf, pos, lowest, end, repMin);
        int lo = repMin;
        for (int i = 0; i < n; i++) {
            final int off = bt.matchOffset[i];
            int len = bt.matchLength[i];
            if (len == ZstdBinaryTree.CUT_LENGTH) len += ZstdMatchFinder.count(buf, pos + len, pos + len - off, end);
            final int ov = offValue(off, ll0, r0, r1, r2);
            if (len >= sufficient || cur + len >= OPT_NUM) {
                immLen = len;
                immOff = ov;
                return;
            }
            final int p = basePrice + ofPrice(ov);
            for (int l = lo; l <= len; l++) relax(cur, l, ov, p + mlPrice(l), ll0, r0, r1, r2);
            lo = len + 1;
        }
    }

    /** A match of {@code len} bytes from node {@code cur}, costing {@code p} before the next literal length. */
    private void relax(final int cur, final int len, final int ov, final int p, final boolean ll0, final int r0, final int r1, final int r2) {
        final int t = cur + len;
        final int total = p + llPrice0;
        if (t > lastPos) {
            for (int i = lastPos + 1; i <= t; i++) price[i] = INF;
            lastPos = t;
        }
        if (total < price[t]) {
            price[t] = total;
            mLen[t] = len;
            offVal[t] = ov;
            litLen[t] = 0;
            if (ov > 3) {
                rep0[t] = ov - 3;
                rep1[t] = r0;
                rep2[t] = r1;
            } else {
                final int k = ll0 ? ov + 1 : ov;
                if (k == 1) {
                    rep0[t] = r0;
                    rep1[t] = r1;
                    rep2[t] = r2;
                } else if (k == 2) {
                    rep0[t] = r1;
                    rep1[t] = r0;
                    rep2[t] = r2;
                } else if (k == 3) {
                    rep0[t] = r2;
                    rep1[t] = r0;
                    rep2[t] = r1;
                } else {
                    rep0[t] = r0 - 1;
                    rep1[t] = r0;
                    rep2[t] = r1;
                }
            }
        }
    }

    /** Offset value of a match: a repeated offset code when it is one, else offset + 3. */
    private static int offValue(final int off, final boolean ll0, final int r0, final int r1, final int r2) {
        if (ll0) {
            if (off == r1) return 1;
            if (off == r2) return 2;
            if (off == r0 - 1) return 3;
        } else {
            if (off == r0) return 1;
            if (off == r1) return 2;
            if (off == r2) return 3;
        }
        return off + 3;
    }

    // =========================================================================
    // Prices
    // =========================================================================

    /** log2(x) in 1/256 bit, linear between powers of two (x &gt;= 1). */
    private static int weight(final int x) {
        final int hb = 31 - Integer.numberOfLeadingZeros(x);
        return (hb << 8) + (int) (((long) x << 8) >>> hb) - 256;
    }

    private int litPrice(final byte b) {
        return litSumW - litW[b & 0xFF];
    }

    private int llPrice(final int ll) {
        final int c = ZstdBlockEncoder.literalLengthCode(ll);
        return llSumW - llW[c] + (Constants.LITERALS_LENGTH_BITS[c] << 8);
    }

    private int mlPrice(final int ml) {
        final int c = ZstdBlockEncoder.matchLengthCode(ml);
        return mlSumW - mlW[c] + (Constants.MATCH_LENGTH_BITS[c] << 8);
    }

    private int ofPrice(final int ov) {
        final int c = Util.highestBit(ov);
        return ofSumW - ofW[c] + (c << 8);
    }

    private void initStats(final byte[] buf, final int start, final int end) {
        if (!statsReady) {
            java.util.Arrays.fill(litFreq, 0);
            for (int i = start; i < end; i++) litFreq[buf[i] & 0xFF]++;
            for (int i = 0; i < 256; i++) litFreq[i] = 1 + (litFreq[i] >> 4);
            System.arraycopy(LL_START, 0, llFreq, 0, llFreq.length);
            System.arraycopy(ML_START, 0, mlFreq, 0, mlFreq.length);
            System.arraycopy(OF_START, 0, ofFreq, 0, ofFreq.length);
            statsReady = true;
        } else {
            for (int i = 0; i < litFreq.length; i++) litFreq[i] = 1 + (litFreq[i] >> 4);
            for (int i = 0; i < llFreq.length; i++) llFreq[i] = 1 + (llFreq[i] >> 4);
            for (int i = 0; i < mlFreq.length; i++) mlFreq[i] = 1 + (mlFreq[i] >> 4);
            for (int i = 0; i < ofFreq.length; i++) ofFreq[i] = 1 + (ofFreq[i] >> 4);
        }
        litSum = weights(litFreq, litW);
        llSum = weights(llFreq, llW);
        mlSum = weights(mlFreq, mlW);
        ofSum = weights(ofFreq, ofW);
        litSumW = weight(litSum);
        llSumW = weight(llSum);
        mlSumW = weight(mlSum);
        ofSumW = weight(ofSum);
    }

    /** Fills the log2 of each count and returns their sum. */
    private static int weights(final int[] freq, final int[] w) {
        int sum = 0;
        for (int i = 0; i < freq.length; i++) {
            sum += freq[i];
            w[i] = weight(freq[i]);
        }
        return sum;
    }
}
