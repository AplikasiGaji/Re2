package ch.plum.re2recomp;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;

/** PAK hashing, invalidate/restore and game content detection. Android-free. */
public class PakModTest {
    static void eq(Object a, Object b) { if (!java.util.Objects.equals(a, b)) throw new AssertionError(a + " != " + b); }

    static File pak(File f, String... paths) throws Exception {
        f.getParentFile().mkdirs();
        ByteBuffer b = ByteBuffer.allocate(16 + 48 * paths.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x414B504B).put((byte) 4).put((byte) 0).putShort((short) 0).putInt(paths.length).putInt(0);
        for (int i = 0; i < paths.length; i++) {
            long h = PakFile.pathHash(paths[i]);
            b.position(16 + 48 * i);
            b.putInt((int) h).putInt((int) (h >>> 32)).putLong(1000 + i);
        }
        Files.write(f.toPath(), b.array());
        return f;
    }

    public static void main(String[] args) throws Exception {
        // MurmurHash3 x86_32 with seed 0xFFFFFFFF (values from the reference Python port)
        eq(PakFile.murmur3("".getBytes()), 0x81F16F39);
        eq(PakFile.murmur3("test".getBytes()), 0x65DC7BC1);
        eq(PakFile.pathHash("Natives/X64/A"), PakFile.pathHash("natives/x64/a"));

        File game = Files.createTempDirectory("game").toFile();
        File base = pak(new File(game, "re_chunk_000.pak"), "natives/x64/a", "natives/x64/b");
        byte[] stock = Files.readAllBytes(base.toPath());
        PakFile p = PakFile.open(base);
        long pos = p.entries.get(PakFile.pathHash("natives/x64/a")).get(0);
        byte[] orig;
        try (RandomAccessFile r = new RandomAccessFile(base, "rw")) {
            orig = p.readEntry(r, pos);
            r.seek(pos);
            r.write(new byte[8]);
        }
        eq(PakFile.open(base).entries.containsKey(PakFile.pathHash("natives/x64/a")), false);
        eq(PakFile.restore(base, pos, orig), true);
        eq(Arrays.equals(stock, Files.readAllBytes(base.toPath())), true);
        eq(PakFile.restore(base, pos, orig), false);    // already restored: no write

        pak(new File(game, "re_chunk_000.pak.patch_001.pak"), "natives/x64/c");
        pak(new File(game, "920560/re_dlc_000.pak"), "natives/x64/d");
        pak(new File(game, "DLC/re_dlc_stm_920565.pak"), "natives/x64/e");
        eq(GameContent.installedDlc(game), Arrays.asList(920560, 920565));
        eq(GameContent.nextPatch(game, new java.util.HashSet<>()), 2);
        eq(GameContent.stockPaks(game, new java.util.HashSet<>()).size(), 4);
        System.out.println("PakModTest OK");
    }
}
