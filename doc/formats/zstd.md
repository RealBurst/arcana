# Zstandard

| | |
|---|---|
| Extensions | `.zst`, `.zstd` (`.tar.zst`, `.tzst`: see [tar.md](tar.md)) |
| Signature | `28 B5 2F FD` at offset 0 (frame magic 0xFD2FB528, little-endian) |
| Arcana support | list, extract, compress (levels 1 to 22, fast levels -1 to -131072, several threads, long distance matching) |
| Main classes | `be.stef.arcana.formats.zstd.ZstdInputStream`, `be.stef.arcana.formats.zstd.ZstdFrameDecompressor`, `be.stef.arcana.formats.zstd.ZstdHelper`, `be.stef.arcana.extractor.ZstdExtractor`, `be.stef.arcana.extractor.CompressedStreamExtractor`; compression: `be.stef.arcana.formats.zstd.ZstdOutputStream` (+ `ZstdBlockWriter`, `ZstdMatchFinder`, `ZstdBinaryTree`, `ZstdOptimalParser`, `ZstdBlockSplitter`, `ZstdLongMatcher`, `ZstdJobs`, `ZstdSequenceStore`, `ZstdBlockEncoder`, `ZstdHuffmanEncoder`, `ZstdFseEncoder`, `ZstdBitWriter`), `be.stef.arcana.compressor.ZstdCompressor`, `be.stef.arcana.compressor.TarZstdCompressor`, `be.stef.arcana.compressor.ZstdOptions` |
| Test samples | `test/samples/stream/notes.txt.zst`, `seq-nosize.txt.zst`, `two-frames.txt.zst`, `skippable.txt.zst`, `zstd-no-extension.bin`; `test/samples/tar/payload.tar.zst`, `payload-pipe.tar.zst` |

## Overview

Zstandard (Yann Collet, Facebook, 2016; RFC 8878 in 2021) combines LZ77
matching with Huffman coding of literals and finite state entropy (FSE, a
tANS coder) for match descriptions. It is the default compressor of several
Linux distributions' packages, of `tar --zstd`, of RAR 7 and of many storage
systems. A `.zst` file is one or more frames and holds a single file.

## Detection

`ArchiveDetector.detectByMagic` compares the start of the file with
`MAGIC_ZSTD = {28, B5, 2F, FD}`, the little-endian encoding of 0xFD2FB528, so
a `.zst` renamed without extension is recognized by content
(`zstd-no-extension.bin`). The extension fallback (`.zst` / `.zstd` map to
`ZSTD`, `.tar.zst` / `.tzst` to `TAR_ZSTD`) remains for files that start
with a skippable frame (its magic `50..5F 2A 4D 18` is shared with LZ4 and is
not used for detection; `i` reports such a file as unrecognized data).
`Arcana.resolveFormat` promotes `ZSTD` to `TAR_ZSTD` when the name ends with
`.tar.zst` or `.tzst` (`TarZstdExtractor`).

Other files go through `CompressedStreamExtractor`, which decompresses the
first 512 bytes with `ZstdInputStream` and unpacks a TAR (ustar magic or
valid v7 checksum) or CPIO (`070701`, `070702`, `070707`) found inside;
otherwise `ZstdExtractor` writes the single file.

## Structure

Frame header (little-endian), read by `ZstdInputStream.readNextFrame` and
again by `ZstdFrameDecompressor.readFrameHeader`:

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 4 | magic | `28 B5 2F FD` |
| 4 | 1 | frame header descriptor | bits 6-7: content size field size (0, 2, 4, 8 bytes; 0 means 1 byte when single segment); bit 5: single segment; bit 2: content checksum; bits 0-1: dictionary ID size (0, 1, 2, 4 bytes) |
| 5 | 0 or 1 | window descriptor | absent when single segment; window = 2^(10 + exponent) + mantissa/8 of that |
| ... | 0-4 | dictionary ID | 0 (no dictionary), or a dictionary given through the Java API (see Dictionaries) |
| ... | 0-8 | content size | the 2-byte form adds 256 |

Then blocks, each with a 3-byte header (24-bit little-endian):

| Bits | Field | Notes |
|---|---|---|
| 0 | last block | |
| 1-2 | type | 0 raw, 1 RLE (one byte repeated), 2 compressed, 3 reserved (error) |
| 3-23 | size | data size; for RLE, the number of repetitions |

