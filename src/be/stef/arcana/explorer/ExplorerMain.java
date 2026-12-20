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

import be.stef.arcana.plugin.PluginManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

/**
 * Entry point of the Windows Explorer menu (see windows/install-context-menu.cmd):
 * <pre>
 * javaw -cp "&lt;Arcana folder&gt;\*" be.stef.arcana.explorer.ExplorerMain &lt;command&gt; &lt;file&gt;...
 *   extract-here   extract next to the archive
 *   extract-to     extract into a folder named after the archive
 *   add            "Add to archive" window (several files: one window for the selection)
 *   list           content of the archive
 *   info           what Arcana identifies in the file
 *   install [dir]  adds the menu for the Arcana jar of dir (default: the folder of this jar)
 *   uninstall      removes the menu
 * </pre>
 * The texts follow the Windows display language (see {@link Texts}).
 *
 * @author Stef
 * @since 1.3.0
 */
public final class ExplorerMain {

    private ExplorerMain() {
    }

    public static void main(final String[] args) {
        if (args.length == 0) {
            System.err.println("Usage: ExplorerMain <extract-here|extract-to|add|list|info> <file>... | install [dir] | uninstall");
            System.exit(1);
        }
        Ui.init();
        Thread.setDefaultUncaughtExceptionHandler(ExplorerMain::failed);
        final String cmd = args[0];
        if (cmd.equals("install") || cmd.equals("uninstall") || cmd.equals("update")) {
            System.exit(setup(cmd, args));
            return;
        }
        if (args.length < 2) {
            Ui.error(null, Ui.text("error.message", "missing file"));
            System.exit(1);
            return;
        }
        PluginManager.enableDiscovery();
        final File file = new File(args[1]).getAbsoluteFile();
        switch (cmd) {
            case "add": {
                final List<File> first = new ArrayList<File>();
                for (int i = 1; i < args.length; i++) {
                    final File f = new File(args[i]).getAbsoluteFile();
                    if (f.exists() && !first.contains(f)) first.add(f);
                }
                if (first.isEmpty()) return;
                final AddDialog.Pending pending = new AddDialog.Pending();
                if (!SelectionCollector.collect(file, "add", pending)) return; // handed to the program that shows the window
                SwingUtilities.invokeLater(() -> pending.open(first)); // at once: the other files of the selection follow
                break;
            }
            case "extract-here":
                SwingUtilities.invokeLater(() -> ExtractTask.start(file, true));
                break;
            case "extract-to":
                SwingUtilities.invokeLater(() -> ExtractTask.start(file, false));
                break;
            case "list":
                SwingUtilities.invokeLater(() -> ContentWindow.showList(file));
                break;
            case "info":
                SwingUtilities.invokeLater(() -> ContentWindow.showInfo(file));
                break;
            default:
                Ui.error(null, Ui.text("error.message", "unknown command " + cmd));
                System.exit(1);
        }
    }

    /** install / uninstall, with a message window; returns the exit code. */
    private static int setup(final String cmd, final String[] args) {
        final String title = Ui.text("install.title");
        try {
            if (cmd.equals("uninstall")) {
                MenuInstaller.uninstall(args.length > 1 ? new File(args[1]).getAbsoluteFile() : jarFolder());
                System.out.println(Ui.text("uninstall.done"));
                JOptionPane.showOptionDialog(null, Ui.text("uninstall.done"), title, JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, new String[] {Ui.text("button.ok")}, null);
                return 0;
            }
            final File dir = args.length > 1 ? new File(args[1]).getAbsoluteFile() : jarFolder();
            if (dir == null) throw new IOException("Arcana folder not found");
            final int jars = MenuInstaller.install(dir);
            final String java = Ui.text("install.java", shown(MenuInstaller.javaw()));
            String msg = cmd.equals("update") ? Ui.text("update.done") + "\n\n" + java : Ui.text("install.done") + "\n\n" + java + "\n\n" + Ui.text("install.win11");
            if (jars > 1) msg += "\n\n" + Ui.text("install.severalJars", dir.getPath());
            System.out.println(msg);
            JOptionPane.showOptionDialog(null, msg, title, JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, new String[] {Ui.text("button.ok")}, null);
            return 0;
        } catch (final Exception e) {
            final String msg = Ui.text("install.failed", Ui.describe(e));
            System.err.println(msg);
            JOptionPane.showOptionDialog(null, msg, title, JOptionPane.DEFAULT_OPTION, JOptionPane.ERROR_MESSAGE, null, new String[] {Ui.text("button.ok")}, null);
            return 2;
        }
    }

    /**
     * An unexpected error: javaw shows no console, so it is written to
     * %TEMP%\arcana-explorer\error.log and shown in a message window.
     */
    private static void failed(final Thread t, final Throwable e) {
        e.printStackTrace();
        final File dir = new File(System.getProperty("java.io.tmpdir"), "arcana-explorer");
        final File log = new File(dir, "error.log");
        try {
            dir.mkdirs();
            try (PrintWriter w = new PrintWriter(new OutputStreamWriter(new FileOutputStream(log, true), StandardCharsets.UTF_8))) {
                w.println(new java.util.Date() + " - Arcana " + System.getProperty("java.version"));
                e.printStackTrace(w);
                w.println();
            }
        } catch (final Exception ignored) {
            // the window below still shows the error
        }
        Ui.error(null, Ui.text("error.message", Ui.describe(e)) + "\n\n" + log.getPath());
    }

    /** Folder of the jar holding this class, or null if unknown. */
    static File jarFolder() {
        try {
            final File self = new File(ExplorerMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return self.isFile() ? self.getParentFile() : self;
        } catch (final Exception e) {
            return null;
        }
    }

    /**
     * Called when Arcana starts (command line): when the Java of the Explorer
     * menu is gone, writes the menu again with the Java found now. Does nothing
     * when the menu is not installed or still works; never fails.
     */
    public static void repairMenu() {
        try {
            final String javaw = MenuInstaller.repairIfNeeded();
            if (javaw != null) System.err.println("Arcana: the Explorer menu now uses " + shown(javaw));
        } catch (final RuntimeException ignored) {
            // the command line goes on
        }
    }

    /** The javaw of the menu as shown to the user (JAVA_HOME expanded). */
    private static String shown(final String javaw) {
        final String home = System.getenv("JAVA_HOME");
        return javaw.startsWith("%JAVA_HOME%") && home != null ? javaw + " (" + home + ")" : javaw;
    }
}
