package org.espetro.bastion;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * 工事预览、碰撞、放置与空间索引共享的统一坐标变换工具。
 *
 * <p>同时支持两种定位模式：</p>
 * <ul>
 *   <li>原生线框模式：{@code world = anchor + R(originOffset + local - pivot)}；</li>
 *   <li>Create 蓝图模式：{@code world = anchor + R(M(local))}，与 Minecraft
 *       {@code StructureTemplate.calculateRelativePosition} 及 Create {@code SchematicTransformation}
 *       保持完全一致。</li>
 * </ul>
 */
public final class FortificationTransform {

    private FortificationTransform() {
    }

    public static BlockPos world(BlockPos anchor, BlockPos originOffset, BlockPos local,
                                 BlockPos pivot, Direction facing) {
        BlockPos relative = originOffset.offset(local).subtract(pivot);
        BlockPos rotated = rotate(relative, facing);
        return anchor.offset(rotated);
    }

    public static BlockPos rotate(BlockPos relative, Direction facing) {
        return switch (horizontal(facing)) {
            case NORTH -> relative;
            case EAST -> new BlockPos(-relative.getZ(), relative.getY(), relative.getX());
            case SOUTH -> new BlockPos(-relative.getX(), relative.getY(), -relative.getZ());
            case WEST -> new BlockPos(relative.getZ(), relative.getY(), -relative.getX());
            default -> throw new IllegalStateException("unreachable");
        };
    }

    public static Rotation rotation(Direction facing) {
        return switch (horizontal(facing)) {
            case NORTH -> Rotation.NONE;
            case EAST -> Rotation.CLOCKWISE_90;
            case SOUTH -> Rotation.CLOCKWISE_180;
            case WEST -> Rotation.COUNTERCLOCKWISE_90;
            default -> throw new IllegalStateException("unreachable");
        };
    }

    /** 将 {@link Rotation} 映射为对应的水平朝向（以 NORTH 为 0° 基准）。 */
    public static Direction toHorizontalFacing(Rotation rotation) {
        if (rotation == null) {
            return Direction.NORTH;
        }
        return switch (rotation) {
            case NONE -> Direction.NORTH;
            case CLOCKWISE_90 -> Direction.EAST;
            case CLOCKWISE_180 -> Direction.SOUTH;
            case COUNTERCLOCKWISE_90 -> Direction.WEST;
        };
    }

    /**
     * 对蓝图局部方块坐标执行先镜像（Mirror）再绕原点顺时针旋转（Rotation）的精确整数变换。
     * 与 {@code StructureTemplate.transform(local, mirror, rotation, BlockPos.ZERO)} 数学等价。
     */
    public static BlockPos applyBlueprintTransform(BlockPos local, Rotation rotation, Mirror mirror) {
        int x = local.getX();
        int y = local.getY();
        int z = local.getZ();
        Mirror safeMirror = mirror == null ? Mirror.NONE : mirror;
        switch (safeMirror) {
            case LEFT_RIGHT -> z = -z;
            case FRONT_BACK -> x = -x;
            case NONE -> { }
        }
        Rotation safeRotation = rotation == null ? Rotation.NONE : rotation;
        return switch (safeRotation) {
            case NONE -> new BlockPos(x, y, z);
            case CLOCKWISE_90 -> new BlockPos(-z, y, x);
            case CLOCKWISE_180 -> new BlockPos(-x, y, -z);
            case COUNTERCLOCKWISE_90 -> new BlockPos(z, y, -x);
        };
    }

    /**
     * 对蓝图局部实体连续坐标执行先镜像再旋转变换（绕 BlockPos.ZERO，与原版 StructureTemplate 一致）。
     */
    public static Vec3 applyBlueprintTransform(Vec3 local, Rotation rotation, Mirror mirror) {
        double x = local.x;
        double y = local.y;
        double z = local.z;
        Mirror safeMirror = mirror == null ? Mirror.NONE : mirror;
        switch (safeMirror) {
            case LEFT_RIGHT -> z = 1.0D - z;
            case FRONT_BACK -> x = 1.0D - x;
            case NONE -> { }
        }
        Rotation safeRotation = rotation == null ? Rotation.NONE : rotation;
        return switch (safeRotation) {
            case NONE -> new Vec3(x, y, z);
            case CLOCKWISE_90 -> new Vec3(1.0D - z, y, x);
            case CLOCKWISE_180 -> new Vec3(1.0D - x, y, 1.0D - z);
            case COUNTERCLOCKWISE_90 -> new Vec3(z, y, 1.0D - x);
        };
    }

    /** 对方块状态执行与原版 {@code StructureTemplate} 一致的先镜像再旋转变换。 */
    public static BlockState applyBlueprintTransform(BlockState state, Rotation rotation, Mirror mirror) {
        if (state == null) {
            return null;
        }
        BlockState transformed = mirror == null ? state : state.mirror(mirror);
        return rotation == null ? transformed : transformed.rotate(rotation);
    }

    private static Direction horizontal(Direction facing) {
        if (facing == null || !facing.getAxis().isHorizontal()) {
            throw new IllegalArgumentException("facing must be horizontal");
        }
        return facing;
    }
}
