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

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;

/**
 * Adds or removes the "Arcana" menu of Windows Explorer for the current
 * user (HKEY_CURRENT_USER, no administrator rights): on files, Extract here,
 * Extract to a folder named after the archive, Add to archive, List content
 * and Information; on folders, Add to archive. The texts follow the Windows
 * display language at installation.
 * <p>
 * Each entry runs {@code cmd.exe /c start "" javaw -cp "<Arcana folder>\*"
 * ExplorerMain ...}: cmd.exe finds javaw in the PATH at each click, so that
 * the menu follows Java updates (Explorer itself did not find a bare
 * "javaw.exe" and opened the "Open with" dialog instead); the console window
 * of cmd.exe only flashes. Any Arcana jar of the folder is used, so that a new
 * version only replaces the jar. The registry is written by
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
        regImport(content(dir, ico));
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

    /** The .reg file of the menu. */
    static String content(final File dir, final File ico) {
        final String run = "cmd.exe /c start \"\" javaw -cp " + quote(new File(dir.getAbsoluteFile(), "*").getPath()) + " " + MAIN + " ";
        final StringBuilder r = new StringBuilder("Windows Registry Editor Version 5.00\r\n\r\n");
        deletions(r);
        menu(r, FILES + "Arcana", ico, run, FILE_ITEMS);
        menu(r, FOLDERS + "Arcana", ico, run, FOLDER_ITEMS);
        return r.toString();
    }

    /** Removes the menu (and the entries of Arcana 1.2). */
    static void uninstall() throws IOException {
        final StringBuilder r = new StringBuilder("Windows Registry Editor Version 5.00\r\n\r\n");
        deletions(r);
        regImport(r.toString());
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
            r.append("@=").append(regString(run + it[2] + " \"%1\"")).append("\r\n\r\n");
        }
    }

    private static void value(final StringBuilder r, final String name, final String v) {
        r.append('"').append(name).append("\"=").append(regString(v)).append("\r\n");
    }

    /** A string value of a .reg file: quotes and backslashes escaped. */
    private static String regString(final String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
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

    private static void le16(final ByteArrayOutputStream o, final int v) {
        o.write(v & 0xFF);
        o.write((v >>> 8) & 0xFF);
    }

    private static void le32(final ByteArrayOutputStream o, final int v) {
        le16(o, v & 0xFFFF);
        le16(o, v >>> 16);
    }
}
