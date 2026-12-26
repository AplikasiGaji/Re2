package ch.plum.re2recomp;

import net.sf.sevenzipjbinding.*;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds games and DLC in a listing of files (folders, ZIP, RAR/RAR5) and installs them. Android-free.
 * Sources are only read; they are moved only when the caller says they already belong to the app.
 */
final class GameLibrary {
    private GameLibrary() { }

    static final String[] GAMES = { "re2", "re3", "re7", "re4" };    // same order as HomeActivity.TITLES

    interface Opener { InputStream open() throws IOException; }
    interface Channel { FileChannel open() throws IOException; }
    interface Progress { void update(String file, long done, long total); }

    /** One file as listed by the caller. file is null for documents picked through Android's picker. */
    static final class Src {
        final String path; final long size; final File file; final Opener opener; final Channel channel;
        long crc = -1;                                      // of an archive entry, when the archive records one
        final List<File> volumes = new ArrayList<>();       // of an archive: the files it was read from
        long leftover;                                      // of an archive: bytes that belong to no pack
        Src(String path, long size, File file, Opener opener, Channel channel) {
            this.path = path.replace('\\', '/'); this.size = size; this.file = file;
            this.opener = opener; this.channel = channel;
        }
        static Src of(String path, File f) {
            return new Src(path, f.length(), f, () -> new FileInputStream(f), () -> new FileInputStream(f).getChannel());
        }
    }

    static final class Item {
        final String target; final long size; final Src src; final int index;   // index >= 0: inside an archive
        Item(String target, long size, Src src, int index) {
            this.target = target; this.size = size; this.src = src; this.index = index;
        }
    }

    /** What can be installed in one go: a game (with any DLC beside it) or loose DLC of one game. */
    static final class Pack {
        final String game, label;
        boolean base;
        Src archive;                                    // null: plain files
        final List<Item> items = new ArrayList<>();
        final Set<Integer> dlc = new TreeSet<>();
        Pack(String game, String label, boolean base) { this.game = game; this.label = label; this.base = base; }
        long bytes() { long n = 0; for (Item i : items) n += i.size; return n; }
        /** Every file is already in dest at its size. */
        boolean installedIn(File dest) {
            for (Item i : items) {
                File f = new File(dest, i.target);
                if (!f.isFile() || f.length() != i.size) return false;
            }
            return true;
        }
    }

    static Map<Integer, String> dlcNames(String game) {
        if (game.equals("re4")) return Collections.emptyMap();   // no DLC list yet; its files move with the game
        return game.equals("re7") ? GameContent.DLC_RE7 : game.equals("re3") ? GameContent.DLC_RE3 : GameContent.DLC;
    }

    private static String gameOfDlc(int id) {
        for (String g : GAMES) if (dlcNames(g).containsKey(id)) return g;
        return null;
    }

    // ---- planning ---------------------------------------------------------------------------------------------

    private static final Pattern DLC_DIR = Pattern.compile("(?i)^((?:.*/)?)(\\d{6,7})/re_dlc_000\\.pak$");
    private static final Pattern DLC_PAK = Pattern.compile("(?i)^(?:.*/)?(re_dlc_(?:stm_)?(\\d{6,7})\\.pak)$");

    private static String dirOf(String p) { return p.substring(0, p.lastIndexOf('/') + 1); }

    private static boolean unsafe(String p) {
        return p.startsWith("/") || ("/" + p + "/").contains("/../") || p.startsWith("__MACOSX/")
                || GameImporter.skipped(p);
    }

