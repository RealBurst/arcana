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

import be.stef.arcana.util.ProgressOutputStream;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;

/**
 * Shared pieces of the Explorer windows: texts in the Windows display
 * language ({@link Texts}), the icon, questions with their own buttons,
 * password prompt, error messages, sizes and durations.
 *
 * @author Stef
 * @since 1.3.0
 */
final class Ui {

    private static final ResourceBundle TEXTS = ResourceBundle.getBundle("be.stef.arcana.explorer.Texts", Locale.getDefault(Locale.Category.DISPLAY), ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_DEFAULT));

    private static List<Image> icons;

    private Ui() {
    }

    /** The native look of the system. */
    static void init() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (final Exception ignored) {
            // default look
        }
    }

    /** Text of {@code key}, with {0}, {1}... replaced by {@code args}. */
    static String text(final String key, final Object... args) {
        String s;
        try {
            s = TEXTS.getString(key);
        } catch (final MissingResourceException e) {
            return key;
        }
        for (int i = 0; i < args.length; i++) s = s.replace("{" + i + "}", String.valueOf(args[i]));
        return s;
    }

    /** The Arcana icon (blue square, white "A") in 16, 32, 48 and 256 pixels. */
    static synchronized List<Image> icons() {
        if (icons == null) {
            icons = new ArrayList<Image>();
            for (final int size : new int[] {16, 32, 48, 256}) icons.add(icon(size));
        }
        return icons;
    }

    static BufferedImage icon(final int size) {
        final BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        final Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        final int arc = Math.max(4, size / 4);
        g.setPaint(new GradientPaint(0, 0, new Color(0x3B82F6), size, size, new Color(0x1E3A8A)));
        g.fillRoundRect(0, 0, size - 1, size - 1, arc, arc);
        g.setColor(new Color(255, 255, 255, 90));
        g.setStroke(new BasicStroke(Math.max(1f, size / 32f)));
        g.drawRoundRect(0, 0, size - 1, size - 1, arc, arc);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, (int) (size * 0.72)));
        final FontMetrics fm = g.getFontMetrics();
        g.drawString("A", (size - fm.stringWidth("A")) / 2, (size - fm.getHeight()) / 2 + fm.getAscent());
        g.dispose();
        return img;
    }

    /**
     * Asks a question with its own buttons (texts of this class, so that they
     * follow the display language).
     *
     * @return the index of the button, or -1 when the window was closed
     */
    static int ask(final Component parent, final String title, final String message, final int messageType, final String... buttons) {
        return JOptionPane.showOptionDialog(parent, message, title, JOptionPane.DEFAULT_OPTION, messageType, null, buttons, buttons[0]);
    }

    /** Same as {@link #ask}, from any thread (waits for the answer). */
    static int askLater(final Component parent, final String title, final String message, final int messageType, final String... buttons) {
        if (SwingUtilities.isEventDispatchThread()) return ask(parent, title, message, messageType, buttons);
        final int[] r = {-1};
        try {
            SwingUtilities.invokeAndWait(() -> r[0] = ask(parent, title, message, messageType, buttons));
        } catch (final Exception e) {
            return -1;
        }
        return r[0];
    }

    static void error(final Component parent, final String message) {
        final Runnable r = () -> JOptionPane.showOptionDialog(parent, message, text("error.title"), JOptionPane.DEFAULT_OPTION, JOptionPane.ERROR_MESSAGE, null, new String[] {text("button.ok")}, null);
        if (SwingUtilities.isEventDispatchThread()) {
            r.run();
        } else {
            try {
                SwingUtilities.invokeAndWait(r);
            } catch (final Exception ignored) {
                // nothing more to show
            }
        }
    }

    /** The message of an exception, or its class when it has none. */
    static String describe(final Throwable t) {
        final String m = t.getMessage();
        return m != null && !m.trim().isEmpty() ? m : t.getClass().getSimpleName();
    }

    /**
     * Asks for a password, from any thread.
     *
     * @return the password, or null when cancelled
     */
    static char[] password(final Component parent, final String message) {
        final char[][] r = {null};
        final Runnable ask = () -> {
            final JPasswordField field = new JPasswordField(24);
            field.addAncestorListener(new AncestorListener() {
                @Override
                public void ancestorAdded(final AncestorEvent e) {
                    SwingUtilities.invokeLater(field::requestFocusInWindow);
                }

                @Override
                public void ancestorRemoved(final AncestorEvent e) {
                }

                @Override
                public void ancestorMoved(final AncestorEvent e) {
                }
            });
            final JPanel p = new JPanel(new java.awt.BorderLayout(0, 6));
            p.add(new JLabel(message), java.awt.BorderLayout.NORTH);
            p.add(field, java.awt.BorderLayout.CENTER);
            final String[] buttons = {text("button.ok"), text("button.cancel")};
            final int c = JOptionPane.showOptionDialog(parent, p, text("password.title"), JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, buttons, buttons[0]);
            if (c == 0) r[0] = field.getPassword();
        };
        if (SwingUtilities.isEventDispatchThread()) {
            ask.run();
        } else {
            try {
                SwingUtilities.invokeAndWait(ask);
            } catch (final Exception e) {
                return null;
            }
        }
        return r[0];
    }

    /** "4.2 MB" (units of the command line). */
    static String size(final long bytes) {
        return ProgressOutputStream.formatSize(Math.max(0, bytes)).trim();
    }

    /** "01:23" or "1:02:03". */
    static String duration(final long millis) {
        final long s = millis / 1000;
        if (s >= 3600) return String.format("%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format("%02d:%02d", s / 60, s % 60);
    }

    /** Width of the widest text in the font of {@code c}, plus a margin. */
    static int width(final JComponent c, final String... texts) {
        final FontMetrics fm = c.getFontMetrics(c.getFont());
        int w = 0;
        for (final String t : texts) w = Math.max(w, fm.stringWidth(t));
        return w + 6;
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows");
    }

    /**
     * Deletes {@code f} (file or directory tree) once this program has
     * ended: used when the user cancels, as the work may still hold the file
     * open. On Windows a detached command waits two seconds, then deletes.
     */
    static void deleteAfterExit(final File f) {
        if (f == null || !f.exists()) return;
        if (isWindows()) {
            final String path = f.getAbsolutePath();
            final String cmd = "ping -n 3 127.0.0.1 >nul & " + (f.isDirectory() ? "rmdir /s /q \"" + path + "\"" : "del /f /q \"" + path + "\"");
            try {
                new ProcessBuilder("cmd", "/c", cmd).redirectOutput(ProcessBuilder.Redirect.appendTo(new File("NUL"))).redirectErrorStream(true).start();
                return;
            } catch (final IOException ignored) {
                // try now
            }
        }
        deleteTree(f);
    }

    /** Deletes a file, or a directory and its content (links are deleted, not followed). */
    static void deleteTree(final File f) {
        if (f == null) return;
        try {
            java.nio.file.Files.walkFileTree(f.toPath(), new java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                @Override
                public java.nio.file.FileVisitResult visitFile(final java.nio.file.Path p, final java.nio.file.attribute.BasicFileAttributes a) throws IOException {
                    java.nio.file.Files.deleteIfExists(p);
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult visitFileFailed(final java.nio.file.Path p, final IOException e) {
                    return java.nio.file.FileVisitResult.CONTINUE;
                }

                @Override
                public java.nio.file.FileVisitResult postVisitDirectory(final java.nio.file.Path d, final IOException e) throws IOException {
                    try {
                        java.nio.file.Files.deleteIfExists(d);
                    } catch (final IOException ignored) {
                        // not empty (a file could not be deleted): left
                    }
                    return java.nio.file.FileVisitResult.CONTINUE;
                }
            });
        } catch (final IOException ignored) {
            // best effort
        }
    }
}
