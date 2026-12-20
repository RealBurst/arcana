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

import be.stef.arcana.compressor.ArchiveCompressor;
import be.stef.arcana.compressor.ZstdOptions;
import be.stef.arcana.plugin.ArcanaPlugin;
import be.stef.arcana.plugin.BuiltinFormat;
import be.stef.arcana.plugin.FormatRegistry;
import be.stef.arcana.plugin.PluginManager;

import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.prefs.Preferences;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * "Add to archive...": the archive to create (name proposed from the
 * selection, the extension following the format), the format (every format
 * Arcana can create, plugins included) and its options, then Compress or
 * Cancel. The default value of each option is marked "(default)"; the last
 * format and options are remembered for the user (not the password).
 * <p>
 * Formats that hold a single file (gz, bz2, xz, zst) are greyed out for a
 * folder or several items. The archive is written under a temporary name
 * next to it, then renamed: cancelling never damages an archive that
 * already existed.
 *
 * @author Stef
 * @since 1.3.0
 */
final class AddDialog extends JFrame {

    private static final long serialVersionUID = 1L;

    private static final int W = 620;
    private static final int H = 400;

    /** Technical names (not translated). */
    private static final Map<String, String> NAMES = new HashMap<String, String>();

    static {
        NAMES.put("zip", "ZIP (Deflate)");
        NAMES.put("7z", "7-Zip (LZMA2)");
        NAMES.put("tar", "TAR");
        NAMES.put("tar.gz", "TAR + gzip");
        NAMES.put("tar.bz2", "TAR + bzip2");
        NAMES.put("tar.xz", "TAR + XZ");
        NAMES.put("tar.lz4", "TAR + LZ4");
        NAMES.put("tar.zst", "TAR + Zstandard");
        NAMES.put("lzh", "LHA");
        NAMES.put("cab", "Cabinet (MSZIP)");
        NAMES.put("gz", "gzip");
        NAMES.put("bz2", "bzip2");
        NAMES.put("xz", "XZ");
        NAMES.put("zst", "Zstandard");
    }

    private final List<File> sources;
    private final File folder;
    private final Preferences prefs = Preferences.userRoot().node("be/stef/arcana/explorer");
    private final List<Format> formats = new ArrayList<Format>();
    private final JTextField archiveField = new JTextField();
    private final JComboBox<Format> formatBox = new JComboBox<Format>();
    private final CardLayout cards = new CardLayout();
    private final JPanel cardPanel = new JPanel(cards);
    private final JLabel status = new JLabel(" ");
    private final JLabel src = new JLabel();
    private final JButton compress = new JButton(Ui.text("button.compress"));
    private Format current;
    private boolean nameEdited;
    private boolean updatingName;
    private boolean refreshing;

    /** One format of the list. */
    private static final class Format {
        final String ext;
        final String label;
        final BuiltinFormat builtin;
        final ArcanaPlugin plugin;
        final boolean singleFile;
        final boolean directories;
        final boolean several;
        Options options;
        boolean allowed;

        Format(final String ext, final String label, final BuiltinFormat builtin, final ArcanaPlugin plugin, final boolean singleFile, final boolean directories, final boolean several) {
            this.ext = ext;
            this.label = label;
            this.builtin = builtin;
            this.plugin = plugin;
            this.singleFile = singleFile;
            this.directories = directories;
            this.several = several;
        }

        @Override
        public String toString() {
            return ext + "   -   " + label;
        }
    }

    /** A value of a list, with its text. */
    private static final class Choice {
        final int value;
        final String text;

