package org.espetro.commander;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.espetro.Espetro;
import org.espetro.mapconfig.BattlefieldContext;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 统一 155 火炮调度器（定点炮击 + 徐进弹幕，纯 Java，彻底取代 KubeJS 与旧版 ArtilleryBarrageExecutor）。
 *
 * <p>核心修复：</p>
 * <ul>
 *   <li>每路火力支援拥有独立 {@code strikeId}，攻守双方同时呼叫炮击互不清空；</li>
 *   <li>仅持有 {@code ResourceKey<Level>} 与战场 {@code sessionId}，绝不强引用 {@link ServerLevel} 避免维度卸载泄漏；</li>
 *   <li>落弹前校验当前仍处同一战场会话且目标区块已加载，防止跨局滞后轰炸或强制同步加载未生成区块。</li>
 * </ul>
 */
@Mod.EventBusSubscriber(modid = Espetro.MOD_ID)
public final class ArtilleryStrikeScheduler {

    /** 活跃并发弹幕上限，防止极端情况队列无限增长。 */
    public static final int MAX_ACTIVE_STRIKES = 16;

    private static final AtomicLong STRIKE_SEQ = new AtomicLong(0L);
    private static final List<ScheduledWave> QUEUE = new ArrayList<>();

    /**
     * 炮击参数配置（不可变，便于扩展不同口径与单测验证）。
     */
    public record ArtilleryProfile(
        String shellEntityId,
        String shellExtraNbt,
        double impactRadius,
        int startDelayTicks,
        int sightSecondOffsetTicks,
        int coverStartOffsetTicks,
        int coverWaves,
        int shellsPerWave,
        int waveIntervalTicks,
        int spawnHeightAboveSurface,
        double downwardVelocity
    ) {
        /** 默认 155mm 密集火力覆盖配置（与原脚本数值完全等价）。 */
        public static final ArtilleryProfile DEFAULT_155 = new ArtilleryProfile(
            "superbwarfare:cannon_shell",
            ",Damage:300.0f,ExplosionDamage:600.0f,Radius:12.0f",
            45.0D,
            30 * 20,
            50,
            400,
            8,
            6,
            140,
            80,
            1.5D
        );

        public int totalShellCount() {
            return 2 + coverWaves * shellsPerWave;
        }
    }

    /** 纯 Java 波次规划记录（不含 MC 运行时对象，可供单测直接断言）。 */
    public record PlannedWave(int executeAtTick, double centerX, double centerZ, int shellCount, boolean sighting) {
    }

    /** 单个落弹点二维坐标。 */
    public record ImpactPoint(double x, double z) {
    }

    private record ScheduledWave(
        long strikeId,
        long sessionId,
        ResourceKey<Level> dimension,
        ArtilleryProfile profile,
        PlannedWave wave
    ) {
    }

    private ArtilleryStrikeScheduler() {
    }

    /**
     * 生成定点炮击波次列表（纯函数，可用于单元测试）。
     */
    public static List<PlannedWave> planPointWaves(int currentTick, double centerX, double centerZ,
                                                   ArtilleryProfile profile) {
        Objects.requireNonNull(profile, "profile");
        List<PlannedWave> waves = new ArrayList<>(2 + profile.coverWaves());
        int baseTick = currentTick + Math.max(0, profile.startDelayTicks());
        waves.add(new PlannedWave(baseTick, centerX, centerZ, 1, true));
        waves.add(new PlannedWave(baseTick + Math.max(0, profile.sightSecondOffsetTicks()),
            centerX, centerZ, 1, true));
        for (int i = 0; i < profile.coverWaves(); i++) {
            int tick = baseTick + profile.coverStartOffsetTicks() + i * profile.waveIntervalTicks();
            waves.add(new PlannedWave(tick, centerX, centerZ, profile.shellsPerWave(), false));
        }
        return List.copyOf(waves);
    }

    /**
     * 生成徐进弹幕波次列表：2 发校射落在起点附近，随后覆盖波次沿起止线段均匀推进。
     */
    public static List<PlannedWave> planLineWaves(int currentTick,
                                                  double startX, double startZ,
                                                  double endX, double endZ,
                                                  ArtilleryProfile profile) {
        Objects.requireNonNull(profile, "profile");
        List<PlannedWave> waves = new ArrayList<>(2 + profile.coverWaves());
        int baseTick = currentTick + Math.max(0, profile.startDelayTicks());
        waves.add(new PlannedWave(baseTick, startX, startZ, 1, true));
        waves.add(new PlannedWave(baseTick + Math.max(0, profile.sightSecondOffsetTicks()),
            startX, startZ, 1, true));
        int coverCount = Math.max(1, profile.coverWaves());
        for (int i = 0; i < profile.coverWaves(); i++) {
            double t = (i + 0.5D) / coverCount;
            double cx = startX + (endX - startX) * t;
            double cz = startZ + (endZ - startZ) * t;
            int tick = baseTick + profile.coverStartOffsetTicks() + i * profile.waveIntervalTicks();
            waves.add(new PlannedWave(tick, cx, cz, profile.shellsPerWave(), false));
        }
        return List.copyOf(waves);
    }

    /**
     * 按环形均分角 + 径向随机（0.15~0.50 倍散布半径）生成单轮弹着点，避免炮弹叠在同一点。
     */
    public static List<ImpactPoint> sampleWaveImpacts(double centerX, double centerZ,
                                                      double impactRadius, int count, Random random) {
        if (count <= 0) {
            return List.of();
        }
        List<ImpactPoint> points = new ArrayList<>(count);
        double step = (Math.PI * 2.0D) / count;
        double startAngle = random.nextDouble() * Math.PI * 2.0D;
        for (int i = 0; i < count; i++) {
            double angle = startAngle + step * i;
            double dist = impactRadius * (0.15D + 0.35D * random.nextDouble());
            points.add(new ImpactPoint(
                centerX + Math.cos(angle) * dist,
                centerZ + Math.sin(angle) * dist
            ));
        }
        return points;
    }

