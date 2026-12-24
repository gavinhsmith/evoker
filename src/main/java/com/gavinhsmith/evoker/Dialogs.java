package com.gavinhsmith.evoker;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.DefaultCaret;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.StyleSheet;

/** Windows evoker shows when Prism runs it before a launch: there is no console to ask in or print to there. */
final class Dialogs {
    static {
        // Smooth text, where Java doesn't ask the desktop for it. Read when the first window opens.
        if (System.getProperty("awt.useSystemAAFontSettings") == null) System.setProperty("awt.useSystemAAFontSettings", "on");
    }

    private Dialogs() {}

    /** Only when Prism runs us (it sets INST_ID), without a console, and with a display. */
    static boolean available() {
        return Terminal.console() == null && System.getenv("INST_ID") != null && !GraphicsEnvironment.isHeadless();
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

    /** How wide the content of every window is, the space between the things in it, and the space around it. */
    private static final int CONTENT_WIDTH = Look.px(460), GAP = Look.px(12), EDGE = Look.px(20);

    /** Lists of optional content and a pack's messages scroll when they are higher than this. */
    private static final int SCROLL_HEIGHT = Look.px(300);

    /** This evoker's version: every window says so when it is a beta. */
    static String version = Main.VERSION;

    /**
     * What is in a window: the pack's icon and name with a status under it, a body (or null), and buttons, the first
     * being the default one.
     */
    static final class Window extends JPanel {
        final List<Look.Button> buttons = new ArrayList<>();
        final JLabel status;
        /** Closes the window; called when a button is pressed. */
        Runnable close = () -> { };
        private int pressed = -1;
        private Timer timer;

        Window(String pack, String status, JComponent body, String... labels) {
            super(new BorderLayout(0, EDGE));
            setBackground(Look.BACK);
            setBorder(BorderFactory.createEmptyBorder(EDGE, EDGE, EDGE, EDGE));
            JPanel names = new JPanel(new BorderLayout());
            names.setOpaque(false);
            this.status = Look.label(status, Font.PLAIN, 13, Look.MUTED);
            names.add(Look.label(pack, Font.BOLD, 20, Look.TEXT), BorderLayout.CENTER);
            JPanel lines = new JPanel(new BorderLayout());
            lines.setOpaque(false);
            lines.add(this.status, BorderLayout.CENTER);
            if (SelfUpdate.isBeta(version)) {
                lines.add(Look.label("evoker beta " + version + ": it may have bugs", Font.PLAIN, 13, Look.ORANGE), BorderLayout.SOUTH);
            }
            names.add(lines, BorderLayout.SOUTH);
            JPanel header = new JPanel(new BorderLayout(GAP + Look.px(2), 0));
            header.setOpaque(false);
            header.add(new Look.Badge(pack, icon()), BorderLayout.WEST);
            header.add(names, BorderLayout.CENTER);
            header.setPreferredSize(new Dimension(CONTENT_WIDTH, header.getPreferredSize().height)); // a long name is cut off
            add(header, BorderLayout.NORTH);
            if (body != null) add(body, BorderLayout.CENTER);
            if (labels.length == 0) return;
            JPanel row = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            row.setOpaque(false);
            for (String label : labels) {
                int index = buttons.size();
                Look.Button button = new Look.Button(label, index == 0);
                button.addActionListener(e -> press(index));
                buttons.add(button);
                if (index > 0) row.add(Box.createHorizontalStrut(Look.px(8)));
                row.add(button);
            }
            int over = row.getPreferredSize().width - CONTENT_WIDTH; // fonts differ in width
            if (over > 0) {
                for (Look.Button button : buttons) button.padding = Math.max(Look.px(8), button.padding - over / buttons.size() - 1);
                row.invalidate();
            }
            add(row, BorderLayout.SOUTH);
        }

        /** The index of the button that was pressed, -1 if none was. */
        int pressed() {
            return pressed;
        }

        private void press(int index) {
            stop();
            pressed = index;
            close.run();
        }

        /** Counts down on the first button (a second takes tick milliseconds), then presses it. */
        void countdown(int tick) {
            Look.Button first = buttons.get(0);
            String label = first.getText();
            int[] left = {SECONDS};
            first.setText(label + " (" + SECONDS + "s)");
            timer = new Timer(tick, e -> {
                if (--left[0] > 0) first.setText(label + " (" + left[0] + "s)");
                else press(0);
            });
            timer.start();
        }

        /** Ends the countdown, if there is one. */
        void stop() {
            if (timer != null) timer.stop();
        }
    }

    /** How long the window that says everything is up to date waits before it launches. */
    private static final int SECONDS = 3;

    /** The icon Prism shows for the instance it runs us for, or null. */
    private static BufferedImage icon() {
        String dir = System.getenv("INST_DIR");
        Path file = dir == null ? null : PrismInstance.icon(Paths.get(dir));
        try {
            return file == null ? null : ImageIO.read(file.toFile());
        } catch (IOException e) {
            return null;
        }
    }

    /** Opens window until a button is pressed or it is closed; returns the button's index, or -1. */
    private static int show(String pack, Window window) {
        JDialog dialog = new JDialog((Frame) null, "evoker: " + pack, true);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setContentPane(window);
        window.close = dialog::dispose;
        JRootPane root = dialog.getRootPane();
        root.setDefaultButton(window.buttons.get(0));
        root.registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.pack();
        dialog.setResizable(false);
        dialog.setLocationRelativeTo(null);
        dialog.setAlwaysOnTop(true); // or it opens behind Prism's window
        window.buttons.get(0).requestFocusInWindow();
        dialog.setVisible(true);
        window.stop();
        return window.pressed();
    }

    /** A checkbox per entry; returns the chosen keys, or null if the window is closed or cancelled. */
    static Set<String> choose(String pack, List<Choice> choices) {
        return onEdt(() -> {
            List<JCheckBox> boxes = choices.stream().map(c -> Look.checkBox(c.title(), c.selected())).collect(Collectors.toList());
            if (show(pack, chooseWindow(pack, choices, boxes)) != 0) return null;
            Set<String> chosen = new TreeSet<>();
            for (int i = 0; i < choices.size(); i++) {
                if (boxes.get(i).isSelected()) chosen.add(choices.get(i).key());
            }
            return chosen;
        });
    }

    static Window chooseWindow(String pack, List<Choice> choices, List<JCheckBox> boxes) {
        List<JComponent> rows = new ArrayList<>();
        int indent = Look.CHECK + Look.CHECK_GAP;
        for (int i = 0; i < choices.size(); i++) {
            JCheckBox box = boxes.get(i);
            String description = choices.get(i).description();
            if (description == null) {
                rows.add(box);
                continue;
            }
            JLabel under = text(Markdown.escape(description), CONTENT_WIDTH - 2 * GAP - Look.px(20) - indent, Look.MUTED);
            under.setBorder(BorderFactory.createEmptyBorder(0, indent, 0, 0));
            under.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    box.doClick(0);
                }
            });
            JPanel row = new JPanel(new BorderLayout(0, Look.px(2)));
            row.setOpaque(false);
            row.add(box, BorderLayout.NORTH);
            row.add(under, BorderLayout.CENTER);
            rows.add(row);
        }
        JPanel list = column(rows.toArray(new JComponent[0]));
        list.setOpaque(true);
        list.setBackground(Look.CARD);
        list.setBorder(BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP));
        return new Window(pack, "Choose the optional content you want", scroll(list), "Done", "Cancel");
    }

    /** html, wrapped to width. */
    private static JLabel text(String html, int width, Color color) {
        // pt, as Swing makes px 1.3 times as wide
        return Look.label("<html><div style='width:" + width + "pt'>" + html + "</div></html>", Font.PLAIN, 13, color);
    }

    static void message(String pack, String text) {
        onEdt(() -> show(pack, messageWindow(pack, text)));
    }

    static Window messageWindow(String pack, String text) {
        return new Window(pack, "A message from evoker", text(Markdown.escape(text), CONTENT_WIDTH, Look.TEXT), "OK");
    }

    /** The instance's evoker is about to update itself; false to quit (or if closed). */
    static boolean updateEvoker(String pack, String from, String to) {
        return onEdt(() -> show(pack, updateEvokerWindow(pack, from, to))) == 0;
    }

    static Window updateEvokerWindow(String pack, String from, String to) {
        return new Window(pack, "evoker needs an update", text(change("evoker: " + from + " -> " + to)
                + "<br><br>evoker keeps this pack up to date. Once it has updated itself, launch the instance again.",
                CONTENT_WIDTH, Look.TEXT), "Update", "Quit");
    }

    /** What evoker is and does, before it installs a pack for the first time; false to quit (or if closed). */
    static boolean welcome(String pack, String readme) {
        return onEdt(() -> show(pack, welcomeWindow(pack, readme))) == 0;
    }

    /** readme: the pack's own words (Markdown), or null. */
    static Window welcomeWindow(String pack, String readme) {
        JLabel evoker = text("evoker will now download the pack's mods, resource packs, shaders and configs."
                + "<br><br>Before later launches it checks for a new version of the pack, and asks you before updating."
                + " Your worlds, and files you add yourself, are left alone.", CONTENT_WIDTH, Look.TEXT);
        return new Window(pack, "Kept up to date by evoker", readme == null ? evoker : column(evoker, markdown(readme)),
                "Install", "Quit");
    }

    /**
     * The pack is up to date: returns the index of the button pressed, or -1 if the window was closed. The first one
     * launches, and is pressed by itself after a few seconds.
     */
    static int upToDate(String pack, String... buttons) {
        return onEdt(() -> {
            Window window = upToDateWindow(pack, buttons);
            window.countdown(1000);
            return show(pack, window);
        });
    }

    static Window upToDateWindow(String pack, String... buttons) {
        return new Window(pack, "evoker mods are up to date", null, buttons);
    }

    /** components under each other, with space between. */
    private static JPanel column(JComponent... components) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        for (JComponent c : components) {
            if (panel.getComponentCount() > 0) panel.add(Box.createVerticalStrut(GAP));
            c.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            panel.add(c);
        }
        return panel;
    }

    /** A pack's text. Links open in the browser. */
    private static JComponent markdown(String text) {
        JEditorPane pane = new JEditorPane();
        pane.setContentType("text/html");
        pane.setEditable(false);
        pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        pane.setFont(Look.font(Font.PLAIN, 13));
        pane.setForeground(Look.TEXT);
        pane.setBackground(Look.CARD);
        pane.setBorder(BorderFactory.createEmptyBorder(GAP, GAP, GAP - Look.px(10), GAP)); // the last paragraph has 10 under it
        StyleSheet style = ((HTMLDocument) pane.getDocument()).getStyleSheet();
        style.addRule("body { margin: 0 }");
        style.addRule("a { color: #4DD9E8 }");
        style.addRule("h2, h3, h4 { margin-top: 0; margin-bottom: " + Look.px(6) + " }");
        style.addRule("p, ul, ol, pre { margin-top: 0; margin-bottom: " + Look.px(10) + " }");
        style.addRule("ul, ol { margin-left: " + Look.px(20) + " }");
        ((DefaultCaret) pane.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE); // stays at the top
        pane.setText(Markdown.html(text));
        pane.addHyperlinkListener(e -> {
            if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && e.getURL() != null) browse(e.getURL().toString());
        });
        return scroll(pane);
    }

    /** A card with content in it, as high as it needs up to a limit, then it scrolls. */
    private static JComponent scroll(JComponent content) {
        JScrollPane scroll = new JScrollPane(content, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(Look.card(0));
        scroll.getViewport().setBackground(Look.CARD);
        Look.style(scroll.getVerticalScrollBar());
        Insets frame = scroll.getInsets();
        content.setSize(CONTENT_WIDTH - frame.left - frame.right, Short.MAX_VALUE); // wraps the text, which tells its height
        Dimension size = new Dimension(CONTENT_WIDTH, Math.min(content.getPreferredSize().height + frame.top + frame.bottom, SCROLL_HEIGHT));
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
        return onEdt(() -> show(pack, updateWindow(pack, message, changes, note, buttons)));
    }

    static Window updateWindow(String pack, String message, List<String> changes, String note, String... buttons) {
        String list = changes.stream().limit(SHOWN).map(Dialogs::change).collect(Collectors.joining("<br>"));
        if (changes.size() > SHOWN) list += "<br>and " + (changes.size() - SHOWN) + " more";
        JPanel card = new JPanel(new BorderLayout());
        card.setBackground(Look.CARD);
        card.setBorder(Look.card(GAP));
        card.add(text(list, CONTENT_WIDTH - 2 * GAP - 2 * Look.px(2), Look.TEXT));
        JLabel under = text(note, CONTENT_WIDTH, Look.MUTED);
        return new Window(pack, "An update is available", message == null ? column(card, under)
                : column(markdown(message), Look.label("What changes", Font.BOLD, 14, Look.TEXT), card, under), buttons);
    }

    private static final Pattern CHANGE = Pattern.compile("(?:[a-z]+:(?! ))?([^:]+): (.*)");

    /** A line like "modrinth:sodium: 0.6.12 -> 0.6.13" as html: the name bold, what happened to it in color. */
    static String change(String line) {
        Matcher m = CHANGE.matcher(line);
        if (!m.matches()) return Markdown.escape(line);
        String what = m.group(2);
        String color = what.startsWith("added") ? "#9BF05B" : what.equals("removed") ? "#FF7A5C" : "#4DD9E8";
        return "<b>" + Markdown.escape(m.group(1)) + "</b> &nbsp;<font color='" + color + "'>"
                + Markdown.escape(what).replace("-&gt;", "&rarr;") + "</font>";
    }

    /**
     * Two bars: the file being downloaded, and the whole pack. Opens when the first file has to be downloaded, so not
     * at all when everything is in place. It can't be closed: Prism's own button stops the launch.
     */
    static final class ProgressWindow implements Progress {
        private final String pack;
        private final JLabel fileLabel = Look.label(" ", Font.PLAIN, 13, Look.TEXT);
        private final Look.Bar fileBar = new Look.Bar(Look.CYAN), packBar = new Look.Bar(Look.GREEN);
        private Window window;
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
            if (frame != null) show(0, -1);
        }

        @Override
        public void bytes(long read, long length) {
            long now = System.nanoTime();
            if (frame == null || read != length && now - shown < 50_000_000) return; // 20 times a second is enough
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
                    f.setContentPane(window());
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

        Window window() {
            fileLabel.setPreferredSize(new Dimension(CONTENT_WIDTH, fileLabel.getPreferredSize().height)); // whatever the text
            return window = new Window(pack, "Installing", column(packBar, fileLabel, fileBar));
        }

        /** The current file: read of length bytes, length -1 if unknown and 0 for a file that is in place. */
        void show(long read, long length) {
            double part = length > 0 ? Math.min(1, (double) read / length) : 0;
            double whole = files == 0 ? 0 : (current - 1 + part) / files;
            String of = "Installing file " + current + " of " + files;
            String text = length == 0 ? null
                    : name + (read == 0 ? "" : " (" + megabytes(read)
                            + (length < 0 ? "" : " of " + megabytes(length)) + " MB)");
            SwingUtilities.invokeLater(() -> {
                window.status.setText(of);
                packBar.set(whole);
                if (text == null) return;
                fileLabel.setText(text);
                fileBar.set(length < 0 ? -1 : part);
            });
        }

        private static String megabytes(long bytes) {
            return String.format("%.1f", bytes / 1e6);
        }
    }

    private static <T> T onEdt(Supplier<T> action) {
        List<T> result = new ArrayList<>(1);
        try {
            SwingUtilities.invokeAndWait(() -> {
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
