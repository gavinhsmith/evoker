package com.gavinhsmith.evoker;

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;
import java.awt.Toolkit;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JCheckBox;
import javax.swing.UIManager;
import javax.swing.UnsupportedLookAndFeelException;
import javax.swing.plaf.basic.BasicCheckBoxUI;
import javax.swing.plaf.basic.BasicGraphicsUtils;
import javax.swing.plaf.metal.MetalLookAndFeel;

/** The style of evoker's windows: the desktop's own, or Java's where Java doesn't know it (Java 8 on most of Linux). */
final class Look {
    /** How much larger the desktop shows everything than an ordinary screen, as far as Java leaves that to us. */
    private static final double DESKTOP = desktop();

    /** The same, or what the evoker.scale system property says. */
    private static final double SCALE = scale();

    static {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (ReflectiveOperationException | UnsupportedLookAndFeelException e) {
            // it stays Java's own
        }
    }

    private Look() {}

    /** The font of the desktop's message boxes; the title of a window is a little larger, and bold. */
    static Font font(boolean title) {
        Font font = UIManager.getFont("OptionPane.font");
        if (font == null) font = UIManager.getFont("Label.font");
        // The desktop's font comes in the size for its scale; Java's own doesn't.
        double scale = UIManager.getLookAndFeel() instanceof MetalLookAndFeel ? SCALE : SCALE / DESKTOP;
        return font.deriveFont(title ? Font.BOLD : Font.PLAIN, (float) (font.getSize2D() * scale * (title ? 1.25 : 1)));
    }

    /** A color of text on the windows' background that says "link". */
    static String link() {
        Color back = UIManager.getColor("Panel.background");
        return back.getRed() + back.getGreen() + back.getBlue() < 3 * 128 ? "#7ab8ff" : "#0a58ca";
    }

    /** The color of a box's outline: the text's, but faint. */
    static Color line() {
        Color back = UIManager.getColor("Panel.background"), text = UIManager.getColor("Label.foreground");
        return new Color((3 * back.getRed() + text.getRed()) / 4, (3 * back.getGreen() + text.getGreen()) / 4,
                (3 * back.getBlue() + text.getBlue()) / 4);
    }

    /** The width of a checkbox without its title. */
    static final int CHECK = px(16);

    /** Makes the box itself as large as its text wants it. GTK's style only leaves room for its own size, so not with that. */
    static void resize(JCheckBox box) {
        box.setUI(new BasicCheckBoxUI() {
            @Override
            protected void paintFocus(Graphics g, Rectangle text, Dimension size) {
                g.setColor(line());
                BasicGraphicsUtils.drawDashedRect(g, text.x - px(2), text.y, text.width + px(4), text.height);
            }
        });
        box.setForeground(UIManager.getColor("Label.foreground"));
        box.setOpaque(false);
        box.setBorder(BorderFactory.createEmptyBorder());
        box.setIcon(new Check());
    }

    /** The usual checkbox, larger: many styles only draw it for an ordinary screen. */
    private static final class Check implements Icon {
        private final JCheckBox usual = new JCheckBox();
        private final double larger;

        Check() {
            usual.setBorder(BorderFactory.createEmptyBorder());
            usual.setOpaque(false);
            Dimension size = usual.getPreferredSize();
            usual.setSize(size);
            larger = (double) CHECK / Math.max(1, Math.max(size.width, size.height));
        }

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
            usual.setSelected(((JCheckBox) c).isSelected());
            Graphics2D g2 = (Graphics2D) g.create();
            g2.translate(x, y);
            g2.scale(larger, larger);
            usual.paint(g2);
            g2.dispose();
        }
    }

    /** A length on an ordinary screen, on this one. */
    static int px(int length) {
        return (int) Math.round(length * SCALE);
    }

    private static double scale() {
        String own = System.getProperty("evoker.scale", "");
        return own.matches("0\\.[5-9]\\d*|[1-4](\\.\\d+)?") ? Double.parseDouble(own) : DESKTOP;
    }

    private static double desktop() {
        if (GraphicsEnvironment.isHeadless()) return 1;
        Toolkit toolkit = Toolkit.getDefaultToolkit();
        double java = GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration()
                .getDefaultTransform().getScaleX();
        return scale(System.getProperty("os.name"), System.getProperty("java.version"),
                toolkit.getDesktopProperty("gnome.Xft/DPI"), toolkit.getScreenResolution(), java);
    }

    /**
     * What is left to scale after Java did its part (java). Java 8 does nothing, and on Linux newer ones only know
     * GDK_SCALE, while desktops tell X11 programs their scale as the DPI of text (xft: 1024ths of it, or null).
     */
    static double scale(String os, String javaVersion, Object xft, int resolution, double java) {
        double dpi = 96;
        if (os.startsWith("Windows")) {
            if (javaVersion.startsWith("1.")) dpi = resolution;
        } else if (!os.startsWith("Mac") && xft instanceof Integer) {
            dpi = (Integer) xft / 1024.0;
        }
        return Math.max(1, Math.min(4, dpi / 96 / java));
    }
}
