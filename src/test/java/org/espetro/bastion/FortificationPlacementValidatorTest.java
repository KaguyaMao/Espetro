package org.espetro.bastion;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FortificationPlacementValidatorTest {

    @Test
    void computesTightCombinedBounds() {
        assertNull(FortificationPlacementValidator.computeCombinedBounds(List.of()));
        AABB box = FortificationPlacementValidator.computeCombinedBounds(List.of(
            new BlockPos(10, 64, -5),
            new BlockPos(12, 66, -2)
        ));
        assertNotNull(box);
        assertEquals(10.0D, box.minX);
        assertEquals(64.0D, box.minY);
        assertEquals(-5.0D, box.minZ);
        assertEquals(13.0D, box.maxX);
        assertEquals(67.0D, box.maxY);
        assertEquals(-1.0D, box.maxZ);
    }

    @Test
    void exactCellIntersectionDoesNotFalsePositiveInLShapedGap() {
        // L 形工事占据 (0,0,0), (1,0,0), (0,0,1)，不占据 (1,0,1)
        List<BlockPos> lShape = List.of(
            new BlockPos(0, 0, 0),
            new BlockPos(1, 0, 0),
            new BlockPos(0, 0, 1)
        );
        // 实体站在缺口 (1,0,1) 中心：虽在联合包围盒内，但与实际方块无重叠
        AABB entityInGap = new AABB(1.2, 0.0, 1.2, 1.8, 1.8, 1.8);
        assertFalse(FortificationPlacementValidator.anyBoxIntersectsCells(List.of(entityInGap), lShape));

        // 实体站在 (0,0,1) 内部：应被精准拦截
        AABB entityInside = new AABB(0.2, 0.0, 1.2, 0.8, 1.8, 1.8);
        assertTrue(FortificationPlacementValidator.anyBoxIntersectsCells(List.of(entityInside), lShape));
    }

    @Test
    void enforcesBlueprintReachBoundsAndRejectsInvalidInputs() {
        Vec3 eye = new Vec3(0.0, 65.0, 0.0);
        assertTrue(FortificationPlacementValidator.isWithinReach(eye, new BlockPos(10, 65, 0), 32.0D));
        assertFalse(FortificationPlacementValidator.isWithinReach(eye, new BlockPos(40, 65, 0), 32.0D));
        assertFalse(FortificationPlacementValidator.isWithinReach(eye, new BlockPos(0, 65, 0), 0.0D));
        assertFalse(FortificationPlacementValidator.isWithinReach(eye, new BlockPos(0, 65, 0), Double.NaN));
        assertFalse(FortificationPlacementValidator.isWithinReach(null, new BlockPos(0, 65, 0), 32.0D));
    }
}
