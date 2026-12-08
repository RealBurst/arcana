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

import be.stef.arcana.Arcana;
import be.stef.arcana.exceptions.ArcanaEncryptedException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import javax.swing.JOptionPane;

/**
 * "Extract here" and "Extract to a folder named after the archive".
 * <p>
 * The archive is first extracted into a hidden folder next to it
 * ({@code .arcana-...}, same disk: moving its files is only a rename),
 * asking for the password when it is encrypted. Then:
 * <ul>
 *   <li>extract here: when the archive holds several items at its root, the
 *       user chooses between extracting here anyway and a folder named after
 *       the archive;</li>
 *   <li>when that folder already exists, the user chooses between merging
 *       into it and a new folder "name (2)";</li>
 *   <li>a file that already exists is replaced or kept on request (replace,
 *       skip, replace all, skip all).</li>
 * </ul>
 * When the archive holds a single folder named like the destination folder
 * ("proj.7z" holding "proj/"), its content goes into the destination, not
 * into "proj\proj".
 * Cancel stops the program and deletes the hidden folder; the files already
 * moved into place stay.
 *
 * @author Stef
 * @since 1.3.0
 */
final class ExtractTask {

    private static final String[] DOUBLE_EXTENSIONS = {".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst", ".tar.lz4", ".tar.br", ".tar.lz", ".tar.lzo", ".tar.z"};

    private final File archive;
    private final boolean here;
    private final File parent;
    private final File work;
    private ProgressWindow window;
    /** 0: ask, 1: replace all, 2: skip all. */
    private int policy;
    private final List<String> failures = new ArrayList<String>();

    private ExtractTask(final File archive, final boolean here) {
        this.archive = archive.getAbsoluteFile();
        this.here = here;
        this.parent = this.archive.getParentFile();
        this.work = new File(parent, ".arcana-" + Long.toHexString(System.nanoTime()));
    }

    /** Starts the extraction (on the event thread). */
    static void start(final File archive, final boolean here) {
        new ExtractTask(archive, here).begin();
    }