    /** Groups plain files or archive entries into packs. idx[i] is the archive index of files.get(i), or null. */
    private static List<Pack> plan(List<Src> files, List<Integer> idx, String label) {
        TreeMap<String, String> roots = new TreeMap<>(Collections.reverseOrder());   // deepest first
        Set<String> exes = new HashSet<>(), paks = new HashSet<>();
        for (Src s : files) {
            String low = s.path.toLowerCase(Locale.ROOT), name = low.substring(low.lastIndexOf('/') + 1);
            if (name.equals("re_chunk_000.pak")) paks.add(dirOf(s.path));
            for (String g : GAMES) if (name.equals(g + ".exe")) exes.add(dirOf(s.path) + "\n" + g);
        }
        for (String e : exes) {
            String[] p = e.split("\n", -1);
            if (paks.contains(p[0])) roots.put(p[0], p[1]);
        }
        Map<String, Pack> games = new LinkedHashMap<>(), loose = new LinkedHashMap<>();
        Map<String, Integer> dlcDirs = new HashMap<>();
        for (Src s : files) {
            Matcher m = DLC_DIR.matcher(s.path);
            if (m.matches() && gameOfDlc(Integer.parseInt(m.group(2))) != null)
                dlcDirs.put(m.group(1) + m.group(2) + "/", Integer.parseInt(m.group(2)));
        }
        for (int i = 0; i < files.size(); i++) {
            Src s = files.get(i);
            if (unsafe(s.path)) continue;
            int at = idx == null ? -1 : idx.get(i);
            String root = null;
            for (String r : roots.keySet()) if (s.path.startsWith(r)) { root = r; break; }
            if (root != null) {
                String game = roots.get(root), rel = s.path.substring(root.length());
                // the other games keep their own subfolders inside RE2's
                if (rel.startsWith("re3/") || rel.startsWith("re4/") || rel.startsWith("re7/")) continue;
                String where = root;
                Pack p = games.computeIfAbsent(root, r -> new Pack(game,
                        where.isEmpty() ? label : label + "/" + where.substring(0, where.length() - 1), true));
                Matcher a = DLC_DIR.matcher(rel), b = DLC_PAK.matcher(rel);
                // DLC in an extra folder ("DLC/920560/...") goes where the game looks for it
                if (a.matches() && !a.group(1).isEmpty()) rel = a.group(2) + "/re_dlc_000.pak";
                else if (b.matches() && !rel.equalsIgnoreCase(b.group(1)) && !rel.equalsIgnoreCase("dlc/" + b.group(1)))
                    rel = "dlc/" + b.group(1).toLowerCase(Locale.ROOT);
                p.items.add(new Item(rel, s.size, s, at));
                a = DLC_DIR.matcher(rel);
                b = DLC_PAK.matcher(rel);
                int id = a.matches() ? Integer.parseInt(a.group(2)) : b.matches() ? Integer.parseInt(b.group(2)) : 0;
                if (dlcNames(game).containsKey(id)) p.dlc.add(id);
                continue;
            }
            int id = 0;
            String target = null;
            for (Map.Entry<String, Integer> d : dlcDirs.entrySet())
                if (s.path.startsWith(d.getKey())) { id = d.getValue(); target = id + "/" + s.path.substring(d.getKey().length()); }
            Matcher b = DLC_PAK.matcher(s.path);
            if (target == null && b.matches()) { id = Integer.parseInt(b.group(2)); target = "dlc/" + b.group(1).toLowerCase(Locale.ROOT); }
            String game = target == null ? null : gameOfDlc(id);
            if (game == null) continue;
            Pack p = loose.computeIfAbsent(game, g -> new Pack(g, label, false));
            boolean twice = false;
            for (Item it : p.items) twice |= it.target.equalsIgnoreCase(target);
            if (twice) continue;
            p.items.add(new Item(target, s.size, s, at));
            p.dlc.add(id);
        }
        List<Pack> out = new ArrayList<>(games.values());
        out.addAll(loose.values());
        return out;
    }

    static boolean isArchive(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        // of a multi-volume RAR only the first volume is opened
        if (n.matches(".*\\.part\\d+\\.rar")) return n.matches(".*\\.part0*1\\.rar");
        return n.endsWith(".zip") || n.endsWith(".rar");
    }

    /** All packs among the listed files. Archives that cannot be read are reported in errors. */
    static List<Pack> analyze(List<Src> listed, String label, List<String> errors) {
        List<Src> plain = new ArrayList<>();
        List<Pack> out = new ArrayList<>();
        for (Src s : listed) {
            if (!isArchive(s.path)) { plain.add(s); continue; }
            String name = s.path.substring(s.path.lastIndexOf('/') + 1);
            try (Archive a = new Archive(s)) {
                List<Src> inside = new ArrayList<>();
                List<Integer> idx = new ArrayList<>();
                String stem = name.substring(0, name.lastIndexOf('.'));
                for (int i = 0; i < a.in.getNumberOfItems(); i++) {
                    if (Boolean.TRUE.equals(a.in.getProperty(i, PropID.IS_FOLDER))) continue;
                    String path = String.valueOf(a.in.getProperty(i, PropID.PATH));
                    // "920560.zip" holding a bare re_dlc_000.pak
                    if (stem.matches("\\d{6,7}") && path.equalsIgnoreCase("re_dlc_000.pak")) path = stem + "/" + path;
                    Long size = (Long) a.in.getProperty(i, PropID.SIZE);
                    inside.add(new Src(path, size == null ? 0 : size, null, null, null));
                    Integer crc = (Integer) a.in.getProperty(i, PropID.CRC);
                    if (crc != null) inside.get(inside.size() - 1).crc = crc & 0xFFFFFFFFL;
                    idx.add(i);
                }
                List<Pack> packs = plan(inside, idx, name);
                Set<Integer> used = new HashSet<>();
                for (Pack p : packs) { p.archive = s; for (Item it : p.items) used.add(it.index); out.add(p); }
                s.leftover = 0;
                for (int k = 0; k < inside.size(); k++)
                    if (!used.contains(idx.get(k)) && !GameImporter.skipped(inside.get(k).path)) s.leftover += inside.get(k).size;
                s.volumes.clear();
                s.volumes.addAll(a.files);
            } catch (IOException | RuntimeException | LinkageError e) {
                errors.add(name + ": " + e.getMessage());
            }
        }
        out.addAll(plan(plain, null, label));
        out.sort((x, y) -> x.base == y.base ? x.game.compareTo(y.game) : x.base ? -1 : 1);
        return out;
    }

