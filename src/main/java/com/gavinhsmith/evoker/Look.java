package com.gavinhsmith.evoker;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Locale;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JScrollBar;
import javax.swing.Timer;
import javax.swing.border.Border;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.text.StyleContext;

/** What evoker's windows are drawn with: the logo's colors, black outlines and hard shadows, the same on every OS. */
final class Look {
    static final Color BACK = new Color(0x1C1826), CARD = new Color(0x2A2438), RAISED = new Color(0x413859),
            TEXT = new Color(0xFFF4D6), MUTED = new Color(0xB9AFC9), LINE = new Color(0x111111),
            GREEN = new Color(0x9BF05B), PURPLE = new Color(0xB28DFF), CYAN = new Color(0x4DD9E8), ORANGE = new Color(0xFF7A5C);

    /** Width of outlines, and how far shadows reach. */
    private static final int STROKE = 2, SHADOW = 3;

    private static final String FAMILY = family();

    private Look() {}

    private static String family() {
        for (String name : new String[] {"Segoe UI", "Helvetica Neue", "Noto Sans", "Cantarell", "DejaVu Sans"}) {
            if (new Font(name, Font.PLAIN, 12).getFamily(Locale.ROOT).equals(name)) return name;
        }
        return Font.DIALOG;
    }

    /** From StyleContext, as those fonts borrow the characters they lack from others. */
    static Font font(int style, int size) {
        return StyleContext.getDefaultStyleContext().getFont(FAMILY, style, size);
    }

    static JLabel label(String text, int style, int size, Color color) {
        JLabel label = new JLabel(text);
        label.putClientProperty("html.disable", !text.startsWith("<html>")); // a pack's name isn't markup
        label.setFont(font(style, size));
        label.setForeground(color);
        return label;
    }