        Choice(final int value, final String text) {
            this.value = value;
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /**
     * Opens the window as soon as possible, then gives it the other files of
     * the Explorer selection as they arrive: "Compress" is enabled when the
     * selection is complete. All methods run on the event thread.
     */
    static final class Pending implements SelectionCollector.Listener {
        private AddDialog dialog;
        private final List<File> early = new ArrayList<File>();
        private boolean complete;

        @Override
        public void added(final File file) {
            SwingUtilities.invokeLater(() -> {
                if (dialog == null) early.add(file);
                else dialog.addSource(file);
            });
        }

        @Override
        public void done() {
            SwingUtilities.invokeLater(() -> {
                complete = true;
                if (dialog != null) dialog.selectionDone();
            });
        }

        /** Opens the window for {@code first} and the files already received. */
        void open(final List<File> first) {
            final List<File> all = new ArrayList<File>(first);
            for (final File f : early) if (!all.contains(f)) all.add(f);
            dialog = new AddDialog(all, complete);
            dialog.setVisible(true);
        }
    }

    private AddDialog(final List<File> sources, final boolean complete) {
        super(Ui.text("add.title"));
        this.sources = new ArrayList<File>(sources);
        final File first = sources.get(0).getAbsoluteFile();
        this.folder = first.getParentFile() != null ? first.getParentFile() : first;
        setIconImages(Ui.icons());
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        setResizable(false);
        loadFormats();

        final JPanel p = new JPanel(null);
        p.setPreferredSize(new Dimension(W, H));
        final JLabel archiveLabel = new JLabel(Ui.text("add.archive"));
        final JLabel formatLabel = new JLabel(Ui.text("add.format"));
        final int lw = Ui.width(archiveLabel, archiveLabel.getText(), formatLabel.getText());
        final int fx = 14 + lw + 8;
        final JButton browse = new JButton(Ui.text("button.browse"));
        final int bw = Math.max(110, Ui.width(browse, browse.getText()) + 24);
        archiveLabel.setBounds(14, 16, lw, 24);
        archiveField.setBounds(fx, 16, W - fx - 14 - bw - 8, 24);
        browse.setBounds(W - 14 - bw, 16, bw, 24);
        formatLabel.setBounds(14, 52, lw, 24);
        formatBox.setBounds(fx, 52, 320, 24);
        cardPanel.setBorder(BorderFactory.createTitledBorder(Ui.text("add.options")));
        cardPanel.setBounds(14, 90, W - 28, 196);
        sourceLabel();
        src.setBounds(14, 294, W - 28, 20);
        status.setForeground(new Color(0xB45309));
        status.setBounds(14, 316, W - 28, 20);
        final JButton defaults = new JButton(Ui.text("button.defaults"));
        compress.setEnabled(complete);
        final JButton cancel = new JButton(Ui.text("button.cancel"));
        final int dw = Ui.width(defaults, defaults.getText()) + 30;
        final int cw = Math.max(110, Math.max(Ui.width(compress, compress.getText()), Ui.width(cancel, cancel.getText())) + 30);
        defaults.setBounds(14, H - 44, dw, 28);
        compress.setBounds(W - 14 - cw - 8 - cw, H - 44, cw, 28);
        cancel.setBounds(W - 14 - cw, H - 44, cw, 28);
        for (final JComponent c : new JComponent[] {archiveLabel, archiveField, browse, formatLabel, formatBox, cardPanel, src, status, defaults, compress, cancel}) p.add(c);
        setContentPane(p);

        for (final Format f : formats) {
            f.options = optionsFor(f);
            f.options.load(prefs);
            cardPanel.add(f.options, f.ext);
        }
        formatBox.addActionListener(e -> formatChanged());
        refreshFormats();
        archiveField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(final DocumentEvent e) {
                edited();
            }

            @Override
            public void removeUpdate(final DocumentEvent e) {
                edited();
            }

            @Override
            public void changedUpdate(final DocumentEvent e) {
                edited();
            }
        });
        browse.addActionListener(e -> browse());
        defaults.addActionListener(e -> current.options.defaults());
        compress.addActionListener(e -> compress());
        cancel.addActionListener(e -> dispose());
        getRootPane().setDefaultButton(compress);
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel");
        getRootPane().getActionMap().put("cancel", new AbstractAction() {
            private static final long serialVersionUID = 1L;

            @Override
            public void actionPerformed(final ActionEvent e) {
                dispose();
            }
        });
        pack();
        setLocationRelativeTo(null);
    }

    // =========================================================================
    // Formats
    // =========================================================================

