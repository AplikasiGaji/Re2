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

    /** Unpacks into a temp folder first, so a bad zip leaves the old pack in place. */
    static int install(InputStream in, File user, String kind) throws IOException {
        File to = dir(user, kind), tmp = new File(to.getPath() + ".tmp");
        tmp.mkdirs();
        File[] old = tmp.listFiles();
        if (old != null) for (File x : old) x.delete();
        PushbackInputStream head = new PushbackInputStream(in, 4);
        byte[] magic = new byte[4];
        int got4 = 0;
        for (int n; got4 < 4 && (n = head.read(magic, got4, 4 - got4)) > 0; ) got4 += n;
        head.unread(magic, 0, got4);
        if (got4 < 4 || magic[0] != 'P' || magic[1] != 'K')
            throw new IOException("harus .zip berisi .so Android arm64 (.tar.gz / .tar.zst tidak dibaca)");
        ZipInputStream zip = new ZipInputStream(head);
        boolean dll = false;
        byte[] buf = new byte[65536];
        long total = 0;
        for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
            String name = new File(e.getName()).getName();   // drops any path: no zip slip
            if (!e.isDirectory() && name.toLowerCase(Locale.ROOT).endsWith(".dll")) dll = true;
            if (e.isDirectory() || !name.endsWith(".so")) continue;
            File out = new File(tmp, name);
            try (OutputStream os = new FileOutputStream(out)) {
                for (int n; (n = zip.read(buf)) > 0; ) {
                    if ((total += n) > 256L << 20) throw new IOException("zip terlalu besar");
                    os.write(buf, 0, n);
                }
            }
            if (!arm64(out)) throw new IOException(name + " bukan library arm64");
        }
        String[] got = tmp.list();
        if (got == null || got.length == 0) throw new IOException(dll
            ? "ini paket DLL Windows (x86/x64), butuh build .so Android arm64"
            : "tidak ada file .so di dalam zip");
        remove(user, kind);
        to.delete();
        if (!tmp.renameTo(to)) throw new IOException("gagal menyimpan");
        return got.length;
    }

    private static boolean arm64(File f) throws IOException {
        byte[] h = new byte[20];
        try (DataInputStream d = new DataInputStream(new FileInputStream(f))) { d.readFully(h); }
        catch (EOFException e) { return false; }
        return h[0] == 0x7f && h[1] == 'E' && h[2] == 'L' && h[3] == 'F' && h[4] == 2 && (h[18] & 255) == 183;
    }
}
