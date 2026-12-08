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
import be.stef.arcana.ArcanaEntry;
import be.stef.arcana.analyze.Identification;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;

/**
 * "List content" (a table that can be sorted by column) and "Information"
 * (what Arcana identifies in the file), each with Copy and Close buttons.
 *
 * @author Stef
 * @since 1.3.0
 */
final class ContentWindow extends JFrame {

    private static final long serialVersionUID = 1L;

    private final JLabel footer = new JLabel(" ");
    private final JButton copy = new JButton(Ui.text("button.copy"));
    private String copyText = "";

    private ContentWindow(final String title) {
        super(title);
        setIconImages(Ui.icons());
        setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        final JPanel south = new JPanel(new BorderLayout(8, 0));
        south.setBorder(BorderFactory.createEmptyBorder(6, 10, 8, 10));
        south.add(footer, BorderLayout.CENTER);
        final JPanel buttons = new JPanel(new BorderLayout(6, 0));
        final JButton close = new JButton(Ui.text("button.close"));
        buttons.add(copy, BorderLayout.WEST);
        buttons.add(close, BorderLayout.EAST);
        south.add(buttons, BorderLayout.EAST);
        getContentPane().add(south, BorderLayout.SOUTH);
        copy.setEnabled(false);
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(copyText), null));
        close.addActionListener(e -> dispose());
        getRootPane().setDefaultButton(close);
    }

    // =========================================================================
    // List content
    // =========================================================================

    /** Opens the content of {@code archive} (asks for the password when needed). */
    static void showList(final File archive) {
        final ContentWindow w = new ContentWindow(Ui.text("list.title", archive.getName()));
        w.footer.setText(Ui.text("progress.reading", archive.getName()));
        w.getContentPane().add(new JScrollPane(new JTable()), BorderLayout.CENTER);
        w.setSize(820, 520);
        w.setLocationRelativeTo(null);
        w.setVisible(true);
        new Thread(() -> {
            byte[] password = null;
            boolean wrong = false;
            while (true) {
                try {
                    final List<ArcanaEntry> entries = Arcana.withPassword(password).list(archive);
                    SwingUtilities.invokeLater(() -> w.fillList(entries));
                    return;
                } catch (final Exception e) {
                    if (!ExtractTask.isEncrypted(e)) {
                        Ui.error(w, Ui.text("error.message", Ui.describe(e)));
                        SwingUtilities.invokeLater(w::dispose);
                        return;
                    }
                    final char[] p = Ui.password(w, Ui.text(password == null && !wrong ? "password.ask" : "password.wrong", archive.getName()));
                    if (p == null) {
                        SwingUtilities.invokeLater(w::dispose);
                        return;
                    }
                    password = new String(p).getBytes(StandardCharsets.UTF_8);
                    Arrays.fill(p, ' ');
                    wrong = true;
                }
            }
        }, "arcana-list").start();
    }

    private void fillList(final List<ArcanaEntry> entries) {
        final String[] cols = {Ui.text("list.name"), Ui.text("list.size"), Ui.text("list.packed"), Ui.text("list.modified"), Ui.text("list.method")};
        final DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault(Locale.Category.FORMAT));
        final AbstractTableModel model = new AbstractTableModel() {
            private static final long serialVersionUID = 1L;

            @Override
            public int getRowCount() {
                return entries.size();
            }

            @Override
            public int getColumnCount() {
                return cols.length;
            }

            @Override
            public String getColumnName(final int c) {
                return cols[c];
            }

            @Override
            public Class<?> getColumnClass(final int c) {
                return c == 1 || c == 2 || c == 3 ? Long.class : String.class;
            }

            @Override
            public Object getValueAt(final int r, final int c) {
                final ArcanaEntry e = entries.get(r);
                switch (c) {
                    case 0: return e.getName() + (e.isDirectory() && !e.getName().endsWith("/") ? "/" : "");
                    case 1: return e.isDirectory() ? -1L : e.getUncompressedSize();
                    case 2: return e.isDirectory() ? -1L : e.getCompressedSize();
                    case 3: return e.getLastModifiedTime();
                    default: return e.getMethod() != null ? e.getMethod() : "";
                }
            }
        };
        final JTable table = new JTable(model);
        table.setAutoCreateRowSorter(false);
        table.setRowSorter(new TableRowSorter<AbstractTableModel>(model));
        final DefaultTableCellRenderer sizes = new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            protected void setValue(final Object v) {
                final long n = (Long) v;
                setText(n < 0 ? "" : Ui.size(n));
            }
        };
        sizes.setHorizontalAlignment(SwingConstants.RIGHT);
        final DefaultTableCellRenderer dates = new DefaultTableCellRenderer() {
            private static final long serialVersionUID = 1L;

            @Override
            protected void setValue(final Object v) {
                final long t = (Long) v;
                setText(t > 0 ? df.format(new Date(t * 1000L)) : "");
            }
        };
        table.getColumnModel().getColumn(1).setCellRenderer(sizes);
        table.getColumnModel().getColumn(2).setCellRenderer(sizes);
        table.getColumnModel().getColumn(3).setCellRenderer(dates);
        table.getColumnModel().getColumn(0).setPreferredWidth(420);
        table.getColumnModel().getColumn(1).setPreferredWidth(90);
        table.getColumnModel().getColumn(2).setPreferredWidth(90);
        table.getColumnModel().getColumn(3).setPreferredWidth(130);
        table.getColumnModel().getColumn(4).setPreferredWidth(80);
        final BorderLayout layout = (BorderLayout) getContentPane().getLayout();
        getContentPane().remove(layout.getLayoutComponent(BorderLayout.CENTER));
        getContentPane().add(new JScrollPane(table), BorderLayout.CENTER);
        long total = 0;
        final StringBuilder sb = new StringBuilder();
        sb.append(cols[0]).append('\t').append(cols[1]).append('\t').append(cols[2]).append('\t').append(cols[3]).append('\t').append(cols[4]).append('\n');
        for (final ArcanaEntry e : entries) {
            if (!e.isDirectory() && e.getUncompressedSize() > 0) total += e.getUncompressedSize();
            sb.append(e.getName()).append('\t').append(e.isDirectory() ? "" : String.valueOf(e.getUncompressedSize())).append('\t').append(e.isDirectory() ? "" : String.valueOf(e.getCompressedSize())).append('\t').append(e.getLastModifiedTime() > 0 ? df.format(new Date(e.getLastModifiedTime() * 1000L)) : "").append('\t').append(e.getMethod() != null ? e.getMethod() : "").append('\n');
        }
        copyText = sb.toString();
        copy.setEnabled(!entries.isEmpty());
        footer.setText(entries.isEmpty() ? Ui.text("list.empty") : Ui.text("list.total", entries.size(), Ui.size(total)));
        revalidate();
        repaint();
    }

    // =========================================================================
    // Information
    // =========================================================================

    /** Opens what Arcana identifies in {@code file}. */
    static void showInfo(final File file) {
        final ContentWindow w = new ContentWindow(Ui.text("info.title", file.getName()));
        final JTextArea text = new JTextArea();
        text.setEditable(false);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        text.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
        w.getContentPane().add(new JScrollPane(text), BorderLayout.CENTER);
        w.footer.setText(Ui.text("progress.reading", file.getName()));
        w.setSize(640, 400);
        w.setLocationRelativeTo(null);
        w.setVisible(true);
        new Thread(() -> {
            try {
                final Identification id = Arcana.identify(file);
                final String[] labels = {Ui.text("info.file"), Ui.text("info.category"), Ui.text("info.type"), Ui.text("info.description")};
                int width = 0;
                for (final String l : labels) width = Math.max(width, l.length());
                for (final String k : id.getDetails().keySet()) width = Math.max(width, k.length() + 2);
                final String fmt = "%-" + width + "s : %s%n";
                final StringBuilder sb = new StringBuilder();
                sb.append(String.format(fmt, labels[0], file.getName()));
                sb.append(String.format(fmt, labels[1], id.category));
                sb.append(String.format(fmt, labels[2], id.type + (id.version != null && !id.version.isEmpty() ? " " + id.version : "")));
                sb.append(String.format(fmt, labels[3], id.description));
                for (final Map.Entry<String, String> e : id.getDetails().entrySet()) sb.append(String.format(fmt, "  " + e.getKey(), e.getValue()));
                if (id.confidence < 100) sb.append(String.format(fmt, Ui.text("info.confidence"), id.confidence + " %"));
                final String s = sb.toString();
                SwingUtilities.invokeLater(() -> {
                    text.setText(s);
                    text.setCaretPosition(0);
                    w.copyText = s;
                    w.copy.setEnabled(true);
                    w.footer.setText(" ");
                });
            } catch (final Exception e) {
                Ui.error(w, Ui.text("error.message", Ui.describe(e)));
                SwingUtilities.invokeLater(w::dispose);
            }
        }, "arcana-info").start();
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(360, 200);
    }
}
