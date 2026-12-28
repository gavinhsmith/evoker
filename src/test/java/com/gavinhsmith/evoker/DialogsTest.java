package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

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

    @Test
    void everyWindowIsAsWide() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            String longName = String.join(" ", Collections.nCopies(30, "Pack"));
            int width = Dialogs.messageWindow("P", "short").getPreferredSize().width;
            for (Dialogs.Window window : listOf(Dialogs.upToDateWindow("P", "Launch", "Quit"),
                    Dialogs.updateEvokerWindow(longName, "0.10.0", "0.11.0"),
                    Dialogs.welcomeWindow(longName, "# Hi\n\n" + longName),
                    Dialogs.updateWindow("P", "hello", Collections.nCopies(20, "modrinth:a: added 1"), "note",
                            "Update", "Optional resources", "Play current", "Exit"),
                    new Dialogs.ProgressWindow(longName).window(),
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
                Dialogs.version = "0.12.0";
                Dialogs.Window release = Dialogs.messageWindow("P", "short");
                assertTrue(texts(release).contains("Managed by ") && texts(release).contains(" v0.12.0\n"), texts(release));
                Dialogs.version = "0.12.0-beta.14";
                Dialogs.Window beta = Dialogs.messageWindow("P", "short");
                assertEquals(release.getPreferredSize().width, beta.getPreferredSize().width);
                assertTrue(texts(beta).contains(" v0.12.0-beta.14, a beta: it may have bugs"), texts(beta));
                assertFalse(texts(release).contains("beta"), texts(release));
            } finally {
                Dialogs.version = Main.VERSION;
            }
        });
    }

    private static String texts(java.awt.Container in) {
        StringBuilder texts = new StringBuilder();
        for (java.awt.Component c : in.getComponents()) {
            if (c instanceof javax.swing.JLabel) texts.append(((javax.swing.JLabel) c).getText()).append('\n');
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
}