A compressed block (at most 128 KiB) has a literals section (raw, RLE,
Huffman-compressed, or "treeless" reusing the previous Huffman table;
`Huffman`) and a sequences section whose literal-length, offset and
match-length codes are FSE-coded with predefined, RLE, compressed
(`FseTableReader`, `FiniteStateEntropy`) or repeated tables. Bits are read
backwards by `BitInputStream`. The three repeat offsets start at 1, 4, 8 for
each frame.

When bit 2 of the descriptor is set, the frame ends with 4 bytes: the low 32
bits of the XXH64 (seed 0) of the decompressed frame (`XxHash64`); a mismatch
gives "Bad checksum".

Skippable frame: magic `0x184D2A50`..`0x184D2A5F` (first byte `50`..`5F`,
then `2A 4D 18`), a 4-byte length and that many bytes.

The sample `notes.txt.zst` has descriptor `64`: single segment, 2-byte
content size (29490), checksum.

## Compression and encryption

- Decompression: `ZstdFrameDecompressor` does the actual decoding (its
  whole-frame `decompress` method is no longer used by Arcana; the stream
  calls its block decoders). `MemoryAccess` reads memory through
  `sun.misc.Unsafe` (reached by reflection) when available and falls back to
  plain array access otherwise; it throws `ZstdIncompatibleJvmException` on
  big-endian platforms.
- `ZstdInputStream` is the only front end: the TAR/CPIO path of
  `CompressedStreamExtractor`, `TarZstdExtractor`, ZIP method 93, RPM
  payloads, SquashFS, and the single-file path (`ZstdExtractor` through
  `ZstdHelper.decompress`, which copies the stream to the output file and
  optionally checks the expected size). It decodes one block (at most
  128 KiB) at a time into a history buffer, see Implementation notes.
- Compression: `ZstdOutputStream` writes one frame, levels 1 to 22, default
  3 (see Compression below); `ZstdCompressor` (`.zst`, with the content size)
  and `TarZstdCompressor` (`.tar.zst`, streamed) use it; `arcana c dir
  out.tar.zst -l 9`. No encryption.

## Compression

Written from RFC 8878 (format), without the reference encoder:

- Frame: magic, frame header (content size when known, single segment when
  the content fits in the window, else a window descriptor), blocks,
  content checksum (low 32 bits of XXH64, always written).
