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
package be.stef.arcana.explorer;

import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import javax.imageio.ImageIO;

/**
 * Adds or removes the "Arcana" menu of Windows Explorer for the current
 * user (HKEY_CURRENT_USER, no administrator rights): on files, Extract here,
 * Extract to a folder named after the archive, Add to archive, List content
 * and Information; on folders, Add to archive. The texts follow the Windows
 * display language at installation.
 * <p>
 * Each entry runs {@code "<javaw.exe>" -splash:... -cp "<Arcana folder>\*"
 * ExplorerMain ...}, with the full path of javaw.exe (Explorer does not
 * always find a bare "javaw.exe" and then opens the "Open with" dialog):
 * "%JAVA_HOME%\bin\javaw.exe" when JAVA_HOME is set (expanded at each
 * click, so the menu follows JAVA_HOME), else the javaw.exe of the PATH, else
 * the newest Java installed. The Java chosen is written to arcana-menu.properties
 * next to the jar: when it disappears, the next start of Arcana writes the
 * menu again with another Java (see {@link #repairIfNeeded()}). The splash
 * image shows at once while Java starts. Any Arcana jar of the folder is
 * used, so that a new version only replaces the jar. The registry is written by
 * {@code reg import} from a temporary .reg file (UTF-16), which keeps the
 * quotes and accents intact. The entries of Arcana 1.2 (Arcana Unpack,
 * List, Info) are removed first.
 *
 * @author Stef
 * @since 1.3.0
 */
final class MenuInstaller {

    private static final String FILES = "HKEY_CURRENT_USER\\Software\\Classes\\*\\shell\\";
    private static final String FOLDERS = "HKEY_CURRENT_USER\\Software\\Classes\\Directory\\shell\\";
    private static final String[] OLD = {"Arcana", "Arcana1Unpack", "Arcana2List", "Arcana3Info"};
    /** Plain entries written by a test version, removed at installation. */
    private static final String[] FLAT = {"Arcana1ExtractHere", "Arcana2ExtractTo", "Arcana3Add", "Arcana4List", "Arcana5Info"};
    private static final String[][] FILE_ITEMS = {
        {"1extracthere", "menu.extractHere", "extract-here"},
        {"2extractto", "menu.extractTo", "extract-to"},
        {"3add", "menu.add", "add"},
        {"4list", "menu.list", "list"},
        {"5info", "menu.info", "info"},
    };
    private static final String[][] FOLDER_ITEMS = {
        {"1add", "menu.add", "add"},
    };
    private static final String MAIN = "be.stef.arcana.explorer.ExplorerMain";
    private static final String JAVA_HOME_JAVAW = "%JAVA_HOME%\\bin\\javaw.exe";
    /** Written next to the jar by the installation: the Java used by the menu. */
    static final String CONFIG = "arcana-menu.properties";
    private static final String SPLASH = "arcana-splash.png";

    private MenuInstaller() {
    }

    /**
     * Installs the menu for the Arcana jar of {@code dir}.
     *
     * @return the number of Arcana jars found in {@code dir}
     */
    static int install(final File dir) throws IOException {
        final File ico = new File(dir, "arcana.ico");
        writeIcon(ico);
        final File splash = new File(dir, SPLASH);
        writeSplash(splash);
        final String javaw = javaw();
        regImport(content(dir, ico, splash, javaw));
        final Properties p = new Properties();
        p.setProperty("javaw", javaw);
        try (OutputStream o = new FileOutputStream(new File(dir, CONFIG))) {
            p.store(o, "Java used by the Arcana menu of Windows Explorer (written by the installation)");
        }
        int jars = 0;
        final File[] files = dir.listFiles();
        if (files != null) {
            for (final File f : files) {
                final String n = f.getName().toLowerCase(Locale.ROOT);
                if (n.startsWith("arcana") && n.endsWith(".jar") && !n.contains("plugin")) jars++;
            }
        }
        return jars;
    }

