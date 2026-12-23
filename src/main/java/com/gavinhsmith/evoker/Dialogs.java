package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import java.awt.BorderLayout;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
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
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.DefaultCaret;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.StyleSheet;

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

    /** How wide the content of every window is, and the space between the things in it. */
    private static final int WIDTH = 440, GAP = 12;

    /** A checkbox per entry; returns the chosen keys, or null if the window is closed or cancelled. */
    static Set<String> choose(String pack, List<Choice> choices) {
        return onEdt(() -> {
            List<JCheckBox> boxes = choices.stream().map(c -> new JCheckBox(c.title(), c.selected())).collect(Collectors.toList());
            if (show(choosePanel(pack, choices, boxes), "evoker: " + pack, JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
                return null;
            }
            Set<String> chosen = new TreeSet<>();
            for (int i = 0; i < choices.size(); i++) {
                if (boxes.get(i).isSelected()) chosen.add(choices.get(i).key());
            }
            return chosen;
        });
    }

    static JPanel choosePanel(String pack, List<Choice> choices, List<JCheckBox> boxes) {
        List<JComponent> rows = new ArrayList<>();
        rows.add(text(Markdown.escape(pack) + " has optional content. Choose what to install:", 0));
        for (int i = 0; i < choices.size(); i++) {
            JCheckBox box = boxes.get(i);
            box.setMargin(new Insets(0, 0, 0, 0));
            String description = choices.get(i).description();
            if (description == null) {
                rows.add(box);
                continue;
            }
            JPanel row = new JPanel(new BorderLayout(0, 2));
            row.add(box, BorderLayout.NORTH);
            row.add(text(Markdown.escape(description), 24), BorderLayout.CENTER);
            rows.add(row);
        }
        return column(rows.toArray(new JComponent[0]));
    }

    /** html, wrapped to the width of the window, from indent. */
    private static JLabel text(String html, int indent) {
        // pt, as Swing makes px 1.3 times as wide
        JLabel label = new JLabel("<html><div style='width:" + (WIDTH - indent) + "pt'>" + html + "</div></html>");
        label.setBorder(BorderFactory.createEmptyBorder(0, indent, 0, 0));
        return label;
    }

    static void message(String pack, String text) {
        onEdt(() -> show(text(Markdown.escape(text), 0), "evoker: " + pack, JOptionPane.DEFAULT_OPTION));
    }

    /** What evoker is and does, before it installs a pack for the first time; false to quit (or if closed). */
    static boolean welcome(String pack, String readme) {
        return onEdt(() -> buttons(welcomePanel(pack, readme), pack, "Install", "Quit")) == 0;
    }

    /** readme: the pack's own words (Markdown), or null. */
    static JPanel welcomePanel(String pack, String readme) {
        JLabel evoker = text("<b>" + Markdown.escape(pack) + "</b> is kept up to date by evoker."
                + "<br><br>evoker will now download the pack's mods, resource packs, shaders and configs."
                + "<br><br>Before later launches it checks for a new version of the pack, and asks you before updating."
                + " Your worlds, and files you add yourself, are left alone.", 0);
        return readme == null ? column(evoker) : column(evoker, markdown(readme));
    }

    /** components under each other, with space between. */
    private static JPanel column(JComponent... components) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        for (JComponent c : components) {
            if (panel.getComponentCount() > 0) panel.add(Box.createVerticalStrut(GAP));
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
        pane.setBorder(BorderFactory.createEmptyBorder(GAP, GAP, GAP - 10, GAP)); // the last paragraph has 10 under it
        StyleSheet style = ((HTMLDocument) pane.getDocument()).getStyleSheet();
        style.addRule("body { margin: 0 }");
        style.addRule("h2, h3, h4 { margin-top: 0; margin-bottom: 6 }");
        style.addRule("p, ul, ol, pre { margin-top: 0; margin-bottom: 10 }");
        style.addRule("ul, ol { margin-left: 20 }");
        ((DefaultCaret) pane.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE); // stays at the top
        pane.setText(Markdown.html(text));
        pane.addHyperlinkListener(e -> {
            if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && e.getURL() != null) browse(e.getURL().toString());
        });
        JScrollPane scroll = new JScrollPane(pane, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        Insets frame = scroll.getInsets();
        pane.setSize(WIDTH - frame.left - frame.right, Short.MAX_VALUE); // wraps the text, which tells its height
        Dimension size = new Dimension(WIDTH, Math.min(pane.getPreferredSize().height + frame.top + frame.bottom, 260));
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
        StringBuilder list = new StringBuilder();
        changes.stream().limit(SHOWN).forEach(c -> list.append(list.length() == 0 ? "" : "<br>").append("&bull; ").append(Markdown.escape(c)));
        if (changes.size() > SHOWN) list.append("<br>and ").append(changes.size() - SHOWN).append(" more");
        JLabel label = text(list.toString(), GAP);
        JLabel title = new JLabel(pack + " has an update:"), under = new JLabel(note);
        return message == null ? column(title, label, under)
                : column(title, markdown(message), new JLabel("What changes:"), label, under);
    }

    /** How long the window that says everything is up to date waits before it launches. */
    private static final int SECONDS = 3;

    /**
     * The pack is up to date: returns the index of the button pressed, or -1 if the window was closed. The first one
     * launches, and is pressed by itself after a few seconds.
     */
    static int upToDate(String pack, String... buttons) {
        return onEdt(() -> {
            JOptionPane pane = countdown(text("<b>" + Markdown.escape(pack) + "</b>'s mods are up to date.", 0), 1000, buttons);
            show(pane, "evoker: " + pack);
            return pressed(pane);
        });
    }

    /** content with buttons, the first counting down (a second takes tick milliseconds) and then pressing itself. */
    static JOptionPane countdown(Object content, int tick, String... labels) {
        JOptionPane pane = pane(content, labels);
        JButton launch = (JButton) pane.getOptions()[0];
        int[] left = {SECONDS};
        launch.setText(labels[0] + " (" + SECONDS + "s)");
        Timer timer = new Timer(tick, e -> {
            if (--left[0] > 0) launch.setText(labels[0] + " (" + left[0] + "s)");
            else pane.setValue(launch);
        });
        pane.addPropertyChangeListener(JOptionPane.VALUE_PROPERTY, e -> {
            if (e.getNewValue() != JOptionPane.UNINITIALIZED_VALUE) timer.stop();
        });
        timer.start();
        return pane;
    }

    /** The index of the button pressed in pane, -1 if it was closed. */
    static int pressed(JOptionPane pane) {
        return Arrays.asList(pane.getOptions()).indexOf(pane.getValue());
    }

    /** content with buttons (the first is the default); returns the index of the one pressed, -1 if closed. */
    private static int buttons(Object content, String pack, String... buttons) {
        JOptionPane pane = pane(content, buttons);
        show(pane, "evoker: " + pack);
        return pressed(pane);
    }

    /** content with buttons, each as wide as its label: given only the labels, all would be as wide as the longest. */
    static JOptionPane pane(Object content, String... labels) {
        JOptionPane pane = new JOptionPane(content, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION);
        JButton[] buttons = new JButton[labels.length];
        for (int i = 0; i < labels.length; i++) {
            JButton button = buttons[i] = new JButton(labels[i]);
            button.addActionListener(e -> pane.setValue(button));
        }
        pane.setOptions(buttons);
        pane.setInitialValue(buttons[0]);
        return pane;
    }

    /**
     * Two bars: the file being downloaded, and the whole pack. Opens when the first file has to be downloaded, so not
     * at all when everything is in place. It can't be closed: Prism's own button stops the launch.
     */
    static final class ProgressWindow implements Progress {
        private static final int STEPS = 1000;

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
            panel.setBorder(BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP));
            for (JComponent c : listOf(packLabel, packBar, fileLabel, fileBar)) {
                if (c == fileLabel) panel.add(Box.createVerticalStrut(GAP));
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
