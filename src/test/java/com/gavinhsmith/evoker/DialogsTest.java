package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class DialogsTest {
    private static JOptionPane countdown(int tick, CountDownLatch pressed) throws Exception {
        JOptionPane[] pane = new JOptionPane[1];
        SwingUtilities.invokeAndWait(() -> {
            pane[0] = Dialogs.countdown("x", tick, "Launch", "Quit");
            pane[0].addPropertyChangeListener(JOptionPane.VALUE_PROPERTY, e -> pressed.countDown());
        });
        return pane[0];
    }

    @Test
    void launchesByItselfAfterTheCountdown() throws Exception {
        CountDownLatch pressed = new CountDownLatch(1);
        long start = System.nanoTime();
        JOptionPane pane = countdown(50, pressed);
        assertTrue(pressed.await(10, TimeUnit.SECONDS));
        assertTrue(System.nanoTime() - start >= 140_000_000, "three ticks");
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(0, Dialogs.pressed(pane));
            assertEquals("Launch (1s)", ((JButton) pane.getOptions()[0]).getText());
        });
    }

    @Test
    void aPressedButtonStopsTheCountdown() throws Exception {
        CountDownLatch pressed = new CountDownLatch(2);
        JOptionPane pane = countdown(100, pressed);
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("Launch (3s)", ((JButton) pane.getOptions()[0]).getText());
            assertEquals(-1, Dialogs.pressed(pane));
            ((JButton) pane.getOptions()[1]).doClick(0);
        });
        assertEquals(false, pressed.await(600, TimeUnit.MILLISECONDS), "only the click");
        assertEquals(1, Dialogs.pressed(pane));
    }
}
