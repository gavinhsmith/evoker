package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import java.awt.GraphicsEnvironment;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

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
                    JLabel description = new JLabel("<html><div style='width:320px'>" + html(c.description()) + "</div></html>");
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

    /** Changes shown when a pack has an update; more than this are counted. */
    private static final int SHOWN = 15;

    /**
     * The pack's changes, a note under them, and a button per entry of buttons (the first is the default); returns
     * the index of the button pressed, or -1 if the window was closed.
     */
    static int update(String pack, List<String> changes, String note, String... buttons) {
        return onEdt(() -> {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            panel.add(new JLabel(pack + " has an update:"));
            StringBuilder list = new StringBuilder("<html><div style='width:320px'>");
            changes.stream().limit(SHOWN).forEach(c -> list.append("&bull; ").append(html(c)).append("<br>"));
            if (changes.size() > SHOWN) list.append("and ").append(changes.size() - SHOWN).append(" more");
            panel.add(Box.createVerticalStrut(10));
            JLabel label = new JLabel(list.append("</div></html>").toString());
            label.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 0));
            panel.add(label);
            panel.add(Box.createVerticalStrut(10));
            panel.add(new JLabel(note));
            JOptionPane pane = new JOptionPane(panel, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION, null, buttons, buttons[0]);
            show(pane, "evoker: " + pack);
            return listOf(buttons).indexOf(pane.getValue());
        });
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

    private static String html(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