    /** A dark box with an outline, with room around what is in it. */
    static Border card(int room) {
        return BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE, STROKE),
                BorderFactory.createEmptyBorder(room, room, room, room));
    }

    private static Graphics2D smooth(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        return g2;
    }

    /** An outlined box of w x h, its outline inside. */
    private static void box(Graphics g, int x, int y, int w, int h, Color outline, Color fill) {
        g.setColor(outline);
        g.fillRect(x, y, w, h);
        g.setColor(fill);
        g.fillRect(x + STROKE, y + STROKE, w - 2 * STROKE, h - 2 * STROKE);
    }

    /** Pressed, it moves onto its shadow. The main one is green. */
    static final class Button extends JButton {
        private final Color fill, text;
        /** Space on both sides of the text together; less when a row of buttons would not fit. */
        int padding = 32;

        Button(String label, boolean main) {
            super(label);
            fill = main ? GREEN : RAISED;
            text = main ? LINE : TEXT;
            setFont(font(Font.BOLD, 13));
            setBorder(BorderFactory.createEmptyBorder());
            setContentAreaFilled(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics metrics = getFontMetrics(getFont());
            return new Dimension(metrics.stringWidth(getText()) + padding + SHADOW, metrics.getHeight() + 16 + SHADOW);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            int w = getWidth() - SHADOW, h = getHeight() - SHADOW;
            int moved = getModel().isArmed() && getModel().isPressed() ? SHADOW : 0;
            g2.setColor(LINE);
            g2.fillRect(SHADOW, SHADOW, w, h);
            box(g2, moved, moved, w, h, isFocusOwner() ? TEXT : LINE, getModel().isRollover() ? fill.brighter() : fill);
            FontMetrics metrics = g2.getFontMetrics(getFont());
            g2.setFont(getFont());
            g2.setColor(text);
            g2.drawString(getText(), moved + (w - metrics.stringWidth(getText())) / 2,
                    moved + (h - metrics.getHeight()) / 2 + metrics.getAscent());
            g2.dispose();
        }
    }

    static JCheckBox checkBox(String title, boolean selected) {
        JCheckBox box = new JCheckBox(title, selected);
        box.putClientProperty("html.disable", true);
        box.setFont(font(Font.BOLD, 14));
        box.setForeground(TEXT);
        box.setOpaque(false);
        box.setFocusPainted(false);
        box.setBorder(BorderFactory.createEmptyBorder());
        box.setIconTextGap(CHECK_GAP);
        box.setIcon(new Check());
        box.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return box;
    }

    /** The checkbox itself, and how far it is from its title. */
    static final int CHECK = 20, CHECK_GAP = 10;

    private static final class Check implements Icon {
        @Override
        public int getIconWidth() {
            return CHECK;
        }

        @Override
        public int getIconHeight() {
            return CHECK;
        }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            boolean selected = ((JCheckBox) c).isSelected();
            Graphics2D g2 = smooth(g);
            box(g2, x, y, CHECK, CHECK, c.isFocusOwner() ? TEXT : LINE, selected ? GREEN : RAISED);
            if (selected) {
                g2.setColor(LINE);
                g2.setStroke(new BasicStroke(3));
                g2.drawPolyline(new int[] {x + 5, x + 9, x + 15}, new int[] {y + 10, y + 14, y + 6}, 3);
            }
            g2.dispose();
        }
    }

    /** The pack's icon, or without one the first letter of its name. */
    static final class Badge extends JComponent {
        private static final int SIZE = 48;

        private final BufferedImage icon;
        private final String letter;

        Badge(String pack, BufferedImage icon) {
            this.icon = icon;
            letter = pack.isEmpty() ? "?" : new String(Character.toChars(pack.codePointAt(0))).toUpperCase(Locale.ROOT);
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(SIZE + SHADOW, SIZE + SHADOW);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = smooth(g);
            g2.setColor(LINE);
            g2.fillRect(SHADOW, SHADOW, SIZE, SIZE);
            box(g2, 0, 0, SIZE, SIZE, LINE, icon == null ? PURPLE : CARD);
            int inside = SIZE - 2 * STROKE;
            if (icon != null) {
                g2.drawImage(icon, STROKE, STROKE, inside, inside, null);
            } else {
                g2.setFont(font(Font.BOLD, 26));
                g2.setColor(LINE);
                FontMetrics metrics = g2.getFontMetrics();
                g2.drawString(letter, (SIZE - metrics.stringWidth(letter)) / 2, (SIZE - metrics.getHeight()) / 2 + metrics.getAscent());
            }
            g2.dispose();
        }
    }

    /** A progress bar; a part below 0 means it isn't known, and something moves instead. */
    static final class Bar extends JComponent {
        private final Color color;
        private double part;
        private int moved;
        private final Timer timer = new Timer(40, e -> {
            moved += 6;
            repaint();
        });

        Bar(Color color) {
            this.color = color;
        }

        void set(double part) {
            this.part = part;
            if (part < 0) timer.start();
            else timer.stop();
            repaint();
        }

        @Override
        public void removeNotify() {
            timer.stop();
            super.removeNotify();
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(0, 16);
        }

        @Override
        protected void paintComponent(Graphics g) {
            box(g, 0, 0, getWidth(), getHeight(), LINE, CARD);
            int inside = getWidth() - 2 * STROKE, height = getHeight() - 2 * STROKE;
            g.setColor(color);
            if (part >= 0) {
                g.fillRect(STROKE, STROKE, (int) (inside * Math.min(1, part)), height);
            } else {
                int block = inside / 4, at = moved % (inside + block) - block;
                g.fillRect(STROKE + Math.max(0, at), STROKE, Math.min(inside, at + block) - Math.max(0, at), height);
            }
        }
    }

    /** A thin bar without arrows. */
    static void style(JScrollBar bar) {
        bar.setUI(new BasicScrollBarUI() {
            @Override
            protected JButton createDecreaseButton(int orientation) {
                return none();
            }

            @Override
            protected JButton createIncreaseButton(int orientation) {
                return none();
            }

            private JButton none() {
                JButton button = new JButton();
                button.setPreferredSize(new Dimension(0, 0));
                return button;
            }

            @Override
            protected void paintTrack(Graphics g, JComponent c, java.awt.Rectangle at) {
                g.setColor(CARD);
                g.fillRect(at.x, at.y, at.width, at.height);
            }

            @Override
            protected void paintThumb(Graphics g, JComponent c, java.awt.Rectangle at) {
                g.setColor(isDragging ? PURPLE : RAISED);
                g.fillRect(at.x + 2, at.y + 2, at.width - 4, at.height - 4);
            }
        });
        bar.setPreferredSize(new Dimension(12, 0));
        bar.setUnitIncrement(16);
        bar.setBorder(BorderFactory.createEmptyBorder());
    }
}