    /** Every file below root, as deep as a game install inside a download folder can reasonably sit. */
    static List<Src> walk(File root) {
        List<Src> out = new ArrayList<>();
        walk(root, "", 0, out);
        return out;
    }

    private static void walk(File dir, String prefix, int depth, List<Src> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        Arrays.sort(list);
        for (File f : list) {
            if (f.isDirectory()) { if (depth < 8 && !f.getName().startsWith(".")) walk(f, prefix + f.getName() + "/", depth + 1, out); }
            else out.add(Src.of(prefix + f.getName(), f));
        }
    }

    // ---- archives ---------------------------------------------------------------------------------------------

    /** 7-Zip over a seekable channel; multi-volume RARs find their other parts beside the first file. */
    static final class Archive implements Closeable {
        final IInArchive in;
        private final List<Closeable> open = new ArrayList<>();
        final List<File> files = new ArrayList<>();

        private static boolean loaded;

        /** The Android build of 7-Zip-JBinding does not load its native library by itself. */
        private static synchronized void load() throws IOException {
            if (loaded) return;
            System.loadLibrary("7-Zip-JBinding");
            try { SevenZip.initLoadedLibraries(); }
            catch (SevenZipNativeInitializationException e) { throw new IOException(e); }
            loaded = true;
        }

        Archive(Src s) throws IOException {
            load();
            if (s.file != null) files.add(s.file);
            try {
                in = SevenZip.openInArchive(null, stream(s.channel.open()), new Volumes(s.file));
            } catch (IOException | RuntimeException e) {
                closeStreams();
                throw e;
            }
        }

        private IInStream stream(FileChannel ch) {
            open.add(ch);
            return new IInStream() {
                @Override public long seek(long off, int origin) throws SevenZipException {
                    try {
                        long base = origin == SEEK_SET ? 0 : origin == SEEK_CUR ? ch.position() : ch.size();
                        ch.position(base + off);
                        return ch.position();
                    } catch (IOException e) { throw new SevenZipException(e); }
                }
                @Override public int read(byte[] data) throws SevenZipException {
                    try { return Math.max(0, ch.read(ByteBuffer.wrap(data))); }
                    catch (IOException e) { throw new SevenZipException(e); }
                }
                @Override public void close() throws IOException { ch.close(); }
            };
        }

        private final class Volumes implements IArchiveOpenCallback, IArchiveOpenVolumeCallback {
            private final File first;
            private String current;
            Volumes(File first) { this.first = first; current = first == null ? "archive" : first.getPath(); }
            @Override public void setTotal(Long files, Long bytes) { }
            @Override public void setCompleted(Long files, Long bytes) { }
            @Override public Object getProperty(PropID id) { return id == PropID.NAME ? current : null; }
            @Override public IInStream getStream(String name) throws SevenZipException {
                if (first == null) return null;
                File f = new File(first.getParentFile(), new File(name).getName());
                if (!f.isFile()) return null;
                try {
                    current = f.getPath();
                    if (!files.contains(f)) files.add(f);
                    return stream(new FileInputStream(f).getChannel());
                }
                catch (IOException e) { throw new SevenZipException(e); }
            }
        }

        private void closeStreams() {
            for (Closeable c : open) try { c.close(); } catch (IOException ignored) { }
        }

        @Override public void close() throws IOException {
            try { in.close(); } finally { closeStreams(); }
        }
    }

