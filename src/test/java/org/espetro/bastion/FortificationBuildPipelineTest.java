package org.espetro.bastion;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FortificationBuildPipelineTest {

    @Test
    void autoAdvanceReachesExactRequiredInConfiguredSecondsWithoutRoundingLoss() {
        FortificationBuildPipeline pipeline = new FortificationBuildPipeline();
        UUID id = UUID.randomUUID();
        int required = 100;
        int seconds = 7; // 140 ticks -> 14 steps of 10 ticks, 100 / 14 不能整除
        int total = 0;
        int steps = (seconds * 20) / FortificationBuildPipeline.AUTO_ADVANCE_INTERVAL_TICKS;
        for (int i = 0; i < steps; i++) {
            total += pipeline.nextAutoAdvance(id, required, seconds,
                FortificationBuildPipeline.AUTO_ADVANCE_INTERVAL_TICKS);
        }
        assertEquals(required, total, "Bresenham 整数累加应在精确秒数内刚好推满进度");
    }

    @Test
    void zeroAutoBuildSecondsNeverAdvancesAutomatically() {
        FortificationBuildPipeline pipeline = new FortificationBuildPipeline();
        UUID id = UUID.randomUUID();
        assertEquals(0, pipeline.nextAutoAdvance(id, 100, 0, 10));
        assertEquals(0, pipeline.nextAutoAdvance(id, 100, -5, 10));
    }

    @Test
    void materializeSpreadsLargeStructureAcrossMultipleTicksRespectingBudget() {
        FortificationBuildPipeline pipeline = new FortificationBuildPipeline(128);
        UUID id = UUID.randomUUID();
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            slots.add(i);
        }
        List<Integer> placed = new ArrayList<>();
        AtomicBoolean started = new AtomicBoolean();
        AtomicBoolean completed = new AtomicBoolean();
        AtomicBoolean failed = new AtomicBoolean();

        assertTrue(pipeline.enqueueMaterialize(id, slots, new FortificationBuildPipeline.MaterializeCallbacks<>() {
            @Override
            public boolean onStart() {
                started.set(true);
                return true;
            }

            @Override
            public boolean placeSlot(Integer slot) {
                placed.add(slot);
                return true;
            }

            @Override
            public void onComplete() {
                completed.set(true);
            }

            @Override
            public void onFailure() {
                failed.set(true);
            }
        }));

        // 重复入队应被幂等拒绝
        assertFalse(pipeline.enqueueMaterialize(id, slots, new FortificationBuildPipeline.MaterializeCallbacks<>() {
            @Override public boolean onStart() { return true; }
            @Override public boolean placeSlot(Integer slot) { return true; }
            @Override public void onComplete() {}
            @Override public void onFailure() {}
        }));

        assertEquals(128, pipeline.tickMaterialize());
        assertTrue(started.get());
        assertFalse(completed.get());
        assertTrue(pipeline.isMaterializing(id));

        assertEquals(128, pipeline.tickMaterialize());
        assertEquals(128, pipeline.tickMaterialize());
        assertEquals(16, pipeline.tickMaterialize());

        assertTrue(completed.get());
        assertFalse(failed.get());
        assertFalse(pipeline.isMaterializing(id));
        assertEquals(400, placed.size());
        assertEquals(0, pipeline.pendingMaterializeCount());
    }

    @Test
    void cancelStopsMaterializationMidFlightWithoutCompleting() {
        FortificationBuildPipeline pipeline = new FortificationBuildPipeline(50);
        UUID id = UUID.randomUUID();
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < 120; i++) slots.add(i);
        AtomicInteger placed = new AtomicInteger();
        AtomicBoolean completed = new AtomicBoolean();

        pipeline.enqueueMaterialize(id, slots, new FortificationBuildPipeline.MaterializeCallbacks<>() {
            @Override public boolean onStart() { return true; }
            @Override public boolean placeSlot(Integer slot) { placed.incrementAndGet(); return true; }
            @Override public void onComplete() { completed.set(true); }
            @Override public void onFailure() {}
        });

        assertEquals(50, pipeline.tickMaterialize());
        pipeline.cancel(id);
        assertFalse(pipeline.isMaterializing(id));
        assertEquals(0, pipeline.tickMaterialize());
        assertEquals(50, placed.get());
        assertFalse(completed.get());
    }

    @Test
    void failureTriggersRollbackAndRemovesJob() {
        FortificationBuildPipeline pipeline = new FortificationBuildPipeline(64);
        UUID id = UUID.randomUUID();
        AtomicBoolean failed = new AtomicBoolean();
        AtomicBoolean completed = new AtomicBoolean();

        pipeline.enqueueMaterialize(id, List.of(1, 2, 3, 4), new FortificationBuildPipeline.MaterializeCallbacks<>() {
            @Override public boolean onStart() { return true; }
            @Override public boolean placeSlot(Integer slot) { return slot != 3; }
            @Override public void onComplete() { completed.set(true); }
            @Override public void onFailure() { failed.set(true); }
        });

        pipeline.tickMaterialize();
        assertTrue(failed.get());
        assertFalse(completed.get());
        assertEquals(0, pipeline.pendingMaterializeCount());
    }
}
