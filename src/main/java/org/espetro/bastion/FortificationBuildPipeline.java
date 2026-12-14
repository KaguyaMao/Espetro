package org.espetro.bastion;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 工事「先占位块 -> 过一会变真实方块」双阶段管线调度内核。
 *
 * <p>本类为纯 Java 调度状态机，不依赖 Minecraft 运行时，可完全独立单测：</p>
 * <ul>
 *   <li><b>阶段 1（自动施工步进）</b>：按精确 Bresenham 整数误差累加算法，每隔固定 tick
 *       推进 {@code auto_build_seconds > 0} 的占位块施工进度，保证在设定秒数内精准达到 100%，
 *       同时完全兼容玩家使用工兵铲左键加速或敌我右键拆除；</li>
 *   <li><b>阶段 2（分帧真实化队列）</b>：完工后将真实方块替换拆分为每 tick 最多
 *       {@link #DEFAULT_MAX_BLOCKS_PER_TICK} 格的分帧批次，避免大型工事单 tick 同步
 *       {@code setBlock} 造成主线程卡顿与光照更新尖峰；支持随时原子取消（工事被摧毁或回合重置）。</li>
 * </ul>
 */
public final class FortificationBuildPipeline {

    /** 每 tick 最多写入的真实方块数上限，平滑控制主线程耗时。 */
    public static final int DEFAULT_MAX_BLOCKS_PER_TICK = 128;
    /** 自动施工推进周期（tick，10 tick = 0.5 秒）。 */
    public static final int AUTO_ADVANCE_INTERVAL_TICKS = 10;
    private static final int TICKS_PER_SECOND = 20;

    private final int maxBlocksPerTick;
    private final Map<UUID, Integer> autoRemainders = new HashMap<>();
    private final Map<UUID, MaterializeTask<?>> activeTasks = new HashMap<>();
    private final Deque<UUID> taskQueue = new ArrayDeque<>();

    public FortificationBuildPipeline() {
        this(DEFAULT_MAX_BLOCKS_PER_TICK);
    }

    public FortificationBuildPipeline(int maxBlocksPerTick) {
        if (maxBlocksPerTick <= 0) {
            throw new IllegalArgumentException("maxBlocksPerTick must be positive");
        }
        this.maxBlocksPerTick = maxBlocksPerTick;
    }

    /** 单次自动施工推进步的结果：本次应推进的进度值与结转到下一次的余数。 */
    public record AutoStep(int advance, int nextRemainder) {
    }

    /**
     * 计算单次自动施工增量（精确整数累加，无浮点漂移、无整除卡死）。
     *
     * <p>总 tick 数为 {@code totalTicks = autoBuildSeconds * 20}，每次推进间隔 {@code intervalTicks}：
     * {@code numerator = required * intervalTicks + remainder}，
     * {@code advance = numerator / totalTicks}，{@code nextRemainder = numerator % totalTicks}。</p>
     */
    public static AutoStep computeAutoStep(int required, int autoBuildSeconds,
                                           int intervalTicks, int previousRemainder) {
        if (required <= 0 || autoBuildSeconds <= 0 || intervalTicks <= 0) {
            return new AutoStep(0, 0);
        }
        long totalTicks = (long) autoBuildSeconds * TICKS_PER_SECOND;
        long numerator = (long) required * intervalTicks + Math.max(0, previousRemainder);
        int advance = (int) Math.min(required, numerator / totalTicks);
        int nextRemainder = (int) (numerator % totalTicks);
        return new AutoStep(advance, nextRemainder);
    }

    /** 为指定工事推进一步自动建造并记录误差余数。 */
    public int nextAutoAdvance(UUID constructionId, int required, int autoBuildSeconds, int intervalTicks) {
        if (constructionId == null || autoBuildSeconds <= 0 || required <= 0) {
            return 0;
        }
        int prev = autoRemainders.getOrDefault(constructionId, 0);
        AutoStep step = computeAutoStep(required, autoBuildSeconds, intervalTicks, prev);
        autoRemainders.put(constructionId, step.nextRemainder());
        return step.advance();
    }

    /** 清理指定工事的自动建造累加器（完工或摧毁时调用）。 */
    public void clearAutoState(UUID constructionId) {
        if (constructionId != null) {
            autoRemainders.remove(constructionId);
        }
    }

    /** 分帧真实化回调接口：负责写入单个方块与全部写完后的终态收尾。 */
    public interface MaterializeCallbacks<S> {
        /** 首次开始写入前执行（例如清除占位块）；返回 false 表示立即中止任务。 */
        boolean onStart();

        /** 写入单个真实方块槽位；返回 false 表示写入失败并中止任务。 */
        boolean placeSlot(S slot);

        /** 全部方块写入完成后执行（生成实体、激活 Radio/HAB/补给站、置 complete=true）。 */
        void onComplete();

        /** 任务中途出错失败时执行回滚（如恢复占位块）。 */
        void onFailure();
    }

    private static final class MaterializeTask<S> {
        final UUID id;
        final List<S> slots;
        final MaterializeCallbacks<S> callbacks;
        boolean started;
        int cursor;
        boolean cancelled;

        MaterializeTask(UUID id, List<S> slots, MaterializeCallbacks<S> callbacks) {
            this.id = id;
            this.slots = slots;
            this.callbacks = callbacks;
        }
    }

    /**
     * 提交一个工事进入分帧真实方块替换队列。
     * 若同 ID 已在队列中则忽略并返回 false。
     */
    public <S> boolean enqueueMaterialize(UUID constructionId, List<S> slots,
                                          MaterializeCallbacks<S> callbacks) {
        if (constructionId == null || callbacks == null || activeTasks.containsKey(constructionId)) {
            return false;
        }
        MaterializeTask<S> task = new MaterializeTask<>(
            constructionId, slots == null ? List.of() : List.copyOf(slots), callbacks);
        activeTasks.put(constructionId, task);
        taskQueue.addLast(constructionId);
        autoRemainders.remove(constructionId);
        return true;
    }

    /** 某工事是否正在分帧真实化过程中。 */
    public boolean isMaterializing(UUID constructionId) {
        return constructionId != null && activeTasks.containsKey(constructionId);
    }

    /** 取消正在排队的工事真实化任务（例如施工中途被炮击摧毁）。 */
    public void cancel(UUID constructionId) {
        if (constructionId == null) return;
        autoRemainders.remove(constructionId);
        MaterializeTask<?> task = activeTasks.remove(constructionId);
        if (task != null) {
            task.cancelled = true;
        }
    }

    /** 清空全部自动进度与分帧队列（回合重置/停服时调用）。 */
    public void reset() {
        for (MaterializeTask<?> task : activeTasks.values()) {
            task.cancelled = true;
        }
        activeTasks.clear();
        taskQueue.clear();
        autoRemainders.clear();
    }

    /** 当前等待或正在真实化的任务数。 */
    public int pendingMaterializeCount() {
        return activeTasks.size();
    }

    /**
     * 在服务端每 tick 执行一次分帧写入，本 tick 总写入方块数严格不超过 {@link #maxBlocksPerTick}。
     *
     * @return 本 tick 实际处理的槽位数量
     */
    public int tickMaterialize() {
        int remainingBudget = maxBlocksPerTick;
        int processed = 0;

        while (remainingBudget > 0 && !taskQueue.isEmpty()) {
            UUID id = taskQueue.peekFirst();
            MaterializeTask<?> task = activeTasks.get(id);
            if (task == null || task.cancelled) {
                taskQueue.pollFirst();
                continue;
            }
            int stepProcessed = stepTask(task, remainingBudget);
            if (stepProcessed < 0) {
                // 失败：移除并交由 onFailure 回滚
                taskQueue.pollFirst();
                activeTasks.remove(id);
                task.callbacks.onFailure();
                continue;
            }
            processed += stepProcessed;
            remainingBudget -= stepProcessed;
            if (task.cursor >= task.slots.size()) {
                taskQueue.pollFirst();
                activeTasks.remove(id);
                if (!task.cancelled) {
                    task.callbacks.onComplete();
                }
            }
        }
        return processed;
    }

    private <S> int stepTask(MaterializeTask<S> task, int budget) {
        if (!task.started) {
            task.started = true;
            if (!task.callbacks.onStart()) {
                return -1;
            }
        }
        int done = 0;
        while (done < budget && task.cursor < task.slots.size()) {
            if (task.cancelled) {
                return done;
            }
            S slot = task.slots.get(task.cursor);
            if (!task.callbacks.placeSlot(slot)) {
                return -1;
            }
            task.cursor++;
            done++;
        }
        return done;
    }
}
