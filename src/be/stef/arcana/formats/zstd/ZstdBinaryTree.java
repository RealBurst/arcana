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

import java.util.Arrays;

/**
 * Binary tree match finder (levels 13 to 22). The positions with the same
 * hash (of the first {@code minMatch} bytes) form a binary search tree
 * ordered by the bytes that follow them; the newest position is the root.
 * Inserting a position walks down from the root, compares the candidates and
 * splits the tree in two (the candidates smaller than the new position go to
 * its left, the larger ones to its right), so every comparison both finds a
 * match and keeps the tree ordered. The common prefix already known on each
 * side is not compared again.
 * <p>
 * Each position has two child slots ({@code (position & mask) * 2} and
 * {@code + 1}): the tree only reaches the last {@code mask + 1} positions.
 * When two positions are equal up to the end of the data (or to the cut
 * length), their order is unknown: both subtrees are dropped, which loses a
 * few candidates but keeps the tree consistent (the common prefix skipped
 * on later walks is then always right).
 * <p>
 * Positions are absolute (index in the buffer + {@link #base}) and stored
 * + 1 (0 = none), as the hash chains of {@link ZstdMatchFinder}.
 * <p>
 * Levels 18 to 22 also look for a 3-byte match: a table holds the last
 * position of each 3-byte hash, tried before the tree when it is less than
 * {@link #MAX_DISTANCE_3} bytes away.
 *
 * @author Stef
 * @since 1.2.2
 */
final class ZstdBinaryTree {

    /** A match longer than this is not compared further (cut, see the class comment). */
    static final int CUT_LENGTH = 4096;

    private static final int HASH_LOG_3 = 16;
    /** A 3-byte match further than this costs more than the 3 literals it replaces. */
    static final int MAX_DISTANCE_3 = 1 << 16;

    private final int[] head;
    private final int hashLog;
    private final int[] tree;
    private final int mask;
    private final int windowSize;
    private final int maxAttempts;
    private final int minMatch;
    /** Last position of each 3-byte hash (null: no 3-byte matches). */
    private final int[] head3;

    /** Absolute position of buf[0]. */
    int base;
    /** Next absolute position to insert. */
    private int nextToUpdate;

    /** Matches found by the last {@link #find}, by increasing length (and offset). */
    final int[] matchLength;
    final int[] matchOffset;
    int matchCount;

    /**
     * @param hashLog    log2 of the head table
     * @param treeLog    log2 of the tree table (two slots per position: covers 2^(treeLog-1) positions)
     * @param searchLog  log2 of the number of candidates compared per position
     * @param windowSize largest offset
     * @param minMatch   number of bytes hashed (4 to 6)
     * @param match3     also find 3-byte matches (near positions only, see {@link #MAX_DISTANCE_3})
     */
    ZstdBinaryTree(final int hashLog, final int treeLog, final int searchLog, final int windowSize, final int minMatch, final boolean match3) {
        this.hashLog = hashLog;
        this.head = new int[1 << hashLog];
        this.tree = new int[1 << treeLog];
        this.mask = (1 << (treeLog - 1)) - 1;
        this.windowSize = windowSize;
        this.maxAttempts = 1 << searchLog;
        this.minMatch = minMatch;
        this.head3 = match3 ? new int[1 << HASH_LOG_3] : null;
        // search() may walk up to twice the attempts (two neighbour walks)
        this.matchLength = new int[2 * maxAttempts + 2];
        this.matchOffset = new int[2 * maxAttempts + 2];
    }

    /** The buffer moved {@code shift} bytes to the left. */
    void slide(final int shift) {
        base += shift;
        if (base > (1 << 30)) {
            // a multiple of the tree size keeps the slots of the positions
            final int r = base & ~mask;
            shiftTable(head, r);
            shiftTable(tree, r);
            if (head3 != null) shiftTable(head3, r);
            base -= r;
            nextToUpdate = Math.max(0, nextToUpdate - r);
        }
    }

    private static void shiftTable(final int[] t, final int shift) {
        for (int i = 0; i < t.length; i++) {
            final int v = t[i] - shift;
            t[i] = v > 0 ? v : 0;
        }
    }

