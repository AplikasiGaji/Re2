package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

/**
 * Android-free helpers for RE Engine "DSSS" save files (as used by RE3 Remake on PC).
 *
 * Layout facts (verified against real files): a 16-byte header starting with "DSSS", then an encrypted body whose
 * 8-byte block at offset 0x18 identifies the Steam account the file belongs to, and a trailing 4-byte checksum =
 * MurmurHash3_x86_32(seed 0xFFFFFFFF) over every byte before it. The body key is account independent, so a save made
 * for another account becomes usable by copying that 8-byte block from a save of the target account and
 * recomputing the checksum. The body itself is never decrypted or changed.
 */
final class SaveStamp {
    private SaveStamp() { }

    static final int ID_OFF = 0x18, ID_LEN = 8, MIN_LEN = 0x20 + 4;
    private static final int SEED = 0xFFFFFFFF;

    static boolean isDsss(byte[] d) {
        return d != null && d.length >= MIN_LEN && d[0] == 'D' && d[1] == 'S' && d[2] == 'S' && d[3] == 'S';
    }

    static byte[] idBlock(byte[] d) {
        if (!isDsss(d)) return null;
        byte[] b = new byte[ID_LEN];
        System.arraycopy(d, ID_OFF, b, 0, ID_LEN);
        return b;
    }

    static int murmur3(byte[] data, int len, int seed) {
        int h = seed;
        int n = len & ~3;
        for (int i = 0; i < n; i += 4) {
            int k = (data[i] & 0xff) | (data[i + 1] & 0xff) << 8 | (data[i + 2] & 0xff) << 16 | (data[i + 3] & 0xff) << 24;
            k *= 0xcc9e2d51; k = Integer.rotateLeft(k, 15); k *= 0x1b873593;
            h ^= k; h = Integer.rotateLeft(h, 13); h = h * 5 + 0xe6546b64;
        }
        int k = 0;
        switch (len & 3) {
            case 3: k ^= (data[n + 2] & 0xff) << 16;
            case 2: k ^= (data[n + 1] & 0xff) << 8;
            case 1: k ^= (data[n] & 0xff);
                k *= 0xcc9e2d51; k = Integer.rotateLeft(k, 15); k *= 0x1b873593; h ^= k;
            default: break;
        }
        h ^= len;
        h ^= h >>> 16; h *= 0x85ebca6b; h ^= h >>> 13; h *= 0xc2b2ae35; h ^= h >>> 16;
        return h;
    }

    static int checksumOf(byte[] d) { return murmur3(d, d.length - 4, SEED); }

    static int storedChecksum(byte[] d) {
        int n = d.length;
        return (d[n - 4] & 0xff) | (d[n - 3] & 0xff) << 8 | (d[n - 2] & 0xff) << 16 | (d[n - 1] & 0xff) << 24;
    }

    static boolean verify(byte[] d) { return isDsss(d) && checksumOf(d) == storedChecksum(d); }

    static void writeChecksum(byte[] d) {
        int c = checksumOf(d), n = d.length;
        d[n - 4] = (byte) c; d[n - 3] = (byte) (c >>> 8); d[n - 2] = (byte) (c >>> 16); d[n - 1] = (byte) (c >>> 24);
    }

    /** Copies {@code block} into the account slot and fixes the checksum. Returns false if {@code d} is not a DSSS save. */
    static boolean restamp(byte[] d, byte[] block) {
        if (!isDsss(d) || block == null || block.length != ID_LEN) return false;
        System.arraycopy(block, 0, d, ID_OFF, ID_LEN);
        writeChecksum(d);
        return true;
    }
}
