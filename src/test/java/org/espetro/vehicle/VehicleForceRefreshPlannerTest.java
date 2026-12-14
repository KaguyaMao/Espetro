package org.espetro.vehicle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VehicleForceRefreshPlannerTest {

    @Test
    void autoSlotPicksFirstNotFullSlot() {
        VehicleForceRefreshPlanner.Plan plan = VehicleForceRefreshPlanner.plan(
            2, 1, 4, 1, new int[]{1, 0}, 0);

        assertTrue(plan.valid());
        assertNull(plan.error());
        assertEquals(1, plan.slotIndex());
        assertFalse(plan.extra());
    }

    @Test
    void autoSlotFallsBackToFirstSlotAndMarksExtraWhenAllFull() {
        VehicleForceRefreshPlanner.Plan plan = VehicleForceRefreshPlanner.plan(
            2, 1, 4, 2, new int[]{1, 1}, 0);

        assertTrue(plan.valid());
        assertEquals(0, plan.slotIndex());
        assertTrue(plan.extra());
    }

    @Test
    void autoSlotMarksExtraWhenTotalReachesMaxEvenWithFreeSlot() {
        VehicleForceRefreshPlanner.Plan plan = VehicleForceRefreshPlanner.plan(
            3, 2, 2, 2, new int[]{2, 0, 0}, 0);

        assertTrue(plan.valid());
        assertEquals(1, plan.slotIndex());
        assertTrue(plan.extra());
    }

    @Test
    void requestedSlotRespectsSlotAndTypeLimits() {
        VehicleForceRefreshPlanner.Plan freeSlot = VehicleForceRefreshPlanner.plan(
            2, 1, 4, 1, new int[]{1, 0}, 2);
        assertTrue(freeSlot.valid());
        assertEquals(1, freeSlot.slotIndex());
        assertFalse(freeSlot.extra());

        VehicleForceRefreshPlanner.Plan fullSlot = VehicleForceRefreshPlanner.plan(
            2, 1, 4, 1, new int[]{1, 0}, 1);
        assertTrue(fullSlot.valid());
        assertEquals(0, fullSlot.slotIndex());
        assertTrue(fullSlot.extra());
    }

    @Test
    void requestedSlotOutOfRangeIsInvalid() {
        VehicleForceRefreshPlanner.Plan plan = VehicleForceRefreshPlanner.plan(
            2, 1, 4, 0, new int[]{0, 0}, 3);

        assertFalse(plan.valid());
        assertNotNull(plan.error());
        assertTrue(plan.error().contains("2"));
    }

    @Test
    void negativeRequestedSlotIsInvalid() {
        VehicleForceRefreshPlanner.Plan plan = VehicleForceRefreshPlanner.plan(
            1, 1, 1, 0, new int[]{0}, -1);

        assertFalse(plan.valid());
        assertNotNull(plan.error());
    }

    @Test
    void missingSlotDataIsTreatedAsEmpty() {
        VehicleForceRefreshPlanner.Plan plan = VehicleForceRefreshPlanner.plan(
            0, 0, 0, 0, new int[0], 1);

        assertTrue(plan.valid());
        assertEquals(0, plan.slotIndex());
        assertFalse(plan.extra());
    }
}
