package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.event.HyperlinkEvent;

/** Windows evoker shows when Prism runs it before a launch: there is no console to ask in or print to there. */
final class Dialogs {
    private Dialogs() {}

    /** Only when Prism runs us (it sets INST_ID), without a console, and with a display. */
    static boolean available() {
        return System.console() == null && System.getenv("INST_ID") != null && !GraphicsEnvironment.isHeadless();
    }

    /** An optional entry to offer; selected when it is installed now. */
    static final class Choice extends Value {
        private final String key;
        private final String title;
        private final String description;
        private final boolean selected;

        Choice(String key, String title, String description, boolean selected) {
            this.key = key;
            this.title = title;
            this.description = description;
            this.selected = selected;
        }

        String key() {
            return key;
        }

        String title() {
            return title;
        }

        String description() {
            return description;
        }

        boolean selected() {
            return selected;
        }

        @Override
        Object[] values() {
            return new Object[] {key, title, description, selected};
        }
    }

    /** A checkbox per entry; returns the chosen keys (none if the window is closed or cancelled). */
    static Set<String> choose(String pack, List<Choice> choices) {
        return onEdt(() -> {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.add(new JLabel(pack + " has optional content. Choose what to install:"));
            List<JCheckBox> boxes = new ArrayList<>();
            for (Choice c : choices) {
                panel.add(Box.createVerticalStrut(10));
                JCheckBox box = new JCheckBox(c.title(), c.selected());
                boxes.add(box);
                panel.add(box);
                if (c.description() != null) {
                    JLabel description = new JLabel("<html><div style='width:320px'>" + Markdown.escape(c.description()) + "</div></html>");
                    description.setBorder(BorderFactory.createEmptyBorder(0, 24, 0, 0));
                    panel.add(description);
                }
            }
            Set<String> chosen = new TreeSet<>();
            if (show(panel, "evoker: " + pack, JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION) {
                for (int i = 0; i < choices.size(); i++) {
                    if (boxes.get(i).isSelected()) chosen.add(choices.get(i).key());
                }
            }
            return chosen;
        });
    }

    static void message(String pack, String text) {
        onEdt(() -> show(new JLabel(text), "evoker: " + pack, JOptionPane.DEFAULT_OPTION));
    }

    /** What evoker is and does, before it installs a pack for the first time; false to quit (or if closed). */
    static boolean welcome(String pack, String readme) {
        return onEdt(() -> buttons(welcomePanel(pack, readme), pack, "Install", "Quit")) == 0;
    }

    /** readme: the pack's own words (Markdown), or null. */
    static JPanel welcomePanel(String pack, String readme) {
        JLabel evoker = new JLabel("<html><div style='width:320px'><b>" + Markdown.escape(pack) + "</b> is kept up to date by evoker."
                + "<br><br>evoker will now download the pack's mods, resource packs, shaders and configs."
                + "<br><br>Before later launches it checks for a new version of the pack, and asks you before updating."
                + " Your worlds, and files you add yourself, are left alone.</div></html>");
        return readme == null ? column(evoker) : column(evoker, markdown(readme));
    }

    /** components under each other, with space between. */
    private static JPanel column(JComponent... components) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        for (JComponent c : components) {
            if (panel.getComponentCount() > 0) panel.add(Box.createVerticalStrut(10));
            c.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            panel.add(c);
        }
        return panel;
    }