    private void loadFormats() {
        for (final BuiltinFormat b : FormatRegistry.builtins()) {
            if (!b.canCompress()) continue;
            try {
                final ArchiveCompressor probe = b.createCompressor(-1, null);
                if (probe == null) continue;
                final String ext = b.getExtensions()[0];
                final boolean single = b.getCategory() == BuiltinFormat.Category.SINGLE_FILE;
                formats.add(new Format(ext, NAMES.containsKey(ext) ? NAMES.get(ext) : b.getName(), b, null, single, !single, probe.supportsSeveralSources()));
            } catch (final IOException ignored) {
                // not available
            }
        }
        for (final PluginManager.PluginInfo info : PluginManager.get().getPlugins()) {
            final ArcanaPlugin pl = info.getPlugin();
            if (!info.isLoaded() || pl == null) continue; // an analyzer has no ArcanaPlugin
            try {
                if (pl.getExtensions() == null || pl.getExtensions().length == 0) continue;
                final ArchiveCompressor probe = pl.createCompressor(-1, null);
                if (probe == null) continue;
                final String ext = pl.getExtensions()[0];
                boolean dup = false;
                for (final Format f : formats) dup |= f.ext.equals(ext);
                if (!dup) formats.add(new Format(ext, pl.getName() + " (plugin)", null, pl, !probe.supportsDirectories(), probe.supportsDirectories(), probe.supportsSeveralSources()));
            } catch (final IOException | RuntimeException ignored) {
                // a plugin that fails is left out
            }
        }
    }

    /**
     * Lists the formats that can compress the current selection (gz, bz2, xz
     * and zst only take one file), keeping the format chosen when it still can.
     */
    private void refreshFormats() {
        final boolean several = sources.size() > 1;
        final boolean directory = !several && sources.get(0).isDirectory();
        for (final Format f : formats) f.allowed = several ? f.several : directory ? f.directories : true;
        Format keep = current != null && current.allowed ? current : null;
        final String last = prefs.get("format", "zip");
        if (keep == null) for (final Format f : formats) if (f.ext.equals(last) && f.allowed) keep = f;
        if (keep == null) for (final Format f : formats) if (keep == null && f.allowed) keep = f;
        refreshing = true;
        formatBox.removeAllItems();
        int n = 0;
        for (final Format f : formats) {
            if (!f.allowed) continue;
            formatBox.addItem(f);
            n++;
        }
        formatBox.setMaximumRowCount(n);
        formatBox.setSelectedItem(keep);
        refreshing = false;
        if (keep != current) {
            final Format old = current;
            current = keep;
            cards.show(cardPanel, keep.ext);
            renamed(old);
        }
    }

    /** Another file of the selection (event thread). */
    private void addSource(final File file) {
        if (sources.contains(file)) return;
        sources.add(file);
        sourceLabel();
        refreshFormats();
        if (!nameEdited) setArchiveName(defaultName(current));
    }

    /** The selection is complete (event thread). */
    private void selectionDone() {
        compress.setEnabled(true);
    }

    private void sourceLabel() {
        src.setText(sources.size() == 1 ? Ui.text("add.sources.one", sources.get(0).getName()) : Ui.text("add.sources.many", sources.size(), folder.getPath()));
    }

