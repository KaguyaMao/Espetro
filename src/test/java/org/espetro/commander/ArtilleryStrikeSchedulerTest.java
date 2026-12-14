package org.espetro.commander;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 155 火炮调度器波次规划与落点散布单元测试。
 */
class ArtilleryStrikeSchedulerTest {

    @Test
    void planPointWavesMatchesTimingAndShellCount() {
        ArtilleryStrikeScheduler.ArtilleryProfile profile = ArtilleryStrikeScheduler.ArtilleryProfile.DEFAULT_155;
        List<ArtilleryStrikeScheduler.PlannedWave> waves =
            ArtilleryStrikeScheduler.planPointWaves(100, 250.0D, -120.0D, profile);

        assertEquals(2 + profile.coverWaves(), waves.size());
        assertTrue(waves.get(0).sighting());
        assertEquals(700, waves.get(0).executeAtTick());
        assertEquals(1, waves.get(0).shellCount());

        assertTrue(waves.get(1).sighting());
        assertEquals(750, waves.get(1).executeAtTick());

        assertFalse(waves.get(2).sighting());
        assertEquals(1100, waves.get(2).executeAtTick());
        assertEquals(profile.shellsPerWave(), waves.get(2).shellCount());

        int totalShells = waves.stream().mapToInt(ArtilleryStrikeScheduler.PlannedWave::shellCount).sum();
        assertEquals(profile.totalShellCount(), totalShells);
        assertEquals(50, totalShells);
    }

    @Test
    void planLineWavesAdvancesMonotonicallyAlongPath() {
        ArtilleryStrikeScheduler.ArtilleryProfile profile = ArtilleryStrikeScheduler.ArtilleryProfile.DEFAULT_155;
        List<ArtilleryStrikeScheduler.PlannedWave> waves =
            ArtilleryStrikeScheduler.planLineWaves(0, 0.0D, 0.0D, 160.0D, 80.0D, profile);

        // 两发校射位于起点
        assertEquals(0.0D, waves.get(0).centerX(), 1e-6);
        assertEquals(0.0D, waves.get(1).centerZ(), 1e-6);

        // 8 轮覆盖沿线段单调推进
        double prevX = -1.0D;
        double prevZ = -1.0D;
        for (int i = 2; i < waves.size(); i++) {
            ArtilleryStrikeScheduler.PlannedWave w = waves.get(i);
            assertTrue(w.centerX() > prevX && w.centerX() < 160.0D);
            assertTrue(w.centerZ() > prevZ && w.centerZ() < 80.0D);
            prevX = w.centerX();
            prevZ = w.centerZ();
        }
    }

    @Test
    void sampleWaveImpactsStaysWithinExpectedAnnulus() {
        double radius = 45.0D;
        List<ArtilleryStrikeScheduler.ImpactPoint> points =
            ArtilleryStrikeScheduler.sampleWaveImpacts(100.0D, -50.0D, radius, 6, new Random(42L));

        assertEquals(6, points.size());
        for (ArtilleryStrikeScheduler.ImpactPoint p : points) {
            double dist = Math.hypot(p.x() - 100.0D, p.z() + 50.0D);
            assertTrue(dist >= radius * 0.149D && dist <= radius * 0.501D,
                "落点距离应落在 0.15~0.50 倍散布半径内，实际=" + dist);
        }
    }
}