    /** The .reg file of the menu ({@code javaw}: full path, or the JAVA_HOME form). */
    static String content(final File dir, final File ico, final File splash, final String javaw) {
        final String run = quote(javaw) + " " + quote("-splash:" + splash.getAbsolutePath()) + " -cp " + quote(new File(dir.getAbsoluteFile(), "*").getPath()) + " " + MAIN + " ";
        final StringBuilder r = new StringBuilder("Windows Registry Editor Version 5.00\r\n\r\n");
        deletions(r);
        menu(r, FILES + "Arcana", ico, run, FILE_ITEMS);
        menu(r, FOLDERS + "Arcana", ico, run, FOLDER_ITEMS);
        return r.toString();
    }

    /** Removes the menu (and the entries of Arcana 1.2). */
    static void uninstall(final File dir) throws IOException {
        final StringBuilder r = new StringBuilder("Windows Registry Editor Version 5.00\r\n\r\n");
        deletions(r);
        regImport(r.toString());
        if (dir != null) new File(dir, CONFIG).delete();
    }

    // =========================================================================
    // Java
    // =========================================================================

    /**
     * The javaw.exe of the menu: "%JAVA_HOME%\bin\javaw.exe" when JAVA_HOME
     * holds a Java, else the first javaw.exe of the PATH, else the newest Java
     * installed (registry of JavaSoft, usual folders), else the one running.
     */
    static String javaw() {
        final String home = System.getenv("JAVA_HOME");
        if (home != null && new File(home.trim().replace("\"", ""), "bin\\javaw.exe").isFile()) return JAVA_HOME_JAVAW;
        final String path = System.getenv("PATH");
        if (path != null) {
            for (final String d : path.split(File.pathSeparator)) {
                final String t = d.trim().replace("\"", "");
                if (t.isEmpty()) continue;
                final File f = new File(t, "javaw.exe");
                if (f.isFile()) return f.getAbsolutePath();
            }
        }
        final File newest = newestJava();
        if (newest != null) return new File(newest, "bin\\javaw.exe").getAbsolutePath();
        return new File(new File(System.getProperty("java.home"), "bin"), "javaw.exe").getAbsolutePath();
    }

    /** The newest Java home that has bin\javaw.exe, or null. */
    static File newestJava() {
        final List<File> homes = new ArrayList<File>();
        for (final String key : new String[] {"HKLM\\SOFTWARE\\JavaSoft", "HKLM\\SOFTWARE\\WOW6432Node\\JavaSoft", "HKLM\\SOFTWARE\\Eclipse Adoptium", "HKLM\\SOFTWARE\\Azul Systems", "HKLM\\SOFTWARE\\Microsoft\\JDK"}) {
            for (final String line : regQuery(key)) {
                final String t = line.trim();
                final int i = t.indexOf("REG_SZ");
                if (i > 0 && (t.startsWith("JavaHome") || t.startsWith("Path"))) homes.add(new File(t.substring(i + 6).trim()));
            }
        }
        for (final String env : new String[] {"ProgramFiles", "ProgramW6432", "ProgramFiles(x86)"}) {
            final String pf = System.getenv(env);
            if (pf == null) continue;
            for (final String vendor : new String[] {"Java", "Eclipse Adoptium", "Eclipse Foundation", "Zulu", "Microsoft", "Amazon Corretto", "BellSoft", "Semeru", "OpenJDK"}) {
                final File[] list = new File(pf, vendor).listFiles();
                if (list != null) for (final File f : list) homes.add(f);
            }
        }
        File best = null;
        int[] bestVersion = null;
        for (final File h : homes) {
            if (!new File(h, "bin\\javaw.exe").isFile()) continue;
            final int[] v = version(h);
            if (best == null || compare(v, bestVersion) > 0) {
                best = h;
                bestVersion = v;
            }
        }
        return best;
    }

