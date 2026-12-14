package org.espetro.vehicle;

import com.mojang.brigadier.StringReader;
import com.atsuishio.superbwarfare.data.gun.AmmoConsumer;
import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.GunProp;
import com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.redabysslucia.dragonrise_reforge.config.SupplyStationConfig;
import com.redabysslucia.dragonrise_reforge.config.SupplyStationDataLoader;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.items.IItemHandler;
import org.espetro.Espetro;
import org.espetro.api.EspetroAPI;
import org.espetro.mapconfig.VehSpawnSnapshot;
import org.espetro.team.ClassCountManager;
import org.espetro.team.GamePhase;
import org.espetro.team.GameStateManager;
import org.espetro.team.SpawnPointConfig;
import org.espetro.team.TroopCountManager;
import org.espetro.util.ChunkTickets;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 载具管理器
 * 管理载具首发、自动刷新、追踪、冷却和状态查询
 */
public class VehicleManager {

    private static VehicleManager INSTANCE;
    private static final String VEHICLE_TAG = "espetro_vehicle";
    /** Espetro 部署载具的持久阵营标识，供安全区等跨模组规则使用。 */
    public static final String VEHICLE_TEAM_KEY = "espetro_vehicle_team";
    /** Map-pad supply stations pre-spawned for every VehSpawn pit (attack+defend). */
    private static final String PAD_SUPPLY_TAG = "espetro_vehicle_pad_supply";
    /** Shared tag ESPoints uses to list vehicle supply stations on the tactical map. */
    public static final String SUPPLY_STATION_TAG = "espetro_vehicle_supply_station";
    /** PersistentData / tag prefix for owning team (must match ESPoints CapturePointManager). */
    public static final String SUPPLY_STATION_TEAM_KEY = "espetro_vehicle_supply_station_team";
    public static final String SUPPLY_STATION_ID_KEY = "espetro_vehicle_supply_station_id";
    public static final String SUPPLY_STATION_X_KEY = "espetro_vehicle_supply_station_x";
    public static final String SUPPLY_STATION_Y_KEY = "espetro_vehicle_supply_station_y";
    public static final String SUPPLY_STATION_Z_KEY = "espetro_vehicle_supply_station_z";
    public static final String SUPPLY_STATION_DISPLAY_NAME = "载具补给站";
    private static final ResourceLocation SUPPLY_STATION_ID =
        new ResourceLocation("dragonrise_reforge", "ammo_supply_station");
    private static final ResourceLocation SUPPLY_STATION_ITEM_ID =
        new ResourceLocation("dragonrise_reforge", "ammo_supply_station");
    /** Lateral offset from pit pose, perpendicular to yaw (blocks). */
    private static final double SUPPLY_SIDE_OFFSET = 6.0;
    /** 主重生点补给站相对重生点的侧向偏移（格）。 */
    private static final double MAIN_BASE_SUPPLY_SIDE_OFFSET = 3.0;
    /** 主重生点补给站识别 tag。 */
    private static final String MAIN_BASE_SUPPLY_TAG = "espetro_main_base_supply_station";
    /** Bound first-wave chunk work so deployment never creates an I/O spike. */
    private static final int INITIAL_CHUNKS_STARTED_PER_TICK = 2;
    private static final int INITIAL_CHUNKS_MAX_IN_FLIGHT = 4;
    /** 开局（部署阶段开始）后首辆初始载具的生成延迟（tick）。 */
    private static final int INITIAL_SPAWN_FIRST_DELAY_TICKS = 20 * 5;
    /** 相邻两辆初始载具的生成间隔（tick）：每秒一辆。 */
    private static final int INITIAL_SPAWN_INTERVAL_TICKS = 20;
    /** 等待已选队玩家进入战场的超时兜底（tick）：超时后强制启动刷新队列。 */
    private static final int INITIAL_SPAWN_ARM_TIMEOUT_TICKS = 20 * 30;
    /** 修 B：部署点弹药箱/主重生点补给站放置失败后的重试间隔（tick）：2s。 */
    private static final int DEFERRED_SUPPLY_RETRY_INTERVAL_TICKS = 40;
    /** 修 B：放置重试上限（约 5 分钟）。 */
    private static final int DEFERRED_SUPPLY_MAX_RETRIES = 150;
    /** 方案 B：实体生成后向在线玩家重发 spawn 包的延迟点（tick）：1s / 3s / 10s。 */
    private static final long[] SPAWN_RESEND_DELAYS_TICKS = {20L, 60L, 200L};

    // factionId -> (vehicleType -> List<UUID>) 追踪活跃载具
    private final Map<String, Map<String, List<UUID>>> activeVehicles = new HashMap<>();
    private final Set<UUID> activeVehicleIds = new HashSet<>();
    private final Map<UUID, ActiveVehicleData> activeVehicleData = new HashMap<>();
    /** 强制刷新产生的额外载具（超出编制上限）：被击毁后不进入自动刷新队列。 */
    private final Set<UUID> forcedExtraVehicles = new HashSet<>();
    /** 载具补给库存：entity UUID → supply state */
    private final Map<UUID, VehicleSupplyState> vehicleSupplies = new HashMap<>();
    // ESPoints 使用的轻量索引；区块卸载时保留，实体被明确销毁或回合结束时移除。
    private final Map<UUID, SupplyStationSnapshot> mappedSupplyStations = new HashMap<>();

    // factionId -> (vehicleType -> cooldownUntilMillis) 冷却截止时刻
    private final Map<String, Map<String, Long>> cooldowns = new HashMap<>();
    /** 被摧毁载具的自动刷新队列：key → 就绪时间戳（升序）。 */
    private final Map<RespawnKey, PriorityQueue<Long>> autoRespawnQueue = new HashMap<>();
    /** 开局刷新延时计时锚点（epoch ms）；0 = 战斗尚未正式开始，延时载具只登记不计时。 */
    private long initialDelayAnchorEpochMs;
    /** 开局延时记录：cooldownOwner -> type -> 延时秒数，供开战时刻统一落锚。 */
    private final Map<String, Map<String, Integer>> initialDelaySecondsByOwner = new HashMap<>();

    private record RespawnKey(String team, String factionId, String vehicleType, int slotIndex) {
    }

    private final InitialVehicleDeploymentLedger initialDeploymentLedger =
        new InitialVehicleDeploymentLedger();
    /** 首发载具按到期时间排序；到期前不申请区块 ticket，也不加载出生区块。 */
    private final PriorityQueue<PendingInitialVehicle> delayedInitialVehicles =
        new PriorityQueue<>(Comparator.comparingLong(PendingInitialVehicle::readyAtEpochMs));
    private final Map<ChunkPos, List<PendingInitialVehicle>> initialVehiclesByChunk =
        new LinkedHashMap<>();
    private final ArrayDeque<ChunkPos> pendingInitialChunks = new ArrayDeque<>();
    private final Set<ChunkPos> readyInitialChunks = new LinkedHashSet<>();
    private final Set<ChunkPos> ticketedInitialChunks = new LinkedHashSet<>();
    /** 已就绪（出生区块 FULL 加载完成）的初始载具刷新队列：随机顺序，每秒生成一辆。 */
    private final ArrayDeque<PendingInitialVehicle> initialSpawnQueue = new ArrayDeque<>();
    /** 下一辆初始载具允许生成的服务器 tick；-1 表示尚未启动节流。 */
    private long nextInitialSpawnTick = -1;
    /** 是否正在等待已选队玩家全部进入战场（进入后才开始 5 秒倒计时）。 */
    private boolean initialSpawnArming;
    /** 进入等待状态的 tick，用于超时兜底。 */
    private long initialSpawnArmStartedTick = -1;
    /** 战场激活时置位：等玩家进入战场后再放置部署点弹药箱与主重生点补给站。 */
    private boolean deferredSupplyPlacementPending;
    /** 修 B：首次「等玩家进入战场」的门禁是否已通过（通过后重试不再等待）。 */
    private boolean deferredSupplyPlacementArmed;
    /** 修 B：弹药箱与补给站是否已全部放置完成。 */
    private boolean deferredSupplyPlacementDone;
    /** 修 B：已重试次数。 */
    private int deferredSupplyRetryCount;
    /** 修 B：下一次重试的服务器 tick。 */
    private long deferredSupplyNextAttemptTick;
    /** 方案 B：待重发 spawn 包的实体：entityId -> 重发 tick 队列（升序）。 */
    private final Map<Integer, ArrayDeque<Long>> spawnResendPlans = new HashMap<>();
    @Nullable
    private ServerLevel initialDeploymentLevel;
    private int initialChunksInFlight;
    private long initialDeploymentGeneration;
    private boolean initialDeploymentActive;
    private boolean initialDeploymentCompletionLogged;
    private int initialVehiclesPlanned;
    private int initialVehiclesSpawned;
    private int initialVehiclesFailed;

    private record ActiveVehicleData(String factionId, String vehicleType, int slotIndex, String team, boolean initial,
                                     ResourceKey<Level> dimension, BlockPos lastKnownPosition) {
        ActiveVehicleData withLocation(Entity entity) {
            return new ActiveVehicleData(factionId, vehicleType, slotIndex, team, initial,
                entity.level().dimension(), entity.blockPosition().immutable());
        }
    }

    /** 单辆载具的弹药/建材库存 */
    public static final class VehicleSupplyState {
        private final UUID trackedVehicleId;
        private int ammo;
        private int construction;
        private final int maxCapacity;
        private final boolean canCarryConstruction;

        public VehicleSupplyState(int maxCapacity, boolean canCarryConstruction) {
            this(null, maxCapacity, canCarryConstruction);
        }

        private VehicleSupplyState(@Nullable UUID trackedVehicleId, int maxCapacity, boolean canCarryConstruction) {
            this.trackedVehicleId = trackedVehicleId;
            this.maxCapacity = maxCapacity;
            this.canCarryConstruction = canCarryConstruction;
        }

        public int getAmmo() { return ammo; }
        public int getConstruction() { return construction; }
        public int getMaxCapacity() { return maxCapacity; }
        public boolean canCarryConstruction() { return canCarryConstruction; }
        public int getTotalUsed() { return ammo + construction; }
        public int getFreeSpace() { return Math.max(0, maxCapacity - ammo - construction); }

        public int addAmmo(int amount) {
            int space = getFreeSpace();
            int added = Math.min(amount, space);
            ammo += added;
            return added;
        }

        public int removeAmmo(int amount) {
            int removed = removeAmmoForTransfer(amount);
            org.espetro.stats.RoundScoring.discardCargo(trackedVehicleId, true, removed);
            return removed;
        }

        public int removeAmmoForTransfer(int amount) {
            int removed = Math.min(amount, ammo);
            ammo -= removed;
            return removed;
        }

        public int addConstruction(int amount) {
            if (!canCarryConstruction) return 0;
            int space = getFreeSpace();
            int added = Math.min(amount, space);
            construction += added;
            return added;
        }

        public int removeConstruction(int amount) {
            int removed = removeConstructionForTransfer(amount);
            org.espetro.stats.RoundScoring.discardCargo(trackedVehicleId, false, removed);
            return removed;
        }

        public int removeConstructionForTransfer(int amount) {
            int removed = Math.min(amount, construction);
            construction -= removed;
            return removed;
        }

        public boolean canAffordAmmo(int amount) { return ammo >= Math.max(0, amount); }

        /** 战斗/普通载具：弹药装满，建材清零。 */
        public void fillAmmo() {
            ammo = maxCapacity;
            construction = 0;
        }

        /** 补给载具：弹药与建材各占一半容量。 */
        public void fillHalf() {
            ammo = maxCapacity / 2;
            if (canCarryConstruction) {
                construction = maxCapacity / 2;
            } else {
                construction = 0;
            }
        }
    }

    public record SupplyStationSnapshot(UUID id, String name, String team, String dimension,
                                        int x, int y, int z) {
    }

    private record PendingInitialVehicle(
        InitialVehicleDeploymentLedger.SlotKey key,
        VehicleConfig.VehicleTypeConfig config,
        @Nullable VehicleConfig.VehicleSlotConfig slot,
        VehicleConfig.DeploymentPointConfig deployment,
        BlockPos spawnPosition,
        long readyAtEpochMs
    ) {
    }

    public record InitialDeploymentStatus(int planned, int spawned, int failed, int pending) {
        public boolean settled() {
            return pending == 0;
        }
    }

    private VehicleManager() {
        INSTANCE = this;
    }