    private void begin() {
        window = new ProgressWindow(Ui.text("extract.title") + " - " + archive.getName(), Ui.text("progress.extracting", archive.getName()), () -> {
            Ui.deleteAfterExit(work);
            System.exit(1);
        });
        final long[] counted = {0, 0};
        window.setDetails(() -> counted[1] == 0 ? "" : Ui.text("progress.extracted", Ui.size(counted[0]), counted[1]));
        window.setVisible(true);
        // folder size measured outside the event thread
        final Thread measure = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(1000);
                } catch (final InterruptedException e) {
                    return;
                }
                final long[] c = new long[2];
                count(work, c);
                counted[0] = c[0];
                counted[1] = c[1];
            }
        }, "arcana-measure");
        measure.setDaemon(true);
        measure.start();
        final Thread t = new Thread(() -> {
            int code = 0;
            try {
                run();
            } catch (final Throwable e) {
                Ui.error(window, Ui.text("error.message", Ui.describe(e)));
                code = 2;
            } finally {
                measure.interrupt();
                Ui.deleteTree(work);
            }
            System.exit(code);
        }, "arcana-extract");
        t.start();
    }

    private void run() throws IOException {
        if (!extract()) return;
        final File[] top = work.listFiles();
        if (top == null || top.length == 0) {
            Ui.askLater(window, Ui.text("extract.title"), Ui.text("extract.empty", archive.getName()), JOptionPane.INFORMATION_MESSAGE, Ui.text("button.ok"));
            return;
        }
        final String name = folderName(archive);
        File dest;
        if (here) {
            dest = parent;
            if (top.length > 1) {
                final int c = Ui.askLater(window, Ui.text("extract.title"), Ui.text("extract.manyRoots", top.length), JOptionPane.QUESTION_MESSAGE, Ui.text("button.extractHereAnyway"), Ui.text("extract.subfolder", name), Ui.text("button.cancel"));
                if (c != 0 && c != 1) return;
                if (c == 1) dest = new File(parent, name);
            }
        } else {
            dest = new File(parent, name);
        }
        if (!dest.equals(parent) && dest.exists()) {
            if (dest.isDirectory()) {
                final File other = unique(parent, name);
                final int c = Ui.askLater(window, Ui.text("extract.title"), Ui.text("extract.exists", dest.getName()), JOptionPane.QUESTION_MESSAGE, Ui.text("button.merge"), Ui.text("extract.newFolder", other.getName()), Ui.text("button.cancel"));
                if (c != 0 && c != 1) return;
                if (c == 1) dest = other;
            } else {
                dest = unique(parent, name); // a file of that name
            }
        }
        // a single folder already named like the destination: its content goes there (no "proj\\proj")
        final File from = !dest.equals(parent) && top.length == 1 && top[0].isDirectory() && top[0].getName().equalsIgnoreCase(name) ? top[0] : work;
        if (!moveInto(from, dest)) return;
        if (!failures.isEmpty()) {
            final StringBuilder sb = new StringBuilder();
            for (int i = 0; i < failures.size() && i < 15; i++) sb.append(failures.get(i)).append('\n');
            if (failures.size() > 15) sb.append("...\n");
            Ui.error(window, Ui.text("extract.failures", sb.toString()));
        }
    }

    /** Extracts into the work folder, asking for the password; false when cancelled. */
    private boolean extract() throws IOException {
        byte[] password = null;
        boolean wrong = false;
        while (true) {
            if (!work.mkdirs() && !work.isDirectory()) throw new IOException("cannot create " + work);
            try {
                Files.setAttribute(work.toPath(), "dos:hidden", Boolean.TRUE);
            } catch (final Exception ignored) {
                // not DOS file attributes
            }
            try {
                Arcana.withPassword(password).extract(archive, work);
                return true;
            } catch (final IOException | RuntimeException e) {
                if (!isEncrypted(e)) throw e;
                Ui.deleteTree(work);
                final char[] p = Ui.password(window, Ui.text(password == null && !wrong ? "password.ask" : "password.wrong", archive.getName()));
                if (p == null) return false;
                password = new String(p).getBytes(StandardCharsets.UTF_8);
                Arrays.fill(p, ' ');
                wrong = true;
            }
        }
    }

    static boolean isEncrypted(Throwable t) {
        for (int i = 0; t != null && i < 10; i++, t = t.getCause()) {
            if (t instanceof ArcanaEncryptedException) return true;
        }
        return false;
    }

    /** Moves the content of {@code from} into {@code to}; false when the user cancels. */
    private boolean moveInto(final File from, final File to) throws IOException {
        if (!to.isDirectory() && !to.mkdirs()) throw new IOException("cannot create " + to);
        final File[] children = from.listFiles();
        if (children == null) return true;
        Arrays.sort(children);
        for (final File c : children) {
            final File t = new File(to, c.getName());
            try {
                if (!t.exists()) {
                    Files.move(c.toPath(), t.toPath());
                } else if (c.isDirectory() && t.isDirectory()) {
                    if (!moveInto(c, t)) return false;
                } else if (c.isDirectory() != t.isDirectory()) {
                    Files.move(c.toPath(), unique(to, c.getName()).toPath());
                } else {
                    final int d = decide(c, t);
                    if (d < 0) return false;
                    if (d == 1) Files.move(c.toPath(), t.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (final IOException e) {
                failures.add(t.getPath() + ": " + Ui.describe(e));
            }
        }
        return true;
    }

    /** 1: replace, 0: keep, -1: cancel. */
    private int decide(final File incoming, final File existing) {
        if (policy == 1) return 1;
        if (policy == 2) return 0;
        final DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault(Locale.Category.FORMAT));
        final String msg = Ui.text("extract.conflict", existing.getPath(), Ui.size(existing.length()), df.format(new Date(existing.lastModified())), Ui.size(incoming.length()), df.format(new Date(incoming.lastModified())));
        final int c = Ui.askLater(window, Ui.text("extract.conflictTitle"), msg, JOptionPane.WARNING_MESSAGE, Ui.text("button.replace"), Ui.text("button.skip"), Ui.text("button.replaceAll"), Ui.text("button.skipAll"), Ui.text("button.cancel"));
        switch (c) {
            case 0: return 1;
            case 1: return 0;
            case 2: policy = 1; return 1;
            case 3: policy = 2; return 0;
            default: return -1;
        }
    }

    /** Name of the folder for {@code archive}: its name without the extension (".tar.gz" counts as one). */
    static String folderName(final File archive) {
        final String n = archive.getName();
        final String lower = n.toLowerCase(Locale.ROOT);
        String base = null;
        for (final String ext : DOUBLE_EXTENSIONS) {
            if (lower.endsWith(ext) && n.length() > ext.length()) {
                base = n.substring(0, n.length() - ext.length());
                break;
            }
        }
        if (base == null) {
            final int dot = n.lastIndexOf('.');
            base = dot > 0 ? n.substring(0, dot) : n;
        }
        base = base.trim();
        if (base.isEmpty() || base.equals(n)) base = n + "_extracted"; // no extension: the folder cannot have the name of the file
        return base;
    }

    /** "name (2)", "name (3)"... the first that does not exist in {@code dir}. */
    static File unique(final File dir, final String name) {
        for (int i = 2; ; i++) {
            final File f = new File(dir, name + " (" + i + ")");
            if (!f.exists()) return f;
        }
    }

    private static void count(final File f, final long[] c) {
        final File[] children = f.listFiles();
        if (children == null) return;
        for (final File x : children) {
            if (x.isDirectory()) {
                count(x, c);
            } else {
                c[0] += x.length();
                c[1]++;
            }
        }
    }
}