    private Options optionsFor(final Format f) {
        final int[] zeroToNine = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9};
        switch (f.builtin != null ? f.ext : "") {
            case "zip": return new Options(f.ext, null, 0, false, true, false, false);
            case "7z": return new Options(f.ext, zeroToNine, 6, false, true, false, false);
            case "xz":
            case "tar.xz": return new Options(f.ext, zeroToNine, 6, false, false, false, false);
            case "zst":
            case "tar.zst": {
                final int[] levels = new int[6 + 22];
                final int[] fast = {-50, -20, -10, -5, -3, -1};
                System.arraycopy(fast, 0, levels, 0, fast.length);
                for (int i = 1; i <= 22; i++) levels[5 + i] = i;
                return new Options(f.ext, levels, 3, true, false, true, false);
            }
            case "lzh": return new Options(f.ext, null, 0, false, false, false, true);
            default: return new Options(f.ext, null, 0, false, false, false, false);
        }
    }

    private void formatChanged() {
        if (refreshing) return;
        final Format f = (Format) formatBox.getSelectedItem();
        if (f == null || f == current) return;
        final Format old = current;
        current = f;
        cards.show(cardPanel, f.ext);
        renamed(old);
    }

    /** The archive name after a change of format ({@code old}: previous format, or null). */
    private void renamed(final Format old) {
        if (!nameEdited || old == null) {
            setArchiveName(defaultName(current));
        } else {
            String t = archiveField.getText();
            if (t.toLowerCase(Locale.ROOT).endsWith("." + old.ext)) t = t.substring(0, t.length() - old.ext.length() - 1);
            setArchiveName(t + "." + current.ext);
        }
    }

    // =========================================================================
    // Archive name
    // =========================================================================

    private String defaultName(final Format f) {
        final File first = sources.get(0).getAbsoluteFile();
        String base;
        if (sources.size() == 1) {
            base = first.isDirectory() || f.singleFile ? first.getName() : stripExtension(first.getName());
        } else {
            base = folder.getName();
        }
        if (base.isEmpty()) base = "archive"; // a drive root
        return new File(folder, base + "." + f.ext).getPath();
    }

    private static String stripExtension(final String n) {
        final int dot = n.lastIndexOf('.');
        return dot > 0 ? n.substring(0, dot) : n;
    }

    private void setArchiveName(final String s) {
        updatingName = true;
        archiveField.setText(s);
        updatingName = false;
    }

    private void edited() {
        if (!updatingName) nameEdited = true;
    }

    private void browse() {
        final JFileChooser fc = new JFileChooser(folder);
        fc.setDialogTitle(Ui.text("add.chooseTitle"));
        fc.setSelectedFile(target());
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        String path = fc.getSelectedFile().getPath();
        if (!path.toLowerCase(Locale.ROOT).endsWith("." + current.ext)) path += "." + current.ext;
        archiveField.setText(path);
    }

    private File target() {
        final File t = new File(archiveField.getText().trim());
        return t.isAbsolute() ? t : new File(folder, archiveField.getText().trim());
    }

    // =========================================================================
    // Compress
    // =========================================================================

    private void compress() {
        if (archiveField.getText().trim().isEmpty()) {
            Ui.error(this, Ui.text("add.emptyName"));
            return;
        }
        final File target = target().getAbsoluteFile();
        final File dir = target.getParentFile();
        if (dir == null || !dir.isDirectory()) {
            Ui.error(this, Ui.text("add.noFolder", dir != null ? dir.getPath() : target.getPath()));
            return;
        }
        for (final File s : sources) {
            final File a = s.getAbsoluteFile();
            if (a.equals(target) || (a.isDirectory() && target.getPath().startsWith(a.getPath() + File.separator))) {
                Ui.error(this, Ui.text("add.insideSource"));
                return;
            }
        }
        final String problem = current.options.check();
        if (problem != null) {
            Ui.error(this, problem);
            return;
        }
        if (target.exists() && Ui.ask(this, Ui.text("add.title"), Ui.text("add.exists", target.getName()), JOptionPane.WARNING_MESSAGE, Ui.text("button.replace"), Ui.text("button.cancel")) != 0) return;
        final ArchiveCompressor c;
        try {
            c = current.options.create(current);
        } catch (final IOException | RuntimeException e) {
            Ui.error(this, Ui.text("error.message", Ui.describe(e)));
            return;
        }
        prefs.put("format", current.ext);
        current.options.save(prefs);
        dispose();
        run(sources, target, c);
    }

    /** Compresses in a thread, with a progress window; ends the program. */
    private static void run(final List<File> sources, final File target, final ArchiveCompressor c) {
        final File part = new File(target.getParentFile(), "." + target.getName() + ".arcana-part");
        final ProgressWindow w = new ProgressWindow(Ui.text("add.title") + " - " + target.getName(), Ui.text("progress.compressing", target.getName()), () -> {
            Ui.deleteAfterExit(part);
            System.exit(1);
        });
        final long[] total = {-1};
        w.setDetails(() -> {
            final long written = part.length();
            final String inputs = total[0] >= 0 ? Ui.text("progress.sources", Ui.size(total[0])) : "";
            if (written == 0) return inputs; // several threads: nothing written before the end of the first job
            return Ui.text("progress.written", Ui.size(written)) + (inputs.isEmpty() ? "" : " (" + inputs + ")");
        });
        w.setVisible(true);
        final Thread size = new Thread(() -> {
            long t = 0;
            for (final File s : sources) t += sizeOf(s);
            total[0] = t;
        }, "arcana-size");
        size.setDaemon(true);
        size.start();
        new Thread(() -> {
            int code = 0;
            try {
                c.compress(sources, part);
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (final Throwable e) {
                part.delete();
                Ui.error(w, Ui.text("error.message", Ui.describe(e)));
                code = 2;
            }
            System.exit(code);
        }, "arcana-compress").start();
    }

    private static long sizeOf(final File f) {
        if (!f.isDirectory()) return f.length();
        long n = 0;
        final File[] children = f.listFiles();
        if (children != null) for (final File c : children) n += sizeOf(c);
        return n;
    }

    // =========================================================================
    // Options of a format
    // =========================================================================

    /** The options panel of one format: the rows it needs, in order. */
    private static final class Options extends JPanel {

        private static final long serialVersionUID = 1L;

        private final String key;
        private final int levelDefault;
        private JComboBox<Choice> level;
        private JPasswordField password;
        private JPasswordField confirm;
        private JComboBox<Choice> threads;
        private JCheckBox longMatching;
        private JComboBox<Choice> method;

        /**
         * @param key          name of the format (key of the remembered values)
         * @param levels       levels to offer, or null
         * @param levelDefault default level
         * @param fast         negative levels are "fast" (Zstandard)
         * @param withPassword password and confirmation
         * @param zstd         threads and long distance matching
         * @param lha          LHA method
         */
        Options(final String key, final int[] levels, final int levelDefault, final boolean fast, final boolean withPassword, final boolean zstd, final boolean lha) {
            super(null);
            this.key = key;
            this.levelDefault = levelDefault;
            final List<JLabel> labels = new ArrayList<JLabel>();
            final List<JComponent> fields = new ArrayList<JComponent>();
            final List<JTextArea> notes = new ArrayList<JTextArea>();
            if (levels != null) {
                level = new JComboBox<Choice>();
                for (final int v : levels) level.addItem(new Choice(v, v == levelDefault ? Ui.text("add.default", v) : fast && v < 0 ? Ui.text("add.fast", v) : String.valueOf(v)));
                level.setMaximumRowCount(16);
                row(labels, fields, notes, Ui.text("add.level"), level, null);
            }
            if (lha) {
                method = new JComboBox<Choice>();
                method.addItem(new Choice(5, Ui.text("add.default", "-lh5-")));
                method.addItem(new Choice(6, "-lh6-"));
                method.addItem(new Choice(7, "-lh7-"));
                row(labels, fields, notes, Ui.text("add.method"), method, null);
            }
            if (zstd) {
                threads = new JComboBox<Choice>();
                final int cores = Runtime.getRuntime().availableProcessors();
                threads.addItem(new Choice(1, Ui.text("add.default", 1)));
                for (int i = 2; i <= Math.max(2, cores); i++) threads.addItem(new Choice(i, String.valueOf(i)));
                threads.addItem(new Choice(0, Ui.text("add.threadsAuto", cores)));
                row(labels, fields, notes, Ui.text("add.threads"), threads, null);
                longMatching = new JCheckBox(Ui.text("add.long"));
                row(labels, fields, notes, "", longMatching, Ui.text("add.longNote"));
            }
            if (withPassword) {
                password = new JPasswordField();
                confirm = new JPasswordField();
                row(labels, fields, notes, Ui.text("add.password"), password, null);
                row(labels, fields, notes, Ui.text("add.confirm"), confirm, Ui.text("add.passwordNote"));
            }
            if (labels.isEmpty()) {
                final JLabel none = new JLabel(Ui.text("add.noOptions"));
                none.setBounds(14, 14, 500, 22);
                add(none);
                return;
            }
            int lw = 0;
            for (final JLabel l : labels) lw = Math.max(lw, Ui.width(l, l.getText()));
            int y = 8;
            for (int i = 0; i < labels.size(); i++) {
                final JComponent f = fields.get(i);
                labels.get(i).setBounds(14, y, lw, 24);
                f.setBounds(14 + lw + 8, y, f instanceof JCheckBox ? 520 - lw : 240, 24);
                add(labels.get(i));
                add(f);
                y += 30;
                if (notes.get(i) != null) {
                    // up to two lines, within the panel
                    final int nx = 14 + lw + 8 + (f instanceof JCheckBox ? 22 : 0);
                    final int nw = W - 28 - 16 - nx - 10;
                    final JTextArea n = notes.get(i);
                    n.setBounds(nx, y - 4, nw, 34);
                    add(n);
                    y += 30;
                }
            }
            defaults();
        }

        private static void row(final List<JLabel> labels, final List<JComponent> fields, final List<JTextArea> notes, final String label, final JComponent field, final String note) {
            final JLabel l = new JLabel(label);
            labels.add(l);
            fields.add(field);
            if (note != null) {
                // a text area wraps the note on two lines when needed
                final JTextArea n = new JTextArea(note);
                n.setLineWrap(true);
                n.setWrapStyleWord(true);
                n.setEditable(false);
                n.setFocusable(false);
                n.setOpaque(false);
                n.setBorder(null);
                n.setFont(l.getFont().deriveFont(l.getFont().getSize2D() - 1f));
                n.setForeground(UIManager.getColor("Label.disabledForeground"));
                notes.add(n);
            } else {
                notes.add(null);
            }
        }

        void defaults() {
            if (level != null) select(level, levelDefault);
            if (method != null) method.setSelectedIndex(0);
            if (threads != null) threads.setSelectedIndex(0);
            if (longMatching != null) longMatching.setSelected(false);
            if (password != null) {
                password.setText("");
                confirm.setText("");
            }
        }

        void load(final Preferences p) {
            if (level != null) select(level, p.getInt(key + ".level", levelDefault));
            if (method != null) select(method, p.getInt(key + ".method", 5));
            if (threads != null) select(threads, p.getInt(key + ".threads", 1));
            if (longMatching != null) longMatching.setSelected(p.getBoolean(key + ".long", false));
        }

        void save(final Preferences p) {
            if (level != null) p.putInt(key + ".level", ((Choice) level.getSelectedItem()).value);
            if (method != null) p.putInt(key + ".method", ((Choice) method.getSelectedItem()).value);
            if (threads != null) p.putInt(key + ".threads", ((Choice) threads.getSelectedItem()).value);
            if (longMatching != null) p.putBoolean(key + ".long", longMatching.isSelected());
        }

        private static void select(final JComboBox<Choice> box, final int value) {
            for (int i = 0; i < box.getItemCount(); i++) {
                if (box.getItemAt(i).value == value) {
                    box.setSelectedIndex(i);
                    return;
                }
            }
        }

        /** A message when the options cannot be used, else null. */
        String check() {
            if (password != null && !Arrays.equals(password.getPassword(), confirm.getPassword())) return Ui.text("add.passwordMismatch");
            return null;
        }

        ArchiveCompressor create(final Format f) throws IOException {
            final int lv = level != null ? ((Choice) level.getSelectedItem()).value : method != null ? ((Choice) method.getSelectedItem()).value : -1;
            byte[] pw = null;
            if (password != null && password.getPassword().length > 0) pw = new String(password.getPassword()).getBytes(StandardCharsets.UTF_8);
            final ArchiveCompressor c = f.builtin != null ? f.builtin.createCompressor(lv >= 0 ? lv : -1, pw) : f.plugin.createCompressor(-1, null);
            if (c == null) throw new IOException(f.ext);
            if (c instanceof ZstdOptions) {
                final ZstdOptions z = (ZstdOptions) c;
                z.setLevel(lv);
                z.setThreads(((Choice) threads.getSelectedItem()).value);
                z.setLongWindowLog(longMatching.isSelected() ? 27 : 0);
            }
            return c;
        }
    }
}