    /** 排程一次定点 155 炮击，返回唯一 strikeId；返回 -1 表示队列已满或参数无效。 */
    public static long schedulePoint(ServerLevel level, double centerX, double centerZ, ArtilleryProfile profile) {
        if (level == null || level.getServer() == null || !Double.isFinite(centerX) || !Double.isFinite(centerZ)) {
            return -1L;
        }
        int now = level.getServer().getTickCount();
        List<PlannedWave> waves = planPointWaves(now, centerX, centerZ, profile);
        return enqueueStrike(level.dimension(), BattlefieldContext.getSessionId(), profile, waves);
    }

    /** 排程一次徐进弹幕，返回唯一 strikeId；返回 -1 表示队列已满或参数无效。 */
    public static long scheduleLine(ServerLevel level, double startX, double startZ,
                                    double endX, double endZ, ArtilleryProfile profile) {
        if (level == null || level.getServer() == null
            || !Double.isFinite(startX) || !Double.isFinite(startZ)
            || !Double.isFinite(endX) || !Double.isFinite(endZ)) {
            return -1L;
        }
        int now = level.getServer().getTickCount();
        List<PlannedWave> waves = planLineWaves(now, startX, startZ, endX, endZ, profile);
        return enqueueStrike(level.dimension(), BattlefieldContext.getSessionId(), profile, waves);
    }

    private static long enqueueStrike(ResourceKey<Level> dimension, long sessionId,
                                      ArtilleryProfile profile, List<PlannedWave> waves) {
        long strikeId = STRIKE_SEQ.incrementAndGet();
        synchronized (QUEUE) {
            long activeStrikeCount = QUEUE.stream().mapToLong(ScheduledWave::strikeId).distinct().count();
            if (activeStrikeCount >= MAX_ACTIVE_STRIKES) {
                Espetro.LOGGER.warn("活跃火炮支援已达上限 {}，拒绝新排程", MAX_ACTIVE_STRIKES);
                return -1L;
            }
            for (PlannedWave wave : waves) {
                QUEUE.add(new ScheduledWave(strikeId, sessionId, dimension, profile, wave));
            }
        }
        return strikeId;
    }

    /** 清空全部未执行的炮击任务（回合重置 / 停服时调用）。 */
    public static void clearAll() {
        synchronized (QUEUE) {
            QUEUE.clear();
        }
    }

    public static int pendingWaveCount() {
        synchronized (QUEUE) {
            return QUEUE.size();
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MinecraftServer server = Espetro.getServer();
        if (server == null) {
            return;
        }
        int now = server.getTickCount();
        long currentSession = BattlefieldContext.getSessionId();
        List<ScheduledWave> due = null;
        synchronized (QUEUE) {
            if (QUEUE.isEmpty()) {
                return;
            }
            Iterator<ScheduledWave> it = QUEUE.iterator();
            while (it.hasNext()) {
                ScheduledWave scheduled = it.next();
                // 战场会话已切走：立刻丢弃过期弹幕，不再占用内存
                if (scheduled.sessionId() != currentSession) {
                    it.remove();
                    continue;
                }
                if (now >= scheduled.wave().executeAtTick()) {
                    if (due == null) {
                        due = new ArrayList<>();
                    }
                    due.add(scheduled);
                    it.remove();
                }
            }
        }
        if (due == null) {
            return;
        }
        for (ScheduledWave scheduled : due) {
            try {
                fireWave(server, scheduled);
            } catch (RuntimeException error) {
                Espetro.LOGGER.warn("火炮弹幕 #{} 落弹执行失败", scheduled.strikeId(), error);
            }
        }
    }

    private static void fireWave(MinecraftServer server, ScheduledWave scheduled) {
        ServerLevel level = server.getLevel(scheduled.dimension());
        if (level == null || !BattlefieldContext.isActiveBattlefield(level)) {
            return;
        }
        ArtilleryProfile profile = scheduled.profile();
        PlannedWave wave = scheduled.wave();
        List<ImpactPoint> impacts = sampleWaveImpacts(
            wave.centerX(), wave.centerZ(), profile.impactRadius(),
            wave.shellCount(), ThreadLocalRandom.current());

        for (ImpactPoint impact : impacts) {
            int bx = (int) Math.floor(impact.x());
            int bz = (int) Math.floor(impact.z());
            // 仅在目标区块已加载时落弹，避免炮击边缘触发主线程同步加载区块卡顿
            if (!level.hasChunk(bx >> 4, bz >> 4)) {
                continue;
            }
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
            summonShell(server, level, profile, impact.x(), surfaceY + profile.spawnHeightAboveSurface(), impact.z());
        }
    }

    private static void summonShell(MinecraftServer server, ServerLevel level,
                                    ArtilleryProfile profile, double x, double y, double z) {
        String command = "summon " + profile.shellEntityId() + " "
            + fmt(x) + " " + fmt(y) + " " + fmt(z)
            + " {Rotation:[0.0f,90.0f],Motion:[0.0d," + fmt(-profile.downwardVelocity()) + "d,0.0d]"
            + profile.shellExtraNbt() + "}";
        CommandSourceStack source = server.createCommandSourceStack()
            .withSuppressedOutput()
            .withLevel(level);
        server.getCommands().performPrefixedCommand(source, command);
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