    void reset() {
        Arrays.fill(head, 0);
        Arrays.fill(tree, 0);
        if (head3 != null) Arrays.fill(head3, 0);
        base = 0;
        nextToUpdate = 0;
        matchCount = 0;
    }

    /**
     * Inserts the positions up to {@code ip} included (when not done yet) and
     * collects the matches of {@code ip} longer than {@code minLength - 1}
     * in {@link #matchLength} / {@link #matchOffset}.
     *
     * @return the number of matches
     */
    int find(final byte[] buf, final int ip, final int lowest, final int end, final int minLength) {
        final int abs = ip + base;
        if (nextToUpdate < lowest + base) nextToUpdate = lowest + base;
        if (abs < nextToUpdate) return search(buf, ip, lowest, end, minLength);
        int p = nextToUpdate - base;
        while (p < ip) {
            final int len = insert(buf, p, lowest, end, false, 0);
            // inside a long match, most positions only repeat the same candidates
            p += len > 384 ? Math.min(192, len - 384) : 1;
            if (p > ip) p = ip;
        }
        insert(buf, ip, lowest, end, true, minLength);
        nextToUpdate = abs + 1;
        return matchCount;
    }

    /**
     * Inserts {@code ip} as the new root of its tree.
     *
     * @return the longest length compared
     */
    private int insert(final byte[] buf, final int ip, final int lowest, final int end, final boolean collect, final int minLength) {
        final int[] t = tree;
        final int b = base;
        final int abs = ip + b;
        final int h = hash(buf, ip);
        int cand = head[h] - 1;
        head[h] = abs + 1;
        final int minAbs = Math.max(lowest + b, Math.max(abs - windowSize, abs - mask));
        int smallerSlot = (abs & mask) << 1;
        int largerSlot = smallerSlot + 1;
        int lenSmaller = 0;
        int lenLarger = 0;
        final int maxLen = Math.min(end - ip, CUT_LENGTH);
        int best = minLength - 1;
        int longest = 0;
        int attempts = maxAttempts;
        matchCount = 0;
        if (head3 != null) {
            final int h3 = ZstdMatchFinder.hash3(buf, ip, HASH_LOG_3);
            final int c3 = head3[h3] - 1;
            head3[h3] = abs + 1;
            if (collect && c3 >= minAbs && abs - c3 <= MAX_DISTANCE_3) {
                final int ci = c3 - b;
                if (buf[ci] == buf[ip] && buf[ci + 1] == buf[ip + 1] && buf[ci + 2] == buf[ip + 2]) {
                    final int len = 3 + ZstdMatchFinder.count(buf, ip + 3, ci + 3, ip + maxLen);
                    if (len > best) {
                        best = len;
                        matchLength[0] = len;
                        matchOffset[0] = abs - c3;
                        matchCount = 1;
                    }
                }
            }
        }
        while (cand >= minAbs && attempts-- > 0) {
            final int ci = cand - b;
            final int candSlot = (cand & mask) << 1;
            int len = Math.min(lenSmaller, lenLarger);
            if (buf[ci + len] == buf[ip + len]) {
                len++;
                if (len < maxLen) len += ZstdMatchFinder.count(buf, ip + len, ci + len, ip + maxLen);
            }
            if (len > longest) longest = len;
            if (collect && len > best) {
                best = len;
                matchLength[matchCount] = len;
                matchOffset[matchCount] = abs - cand;
                matchCount++;
            }
            if (len >= maxLen) break; // order unknown: drop both subtrees
            if ((buf[ci + len] & 0xFF) < (buf[ip + len] & 0xFF)) {
                t[smallerSlot] = cand + 1;
                lenSmaller = len;
                smallerSlot = candSlot + 1;
                cand = t[smallerSlot] - 1;
            } else {
                t[largerSlot] = cand + 1;
                lenLarger = len;
                largerSlot = candSlot;
                cand = t[largerSlot] - 1;
            }
        }
        t[smallerSlot] = 0;
        t[largerSlot] = 0;
        return longest;
    }

