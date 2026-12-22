package app.re3.recomp;

import ch.plum.re2recomp.BuildConfig;
import ch.plum.re2recomp.R;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Pulls the largest application icon out of the user's own re3.exe (PE resources, RT_GROUP_ICON).
 * Pure Java, no Android dependencies: returns ARGB pixels (or encoded PNG bytes for 256px icons).
 */
final class PeIcon {
    static final class Image {
        int w, h;
        int[] argb;      // set for DIB icons
        byte[] png;      // set for PNG-compressed icons (typically 256x256)
    }

    private static final int RT_ICON = 3, RT_GROUP_ICON = 14;

    private final RandomAccessFile f;
    private long rsrcRaw, rsrcVa, rsrcSize;
    private long[] secVa, secRaw, secSize;

    private PeIcon(RandomAccessFile f) { this.f = f; }

    static Image extract(File exe) {
        try (RandomAccessFile raf = new RandomAccessFile(exe, "r")) {
            return new PeIcon(raf).run();
        } catch (Throwable t) {
            return null;
        }
    }

    private ByteBuffer read(long off, int len) throws IOException {
        byte[] b = new byte[len];
        f.seek(off);
        f.readFully(b);
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    private long rvaToOff(long rva) {
        for (int i = 0; i < secVa.length; i++)
            if (rva >= secVa[i] && rva < secVa[i] + Math.max(secSize[i], 1)) return secRaw[i] + (rva - secVa[i]);
        return -1;
    }

    private Image run() throws IOException {
        ByteBuffer dos = read(0, 64);
        if (dos.getShort(0) != 0x5A4D) return null;
        long pe = dos.getInt(0x3C) & 0xFFFFFFFFL;
        ByteBuffer h = read(pe, 24 + 240);
        if (h.getInt(0) != 0x00004550) return null;
        int nsec = h.getShort(6) & 0xFFFF;
        int optSize = h.getShort(20) & 0xFFFF;
        int magic = h.getShort(24) & 0xFFFF;
        int ddOff = 24 + (magic == 0x20B ? 112 : 96);
        long rsrcDirRva = h.getInt(ddOff + 2 * 8) & 0xFFFFFFFFL;
        if (rsrcDirRva == 0) return null;
        ByteBuffer st = read(pe + 24 + optSize, nsec * 40);
        secVa = new long[nsec]; secRaw = new long[nsec]; secSize = new long[nsec];
        for (int i = 0; i < nsec; i++) {
            int o = i * 40;
            long vs = st.getInt(o + 8) & 0xFFFFFFFFL, va = st.getInt(o + 12) & 0xFFFFFFFFL;
            long rs = st.getInt(o + 16) & 0xFFFFFFFFL, rp = st.getInt(o + 20) & 0xFFFFFFFFL;
            secVa[i] = va; secRaw[i] = rp; secSize[i] = Math.max(vs, rs);
        }
        rsrcRaw = rvaToOff(rsrcDirRva);
        if (rsrcRaw < 0) return null;
        rsrcVa = rsrcDirRva;

        long groupData = findFirstData(RT_GROUP_ICON, -1);
        if (groupData < 0) return null;
        long[] gd = dataEntry(groupData);
        ByteBuffer grp = read(gd[0], (int) Math.min(gd[1], 4096));
        int count = grp.getShort(4) & 0xFFFF;
        int bestId = -1; long bestScore = -1;
        for (int i = 0; i < count && 6 + i * 14 + 14 <= grp.capacity(); i++) {
            int o = 6 + i * 14;
            int w = grp.get(o) & 0xFF; if (w == 0) w = 256;
            int bits = grp.getShort(o + 6) & 0xFFFF;
            int id = grp.getShort(o + 12) & 0xFFFF;
            long score = (long) w * 100 + bits;
            if (score > bestScore) { bestScore = score; bestId = id; }
        }
        if (bestId < 0) return null;
        long iconData = findFirstData(RT_ICON, bestId);
        if (iconData < 0) return null;
        long[] id = dataEntry(iconData);
        if (id[1] <= 0 || id[1] > (4 << 20)) return null;
        ByteBuffer ic = read(id[0], (int) id[1]);
        return decode(ic);
    }

    /** Returns file offset of the IMAGE_RESOURCE_DATA_ENTRY for the first language of (type, name). name==-1: first name. */
    private long findFirstData(int type, int name) throws IOException {
        long typeDir = subdir(0, type);
        if (typeDir < 0) return -1;
        long nameDir = name < 0 ? firstSub(typeDir) : subdir(typeDir, name);
        if (nameDir < 0) return -1;
        ByteBuffer d = read(rsrcRaw + nameDir, 16);
        int n = (d.getShort(12) & 0xFFFF) + (d.getShort(14) & 0xFFFF);
        if (n == 0) return -1;
        ByteBuffer e = read(rsrcRaw + nameDir + 16, 8);
        long off = e.getInt(4) & 0xFFFFFFFFL;
        return (off & 0x80000000L) != 0 ? -1 : rsrcRaw + off;
    }

    private long subdir(long dirOff, int id) throws IOException {
        ByteBuffer d = read(rsrcRaw + dirOff, 16);
        int named = d.getShort(12) & 0xFFFF, ids = d.getShort(14) & 0xFFFF;
        ByteBuffer ents = read(rsrcRaw + dirOff + 16, (named + ids) * 8);
        for (int i = named; i < named + ids; i++) {
            if ((ents.getInt(i * 8) & 0xFFFFFFFFL) == (id & 0xFFFFFFFFL)) {
                long off = ents.getInt(i * 8 + 4) & 0xFFFFFFFFL;
                return (off & 0x80000000L) != 0 ? (off & 0x7FFFFFFFL) : -1;
            }
        }
        return -1;
    }

    private long firstSub(long dirOff) throws IOException {
        ByteBuffer d = read(rsrcRaw + dirOff, 16);
        int n = (d.getShort(12) & 0xFFFF) + (d.getShort(14) & 0xFFFF);
        if (n == 0) return -1;
        long off = read(rsrcRaw + dirOff + 16, 8).getInt(4) & 0xFFFFFFFFL;
        return (off & 0x80000000L) != 0 ? (off & 0x7FFFFFFFL) : -1;
    }

    /** {fileOffset, size} of the resource payload. */
    private long[] dataEntry(long fileOff) throws IOException {
        ByteBuffer d = read(fileOff, 16);
        long rva = d.getInt(0) & 0xFFFFFFFFL, size = d.getInt(4) & 0xFFFFFFFFL;
        return new long[] { rvaToOff(rva), size };
    }

    private static Image decode(ByteBuffer b) {
        Image img = new Image();
        if (b.getInt(0) == 0x474E5089) { // \x89PNG
            img.png = b.array();
            img.w = img.h = 256;
            return img;
        }
        int hdr = b.getInt(0);
        int w = b.getInt(4), h = b.getInt(8) / 2;
        int bpp = b.getShort(14) & 0xFFFF;
        int comp = b.getInt(16);
        if (hdr < 40 || comp != 0 || w <= 0 || h <= 0 || w > 512 || h > 512) return null;
        int colors = b.getInt(32);
        int pal = (bpp <= 8) ? (colors != 0 ? colors : 1 << bpp) : 0;
        int palOff = hdr, pixOff = hdr + pal * 4;
        int rowBytes = ((w * bpp + 31) / 32) * 4;
        int maskOff = pixOff + rowBytes * h;
        int maskRow = ((w + 31) / 32) * 4;
        int[] out = new int[w * h];
        boolean anyAlpha = false;
        for (int y = 0; y < h; y++) {
            int src = pixOff + (h - 1 - y) * rowBytes;
            for (int x = 0; x < w; x++) {
                int argb;
                switch (bpp) {
                    case 32: {
                        int p = b.getInt(src + x * 4);
                        argb = p; if ((p >>> 24) != 0) anyAlpha = true; break;
                    }
                    case 24: {
                        int o = src + x * 3;
                        argb = 0xFF000000 | ((b.get(o + 2) & 0xFF) << 16) | ((b.get(o + 1) & 0xFF) << 8) | (b.get(o) & 0xFF);
                        break;
                    }
                    case 8: {
                        int idx = b.get(src + x) & 0xFF;
                        argb = 0xFF000000 | (b.getInt(palOff + idx * 4) & 0xFFFFFF); break;
                    }
                    case 4: {
                        int v = b.get(src + x / 2) & 0xFF;
                        int idx = (x & 1) == 0 ? v >> 4 : v & 15;
                        argb = 0xFF000000 | (b.getInt(palOff + idx * 4) & 0xFFFFFF); break;
                    }
                    default: return null;
                }
                out[y * w + x] = argb;
            }
        }
        if (bpp != 32 || !anyAlpha) {
            for (int y = 0; y < h; y++) {
                int mrow = maskOff + (h - 1 - y) * maskRow;
                for (int x = 0; x < w; x++) {
                    int bit = (b.get(mrow + x / 8) >> (7 - (x & 7))) & 1;
                    if (bit != 0) out[y * w + x] = 0; else if (bpp == 32) out[y * w + x] |= 0xFF000000;
                }
            }
        }
        img.w = w; img.h = h; img.argb = out;
        return img;
    }
}
