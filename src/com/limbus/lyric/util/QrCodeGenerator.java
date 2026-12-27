package com.limbus.lyric.util;

import android.graphics.Bitmap;
import android.graphics.Color;
import java.nio.charset.StandardCharsets;

/**
 * Self-contained ISO/IEC 18004 Byte-mode QR Code generator (Versions 1..10, ECC Level L).
 * Zero external library dependencies; outputs scannable Android Bitmap for Bilibili QR login.
 */
public class QrCodeGenerator {
    // Version 1..10, ECC Level L parameters: {totalCodewords, eccPerBlock, numBlocksGroup1, dataPerBlockGroup1, numBlocksGroup2, dataPerBlockGroup2}
    private static final int[][] VER_L = {
            null,
            {26, 7, 1, 19, 0, 0},       // v1  (21x21) cap 17B
            {44, 10, 1, 34, 0, 0},      // v2  (25x25) cap 32B
            {70, 15, 1, 55, 0, 0},      // v3  (29x29) cap 53B
            {100, 20, 1, 80, 0, 0},     // v4  (33x33) cap 78B
            {134, 26, 1, 108, 0, 0},    // v5  (37x37) cap 106B
            {172, 18, 2, 68, 0, 0},     // v6  (41x41) cap 134B
            {196, 20, 2, 78, 0, 0},     // v7  (45x45) cap 154B
            {242, 24, 2, 97, 0, 0},     // v8  (49x49) cap 192B
            {292, 30, 2, 116, 0, 0},    // v9  (53x53) cap 230B
            {346, 18, 2, 68, 2, 69},    // v10 (57x57) cap 271B
    };