    /**
     * Matches of a position already in the tree: walks the tree without
     * changing it, skipping the positions that are not before {@code ip}.
     */
    private int search(final byte[] buf, final int ip, final int lowest, final int end, final int minLength) {
        final int[] t = tree;
        final int b = base;
        final int abs = ip + b;
        int cand = head[hash(buf, ip)] - 1;
        final int minAbs = Math.max(lowest + b, Math.max(abs - windowSize, abs - mask));
        int lenSmaller = 0;
        int lenLarger = 0;
        final int maxLen = Math.min(end - ip, CUT_LENGTH);
        int best = minLength - 1;
        int attempts = maxAttempts;
        matchCount = 0;
        while (cand >= minAbs && attempts-- > 0) {
            if (cand == abs) {
                // ip itself: the closest positions are the largest of its left subtree and the smallest of its right one
                final int slot = (abs & mask) << 1;
                best = neighbours(buf, ip, t[slot] - 1, 1, minAbs, maxLen, best, attempts);
                neighbours(buf, ip, t[slot + 1] - 1, 0, minAbs, maxLen, best, attempts);
                sortMatches();
                break;
            }
            final int ci = cand - b;
            final int candSlot = (cand & mask) << 1;
            int len = Math.min(lenSmaller, lenLarger);
            if (buf[ci + len] == buf[ip + len]) {
                len++;
                if (len < maxLen) len += ZstdMatchFinder.count(buf, ip + len, ci + len, ip + maxLen);
            }
            if (cand < abs && len > best) {
                best = len;
                matchLength[matchCount] = len;
                matchOffset[matchCount] = abs - cand;
                matchCount++;
            }
            if (len >= maxLen) break;
            if ((buf[ci + len] & 0xFF) < (buf[ip + len] & 0xFF)) {
                lenSmaller = len;
                cand = t[candSlot + 1] - 1;
            } else {
                lenLarger = len;
                cand = t[candSlot] - 1;
            }
        }
        return matchCount;
    }

    /**
     * Follows one direction ({@code child} 1 = larger, 0 = smaller) from
     * {@code cand}, collecting the matches longer than {@code best}.
     *
     * @return the new best length
     */
    private int neighbours(final byte[] buf, final int ip, int cand, final int child, final int minAbs, final int maxLen, int best, int attempts) {
        final int abs = ip + base;
        while (cand >= minAbs && attempts-- > 0) {
            final int ci = cand - base;
            int len = 0;
            if (buf[ci] == buf[ip]) len = 1 + ZstdMatchFinder.count(buf, ip + 1, ci + 1, ip + maxLen);
            if (len > best) {
                best = len;
                matchLength[matchCount] = len;
                matchOffset[matchCount] = abs - cand;
                matchCount++;
            }
            cand = tree[((cand & mask) << 1) + child] - 1;
        }
        return best;
    }

    /** Keeps the matches by increasing length, the smallest offset for each length (two walks may interleave). */
    private void sortMatches() {
        final int n = matchCount;
        for (int i = 1; i < n; i++) {
            final int l = matchLength[i];
            final int o = matchOffset[i];
            int j = i - 1;
            while (j >= 0 && (matchLength[j] > l || (matchLength[j] == l && matchOffset[j] > o))) {
                matchLength[j + 1] = matchLength[j];
                matchOffset[j + 1] = matchOffset[j];
                j--;
            }
            matchLength[j + 1] = l;
            matchOffset[j + 1] = o;
        }
        // one match per length: drop a match that is not longer than the previous one
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (k > 0 && matchLength[i] <= matchLength[k - 1]) continue;
            matchLength[k] = matchLength[i];
            matchOffset[k] = matchOffset[i];
            k++;
        }
        matchCount = k;
    }

    private int hash(final byte[] buf, final int i) {
        if (minMatch == 4) return ZstdMatchFinder.hash4(buf, i, hashLog);
        if (minMatch == 5) return ZstdMatchFinder.hash5(buf, i, hashLog);
        return ZstdMatchFinder.hash6(buf, i, hashLog);
    }
}
