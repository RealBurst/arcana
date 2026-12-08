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
        final String cmd = args[0];
        if (cmd.equals("install") || cmd.equals("uninstall")) {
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
                final List<File> selection = SelectionCollector.collect(file, "add");
                if (selection == null) return; // handed to the program that shows the window
                for (int i = 2; i < args.length; i++) {
                    final File f = new File(args[i]).getAbsoluteFile();
                    if (!selection.contains(f)) selection.add(f);
                }
                final List<File> existing = new ArrayList<File>();
                for (final File f : selection) if (f.exists()) existing.add(f);
                if (existing.isEmpty()) return;
                SwingUtilities.invokeLater(() -> AddDialog.open(existing));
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
                MenuInstaller.uninstall();
                System.out.println(Ui.text("uninstall.done"));
                JOptionPane.showOptionDialog(null, Ui.text("uninstall.done"), title, JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, new String[] {Ui.text("button.ok")}, null);
                return 0;
            }
            final File dir = args.length > 1 ? new File(args[1]).getAbsoluteFile() : jarFolder();
            final int jars = MenuInstaller.install(dir);
            String msg = Ui.text("install.done") + "\n\n" + Ui.text("install.win11");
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

    /** Folder of the jar holding this class. */
    private static File jarFolder() throws Exception {
        final File self = new File(ExplorerMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return self.isFile() ? self.getParentFile() : self;
    }
}
