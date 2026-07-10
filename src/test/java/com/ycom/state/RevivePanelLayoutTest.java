package com.ycom.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RevivePanelLayoutTest {

    private final RevivePanelLayout layout = new RevivePanelLayout(1920, 1080);

    @Test
    void panelIsCenteredOnScreen() {
        assertEquals((1920 - RevivePanelLayout.PANEL_W) / 2.0, layout.panelX(), 1e-9);
        assertEquals((1080 - RevivePanelLayout.PANEL_H) / 2.0, layout.panelY(), 1e-9);
    }

    @Test
    void buttonsAreInsidePanelAndStackedWithGap() {
        RevivePanelLayout.ButtonRect capsule = layout.capsuleButton();
        RevivePanelLayout.ButtonRect coin = layout.coinButton();
        RevivePanelLayout.ButtonRect quit = layout.quitButton();

        for (RevivePanelLayout.ButtonRect r : new RevivePanelLayout.ButtonRect[]{capsule, coin, quit}) {
            assertTrue(r.x() >= layout.panelX());
            assertTrue(r.x() + r.w() <= layout.panelX() + RevivePanelLayout.PANEL_W);
            assertTrue(r.y() >= layout.panelY());
            assertTrue(r.y() + r.h() <= layout.panelY() + RevivePanelLayout.PANEL_H);
        }

        assertEquals(capsule.y() + RevivePanelLayout.BUTTON_H + RevivePanelLayout.BUTTON_GAP, coin.y(), 1e-9);
        assertEquals(coin.y() + RevivePanelLayout.BUTTON_H + RevivePanelLayout.BUTTON_GAP, quit.y(), 1e-9);
    }

    @Test
    void buttonRectContainsItsCenterButNotOutside() {
        RevivePanelLayout.ButtonRect r = layout.capsuleButton();
        assertTrue(r.contains(r.x() + r.w() / 2, r.y() + r.h() / 2));
        assertFalse(r.contains(r.x() - 1, r.y()));
        assertFalse(r.contains(r.x(), r.y() + r.h() + 1));
    }

    @Test
    void capsuleKeyRequiresAvailability() {
        assertEquals(RevivePanelLayout.Choice.CAPSULE,
                RevivePanelLayout.decide(true, true, false, false, false, false, false, false));
        assertEquals(RevivePanelLayout.Choice.NONE,
                RevivePanelLayout.decide(false, true, false, false, false, false, false, false));
    }

    @Test
    void coinKeyFiresRegardlessOfAvailability() {
        assertEquals(RevivePanelLayout.Choice.COIN,
                RevivePanelLayout.decide(false, false, true, false, false, false, false, false));
    }

    @Test
    void keyboardPriorityCapsuleThenCoinThenQuit() {
        assertEquals(RevivePanelLayout.Choice.CAPSULE,
                RevivePanelLayout.decide(true, true, true, true, false, false, false, false));
        assertEquals(RevivePanelLayout.Choice.COIN,
                RevivePanelLayout.decide(true, false, true, true, false, false, false, false));
        assertEquals(RevivePanelLayout.Choice.QUIT,
                RevivePanelLayout.decide(true, false, false, true, false, false, false, false));
    }

    @Test
    void clickResolvesTopToBottom() {
        assertEquals(RevivePanelLayout.Choice.CAPSULE,
                RevivePanelLayout.decide(true, false, false, false, true, true, true, true));
        assertEquals(RevivePanelLayout.Choice.COIN,
                RevivePanelLayout.decide(true, false, false, false, true, false, true, true));
        assertEquals(RevivePanelLayout.Choice.QUIT,
                RevivePanelLayout.decide(true, false, false, false, true, false, false, true));
    }

    @Test
    void noInputYieldsNone() {
        assertEquals(RevivePanelLayout.Choice.NONE,
                RevivePanelLayout.decide(true, false, false, false, false, false, false, false));
        assertEquals(RevivePanelLayout.Choice.NONE,
                RevivePanelLayout.decide(true, false, false, false, true, false, false, false));
    }
}
