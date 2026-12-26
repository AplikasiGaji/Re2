package ch.plum.re2recomp;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Per-game custom DXVK / vkd3d-proton libraries (Android arm64 .so). Stored only; no engine loads them yet. */
final class RuntimePacks {
    static final List<String> KINDS = Arrays.asList("dxvk", "vkd3d");

    private static File dir(File user, String kind) { return new File(user, "runtime/" + kind); }

    private static final String[] VKD3D = { "libvkd3d-proton-d3d12core.so", "libvkd3d-proton-d3d12.so" };

    /** dlopen cannot use shared storage: copy vkd3d-proton (import first, else APK assets) into app storage.
     *  Returns that folder, or null when either library is missing. */
    static String stageVkd3d(android.content.Context c, File user) {
        File to = new File(c.getFilesDir(), "runtime/vkd3d");
        to.mkdirs();
        boolean imported = true;
        for (String n : VKD3D) imported &= new File(dir(user, "vkd3d"), n).isFile();
        byte[] buf = new byte[65536];
        for (String n : VKD3D) {
            try (InputStream in = imported ? new FileInputStream(new File(dir(user, "vkd3d"), n))
                                           : c.getAssets().open("runtime/vkd3d/" + n);
                 OutputStream out = new FileOutputStream(new File(to, n))) {
                for (int k; (k = in.read(buf)) > 0; ) out.write(buf, 0, k);
            } catch (IOException e) {
                android.util.Log.w("RE2Recomp", "vkd3d: " + n + ": " + e);
                return null;
            }
        }
        return to.getAbsolutePath();
    }

    static int count(File user, String kind) {
        String[] f = dir(user, kind).list();
        return f == null ? 0 : f.length;
    }

    static void remove(File user, String kind) {
        File[] f = dir(user, kind).listFiles();
        if (f != null) for (File x : f) x.delete();
    }

    /** Unpacks a .zip, .tar.gz or .tar.zst into a temp folder first, so a bad pack leaves the old one in place. */
    static int install(InputStream in, File user, String kind) throws IOException {
        File to = dir(user, kind), tmp = new File(to.getPath() + ".tmp");
        tmp.mkdirs();
        File[] old = tmp.listFiles();
        if (old != null) for (File x : old) x.delete();
        PushbackInputStream head = new PushbackInputStream(in, 4);
        byte[] m = new byte[4];
        int got4 = 0;
        for (int n; got4 < 4 && (n = head.read(m, got4, 4 - got4)) > 0; ) got4 += n;
        head.unread(m, 0, got4);
        Unpack u = new Unpack(tmp);
        if (got4 == 4 && m[0] == 'P' && m[1] == 'K') {
            ZipInputStream zip = new ZipInputStream(head);
            for (ZipEntry e; (e = zip.getNextEntry()) != null; )
                if (!e.isDirectory()) u.entry(e.getName(), zip);
        } else if (got4 == 4 && m[0] == 0x1f && (m[1] & 255) == 0x8b) {
            untar(new GZIPInputStream(head), u);
        } else if (got4 == 4 && m[0] == 0x28 && (m[1] & 255) == 0xb5 && m[2] == 0x2f && (m[3] & 255) == 0xfd) {
            try (InputStream z = new com.github.luben.zstd.ZstdInputStream(head)) { untar(z, u); }
        } else {
            throw new IOException("format tidak dikenal (pakai .zip, .tar.gz atau .tar.zst)");
        }
        String[] got = tmp.list();
        if (got == null || got.length == 0) throw new IOException(u.dll
            ? "ini paket DLL Windows (x86/x64), butuh build .so Android arm64"
            : "tidak ada file .so di dalam paket");
        if (kind.equals("vkd3d"))
            for (String n : VKD3D)
                if (!new File(tmp, n).isFile()) throw new IOException("paket tidak lengkap: " + n + " tidak ada");
        remove(user, kind);
        to.delete();
        if (!tmp.renameTo(to)) throw new IOException("gagal menyimpan");
        return got.length;
    }

    /** Writes the arm64 libraries of a pack, without their folders (so no path can escape). */
    private static final class Unpack {
        final File to;
        boolean dll;
        long total;
        Unpack(File to) { this.to = to; }

        void entry(String path, InputStream in) throws IOException {
            String name = new File(path).getName();
            if (name.toLowerCase(Locale.ROOT).endsWith(".dll")) dll = true;
            if (!name.endsWith(".so")) return;
            File out = new File(to, name);
            byte[] buf = new byte[65536];
            try (OutputStream os = new FileOutputStream(out)) {
                for (int n; (n = in.read(buf)) > 0; ) {
                    if ((total += n) > 256L << 20) throw new IOException("paket terlalu besar");
                    os.write(buf, 0, n);
                }
            }
            if (!arm64(out)) throw new IOException(name + " bukan library arm64");
        }
    }

    /** Just enough of tar: regular files, by name. Long-name and pax records are skipped. */
    private static void untar(InputStream in, Unpack u) throws IOException {
        DataInputStream tar = new DataInputStream(in);
        byte[] h = new byte[512], buf = new byte[65536];
        while (true) {
            try { tar.readFully(h); } catch (EOFException e) { return; }
            if (h[0] == 0) return;
            String name = field(h, 0, 100);
            long size;
            try { size = Long.parseLong(field(h, 124, 12).trim(), 8); }
            catch (NumberFormatException e) { throw new IOException("tar rusak"); }
            if (size < 0 || size > 1L << 30) throw new IOException("tar rusak");
            final long[] left = { size };
            InputStream body = new InputStream() {
                @Override public int read() throws IOException {
                    byte[] one = new byte[1];
                    return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
                }
                @Override public int read(byte[] b, int off, int len) throws IOException {
                    if (left[0] <= 0) return -1;
                    int n = tar.read(b, off, (int) Math.min(len, left[0]));
                    if (n < 0) throw new EOFException("tar terpotong");
                    left[0] -= n;
                    return n;
                }
            };
            if (h[156] == '0' || h[156] == 0) u.entry(name, body);
            while (body.read(buf) > 0) { }
            for (long pad = (512 - size % 512) % 512; pad > 0; pad--) tar.readByte();
        }
    }

    private static String field(byte[] h, int at, int len) {
        int n = 0;
        while (n < len && h[at + n] != 0) n++;
        return new String(h, at, n, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static boolean arm64(File f) throws IOException {
        byte[] h = new byte[20];
        try (DataInputStream d = new DataInputStream(new FileInputStream(f))) { d.readFully(h); }
        catch (EOFException e) { return false; }
        return h[0] == 0x7f && h[1] == 'E' && h[2] == 'L' && h[3] == 'F' && h[4] == 2 && (h[18] & 255) == 183;
    }
}