    public static VehicleManager getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new VehicleManager();
        }
        return INSTANCE;
    }

    /**
     * 获取指定编制指定类型的活跃载具数量
     */
    public int getActiveCount(String factionId, String vehicleType) {
        List<UUID> vehicles = findList(factionId, vehicleType);
        return vehicles == null ? 0 : vehicles.size();
    }

    /** Team-scoped count; both sides may select the same formation. */
    public int getActiveCount(String team, String factionId, String vehicleType) {
        int count = 0;
        for (ActiveVehicleData data : activeVehicleData.values()) {
            if (factionId.equals(data.factionId())
                && vehicleType.equals(data.vehicleType())
                && team.equalsIgnoreCase(data.team())) {
                count++;
            }
        }
        return count;
    }

    /**
     * 获取指定编制某类型载具列表
     */
    private List<UUID> getList(String factionId, String vehicleType) {
        return activeVehicles
            .computeIfAbsent(factionId, k -> new HashMap<>())
            .computeIfAbsent(vehicleType, k -> new ArrayList<>());
    }

    @Nullable
    private List<UUID> findList(String factionId, String vehicleType) {
        Map<String, List<UUID>> typeMap = activeVehicles.get(factionId);
        return typeMap != null ? typeMap.get(vehicleType) : null;
    }

    /**
     * 获取冷却剩余毫秒数，0表示无冷却
     */
    public long getCooldownRemaining(String factionId, String vehicleType) {
        return getCooldownRemaining(
            GameStateManager.getTeamFromFactionStatic(factionId), factionId, vehicleType);
    }

    public long getCooldownRemaining(@Nullable String team, String factionId, String vehicleType) {
        // 载具无限刷新模式：对客户端展示与部署校验都视为无冷却。
        if (InfiniteVehicleRespawnManager.isEnabled()) return 0L;
        Map<String, Long> factionCooldowns = cooldowns.get(cooldownOwner(team, factionId));
        Long until = factionCooldowns != null ? factionCooldowns.get(vehicleType) : null;
        if (until == null) return 0;
        return Math.max(0, until - System.currentTimeMillis());
    }

    /**
     * 部署阶段开始时为双方编制各车型写入首次部署冷却。
     * 不生成实体；指挥官随后通过部署面板按冷却召唤。
     */
    public void armInitialDeployCooldowns(@Nullable String attackFaction, String attackTeam,
                                          @Nullable String defendFaction, String defendTeam) {
        armFactionInitialCooldowns(attackFaction, attackTeam);
        armFactionInitialCooldowns(defendFaction, defendTeam);
    }

    private void armFactionInitialCooldowns(@Nullable String factionId, @Nullable String team) {
        if (factionId == null || factionId.isBlank() || team == null) return;
        // 载具无限刷新模式：跳过开局首次部署延时。
        if (InfiniteVehicleRespawnManager.isEnabled()) return;
        Map<String, VehicleConfig.VehicleTypeConfig> types = VehicleConfig.getFactionVehicles(factionId);
        if (types == null || types.isEmpty()) return;
        String owner = cooldownOwner(team, factionId);
        Map<String, Long> map = cooldowns.computeIfAbsent(owner, k -> new HashMap<>());
        Map<String, Integer> delayMap = initialDelaySecondsByOwner.computeIfAbsent(owner,
            k -> new HashMap<>());
        for (Map.Entry<String, VehicleConfig.VehicleTypeConfig> e : types.entrySet()) {
            int delaySec = e.getValue().initialDeployDelaySeconds(team);
            delayMap.put(e.getKey(), delaySec);
            if (delaySec > 0) {
                // 开局刷新延时：战斗正式开始（锚点）后才开始计时，开战前不倒数。
                map.put(e.getKey(), initialDelayReadyAt(delaySec));
            } else {
                map.remove(e.getKey());
            }
        }
        Espetro.LOGGER.info("编制 {} 作为 {} 的首次载具冷却已写入 ({} 种)", factionId, team, types.size());
    }

    /** 开局延时载具就绪时刻：战斗未开始返回无限（不计时）；开战后 = 锚点 + 延时。 */
    private long initialDelayReadyAt(int delaySeconds) {
        if (delaySeconds <= 0) {
            return System.currentTimeMillis();
        }
        long anchor = initialDelayAnchorEpochMs;
        if (anchor <= 0L) {
            return Long.MAX_VALUE;
        }
        return anchor + (long) delaySeconds * 1000L;
    }

    /** 部署成功后启动 respawn 冷却。 */
    private void startRespawnCooldown(String team, String factionId, String vehicleType) {
        startRespawnCooldown(team, factionId, vehicleType, -1);
    }

    /** 部署成功后启动 respawn 冷却；{@code slotIndex >= 0} 时按该槽位的注册表刷新时间计算。 */
    private void startRespawnCooldown(String team, String factionId, String vehicleType, int slotIndex) {
        // 载具无限刷新模式：部署后不进入刷新冷却。
        if (InfiniteVehicleRespawnManager.isEnabled()) return;
        VehicleConfig.VehicleTypeConfig cfg = VehicleConfig.getVehicleConfig(factionId, vehicleType);
        long ms = cfg != null ? slotRespawnMillis(cfg, slotIndex) : 0L;
        if (ms <= 0) {
            Map<String, Long> map = cooldowns.get(cooldownOwner(team, factionId));
            if (map != null) map.remove(vehicleType);
            return;
        }
        cooldowns.computeIfAbsent(cooldownOwner(team, factionId), k -> new HashMap<>())
            .put(vehicleType, System.currentTimeMillis() + ms);
    }

    /** 该槽位的刷新毫秒数；{@code slotIndex < 0} 或槽位缺失时回落到类型级。 */
    private static long slotRespawnMillis(VehicleConfig.VehicleTypeConfig cfg, int slotIndex) {
        if (cfg == null) {
            return 0L;
        }
        if (slotIndex >= 0 && slotIndex < cfg.slots.size()) {
            return cfg.slots.get(slotIndex).respawnMillis();
        }
        return cfg.respawnMillis();
    }

    /** 服务器 tick：处理被摧毁载具的自动刷新。 */
    public void onServerTick() {
        processAutoRespawns();
        processSpawnResends();
    }

    /**
     * 方案 B：登记一个实体，稍后向所有在线玩家重发 spawn 包（1s/3s/10s 各一次）。
     * 客户端对「已存在实体」会替换、对「未注册实体」会补加，因此重发是安全的；
     * 与方案 A（客户端补加）互补：即使 spawn 包在区块未加载时被丢弃，也能补救。
     */
    public void scheduleSpawnResend(Entity entity) {
        if (entity == null || entity.isRemoved()) {
            return;
        }
        ServerLevel level = entity.level() instanceof ServerLevel serverLevel ? serverLevel : null;
        if (level == null) {
            return;
        }
        ArrayDeque<Long> plan = new ArrayDeque<>();
        long now = level.getGameTime();
        for (long delay : SPAWN_RESEND_DELAYS_TICKS) {
            plan.addLast(now + delay);
        }
        spawnResendPlans.put(entity.getId(), plan);
    }

    private void processSpawnResends() {
        if (spawnResendPlans.isEmpty()) {
            return;
        }
        MinecraftServer server = Espetro.getServer();
        if (server == null) {
            return;
        }
        ServerLevel level = org.espetro.mapconfig.BattlefieldContext.requireBattlefield(server);
        if (level == null) {
            return;
        }
        long now = level.getGameTime();
        java.util.Iterator<Map.Entry<Integer, ArrayDeque<Long>>> iterator =
            spawnResendPlans.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, ArrayDeque<Long>> entry = iterator.next();
            ArrayDeque<Long> plan = entry.getValue();
            while (!plan.isEmpty() && plan.peekFirst() <= now) {
                plan.pollFirst();
                Entity entity = level.getEntity(entry.getKey());
                if (entity == null || entity.isRemoved()) {
                    break; // 实体已消失，放弃后续重发
                }
                // 向所有与实体同维度的在线玩家重发 spawn 包
                // （原版客户端同 ID 已存在时替换，不存在时补加）
                var packet = new net.minecraft.network.protocol.game.ClientboundAddEntityPacket(entity);
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    if (player.connection != null
                        && player.serverLevel() == level) {
                        player.connection.send(packet);
                    }
                }
            }
            if (plan.isEmpty()) {
                iterator.remove();
            }
        }
    }

    /** 载具被摧毁后开始刷新计时。 */
    private void scheduleAutoRespawn(String team, String factionId, String vehicleType) {
        scheduleAutoRespawn(team, factionId, vehicleType, -1);
    }

    /** 载具被摧毁后开始刷新计时；{@code slotIndex >= 0} 时按该槽位的注册表刷新时间排队。 */
    private void scheduleAutoRespawn(String team, String factionId, String vehicleType,
                                     int slotIndex) {
        VehicleConfig.VehicleTypeConfig cfg = VehicleConfig.getVehicleConfig(factionId, vehicleType);
        long ms = slotRespawnMillis(cfg, slotIndex);
        // 载具无限刷新模式：忽略刷新时间，下一 tick 就地重新部署。
        long readyAt = InfiniteVehicleRespawnManager.isEnabled()
            ? System.currentTimeMillis()
            : System.currentTimeMillis() + Math.max(0L, ms);
        autoRespawnQueue.computeIfAbsent(
            new RespawnKey(team, factionId, vehicleType, slotIndex), ignored -> new PriorityQueue<>())
            .add(readyAt);
        refreshAutoRespawnCooldown(team, factionId, vehicleType);
        broadcastVehicleInfoToTeam(team);
        Espetro.LOGGER.info("载具已摧毁，自动刷新已排队: {} / {} / {} 槽位{}, delay={}s",
            team, factionId, vehicleType, slotIndex, Math.max(0L, ms) / 1000L);
    }

    private void processAutoRespawns() {
        if (autoRespawnQueue.isEmpty()) return;
        if (org.espetro.team.TeamDisplayNames.isVehicleDisabled()) {
            autoRespawnQueue.clear();
            return;
        }
        GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
        if (phase != GamePhase.DEPLOYING && phase != GamePhase.BATTLE) return;
        MinecraftServer server = Espetro.getServer();
        if (server == null) return;
        ServerLevel level = org.espetro.mapconfig.BattlefieldContext.requireBattlefield(server);
        if (level == null || !org.espetro.mapconfig.BattlefieldContext.isActiveBattlefield(level)) {
            return;
        }

        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<RespawnKey, PriorityQueue<Long>>> iterator =
                 autoRespawnQueue.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<RespawnKey, PriorityQueue<Long>> entry = iterator.next();
            RespawnKey key = entry.getKey();
            PriorityQueue<Long> queue = entry.getValue();
            while (!queue.isEmpty() && queue.peek() <= now) {
                if (!tryAutoRespawn(level, key)) {
                    break;
                }
                queue.poll();
                refreshAutoRespawnCooldown(key.team(), key.factionId(), key.vehicleType());
            }
            if (queue.isEmpty()) {
                iterator.remove();
            }
        }
    }

    private boolean tryAutoRespawn(ServerLevel level, RespawnKey key) {
        String team = key.team();
        String factionId = key.factionId();
        String vehicleType = key.vehicleType();
        VehicleConfig.VehicleTypeConfig cfg = VehicleConfig.getVehicleConfig(factionId, vehicleType);
        if (cfg == null) return false;
        if (getActiveCount(team, factionId, vehicleType) >= cfg.max) return false;

        int wantedSlot = key.slotIndex();
        int slotIndex;
        if (wantedSlot >= 0) {
            // 只补刷新这个槽位自己的那一辆。
            if (countActiveInSlot(team, factionId, vehicleType, wantedSlot) >= cfg.perMaxCount) {
                return false;
            }
            slotIndex = wantedSlot < (cfg.slots.isEmpty() ? 1 : cfg.slots.size())
                ? wantedSlot : -1;
        } else {
            slotIndex = findAvailableSlot(team, factionId, vehicleType, cfg);
        }
        if (slotIndex < 0) return false;
        VehicleConfig.VehicleSlotConfig slot = cfg.slots.isEmpty() ? null : cfg.slots.get(slotIndex);
        VehicleConfig.DeploymentPointConfig deployment =
            resolveSpawnDeployment(cfg, slot, team, slotIndex);
        BlockPos spawnPos = resolveSpawnPosition(deployment);
        if (spawnPos == null) return false;
        if (!level.hasChunkAt(spawnPos)) {
            // Respawn points are commonly unattended by the time a cooldown expires. Force-load
            // this single spawn chunk on demand; otherwise the ready queue can remain stuck forever.
            try {
                level.getChunkAt(spawnPos);
            } catch (RuntimeException e) {
                Espetro.LOGGER.warn("载具自动刷新无法加载出生区块: {} / {} / {} at {}",
                    team, factionId, vehicleType, spawnPos, e);
                return false;
            }
        }

        Entity vehicle = createVehicleEntity(level, vehicleType, spawnPos, factionId, cfg,
            slot, deployment != null ? deployment.yaw : 0f);
        if (vehicle == null) return false;
        if (!level.addFreshEntity(vehicle)) {
            vehicle.discard();
            return false;
        }
        trackVehicle(vehicle, factionId, vehicleType, slotIndex, team, false);
        broadcastVehicleInfoToTeam(team);
        // 方案 B：稍后重发 spawn 包，兜底客户端区块未就绪导致的丢失
        scheduleSpawnResend(vehicle);
        Espetro.LOGGER.info("载具自动刷新: {} / {} / {} at {}", team, factionId, vehicleType, spawnPos);
        return true;
    }

    /**
     * 把类型级冷却映射到「该类型所有待刷新槽位中最早到期的那个」，
     * 这样部署面板显示的是最快可再部署的时间。
     */
    private void refreshAutoRespawnCooldown(String team, String factionId, String vehicleType) {
        Map<String, Long> map = cooldowns.computeIfAbsent(
            cooldownOwner(team, factionId), ignored -> new HashMap<>());
        Long earliest = null;
        for (Map.Entry<RespawnKey, PriorityQueue<Long>> entry : autoRespawnQueue.entrySet()) {
            RespawnKey key = entry.getKey();
            if (!vehicleType.equals(key.vehicleType())
                || !factionId.equals(key.factionId())
                || !team.equalsIgnoreCase(key.team())) {
                continue;
            }
            Long head = entry.getValue().peek();
            if (head != null && (earliest == null || head < earliest)) {
                earliest = head;
            }
        }
        if (earliest == null) {
            map.remove(vehicleType);
        } else {
            map.put(vehicleType, earliest);
        }
    }

    /** 某槽位当前在场数量。 */
    private int countActiveInSlot(String team, String factionId, String vehicleType, int slotIndex) {
        int count = 0;
        for (ActiveVehicleData data : activeVehicleData.values()) {
            if (factionId.equals(data.factionId())
                && vehicleType.equals(data.vehicleType())
                && team.equalsIgnoreCase(data.team())
                && data.slotIndex() == slotIndex) {
                count++;
            }
        }
        return count;
    }

    /** 向本队所有在线玩家推送载具信息快照（用于信息界面实时刷新）。 */
    private void broadcastVehicleInfoToTeam(String team) {
        MinecraftServer server = Espetro.getServer();
        if (server == null || team == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!team.equals(Espetro.getPlayerTeam(player))) continue;
            String factionId = ClassCountManager.getInstance().getPlayerFaction(player.getUUID());
            if (factionId != null) {
                org.espetro.network.NetworkManager.syncVehicleDeployScreen(player, factionId);
            }
        }
    }

    private static String cooldownOwner(@Nullable String team, String factionId) {
        String normalized = team == null ? "UNKNOWN" : team.trim().toUpperCase(Locale.ROOT);
        return normalized + "|" + factionId;
    }

    // ========== 管理员载具指令支撑（服务端） ==========

    /** 强制刷新指令结果。 */
    public record ForceRefreshResult(boolean success, String message) {
        static ForceRefreshResult ok(String message) {
            return new ForceRefreshResult(true, message);
        }

        static ForceRefreshResult fail(String message) {
            return new ForceRefreshResult(false, message);
        }

        public String errorMessage() {
            return message;
        }
    }

    /**
     * 无限刷新模式切换：开启时立刻清空刷新冷却，并把已排队的刷新提前到当前时刻；
     * 随后向所有在场玩家重发载具面板，避免界面还显示旧冷却。
     */
    public void onInfiniteModeChanged(boolean enabled) {
        if (enabled) {
            cooldowns.clear();
            long now = System.currentTimeMillis();
            for (PriorityQueue<Long> queue : autoRespawnQueue.values()) {
                queue.clear();
                queue.add(now);
            }
        }
        broadcastVehicleInfoToAll();
    }

    /** 向所有在线且有编制的玩家重发载具信息与职业列表（模式切换时刷新界面）。 */
    private void broadcastVehicleInfoToAll() {
        MinecraftServer server = Espetro.getServer();
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            String factionId = ClassCountManager.getInstance().getPlayerFaction(player.getUUID());
            if (factionId == null || factionId.isBlank()) continue;
            org.espetro.network.NetworkManager.syncVehicleDeployScreen(player, factionId);
            org.espetro.network.NetworkManager.sendVehicleClassSelect(player, factionId);
        }
    }

    /**
     * 强制刷新一辆指定载具到车位（管理员指令，服务端执行）。
     *
     * <p>槽位空着时按正常部署处理并登记刷新队列；车位已满或数量已达编制上限时仍然生成，
     * 但记为「额外载具」——击毁后不会自动重新刷新。{@code replace=true} 时先移除同槽位
     * 的额外载具再加新的，用于避免无限堆叠。</p>
     *
     * @param requestedSlot 1 基槽位；0 = 自动选择第一个未满槽位
     * @return 结果（成功消息或错误消息）
     */
    public ForceRefreshResult forceRefreshVehicle(@Nullable String team, @Nullable String factionId,
                                                  String vehicleType, int requestedSlot,
                                                  boolean replace, @Nullable String actor) {
        if (team == null || team.isBlank() || factionId == null || factionId.isBlank()) {
            return ForceRefreshResult.fail("§c无法确定攻守阵营或编制，请先选择编制！");
        }
        if (vehicleType == null || vehicleType.isBlank()) {
            return ForceRefreshResult.fail("§c请指定要强制刷新的载具类型！");
        }
        if (org.espetro.team.TeamDisplayNames.isVehicleDisabled()) {
            return ForceRefreshResult.fail("§c火力侦察（SEED）模式禁用所有载具！");
        }
        GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
        if (phase != GamePhase.DEPLOYING && phase != GamePhase.BATTLE) {
            return ForceRefreshResult.fail("§c只能在部署或战斗阶段强制刷新载具！");
        }
        MinecraftServer server = Espetro.getServer();
        if (server == null) {
            return ForceRefreshResult.fail("§c服务器未就绪！");
        }
        ServerLevel level = org.espetro.mapconfig.BattlefieldContext.requireBattlefield(server);
        if (level == null || !org.espetro.mapconfig.BattlefieldContext.isActiveBattlefield(level)) {
            return ForceRefreshResult.fail("§c当前没有进行中的战场！");
        }
        VehicleConfig.VehicleTypeConfig cfg = VehicleConfig.getVehicleConfig(factionId, vehicleType);
        if (cfg == null) {
            return ForceRefreshResult.fail("§c该编制没有载具类型：" + vehicleType);
        }
        String normalizedTeam = team.trim().toUpperCase(Locale.ROOT);
        int slotCount = cfg.slots.isEmpty() ? 1 : cfg.slots.size();
        int[] slotCounts = new int[slotCount];
        for (int i = 0; i < slotCount; i++) {
            slotCounts[i] = countActiveInSlot(normalizedTeam, factionId, vehicleType, i);
        }
        int totalActive = getActiveCount(normalizedTeam, factionId, vehicleType);
        VehicleForceRefreshPlanner.Plan plan = VehicleForceRefreshPlanner.plan(
            slotCount, cfg.perMaxCount, cfg.max, totalActive, slotCounts, requestedSlot);
        if (!plan.valid()) {
            return ForceRefreshResult.fail("§c" + plan.error());
        }
        int slotIndex = plan.slotIndex();
        if (replace) {
            int removed = removeForcedExtrasInSlot(normalizedTeam, factionId, vehicleType,
                slotIndex, server);
            if (removed > 0) {
                Espetro.LOGGER.info("[载具强制刷新] 先移除 {} 辆同槽位额外载具", removed);
            }
        }
        VehicleConfig.VehicleSlotConfig slot = cfg.slots.isEmpty() ? null
            : cfg.slots.get(Math.min(slotIndex, cfg.slots.size() - 1));
        VehicleConfig.DeploymentPointConfig deployment =
            resolveSpawnDeployment(cfg, slot, normalizedTeam, slotIndex);
        BlockPos spawnPos = resolveSpawnPosition(deployment);
        if (deployment == null || spawnPos == null) {
            return ForceRefreshResult.fail(
                "§c该载具未在编制 JSON 中配置当前阵营的 deployment.<team>.position 坐标！");
        }
        if (!level.hasChunkAt(spawnPos)) {
            try {
                level.getChunkAt(spawnPos);
            } catch (Exception e) {
                return ForceRefreshResult.fail("§c载具刷新区块加载失败：" + e.getMessage());
            }
        }
        Entity entity = createVehicleEntity(level, vehicleType, spawnPos, factionId, cfg, slot,
            deployment.yaw);
        if (entity == null) {
            return ForceRefreshResult.fail("§c创建载具实体失败！");
        }
        if (!level.addFreshEntity(entity)) {
            entity.discard();
            return ForceRefreshResult.fail("§c载具实体未能加入战场！");
        }
        trackVehicle(entity, factionId, vehicleType, slotIndex, normalizedTeam, false);
        if (plan.extra()) {
            forcedExtraVehicles.add(entity.getUUID());
        }
        // 若该槽位原本有排队中的自动刷新（击毁后尚未刷出），先消费一条，避免重复刷出。
        consumeQueuedRespawn(normalizedTeam, factionId, vehicleType, slotIndex);
        broadcastVehicleInfoToTeam(normalizedTeam);
        scheduleSpawnResend(entity);
        String who = actor == null || actor.isBlank() ? "控制台" : actor;
        Espetro.LOGGER.info("[载具强制刷新] {} 刷新 {} / {} / {} 槽位{}（额外={}）位置 {}",
            who, normalizedTeam, factionId, vehicleType, slotIndex, plan.extra(), spawnPos);
        return ForceRefreshResult.ok("§a已强制刷新 " + getDisplayName(factionId, vehicleType)
            + "§a（" + normalizedTeam + " / " + factionId + "）槽位 " + (slotIndex + 1)
            + (plan.extra() ? " §d[额外载具，击毁后不自动刷新]" : "")
            + " §7位置: " + spawnPos.getX() + ", " + spawnPos.getY() + ", " + spawnPos.getZ());
    }

    /** 移除某槽位上由强制刷新产生的额外载具实体（不含正常编制载具）。 */
    private int removeForcedExtrasInSlot(String team, String factionId, String vehicleType,
                                         int slotIndex, MinecraftServer server) {
        List<UUID> targets = new ArrayList<>();
        for (Map.Entry<UUID, ActiveVehicleData> entry : activeVehicleData.entrySet()) {
            ActiveVehicleData data = entry.getValue();
            if (forcedExtraVehicles.contains(entry.getKey())
                && factionId.equals(data.factionId())
                && vehicleType.equals(data.vehicleType())
                && team.equalsIgnoreCase(data.team())
                && data.slotIndex() == slotIndex) {
                targets.add(entry.getKey());
            }
        }
        int removed = 0;
        for (UUID id : targets) {
            Entity entity = findEntity(server, id);
            if (entity != null && !entity.isRemoved()) {
                entity.discard();
            }
            removeTrackedVehicle(id);
            removed++;
        }
        return removed;
    }

    /** 强制刷新后消费同槽位一条排队中的自动刷新记录，避免它稍后又刷出一辆。 */
    private void consumeQueuedRespawn(String team, String factionId, String vehicleType,
                                      int slotIndex) {
        RespawnKey key = new RespawnKey(team, factionId, vehicleType, slotIndex);
        PriorityQueue<Long> queue = autoRespawnQueue.get(key);
        if (queue == null || queue.isEmpty()) {
            return;
        }
        queue.poll();
        if (queue.isEmpty()) {
            autoRespawnQueue.remove(key);
        }
        refreshAutoRespawnCooldown(team, factionId, vehicleType);
    }

    /**
     * 指挥官部署载具
     * @return null 表示成功，否则返回错误消息
     */
    @Nullable
    public String deployVehicle(ServerPlayer commander, String vehicleType) {
        if (commander == null) {
            return "§c无效的部署者！";
        }
        if (org.espetro.team.TeamDisplayNames.isVehicleDisabled()) {
            return "§c火力侦察（SEED）模式禁用所有载具！";
        }
        GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
        if (phase != GamePhase.DEPLOYING && phase != GamePhase.BATTLE) {
            return "§c只能在部署或战斗阶段部署载具！";
        }
        if (!org.espetro.mapconfig.BattlefieldContext.isActiveBattlefield(commander.serverLevel())) {
            return "§c你不在当前战场维度！";
        }
        if (!org.espetro.team.VoteManager.getInstance().isCommander(commander.getUUID())) {
            return "§c只有当前指挥官可以部署载具！";
        }
        // 获取指挥官编制
        String factionId = ClassCountManager.getInstance().getPlayerFaction(commander.getUUID());
        if (factionId == null) {
            return "§c你没有选择编制！";
        }

        String team = Espetro.getPlayerTeam(commander);
        if (team == null) {
            return "§c无法确定你所在的攻守阵营！";
        }

        // 检查编制是否配置了该载具
        VehicleConfig.VehicleTypeConfig cfg = VehicleConfig.getVehicleConfig(factionId, vehicleType);
        if (cfg == null) {
            return "§c当前编制不支持部署此载具类型！";
        }

        // 首发延迟到期后仍可能正在异步加载出生区块。此时禁止手动插队，避免
        // 自动首发与指挥官部署在同一个槽位重复生成。
        if (hasPendingInitialVehicle(team, factionId, vehicleType)) {
            return "§e该类型首批载具正在自动部署，请稍候！";
        }

        // 检查部署上限
        int current = getActiveCount(team, factionId, vehicleType);
        if (current >= cfg.max) {
            return "§c" + getDisplayName(factionId, vehicleType) + " 已达到部署上限！(" + current + "/" + cfg.max + ")";
        }

        // 检查冷却
        long cooldownRemaining = getCooldownRemaining(team, factionId, vehicleType);
        if (cooldownRemaining > 0) {
            if (initialDelayAnchorEpochMs <= 0L) {
                return "§e" + getDisplayName(factionId, vehicleType)
                    + " 的开局刷新延时将在战斗开始后开始计时。";
            }
            long seconds = cooldownRemaining / 1000;
            return "§c" + getDisplayName(factionId, vehicleType) + " 刷新冷却中！剩余 " + seconds + " 秒。";
        }

        int slotIndex = findAvailableSlot(team, factionId, vehicleType, cfg);
        if (slotIndex < 0) {
            return "§c" + getDisplayName(factionId, vehicleType) + " 的每个载具槽位均已达到上限！";
        }
        ServerLevel level = resolveDeployLevel(commander);
        VehicleConfig.VehicleSlotConfig slot = cfg.slots.isEmpty() ? null : cfg.slots.get(slotIndex);
        VehicleConfig.DeploymentPointConfig deployment =
            resolveSpawnDeployment(cfg, slot, team, slotIndex);
        BlockPos spawnPos = resolveSpawnPosition(deployment);
        if (spawnPos == null) {
            return "§c该载具未在编制 JSON 中配置当前阵营的 deployment." + team + ".position 坐标！";
        }
        if (!level.hasChunkAt(spawnPos)) {
            return "§c载具部署区块尚未完成预载，请稍后重试！";
        }

        // 创建载具实体
        Entity vehicleEntity = createVehicleEntity(level, vehicleType, spawnPos, factionId, cfg,
            slot, deployment.yaw);
        if (vehicleEntity == null) {
            return "§c创建载具实体失败！";
        }

        if (!level.addFreshEntity(vehicleEntity)) {
            vehicleEntity.discard();
            return "§c载具实体未能加入战场！";
        }

        // 记录
        trackVehicle(vehicleEntity, factionId, vehicleType, slotIndex, team, false);

        // 部署成功后启动刷新冷却（按被部署槽位的注册表刷新时间）
        startRespawnCooldown(team, factionId, vehicleType, slotIndex);

        commander.sendSystemMessage(Component.literal(
            "§a已部署 " + getDisplayName(factionId, vehicleType) + " §a！(" + (current + 1) + "/" + cfg.max + ") §7位置: " +
            spawnPos.getX() + " " + spawnPos.getY() + " " + spawnPos.getZ()));

        Espetro.LOGGER.info("指挥官 {} 部署载具: {} (队伍: {}, 编制: {}, 位置: {})",
            commander.getName().getString(), vehicleType, team, factionId, spawnPos);

        // 事件驱动刷新载具面板（冷却/在场数），不强制客户端关屏
        org.espetro.network.NetworkManager.syncVehicleDeployScreen(commander, factionId);
        return null;
    }

    /**
     * 为本局安排首批载具。每个 {@code entity} 配置槽位安排一辆，同一回合重复
     * 调用不会重复安排。载具达到类型配置的首次部署时间后，才会进入有界异步
     * 区块加载队列，避免为较长延迟长期强加载出生区块。
     *
     * @return 本次新安排的槽位数量
     */
    public int prepareInitialVehicles(String factionId, String team, ServerLevel level) {
        return prepareInitialVehicles(factionId, team, level, System.currentTimeMillis());
    }

    public int prepareInitialVehicles(String factionId, String team, ServerLevel level,
                                      long deploymentStartedAtEpochMs) {
        if (level == null || factionId == null || factionId.isBlank()) {
            return 0;
        }
        String normalizedTeam = team == null ? "" : team.trim().toUpperCase(Locale.ROOT);
        if (!"ATTACK".equals(normalizedTeam) && !"DEFEND".equals(normalizedTeam)) {
            Espetro.LOGGER.warn("拒绝准备未知阵营的初始载具: faction={}, team={}",
                factionId, team);
            return 0;
        }
        if (initialDeploymentLevel != null && initialDeploymentLevel != level) {
            Espetro.LOGGER.error("拒绝跨维度混合初始载具队列: existing={}, requested={}",
                initialDeploymentLevel.dimension().location(), level.dimension().location());
            return 0;
        }
        initialDeploymentLevel = level;
        if (org.espetro.team.TeamDisplayNames.isVehicleDisabled()) {
            Espetro.LOGGER.info("火力侦察（SEED）模式跳过初始载具部署: team={}, faction={}",
                normalizedTeam, factionId);
            return 0;
        }

        Map<String, VehicleConfig.VehicleTypeConfig> configs = VehicleConfig.getFactionVehicles(factionId);
        if (configs.isEmpty()) {
            return 0;
        }

        int scheduled = 0;
        for (Map.Entry<String, VehicleConfig.VehicleTypeConfig> entry : configs.entrySet()) {
            String vehicleType = entry.getKey();
            VehicleConfig.VehicleTypeConfig cfg = entry.getValue();
            int initialDelaySec = cfg.initialDeployDelaySeconds(normalizedTeam);
            // 开局刷新延时（>0）：战斗正式开始前只登记不计时（readyAt=MAX 排队），
            // 开战瞬间由 onBattleStarted() 统一按「开战时刻 + 延时」落锚；
            // 零延时载具维持现状：布防阶段开始即可自动刷新。
            long readyAtEpochMs = initialDelaySec > 0
                ? initialDelayReadyAt(initialDelaySec)
                : computeInitialReadyAt(deploymentStartedAtEpochMs, initialDelaySec);

            int slotCount = cfg.slots.isEmpty() ? 1 : cfg.slots.size();
            for (int slotIndex = 0; slotIndex < slotCount; slotIndex++) {
                InitialVehicleDeploymentLedger.SlotKey key =
                    new InitialVehicleDeploymentLedger.SlotKey(
                        factionId, vehicleType, slotIndex, normalizedTeam);
                if (!initialDeploymentLedger.claim(key)) {
                    continue;
                }
                scheduled++;
                initialVehiclesPlanned++;
                initialDeploymentCompletionLogged = false;

                VehicleConfig.VehicleSlotConfig slot =
                    cfg.slots.isEmpty() ? null : cfg.slots.get(slotIndex);
                VehicleConfig.DeploymentPointConfig deployment =
                    slot != null ? slot.forTeam(normalizedTeam)
                        : resolveDeploymentPoint(cfg, normalizedTeam);
                BlockPos spawnPos = resolveSpawnPosition(deployment);
                if (spawnPos == null) {
                    Espetro.LOGGER.warn("初始载具预部署失败: {} / {} 槽位{}缺少 {} 坐标",
                        factionId, vehicleType, slotIndex, normalizedTeam);
                    initialVehiclesFailed++;
                    continue;
                }

                PendingInitialVehicle pending = new PendingInitialVehicle(
                    key, cfg, slot, deployment, spawnPos.immutable(), readyAtEpochMs);
                delayedInitialVehicles.add(pending);
            }
        }

        processInitialVehicleDeployments();
        return scheduled;
    }

    /**
     * 布防阶段入口：启用自动首发计时。零延迟载具立即进入异步区块加载队列，
     * 其余载具在各自到期后再加载并生成。该操作幂等。
     *
     * @return 本次调用中立即生成的载具数量
     */
    public int activateInitialVehicleDeployment() {
        int before = initialVehiclesSpawned;
        initialDeploymentActive = true;
        // 方案 C：开局计时不立即开始，而是等所有已选队玩家进入战场后才开始
        // 5 秒倒计时，给客户端留出战场区块加载窗口（见 drainInitialSpawnQueue）。
        initialSpawnArming = true;
        if (initialDeploymentLevel != null) {
            initialSpawnArmStartedTick = initialDeploymentLevel.getGameTime();
        }
        nextInitialSpawnTick = -1;
        for (ChunkPos chunk : new ArrayList<>(readyInitialChunks)) {
            spawnInitialVehiclesInChunk(chunk);
        }
        processInitialVehicleDeployments();
        logInitialDeploymentCompletionIfReady();
        return initialVehiclesSpawned - before;
    }

    /**
     * 战斗正式开始（BATTLE 阶段）时由游戏状态机调用：
     * 为有开局刷新延时的首发载具统一落锚——计时从此刻起算（开战前只登记不计时），
     * 并把已到期的延时载具送入区块加载/自动生成流程。
     */
    public void onBattleStarted() {
        if (initialDelayAnchorEpochMs > 0L) {
            return;
        }
        long anchor = System.currentTimeMillis();
        initialDelayAnchorEpochMs = anchor;
        Espetro.LOGGER.info("战斗开始：开局延时载具计时锚点已设置 (anchor={})", anchor);

        // 冷却截止时刻落锚：各车行冷却 = 开战时刻 + 延时
        for (Map.Entry<String, Map<String, Integer>> ownerEntry
                : initialDelaySecondsByOwner.entrySet()) {
            Map<String, Long> map = cooldowns.get(ownerEntry.getKey());
            if (map == null) {
                continue;
            }
            for (Map.Entry<String, Integer> typeEntry : ownerEntry.getValue().entrySet()) {
                int delaySec = typeEntry.getValue();
                if (delaySec > 0) {
                    map.put(typeEntry.getKey(), anchor + (long) delaySec * 1000L);
                } else {
                    map.remove(typeEntry.getKey());
                }
            }
        }

        // 自动首发队列重排：开战前 readyAt=MAX 的延时项，按「开战时刻 + 延时」重算，
        // 已到期的立即送入生成流程。
        int rearmed = 0;
        if (!delayedInitialVehicles.isEmpty()) {
            java.util.List<PendingInitialVehicle> pending = new java.util.ArrayList<>();
            while (!delayedInitialVehicles.isEmpty()) {
                pending.add(delayedInitialVehicles.poll());
            }
            for (PendingInitialVehicle item : pending) {
                InitialVehicleDeploymentLedger.SlotKey key = item.key();
                VehicleConfig.VehicleTypeConfig cfg = item.config();
                int delaySec = cfg.initialDeployDelaySeconds(key.team());
                if (delaySec > 0) {
                    long ready = anchor + (long) delaySec * 1000L;
                    item = new PendingInitialVehicle(key, cfg, item.slot(), item.deployment(),
                        item.spawnPosition(), ready);
                    rearmed++;
                }
                delayedInitialVehicles.add(item);
            }
        }
        if (rearmed > 0) {
            Espetro.LOGGER.info("已按开战时刻重排 {} 辆延时首发载具", rearmed);
            processInitialVehicleDeployments();
        }
    }

    /**
     * 兼容旧调用：安排指定编制后立即允许首批载具生成。
     */
    public int deployInitialVehicles(String factionId, String team, ServerLevel level) {
        int scheduled = prepareInitialVehicles(factionId, team, level);
        activateInitialVehicleDeployment();
        return scheduled;
    }

    /**
     * 每 tick 只启动少量区块 future；无首批载具任务时为空操作。
     */
    public void processInitialVehicleDeployments() {
        ServerLevel level = initialDeploymentLevel;
        if (level == null) {
            return;
        }

        if (initialDeploymentActive) {
            long now = System.currentTimeMillis();
            while (!delayedInitialVehicles.isEmpty()
                && delayedInitialVehicles.peek().readyAtEpochMs() <= now) {
                stageDueInitialVehicle(delayedInitialVehicles.poll());
            }
        }

        int started = 0;
        while (started < INITIAL_CHUNKS_STARTED_PER_TICK
            && initialChunksInFlight < INITIAL_CHUNKS_MAX_IN_FLIGHT
            && !pendingInitialChunks.isEmpty()) {
            ChunkPos chunk = pendingInitialChunks.poll();
            if (!initialVehiclesByChunk.containsKey(chunk)) {
                continue;
            }
            started++;
            initialChunksInFlight++;
            long generation = initialDeploymentGeneration;
            ticketedInitialChunks.add(chunk);
            level.getChunkSource().addRegionTicket(
                TicketType.PORTAL, chunk, 1, chunk.getWorldPosition());
            level.getChunkSource()
                .getChunkFuture(chunk.x, chunk.z, ChunkStatus.FULL, true)
                .whenComplete((loaded, error) -> level.getServer().execute(() -> {
                    if (generation != initialDeploymentGeneration) {
                        return;
                    }
                    initialChunksInFlight--;
                    boolean available = error == null
                        && loaded != null
                        && loaded.left().isPresent();
                    if (!available) {
                        List<PendingInitialVehicle> failed =
                            initialVehiclesByChunk.remove(chunk);
                        readyInitialChunks.remove(chunk);
                        int failedCount = failed == null ? 0 : failed.size();
                        initialVehiclesFailed += failedCount;
                        Espetro.LOGGER.error(
                            "初始载具出生区块加载失败: chunk={}, vehicles={}, reason={}",
                            chunk, failedCount,
                            error == null ? "区块 future 未返回 FULL 区块" : error.getMessage());
                        releaseInitialChunkTicket(level, chunk);
                    } else if (initialDeploymentActive) {
                        spawnInitialVehiclesInChunk(chunk);
                    } else {
                        // 编制揭示期只预热；保留临时 ticket 到布防阶段入口。
                        readyInitialChunks.add(chunk);
                    }
                    processInitialVehicleDeployments();
                    logInitialDeploymentCompletionIfReady();
                }));
        }
        // 等玩家进入战场后再放置部署点弹药箱/主重生点补给站（与载具同条件）。
        processDeferredSupplyPlacement(level);
        // 每秒从刷新队列弹出一辆生成（开局 5 秒后开始）。
        drainInitialSpawnQueue(level);
        logInitialDeploymentCompletionIfReady();
    }

    public InitialDeploymentStatus getInitialDeploymentStatus() {
        int pending = delayedInitialVehicles.size()
            + initialVehiclesByChunk.values().stream().mapToInt(List::size).sum()
            + initialSpawnQueue.size();
        return new InitialDeploymentStatus(
            initialVehiclesPlanned, initialVehiclesSpawned, initialVehiclesFailed, pending);
    }

    public boolean isInitialVehicleDeploymentSettled() {
        return initialDeploymentActive
            && delayedInitialVehicles.isEmpty()
            && pendingInitialChunks.isEmpty()
            && initialChunksInFlight == 0
            && initialVehiclesByChunk.isEmpty()
            && initialSpawnQueue.isEmpty();
    }

    private void spawnInitialVehiclesInChunk(ChunkPos chunk) {
        ServerLevel level = initialDeploymentLevel;
        if (level == null) {
            return;
        }
        List<PendingInitialVehicle> vehicles = initialVehiclesByChunk.remove(chunk);
        readyInitialChunks.remove(chunk);
        if (vehicles == null) {
            releaseInitialChunkTicket(level, chunk);
            return;
        }

        // 同一出生区块的多辆载具随机打乱后排入刷新队列，由调度器每秒生成一辆，
        // 避免开局瞬间批量生成导致客户端区块未加载而丢失实体。
        Collections.shuffle(vehicles);
        initialSpawnQueue.addAll(vehicles);
        Espetro.LOGGER.info(
            "初始载具出生区块已就绪: chunk={}, 入队{}辆, 队列{}辆",
            chunk, vehicles.size(), initialSpawnQueue.size());
        releaseInitialChunkTicket(level, chunk);
    }

    /**
     * 战场地图就绪后调用：部署点弹药箱与主重生点补给站延迟到玩家进入战场后再放置，
     * 与初始载具刷新队列同条件（避免生成时客户端区块未加载导致实体丢失）。
     */
    public void scheduleDeferredSupplyPlacement() {
        deferredSupplyPlacementPending = true;
        deferredSupplyPlacementArmed = false;
        deferredSupplyPlacementDone = false;
        deferredSupplyRetryCount = 0;
        deferredSupplyNextAttemptTick = 0L;
    }

    /**
     * 每 tick 由 {@link #processInitialVehicleDeployments()} 调用。
     *
     * <p>首次尝试仍然等「所有已选队玩家进入战场（或超时兜底）」；此后若未能全部放满
     * （例如目标区块当时未加载），按 {@link #DEFERRED_SUPPLY_RETRY_INTERVAL_TICKS} 重试，
     * 直到弹药箱与补给站都放满或达到 {@link #DEFERRED_SUPPLY_MAX_RETRIES} 上限（修 B）。</p>
     */
    private void processDeferredSupplyPlacement(ServerLevel level) {
        if (!deferredSupplyPlacementPending || !initialDeploymentActive
            || deferredSupplyPlacementDone) {
            return;
        }
        long tick = level.getGameTime();
        if (!deferredSupplyPlacementArmed) {
            if (initialSpawnArming && !allAssignedPlayersInBattlefield(level)) {
                long waited = tick - initialSpawnArmStartedTick;
                if (waited < INITIAL_SPAWN_ARM_TIMEOUT_TICKS) {
                    return; // 还有已选队玩家未进入战场，继续等待
                }
                Espetro.LOGGER.warn(
                    "等待玩家进入战场超时({}s)，强制放置部署点弹药箱/补给站",
                    waited / 20L);
            }
            deferredSupplyPlacementArmed = true;
            deferredSupplyNextAttemptTick = tick;
        }
        if (tick < deferredSupplyNextAttemptTick) {
            return;
        }

        int expected = 0;
        for (String team : new String[]{"ATTACK", "DEFEND"}) {
            expected += SpawnPointConfig.getSpawnPoints(team).size();
        }
        if (expected <= 0) {
            expected = 2;
        }

        int deployStations = 0;
        try {
            deployStations = org.espetro.logistics.DeploySupplyStationPlacer
                .placeAtSpawnPoints(level);
            Espetro.LOGGER.info("原部署点无限弹药箱: {} 个", deployStations);
        } catch (Exception e) {
            Espetro.LOGGER.error("预放原部署点无限弹药箱失败", e);
        }
        boolean vehiclesDisabled = org.espetro.team.TeamDisplayNames.isVehicleDisabled();
        int mainBaseStations = 0;
        if (!vehiclesDisabled) {
            try {
                mainBaseStations = spawnMainBaseSupplyStations(level);
                Espetro.LOGGER.info("主重生点弹药补给站: {} 个", mainBaseStations);
            } catch (Exception e) {
                Espetro.LOGGER.error("生成主重生点弹药补给站失败", e);
            }
        }

        if (deployStations >= expected && (vehiclesDisabled || mainBaseStations >= expected)) {
            deferredSupplyPlacementDone = true;
            deferredSupplyPlacementPending = false;
            Espetro.LOGGER.info("部署点弹药箱/主重生点补给站放置完成: 弹药箱 {} 个, 补给站 {} 个",
                deployStations, mainBaseStations);
            return;
        }
        deferredSupplyRetryCount++;
        if (deferredSupplyRetryCount >= DEFERRED_SUPPLY_MAX_RETRIES) {
            Espetro.LOGGER.warn(
                "部署点弹药箱/主重生点补给站重试 {} 次仍未放满（弹药箱 {}/{}，补给站 {}/{}），放弃",
                deferredSupplyRetryCount, deployStations, expected, mainBaseStations, expected);
            deferredSupplyPlacementPending = false;
            return;
        }
        if (deferredSupplyRetryCount <= 3 || deferredSupplyRetryCount % 30 == 0) {
            Espetro.LOGGER.warn(
                "部署点弹药箱/主重生点补给站未放满（弹药箱 {}/{}，补给站 {}/{}），{} tick 后第 {} 次重试",
                deployStations, expected, mainBaseStations, expected,
                DEFERRED_SUPPLY_RETRY_INTERVAL_TICKS, deferredSupplyRetryCount + 1);
        }
        deferredSupplyNextAttemptTick = tick + DEFERRED_SUPPLY_RETRY_INTERVAL_TICKS;
    }

    /**
     * 玩家部署完成（选点落地/复活）后调用：向该玩家重发所有活跃载具与补给站的
     * spawn 包 + 绝对位置 + 全量数据，确保客户端与服务端同步。
     * 客户端对「已存在实体」会替换、对「未注册实体」会补加，因此幂等安全。
     */
    public void resyncVehiclesForPlayer(ServerPlayer player) {
        if (player == null || player.connection == null) {
            return;
        }
        ServerLevel level = player.serverLevel();
        if (level == null || level.isClientSide()) {
            return;
        }
        ResourceKey<Level> dimension = level.dimension();
        int sent = 0;
        // 活跃载具
        for (UUID id : new ArrayList<>(activeVehicleIds)) {
            Entity entity = level.getEntity(id);
            if (entity == null || entity.isRemoved()) {
                continue;
            }
            ActiveVehicleData data = activeVehicleData.get(id);
            if (data != null && !data.dimension().equals(dimension)) {
                continue; // 只同步本维度实体
            }
            sendFullEntityResync(player, entity);
            sent++;
        }
        // 补给站实体（载具坑/主重生点预放的 Dragonrise 弹药补给站）
        for (UUID id : new ArrayList<>(mappedSupplyStations.keySet())) {
            Entity entity = level.getEntity(id);
            if (entity == null || entity.isRemoved()) {
                continue;
            }
            sendFullEntityResync(player, entity);
            sent++;
        }
        // 每次部署每个玩家都会走到这里，属正常流程，用 debug 免得刷日志。
        Espetro.LOGGER.debug("部署完成载具双端同步: {} 向 {} 重发 {} 个实体",
            dimension.location(), player.getName().getString(), sent);
    }

    /** 向单个玩家重发实体 spawn 包 + teleport + 实体数据（全量权威状态）。 */
    private static void sendFullEntityResync(ServerPlayer player, Entity entity) {
        if (player == null || player.connection == null || entity == null) {
            return;
        }
        player.connection.send(
            new net.minecraft.network.protocol.game.ClientboundAddEntityPacket(entity));
        player.connection.send(
            new net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket(entity));
        java.util.List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> data =
            entity.getEntityData().getNonDefaultValues();
        player.connection.send(
            new net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket(
                entity.getId(), data == null ? java.util.List.of() : data));
    }

    /**
     * 每 tick 由 {@link #processInitialVehicleDeployments()} 调用：
     * 等所有已选队玩家进入战场后，5 秒开始，每秒从刷新队列弹出一辆生成。
     */
    private void drainInitialSpawnQueue(ServerLevel level) {
        if (!initialDeploymentActive || initialSpawnQueue.isEmpty()) {
            return;
        }
        long tick = level.getGameTime();
        if (nextInitialSpawnTick < 0) {
            // 方案 C：开局计时从「所有已选队玩家进入战场」之后才开始。
            // 玩家进入战场（服务端视角的维度切换）通常早于其客户端区块加载完成，
            // 以此为起点再等 5 秒，可显著降低生成时客户端区块未就绪的概率。
            if (initialSpawnArming && !allAssignedPlayersInBattlefield(level)) {
                long waited = tick - initialSpawnArmStartedTick;
                if (waited < INITIAL_SPAWN_ARM_TIMEOUT_TICKS) {
                    return; // 还有已选队玩家未进入战场，继续等待
                }
                // 超时兜底：个别玩家长期不进入战场时强制启动，避免队列卡死。
                Espetro.LOGGER.warn(
                    "等待玩家进入战场超时({}s)，强制启动初始载具刷新队列",
                    waited / 20L);
            }
            initialSpawnArming = false;
            nextInitialSpawnTick = tick + INITIAL_SPAWN_FIRST_DELAY_TICKS;
            Espetro.LOGGER.info(
                "初始载具刷新队列启动: 5秒后开始每秒一辆 (tick={}, 队列{}辆)",
                tick, initialSpawnQueue.size());
        }
        if (tick < nextInitialSpawnTick) {
            return;
        }
        PendingInitialVehicle pending = initialSpawnQueue.pollFirst();
        if (pending == null) {
            return;
        }
        spawnSingleInitialVehicle(level, pending);
        // 成功生成后按每秒一辆推进；失败不推进，下 tick 继续尝试下一辆。
        nextInitialSpawnTick = tick + INITIAL_SPAWN_INTERVAL_TICKS;
    }

    /**
     * 检查所有已选队（ATTACK/DEFEND）的在线玩家是否都已进入战场维度。
     * 未选边的旁观/等待玩家不阻塞队列。
     */
    private boolean allAssignedPlayersInBattlefield(ServerLevel level) {
        MinecraftServer server = level.getServer();
        if (server == null) {
            return true;
        }
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> battlefieldDim =
            level.dimension();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            String team = ClassCountManager.getInstance().getPlayerTeam(player.getUUID());
            if (team == null) {
                team = Espetro.getPlayerTeam(player);
            }
            if (!"ATTACK".equals(team) && !"DEFEND".equals(team)) {
                continue; // 未选边玩家不阻塞
            }
            if (player.serverLevel() == null
                || player.serverLevel().dimension() != battlefieldDim) {
                return false;
            }
        }
        return true;
    }

    private void spawnSingleInitialVehicle(ServerLevel level, PendingInitialVehicle pending) {
        InitialVehicleDeploymentLedger.SlotKey key = pending.key();
        Entity vehicleEntity = createVehicleEntity(
            level,
            key.vehicleType(),
            pending.spawnPosition(),
            key.factionId(),
            pending.config(),
            pending.slot(),
            pending.deployment().yaw);
        if (vehicleEntity == null) {
            initialVehiclesFailed++;
            Espetro.LOGGER.warn(
                "初始载具预部署失败: 无法创建 {} / {} 槽位{}的实体",
                key.factionId(), key.vehicleType(), key.slotIndex());
            return;
        }
        if (!level.addFreshEntity(vehicleEntity)) {
            vehicleEntity.discard();
            initialVehiclesFailed++;
            Espetro.LOGGER.warn(
                "初始载具预部署失败: {} / {} 槽位{}未能加入战场",
                key.factionId(), key.vehicleType(), key.slotIndex());
            return;
        }
        trackVehicle(
            vehicleEntity,
            key.factionId(),
            key.vehicleType(),
            key.slotIndex(),
            key.team(),
            true);
        // 首发不进入刷新冷却；载具被摧毁后才开始自动刷新计时。
        Map<String, Long> initialCooldown = cooldowns.get(
            cooldownOwner(key.team(), key.factionId()));
        if (initialCooldown != null) {
            initialCooldown.remove(key.vehicleType());
        }
        ActiveVehicleData tracked = activeVehicleData.get(vehicleEntity.getUUID());
        if (tracked != null) {
            syncCommanderVehiclePanel(tracked);
        }
        initialVehiclesSpawned++;
        broadcastVehicleInfoToTeam(key.team());
        Espetro.LOGGER.info(
            "初始载具已刷新: {} / {} 槽位{} (队列剩余{})",
            key.factionId(), key.vehicleType(), key.slotIndex(), initialSpawnQueue.size());
    }

    private boolean hasPendingInitialVehicle(String team, String factionId, String vehicleType) {
        String normalizedTeam = team == null ? "" : team.trim().toUpperCase(Locale.ROOT);
        for (PendingInitialVehicle pending : delayedInitialVehicles) {
            if (matchesInitialType(pending, normalizedTeam, factionId, vehicleType)) return true;
        }
        for (List<PendingInitialVehicle> pendingInChunk : initialVehiclesByChunk.values()) {
            for (PendingInitialVehicle pending : pendingInChunk) {
                if (matchesInitialType(pending, normalizedTeam, factionId, vehicleType)) return true;
            }
        }
        for (PendingInitialVehicle pending : initialSpawnQueue) {
            if (matchesInitialType(pending, normalizedTeam, factionId, vehicleType)) return true;
        }
        return false;
    }

    private static boolean matchesInitialType(PendingInitialVehicle pending, String team,
                                              String factionId, String vehicleType) {
        InitialVehicleDeploymentLedger.SlotKey key = pending.key();
        return key.team().equals(team)
            && key.factionId().equals(factionId)
            && key.vehicleType().equals(vehicleType);
    }

    private void stageDueInitialVehicle(PendingInitialVehicle pending) {
        ChunkPos chunk = new ChunkPos(pending.spawnPosition());
        List<PendingInitialVehicle> chunkVehicles = initialVehiclesByChunk.get(chunk);
        if (chunkVehicles == null) {
            chunkVehicles = new ArrayList<>();
            initialVehiclesByChunk.put(chunk, chunkVehicles);
            pendingInitialChunks.add(chunk);
        }
        chunkVehicles.add(pending);
    }

    static long computeInitialReadyAt(long deploymentStartedAtEpochMs, int delaySeconds) {
        long safeStart = Math.max(0L, deploymentStartedAtEpochMs);
        long delayMillis = Math.max(0L, (long) delaySeconds) * 1000L;
        return delayMillis > Long.MAX_VALUE - safeStart
            ? Long.MAX_VALUE : safeStart + delayMillis;
    }

    private void releaseInitialChunkTicket(ServerLevel level, ChunkPos chunk) {
        if (ticketedInitialChunks.remove(chunk)) {
            level.getChunkSource().removeRegionTicket(
                TicketType.PORTAL, chunk, 1, chunk.getWorldPosition());
        }
    }

    private void logInitialDeploymentCompletionIfReady() {
        if (!initialDeploymentActive
            || initialDeploymentCompletionLogged
            || !isInitialVehicleDeploymentSettled()) {
            return;
        }
        initialDeploymentCompletionLogged = true;
        Espetro.LOGGER.info(
            "编制首批载具部署完成: planned={}, spawned={}, failed={}",
            initialVehiclesPlanned, initialVehiclesSpawned, initialVehiclesFailed);
    }

    /**
     * 移除已死亡的载具追踪
     */
    public void onVehicleDeath(Entity entity) {
        onVehicleDeath(entity, entity instanceof VehicleEntity vehicle ? vehicle.getLastAttacker() : null);
    }

    public void onVehicleDeath(Entity entity, @Nullable Entity attacker) {
        org.espetro.stats.RoundScoring.forgetVehicle(entity.getUUID());
        // 额外载具（强制刷新多出来的）击毁后不进入自动刷新队列。
        boolean forcedExtra = forcedExtraVehicles.contains(entity.getUUID());
        ActiveVehicleData data = removeTrackedVehicle(entity.getUUID());
        if (data != null) {
            org.espetro.stats.RoundScoring.vehicle(attacker, data.team());
            applyVehicleTroopPenalty(data, entity);
            if (forcedExtra) {
                Espetro.LOGGER.info("额外载具已击毁，不进入自动刷新: {} / {} 槽位{}",
                    data.team(), data.factionId(), data.slotIndex());
            } else {
                scheduleAutoRespawn(data.team(), data.factionId(), data.vehicleType(),
                    data.slotIndex());
            }
            broadcastVehicleInfoToTeam(data.team());
        }
    }

    /**
     * 移除未按死亡处理的载具追踪，例如卸载或重置。
     */
    public void onVehicleRemoved(UUID entityId) {
        org.espetro.stats.RoundScoring.forgetVehicle(entityId);
        ActiveVehicleData data = removeTrackedVehicle(entityId);
        if (data != null) broadcastVehicleInfoToTeam(data.team());
    }

    private static void syncCommanderVehiclePanel(ActiveVehicleData data) {
        MinecraftServer server = Espetro.getServer();
        if (server == null || data == null) return;
        UUID commanderId = "ATTACK".equals(data.team())
            ? org.espetro.team.VoteManager.getInstance().getAttackCommander()
            : org.espetro.team.VoteManager.getInstance().getDefendCommander();
        ServerPlayer commander = commanderId == null ? null
            : server.getPlayerList().getPlayer(commanderId);
        if (commander != null) {
            org.espetro.network.NetworkManager
                .syncVehicleDeployScreen(commander, data.factionId());
        }
    }

    @Nullable
    private ActiveVehicleData removeTrackedVehicle(UUID entityId) {
        forcedExtraVehicles.remove(entityId);
        activeVehicleIds.remove(entityId);
        vehicleSupplies.remove(entityId);
        ActiveVehicleData data = activeVehicleData.remove(entityId);

        if (data != null) {
            List<UUID> vehicles = findList(data.factionId(), data.vehicleType());
            if (vehicles != null) {
                vehicles.remove(entityId);
            }
            Espetro.LOGGER.debug("载具 {} 已移除追踪", entityId);
            return data;
        }

        for (Map.Entry<String, Map<String, List<UUID>>> factionEntry : activeVehicles.entrySet()) {
            for (Map.Entry<String, List<UUID>> typeEntry : factionEntry.getValue().entrySet()) {
                if (typeEntry.getValue().remove(entityId)) {
                    Espetro.LOGGER.debug("载具 {} 已移除追踪", entityId);
                    return null;
                }
            }
        }
        return null;
    }

    private void trackVehicle(Entity vehicle, String factionId, String vehicleType, int slotIndex,
                              String team, boolean initial) {
        UUID vehicleId = vehicle.getUUID();
        String normalizedTeam = team == null ? "" : team.trim().toUpperCase(Locale.ROOT);
        if (!normalizedTeam.isBlank()) {
            vehicle.addTag("espetro_team_" + normalizedTeam);
            vehicle.getPersistentData().putString(VEHICLE_TEAM_KEY, normalizedTeam);
        }
        VehicleConfig.VehicleTypeConfig vcfg = VehicleConfig.getVehicleConfig(factionId, vehicleType);
        // 客户端 F 轮盘在 sync 前据此显示建材槽
        if (vcfg != null && vcfg.supplyVeh) {
            vehicle.addTag("espetro_supply_veh");
        }
        if (vcfg != null && vcfg.fightVeh) {
            vehicle.addTag("espetro_fight_veh");
        }
        getList(factionId, vehicleType).add(vehicleId);
        activeVehicleIds.add(vehicleId);
        activeVehicleData.put(vehicleId, new ActiveVehicleData(
            factionId, vehicleType, slotIndex, normalizedTeam, initial,
            vehicle.level().dimension(), vehicle.blockPosition().immutable()));
        // 初始化载具补给库存；所有新生成的载具都按类型自动装填
        if (vcfg != null && vcfg.supplyCapacity > 0) {
            VehicleSupplyState supply = new VehicleSupplyState(vehicleId, vcfg.supplyCapacity, vcfg.canCarryConstruction());
            if (vcfg.supplyVeh) {
                supply.fillHalf();
            } else {
                supply.fillAmmo();
            }
            vehicleSupplies.put(vehicleId, supply);
        }
    }

    /** 在实体换维度或卸载进区块前保存最后坐标，停服时据此重新加载并清理。 */
    public void updateVehicleLocation(Entity entity) {
        if (entity == null) return;
        ActiveVehicleData data = activeVehicleData.get(entity.getUUID());
        if (data != null) {
            activeVehicleData.put(entity.getUUID(), data.withLocation(entity));
        }
    }

    private void applyVehicleTroopPenalty(ActiveVehicleData data, Entity entity) {
        if (GameStateManager.getInstance().getCurrentPhase() != GamePhase.BATTLE) {
            return;
        }

        VehicleConfig.VehicleTypeConfig cfg = VehicleConfig.getVehicleConfig(data.factionId(), data.vehicleType());
        int penalty = cfg != null ? Math.max(0, cfg.troopValue) : 0;
        if (cfg != null && data.slotIndex() >= 0 && data.slotIndex() < cfg.slots.size()) {
            penalty = Math.max(0, cfg.slots.get(data.slotIndex()).troopValue);
        }
        if (penalty <= 0) {
            return;
        }

        TroopCountManager troopManager = TroopCountManager.getInstance();
        String displayName = getDisplayName(data.factionId(), data.vehicleType());
        int squadId = VehicleSquadOwnership.getSquadId(entity);
        String squad = org.espetro.team.SquadManager.getInstance().getSquadSnapshots(data.team()).stream()
            .filter(entry -> entry.id == squadId).findFirst()
            .map(entry -> entry.displayId + "号小队 · " + entry.name).orElse("");
        List<String> occupants = new ArrayList<>();
        for (Entity passenger : entity.getIndirectPassengers()) {
            if (passenger instanceof ServerPlayer player) occupants.add(player.getGameProfile().getName());
        }
        var reason = new org.espetro.network.RoundReport.Reason(org.espetro.network.RoundReport.Cause.VEHICLE,
            displayName + " 被击毁", data.vehicleType() + "|" + java.util.Objects.toString(mapIconFor(data), ""), squad, occupants);
        if ("ATTACK".equals(data.team())) {
            troopManager.modifyAttackTroops(-penalty, reason);
            if (!org.espetro.stats.RoundScoreConfig.hidden()) Espetro.broadcastToTeam(data.team(), "§c☠ 攻方载具 [" + displayName + "] 被摧毁！- " + penalty + " 兵力");
            Espetro.LOGGER.info("攻方载具 {} 被摧毁，扣除 {} 兵力，剩余: {}", displayName, penalty, troopManager.getAttackTroops());
        } else if ("DEFEND".equals(data.team())) {
            troopManager.modifyDefendTroops(-penalty, reason);
            if (!org.espetro.stats.RoundScoreConfig.hidden()) Espetro.broadcastToTeam(data.team(), "§9☠ 守方载具 [" + displayName + "] 被摧毁！- " + penalty + " 兵力");
            Espetro.LOGGER.info("守方载具 {} 被摧毁，扣除 {} 兵力，剩余: {}", displayName, penalty, troopManager.getDefendTroops());
        }
        troopManager.checkVictoryCondition();
    }

    /**
     * 检查某个实体是否是我们追踪的载具
     */
    public boolean isTrackedVehicle(UUID entityId) {
        return activeVehicleIds.contains(entityId);
    }

    /** Team-filterable map data; unloaded vehicles use last known positions without loading chunks. */
    public record TacticalVehicleSnapshot(UUID id, String type, String name, String team,
            double x, double z, float yaw, int passengers, int squadId, boolean loaded,
            @Nullable String mapIcon) {
        /** 兼容不含地图图标字段的旧调用点。 */
        public TacticalVehicleSnapshot(UUID id, String type, String name, String team,
                double x, double z, float yaw, int passengers, int squadId, boolean loaded) {
            this(id, type, name, team, x, z, yaw, passengers, squadId, loaded, null);
        }
    }
    public List<TacticalVehicleSnapshot> tacticalVehicleSnapshots(ServerLevel level) {
        List<TacticalVehicleSnapshot> result = new ArrayList<>();
        for (var entry : activeVehicleData.entrySet()) {
            var data = entry.getValue();
            if (!level.dimension().equals(data.dimension()) || data.team() == null) continue;
            Entity vehicle = level.getEntity(entry.getKey());
            if (vehicle != null && !vehicle.isAlive()) continue;
            BlockPos position = vehicle == null ? data.lastKnownPosition() : vehicle.blockPosition();
            if (position == null) continue;
            int passengers = 0;
            if (vehicle != null) for (Entity passenger : vehicle.getIndirectPassengers())
                if (passenger instanceof ServerPlayer) passengers++;
            result.add(new TacticalVehicleSnapshot(entry.getKey(), data.vehicleType(),
                getDisplayName(data.factionId(), data.vehicleType()), data.team(),
                vehicle == null ? position.getX() + .5 : vehicle.getX(),
                vehicle == null ? position.getZ() + .5 : vehicle.getZ(),
                vehicle == null ? 0 : vehicle.getYRot(), passengers,
                vehicle == null ? -1 : VehicleSquadOwnership.getSquadId(vehicle), vehicle != null,
                mapIconFor(data)));
        }
        result.sort(Comparator.comparing(v -> v.id().toString()));
        return List.copyOf(result);
    }

    /**
     * 取该载具类型在编制里配置的地图图标文件名；配置缺失或已清空时返回 null，
     * 由 EsPoints 客户端回退到车型关键字图标表。载具实体未加载时同样可用。
     */
    @Nullable
    private static String mapIconFor(ActiveVehicleData data) {
        if (data.vehicleType() == null) return null;
        var config = VehicleConfig.getVehicleConfig(data.factionId(), data.vehicleType());
        if (config == null || config.mapIcon == null) return null;
        String icon = config.mapIcon.trim();
        return icon.isEmpty() ? null : icon;
    }

    /**
     * 返回 Espetro 追踪载具的所属阵营；不会加载区块或遍历实体。
     */
    @Nullable
    public String getTrackedVehicleTeam(UUID entityId) {
        ActiveVehicleData data = activeVehicleData.get(entityId);
        return data == null || data.team() == null || data.team().isBlank()
            ? null
            : data.team();
    }

    /**
     * 计算指定阵营所有初始载具的 troopValue 总和
     */
    public int getInitialTroopValueForTeam(String team) {
        int total = 0;
        for (ActiveVehicleData data : activeVehicleData.values()) {
            if (data.initial() && team.equals(data.team())) {
                VehicleConfig.VehicleTypeConfig cfg = VehicleConfig.getVehicleConfig(data.factionId(), data.vehicleType());
                if (cfg != null) {
                    total += cfg.troopValue;
                }
            }
        }
        return total;
    }

    // --- Vehicle Supply Accessors ---

    /** 获取载具的补给状态（可能为 null，表示该载具无补给系统） */
    @Nullable
    public VehicleSupplyState getVehicleSupply(UUID entityId) {
        return vehicleSupplies.get(entityId);
    }

    /** 获取载具的补给状态，若不存在则创建（用于首次访问时） */
    @Nullable
    public VehicleSupplyState getOrCreateVehicleSupply(UUID entityId, String factionId, String vehicleType) {
        VehicleSupplyState existing = vehicleSupplies.get(entityId);
        if (existing != null) return existing;
        VehicleConfig.VehicleTypeConfig vcfg = VehicleConfig.getVehicleConfig(factionId, vehicleType);
        if (vcfg == null || vcfg.supplyCapacity <= 0) return null;
        VehicleSupplyState supply = new VehicleSupplyState(entityId, vcfg.supplyCapacity, vcfg.canCarryConstruction());
        if (vcfg.supplyVeh) {
            supply.fillHalf();
        } else {
            supply.fillAmmo();
        }
        vehicleSupplies.put(entityId, supply);
        return supply;
    }

    /** 在FOB/基地向载具装载弹药，返回实际装载量 */
    public int loadAmmoToVehicle(UUID entityId, int amount) {
        VehicleSupplyState supply = vehicleSupplies.get(entityId);
        return supply != null ? supply.addAmmo(amount) : 0;
    }

    /** 从载具卸载弹药，返回实际卸载量 */
    public int unloadAmmoFromVehicle(UUID entityId, int amount) {
        VehicleSupplyState supply = vehicleSupplies.get(entityId);
        return supply != null ? supply.removeAmmo(amount) : 0;
    }

    /** 向载具装载建材，返回实际装载量 */
    public int loadConstructionToVehicle(UUID entityId, int amount) {
        VehicleSupplyState supply = vehicleSupplies.get(entityId);
        return supply != null ? supply.addConstruction(amount) : 0;
    }

    /** 从载具卸载建材，返回实际卸载量 */
    public int unloadConstructionFromVehicle(UUID entityId, int amount) {
        VehicleSupplyState supply = vehicleSupplies.get(entityId);
        return supply != null ? supply.removeConstruction(amount) : 0;
    }

    /** 载具弹药是否足够支付指定量 */
    public boolean canVehicleAffordAmmo(UUID entityId, int amount) {
        VehicleSupplyState supply = vehicleSupplies.get(entityId);
        return supply != null && supply.canAffordAmmo(amount);
    }

    /** 从载具扣除弹药，返回是否成功 */
    public boolean consumeVehicleAmmo(UUID entityId, int amount) {
        VehicleSupplyState supply = vehicleSupplies.get(entityId);
        if (supply == null || !supply.canAffordAmmo(amount)) return false;
        supply.removeAmmo(amount);
        return true;
    }

    /** 载具是否为补给或战斗载具（有补给系统） */
    public boolean isVehicleSupplyCapable(UUID entityId) {
        return vehicleSupplies.containsKey(entityId);
    }

    /** 获取载具所属 factionId（从 ActiveVehicleData 中查找） */
    @Nullable
    public String getVehicleFactionId(UUID entityId) {
        ActiveVehicleData data = activeVehicleData.get(entityId);
        return data != null ? data.factionId() : null;
    }

    /** 获取载具 vehicleType */
    @Nullable
    public String getVehicleType(UUID entityId) {
        ActiveVehicleData data = activeVehicleData.get(entityId);
        return data != null ? data.vehicleType() : null;
    }

    /** 获取载具所属队伍 */
    @Nullable
    public String getVehicleTeam(UUID entityId) {
        ActiveVehicleData data = activeVehicleData.get(entityId);
        return data != null ? data.team() : null;
    }

    /** 获取载具最后已知位置 */
    @Nullable
    public BlockPos getVehicleLastPosition(UUID entityId) {
        ActiveVehicleData data = activeVehicleData.get(entityId);
        return data != null ? data.lastKnownPosition() : null;
    }

    /** 载具补给交互距离（格）。 */
    public static final double SUPPLY_INTERACT_RANGE = 5.0;

    /**
     * 玩家必须正对指定的、当前已加载的己方载具；绝不使用旧坐标回退。
     */
    public boolean canPlayerInteractWithVehicle(ServerPlayer player, UUID vehicleId) {
        if (player == null || vehicleId == null) {
            return false;
        }
        ActiveVehicleData data = activeVehicleData.get(vehicleId);
        if (data == null) {
            return false;
        }
        String playerTeam = Espetro.getPlayerTeam(player);
        if (playerTeam == null || data.team() == null
            || !playerTeam.equalsIgnoreCase(data.team())) {
            return false;
        }
        Entity target = player.serverLevel().getEntity(vehicleId);
        if (target == null || target.isRemoved()) return false;
        if (target.hasIndirectPassenger(player)) return true;
        double range = SUPPLY_INTERACT_RANGE;
        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 look = player.getLookAngle();
        Vec3 end = eye.add(look.scale(range));
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(
            player, eye, end,
            player.getBoundingBox().expandTowards(look.scale(range)).inflate(1.0D),
            candidate -> candidate.isPickable()
                && (vehicleId.equals(candidate.getUUID())
                    || vehicleId.equals(candidate.getRootVehicle().getUUID())),
            range * range);
        return hit != null && (vehicleId.equals(hit.getEntity().getUUID())
            || vehicleId.equals(hit.getEntity().getRootVehicle().getUUID()));
    }

    /**
     * 最终提交换装时使用的权威校验。目标必须通过载具交互校验，并且仍是
     * 当前编制声明的战斗/补给载具。
     */
    public boolean canPlayerChangeClassAtVehicle(ServerPlayer player, UUID vehicleId) {
        if (!canPlayerInteractWithVehicle(player, vehicleId)) return false;
        ActiveVehicleData data = activeVehicleData.get(vehicleId);
        if (data == null) return false;
        VehicleConfig.VehicleTypeConfig config =
            VehicleConfig.getVehicleConfig(data.factionId(), data.vehicleType());
        return config != null && config.canChangeClass();
    }

    @Nullable
    public Entity getLoadedVehicle(ServerPlayer player, UUID vehicleId) {
        if (player == null || vehicleId == null) return null;
        Entity entity = player.serverLevel().getEntity(vehicleId);
        return entity != null && !entity.isRemoved() ? entity : null;
    }

    /**
     * 重置所有载具
     */
    public void reset() {
        removeAllDeployedVehicles(Espetro.getServer());
        // 对局重置：所有载具已被删除，其认领申请队列也一并作废。
        VehicleEventHandler.clearAllClaims();
    }

    /**
     * 删除所有已加载的 Espetro 部署载具，并清空载具运行时状态。
     *
     * @return 实际删除的实体数量
     */
    public int removeAllDeployedVehicles(@Nullable MinecraftServer server) {
        int removedCount = 0;

        if (server != null) {
            Set<UUID> trackedEntities = new HashSet<>(activeVehicleIds);
            trackedEntities.addAll(mappedSupplyStations.keySet());
            for (UUID id : trackedEntities) {
                Entity entity = findEntity(server, id);
                if (entity != null && !entity.isRemoved()) {
                    entity.discard();
                    removedCount++;
                }
            }
        }

        cancelInitialVehicleDeployment(true);
        clearRuntimeCollections();
        return removedCount;
    }

    /**
     * 只清空内存状态，不访问世界实体。服务器完全停止后调用。
     */
    public void clearRuntimeState() {
        cancelInitialVehicleDeployment(false);
        clearRuntimeCollections();
    }

    private void clearRuntimeCollections() {
        activeVehicles.clear();
        activeVehicleIds.clear();
        activeVehicleData.clear();
        forcedExtraVehicles.clear();
        vehicleSupplies.clear();
        cooldowns.clear();
        autoRespawnQueue.clear();
        spawnResendPlans.clear();
        if (!mappedSupplyStations.isEmpty()) {
            mappedSupplyStations.clear();
            EspetroAPI.markTacticalMapStateDirty();
        }
    }

    private void cancelInitialVehicleDeployment(boolean releaseTickets) {
        ServerLevel level = initialDeploymentLevel;
        initialDeploymentGeneration++;
        if (releaseTickets && level != null) {
            for (ChunkPos chunk : new ArrayList<>(ticketedInitialChunks)) {
                try {
                    releaseInitialChunkTicket(level, chunk);
                } catch (Exception e) {
                    Espetro.LOGGER.debug("取消初始载具区块 ticket 失败: {} ({})",
                        chunk, e.getMessage());
                }
            }
        }
        initialDeploymentLedger.clear();
        delayedInitialVehicles.clear();
        initialVehiclesByChunk.clear();
        pendingInitialChunks.clear();
        readyInitialChunks.clear();
        ticketedInitialChunks.clear();
        initialSpawnQueue.clear();
        nextInitialSpawnTick = -1;
        initialSpawnArming = false;
        initialSpawnArmStartedTick = -1;
        deferredSupplyPlacementPending = false;
        deferredSupplyPlacementArmed = false;
        deferredSupplyPlacementDone = false;
        deferredSupplyRetryCount = 0;
        deferredSupplyNextAttemptTick = 0L;
        initialDeploymentLevel = null;
        initialChunksInFlight = 0;
        initialDeploymentActive = false;
        initialDeploymentCompletionLogged = false;
        initialVehiclesPlanned = 0;
        initialVehiclesSpawned = 0;
        initialVehiclesFailed = 0;
        initialDelayAnchorEpochMs = 0L;
        initialDelaySecondsByOwner.clear();
    }

    public void registerMappedSupplyStation(@Nullable Entity entity) {
        if (!isMappedSupplyStation(entity) || entity == null) {
            return;
        }
        CompoundTag data = entity.getPersistentData();
        String team = data.getString(SUPPLY_STATION_TEAM_KEY);
        if (team == null || team.isBlank()) {
            return;
        }
        team = team.trim().toUpperCase(Locale.ROOT);
        BlockPos pos = entity.blockPosition();
        String name = entity.getCustomName() == null
            ? SUPPLY_STATION_DISPLAY_NAME
            : entity.getCustomName().getString();
        SupplyStationSnapshot snapshot = new SupplyStationSnapshot(
            entity.getUUID(),
            name,
            team,
            entity.level().dimension().location().toString(),
            pos.getX(),
            pos.getY(),
            pos.getZ());
        if (!snapshot.equals(mappedSupplyStations.get(entity.getUUID()))) {
            mappedSupplyStations.put(entity.getUUID(), snapshot);
            EspetroAPI.markTacticalMapStateDirty();
        }
    }

    /** Register a block-backed or entity-backed station without scanning the world. */
    public void registerMappedSupplyStation(UUID id, String name, String team,
                                            String dimension, BlockPos pos) {
        if (id == null || team == null || team.isBlank() || dimension == null || pos == null) {
            return;
        }
        SupplyStationSnapshot snapshot = new SupplyStationSnapshot(
            id,
            name == null || name.isBlank() ? SUPPLY_STATION_DISPLAY_NAME : name,
            team.trim().toUpperCase(Locale.ROOT), dimension,
            pos.getX(), pos.getY(), pos.getZ());
        if (!snapshot.equals(mappedSupplyStations.get(id))) {
            mappedSupplyStations.put(id, snapshot);
            EspetroAPI.markTacticalMapStateDirty();
        }
    }

    public void unregisterMappedSupplyStation(UUID entityId) {
        if (entityId != null && mappedSupplyStations.remove(entityId) != null) {
            EspetroAPI.markTacticalMapStateDirty();
        }
    }

    public List<SupplyStationSnapshot> getMappedSupplyStationSnapshots() {
        return List.copyOf(mappedSupplyStations.values());
    }

    /**
     * 清理不再存在的载具记录，避免实体被外部命令移除后仍占用上限。
     */
    public void removeInvalidVehicles() {
        MinecraftServer server = Espetro.getServer();
        if (server == null) return;

        for (UUID id : new ArrayList<>(activeVehicleIds)) {
            ActiveVehicleData data = activeVehicleData.get(id);
            if (data == null) {
                removeTrackedVehicle(id);
                continue;
            }

            ServerLevel level = server.getLevel(data.dimension());
            if (level == null || !level.hasChunkAt(data.lastKnownPosition())) {
                // 未加载区块中的实体仍然有效，保留追踪直到区块重载或停服清理。
                continue;
            }

            Entity entity = level.getEntity(id);
            if (entity == null) {
                // 区块/实体管理器切换期间也可能暂时查不到实体；离开世界事件负责真正移除追踪。
                continue;
            }
            if (entity.isRemoved()) {
                removeTrackedVehicle(id);
            } else {
                updateVehicleLocation(entity);
            }
        }
    }

    /**
     * 获取某编制的载具状态摘要
     */
    public List<String> getFactionVehicleStatus(String factionId) {
        List<String> result = new ArrayList<>();
        Map<String, VehicleConfig.VehicleTypeConfig> configs = VehicleConfig.getFactionVehicles(factionId);

        for (Map.Entry<String, VehicleConfig.VehicleTypeConfig> entry : configs.entrySet()) {
            String type = entry.getKey();
            VehicleConfig.VehicleTypeConfig cfg = entry.getValue();
            int count = getActiveCount(factionId, type);
            long cooldown = getCooldownRemaining(factionId, type);
            String cooldownStr = cooldown > 0 ? " §7(冷却 " + (cooldown / 1000) + "s)" : " §a✓";
            result.add(getDisplayName(factionId, type) + ": " + count + "/" + cfg.max + cooldownStr);
        }

        return result;
    }

    // ========== 辅助方法 ==========

    private ServerLevel resolveDeployLevel(ServerPlayer commander) {
        return org.espetro.mapconfig.BattlefieldContext.requireBattlefield(commander.server);
    }

    private int findAvailableSlot(String team, String factionId, String vehicleType,
                                  VehicleConfig.VehicleTypeConfig cfg) {
        int slotCount = cfg.slots.isEmpty() ? 1 : cfg.slots.size();
        for (int i = 0; i < slotCount; i++) {
            int count = 0;
            for (ActiveVehicleData data : activeVehicleData.values()) {
                if (factionId.equals(data.factionId())
                    && vehicleType.equals(data.vehicleType())
                    && team.equalsIgnoreCase(data.team())
                    && data.slotIndex() == i) {
                    count++;
                }
            }
            if (count < cfg.perMaxCount) return i;
        }
        return -1;
    }

    @Nullable
    private VehicleConfig.DeploymentPointConfig resolveDeploymentPoint(VehicleConfig.VehicleTypeConfig cfg, String team) {
        return cfg.deployment.forTeam(team);
    }

    /**
     * 选出生点：抢滩前哨点解锁后优先用前哨点，否则用编制配置的主基地/坑位点。
     */
    @Nullable
    private VehicleConfig.DeploymentPointConfig resolveSpawnDeployment(
        VehicleConfig.VehicleTypeConfig cfg, @Nullable VehicleConfig.VehicleSlotConfig slot,
        String team, int slotIndex) {
        if (cfg != null && cfg.hasOutpostPoints(team)
            && org.espetro.vehicle.OutpostSpawnGate.isUnlocked(cfg.outpostActivateAfterBatch)) {
            VehicleConfig.DeploymentPointConfig outpost = cfg.outpostForTeam(team, slotIndex);
            if (outpost != null && outpost.position != null && outpost.position.length >= 3) {
                return outpost;
            }
        }
        return slot != null ? slot.forTeam(team) : resolveDeploymentPoint(cfg, team);
    }

    @Nullable
    private BlockPos resolveSpawnPosition(@Nullable VehicleConfig.DeploymentPointConfig deployment) {
        if (deployment == null) {
            return null;
        }

        int[] position = deployment.position;
        if (position == null || position.length < 3) {
            return null;
        }
        return new BlockPos(position[0], position[1], position[2]);
    }

    /**
     * 创建载具实体（从配置读取 entity_type）
     */
    @Nullable
    private Entity createVehicleEntity(ServerLevel level, String vehicleType, BlockPos pos,
                                       String factionId, VehicleConfig.VehicleTypeConfig config,
                                       @Nullable VehicleConfig.VehicleSlotConfig slot, float yaw) {
        EntityType<?> entityTypeObj = slot != null ? slot.getEntityType() : config.getEntityType();
        if (entityTypeObj == null) {
            Espetro.LOGGER.warn("载具 {} 未配置 entity_type 或注册名无效", vehicleType);
            return null;
        }

        Entity entity = entityTypeObj.create(level);
        if (entity == null) return null;

        // 基础位置和名称
        double x = pos.getX() + 0.5;
        double y = pos.getY();
        double z = pos.getZ() + 0.5;

        String name = config.displayName != null ? config.displayName : vehicleType;
        entity.setCustomName(Component.literal(name));
        entity.setCustomNameVisible(false);

        entity.setPos(x, y, z);
        entity.setYRot(yaw);
        entity.setYHeadRot(yaw);
        entity.addTag(VEHICLE_TAG);
        entity.addTag("espetro_" + vehicleType);
        entity.addTag("espetro_vehicle_type_" + vehicleType);
        for (String tag : config.entityTags) {
            entity.addTag(tag);
        }
        String spawnNbt = slot != null && slot.nbt != null && !slot.nbt.isBlank()
            ? slot.nbt
            : config.nbt;
        applyVehicleSpawnNbt(entity, spawnNbt);
        List<String> spawnItems = slot != null && slot.items != null && !slot.items.isEmpty()
            ? slot.items
            : config.items;
        if (spawnItems != null && !spawnItems.isEmpty()) {
            // 编制里显式写了 items → 以它为准
            applyVehicleSpawnItems(entity, spawnItems);
        } else if (config.supplyLoadout) {
            // 否则套用服务端 data/<ns>/supply_station/ 的补给站弹药配置
            applyVehicleSupplyLoadout(entity);
        }
        applyVehicleSkin(entity, slot);
        return entity;
    }

    /**
     * 按注册表配置给刚生成的载具套用皮肤。
     * <p>用反射调用 SBW 的 {@code VehicleEntity#setSkinId(String)}，未装载具模组或接口缺失时静默跳过。</p>
     */
    private void applyVehicleSkin(Entity entity, @Nullable VehicleConfig.VehicleSlotConfig slot) {
        if (entity == null || slot == null || slot.skinId == null || slot.skinId.isBlank()) {
            return;
        }
        try {
            entity.getClass().getMethod("setSkinId", String.class).invoke(entity, slot.skinId);
            // SBW 的 setSkinId 只是写同步数据（SKIN_ID），客户端收到同步后才换贴图；
            // 所以生成瞬间客户端可能先按模型默认外观渲染一帧/一小会儿，属正常。
            Espetro.LOGGER.info("[载具皮肤] {} ({}) -> {}", entity.getType(), entity.getUUID(),
                slot.skinId);
        } catch (Throwable e) {
            Espetro.LOGGER.warn("载具皮肤设置失败 type={} skin={}: {}",
                entity.getType(), slot.skinId, e.toString());
        }
    }

    /**
     * Apply formation spawn SNBT energy without calling {@link Entity#load(CompoundTag)}.
     * <p>
     * Superb Warfare's {@code VehicleEntity#readAdditionalSaveData} unconditionally
     * reads Turret/Wheel/Engine health floats (missing keys become 0) and will kill a
     * freshly created vehicle if only {@code Energy} is present. Fill FE via
     * {@link ForgeCapabilities#ENERGY} instead — no superbwarfare / dragonrise dependency.
     */
    private void applyVehicleSpawnNbt(Entity entity, @Nullable String snbt) {
        int energyAmount = Integer.MAX_VALUE;
        CompoundTag extras = null;
        if (snbt != null && !snbt.isBlank()) {
            try {
                extras = TagParser.parseTag(snbt);
            } catch (Exception e) {
                Espetro.LOGGER.warn("载具部署 NBT 无效，将仅尝试满电: {} ({})", snbt, e.getMessage());
            }
        }
        if (extras != null && extras.contains("Energy", Tag.TAG_INT)) {
            energyAmount = extras.getInt("Energy");
            extras.remove("Energy");
        }
        fillVehicleEnergy(entity, energyAmount);
        if (extras != null && !extras.isEmpty()) {
            extras.remove("UUID");
            if (!extras.isEmpty()) {
                // Partial Entity#load wipes SW component health — refuse non-Energy keys.
                Espetro.LOGGER.warn(
                    "忽略载具部署中的非 Energy NBT 键（避免 SW 残缺 load 清血） type={} keys={}",
                    entity.getType(), extras.getAllKeys());
            }
        }
    }

    private void fillVehicleEnergy(Entity entity, int amount) {
        if (amount <= 0) return;
        try {
            entity.getCapability(ForgeCapabilities.ENERGY).ifPresent(storage -> {
                if (!storage.canReceive()) return;
                int guard = 0;
                while (storage.getEnergyStored() < storage.getMaxEnergyStored() && guard++ < 64) {
                    int room = storage.getMaxEnergyStored() - storage.getEnergyStored();
                    if (room <= 0) break;
                    int received = storage.receiveEnergy(Math.min(amount, room), false);
                    if (received <= 0) break;
                }
            });
        } catch (Exception e) {
            Espetro.LOGGER.warn("载具满电失败 (type={}): {}", entity.getType(), e.getMessage());
        }
    }

    /**
     * 部署时把编制里写的物品塞进载具集装箱（让生成的载具自带弹药）。
     * <p>
     * 走 Forge {@code ITEM_HANDLER} 能力（SBW 载具已注册，无需依赖载具模组 API）；
     * 物品字符串语法与职业技能 commands 完全一致：{@code <itemId>[<snbt>] <count>}，
     * 例：{@code "superbwarfare:large_shell_ap 12"}、{@code "superbwarfare:repair_tool{Energy:100000}"}。
     * 载具没有集装箱（getContainerSize()<=0）或槽位放不下时只记一条日志，不影响生成。
     */
    private void applyVehicleSpawnItems(Entity entity, @Nullable List<String> items) {
        if (items == null || items.isEmpty()) return;
        IItemHandler handler;
        try {
            handler = entity.getCapability(ForgeCapabilities.ITEM_HANDLER).orElse(null);
        } catch (Exception e) {
            Espetro.LOGGER.warn("载具部署：读取物品栏能力失败 (type={}): {}", entity.getType(), e.getMessage());
            return;
        }
        if (handler == null || handler.getSlots() <= 0) {
            Espetro.LOGGER.warn("载具部署：该载具没有集装箱，忽略 items (type={}, 条目数={})",
                entity.getType(), items.size());
            return;
        }
        for (String raw : items) {
            if (raw == null || raw.isBlank()) continue;
            ItemStack stack = parseSpawnItem(entity, raw.trim());
            if (stack.isEmpty()) continue;
            insertIntoVehicle(entity, stack);
        }
    }

    /** 解析 {@code <itemId>[<snbt>] <count>}（与 /give、职业技能 commands 语法一致）。 */
    private ItemStack parseSpawnItem(Entity entity, String raw) {
        try {
            var itemLookup = entity.level().registryAccess().lookupOrThrow(Registries.ITEM);
            StringReader reader = new StringReader(raw);
            ItemParser.ItemResult result = ItemParser.parseForItem(itemLookup, reader);
            Holder<Item> holder = result.item();
            if (holder == null) return ItemStack.EMPTY;
            ItemStack stack = new ItemStack(holder);
            CompoundTag nbt = result.nbt();
            if (nbt != null) stack.setTag(nbt);
            reader.skipWhitespace();
            int count = reader.canRead() ? reader.readInt() : 1;
            stack.setCount(Math.max(1, count));
            return stack;
        } catch (Exception e) {
            if (WARNED_SPAWN_ITEM_KEYS.add(raw)) {
                Espetro.LOGGER.warn("载具部署：物品参数解析失败 {} ({})", raw, e.getMessage());
            }
            return ItemStack.EMPTY;
        }
    }

    private static final Set<String> WARNED_SPAWN_ITEM_KEYS = new HashSet<>();

    /**
     * 部署时套用服务端 {@code data/<ns>/supply_station/} 的补给站弹药配置，
     * 让编制载具一出生就带着和补给站一样多的弹药（含 BonusItem）。
     * <p>
     * 直接调用 DragonRise 的 {@code SupplyStationDataLoader.getConfig()} —— 与补给站实体用的是
     * 同一份配置，所以 {@code /reload} 热更新后立刻生效，不会出现两份数据不一致。
     * 只会给该载具武器**实际用到**的弹药（遍历座位→武器→弹药消费者），避免塞进用不上的弹药。
     */
    private void applyVehicleSupplyLoadout(Entity entity) {
        ResourceLocation typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        if (typeKey == null) return;

        SupplyStationConfig config;
        try {
            config = SupplyStationDataLoader.getConfig();
        } catch (Throwable t) {
            // 未装载具数据包（dragonrise_reforge）时静默跳过
            return;
        }
        if (config == null) return;

        SupplyStationConfig.ResupplyRule rule = config.getRuleForVehicle(typeKey.toString());
        if (rule == null) return;

        // 遍历该载具武器实际用到的弹药（与补给站一致：座位→武器→弹药消费者），
        // 未在 AmmoOverrides 里列出的弹药走 getAmmoRule 的规则回退（FIXED / rule.fixedAmount）。
        Map<String, Integer> ammoMagazines = collectVehicleAmmo(entity);
        for (Map.Entry<String, Integer> entry : ammoMagazines.entrySet()) {
            String ammoKey = entry.getKey();
            int magazine = entry.getValue();
            SupplyStationConfig.AmmoTypeRule ammoRule = config.getAmmoRule(rule, ammoKey);
            if (ammoRule == null) continue;

            String itemId = ammoRule.customItem != null && !ammoRule.customItem.isBlank()
                ? ammoRule.customItem : ammoKey;
            int count;
            if ("PACKAGE".equalsIgnoreCase(ammoRule.mode)) {
                count = Math.max(1, ammoRule.customItemCount);
            } else if ("MAGAZINE".equalsIgnoreCase(ammoRule.mode) && magazine > 0) {
                count = magazine;   // 补满一匣（本包弹药 loadAmount = 1，故发数即物品数）
            } else {
                int rounds = ammoRule.fixedAmount > 0 ? ammoRule.fixedAmount
                    : (rule.fixedAmount > 0 ? rule.fixedAmount : 100);
                count = Math.max(1, rounds);
            }
            giveVehicleItem(entity, itemId, count);
        }

        String bonus = config.getEffectiveBonusItem(rule);
        if (bonus != null && !bonus.isBlank()) {
            giveVehicleItem(entity, bonus, Math.max(1, config.getEffectiveBonusItemCount(rule)));
        }
    }

    /** 该载具武器实际使用的弹药物品 id → 该弹药的弹匣容量（0 表示无弹匣）。取不到时返回空表。 */
    private Map<String, Integer> collectVehicleAmmo(Entity entity) {
        Map<String, Integer> ammo = new LinkedHashMap<>();
        try {
            if (!(entity instanceof VehicleEntity vehicle)) return ammo;
            for (int seat = 0; seat < vehicle.getMaxPassengers(); seat++) {
                SeatInfo seatInfo = vehicle.getSeat(seat);
                if (seatInfo == null) continue;
                List<String> weapons = seatInfo.weapons();
                if (weapons == null || weapons.isEmpty()) continue;
                for (int w = 0; w < weapons.size(); w++) {
                    GunData gunData = vehicle.getGunData(seat, w);
                    if (gunData == null) continue;
                    int magazine = 0;
                    try {
                        Integer mag = gunData.get(GunProp.MAGAZINE);
                        if (mag != null) magazine = mag;
                    } catch (Throwable ignored) {
                    }
                    List<AmmoConsumer> consumers = gunData.get(GunProp.AMMO_CONSUMER);
                    if (consumers == null) continue;
                    for (AmmoConsumer consumer : consumers) {
                        ItemStack ammoStack = consumer.stack();
                        if (ammoStack.isEmpty()) continue;
                        ResourceLocation id = BuiltInRegistries.ITEM.getKey(ammoStack.getItem());
                        if (id == null) continue;
                        ammo.merge(id.toString(), magazine, Math::max);
                    }
                }
            }
        } catch (Throwable t) {
            // 载具模组 API 不可用：退化为"只发 BonusItem"
        }
        return ammo;
    }

    /** 往载具集装箱塞指定物品（数量超单格堆叠会自动分格，装不下只记日志）。 */
    private void giveVehicleItem(Entity entity, String itemId, int count) {
        if (count <= 0) return;
        Item item = BuiltInRegistries.ITEM.get(ResourceLocation.tryParse(itemId));
        if (item == null || item == net.minecraft.world.item.Items.AIR) {
            if (WARNED_SUPPLY_ITEM_KEYS.add(itemId)) {
                Espetro.LOGGER.warn("载具部署：补给站配置里的物品不存在 {} (type={})", itemId, entity.getType());
            }
            return;
        }
        insertIntoVehicle(entity, new ItemStack(item, count));
    }

    /**
     * 把物品放进载具集装箱。
     * <p>
     * 关键：SBW 的 {@code VehicleEntity.canPlaceItem} 要求
     * {@code 该格现有数量 + 本次数量 <= min(载具上限, 物品堆叠上限)}，
     * 所以整摞 500 发直接 insert 会被**整体拒绝**（一发都进不去）。
     * 这里按 {@code min(物品堆叠上限, 载具上限)} 分块插入，块内逐格填。
     */
    private void insertIntoVehicle(Entity entity, ItemStack stack) {
        if (stack.isEmpty()) return;
        IItemHandler handler;
        try {
            handler = entity.getCapability(ForgeCapabilities.ITEM_HANDLER).orElse(null);
        } catch (Throwable t) {
            return;
        }
        if (handler == null || handler.getSlots() <= 0) return;

        int chunkSize = Math.max(1, stack.getMaxStackSize());
        try {
            if (entity instanceof VehicleEntity vehicle) {
                chunkSize = Math.max(1, Math.min(chunkSize, vehicle.getMaxStackSize()));
            }
        } catch (Throwable ignored) {
            // 拿不到载具上限时用物品自身堆叠上限
        }

        int remaining = stack.getCount();
        int guard = 0;
        while (remaining > 0 && guard++ < 1024) {
            int chunk = Math.min(remaining, chunkSize);
            ItemStack piece = stack.copy();
            piece.setCount(chunk);
            for (int slot = 0; slot < handler.getSlots() && !piece.isEmpty(); slot++) {
                piece = handler.insertItem(slot, piece, false);
            }
            int moved = chunk - piece.getCount();
            if (moved <= 0) break;   // 集装箱已满
            remaining -= moved;
        }
        if (remaining > 0) {
            Espetro.LOGGER.warn("载具部署：集装箱装不下 {} x{} (type={}, 剩余={})",
                BuiltInRegistries.ITEM.getKey(stack.getItem()), stack.getCount(),
                entity.getType(), remaining);
        }
    }

    private static final Set<String> WARNED_SUPPLY_ITEM_KEYS = new HashSet<>();

    /**
     * After a battlefield map is activated, spawn one Dragonrise ammo supply station
     * beside every VehSpawn pit for both ATTACK and DEFEND poses.
     * Idempotent: clears existing pad stations in this level first.
     */
    public int spawnPadSupplyStations(ServerLevel level, @Nullable VehSpawnSnapshot spawn) {
        if (org.espetro.team.TeamDisplayNames.isVehicleDisabled()) {
            return 0;
        }
        if (level == null || spawn == null || !spawn.isValid()) {
            return 0;
        }
        clearPadSupplyStations(level);

        EntityType<?> stationType = BuiltInRegistries.ENTITY_TYPE.getOptional(SUPPLY_STATION_ID).orElse(null);
        if (stationType == null) {
            Espetro.LOGGER.warn("未注册实体 {}，跳过载具坑补给站预放", SUPPLY_STATION_ID);
            return 0;
        }

        int spawned = 0;
        for (Map.Entry<String, List<VehSpawnSnapshot.SpawnPoint>> entry : spawn.spawnPointsByType.entrySet()) {
            String type = entry.getKey();
            List<VehSpawnSnapshot.SpawnPoint> points = entry.getValue();
            if (points == null) continue;
            for (VehSpawnSnapshot.SpawnPoint point : points) {
                if (point == null) continue;
                if (spawnOnePadSupply(level, stationType, point.attack(), "ATTACK", type, point.id())) {
                    spawned++;
                }
                if (spawnOnePadSupply(level, stationType, point.defend(), "DEFEND", type, point.id())) {
                    spawned++;
                }
            }
        }
        Espetro.LOGGER.info("载具坑补给站预放完成: {} 个 (维度 {})", spawned, level.dimension().location());
        return spawned;
    }

    /**
     * 抢滩前哨载具点解锁后，为这些点补上载具坑补给站（只补该阵营一侧）。
     */
    public int spawnOutpostSupplyStations(ServerLevel level, String team) {
        if (org.espetro.team.TeamDisplayNames.isVehicleDisabled()) {
            return 0;
        }
        if (level == null || team == null) return 0;
        EntityType<?> stationType = BuiltInRegistries.ENTITY_TYPE
            .getOptional(SUPPLY_STATION_ID).orElse(null);
        if (stationType == null) {
            return 0;
        }
        int spawned = 0;
        for (Map.Entry<String, Map<String, VehicleConfig.VehicleTypeConfig>> formation
                : VehicleConfig.getAllConfigs().entrySet()) {
            for (Map.Entry<String, VehicleConfig.VehicleTypeConfig> entry
                    : formation.getValue().entrySet()) {
                String type = entry.getKey();
                VehicleConfig.VehicleTypeConfig cfg = entry.getValue();
                if (cfg == null || !cfg.hasOutpostPoints(team)
                    || !org.espetro.vehicle.OutpostSpawnGate.isUnlocked(cfg.outpostActivateAfterBatch)) {
                    continue;
                }
                List<VehicleConfig.DeploymentPointConfig> points = "ATTACK".equalsIgnoreCase(team)
                    ? cfg.outpostAttack : cfg.outpostDefend;
                for (int i = 0; i < points.size(); i++) {
                    VehicleConfig.DeploymentPointConfig point = points.get(i);
                    if (point == null || point.position == null || point.position.length < 3) {
                        continue;
                    }
                    int[] p = point.position;
                    VehSpawnSnapshot.Pose pose = new VehSpawnSnapshot.Pose(
                        p[0] + 0.5D, p[1], p[2] + 0.5D, point.yaw);
                    if (spawnOnePadSupply(level, stationType, pose, team, type,
                            "outpost_" + type + "_" + i)) {
                        spawned++;
                    }
                }
            }
        }
        return spawned;
    }

    public int clearPadSupplyStations(@Nullable ServerLevel level) {        if (level == null) return 0;
        String dimension = level.dimension().location().toString();
        int removed = 0;
        boolean mappedStationsChanged = false;
        for (SupplyStationSnapshot snapshot
                : new ArrayList<>(mappedSupplyStations.values())) {
            if (!dimension.equals(snapshot.dimension())) {
                continue;
            }
            Entity entity = level.getEntity(snapshot.id());
            if (entity != null && !entity.isRemoved()
                && isPadSupplyStation(entity)) {
                entity.discard();
                removed++;
            }
            mappedStationsChanged |= mappedSupplyStations.remove(snapshot.id()) != null;
        }
        if (mappedStationsChanged) {
            EspetroAPI.markTacticalMapStateDirty();
        }
        return removed;
    }

    /**
     * 开局时在双方主重生点旁各生成一个 Dragonrise 弹药补给站实体。
     * 幂等：先生成前清除本维度旧的主重生点补给站。
     */
    public int spawnMainBaseSupplyStations(ServerLevel level) {
        if (level == null) return 0;
        clearMainBaseSupplyStations(level);

        EntityType<?> stationType = BuiltInRegistries.ENTITY_TYPE.getOptional(SUPPLY_STATION_ID).orElse(null);
        if (stationType == null) {
            Espetro.LOGGER.warn("未注册实体 {}，跳过主重生点补给站生成", SUPPLY_STATION_ID);
            return 0;
        }

        int spawned = 0;
        for (String team : new String[]{"ATTACK", "DEFEND"}) {
            java.util.List<SpawnPointConfig.SpawnPoint> spawns = SpawnPointConfig.getSpawnPoints(team);
            for (int i = 0; i < spawns.size(); i++) {
                SpawnPointConfig.SpawnPoint spawn = spawns.get(i);
                if (spawn == null) continue;
                if (spawnOneMainBaseSupply(level, stationType, spawn, team + "#" + i)) {
                    spawned++;
                }
            }
        }
        Espetro.LOGGER.info("主重生点弹药补给站生成完成: {} 个 (维度 {})",
            spawned, level.dimension().location());
        return spawned;
    }

    /**
     * 移除本维度由本类生成的主重生点补给站实体。
     */
    public int clearMainBaseSupplyStations(@Nullable ServerLevel level) {
        if (level == null) return 0;
        String dimension = level.dimension().location().toString();
        int removed = 0;
        boolean mappedStationsChanged = false;
        for (SupplyStationSnapshot snapshot
                : new ArrayList<>(mappedSupplyStations.values())) {
            if (!dimension.equals(snapshot.dimension())) {
                continue;
            }
            Entity entity = level.getEntity(snapshot.id());
            if (entity != null && !entity.isRemoved()
                && entity.getTags().contains(MAIN_BASE_SUPPLY_TAG)) {
                entity.discard();
                removed++;
                mappedStationsChanged |= mappedSupplyStations.remove(snapshot.id()) != null;
            }
        }
        if (mappedStationsChanged) {
            EspetroAPI.markTacticalMapStateDirty();
        }
        return removed;
    }

    private boolean spawnOneMainBaseSupply(ServerLevel level, EntityType<?> stationType,
                                           SpawnPointConfig.SpawnPoint spawn, String team) {
        BlockPos stationPos = getMainBaseSupplyPosition(spawn);
        // 修 A：同 placeOne —— 放置时目标区块可能已被常规卸载，先临时补票加载，
        // 放置结束后释放（失败路径也会释放）。
        ChunkPos ticket = ChunkTickets.acquire(level, stationPos);
        if (!level.hasChunkAt(stationPos)) {
            ChunkTickets.release(level, ticket);
            Espetro.LOGGER.warn("主重生点补给站区块尚未预载，跳过 {} ({})",
                stationPos, team);
            return false;
        }

        try {
            Entity entity = stationType.create(level);
            if (entity == null) {
                Espetro.LOGGER.warn("无法创建主重生点补给站实体 at {} ({})", stationPos, team);
                return false;
            }

            double x = stationPos.getX() + 0.5;
            double y = stationPos.getY();
            double z = stationPos.getZ() + 0.5;
            entity.setPos(x, y, z);
            entity.setYRot(spawn.yaw);
            entity.setYHeadRot(spawn.yaw);
            entity.setCustomName(Component.literal(SUPPLY_STATION_DISPLAY_NAME));
            entity.setCustomNameVisible(false);
            entity.addTag(MAIN_BASE_SUPPLY_TAG);
            entity.addTag(MAIN_BASE_SUPPLY_TAG + "_team_" + team);
            applySupplyStationMapTags(entity, team, "main_base_" + team);

            // Full FE if the station exposes energy — never Entity#load partial NBT.
            fillVehicleEnergy(entity, Integer.MAX_VALUE);

            if (!level.addFreshEntity(entity)) {
                entity.discard();
                Espetro.LOGGER.warn("主重生点补给站未能加入世界 at {} ({})", stationPos, team);
                return false;
            }
            // 方案 B：稍后重发 spawn 包，兜底客户端区块未就绪导致的丢失
            scheduleSpawnResend(entity);
        } finally {
            ChunkTickets.release(level, ticket);
        }
        return true;
    }

    /**
     * 主重生点朝向右侧 3 格，Y 与重生点同高。
     */
    public static BlockPos getMainBaseSupplyPosition(SpawnPointConfig.SpawnPoint spawn) {
        float yawRad = spawn.yaw * ((float) Math.PI / 180f);
        // Minecraft yaw: 0 = +Z，90 = -X。右侧 = (-cos, -sin)
        double rightX = -Mth.cos(yawRad);
        double rightZ = -Mth.sin(yawRad);
        int x = Mth.floor(spawn.x + rightX * MAIN_BASE_SUPPLY_SIDE_OFFSET);
        int y = Mth.floor(spawn.y);
        int z = Mth.floor(spawn.z + rightZ * MAIN_BASE_SUPPLY_SIDE_OFFSET);
        return new BlockPos(x, y, z);
    }

    private boolean spawnOnePadSupply(ServerLevel level, EntityType<?> stationType,
                                      @Nullable VehSpawnSnapshot.Pose pose, String team,
                                      String vehicleType, String pitId) {
        if (pose == null) return false;
        BlockPos stationPos = getSupplyStationPosition(pose);
        if (!level.hasChunkAt(stationPos)) {
            Espetro.LOGGER.warn("载具坑补给站区块尚未预载，跳过 {} ({}/{})",
                stationPos, vehicleType, pitId);
            return false;
        }

        Entity entity = stationType.create(level);
        if (entity == null) {
            Espetro.LOGGER.warn("无法创建补给站实体 at {} ({}/{})", stationPos, vehicleType, pitId);
            return false;
        }

        double x = stationPos.getX() + 0.5;
        double y = stationPos.getY();
        double z = stationPos.getZ() + 0.5;
        entity.setPos(x, y, z);
        entity.setYRot(pose.yaw());
        entity.setYHeadRot(pose.yaw());
        entity.setCustomName(Component.literal(SUPPLY_STATION_DISPLAY_NAME));
        entity.setCustomNameVisible(false);
        entity.addTag(PAD_SUPPLY_TAG);
        entity.addTag("espetro_pad_type_" + vehicleType);
        entity.addTag("espetro_pad_id_" + pitId);
        applySupplyStationMapTags(entity, team, "pad_" + vehicleType + "_" + pitId + "_" + team);

        // Full FE if the station exposes energy — never Entity#load partial NBT.
        fillVehicleEnergy(entity, Integer.MAX_VALUE);

        if (!level.addFreshEntity(entity)) {
            entity.discard();
            Espetro.LOGGER.warn("补给站未能加入世界 at {} ({}/{})", stationPos, vehicleType, pitId);
            return false;
        }
        // 方案 B：稍后重发 spawn 包，兜底客户端区块未就绪导致的丢失
        scheduleSpawnResend(entity);
        return true;
    }

    /**
     * Whether this entity is a Dragonrise ammo supply station (item-placeable vehicle pad station).
     */
    public static boolean isAmmoSupplyStationEntity(@Nullable Entity entity) {
        if (entity == null) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        return SUPPLY_STATION_ID.equals(id);
    }

    /**
     * Whether the stack is the Dragonrise ammo supply station deployer item.
     */
    public static boolean isSupplyStationDeployerItem(@Nullable net.minecraft.world.item.ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        return SUPPLY_STATION_ITEM_ID.equals(id);
    }

    /**
     * Already registered for ESPoints tactical map (pad pre-spawn or commander place).
     */
    public static boolean isMappedSupplyStation(@Nullable Entity entity) {
        if (entity == null) {
            return false;
        }
        if (entity.getTags().contains(SUPPLY_STATION_TAG)
            || entity.getTags().contains(PAD_SUPPLY_TAG)) {
            return true;
        }
        CompoundTag data = entity.getPersistentData();
        return data.contains(SUPPLY_STATION_TEAM_KEY)
            || data.contains(SUPPLY_STATION_ID_KEY);
    }

    /**
     * Tag a player-placed commander supply station so ESPoints SyncBastions includes it
     * on the tactical map for the owning team.
     *
     * @param team ATTACK / DEFEND (or null to leave team inference to ESPoints)
     */
    public static void tagCommanderSupplyStation(@Nullable Entity entity, @Nullable String team) {
        if (entity == null || !isAmmoSupplyStationEntity(entity)) {
            return;
        }
        if (isMappedSupplyStation(entity) && entity.getTags().contains(SUPPLY_STATION_TAG)) {
            // Ensure display name for map label even if partially tagged
            if (entity.getCustomName() == null) {
                entity.setCustomName(Component.literal(SUPPLY_STATION_DISPLAY_NAME));
                entity.setCustomNameVisible(false);
            }
            return;
        }
        String stationId = "commander_" + entity.getUUID();
        applySupplyStationMapTags(entity, team, stationId);
        Espetro.LOGGER.info("指挥官载具补给站已标记: team={} id={} at {}",
            team, stationId, entity.blockPosition());
    }

    /**
     * Apply tags + persistent data that ESPoints CapturePointManager scans each tick.
     */
    public static void applySupplyStationMapTags(@Nullable Entity entity, @Nullable String team,
                                                 @Nullable String stationId) {
        if (entity == null) {
            return;
        }
        entity.setCustomName(Component.literal(SUPPLY_STATION_DISPLAY_NAME));
        entity.setCustomNameVisible(false);
        entity.addTag(SUPPLY_STATION_TAG);

        if (team != null && !team.isBlank()) {
            String normalized = team.trim().toUpperCase(Locale.ROOT);
            entity.addTag(SUPPLY_STATION_TEAM_KEY + "_" + normalized);
            entity.addTag("espetro_team_" + normalized);

            CompoundTag data = entity.getPersistentData();
            data.putString(SUPPLY_STATION_TEAM_KEY, normalized);
            if (stationId != null && !stationId.isBlank()) {
                data.putString(SUPPLY_STATION_ID_KEY, stationId);
                entity.addTag(SUPPLY_STATION_ID_KEY + "_" + stationId);
            }
            BlockPos pos = entity.blockPosition();
            data.putInt(SUPPLY_STATION_X_KEY, pos.getX());
            data.putInt(SUPPLY_STATION_Y_KEY, pos.getY());
            data.putInt(SUPPLY_STATION_Z_KEY, pos.getZ());
        } else if (stationId != null && !stationId.isBlank()) {
            entity.getPersistentData().putString(SUPPLY_STATION_ID_KEY, stationId);
        }
    }

    /**
     * Offset pit pose laterally (right of facing) so the station sits beside the vehicle pad.
     */
    public static BlockPos getSupplyStationPosition(VehSpawnSnapshot.Pose pose) {
        float yawRad = pose.yaw() * ((float) Math.PI / 180f);
        // Minecraft yaw: 0 = south (+Z), 90 = west (-X). Forward = (-sin, cos); right = (-cos, -sin)?
        // Forward: (-sin(yaw), cos(yaw)); right (perpendicular): (-cos(yaw), -sin(yaw)) for +90° CW.
        double rightX = -Mth.cos(yawRad);
        double rightZ = -Mth.sin(yawRad);
        int x = Mth.floor(pose.x() + rightX * SUPPLY_SIDE_OFFSET);
        int y = Mth.floor(pose.y());
        int z = Mth.floor(pose.z() + rightZ * SUPPLY_SIDE_OFFSET);
        return new BlockPos(x, y, z);
    }

    private static boolean isPadSupplyStation(Entity entity) {
        return entity != null && (entity.getTags().contains(PAD_SUPPLY_TAG)
            || entity.getTags().contains(SUPPLY_STATION_TAG));
    }

    @Nullable
    private Entity findEntity(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }

    private boolean isDeployedVehicleEntity(Entity entity) {
        return entity.getTags().contains(VEHICLE_TAG) || activeVehicleIds.contains(entity.getUUID());
    }

    /**
     * 获取载具类型的显示名（含颜色），优先从配置读取
     */
    public static String getDisplayName(String factionId, String vehicleType) {
        VehicleConfig.VehicleTypeConfig cfg = VehicleConfig.getVehicleConfig(factionId, vehicleType);
        if (cfg != null && cfg.displayName != null) {
            return cfg.displayName;
        }
        return vehicleType;
    }

    /**
     * 向指挥官发送可点击的载具部署信息
     */
    public static void sendDeployChatMessages(ServerPlayer player, String factionId) {
        player.sendSystemMessage(Component.literal(""));
        player.sendSystemMessage(Component.empty()
            .append(Component.literal("════ ").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFAA00)).withBold(true)))
            .append(Component.literal("载具部署面板").withStyle(Style.EMPTY.withColor(0xFFAA00).withBold(true)))
            .append(Component.literal(" ════").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(0xFFAA00)).withBold(true))));
        player.sendSystemMessage(Component.literal("编制: ").withStyle(Style.EMPTY.withColor(0xAAAAAA))
            .append(Component.literal(getFactionDisplayName(factionId)).withStyle(Style.EMPTY.withColor(0x00FFAA))));
        player.sendSystemMessage(Component.literal("载具将按 JSON 配置的部署位置生成。").withStyle(Style.EMPTY.withColor(0x888888)));
        player.sendSystemMessage(Component.literal(""));

        Map<String, VehicleConfig.VehicleTypeConfig> configs = VehicleConfig.getFactionVehicles(factionId);
        if (configs.isEmpty()) {
            player.sendSystemMessage(Component.literal("§c当前编制无载具配置。"));
            return;
        }

        for (Map.Entry<String, VehicleConfig.VehicleTypeConfig> entry : configs.entrySet()) {
            String type = entry.getKey();
            VehicleConfig.VehicleTypeConfig cfg = entry.getValue();
            String displayName = getDisplayName(factionId, type);
            int current = getInstance().getActiveCount(factionId, type);
            long cooldown = getInstance().getCooldownRemaining(factionId, type);
            String status = cooldown > 0 ? "§c冷却 " + (cooldown / 1000) + "s" : (current >= cfg.max ? "§6已满" : "§a就绪");

            player.sendSystemMessage(Component.empty()
                .append(Component.literal("▸ " + displayName + "  ").withStyle(Style.EMPTY.withColor(0xFFFFFF)))
                .append(Component.literal(status + " (" + current + "/" + cfg.max + " | " + cfg.respawnMinutes + "分钟刷新)").withStyle(Style.EMPTY.withColor(0xAAAAAA))));
            player.sendSystemMessage(Component.empty()
                .append(Component.literal("  [")
                    .withStyle(Style.EMPTY.withColor(0x555555)))
                .append(Component.literal("点击部署")
                    .withStyle(Style.EMPTY
                        .withColor(TextColor.fromRgb(0x55FF55))
                        .withBold(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/vehicle spawn " + quoteCommandString(type)))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            Component.literal("§a点击部署 " + displayName))))
                )
                .append(Component.literal("]").withStyle(Style.EMPTY.withColor(0x555555)))
            );
        }

        player.sendSystemMessage(Component.literal(""));
        player.sendSystemMessage(Component.literal("输入 /vehicle list 查看实时状态").withStyle(Style.EMPTY.withColor(0x888888)));
    }

    private static String getFactionDisplayName(String factionId) {
        return switch (factionId) {
            case "pla_medium_brigade" -> "PLA中型合成旅";
            case "pla_heavy_brigade" -> "PLA重型合成旅";
            case "russia_army" -> "俄罗斯陆上部队";
            case "russia_logistics" -> "俄罗斯支援部队";
            case "us_cavalry" -> "美国第一骑兵旅";
            case "us_airborne" -> "美国141空降部队";
            case "middle_east_militia" -> "中东联合武装";
            case "ukraine_irregular" -> "乌萨克非正规武装";
            default -> factionId;
        };
    }

    private static String quoteCommandString(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
