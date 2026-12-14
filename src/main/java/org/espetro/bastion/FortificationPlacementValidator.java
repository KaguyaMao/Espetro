package org.espetro.bastion;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.espetro.protection.MainBaseProtection;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;

/**
 * 工事放置空间与合法性统一校验器。
 *
 * <p>将原先逐格扫描实体的 O(N) 次区块查询收敛为「1 次联合包围盒查询 + 内存精确相交」，
 * 并集中提供主基地禁建区检查与蓝图确认距离上限检查。</p>
 */
public final class FortificationPlacementValidator {

    /** Create 蓝图模式允许玩家使用移动/调高工具进行部署时的最大合法锚点距离（格）。 */
    public static final double BLUEPRINT_MAX_REACH = 32.0D;

    private FortificationPlacementValidator() {
    }

    /** 计算一组方块格子的最小联合包围盒；空集合返回 {@code null}。 */
    @Nullable
    public static AABB computeCombinedBounds(Collection<BlockPos> cells) {
        if (cells == null || cells.isEmpty()) {
            return null;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockPos pos : cells) {
            if (pos == null) continue;
            if (pos.getX() < minX) minX = pos.getX();
            if (pos.getY() < minY) minY = pos.getY();
            if (pos.getZ() < minZ) minZ = pos.getZ();
            if (pos.getX() > maxX) maxX = pos.getX();
            if (pos.getY() > maxY) maxY = pos.getY();
            if (pos.getZ() > maxZ) maxZ = pos.getZ();
        }
        if (minX == Integer.MAX_VALUE) {
            return null;
        }
        return new AABB(minX, minY, minZ, maxX + 1.0D, maxY + 1.0D, maxZ + 1.0D);
    }

    /** 校验蓝图锚点是否在玩家合法操作距离内，防止客户端伪造超远坐标空投工事。 */
    public static boolean isWithinReach(Vec3 eyePos, BlockPos anchor, double maxDistance) {
        if (eyePos == null || anchor == null || !Double.isFinite(maxDistance) || maxDistance <= 0.0D) {
            return false;
        }
        double distSq = eyePos.distanceToSqr(anchor.getX() + 0.5D, anchor.getY() + 0.5D, anchor.getZ() + 0.5D);
        return distSq <= maxDistance * maxDistance;
    }

    /** 校验联合包围盒或目标网格中是否存在存活生物实体（可选忽略放置者本人）。 */
    public static boolean hasBlockingLivingEntity(ServerLevel level, Collection<BlockPos> cells,
                                                  @Nullable Entity ignoredEntity) {
        AABB union = computeCombinedBounds(cells);
        if (level == null || union == null) {
            return false;
        }
        List<Entity> candidates = level.getEntities((Entity) null, union,
            entity -> entity != ignoredEntity && entity instanceof LivingEntity && entity.isAlive());
        if (candidates.isEmpty()) {
            return false;
        }
        return anyBoxIntersectsCells(
            candidates.stream().map(Entity::getBoundingBox).toList(), cells);
    }

    /** 纯几何精确相交检测，供服务端与单元测试共用。 */
    public static boolean anyBoxIntersectsCells(Collection<AABB> entityBoxes,
                                                Collection<BlockPos> cells) {
        if (entityBoxes == null || entityBoxes.isEmpty() || cells == null || cells.isEmpty()) {
            return false;
        }
        for (AABB box : entityBoxes) {
            if (box == null) continue;
            for (BlockPos cell : cells) {
                if (cell == null) continue;
                if (box.maxX > cell.getX() && box.minX < cell.getX() + 1.0D
                    && box.maxY > cell.getY() && box.minY < cell.getY() + 1.0D
                    && box.maxZ > cell.getZ() && box.minZ < cell.getZ() + 1.0D) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 检查工事占用范围是否落入敌我任意一方主基地保护区内。
     * 校验联合包围盒的中心与水平四角，常量时间完成。
     */
    public static boolean isInsideAnyMainBase(ServerLevel level, Collection<BlockPos> cells) {
        AABB union = computeCombinedBounds(cells);
        if (level == null || union == null) {
            return false;
        }
        double centerX = (union.minX + union.maxX) * 0.5D;
        double centerZ = (union.minZ + union.maxZ) * 0.5D;
        return MainBaseProtection.isInsideAnyMainBase(level, centerX, centerZ)
            || MainBaseProtection.isInsideAnyMainBase(level, union.minX, union.minZ)
            || MainBaseProtection.isInsideAnyMainBase(level, union.minX, union.maxZ)
            || MainBaseProtection.isInsideAnyMainBase(level, union.maxX, union.minZ)
            || MainBaseProtection.isInsideAnyMainBase(level, union.maxX, union.maxZ);
    }
}
