package org.espetro.bastion;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FortificationTransformTest {

    @Test
    void usesOneAnchorOriginPivotFormulaForAllFourDirections() {
        BlockPos anchor = new BlockPos(100, 64, -30);
        BlockPos origin = new BlockPos(2, 1, -1);
        BlockPos local = new BlockPos(4, 3, 7);
        BlockPos pivot = new BlockPos(1, 2, 2);
        // relative before rotation = (5,2,4)
        assertEquals(new BlockPos(105, 66, -26),
            FortificationTransform.world(anchor, origin, local, pivot, Direction.NORTH));
        assertEquals(new BlockPos(96, 66, -25),
            FortificationTransform.world(anchor, origin, local, pivot, Direction.EAST));
        assertEquals(new BlockPos(95, 66, -34),
            FortificationTransform.world(anchor, origin, local, pivot, Direction.SOUTH));
        assertEquals(new BlockPos(104, 66, -35),
            FortificationTransform.world(anchor, origin, local, pivot, Direction.WEST));
    }

    @Test
    void blueprintTransformMatchesMirrorThenRotateSemantics() {
        BlockPos local = new BlockPos(2, 3, 5);
        assertEquals(new BlockPos(2, 3, 5),
            FortificationTransform.applyBlueprintTransform(local, Rotation.NONE, Mirror.NONE));
        assertEquals(new BlockPos(-5, 3, 2),
            FortificationTransform.applyBlueprintTransform(local, Rotation.CLOCKWISE_90, Mirror.NONE));
        assertEquals(new BlockPos(-2, 3, -5),
            FortificationTransform.applyBlueprintTransform(local, Rotation.CLOCKWISE_180, Mirror.NONE));
        assertEquals(new BlockPos(5, 3, -2),
            FortificationTransform.applyBlueprintTransform(local, Rotation.COUNTERCLOCKWISE_90, Mirror.NONE));

        // 先 LEFT_RIGHT (z -> -z => (2, 3, -5)) 再 CLOCKWISE_90 ((-z, y, x) => (5, 3, 2))
        assertEquals(new BlockPos(5, 3, 2),
            FortificationTransform.applyBlueprintTransform(local, Rotation.CLOCKWISE_90, Mirror.LEFT_RIGHT));
        // 先 FRONT_BACK (x -> -x => (-2, 3, 5)) 再 COUNTERCLOCKWISE_90 ((z, y, -x) => (5, 3, 2))
        assertEquals(new BlockPos(5, 3, 2),
            FortificationTransform.applyBlueprintTransform(local, Rotation.COUNTERCLOCKWISE_90, Mirror.FRONT_BACK));
    }

    @Test
    void entityBlueprintTransformPreservesCellCenterInvariantForAllCombos() {
        BlockPos localCell = new BlockPos(3, 1, 4);
        Vec3 localCenter = new Vec3(localCell.getX() + 0.5D, localCell.getY() + 0.25D, localCell.getZ() + 0.5D);
        for (Rotation rot : Rotation.values()) {
            for (Mirror mirror : Mirror.values()) {
                BlockPos expectedCell = FortificationTransform.applyBlueprintTransform(localCell, rot, mirror);
                Vec3 actualPos = FortificationTransform.applyBlueprintTransform(localCenter, rot, mirror);
                assertEquals(expectedCell.getX() + 0.5D, actualPos.x, 1e-9,
                    "X mismatch for " + rot + "/" + mirror);
                assertEquals(expectedCell.getY() + 0.25D, actualPos.y, 1e-9,
                    "Y mismatch for " + rot + "/" + mirror);
                assertEquals(expectedCell.getZ() + 0.5D, actualPos.z, 1e-9,
                    "Z mismatch for " + rot + "/" + mirror);
            }
        }
    }

    @Test
    void rotationAndHorizontalFacingRoundTrip() {
        for (Direction dir : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            assertEquals(dir, FortificationTransform.toHorizontalFacing(FortificationTransform.rotation(dir)));
        }
    }
}
