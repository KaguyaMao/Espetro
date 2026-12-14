package org.espetro.client.gui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResupplyRadialControllerTest {

    @Test
    void pageCountRoundsUpAndNeverZero() {
        assertEquals(1, ResupplyRadialController.pageCount(0, 5));
        assertEquals(1, ResupplyRadialController.pageCount(5, 5));
        assertEquals(2, ResupplyRadialController.pageCount(6, 5));
        assertEquals(3, ResupplyRadialController.pageCount(11, 5));
    }

    @Test
    void singlePageContainsAllEntriesAndBackWithoutPagingControls() {
        List<String> ids = ResupplyRadialController.pageSlotIds(8, 0, 40);
        assertEquals("espetro.resupply.entry.0", ids.get(0));
        assertEquals("espetro.resupply.entry.7", ids.get(7));
        assertTrue(ids.contains("espetro.resupply.back"));
        assertFalse(ids.contains("espetro.resupply.next"));
        assertFalse(ids.contains("espetro.resupply.previous"));
    }

    @Test
    void overflowPageSplitsWithPreviousAndNextNavigation() {
        List<String> firstPage = ResupplyRadialController.pageSlotIds(520, 0, 40);
        assertTrue(firstPage.contains("espetro.resupply.entry.0"));
        assertTrue(firstPage.contains("espetro.resupply.entry.511"));
        assertTrue(firstPage.contains("espetro.resupply.next"));
        assertFalse(firstPage.contains("espetro.resupply.previous"));

        List<String> secondPage = ResupplyRadialController.pageSlotIds(520, 1, 40);
        assertTrue(secondPage.contains("espetro.resupply.entry.512"));
        assertTrue(secondPage.contains("espetro.resupply.entry.519"));
        assertTrue(secondPage.contains("espetro.resupply.previous"));
        assertFalse(secondPage.contains("espetro.resupply.next"));
    }
}