    // ---- installing -------------------------------------------------------------------------------------------

    static final class Cancelled extends IOException { Cancelled() { super("cancelled"); } }
    static final class NoSpace extends IOException {
        final long need, free;
        NoSpace(long need, long free) { super("no space"); this.need = need; this.free = free; }
    }

    static final class Job {
        volatile boolean cancelled;
        private final Progress progress;
        private long done, total, last;
        long moved;     // bytes whose source is gone because the file was moved
        Job(Progress progress) { this.progress = progress; }

        private void count(String file, long n) throws Cancelled {
            if (cancelled) throw new Cancelled();
            done += n;
            long now = System.nanoTime();
            if (now - last < 200_000_000L && done < total) return;
            last = now;
            progress.update(file, done, total);
        }

        /**
         * @param move move plain files: rename, or else copy and delete one file at a time
         * @param free bytes available on dest's volume
         */
        void install(Pack p, File dest, boolean move, long free) throws IOException {
            install(p, dest, move, free, false);
        }

        /** @param exact the source will be deleted: a same-sized file already in dest must also have the same content */
        void install(Pack p, File dest, boolean move, long free, boolean exact) throws IOException {
            List<Item> todo = new ArrayList<>();
            long need = 0;
            done = 0; total = p.bytes();
            for (Item i : p.items) {
                File f = new File(dest, i.target);
                if (!f.getCanonicalPath().startsWith(dest.getCanonicalPath() + File.separator))
                    throw new IOException("unsafe path " + i.target);
                if (f.isFile() && f.length() == i.size && (!exact || same(i, f))) { count(i.target, i.size); continue; }
                todo.add(i);
                if (!move || p.archive != null) need += i.size;
            }
            if (need > 0 && need > free - (500L << 20)) throw new NoSpace(need, free);
            // the two files a scan recognises a game by go last, so an interrupted move is found again
            todo.sort(java.util.Comparator.comparing((Item i) -> {
                String t = i.target.toLowerCase(Locale.ROOT);
                return t.equals("re_chunk_000.pak") || t.matches("re\\d\\.exe");
            }));
            if (p.archive == null) for (Item i : todo) copy(i, dest, move);
            else extract(p.archive, todo, dest);
            for (Item i : p.items) {
                File f = new File(dest, i.target);
                boolean pak = i.target.toLowerCase(Locale.ROOT).endsWith(".pak");
                if (!f.isFile() || (i.size > 0 && f.length() != i.size) || (pak && !PakFile.isPak(f))) {
                    if (!move) f.delete();
                    throw new IOException("damaged or incomplete: " + i.target);
                }
            }
        }

        private boolean same(Item i, File f) throws IOException {
            if (i.index >= 0) {
                if (i.src.crc < 0) return false;
                java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                byte[] buf = new byte[1 << 20];
                try (InputStream in = new FileInputStream(f)) {
                    for (int n; (n = in.read(buf)) > 0; ) { if (cancelled) throw new Cancelled(); crc.update(buf, 0, n); }
                }
                return crc.getValue() == i.src.crc;
            }
            try (InputStream a = i.src.opener.open(); DataInputStream b = new DataInputStream(new FileInputStream(f))) {
                byte[] x = new byte[1 << 20], y = new byte[1 << 20];
                for (int n; (n = a.read(x)) > 0; ) {
                    if (cancelled) throw new Cancelled();
                    b.readFully(y, 0, n);
                    for (int k = 0; k < n; k++) if (x[k] != y[k]) return false;
                }
            } catch (EOFException e) {
                return false;
            }
            return true;
        }

        private static File part(File out) {
            File parent = out.getParentFile();
            if (parent != null) parent.mkdirs();
            return new File(out.getPath() + ".part");
        }

        private static void finish(File part, File out) throws IOException {
            if (part.renameTo(out)) return;
            out.delete();
            if (!part.renameTo(out)) throw new IOException("cannot write " + out);
        }

        private void copy(Item i, File dest, boolean move) throws IOException {
            File out = new File(dest, i.target), part = part(out);
            if (move && i.src.file != null) {
                if (i.src.file.renameTo(out)) { moved += i.size; count(i.target, i.size); return; }
                long free = dest.getUsableSpace();
                if (free > 0 && i.size > free - (200L << 20)) throw new NoSpace(i.size, free);
            }
            byte[] buf = new byte[1 << 20];
            try (InputStream in = i.src.opener.open(); OutputStream o = new FileOutputStream(part)) {
                for (int n; (n = in.read(buf)) > 0; ) { o.write(buf, 0, n); count(i.target, n); }
            } catch (IOException e) {
                part.delete();
                throw e;
            }
            finish(part, out);
            if (move && i.src.file != null && out.length() == i.src.file.length() && i.src.file.delete())
                moved += i.size;
        }

