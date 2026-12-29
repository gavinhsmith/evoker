package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DialogsTest {
    private static Dialogs.Window countdown(int tick, CountDownLatch closed) throws Exception {
        Dialogs.Window[] window = new Dialogs.Window[1];
        SwingUtilities.invokeAndWait(() -> {
            window[0] = Dialogs.upToDateWindow("My Pack", "Launch", "Quit");
            window[0].close = closed::countDown;
            window[0].countdown(tick);
        });
        return window[0];
    }

    @Test
    void launchesByItselfAfterTheCountdown() throws Exception {
        CountDownLatch closed = new CountDownLatch(1);
        long start = System.nanoTime();
        Dialogs.Window window = countdown(50, closed);
        assertTrue(closed.await(10, TimeUnit.SECONDS));
        assertTrue(System.nanoTime() - start >= 140_000_000, "three ticks");
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(0, window.pressed());
            assertEquals("Launch (1s)", window.buttons.get(0).getText());
        });
    }

    @Test
    void aPressedButtonStopsTheCountdown() throws Exception {
        CountDownLatch closed = new CountDownLatch(2);
        Dialogs.Window window = countdown(100, closed);
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("Launch (3s)", window.buttons.get(0).getText());
            assertEquals(-1, window.pressed());
            window.buttons.get(1).doClick(0);
        });
        assertFalse(closed.await(600, TimeUnit.MILLISECONDS), "only the click");
        assertEquals(1, window.pressed());
    }

    private static Manifest pack(String name, String author, String description) {
        return new Manifest(name, "both", new Manifest.Game("1.21.4", "fabric", null), null).withAbout(author, description);
    }

    @Test
    void theFirstLaunchSaysWhoMadeThePackAndWhatItIs() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String texts = texts(Dialogs.welcomeWindow(pack("P", "Gavin <G>", "Cozy & **small**"), "# Rules"));
            assertTrue(texts.contains("by Gavin <G>\n"), texts);
            assertTrue(texts.matches("(?s).*Cozy &amp; <b>small</b>.*Rules.*evoker will now.*"), "the pack's words, then evoker's: " + texts);
            assertFalse(texts.contains("---"), "the box divides them: " + texts);
            texts = texts(Dialogs.welcomeWindow(pack("P", null, "Cozy"), null));
            assertTrue(texts.matches("(?s).*Cozy.*---.*evoker will now.*"), texts);
            texts = texts(Dialogs.welcomeWindow(pack("P", null, null), null));
            assertTrue(texts.contains("Ready to install") && !texts.contains("<body") && !texts.contains("---"), "only evoker's words: " + texts);
        });
    }

    @Test
    void everyWindowIsAsWide() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String longName = String.join(" ", Collections.nCopies(30, "Pack"));
            int width = Dialogs.messageWindow("P", "short").getPreferredSize().width;
            for (Dialogs.Window window : listOf(Dialogs.upToDateWindow("P", "Launch", "Quit"),
                    Dialogs.updateEvokerWindow(longName, "0.10.0", "0.11.0"),
                    Dialogs.welcomeWindow(pack(longName, longName, longName), "# Hi\n\n" + longName),
                    Dialogs.updateWindow("P", "hello", Collections.nCopies(20, "modrinth:a: added 1"), "note",
                            "Update", "Optional resources", "Play current", "Exit"),
                    new Dialogs.ProgressWindow(longName).window(),
                    downloading(),
                    Dialogs.chooseWindow("P", listOf(new Dialogs.Choice("a", longName, longName, true)),
                            listOf(Dialogs.checkBox(longName, true))))) {
                assertEquals(width, window.getPreferredSize().width);
            }
        });
    }

    @Test
    void everyWindowSaysWhichEvokerThisIs() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            try {
                int width = Dialogs.messageWindow("P", "short").getPreferredSize().width;
                Dialogs.version = "0.12.0-beta.14";
                Dialogs.Window window = Dialogs.messageWindow("P", "short");
                assertEquals(width, window.getPreferredSize().width);
                assertTrue(texts(window).contains("Managed by "), texts(window));
                assertTrue(texts(window).contains(" v0.12.0-beta.14 "), texts(window));
                Dialogs.version = "0.12.0-beta.14000000000000000";
                assertEquals(width, Dialogs.messageWindow("P", "short").getPreferredSize().width, "smaller text");
            } finally {
                Dialogs.version = Main.VERSION;
            }
        });
    }

    private static javax.swing.Icon icon(Dialogs.Window window) {
        return ((javax.swing.JLabel) ((java.awt.Container) window.getComponent(0)).getComponent(1)).getIcon();
    }

    @Test
    void thePacksIconIsAsHighInEveryWindow(@TempDir Path prism) throws Exception {
        Path dir = Files.createDirectories(prism.resolve("instances/P"));
        Files.createDirectories(prism.resolve("icons"));
        Compat.writeString(dir.resolve("instance.cfg"), "name=P\niconKey=evoker-P\n");
        ImageIO.write(new BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB), "png", prism.resolve("icons/evoker-P.png").toFile());
        SwingUtilities.invokeAndWait(() -> {
            String instance = Dialogs.instance;
            try {
                Dialogs.instance = null;
                java.awt.Dimension without = Dialogs.messageWindow("P", "short").getPreferredSize();
                Dialogs.instance = dir.toString();
                Dialogs.Window window = Dialogs.messageWindow("P", "short");
                assertEquals(without.width, window.getPreferredSize().width);
                javax.swing.Icon icon = icon(window);
                assertEquals(icon.getIconWidth() / 2, icon.getIconHeight(), "not stretched");
                assertTrue(((java.awt.Container) window.getComponent(0)).getComponent(0).getPreferredSize().height < icon.getIconWidth(),
                        "less text stays at the top");
                for (int words : new int[] {1, 3, 500}) {
                    window = Dialogs.welcomeWindow(pack("P", "G", String.join(" ", Collections.nCopies(words, "Cozy"))), null);
                    assertEquals(without.width, window.getPreferredSize().width);
                    assertEquals(icon.getIconWidth(), icon(window).getIconWidth(), "whatever the description");
                    int text = ((java.awt.Container) window.getComponent(0)).getComponent(0).getPreferredSize().height;
                    if (words == 500) assertTrue(text > icon.getIconWidth());
                    else assertEquals(icon.getIconWidth(), text, 2, "the name, author and one line of description");
                }
                Files.write(prism.resolve("icons/evoker-P.png"), new byte[] {1, 2, 3});
                assertEquals(without, Dialogs.messageWindow("P", "short").getPreferredSize(), "not an image");
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            } finally {
                Dialogs.instance = instance;
            }
        });
    }

    @Test
    void theProgressWindowShowsTheTimeLeftAndABarThatFollowsTheBytes() throws Exception {
        long[] now = {0};
        Dialogs.ProgressWindow[] progress = {null};
        Dialogs.Window[] window = {null};
        SwingUtilities.invokeAndWait(() -> {
            progress[0] = new Dialogs.ProgressWindow("P", () -> now[0]);
            window[0] = progress[0].window();
        });
        java.lang.reflect.Field failed = Dialogs.ProgressWindow.class.getDeclaredField("failed");
        failed.setAccessible(true);
        failed.set(progress[0], true); // opens nothing
        progress[0].total(2);
        progress[0].expect("modrinth:big", 1_000_000_000);
        progress[0].expect("modrinth:small", 1_000_000);
        Progress.Download big = progress[0].file("modrinth:big");
        for (int i = 1; i <= 5; i++) {
            now[0] += 1_000_000_000L;
            big.bytes(i * 5_000_000L, 1_000_000_000);
        }
        progress[0].next(); // whatever: shows it all again
        SwingUtilities.invokeAndWait(() -> { });
        String texts = texts(window[0]);
        progress[0].close();
        assertTrue(texts.contains("1 of 2 files done, about 4 minutes left"), texts);
    }

    /** The window for six downloads at once. */
    private static Dialogs.Window downloading() {
        Dialogs.ProgressWindow progress = new Dialogs.ProgressWindow("P");
        progress.total(40);
        progress.atOnce(6);
        return progress.window();
    }

    private static String texts(java.awt.Container in) {
        StringBuilder texts = new StringBuilder();
        for (java.awt.Component c : in.getComponents()) {
            if (c instanceof javax.swing.JLabel) texts.append(((javax.swing.JLabel) c).getText()).append('\n');
            if (c instanceof javax.swing.JSeparator) texts.append("---\n");
            if (c instanceof javax.swing.JEditorPane) texts.append(((javax.swing.JEditorPane) c).getText()).append('\n');
            if (c instanceof java.awt.Container) texts.append(texts((java.awt.Container) c));
        }
        return texts.toString();
    }

    @Test
    void windowsAreScaledByWhatJavaLeavesOut() {
        assertEquals(2, Look.scale("Linux", "21.0.13", 192 * 1024, 96, 1), "Java doesn't know the desktop's scale");
        assertEquals(2, Look.scale("Linux", "1.8.0_514", 192 * 1024, 96, 1));
        assertEquals(1, Look.scale("Linux", "21.0.13", 192 * 1024, 96, 2), "it does with GDK_SCALE");
        assertEquals(1.25, Look.scale("Linux", "21.0.13", 120 * 1024, 96, 1));
        assertEquals(1, Look.scale("Linux", "21.0.13", null, 96, 1), "no desktop settings");
        assertEquals(1, Look.scale("Linux", "21.0.13", -1, 96, 1));
        assertEquals(1.5, Look.scale("Windows 11", "1.8.0_514", null, 144, 1));
        assertEquals(1, Look.scale("Windows 11", "21.0.13", null, 144, 1.5), "newer ones scale by themselves");
        assertEquals(1, Look.scale("Mac OS X", "21.0.13", null, 144, 2));
    }

    @Test
    void changesAreShownByName() {
        assertEquals("sodium: 0.6.12 &rarr; 0.6.13", Dialogs.change("modrinth:sodium: 0.6.12 -> 0.6.13"));
        assertEquals("lithium: added 1.0", Dialogs.change("modrinth:lithium: added 1.0"));
        assertEquals("loader: fabric &rarr; quilt", Dialogs.change("loader: fabric -> quilt"));
        assertEquals("config files changed", Dialogs.change("config files changed"));
        assertEquals("&lt;b&gt;: &lt;i&gt;", Dialogs.change("url:<b>: <i>"));
    }

    private static java.util.List<javax.swing.JLabel> labels(java.awt.Container in) {
        java.util.List<javax.swing.JLabel> labels = new java.util.ArrayList<>();
        for (java.awt.Component c : in.getComponents()) {
            if (c instanceof javax.swing.JLabel) labels.add((javax.swing.JLabel) c);
            if (c instanceof java.awt.Container) labels.addAll(labels((java.awt.Container) c));
        }
        return labels;
    }

    @Test
    void aPackNameIsNeverHtml() {
        String name = "<html><img src='http://example.com/track.png'>Free <b>diamonds</b>";
        Dialogs.Window window = Dialogs.updateWindow(name, null, listOf("added modrinth:<b>x</b>"), "<i>note</i>", "Update");
        java.util.List<javax.swing.JLabel> labels = labels(window);

        javax.swing.JLabel shown = labels.stream().filter(l -> l.getText().equals(name)).findFirst().orElse(null);
        assertTrue(shown != null, "the name, as it is: " + texts(window));
        assertEquals(Boolean.TRUE, shown.getClientProperty("html.disable"));
        assertTrue(texts(window).contains("modrinth:&lt;b&gt;x&lt;/b&gt;"),
                "a change is escaped, inside evoker's own markup: " + texts(window));
    }

    @Test
    void windowsHaveEvokersIcon() {
        java.util.List<java.awt.Image> icons = Dialogs.icons();
        assertEquals(7, icons.size(), "16 to 256 pixels, from src/main/resources/com/gavinhsmith/evoker/icon-*.png");
        int[] sizes = {16, 24, 32, 48, 64, 128, 256};
        for (int i = 0; i < sizes.length; i++) {
            java.awt.image.BufferedImage icon = (java.awt.image.BufferedImage) icons.get(i);
            assertEquals(sizes[i], icon.getWidth());
            assertEquals(sizes[i], icon.getHeight());
        }
    }
}