    /** Version of a Java home, from its "release" file or its folder name: {feature, update...}. */
    static int[] version(final File home) {
        String v = home.getName();
        final File release = new File(home, "release");
        if (release.isFile()) {
            try {
                for (final String line : Files.readAllLines(release.toPath(), StandardCharsets.ISO_8859_1)) {
                    if (line.startsWith("JAVA_VERSION=")) v = line.substring(13).replace("\"", "").trim();
                }
            } catch (final IOException ignored) {
                // folder name
            }
        }
        final List<Integer> parts = new ArrayList<Integer>();
        for (final String p : v.split("[^0-9]+")) if (!p.isEmpty()) parts.add(Integer.parseInt(p.length() > 9 ? p.substring(0, 9) : p));
        if (parts.size() > 1 && parts.get(0) == 1) parts.remove(0); // 1.8.0_391 -> 8.0.391
        final int[] r = new int[parts.size()];
        for (int i = 0; i < r.length; i++) r[i] = parts.get(i);
        return r;
    }

    private static int compare(final int[] a, final int[] b) {
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            final int x = i < a.length ? a[i] : 0;
            final int y = i < b.length ? b[i] : 0;
            if (x != y) return x < y ? -1 : 1;
        }
        return 0;
    }

    /** Lines printed by "reg query KEY /s", none when the key is missing. */
    private static List<String> regQuery(final String key) {
        final List<String> lines = new ArrayList<String>();
        try {
            final Process p = new ProcessBuilder("reg", "query", key, "/s").redirectErrorStream(true).start();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), Charset.defaultCharset()))) {
                String l;
                while ((l = in.readLine()) != null) lines.add(l);
            }
            p.waitFor();
        } catch (final IOException e) {
            // not on Windows
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return lines;
    }

    /**
     * When the menu was installed for the folder of the running jar and its Java
     * is gone (javaw.exe removed, or JAVA_HOME no longer set), writes the menu
     * again with the Java found now.
     *
     * @return the new javaw when the menu was written again, else null
     */
    static String repairIfNeeded() {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) return null;
        final File dir = ExplorerMain.jarFolder();
        if (dir == null) return null;
        final File cfg = new File(dir, CONFIG);
        if (!cfg.isFile()) return null;
        final Properties p = new Properties();
        try (InputStream in = Files.newInputStream(cfg.toPath())) {
            p.load(in);
        } catch (final IOException e) {
            return null;
        }
        final String used = p.getProperty("javaw", "");
        final boolean ok;
        if (used.equals(JAVA_HOME_JAVAW)) {
            final String home = System.getenv("JAVA_HOME");
            ok = home != null && new File(home.trim().replace("\"", ""), "bin\\javaw.exe").isFile();
        } else {
            ok = new File(used).isFile();
        }
        if (ok) return null;
        try {
            install(dir);
            return javaw();
        } catch (final IOException | RuntimeException e) {
            return null;
        }
    }

    private static void deletions(final StringBuilder r) {
        for (final String k : OLD) r.append("[-").append(FILES).append(k).append("]\r\n\r\n");
        r.append("[-").append(FOLDERS).append("Arcana]\r\n\r\n");
        for (final String k : FLAT) r.append("[-").append(FILES).append(k).append("]\r\n\r\n");
        r.append("[-").append(FOLDERS).append("Arcana3Add]\r\n\r\n");
    }

    private static void menu(final StringBuilder r, final String key, final File ico, final String run, final String[][] items) {
        r.append('[').append(key).append("]\r\n");
        value(r, "MUIVerb", Ui.text("menu.root"));
        value(r, "SubCommands", "");
        value(r, "Icon", ico.getAbsolutePath());
        value(r, "MultiSelectModel", "Player");
        r.append("\r\n");
        for (final String[] it : items) {
            final String k = key + "\\shell\\" + it[0];
            r.append('[').append(k).append("]\r\n");
            value(r, "MUIVerb", Ui.text(it[1]));
            value(r, "MultiSelectModel", "Player");
            r.append("\r\n[").append(k).append("\\command]\r\n");
            final String command = run + it[2] + " \"%1\"";
            r.append("@=").append(command.contains("%JAVA_HOME%") ? regExpand(command) : regString(command)).append("\r\n\r\n");
        }
    }

    private static void value(final StringBuilder r, final String name, final String v) {
        r.append('"').append(name).append("\"=").append(regString(v)).append("\r\n");
    }

    /** A string value of a .reg file: quotes and backslashes escaped. */
    private static String regString(final String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** A REG_EXPAND_SZ value of a .reg file: hex(2), UTF-16LE with the final null. */
    static String regExpand(final String s) {
        final byte[] b = (s + "\u0000").getBytes(StandardCharsets.UTF_16LE);
        final StringBuilder r = new StringBuilder("hex(2):");
        for (int i = 0; i < b.length; i++) {
            if (i > 0) r.append(',');
            r.append(String.format("%02x", b[i] & 0xFF));
        }
        return r.toString();
    }

    private static String quote(final String s) {
        return "\"" + s + "\"";
    }

    private static void regImport(final String content) throws IOException {
        final File tmp = File.createTempFile("arcana-menu-", ".reg");
        try {
            try (OutputStream o = new FileOutputStream(tmp)) {
                o.write(0xFF);
                o.write(0xFE); // UTF-16LE byte order mark, as regedit writes
                o.write(content.getBytes(StandardCharsets.UTF_16LE));
            }
            final Process p = new ProcessBuilder("reg", "import", tmp.getAbsolutePath()).redirectErrorStream(true).start();
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                final byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            final int code;
            try {
                code = p.waitFor();
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
            if (code != 0) throw new IOException("reg import: " + new String(out.toByteArray()).trim() + " (" + code + ")");
        } finally {
            tmp.delete();
        }
    }

    /** Writes the Arcana icon as a .ico file (PNG images: 16, 32, 48 and 256 pixels). */
    static void writeIcon(final File ico) throws IOException {
        final int[] sizes = {16, 32, 48, 256};
        final List<byte[]> pngs = new ArrayList<byte[]>();
        for (final int s : sizes) {
            final BufferedImage img = Ui.icon(s);
            final ByteArrayOutputStream b = new ByteArrayOutputStream();
            ImageIO.write(img, "png", b);
            pngs.add(b.toByteArray());
        }
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        le16(o, 0);
        le16(o, 1); // icon
        le16(o, sizes.length);
        int offset = 6 + 16 * sizes.length;
        for (int i = 0; i < sizes.length; i++) {
            o.write(sizes[i] >= 256 ? 0 : sizes[i]);
            o.write(sizes[i] >= 256 ? 0 : sizes[i]);
            o.write(0); // colors
            o.write(0);
            le16(o, 1); // planes
            le16(o, 32); // bits per pixel
            le32(o, pngs.get(i).length);
            le32(o, offset);
            offset += pngs.get(i).length;
        }
        for (final byte[] p : pngs) o.write(p);
        try (OutputStream f = new FileOutputStream(ico)) {
            o.writeTo(f);
        }
    }

    /** Writes the image shown by Java while it starts (-splash). */
    static void writeSplash(final File png) throws IOException {
        final int w = 340;
        final int h = 110;
        final BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        final Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(0, 0, new Color(0xF5F8FC), 0, h, new Color(0xDCE6F2)));
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(0x9DB3CF));
        g.drawRect(0, 0, w - 1, h - 1);
        g.drawImage(Ui.icon(64), 22, (h - 64) / 2, null);
        g.setColor(new Color(0x1F3B63));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 30));
        g.drawString("Arcana", 104, 56);
        g.setColor(new Color(0x4A6283));
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        g.drawString(Ui.text("splash.starting"), 106, 80);
        g.dispose();
        ImageIO.write(img, "png", png);
    }

    private static void le16(final ByteArrayOutputStream o, final int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
    }

    private static void le32(final ByteArrayOutputStream o, final int v) {
        le16(o, v & 0xFFFF);
        le16(o, v >>> 16);
    }
}