        private void extract(Src archive, List<Item> todo, File dest) throws IOException {
            if (todo.isEmpty()) return;
            Map<Integer, Item> byIndex = new HashMap<>();
            for (Item i : todo) byIndex.put(i.index, i);
            int[] indices = byIndex.keySet().stream().mapToInt(Integer::intValue).sorted().toArray();
            Extract cb = new Extract(byIndex, dest);
            try (Archive a = new Archive(archive)) {
                a.in.extract(indices, false, cb);
            } catch (IOException | RuntimeException e) {
                if (cancelled) throw new Cancelled();
                throw cb.error != null ? cb.error : new IOException(e.getMessage(), e);
            } finally {
                cb.abort();
            }
            if (cb.error != null) throw cb.error;
        }

        private final class Extract implements IArchiveExtractCallback, ICryptoGetTextPassword {
            private final Map<Integer, Item> items;
            private final File dest;
            private OutputStream out;
            private File part, target;
            IOException error;
            Extract(Map<Integer, Item> items, File dest) { this.items = items; this.dest = dest; }

            @Override public ISequentialOutStream getStream(int index, ExtractAskMode mode) throws SevenZipException {
                Item i = items.get(index);
                if (mode != ExtractAskMode.EXTRACT || i == null) return null;
                target = new File(dest, i.target);
                part = part(target);
                try { out = new FileOutputStream(part); }
                catch (IOException e) { error = e; throw new SevenZipException(e); }
                return data -> {
                    try { out.write(data); count(i.target, data.length); }
                    catch (IOException e) { error = e; throw new SevenZipException(e); }
                    return data.length;
                };
            }

            @Override public void setOperationResult(ExtractOperationResult r) throws SevenZipException {
                if (out == null) return;
                try {
                    out.close();
                    out = null;
                    if (r != ExtractOperationResult.OK) { part.delete(); throw new IOException(target.getName() + ": " + r); }
                    finish(part, target);
                } catch (IOException e) { if (error == null) error = e; }
            }

            void abort() {
                if (out == null) return;
                try { out.close(); } catch (IOException ignored) { }
                part.delete();
            }

            @Override public String cryptoGetTextPassword() throws SevenZipException {
                error = new IOException("password-protected archive");
                throw new SevenZipException(error);
            }
            @Override public void prepareOperation(ExtractAskMode mode) { }
            @Override public void setTotal(long t) { }
            @Override public void setCompleted(long c) { }
        }
    }

    // ---- freeing the sources ----------------------------------------------------------------------------------

    static final class Cleanup {
        long freed;
        final List<String> kept = new ArrayList<>();
        private void delete(File f) {
            long n = f.length();
            if (f.delete()) freed += n;
            else if (f.exists()) kept.add(f.getName());
        }
    }

    /**
     * Deletes what was installed from below root. An archive goes only when every pack in it was installed
     * and it holds nothing sizeable besides them.
     * @param all every pack of the scan, @param ok those installed and verified
     */
    static Cleanup cleanup(Collection<Pack> all, Set<Pack> ok, File root) {
        Cleanup out = new Cleanup();
        String inside = root.getAbsolutePath() + File.separator;
        Set<Src> seen = new HashSet<>();
        for (Pack p : all) {
            if (!ok.contains(p)) continue;
            if (p.archive == null) {
                for (Item i : p.items) {
                    File f = i.src.file;
                    if (f == null || !f.getAbsolutePath().startsWith(inside)) continue;
                    out.delete(f);
                    // folders this emptied go too; delete() refuses any that still holds something
                    for (File d = f.getParentFile(); d != null && !d.equals(root) && d.delete(); d = d.getParentFile()) { }
                }
            } else if (p.archive.file != null && p.archive.file.getAbsolutePath().startsWith(inside) && seen.add(p.archive)) {
                boolean whole = p.archive.leftover <= (10L << 20);
                for (Pack other : all) if (other.archive == p.archive) whole &= ok.contains(other);
                if (whole) for (File f : p.archive.volumes) out.delete(f);
                else out.kept.add(p.archive.file.getName());
            }
        }
        return out;
    }
}