- Blocks of 128 KiB. A block of one repeated byte is an RLE block; a
  compressed block that is not smaller than the data is replaced by a raw
  block (the repeated offsets are then restored, since the decoder does not
  see that block's sequences).
- Fast levels (-1 to -131072, as `zstd --fast=N`; CLI `-l -N`): the "fast"
  strategy with a table of 2^14 entries and an acceleration of 1 + N: after
  a miss, the next position tried is (distance since the last match / 256)
  + 1 + N bytes further (+ 1 at level 1). Level 0 is level 1. In the API,
  `createCompressor(-1)` keeps meaning "default level" (plugin contract):
  the CLI and `ZstdOptions.setLevel` give the negative levels.
- Long distance matching (`ZstdLongMatcher`; CLI `--long[=n]`, window 2^n,
  10 to 27, default 27 = 128 MiB, as `zstd --long`): finds matches of 64
  bytes or more anywhere in that window, far beyond the level's window. A
  "gear" hash runs over the data (each byte shifts it one bit and adds a
  constant for the byte, so it only depends on the last 64 bytes); a
  position is sampled when the top 7 bits of the hash are zero, one in 128
  on average, chosen by the content alone, so that two copies of the same
  data are sampled at the same places. Sampled positions go into buckets of
  4 entries (position, 32-bit check; the oldest is replaced), searched
  first for an earlier copy, checked byte by byte and extended both ways;
  the hash starts again after a match. A match cut at the end of the data
  given is continued at the next call. Each long match becomes a sequence
  written as a new offset, and the level's match finder only parses the
  bytes between them (`ZstdBlockWriter`; gaps under 32 bytes stay
  literals). The frame window becomes the long window (the decoder needs
  that memory: zstd 1.x accepts up to 128 MiB by default, Arcana too); the
  single-thread buffer gets a margin of window / 8 so that it slides less
  often. Tables: about 8 MiB at 128 MiB.
- Several threads (`ZstdJobs`; CLI `-T n`, 0 = one per processor): the
  input is cut into jobs of 4 times the level's window (1 to 64 MiB),
  compressed at the same time and written in order in the same frame. Each
  job first inserts the window before it (the history), so that its
  matches can cross its start. The repeated offsets the decoder holds at
  the start of a job depend on the end of the previous one: a job other
  than the first starts with them "forgotten" (value 0, never used; each
  becomes usable after a new offset). Long distance matches are found by
  the calling thread, in order, and given to each job. The input stays in
  a shared buffer (history + one job per thread + one being filled); when
  it is full, a new buffer takes the history and the job being filled,
  while the running jobs keep reading the old one. The output depends on
  the level and the window, not on the number of threads; it differs from
  a single thread (`-T 1`, the default, whose output is unchanged). When
  the content size is known and fits in one job, one thread is used. The
  number of threads is lowered when 3/4 of the free Java heap could not
  hold the buffers (twice, during a change of buffer) and the tables of
  each thread.
- Block splitting (levels 13 to 22, `ZstdBlockSplitter`): the sequences of a
  block are cut into several compressed blocks when their statistics change,
  so that each part gets its own Huffman and FSE tables. The cut is tried
  at 1/4, 2/4 and 3/4 of the sequences (levels 13 and 14) or at each
  eighth (15 to 22); the two parts are encoded for real and the cheapest
  pair is kept when it is smaller than the whole (3-byte block header
  included), then each part is cut again, down to 300 sequences, 32 parts
  at most. Every part must compress: a raw part would not update the
  repeated offsets of the decoder, which the next part relies on, so such
  a cut is not used. Levels 1 to 12 write whole blocks, as before.
- Match finding (`ZstdMatchFinder`), over a buffer of window + 128 KiB that
  slides by whole blocks. The parameters of each level are Arcana's own,
  chosen by measurement (table below):
  - "fast" (level 1): one table (hash of 6 bytes), the next position is
    first tried with the last offset (repeat code 1), misses skip faster
    and faster ((distance since last match >> 8) + 1);
  - "double fast" (levels 2 to 4): a table hashed on 8 bytes is tried
    before the 5-byte one, and a short match is replaced by a long one
    found one byte further;
  - "greedy", "lazy", "lazy2" (levels 5 to 12): hash chains (head table
    hashed on 5 bytes, chain table of 2^chainLog entries holding for each
    position the previous one with the same hash), up to 2^searchLog
    candidates compared per position. Greedy takes the longest match; lazy
    also searches at the next position, lazy2 at the next two, and keeps a
    later match when 4 x length - bits of its offset value is higher (the
    match already found gets a bonus of 4, 7 at the second position); the
    last offset is tried at each position. A match of targetLength bytes
    or more stops the search. Chains hold absolute positions (index in the
    buffer + base), so a slide does not move the chain slots; the base is
    brought back below 2^30 by multiples of the chain size (checked on a
    1.2 GB stream).
  - "btlazy2" (levels 13 and 14): the lazy2 parsing above over a binary tree
    (`ZstdBinaryTree`) instead of the hash chains. The positions with the
    same hash (of 4 bytes) form a binary search tree ordered by the bytes
    that follow them, the newest position at the root. Inserting a position
    walks down from the root and splits the tree around it (smaller
    candidates to its left, larger ones to its right), so each comparison
    both finds a match and keeps the tree ordered; the common prefix already
    known on each side is not compared again. Each position has two slots
    (2^chainLog entries cover 2^(chainLog-1) positions). Two positions equal
    up to the end of the block (or over 4096 bytes) cannot be ordered: both
    subtrees are then dropped, which loses a few candidates but keeps the
    tree consistent. Inside a match longer than 384 bytes, positions are
    inserted every few bytes only. Positions are absolute, as in the hash
    chains (same rebasing, checked on a 1.2 GB stream at level 13).
  - "btopt", "btultra", "btultra2" (levels 15 to 22): optimal parsing
    (`ZstdOptimalParser`) over the binary tree, which returns every match
    longer than the previous one (the shortest offset for each length).
    Over a window of up to 4096 positions, each position is a node with the
    cheapest price (in 1/256 bit) to reach it, the literal run that ends
    there and the three repeated offsets on that path. From each node a
    literal goes to the next one, and each match (repeated offsets first,
    then the tree matches) to every length it allows; once the last node is
    passed, the best path is followed back and its sequences are written.
    The node price includes the literal length code of its literal run, so
    a match can start from any node. Prices are log2(total / count) of the
    symbols already chosen, plus the extra bits of the codes; they start
    from the bytes of the first block (literals) and the predefined
    distributions (codes), follow every sequence written and are divided by
    16 at each new block. A match of targetLength bytes or more is taken at
    once. The repeated offsets are used with their full rules, including a
    match right after another one (offset values 1 to 3 then mean the
    second, the third and the first minus 1). btopt skips the positions
    whose next node is already cheaper and uses repeated offsets from 4
    bytes; btultra searches every position and also takes 3-byte matches
    (repeated offsets, and a table of the last position of each 3-byte
    hash, within 64 KiB); btultra2 parses the first block twice, the first
    pass only to learn the statistics.

  | Level | Strategy | Window | hashLog | chainLog | searchLog | targetLength |
  |---|---|---|---|---|---|---|
  | 1 | fast | 512 KiB | 15 | - | - | - |
  | 2 | double fast | 1 MiB | 16 | 17 (long table) | - | - |
  | 3 | double fast | 2 MiB | 17 | 18 (long table) | - | - |
  | 4 | double fast | 2 MiB | 18 | 19 (long table) | - | - |
  | 5 | greedy | 2 MiB | 18 | 21 | 3 | 64 |
  | 6 | lazy | 2 MiB | 18 | 21 | 3 | 64 |
  | 7 | lazy | 2 MiB | 19 | 21 | 4 | 128 |
  | 8 | lazy2 | 2 MiB | 19 | 21 | 4 | 128 |
  | 9 | lazy2 | 4 MiB | 20 | 22 | 4 | 128 |
  | 10 | lazy2 | 4 MiB | 20 | 22 | 5 | 256 |
  | 11 | lazy2 | 4 MiB | 21 | 22 | 6 | 256 |
  | 12 | lazy2 | 4 MiB | 22 | 22 | 7 | 512 |
  | 13 | btlazy2 | 4 MiB | 21 | 23 (tree) | 4 | 128 |
  | 14 | btlazy2 | 4 MiB | 22 | 23 (tree) | 5 | 256 |
  | 15 | btopt | 4 MiB | 22 | 23 (tree) | 3 | 32 |
  | 16 | btopt | 4 MiB | 22 | 23 (tree) | 4 | 48 |
  | 17 | btopt | 8 MiB | 22 | 24 (tree) | 5 | 64 |
  | 18 | btultra | 8 MiB | 22 | 24 (tree) | 5 | 128 |
  | 19 | btultra | 8 MiB | 23 | 24 (tree) | 7 | 512 |
  | 20 | btultra2 | 16 MiB | 23 | 25 (tree) | 7 | 512 |
  | 21 | btultra2 | 32 MiB | 24 | 26 (tree) | 8 | 1024 |
  | 22 | btultra2 | 32 MiB | 24 | 26 (tree) | 9 | 2048 |

  The window is reduced to the content size when it is known and smaller.
  Memory: from about 1 MiB (level 1) to about 38 MiB (level 12: 4 MiB
  window, 16 MiB chain table, 16 MiB head table, 128 KiB block); levels 13
  to 22: window + head table (4 x 2^hashLog) + tree (4 x 2^chainLog), from
  about 45 MiB (level 13) to 105 MiB (level 19), 180 MiB (level 20) and
  350 MiB (levels 21 and 22); for the binary tree, the head and tree tables
  are also reduced when the window is.
  Up to level 14, a repeated offset is only used after at least one
  literal, so value 1 always means the last offset; new offsets are written
  as offset + 3. A repeated offset of 0 (forgotten, see the threads above)
  is never used.
- Literals (`ZstdBlockEncoder`, `ZstdHuffmanEncoder`): RLE when one value,
  raw below 64 bytes or when Huffman does not save anything, else Huffman:
  code lengths from a Huffman tree limited to 11 bits (counts halved until
  it fits), codes given in the order the decoder fills its table (by weight,
  then symbol), one stream below 256 literals, else four with the jump table.
  The weights are written FSE-compressed (two interleaved states, accuracy
  6 at most) or as 4-bit values, whichever is shorter.
- Sequences: literal length, offset and match length codes, each with the
  predefined distribution, RLE (one code) or its own FSE table
  (`FiniteStateEntropy.normalizeCounts` and `writeNormalizedCounts`),
  chosen by estimated size; the bit stream is written from the last
  sequence to the first (`ZstdFseEncoder`, `ZstdBitWriter`).

Measured against zstd 1.5.5 (one thread) on a 12.2 MB mix (Java sources,
C headers, text documentation, binaries and a shared library), size of the
output and speed on the test machine:

| Level | Arcana | MB/s | zstd | MB/s |
|---|---|---|---|---|
| 1 | 3 431 930 | 85 | 3 505 461 | 395 |
| 2 | 3 198 128 | 65 | 3 332 181 | 320 |
| 3 | 3 177 510 | 56 | 3 169 136 | 207 |
| 4 | 3 168 051 | 39 | 3 146 710 | 174 |
| 5 | 2 995 518 | 25 | 2 994 567 | 110 |
| 6 | 2 905 201 | 21 | 2 912 930 | 79 |
| 7 | 2 872 255 | 16 | 2 879 504 | 72 |
| 8 | 2 850 835 | 15 | 2 854 102 | 57 |
| 9 | 2 842 845 | 12 | 2 840 473 | 55 |
| 10 | 2 826 386 | 9 | 2 822 307 | 40 |
| 11 | 2 815 820 | 7 | 2 811 983 | 29 |
| 12 | 2 808 776 | 5 | 2 811 429 | 24 |

The sizes are within 1% of zstd at every level (smaller at levels 1, 2, 6
to 8 and 12); the speed is four to five times lower. Every output is checked
by the regression runner (compression step: compress, extract, compare) and
was checked with `zstd -d` on 990 random inputs over all levels (random
bytes, small alphabets, source text, long repeats, sizes up to 3 MB, content
size known or not) and on a 1.2 GB stream (level 5).

Levels 12 to 22, measured against libzstd 1.5.7 (python-zstandard, one
thread) on another mix of the same kinds of files (13.1 MB), level 12 for
comparison:

| Level | Arcana | MB/s | zstd | MB/s |
|---|---|---|---|---|
| 12 | 3 020 611 | 4.2 | 2 998 762 | 35 |
| 13 | 2 952 365 | 4.1 | 2 984 324 | 10 |
| 14 | 2 944 934 | 4.2 | 2 970 384 | 7.0 |
| 15 | 2 884 602 | 3.8 | 2 962 408 | 5.9 |
| 16 | 2 815 509 | 3.1 | 2 853 421 | 4.6 |
| 17 | 2 793 266 | 2.7 | 2 803 079 | 4.9 |
| 18 | 2 740 445 | 2.4 | 2 737 085 | 3.9 |
| 19 | 2 738 682 | 2.3 | 2 729 329 | 3.2 |
| 20 | 2 732 735 | 2.3 | 2 724 928 | 3.1 |
| 21 | 2 731 653 | 2.0 | 2 724 625 | 2.7 |
| 22 | 2 731 984 | 1.9 | 2 723 858 | 2.5 |

Arcana is smaller than zstd at levels 13 to 17 (up to 2.6% at level 15)
and within 0.4% at levels 18 to 22, where zstd stays ahead on binaries
(text and sources come out smaller with Arcana); the speed is 1.3 to 2.5
times lower. Levels 20 to 22 differ from 19 mostly by their windows (16
and 32 MiB): they gain on inputs larger than 8 MiB. Levels 1 to 12 give
the same output as Arcana 1.2.1.
The outputs of levels 13 to 22 were checked with libzstd 1.5.7 on 450
random inputs (random bytes, small alphabets, source text, text with random
changes, long repeats with mutations, short periods, zeros; empty to 3 MB;
content size known or not; written in random pieces) and on a 1.2 GB
stream (level 13), and by the regression runner (levels 13, 15, 18, 20).

Fast levels, same 13.1 MB mix, libzstd 1.5.7 (`--fast=N` = level -N):

| Level | Arcana | MB/s | zstd | MB/s |
|---|---|---|---|---|
| 1 | 3 751 401 | 54 | 3 807 477 | 350 |
| -1 | 4 125 715 | 93 | 4 409 587 | 373 |
| -3 | 4 481 657 | 127 | 4 868 253 | 406 |
| -5 | 4 777 453 | 109 | 5 362 512 | 399 |
| -10 | 5 261 527 | 160 | 6 185 517 | 532 |
| -50 | 6 879 715 | 151 | 9 258 350 | 1 071 |
| -1000 | 8 556 797 | 188 | 12 778 021 | 3 281 |

Arcana stays more compact than zstd at the same fast level; its speed is
then bounded by what every level does (checksum, Huffman coding of the
literals, copies), around 100 to 190 MB/s.

Long distance matching, on a 50 MB file (10 MB of the mix, 30 MB of random
bytes, then the same 10 MB with 2 000 bytes changed, 40 MB further):

| Level | Arcana | Arcana --long=27 | zstd --long=27 |
|---|---|---|---|
| 3 | 34 894 023 | 32 473 682 | 32 426 771 |
| 19 | 33 880 919 | 31 979 827 | 31 938 872 |

Several threads, on an 89 MB file (the mix three times, then the 50 MB
file), on a machine with 2 cores:

| Level | 1 thread | MB/s | -T 2 | MB/s |
|---|---|---|---|---|
| 3 | 45 147 800 | 43 | 45 146 004 | 57 |
| 12 | 43 311 679 | 6.3 | 43 311 680 | 13.5 |
| 19 | 42 038 167 | 2.2 | 42 038 102 | 3.2 |

The output with 2 and 4 threads is the same. With more cores, the speed
grows with the number of threads at the high levels; at the low levels the
calling thread (copy, checksum, output) sets the limit.

Checked with libzstd 1.5.7: 520 random inputs over all the options (fast
and normal levels, 1 to 3 threads, long distance windows of 2^20 to 2^27,
far repeats, content size known or not, up to 9 MB), jobs at levels 3, 4,
6, 12, 13, 16, 18, 19 and 21 on files of 50 and 89 MB, and 1.3 GB streams
with `--long` (one and two threads). Without `-T` and `--long`, the output
of every level is the same as before these options (byte for byte).

## Variants and versions

- Content checksum present or absent: both handled.
- Windows up to 128 MiB (window log 27, the default decoding limit of the
  zstd tool): `--long=27`, `--ultra -22`, with or without a content size.
  For single-segment frames the window is the content size and the same
  limit applies in `ZstdInputStream`.
- Frames without a content size (zstd reading from a pipe, `tar --zstd`,
  `tar cf - dir | zstd`) are decoded whatever their size
  (`seq-nosize.txt.zst`, `payload-pipe.tar.zst`: 1 KiB window).
- Concatenated frames and skippable frames anywhere in the stream (before,
  between or after frames) are chained or skipped, on every path
  (`two-frames.txt.zst`, `skippable.txt.zst`).
- Frames in the old v0.7 format (magic 0xFD2FB527) are rejected with "Data
  encoded in unsupported ZSTD v0.7 format".

## Dictionaries

A frame whose header gives a dictionary ID is decoded with that dictionary
(RFC 8878, section 5), given by a `ZstdDictionary.Provider`:

```java
List<ZstdDictionary> dicts = Arrays.asList(ZstdDictionary.of(new File("zs.zsdic")), ZstdDictionary.of(new File("pack.zsdic")));
try (InputStream in = new ZstdInputStream(new FileInputStream("file.byml.zs"), ZstdDictionary.provider(dicts))) { ... }
```

- Dictionaries made by `zstd --train` (magic `37 A4 30 EC`, ID, entropy
  tables, three repeated offsets, content): `ZstdFrameDecompressor.loadDictionary`
  loads the Huffman table of the literals, the FSE tables of the offset
  codes, match lengths and literal lengths (usable by "treeless" literals and
  "repeat" sequence modes) and the repeated offsets; the content is copied
  before the first byte of the frame in the history buffer, so that matches
  can copy from it (the history size and the buffer capacity grow by the
  content size; the content is not given to the reader and not counted in
  the checksum).
- Raw content (any other bytes): ID 0, content only.
- Checked with the three dictionaries of a Nintendo `ZsDic.pack` (IDs 1 to 3):
  a game file of 914,420 bytes and 60 frames made by the zstd library
  (levels 1 to 19, with and without checksum and content size, up to 3 MB)
  give the bytes of the reference decoder.

## Limits

- Windows above 128 MiB (`--long=28` and more, which the zstd tool itself
  only decodes with `--memory`) fail with "Window size too large: N bytes
  (maximum 134217728)"; single-segment frames whose content size exceeds
  128 MiB give "Zstd window size too large".
- Dictionaries: only through the Java API (see Dictionaries below). The
  command line and the extractors give no dictionary: a frame with a
  non-zero dictionary ID fails with "Zstandard dictionary N needed to decode
  this frame (not provided)". The compressor does not use dictionaries.
- Trailing data that is not a frame fails ("Not a Zstd stream (magic ...)").
- `l` shows `?` and the archive file date; the content size is not used for
  listing.
- Common extraction limits apply through `ExtractionGuard`.

## Implementation notes

- Output name (`ZstdExtractor.deriveOutputName`): `.zst` and `.zstd` are
  stripped (case-insensitive); any other name, including `.tzst`, gives
  `output`. The stream API writes `output`.
- `ZstdExtractor` rethrows `ZstdMalformedInputException` as
  `ArcanaCorruptedException` ("Corrupted Zstandard stream: ..."). Errors found
  while `CompressedStreamExtractor` decodes the start of the stream are
  reported as they are; a sample with one flipped bit gives for example
  "Input is corrupted: offset=522". The offset of decoder errors is counted
  from the start of the block being decoded (plus a constant base on JVMs
  where `MemoryAccess` uses `Unsafe`), not from the start of the file; for
  "Bad checksum" it is the decoded size of the frame.
- `ZstdInputStream` reads each block (3-byte header and payload) into a
  128 KiB buffer and decodes it into a history buffer with
  `ZstdFrameDecompressor.decodeRawBlock` / `decodeRleBlock` /
  `decodeCompressedBlock` (the decoder state - repeat offsets, Huffman and
  FSE tables - is kept for the whole frame and reset by `reset()` at each
  frame). The frame header is parsed by `ZstdFrameDecompressor.readFrameHeader`.
  The history buffer grows on demand up to the window size plus a margin
  (the window, or half of it from 16 MiB, at least 512 KiB), or up to the
  content size when it is smaller; when it is full, the last window-size
  bytes are moved to its start. Memory is therefore bounded by about twice
  the window (1.5 times from 16 MiB), never by the content size, and the
  compressed data is never buffered beyond one block.
- The XXH64 checksum is computed incrementally (`XxHash64.update`) and
  checked at the end of each frame ("Bad checksum"); when the frame has a
  content size, the decoded size is checked too ("Zstd frame content size
  mismatch").
- `Rar5ZstdTestArchiveBuilder`, a generator of RAR5 test archives with
  hand-built Zstandard frames, lives in the same package.

## Sources

- RFC 8878, Zstandard Compression and the 'application/zstd' Media Type:
  https://www.rfc-editor.org/rfc/rfc8878
- Zstandard format description (zstd repository):
  https://github.com/facebook/zstd/blob/dev/doc/zstd_compression_format.md
- xxHash specification (XXH64):
  https://github.com/Cyan4973/xxHash/blob/dev/doc/xxhash_spec.md
- aircompressor (Airlift), origin of the decoder:
  https://github.com/airlift/aircompressor

License: the decoder is derived from aircompressor 0.27 (Apache License
2.0). `BitInputStream`, `Constants`, `FiniteStateEntropy`, `FseTableReader`,
`Huffman`, `Util`, `XxHash64` and `ZstdFrameDecompressor` carry the Apache
License 2.0 notice without a copyright line. `FrameHeader` says "Ported from
io.airlift.compress.zstd.FrameHeader (aircompressor 0.27) ... Changes:
package declaration and imports only"; `ZstdMalformedInputException` and
`ZstdIncompatibleJvmException` say they are derived from aircompressor
exceptions. `ZstdHelper` is Copyright 2025 Stephane Bury, Apache-2.0, and
states that its decompression engine is derived from aircompressor and that
`sun.misc.Unsafe` was replaced by `MemoryAccess`. `ZstdInputStream`,
`MemoryAccess`, `Rar5ZstdTestArchiveBuilder` and `ZstdExtractor` are
Copyright 2025 Stephane Bury, Apache-2.0.
The compression classes (`ZstdOutputStream`, `ZstdMatchFinder`,
`ZstdSequenceStore`, `ZstdBlockEncoder`, `ZstdHuffmanEncoder`,
`ZstdFseEncoder`, `ZstdBitWriter`, `ZstdCompressor`, `TarZstdCompressor`) are
Copyright 2026 Stephane Bury, Apache-2.0, written from RFC 8878; they use
`FiniteStateEntropy.optimalTableLog`, `normalizeCounts` and
`writeNormalizedCounts`, which come with the aircompressor decoder classes.
