package com.gavinhsmith.evoker;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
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
import java.util.TimerTask;
import java.util.TreeSet;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JRootPane;
import javax.swing.JScrollPane;
import javax.swing.JSeparator;
import javax.swing.KeyStroke;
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

    /** How wide the content of every window is, and the space between the things in it and around it. */
    private static final int CONTENT_WIDTH = Look.px(460), GAP = Look.px(14);

    /** Between a label and what it belongs to. */
    private static final int NEAR = Look.px(5);

    /** Lists of optional content and a pack's messages scroll when they are higher than this. */
    private static final int SCROLL_HEIGHT = Look.px(300);

    /** The folder of the instance Prism runs us for, or null. */
    static String instance = System.getenv("INST_DIR");

    private static final String AUTHOR = "https://github.com/gavinhsmith";

    /** This evoker's version, which every window shows. */
    static String version = Main.VERSION;

    /**
     * What is in a window: the pack's icon (if it has one, as high as a name, a status and a line of description)
     * beside its name with a status under it, a body (or null), buttons, the first
     * being the default one, and which evoker this is.
     */
    static final class Window extends JPanel {
        final List<JButton> buttons = new ArrayList<>();
        final JLabel status;
        /** Closes the window; called when a button is pressed. */
        Runnable close = () -> { };
        private int pressed = -1;
        private Timer timer;

        Window(String pack, String status, JComponent body, String... labels) {
            this(pack, status, null, body, labels);
        }

        /** description: what the pack says it is (Markdown), under the status, or null. */
        Window(String pack, String status, String description, JComponent body, String[] labels) {
            super(new BorderLayout(0, body == null ? GAP / 2 : GAP)); // without a body, there are two gaps between
            setBorder(BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP));
            this.status = label(status);
            JLabel name = label(pack);
            name.setFont(Look.font(true));
            BufferedImage icon = icon();
            JPanel names = column(NEAR, name, this.status);
            int iconSize = names.getPreferredSize().height + GAP + label(" ").getPreferredSize().height;
            if (description != null) {
                names = column(GAP, names, line(description, icon == null ? CONTENT_WIDTH : CONTENT_WIDTH - iconSize - GAP));
            }
            JPanel header = new JPanel(new BorderLayout(GAP, 0));
            header.add(names, BorderLayout.CENTER);
            if (icon != null) {
                JLabel label = new JLabel(fit(icon, iconSize));
                label.setVerticalAlignment(JLabel.TOP);
                header.add(label, BorderLayout.WEST);
            }
            header.setPreferredSize(new Dimension(CONTENT_WIDTH, header.getPreferredSize().height)); // a long name is cut off
            add(header, BorderLayout.NORTH);
            if (body != null) add(body, BorderLayout.CENTER);
            if (labels.length == 0) {
                add(footer(), BorderLayout.SOUTH);
                return;
            }
            JPanel row = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
            for (String label : labels) {
                int index = buttons.size();
                JButton button = new JButton(label);
                button.setFont(Look.font(false));
                button.addActionListener(e -> press(index));
                buttons.add(button);
                if (index > 0) row.add(Box.createHorizontalStrut(Look.px(6)));
                row.add(button);
            }
            int over = row.getPreferredSize().width - CONTENT_WIDTH; // fonts differ in width
            for (JButton button : buttons) {
                Dimension size = button.getPreferredSize();
                if (over > 0) button.setPreferredSize(new Dimension(size.width - over / buttons.size() - 1, size.height));
            }
            add(column(GAP, row, footer()), BorderLayout.SOUTH);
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
            JButton first = buttons.get(0);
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

    /** The icon Prism shows for the instance, or null if it has none of its own. */
    private static BufferedImage icon() {
        Path file = instance == null ? null : PrismInstance.icon(Paths.get(instance));
        try {
            return file == null ? null : ImageIO.read(file.toFile());
        } catch (IOException e) {
            return null;
        }
    }

    /** image, as large as fits in a square of size. */
    private static Icon fit(BufferedImage image, int size) {
        double scale = (double) size / Math.max(image.getWidth(), image.getHeight());
        return new ImageIcon(image.getScaledInstance(Math.max(1, (int) (image.getWidth() * scale)),
                Math.max(1, (int) (image.getHeight() * scale)), Image.SCALE_SMOOTH));
    }

    /** "Managed by evoker v0.12.0", and who made it. */
    private static JPanel footer() {
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        footer.add(label("Managed by "));
        footer.add(link("evoker", AUTHOR + "/evoker"));
        footer.add(label((SelfUpdate.published(version) ? " v" : " ") + version + "  \u00b7  Made w/ <3 by "));
        footer.add(link("gavinhsmith", AUTHOR));
        double fits = (double) CONTENT_WIDTH / footer.getPreferredSize().width; // fonts differ in width
        for (Component c : footer.getComponents()) {
            if (fits < 1) c.setFont(c.getFont().deriveFont((float) Math.floor(c.getFont().getSize2D() * fits)));
        }
        return footer;
    }

    private static JLabel link(String text, String url) {
        JLabel link = html("<font color='" + Look.link() + "'><u>" + text + "</u></font>");
        link.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        link.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                browse(url);
            }
        });
        return link;
    }

    /** Plain text, always: a pack's name isn't markup, even one that starts with <html>. */
    private static JLabel label(String text) {
        JLabel label = new JLabel(text);
        label.setFont(Look.font(false));
        label.putClientProperty("html.disable", true);
        return label;
    }

    /** evoker's own markup, with anything from a pack in it escaped (Markdown.escape, or Markdown.html). */
    private static JLabel html(String html) {
        JLabel label = new JLabel("<html>" + html + "</html>");
        label.setFont(Look.font(false));
        label.putClientProperty("html.disable", false);
        return label;
    }

    /**
     * evoker's icon (.github/icon.svg, drawn as PNGs at the sizes desktops ask for), for its windows' title bars and
     * taskbar entries; fewer, or none, if some are missing.
     */
    static List<Image> icons() {
        List<Image> icons = new ArrayList<>();
        for (int size : new int[] {16, 24, 32, 48, 64, 128, 256}) {
            java.net.URL png = Dialogs.class.getResource("icon-" + size + ".png");
            if (png == null) continue;
            try {
                icons.add(ImageIO.read(png));
            } catch (IOException e) {
                // a window without that size
            }
        }
        return icons;
    }

    /** Opens window until a button is pressed or it is closed; returns the button's index, or -1. */
    private static int show(String pack, Window window) {
        JDialog dialog = new JDialog((Frame) null, "evoker: " + pack, true);
        dialog.setIconImages(icons());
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
            List<JCheckBox> boxes = choices.stream().map(c -> checkBox(c.title(), c.selected())).collect(Collectors.toList());
            if (show(pack, chooseWindow(pack, choices, boxes)) != 0) return null;
            Set<String> chosen = new TreeSet<>();
            for (int i = 0; i < choices.size(); i++) {
                if (boxes.get(i).isSelected()) chosen.add(choices.get(i).key());
            }
            return chosen;
        });
    }

    private static final int CHECK_GAP = Look.px(8);

    static JCheckBox checkBox(String title, boolean selected) {
        JCheckBox box = new JCheckBox(title, selected);
        box.putClientProperty("html.disable", true);
        box.setFont(Look.font(false));
        Look.resize(box);
        box.setIconTextGap(CHECK_GAP);
        return box;
    }

    static Window chooseWindow(String pack, List<Choice> choices, List<JCheckBox> boxes) {
        List<JComponent> rows = new ArrayList<>();
        int indent = Look.CHECK + CHECK_GAP;
        for (int i = 0; i < choices.size(); i++) {
            JCheckBox box = boxes.get(i);
            String description = choices.get(i).description();
            if (description == null) {
                rows.add(box);
                continue;
            }
            JLabel under = text(Markdown.escape(description), CONTENT_WIDTH - 2 * ROOM - Look.px(20) - indent);
            under.setBorder(BorderFactory.createEmptyBorder(0, indent, 0, 0));
            under.addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    box.doClick(0);
                }
            });
            JPanel row = new JPanel(new BorderLayout(0, Look.px(2)));
            row.add(box, BorderLayout.NORTH);
            row.add(under, BorderLayout.CENTER);
            rows.add(row);
        }
        JPanel list = column(Look.px(10), rows.toArray(new JComponent[0]));
        list.setBorder(BorderFactory.createEmptyBorder(ROOM, ROOM, ROOM, ROOM));
        return new Window(pack, "Choose the optional content you want", scroll(list), "Done", "Cancel");
    }

    /** html, wrapped to width. */
    private static JLabel text(String html, int width) {
        // pt, as Swing makes px 1.3 times as wide
        return html("<div style='width:" + width + "pt'>" + html + "</div>");
    }

    static void message(String pack, String text) {
        onEdt(() -> show(pack, messageWindow(pack, text)));
    }

    static Window messageWindow(String pack, String text) {
        return new Window(pack, "A message from evoker", text(Markdown.escape(text), CONTENT_WIDTH), "OK");
    }

    /** The instance's evoker is about to update itself; false to quit (or if closed). */
    static boolean updateEvoker(String pack, String from, String to) {
        return onEdt(() -> show(pack, updateEvokerWindow(pack, from, to))) == 0;
    }

    static Window updateEvokerWindow(String pack, String from, String to) {
        return new Window(pack, "evoker needs an update", column(GAP, text(change("evoker: " + from + " -> " + to), CONTENT_WIDTH),
                text("evoker keeps this pack up to date. Once it has updated itself, launch the instance again.", CONTENT_WIDTH)),
                "Update", "Quit");
    }

    /** What evoker is and does, before it installs a pack for the first time; false to quit (or if closed). */
    static boolean welcome(Manifest pack, String readme) {
        return onEdt(() -> show(pack.name(), welcomeWindow(pack, readme))) == 0;
    }

    /** The pack's description and readme (Markdown, or null) are its own words; the rest is evoker's. */
    static Window welcomeWindow(Manifest pack, String readme) {
        List<JComponent> body = new ArrayList<>();
        if (readme != null) body.add(markdown(readme));
        else if (pack.description() != null) body.add(new JSeparator()); // what follows is evoker's, not the pack's
        body.add(text("evoker will now download this pack's mods, resource packs, shaders, and configs.", CONTENT_WIDTH));
        body.add(text("evoker allows pack maintainers to keep your modpack up to date without messing with your options.",
                CONTENT_WIDTH));
        return new Window(pack.name(), pack.author() == null ? "Ready to install" : "by " + pack.author(),
                pack.description(), column(GAP, body.toArray(new JComponent[0])), new String[] {"Install", "Quit"});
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
        return new Window(pack, "Everything is up to date", null, buttons);
    }

    /** components under each other, with gap between. */
    private static JPanel column(int gap, JComponent... components) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        for (JComponent c : components) {
            if (panel.getComponentCount() > 0) panel.add(Box.createVerticalStrut(gap));
            c.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            c.setMaximumSize(new Dimension(Short.MAX_VALUE, c.getPreferredSize().height)); // a label's text can get longer
            panel.add(c);
        }
        return panel;
    }

    /** A pack's text in a box. */
    private static JComponent markdown(String text) {
        JEditorPane pane = pane(Markdown.html(text));
        pane.setBorder(BorderFactory.createEmptyBorder(ROOM, ROOM, ROOM - Look.px(8), ROOM)); // the last paragraph has 8 under it
        return scroll(pane);
    }

    /** A pack's text of one line of Markdown, wrapped to width, without a box. */
    private static JComponent line(String text, int width) {
        JEditorPane pane = pane(Markdown.html(text).replaceAll("</?p>", "")); // paragraphs have space under them
        pane.setBorder(BorderFactory.createEmptyBorder());
        pane.setOpaque(false);
        pane.setSize(width, Short.MAX_VALUE); // wraps the text, which tells its height
        pane.setPreferredSize(new Dimension(width, pane.getPreferredSize().height));
        return pane;
    }

    /** Text in a pack's words. Links open in the browser. */
    private static JEditorPane pane(String html) {
        JEditorPane pane = new JEditorPane();
        pane.setContentType("text/html");
        pane.setEditable(false);
        pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        pane.setFont(Look.font(false));
        pane.setForeground(UIManager.getColor("Label.foreground"));
        pane.setBackground(UIManager.getColor("Panel.background"));
        StyleSheet style = ((HTMLDocument) pane.getDocument()).getStyleSheet();
        style.addRule("body { margin: 0 }");
        style.addRule("a { color: " + Look.link() + " }");
        style.addRule("h2, h3, h4 { margin-top: 0; margin-bottom: " + NEAR + "; font-size: " + pane.getFont().getSize() + "pt }");
        style.addRule("h2 { font-size: " + Look.font(true).getSize() + "pt }");
        style.addRule("p, ul, ol, pre { margin-top: 0; margin-bottom: " + Look.px(8) + " }");
        style.addRule("ul, ol { margin-left: " + Look.px(20) + " }");
        ((DefaultCaret) pane.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE); // stays at the top
        // Swing ignores a rule for lines, but not this.
        pane.setText(html.replace("<hr>", "<hr style='margin-bottom: " + Look.px(8) + "'>"));
        pane.addHyperlinkListener(e -> {
            if (e.getEventType() == HyperlinkEvent.EventType.ACTIVATED && e.getURL() != null) browse(e.getURL().toString());
        });
        return pane;
    }

    /** The space around what is in a box. */
    private static final int ROOM = Look.px(10);

    /** A box with content in it, as high as it needs up to a limit, then it scrolls. */
    private static JComponent scroll(JComponent content) {
        JScrollPane scroll = new JScrollPane(content, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createLineBorder(Look.line()));
        scroll.setViewportBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(Look.px(16));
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
        JLabel changed = text(list, CONTENT_WIDTH), under = text(note, CONTENT_WIDTH);
        return new Window(pack, "An update is available", message == null ? column(GAP, changed, under)
                : column(GAP, markdown(message), changed, under), buttons);
    }

    private static final Pattern CHANGE = Pattern.compile("(?:[a-z]+:(?! ))?([^:]+): (.*)");

    /** A line like "modrinth:sodium: 0.6.12 -> 0.6.13" as html, without the source. */
    static String change(String line) {
        Matcher m = CHANGE.matcher(line);
        return Markdown.escape(m.matches() ? m.group(1) + ": " + m.group(2) : line).replace("-&gt;", "&rarr;");
    }

    /**
     * A bar for the whole pack, and under it a box with one for each file being downloaded. Opens when the first file has
     * to be downloaded, so not at all when everything is in place. It can't be closed: Prism's own button stops the launch.
     */
    static final class ProgressWindow implements Progress {
        private final String pack;
        private final JProgressBar packBar = new JProgressBar(0, 1000);
        private final List<Row> rows = new ArrayList<>();
        private Window window;
        private JFrame frame;
        private boolean failed;
        private int files, done, whole;
        private final Eta eta;
        private java.util.Timer timer; // not Swing's: show waits for the lock, which atOnce holds while it waits for Swing

        ProgressWindow(String pack) {
            this(pack, System::nanoTime);
        }

        ProgressWindow(String pack, LongSupplier nanos) {
            this.pack = pack;
            this.eta = new Eta(nanos);
            rows.add(new Row());
        }

        @Override
        public synchronized void total(int files) {
            this.files = files;
        }

        @Override
        public synchronized void next() {
            done++;
            show();
        }

        @Override
        public synchronized void atOnce(int downloads) {
            if (downloads <= rows.size()) return;
            while (rows.size() < downloads) rows.add(new Row());
            if (frame == null) return;
            onEdt(() -> {
                frame.setContentPane(window());
                frame.pack();
                return frame;
            });
            show();
        }

        @Override
        public synchronized void expect(String name, long length) {
            eta.expect(name, length);
            if (timer != null) return;
            timer = new java.util.Timer(true); // the time left also changes while nothing arrives
            timer.schedule(new TimerTask() {
                @Override
                public void run() {
                    show();
                }
            }, 1000, 1000);
        }

        @Override
        public synchronized Download file(String name) {
            if (frame == null && !failed) open();
            for (Row row : rows) {
                if (row.name != null) continue;
                row.name = name.replaceFirst("^[a-z]+:", "");
                row.key = name;
                row.read = 0;
                row.show(0, -1);
                show();
                return row;
            }
            return Download.NONE;
        }

        @Override
        public synchronized void close() {
            if (timer != null) timer.cancel();
            if (frame != null) SwingUtilities.invokeLater(frame::dispose);
        }

        private void open() {
            try {
                frame = onEdt(() -> {
                    JFrame f = new JFrame("evoker: " + pack);
                    f.setIconImages(icons());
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
            JPanel list = column(GAP, rows.stream().map(Row::panel).toArray(JComponent[]::new));
            JEditorPane text = new JEditorPane();
            text.setEditable(false);
            list.setBackground(text.getBackground()); // like the boxes with a pack's text
            list.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Look.line()),
                    BorderFactory.createEmptyBorder(ROOM, ROOM, ROOM, ROOM)));
            return window = new Window(pack, "Installing", column(GAP, packBar, list));
        }

        /**
         * The whole pack: the files that are there, and the parts of those that are coming; the expected ones
         * together, by their bytes, so that a big one moves the bar more. It never goes back when sizes become known.
         */
        private synchronized void show() {
            if (window == null) return;
            double there = done - eta.done() + eta.files() * eta.part();
            for (Row row : rows) if (row.name != null && !eta.knows(row.key)) there += row.part;
            if (files > 0) whole = Math.max(whole, (int) (1000 * Math.max(0, Math.min(1, there / files))));
            int whole = this.whole;
            String status = (files < 2 ? "Installing" : done + " of " + files + " files done") + eta.text();
            Window w = window;
            SwingUtilities.invokeLater(() -> {
                w.status.setText(status);
                packBar.setValue(whole);
            });
        }

        /** A place for a download; empty when name is null. */
        private final class Row implements Download {
            private final JLabel label = label(" ");
            private final JProgressBar bar = new JProgressBar(0, 1000);
            private String name, key;
            private double part;
            private long shown, read;

            JComponent panel() {
                label.setPreferredSize(new Dimension(CONTENT_WIDTH - 2 * ROOM - 2, label.getPreferredSize().height)); // whatever the text
                bar.setVisible(true);
                JPanel panel = column(NEAR, label, bar);
                panel.setOpaque(false);
                panel.setPreferredSize(panel.getPreferredSize()); // also while the bar is hidden
                bar.setVisible(name != null);
                return panel;
            }

            @Override
            public void bytes(long read, long length) {
                synchronized (ProgressWindow.this) {
                    eta.bytes(key, this.read, read, length);
                    this.read = read;
                    long now = System.nanoTime();
                    if (read != length && now - shown < 50_000_000) return; // 20 times a second is enough
                    shown = now;
                    show(read, length);
                    ProgressWindow.this.show();
                }
            }

            @Override
            public void close() {
                synchronized (ProgressWindow.this) {
                    eta.done(key);
                    name = null;
                    show(0, 0);
                    ProgressWindow.this.show();
                }
            }

            /** read of length bytes, length -1 if unknown. */
            private void show(long read, long length) {
                part = length > 0 ? Math.min(1, (double) read / length) : 0;
                int value = (int) (1000 * part);
                boolean used = name != null;
                String text = name == null ? " " : name + (read == 0 ? "" : " (" + megabytes(read)
                        + (length < 0 ? "" : " of " + megabytes(length)) + " MB)");
                SwingUtilities.invokeLater(() -> {
                    label.setText(text);
                    bar.setVisible(used);
                    bar.setIndeterminate(length < 0);
                    bar.setValue(value);
                });
            }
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