    private static final int[][] ALIGN_POS = {
            null, {}, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34},
            {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50}
    };

    private static final int[] VERSION_INFO = {
            0, 0, 0, 0, 0, 0, 0,
            0x07C94, 0x085BC, 0x09A99, 0x0A4D3
    };

    // Format info for ECC L (01) + masks 0..7, pre-XORed with 0x5412
    private static final int[] FORMAT_INFO_L = {
            0x77C4, 0x72F3, 0x7DAA, 0x789D, 0x662F, 0x6318, 0x6C41, 0x6976
    };

    public static Bitmap generateBitmap(String text, int sizePx) {
        boolean[][] matrix = encode(text);
        int n = matrix.length;
        int quiet = 4;
        int total = n + quiet * 2;
        int scale = Math.max(1, sizePx / total);
        int imgSize = total * scale;
        Bitmap bmp = Bitmap.createBitmap(imgSize, imgSize, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[imgSize * imgSize];
        for (int i = 0; i < pixels.length; i++) pixels[i] = Color.WHITE;
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                if (matrix[r][c]) {
                    int y0 = (r + quiet) * scale;
                    int x0 = (c + quiet) * scale;
                    for (int dy = 0; dy < scale; dy++) {
                        int rowOff = (y0 + dy) * imgSize + x0;
                        for (int dx = 0; dx < scale; dx++) {
                            pixels[rowOff + dx] = Color.BLACK;
                        }
                    }
                }
            }
        }
        bmp.setPixels(pixels, 0, imgSize, 0, 0, imgSize, imgSize);
        return bmp;
    }

    public static boolean[][] encode(String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int version = -1;
        for (int v = 1; v <= 10; v++) {
            int dataCap = VER_L[v][2] * VER_L[v][3] + VER_L[v][4] * VER_L[v][5];
            int headerBits = 4 + (v <= 9 ? 8 : 16);
            if (headerBits + data.length * 8 <= dataCap * 8) {
                version = v;
                break;
            }
        }
        if (version < 0) throw new IllegalArgumentException("Text too long for QR v1..10: " + data.length);

        int[] p = VER_L[version];
        int dataCodewords = p[2] * p[3] + p[4] * p[5];
        byte[] dc = buildDataCodewords(data, version, dataCodewords);
        byte[] finalCodewords = interleaveAndEcc(dc, p);

        int size = version * 4 + 17;
        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunction = new boolean[size][size];

        drawFunctionPatterns(modules, isFunction, version);
        drawCodewords(modules, isFunction, finalCodewords);

        // Pick best mask (0..7) by penalty score
        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        boolean[][] bestModules = null;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] cand = copyMatrix(modules);
            applyMask(cand, isFunction, mask);
            drawFormatBits(cand, mask);
            int pen = computePenalty(cand);
            if (pen < bestPenalty) {
                bestPenalty = pen;
                bestMask = mask;
                bestModules = cand;
            }
        }
        return bestModules;
    }

    private static byte[] buildDataCodewords(byte[] data, int version, int totalDataBytes) {
        int totalBits = totalDataBytes * 8;
        boolean[] bits = new boolean[totalBits];
        int idx = 0;
        // Mode indicator: Byte = 0100
        idx = putBits(bits, idx, 0b0100, 4);
        // Character count
        idx = putBits(bits, idx, data.length, version <= 9 ? 8 : 16);
        for (byte b : data) {
            idx = putBits(bits, idx, b & 0xFF, 8);
        }
        // Terminator up to 4 zeros
        int term = Math.min(4, totalBits - idx);
        idx += term;
        // Pad to byte boundary
        while (idx % 8 != 0) idx++;
        byte[] out = new byte[totalDataBytes];
        for (int i = 0; i < idx / 8; i++) {
            int val = 0;
            for (int b = 0; b < 8; b++) {
                val = (val << 1) | (bits[i * 8 + b] ? 1 : 0);
            }
            out[i] = (byte) val;
        }
        int padIdx = 0;
        for (int i = idx / 8; i < totalDataBytes; i++) {
            out[i] = (byte) ((padIdx++ % 2 == 0) ? 0xEC : 0x11);
        }
        return out;
    }

    private static int putBits(boolean[] bits, int idx, int val, int len) {
        for (int i = len - 1; i >= 0; i--) {
            bits[idx++] = ((val >>> i) & 1) != 0;
        }
        return idx;
    }

    private static byte[] interleaveAndEcc(byte[] dc, int[] p) {
        int eccLen = p[1];
        int g1 = p[2], d1 = p[3], g2 = p[4], d2 = p[5];
        int numBlocks = g1 + g2;
        byte[][] dataBlocks = new byte[numBlocks][];
        byte[][] eccBlocks = new byte[numBlocks][];
        int offset = 0;
        int maxDataLen = Math.max(d1, d2);
        byte[] gen = rsGenerator(eccLen);
        for (int b = 0; b < numBlocks; b++) {
            int len = b < g1 ? d1 : d2;
            dataBlocks[b] = new byte[len];
            System.arraycopy(dc, offset, dataBlocks[b], 0, len);
            offset += len;
            eccBlocks[b] = rsRemainder(dataBlocks[b], gen);
        }
        byte[] result = new byte[p[0]];
        int outIdx = 0;
        for (int i = 0; i < maxDataLen; i++) {
            for (int b = 0; b < numBlocks; b++) {
                if (i < dataBlocks[b].length) result[outIdx++] = dataBlocks[b][i];
            }
        }
        for (int i = 0; i < eccLen; i++) {
            for (int b = 0; b < numBlocks; b++) {
                result[outIdx++] = eccBlocks[b][i];
            }
        }
        return result;
    }

    private static byte[] rsGenerator(int degree) {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = (byte) gfMul(result[j] & 0xFF, root);
                if (j + 1 < degree) result[j] ^= result[j + 1];
            }
            root = gfMul(root, 0x02);
        }
        return result;
    }

    private static byte[] rsRemainder(byte[] data, byte[] gen) {
        byte[] res = new byte[gen.length];
        for (byte b : data) {
            int factor = (b ^ res[0]) & 0xFF;
            System.arraycopy(res, 1, res, 0, res.length - 1);
            res[res.length - 1] = 0;
            for (int i = 0; i < gen.length; i++) {
                res[i] ^= (byte) gfMul(gen[i] & 0xFF, factor);
            }
        }
        return res;
    }

    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static void setFunc(boolean[][] mod, boolean[][] fn, int r, int c, boolean dark) {
        mod[r][c] = dark;
        fn[r][c] = true;
    }

    private static void drawFinder(boolean[][] mod, boolean[][] fn, int r0, int c0) {
        int size = mod.length;
        for (int dr = -1; dr <= 7; dr++) {
            for (int dc = -1; dc <= 7; dc++) {
                int r = r0 + dr, c = c0 + dc;
                if (r < 0 || r >= size || c < 0 || c >= size) continue;
                int dist = Math.max(Math.abs(dr - 3), Math.abs(dc - 3));
                boolean dark = dist != 2 && dist != 4;
                setFunc(mod, fn, r, c, dark);
            }
        }
    }

    private static void drawAlignment(boolean[][] mod, boolean[][] fn, int cr, int cc) {
        for (int dr = -2; dr <= 2; dr++) {
            for (int dc = -2; dc <= 2; dc++) {
                int dist = Math.max(Math.abs(dr), Math.abs(dc));
                setFunc(mod, fn, cr + dr, cc + dc, dist != 1);
            }
        }
    }

    private static void drawFunctionPatterns(boolean[][] mod, boolean[][] fn, int version) {
        int size = mod.length;
        // Timing patterns
        for (int i = 0; i < size; i++) {
            setFunc(mod, fn, 6, i, i % 2 == 0);
            setFunc(mod, fn, i, 6, i % 2 == 0);
        }
        // Finders
        drawFinder(mod, fn, 0, 0);
        drawFinder(mod, fn, 0, size - 7);
        drawFinder(mod, fn, size - 7, 0);
        // Alignment patterns
        int[] ap = ALIGN_POS[version];
        for (int i = 0; i < ap.length; i++) {
            for (int j = 0; j < ap.length; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == ap.length - 1) || (i == ap.length - 1 && j == 0)) continue;
                drawAlignment(mod, fn, ap[i], ap[j]);
            }
        }
        // Reserve format info areas
        for (int i = 0; i <= 8; i++) {
            if (i != 6) {
                fn[8][i] = true;
                fn[i][8] = true;
            }
        }
        for (int i = size - 8; i < size; i++) {
            fn[8][i] = true;
            fn[i][8] = true;
        }
        setFunc(mod, fn, size - 8, 8, true); // Dark module
        // Version info (v >= 7)
        if (version >= 7) {
            int vbits = VERSION_INFO[version];
            for (int i = 0; i < 18; i++) {
                boolean bit = ((vbits >>> i) & 1) != 0;
                int a = size - 11 + i % 3;
                int b = i / 3;
                setFunc(mod, fn, a, b, bit);
                setFunc(mod, fn, b, a, bit);
            }
        }
    }

    private static void drawFormatBits(boolean[][] mod, int mask) {
        int size = mod.length;
        int bits = FORMAT_INFO_L[mask];
        for (int i = 0; i <= 5; i++) mod[8][i] = ((bits >>> (14 - i)) & 1) != 0;
        mod[8][7] = ((bits >>> 8) & 1) != 0;
        mod[8][8] = ((bits >>> 7) & 1) != 0;
        mod[7][8] = ((bits >>> 6) & 1) != 0;
        for (int i = 9; i < 15; i++) mod[14 - i][8] = ((bits >>> (14 - i)) & 1) != 0;

        for (int i = 0; i < 8; i++) mod[8][size - 1 - i] = ((bits >>> i) & 1) != 0;
        for (int i = 8; i < 15; i++) mod[size - 15 + i][8] = ((bits >>> i) & 1) != 0;
        mod[size - 8][8] = true;
    }

    private static void drawCodewords(boolean[][] mod, boolean[][] fn, byte[] data) {
        int size = mod.length;
        int bitIdx = 0;
        int totalBits = data.length * 8;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                int r = ((right + 1) & 2) == 0 ? size - 1 - vert : vert;
                for (int j = 0; j < 2; j++) {
                    int c = right - j;
                    if (!fn[r][c]) {
                        boolean dark = false;
                        if (bitIdx < totalBits) {
                            dark = (((data[bitIdx >>> 3] & 0xFF) >>> (7 - (bitIdx & 7))) & 1) != 0;
                            bitIdx++;
                        }
                        mod[r][c] = dark;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] mod, boolean[][] fn, int mask) {
        int size = mod.length;
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                if (fn[r][c]) continue;
                boolean invert;
                switch (mask) {
                    case 0: invert = (r + c) % 2 == 0; break;
                    case 1: invert = r % 2 == 0; break;
                    case 2: invert = c % 3 == 0; break;
                    case 3: invert = (r + c) % 3 == 0; break;
                    case 4: invert = (r / 2 + c / 3) % 2 == 0; break;
                    case 5: invert = (r * c) % 2 + (r * c) % 3 == 0; break;
                    case 6: invert = ((r * c) % 2 + (r * c) % 3) % 2 == 0; break;
                    default: invert = ((r + c) % 2 + (r * c) % 3) % 2 == 0; break;
                }
                if (invert) mod[r][c] = !mod[r][c];
            }
        }
    }

    private static int computePenalty(boolean[][] mod) {
        int size = mod.length;
        int penalty = 0;
        for (int r = 0; r < size; r++) {
            int run = 1;
            for (int c = 1; c < size; c++) {
                if (mod[r][c] == mod[r][c - 1]) {
                    run++;
                    if (run == 5) penalty += 3;
                    else if (run > 5) penalty++;
                } else run = 1;
            }
        }
        for (int c = 0; c < size; c++) {
            int run = 1;
            for (int r = 1; r < size; r++) {
                if (mod[r][c] == mod[r - 1][c]) {
                    run++;
                    if (run == 5) penalty += 3;
                    else if (run > 5) penalty++;
                } else run = 1;
            }
        }
        for (int r = 0; r < size - 1; r++) {
            for (int c = 0; c < size - 1; c++) {
                boolean b = mod[r][c];
                if (b == mod[r][c + 1] && b == mod[r + 1][c] && b == mod[r + 1][c + 1]) penalty += 3;
            }
        }
        return penalty;
    }

    private static boolean[][] copyMatrix(boolean[][] src) {
        boolean[][] out = new boolean[src.length][];
        for (int i = 0; i < src.length; i++) out[i] = src[i].clone();
        return out;
    }
}
