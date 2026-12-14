package org.espetro.vehicle;

import javax.annotation.Nullable;

/**
 * 载具强制刷新的纯逻辑规划器：决定生成到哪个槽位，以及本次生成是否属于「额外载具」。
 *
 * <p>额外载具 = 超出编制配置的总数上限（{@code max}）或该槽位数量上限
 * （{@code perMaxCount}）的载具：它照样生成并计入在场数量，但被击毁后不会自动重新刷新。</p>
 *
 * <p>本类不含任何 Minecraft 类型，便于单元测试。</p>
 */
public final class VehicleForceRefreshPlanner {

    private VehicleForceRefreshPlanner() {
    }

    /** 规划结果；{@code error} 非空表示请求非法。 */
    public record Plan(int slotIndex, boolean extra, @Nullable String error) {
        public boolean valid() {
            return error == null;
        }
    }

    /**
     * @param slotCount     槽位总数（至少按 1 处理）
     * @param perMaxCount   每个槽位的数量上限（至少按 1 处理）
     * @param max           该载具类型总数上限（至少按 1 处理）
     * @param totalActive   当前该类型总活跃数
     * @param slotCounts    各槽位当前活跃数（下标 0 起，长度可小于槽位总数）
     * @param requestedSlot 请求的槽位（1 基）；0 = 自动选择
     */
    public static Plan plan(int slotCount, int perMaxCount, int max, int totalActive,
                            int[] slotCounts, int requestedSlot) {
        int slots = Math.max(1, slotCount);
        int perSlot = Math.max(1, perMaxCount);
        int typeMax = Math.max(1, max);
        if (requestedSlot < 0 || requestedSlot > slots) {
            return new Plan(-1, false, "槽位超出范围（当前共 " + slots + " 个槽位）");
        }
        if (requestedSlot == 0) {
            int auto = -1;
            for (int i = 0; i < slots; i++) {
                if (countAt(slotCounts, i) < perSlot) {
                    auto = i;
                    break;
                }
            }
            if (auto < 0) {
                // 所有槽位都满了：自动落到 1 号槽位，按额外载具处理。
                return new Plan(0, true, null);
            }
            return new Plan(auto, totalActive >= typeMax, null);
        }
        int index = requestedSlot - 1;
        boolean slotFull = countAt(slotCounts, index) >= perSlot;
        boolean typeFull = totalActive >= typeMax;
        return new Plan(index, slotFull || typeFull, null);
    }

    private static int countAt(int[] slotCounts, int index) {
        if (slotCounts == null || index < 0 || index >= slotCounts.length) {
            return 0;
        }
        return Math.max(0, slotCounts[index]);
    }
}
