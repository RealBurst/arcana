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

import java.awt.Dimension;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.Supplier;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.Timer;
import javax.swing.WindowConstants;

/**
 * Small window shown while compressing or extracting: what is done, a
 * moving bar, a detail line refreshed every half second (bytes written,
 * elapsed time) and a Cancel button. Closing the window cancels too.
 *
 * @author Stef
 * @since 1.3.0
 */
final class ProgressWindow extends JFrame {

    private static final long serialVersionUID = 1L;

    private final JLabel action = new JLabel();
    private final JLabel detail = new JLabel(" ");
    private final JProgressBar bar = new JProgressBar();
    private final JButton cancel = new JButton(Ui.text("button.cancel"));
    private final Timer timer;
    private final long start = System.currentTimeMillis();
    private volatile Supplier<String> details;

    /**
     * @param title    window title
     * @param text     what is done ("Compressing into x.zip")
     * @param onCancel run when the user cancels (on the event thread)
     */
    ProgressWindow(final String title, final String text, final Runnable onCancel) {
        super(title);
        setIconImages(Ui.icons());
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        setResizable(false);
        final JPanel p = new JPanel(null);
        p.setPreferredSize(new Dimension(480, 132));
        action.setText(text);
        action.setBounds(14, 12, 452, 20);
        bar.setIndeterminate(true);
        bar.setBounds(14, 40, 452, 18);
        detail.setBounds(14, 64, 452, 20);
        cancel.setBounds(366, 94, 100, 26);
        p.add(action);
        p.add(bar);
        p.add(detail);
        p.add(cancel);
        setContentPane(p);
        pack();
        setLocationRelativeTo(null);
        final Runnable doCancel = () -> {
            cancel.setEnabled(false);
            action.setText(Ui.text("progress.cancelling"));
            onCancel.run();
        };
        cancel.addActionListener(e -> doCancel.run());
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(final WindowEvent e) {
                if (cancel.isEnabled()) doCancel.run();
            }
        });
        timer = new Timer(500, e -> refresh());
        timer.start();
    }

    /** Source of the detail line (called on the event thread); the elapsed time is added. */
    void setDetails(final Supplier<String> details) {
        this.details = details;
    }

    void setAction(final String text) {
        action.setText(text);
    }

    /** Fraction done, 0 to 100; -1: unknown (moving bar). */
    void setPercent(final int percent) {
        bar.setIndeterminate(percent < 0);
        if (percent >= 0) bar.setValue(percent);
    }

    private void refresh() {
        final String elapsed = Ui.text("progress.elapsed", Ui.duration(System.currentTimeMillis() - start));
        final Supplier<String> d = details;
        final String s = d != null ? d.get() : null;
        detail.setText(s != null && !s.isEmpty() ? s + "   -   " + elapsed : elapsed);
    }

    @Override
    public void dispose() {
        timer.stop();
        super.dispose();
    }
}