    /** A pack's text, as high as it needs up to a limit, then it scrolls. Links open in the browser. */
    private static JComponent markdown(String text) {
        JEditorPane pane = new JEditorPane();
        pane.setContentType("text/html");
        pane.setEditable(false);
        pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        pane.setFont(UIManager.getFont("Label.font"));
        pane.setText(Markdown.html(text));
        pane.setCaretPosition(0);
        pane.addHyperlinkListener(e -> {
            if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && e.getURL() != null) browse(e.getURL().toString());
        });
        int width = 440;
        pane.setSize(width, Short.MAX_VALUE); // wraps the text, which tells its height
        JScrollPane scroll = new JScrollPane(pane);
        Dimension size = new Dimension(width + 24, Math.min(pane.getPreferredSize().height + 8, 260));
        scroll.setPreferredSize(size);
        scroll.setMaximumSize(size);
        return scroll;
    }

    /** Opens url outside the window's thread, as some desktops take a while. */
    private static void browse(String url) {
        Thread thread = new Thread(() -> {
            try {
                Desktop.getDesktop().browse(URI.create(url));
            } catch (IOException | RuntimeException e) {
                Main.warn("cannot open " + url + ": " + e.getMessage());
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    /** Changes shown when a pack has an update; more than this are counted. */
    private static final int SHOWN = 15;

    /**
     * The author's message (Markdown, or null), the pack's changes, a note under them, and a button per entry of
     * buttons (the first is the default); returns the index of the button pressed, or -1 if the window was closed.
     */
    static int update(String pack, String message, List<String> changes, String note, String... buttons) {
        return onEdt(() -> buttons(updatePanel(pack, message, changes, note), pack, buttons));
    }

    static JPanel updatePanel(String pack, String message, List<String> changes, String note) {
        StringBuilder list = new StringBuilder("<html><div style='width:320px'>");
        changes.stream().limit(SHOWN).forEach(c -> list.append("&bull; ").append(Markdown.escape(c)).append("<br>"));
        if (changes.size() > SHOWN) list.append("and ").append(changes.size() - SHOWN).append(" more");
        JLabel label = new JLabel(list.append("</div></html>").toString());
        label.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 0));
        JLabel title = new JLabel(pack + " has an update:"), under = new JLabel(note);
        return message == null ? column(title, label, under)
                : column(title, markdown(message), new JLabel("What changes:"), label, under);
    }

    /** content with buttons (the first is the default); returns the index of the one pressed, -1 if closed. */
    private static int buttons(Object content, String pack, String... buttons) {
        JOptionPane pane = new JOptionPane(content, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, buttons, buttons[0]);
        show(pane, "evoker: " + pack);
        return listOf(buttons).indexOf(pane.getValue());
    }

    /**
     * Two bars: the file being downloaded, and the whole pack. Opens when the first file has to be downloaded, so not
     * at all when everything is in place. It can't be closed: Prism's own button stops the launch.
     */
    static final class ProgressWindow implements Progress {
        private static final int WIDTH = 420, STEPS = 1000;

        private final String pack;
        private final JLabel fileLabel = new JLabel(" "), packLabel = new JLabel(" ");
        private final JProgressBar fileBar = new JProgressBar(0, STEPS), packBar = new JProgressBar(0, STEPS);
        private JFrame frame;
        private boolean failed;
        private int files, current;
        private String name;
        private long shown;

        ProgressWindow(String pack) {
            this.pack = pack;
        }

        @Override
        public void total(int files) {
            this.files = files;
        }

        @Override
        public void next() {
            current++;
            if (frame != null) show(0, 0);
        }

        @Override
        public void file(String name) {
            this.name = name.replaceFirst("^[a-z]+:", "");
            if (frame == null && !failed) open();
            show(0, -1);
        }

        @Override
        public void bytes(long read, long length) {
            long now = System.nanoTime();
            if (read != length && now - shown < 50_000_000) return; // 20 times a second is enough
            shown = now;
            show(read, length);
        }

        @Override
        public void close() {
            if (frame != null) SwingUtilities.invokeLater(frame::dispose);
        }

        private void open() {
            try {
                frame = onEdt(() -> {
                    JFrame f = new JFrame("evoker: " + pack);
                    f.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
                    f.setContentPane(panel());
                    f.pack();
                    f.setResizable(false);
                    f.setLocationRelativeTo(null);
                    // Opens in front of Prism's window, but doesn't stay over everything during a long download.
                    f.setAlwaysOnTop(true);
                    f.setVisible(true);
                    f.setAlwaysOnTop(false);
                    return f;
                });
            } catch (EvokerException e) {
                failed = true; // install without it
                Main.warn(e.getMessage());
            }
        }

        JPanel panel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
            for (JComponent c : listOf(packLabel, packBar, fileLabel, fileBar)) {
                if (c == fileLabel) panel.add(Box.createVerticalStrut(14));
                if (c instanceof JProgressBar) panel.add(Box.createVerticalStrut(4));
                c.setAlignmentX(JComponent.LEFT_ALIGNMENT);
                Dimension size = new Dimension(WIDTH, c.getPreferredSize().height); // whatever the text
                c.setPreferredSize(size);
                c.setMaximumSize(size);
                panel.add(c);
            }
            return panel;
        }

        /** The current file: read of length bytes, length -1 if unknown and 0 for a file that is in place. */
        void show(long read, long length) {
            double part = length > 0 ? Math.min(1, (double) read / length) : 0;
            int whole = files == 0 ? 0 : (int) (STEPS * (current - 1 + part) / files);
            String of = "Installing " + pack + ": file " + current + " of " + files;
            String text = length == 0 ? null
                    : "Downloading " + name + (read == 0 ? "" : " (" + megabytes(read)
                            + (length < 0 ? "" : " of " + megabytes(length)) + " MB)");
            SwingUtilities.invokeLater(() -> {
                packLabel.setText(of);
                packBar.setValue(whole);
                if (text == null) return;
                fileLabel.setText(text);
                fileBar.setIndeterminate(length < 0);
                fileBar.setValue((int) (STEPS * part));
            });
        }

        private static String megabytes(long bytes) {
            return String.format("%.1f", bytes / 1e6);
        }
    }

    private static int show(Object content, String title, int options) {
        JOptionPane pane = new JOptionPane(content, JOptionPane.PLAIN_MESSAGE, options);
        show(pane, title);
        Object value = pane.getValue();
        return value instanceof Integer ? (Integer) value : JOptionPane.CLOSED_OPTION;
    }

    /** A dialog kept on top, so it doesn't open behind Prism's window. */
    private static void show(JOptionPane pane, String title) {
        JDialog dialog = pane.createDialog(null, title);
        dialog.setAlwaysOnTop(true);
        dialog.setVisible(true);
        dialog.dispose();
    }

    private static <T> T onEdt(Supplier<T> action) {
        List<T> result = new ArrayList<>(1);
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                } catch (Exception ignored) {
                    // the default look works too
                }
                result.add(action.get());
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EvokerException("interrupted", e);
        } catch (InvocationTargetException e) {
            throw new EvokerException("cannot show a window: " + e.getCause(), e);
        }
        return result.get(0);
    }
}
