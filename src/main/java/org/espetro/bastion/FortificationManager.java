package org.espetro.bastion;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;
import org.espetro.Espetro;
import org.espetro.compat.create.CreateBlueprintBridge;
import org.espetro.compat.create.CreateBlueprintTemplateCache;
import org.espetro.dimension.BattlefieldWorldManager;
import org.espetro.logistics.LogisticsConfig;
import org.espetro.mapconfig.BattlefieldContext;
import org.espetro.network.FortificationBlueprintSyncPacket;
import org.espetro.network.FortificationPreviewPacket;
import org.espetro.network.FortificationProgressPacket;
import org.espetro.network.NetworkManager;
import org.espetro.team.GamePhase;
import org.espetro.team.GameStateManager;
import org.espetro.team.SquadManager;
import org.espetro.team.VoteManager;
import org.espetro.vehicle.VehicleManager;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-authoritative preview, construction, damage and repair state. */
public final class FortificationManager {
    /** Legacy action ids remain aliases; the definitions themselves are JSON v2 entries. */
    public static final String BUILTIN_RADIO = "builtin_radio";
    public static final String BUILTIN_HAB = "builtin_hab";
    private static final double PLACE_REACH = 6.0D;
    private static final long PREVIEW_LIFETIME_TICKS = 1_200L;
    private static final long WORK_INTERVAL_TICKS = 5L;
    /**
     * 同一工事部件两次受击的最短间隔（tick）。
     *
     * <p>爆炸会经由多条钩子（CustomExplosion 逐方块、ExplosionEvent.Detonate 兜底、
     * 卓越前线自己的 level#destroyBlock）同时回调，必须去重；但**不能**像过去那样
     * 「一个方块整场只吃一次伤害」，否则爆炸/炮弹对工事的累计伤害会被锁在上限的
     * {@code (1 - 减免)}，表现为血条卡在固定百分比再也打不动。</p>
     */
    private static final long PART_DAMAGE_INTERVAL_TICKS = 2L;
    private static final FortificationManager INSTANCE = new FortificationManager();

    private final Map<UUID, Construction> constructions = new HashMap<>();
    private final Map<String, UUID> positionIndex = new HashMap<>();
    private final Map<String, PlacedFort> placed = new HashMap<>();
    private final Map<UUID, UUID> entityIndex = new HashMap<>();
    private final Map<UUID, UUID> bastionIndex = new HashMap<>();
    private final Map<UUID, Boolean> damageableEntityIndex = new HashMap<>();
    private final Map<UUID, PreviewSession> previews = new HashMap<>();
    private final Map<UUID, Long> lastWorkTick = new HashMap<>();
    /** 部件的最近受击 tick（键为 {@link #posKey}），只用于爆炸去重。 */
    private final Map<String, Long> lastPartDamageTick = new HashMap<>();
    /**
     * 单次爆炸的命中部件缓冲：同一次爆炸命中的部件先收集，再在 tick 末**一次性**结算。
     *
     * <p>过去是「每命中一个部件就扣一次」，而单件伤害是 {@code ceil(SV/部件数)}，
     * 于是一次覆盖全部部件的爆炸总伤害恒等于 {@code SV × (1-减免)}——不管工事多大、
     * 多少部件，爆炸减免 0.5 就是“两发必掉”，配置看上去完全没生效。现在总伤害只跟
     * 覆盖比例与爆炸威力有关，减免只乘一次。</p>
     */
    private final Map<UUID, PendingExplosion> pendingExplosions = new HashMap<>();
    /**
     * 减免后不足 1 点的伤害余量（按工事累计）。
     *
     * <p>{@code projectile: 0.95} 时单件伤害只有 0.85 点，旧代码用 {@code Math.max(1, …)}
     * 把它抬到 1 点，等于“配置成 0.95 和配置成 0 完全一样”。现在小数部分会累计，
     * 取整后扣血。</p>
     */
    private final Map<UUID, Double> damageResidue = new HashMap<>();
    private final FortificationSpatialIndex spatialIndex = new FortificationSpatialIndex();
    private final FortificationBuildPipeline buildPipeline = new FortificationBuildPipeline();
    /** 记录已向每个玩家下发过的 Create 蓝图模板哈希，避免重复传输字节。 */
    private final Map<UUID, Set<String>> sentBlueprintHashes = new HashMap<>();
    private long pipelineTickCounter;
    private static volatile byte[] cachedEntityPlaceholderGz;
    private static volatile String cachedEntityPlaceholderHash;

    private FortificationManager() {
    }

    public static FortificationManager getInstance() {
        return INSTANCE;
    }

    /**
     * 是否存在任何在建或已建工事。热重载会替换工事定义对象，
     * 已有工事会失效，因此 {@code /espetro fort reload} 以此为门槛。
     */
    public boolean hasActiveConstructions() {
        return !constructions.isEmpty() || !placed.isEmpty();
    }

    public record PlacedFort(String fortId, String team, @Nullable UUID radioId,
                             String dimension, BlockPos pos, @Nullable UUID entityId,
                             UUID mapId) {
    }

    /**
     * 已建成工事的只读快照（副本）。战术地图等外部集成从这里取固定武器位置，
     * 不会看到内部 Map，也不会在遍历时因服务端线程增删而抛并发异常。
     */
    public List<PlacedFort> placedForts() {
        return new ArrayList<>(placed.values());
    }

    /**
     * 战术地图用的固定武器快照：只含 {@code fixed_weapon.enabled} 的工事。
     * 判定复用与 {@link #isFixedWeaponEntity(Entity)} / F 轮盘完全相同的
     * {@code def.fixedWeapon.enabled} 语义，不引入第二套规则。
     * 定义已被热重载移除的残留工事会被跳过。
     */
    public List<PlacedFixedWeapon> placedFixedWeapons() {
        List<PlacedFixedWeapon> result = new ArrayList<>();
        for (PlacedFort fort : placedForts()) {
            FortificationConfig.FortificationDef def = FortificationConfig.get(fort.fortId());
            if (!isFixedWeaponDefinition(def)) continue;
            result.add(new PlacedFixedWeapon(fort.fortId(), fort.team(), fort.dimension(),
                fort.pos(), mapIconOf(def)));
        }
        return result;
    }

    /** 与 {@link #isFixedWeaponEntity(Entity)} 同一判定：{@code fixed_weapon.enabled}。 */
    public static boolean isFixedWeaponDefinition(
            @Nullable FortificationConfig.FortificationDef def) {
        return def != null && def.fixedWeapon != null && def.fixedWeapon.enabled;
    }

    /** 编制里给该工事配置的战术地图图标文件名；缺省/空 = null，交给客户端默认映射。 */
    @Nullable
    private static String mapIconOf(FortificationConfig.FortificationDef def) {
        if (def.mapIcon == null) return null;
        String icon = def.mapIcon.trim();
        return icon.isEmpty() ? null : icon;
    }

    /** 固定武器在地图上需要的最小信息（不含世界/区块引用）。 */
    public record PlacedFixedWeapon(String fortId, String team, String dimension,
                                    BlockPos pos, @Nullable String mapIcon) {
    }

    public record RadioConstructionProgress(BlockPos position, int progress, int required) {
    }

    public enum DamageKind { EXPLOSION, PROJECTILE, DIRECT_BREAK }

    private enum Kind { STRUCTURE, ENTITY }

    private record Slot(int templateIndex, BlockPos offset, @Nullable BlockState state,
                        @Nullable CompoundTag blockEntityNbt,
                        FortificationTemplateCompiler.Touch touch) {
    }

    private record Blueprint(Kind kind, String id, String displayName,
                             FortificationConfig.ConstructionProfile profile,
                             List<Slot> slots,
                             FortificationConfig.FortificationDef definition,
                             @Nullable FortificationTemplateCompiler.CompiledTemplate template) {
    }

    private record PreviewSession(UUID token, String dimension, Blueprint blueprint,
                                  String team, long expiresAt,
                                  boolean createBlueprintMode,
                                  @Nullable CreateBlueprintBridge.IssuedSlot issuedSlot) {
    }

    private static final class Construction {
        final UUID id = UUID.randomUUID();
        final Blueprint blueprint;
        final String team;
        final String dimension;
        final BlockPos anchor;
        final Direction facing;
        final Rotation rotation;
        final Mirror mirror;
        final boolean blueprintTransform;
        final List<WorldSlot> finalSlots;
        final List<BlockPos> footprint;
        final Set<BlockPos> missing = new HashSet<>();
        final Set<UUID> spawnedEntities = new HashSet<>();
        final Set<UUID> settledEntityParts = new HashSet<>();
        final UUID radioId;
        final UUID mapId;
        /** 建造者所属编制 id（阵营）；null = 未分配编制。用于 {@code max_per_faction} 计数。 */
        @Nullable
        final String faction;
        @Nullable
        final UUID builderId;
        int progress;
        int structuralValue;
        boolean complete;
        boolean materializing;
        boolean fallbackMode;
        UUID entityId;
        UUID bastionId;

        Construction(Blueprint blueprint, String team, String dimension, BlockPos anchor,
                     Direction facing, Rotation rotation, Mirror mirror, boolean blueprintTransform,
                     List<WorldSlot> finalSlots, List<BlockPos> footprint,
                     @Nullable UUID radioId, @Nullable String faction, @Nullable UUID builderId) {
            this.blueprint = blueprint;
            this.team = team;
            this.dimension = dimension;
            this.anchor = anchor.immutable();
            this.facing = facing;
            this.rotation = rotation == null ? Rotation.NONE : rotation;
            this.mirror = mirror == null ? Mirror.NONE : mirror;
            this.blueprintTransform = blueprintTransform;
            this.finalSlots = List.copyOf(finalSlots);
            this.footprint = List.copyOf(footprint);
            this.radioId = radioId;
            this.mapId = stableMapId(dimension, anchor);
            this.faction = faction;
            this.builderId = builderId;
        }

        int required() { return blueprint.profile.requiredProgress; }
    }

    /** 一次爆炸对某个工事的命中部件集合，{@code attacker} 取第一条命中的来源。 */
    private record PendingExplosion(Set<BlockPos> parts, @Nullable Entity attacker) {
    }

    private record WorldSlot(int templateIndex, BlockPos pos, @Nullable BlockState state,
                             @Nullable CompoundTag blockEntityNbt,
                             FortificationTemplateCompiler.Touch touch) {
    }

    public void reset() {
        for (PlacedFort fort : new ArrayList<>(placed.values())) {
            VehicleManager.getInstance().unregisterMappedSupplyStation(fort.mapId());
        }
        MinecraftServer server = Espetro.getServer();
        if (server != null) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                PreviewSession session = previews.get(player.getUUID());
                if (session != null && session.createBlueprintMode) {
                    CreateBlueprintBridge.reclaimManagedBlueprint(player, session.issuedSlot);
                } else {
                    CreateBlueprintBridge.removeAllManagedFromInventory(player);
                }
            }
        }
        buildPipeline.reset();
        constructions.clear();
        positionIndex.clear();
        placed.clear();
        entityIndex.clear();
        damageableEntityIndex.clear();
        bastionIndex.clear();
        previews.clear();
        sentBlueprintHashes.clear();
        lastWorkTick.clear();
        lastPartDamageTick.clear();
        pendingExplosions.clear();
        damageResidue.clear();
        spatialIndex.clear();
        pipelineTickCounter = 0L;
    }

    /** 清理单个玩家的瞬态预览与限流状态（不含世界扫描）。 */
    public void clearPlayer(UUID playerId) {
        if (playerId == null) return;
        previews.remove(playerId);
        sentBlueprintHashes.remove(playerId);
        lastWorkTick.remove(playerId);
    }

    /** 玩家是否正持有有效的 Create 受控蓝图预览会话。 */
    public boolean hasCreatePreview(@Nullable UUID playerId) {
        if (playerId == null) return false;
        PreviewSession session = previews.get(playerId);
        return session != null && session.createBlueprintMode;
    }

    /** 供事件守卫在玩家死亡/登出/切维/开外部容器时主动回收受控蓝图并关闭预览。 */
    public void cancelActivePreviewForPlayer(@Nullable ServerPlayer player) {
        if (player == null) return;
        PreviewSession session = previews.remove(player.getUUID());
        if (session != null && session.createBlueprintMode) {
            CreateBlueprintBridge.reclaimManagedBlueprint(player, session.issuedSlot);
        } else {
            CreateBlueprintBridge.removeAllManagedFromInventory(player);
        }
    }

    /** 轮盘选中工事：校验权限后优先签发 Create 6.0.8 蓝图，未安装 Create 或满背包时降级原生线框。 */
    @Nullable
    public String beginPreview(ServerPlayer player, String fortId) {
        String common = validateCommon(player);
        if (common != null) return common;
        String team = normalizeTeam(Espetro.getPlayerTeam(player));
        if (team == null) return "§c无法确定队伍。";

        Blueprint blueprint = createBlueprint(fortId, team);
        if (blueprint == null) return "§c工事配置无效或缺少所需模组。";
        String roleError = validateSelectionRole(player, blueprint);
        if (roleError != null) return roleError;
        String limitError = checkFactionLimit(player, blueprint.definition);
        if (limitError != null) return limitError;

        // 切换工事预览前，先回收旧会话可能持有的受控蓝图并还原原装备
        PreviewSession oldSession = previews.remove(player.getUUID());
        if (oldSession != null && oldSession.createBlueprintMode) {
            CreateBlueprintBridge.reclaimManagedBlueprint(player, oldSession.issuedSlot);
        }

        UUID token = UUID.randomUUID();
        String dimension = player.level().dimension().location().toString();
        long expiresAt = player.serverLevel().getGameTime() + PREVIEW_LIFETIME_TICKS;

        if (CreateBlueprintBridge.isCreateLoaded()) {
            byte[] gz = resolveBlueprintNbtGz(blueprint);
            String hash = resolveBlueprintHash(blueprint);
            Vec3i bounds = blueprint.template != null ? blueprint.template.size() : new Vec3i(1, 1, 1);
            if (gz.length > 0 && gz.length <= FortificationBlueprintSyncPacket.MAX_BLUEPRINT_BYTES) {
                CreateBlueprintTemplateCache.putCompressed(hash, gz);
                CreateBlueprintBridge.IssuedSlot issued = CreateBlueprintBridge.issueManagedBlueprint(
                    player, token, blueprint.id, blueprint.displayName, hash, bounds);
                if (issued != null) {
                    boolean firstTime = sentBlueprintHashes
                        .computeIfAbsent(player.getUUID(), ignored -> new HashSet<>())
                        .add(hash);
                    byte[] payload = firstTime ? gz : new byte[0];
                    NetworkManager.sendFortificationBlueprintSync(player,
                        new FortificationBlueprintSyncPacket(
                            hash, blueprint.id, blueprint.displayName, payload, issued.blueprintHotbarSlot()));
                    previews.put(player.getUUID(), new PreviewSession(
                        token, dimension, blueprint, team, expiresAt, true, issued));
                    player.displayClientMessage(Component.literal(
                        "§b[工事蓝图] §f已装备 " + blueprint.displayName
                            + " §7（右键放置投影，按住 Alt 切工具，选择打印确认部署）"), true);
                    return null;
                }
                player.displayClientMessage(
                    Component.literal("§e背包已满，无法签发机械动力蓝图，已自动切换为线框预览模式。"), true);
            }
        }

        previews.put(player.getUUID(), new PreviewSession(
            token, dimension, blueprint, team, expiresAt, false, null));
        List<FortificationPreviewPacket.Offset> offsets = blueprint.slots.stream()
            .map(slot -> new FortificationPreviewPacket.Offset(
                slot.offset.getX(), slot.offset.getY(), slot.offset.getZ()))
            .toList();
        NetworkManager.NET.send(PacketDistributor.PLAYER.with(() -> player),
            new FortificationPreviewPacket(token, blueprint.id, blueprint.displayName, offsets));
        return null;
    }

    @Nullable
    public String cancelPreview(ServerPlayer player, @Nullable UUID token) {
        PreviewSession preview = previews.get(player.getUUID());
        if (preview != null && (token == null || preview.token.equals(token))) {
            previews.remove(player.getUUID());
            if (preview.createBlueprintMode) {
                CreateBlueprintBridge.reclaimManagedBlueprint(player, preview.issuedSlot);
            }
        } else {
            CreateBlueprintBridge.removeAllManagedFromInventory(player);
        }
        return null;
    }

    /** 原生线框预览确认入口（未安装 Create 或背包满降级时使用）。 */
    @Nullable
    public String confirmPreview(ServerPlayer player, UUID token, BlockPos anchor, Direction facing) {
        PreviewSession preview = validatePreviewSession(player, token);
        if (preview == null) {
            return previewSessionError(player, token);
        }
        String common = validateCommon(player);
        if (common != null) return common;
        if (facing == null || !facing.getAxis().isHorizontal()) return "§c无效的工事方向。";
        BlockPos serverTarget = raycastPlacePos(player);
        if (serverTarget == null || !serverTarget.equals(anchor)
            || player.getEyePosition().distanceToSqr(Vec3.atCenterOf(anchor)) > 64.0D) {
            return "§c放置点已变化，请重新对准后确认。";
        }
        List<WorldSlot> finalSlots = transform(preview.blueprint.slots, anchor, facing);
        return finalizePlacement(player, preview, anchor, facing,
            FortificationTransform.rotation(facing), Mirror.NONE, false, finalSlots);
    }

    /** Create 6.0.8 蓝图全息投影确认入口（携带精确 anchor + Rotation + Mirror）。 */
    @Nullable
    public String confirmBlueprintPreview(ServerPlayer player, UUID token, BlockPos anchor,
                                          Rotation rotation, Mirror mirror) {
        PreviewSession preview = validatePreviewSession(player, token);
        if (preview == null) {
            CreateBlueprintBridge.removeAllManagedFromInventory(player);
            return previewSessionError(player, token);
        }
        String common = validateCommon(player);
        if (common != null) return common;
        if (anchor == null
            || !FortificationPlacementValidator.isWithinReach(
                player.getEyePosition(), anchor, FortificationPlacementValidator.BLUEPRINT_MAX_REACH)) {
            return "§c蓝图部署位置超出允许范围（最大 "
                + (int) FortificationPlacementValidator.BLUEPRINT_MAX_REACH + " 格），请靠近后重新确认。";
        }
        Rotation safeRot = rotation == null ? Rotation.NONE : rotation;
        Mirror safeMirror = mirror == null ? Mirror.NONE : mirror;
        Direction facing = FortificationTransform.toHorizontalFacing(safeRot);
        List<WorldSlot> finalSlots = transformBlueprint(preview.blueprint, anchor, safeRot, safeMirror);
        return finalizePlacement(player, preview, anchor, facing, safeRot, safeMirror, true, finalSlots);
    }

    @Nullable
    private PreviewSession validatePreviewSession(ServerPlayer player, UUID token) {
        PreviewSession preview = previews.get(player.getUUID());
        if (preview == null || !preview.token.equals(token)) return null;
        if (preview.expiresAt < player.serverLevel().getGameTime()) return null;
        if (!preview.dimension.equals(player.level().dimension().location().toString())) return null;
        return preview;
    }

    private String previewSessionError(ServerPlayer player, UUID token) {
        PreviewSession preview = previews.get(player.getUUID());
        if (preview == null || !preview.token.equals(token)) {
            return "§c工事预览已失效，请重新选择。";
        }
        previews.remove(player.getUUID());
        if (preview.createBlueprintMode) {
            CreateBlueprintBridge.reclaimManagedBlueprint(player, preview.issuedSlot);
        }
        if (preview.expiresAt < player.serverLevel().getGameTime()) {
            return "§c工事预览已超时，请重新选择。";
        }
        return "§c你已离开预览所在区域。";
    }

    /** 原生线框与 Create 蓝图共享的权威落地方块与占位块部署入口。 */
    @Nullable
    private String finalizePlacement(ServerPlayer player, PreviewSession preview, BlockPos anchor,
                                     Direction facing, Rotation rotation, Mirror mirror,
                                     boolean blueprintTransform, List<WorldSlot> finalSlots) {
        String roleError = validateSelectionRole(player, preview.blueprint);
        if (roleError != null) return roleError;
        String limitError = checkFactionLimit(player, preview.blueprint.definition);
        if (limitError != null) return limitError;

        ServerLevel level = player.serverLevel();
        List<BlockPos> occupiedCells = finalSlots.stream().map(slot -> slot.pos).toList();
        if (FortificationPlacementValidator.isInsideAnyMainBase(level, occupiedCells)) {
            return "§c不能在主基地保护区范围内建造工事。";
        }
        if (!spaceIsClear(level, finalSlots, player)) {
            return "§c范围内存在活体实体（工事可以顶掉方块，但不能压在玩家或生物身上）。";
        }
        for (WorldSlot slot : finalSlots) {
            if (positionIndex.containsKey(posKey(level, slot.pos))) {
                return "§c该空间已被其他工事占用。";
            }
        }

        PlacementBacking backing = validateBacking(player, preview, anchor);
        if (backing.error != null) return backing.error;
        if (!debitBacking(player, preview.blueprint, backing, anchor)) return "§c建造资源不足。";

        List<BlockPos> footprint = footprint(finalSlots);
        Construction construction = new Construction(preview.blueprint, preview.team,
            preview.dimension, anchor, facing, rotation, mirror, blueprintTransform,
            finalSlots, footprint, backing.radioId, currentFaction(player), player.getUUID());
        if (!placeFoundations(level, construction, 0)) {
            refundBacking(player, preview.blueprint, backing);
            return "§c施工占位块放置失败。";
        }
        registerConstruction(level, construction);
        previews.remove(player.getUUID());
        if (preview.createBlueprintMode) {
            CreateBlueprintBridge.reclaimManagedBlueprint(player, preview.issuedSlot);
        }

        // instant 工事（如电台）：放置即建成，跳过等待施工阶段
        if (preview.blueprint.definition.construction.instant) {
            construction.progress = construction.required();
            if (completeImmediateOrQueued(level, construction, player)) {
                sendProgress(player, construction, true);
                player.sendSystemMessage(Component.literal("§a"
                    + preview.blueprint.displayName + "§a 已直接建成，可立即使用。"));
                return null;
            }
            construction.progress = 0;
            updateFoundationStage(level, construction);
            sendProgress(player, construction, true);
            player.sendSystemMessage(Component.literal(
                "§e最终空间被占用，已改为普通施工：清空后等待自动建成或用工兵铲修建。"));
            return null;
        }
        sendProgress(player, construction, true);
        int autoSeconds = preview.blueprint.definition.construction.autoBuildSeconds;
        if (autoSeconds > 0) {
            player.sendSystemMessage(Component.literal("§a施工占位块已部署，预计 §e" + autoSeconds
                + " 秒§a后自动变为真实工事（施工期间可用工兵铲左键加速）。"));
        } else {
            player.sendSystemMessage(Component.literal("§a施工范围已确认，按住工兵铲左键开始修建。"));
        }
        return null;
    }

    private static byte[] resolveBlueprintNbtGz(Blueprint blueprint) {
        if (blueprint.template != null && blueprint.template.cleanBlueprintNbtGz() != null
            && blueprint.template.cleanBlueprintNbtGz().length > 0) {
            return blueprint.template.cleanBlueprintNbtGz();
        }
        return entityPlaceholderBlueprintGz();
    }

    private static String resolveBlueprintHash(Blueprint blueprint) {
        if (blueprint.template != null && blueprint.template.blueprintHash() != null
            && !blueprint.template.blueprintHash().isBlank()) {
            return blueprint.template.blueprintHash();
        }
        entityPlaceholderBlueprintGz();
        return cachedEntityPlaceholderHash;
    }

    private static byte[] entityPlaceholderBlueprintGz() {
        byte[] existing = cachedEntityPlaceholderGz;
        if (existing == null) {
            existing = FortificationTemplateCompiler.buildEntityPlaceholderBlueprintGz();
            cachedEntityPlaceholderGz = existing;
            cachedEntityPlaceholderHash = "entity_" + FortificationTemplateCompiler.shortSha256(existing);
        }
        return existing;
    }

    /**
     * 每 tick 驱动工事全生命周期管线：
     * 1) 结算本 tick 爆炸命中；
     * 2) 推进分帧真实方块替换队列（每 tick ≤ 128 格）；
     * 3) 每 10 tick 推进 {@code auto_build_seconds > 0} 的占位块施工进度并在完工后排入真实化队列。
     */
    public void tickPipeline(@Nullable MinecraftServer server) {
        if (server == null) {
            return;
        }
        settleExplosionDamage(server);
        buildPipeline.tickMaterialize();
        pipelineTickCounter++;
        if (pipelineTickCounter % FortificationBuildPipeline.AUTO_ADVANCE_INTERVAL_TICKS != 0) {
            return;
        }
        if (constructions.isEmpty()) {
            return;
        }
        for (Construction c : new ArrayList<>(constructions.values())) {
            if (c == null || c.complete || c.materializing) {
                continue;
            }
            int autoSeconds = c.blueprint.definition.construction.autoBuildSeconds;
            if (autoSeconds <= 0) {
                continue;
            }
            ServerLevel level = levelFor(c);
            if (level == null) {
                continue;
            }
            if (c.progress < c.required()) {
                int step = buildPipeline.nextAutoAdvance(
                    c.id, c.required(), autoSeconds,
                    FortificationBuildPipeline.AUTO_ADVANCE_INTERVAL_TICKS);
                if (step > 0) {
                    c.progress = Math.min(c.required(), c.progress + step);
                    restoreProportional(level, c);
                    updateFoundationStage(level, c);
                    if (c.blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO) {
                        FobSupplyTracker.notifyConstructionProgressChanged(level, c.anchor, c.team);
                    }
                }
            }
            if (c.progress >= c.required() && !c.complete && !c.materializing) {
                ServerPlayer builder = c.builderId == null ? null : server.getPlayerList().getPlayer(c.builderId);
                enqueueCompletion(level, c, builder);
            }
        }
    }

    /** One O(1), per-player-rate-limited shovel operation. */
    public void work(ServerPlayer player, BlockPos target, boolean build) {
        if (player == null || target == null || player.isSpectator() || !player.isAlive()
            || !org.espetro.compat.ConstructionTools.isTool(player.getMainHandItem())
            || !(player.level() instanceof ServerLevel level)
            || player.getEyePosition().distanceToSqr(Vec3.atCenterOf(target)) > 49.0D
            || !isLookingAt(player, target)) return;
        UUID constructionId = positionIndex.get(posKey(level, target));
        Construction construction = constructionId == null ? null : constructions.get(constructionId);
        if (construction == null) return;
        if (!canWork(player, construction, build)) return;
        applyWork(player, level, construction, build);
    }

    public void workEntity(ServerPlayer player, UUID target, boolean build) {
        if (player == null || target == null || player.isSpectator() || !player.isAlive()
            || !org.espetro.compat.ConstructionTools.isTool(player.getMainHandItem())
            || !(player.level() instanceof ServerLevel level)) return;
        UUID constructionId = entityIndex.get(target);
        Construction construction = constructionId == null ? null : constructions.get(constructionId);
        Entity entity = level.getEntity(target);
        if (construction == null || entity == null || player.distanceToSqr(entity) > 49.0D
            || !player.hasLineOfSight(entity)) return;
        if (!canWork(player, construction, build)) return;
        applyWork(player, level, construction, build);
    }

    /**
     * 施工权限：己方可以修/建也可以拆；敌方只能拆（{@code build == false}）。
     *
     * <p>无队伍玩家（旁观者/管理员）不受限制，便于观战与地图编辑。</p>
     */
    private static boolean canWork(ServerPlayer player, Construction construction, boolean build) {
        if (construction == null) return false;
        if (!build) return true; // 拆除：敌我皆可
        if (!isEnemyOf(player, construction.team)) return true;
        player.displayClientMessage(
            Component.literal("§c这是敌方工事，只能拆除，不能修复或继续建造。"), true);
        return false;
    }

    private void applyWork(ServerPlayer player, ServerLevel level, Construction construction,
                           boolean build) {
        long now = level.getGameTime();
        long previous = lastWorkTick.getOrDefault(player.getUUID(), Long.MIN_VALUE / 2);
        if (now - previous < WORK_INTERVAL_TICKS) return;
        lastWorkTick.put(player.getUUID(), now);

        boolean completedBeforeWork = construction.complete;
        int workBefore = completedBeforeWork ? construction.structuralValue : construction.progress;
        if (construction.complete) {
            if (build) {
                construction.structuralValue = Math.min(
                    construction.blueprint.definition.durability.structuralValue,
                    construction.structuralValue
                        + construction.blueprint.definition.durability.repairPerHit);
                restoreProportional(level, construction);
            } else {
                construction.structuralValue = Math.max(0, construction.structuralValue
                    - construction.blueprint.profile.removePerHit);
                if (construction.structuralValue == 0) {
                    destroy(level, construction, player, true, true, true);
                }
            }
        } else if (build) {
            if (construction.materializing) return;
            int old = construction.progress;
            construction.progress = Math.min(construction.required(), old
                + construction.blueprint.profile.buildPerHit);
            restoreProportional(level, construction);
            if (!construction.complete) updateFoundationStage(level, construction);
            if (!construction.complete && construction.progress >= construction.required()) {
                if (!enqueueCompletion(level, construction, player)) {
                    construction.progress = construction.required();
                    player.displayClientMessage(Component.literal("§e最终空间被占用，清空后再次铲击或等待自动建成。"), true);
                }
            }
        } else {
            construction.progress = Math.max(0, construction.progress
                - construction.blueprint.profile.removePerHit);
            if (!construction.complete) updateFoundationStage(level, construction);
            if (construction.progress == 0) {
                destroy(level, construction, player, true, true, true);
            }
        }
        int workAfter = completedBeforeWork ? construction.structuralValue : construction.progress;
        if (!completedBeforeWork || !build) {
            org.espetro.stats.RoundScoring.shovel(player, construction.anchor, construction.blueprint.id(),
                build, workBefore, workAfter);
        }
        if (constructions.containsKey(construction.id)) sendProgress(player, construction, build);
        else NetworkManager.NET.send(PacketDistributor.PLAYER.with(() -> player),
            new FortificationProgressPacket(construction.blueprint.displayName, 0,
                construction.required(), build));
        if (construction.blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO
            && constructions.containsKey(construction.id)) {
            FobSupplyTracker.notifyConstructionProgressChanged(level, construction.anchor, construction.team);
        }
    }

    /** External block destruction; duplicate explosion/break callbacks are idempotent. */
    public void removeAt(ServerLevel level, BlockPos pos) {
        damageAt(level, pos, null);
    }

    /** 爆炸按中心与半径直接对附近工事扣血，不依赖 affectedBlocks 是否包含工事方块。 */
    public void damageNearby(ServerLevel level, net.minecraft.world.phys.Vec3 center,
                             float radius, @Nullable Entity attacker) {
        if (level == null || center == null) return;
        double checkRadius = Math.max(0.0D, radius) + 1.5D;
        double radiusSq = Math.max(0.0D, radius) * Math.max(0.0D, radius);
        damageExplosionParts(level, center, checkRadius, attacker,
            pos -> Vec3.atCenterOf(pos).distanceToSqr(center) <= radiusSq);
    }

    /**
     * Forge's detonation list is the exact set of block cells selected by the
     * vanilla/modded explosion.  The spatial index supplies the broad phase;
     * every intersecting damageable part is then settled independently.
     */
    public void damageExplosion(ServerLevel level, Vec3 center, float radius,
                                Collection<BlockPos> affectedBlocks,
                                @Nullable Entity attacker) {
        if (level == null || center == null || affectedBlocks == null
            || affectedBlocks.isEmpty()) return;
        Set<BlockPos> affected = new HashSet<>();
        for (BlockPos pos : affectedBlocks) {
            if (pos != null) affected.add(pos.immutable());
        }
        if (affected.isEmpty()) return;
        damageExplosionParts(level, center, Math.max(0.0D, radius) + 1.5D,
            attacker, affected::contains);
    }

    private void damageExplosionParts(ServerLevel level, Vec3 center, double checkRadius,
                                      @Nullable Entity attacker,
                                      java.util.function.Predicate<BlockPos> hitPart) {
        String dimension = level.dimension().location().toString();
        AABB query = new AABB(center.x - checkRadius, center.y - checkRadius,
            center.z - checkRadius, center.x + checkRadius, center.y + checkRadius,
            center.z + checkRadius);
        for (UUID id : spatialIndex.query(dimension, query)) {
            Construction construction = constructions.get(id);
            if (construction == null) continue;
            List<WorldSlot> parts = construction.complete
                ? construction.finalSlots.stream()
                    .filter(slot -> slot.touch == FortificationTemplateCompiler.Touch.BLOCK)
                    .toList()
                : List.of();
            if (construction.complete) {
                for (WorldSlot slot : parts) {
                    BlockPos pos = slot.pos;
                    if (!hitPart.test(pos)) continue;
                    if (isCompletedRadioCore(construction, pos)) {
                        destroy(level, construction, attacker, true);
                        break;
                    }
                    markPartMissing(level, construction, slot, pos);
                    noteExplosionHit(construction, pos, attacker);
                }
            } else {
                for (BlockPos pos : construction.footprint) {
                    if (!hitPart.test(pos)) continue;
                    noteExplosionHit(construction, pos, attacker);
                }
            }
        }
    }

    /** 记录一次爆炸对某工事的命中部件；真正的扣血在 {@link #settleExplosionDamage} 里按覆盖比例结算一次。 */
    private void noteExplosionHit(Construction construction, BlockPos pos, @Nullable Entity attacker) {
        PendingExplosion pending = pendingExplosions.get(construction.id);
        if (pending == null) {
            pending = new PendingExplosion(new LinkedHashSet<>(), attacker);
            pendingExplosions.put(construction.id, pending);
        }
        pending.parts().add(pos.immutable());
    }

    /**
     * tick 末统一结算本 tick 收集到的爆炸命中。
     *
     * <p>一次爆炸 = 一次结算：总伤害 = {@code explosion_damage × 覆盖比例}，再乘
     * 一次 {@code damage_reduction.explosion}。覆盖比例按“命中部件数 / 可受伤部件数”算，
     * 因此炸到 6 件沙袋墙的 2 件只有 1/3 伤害，而不再是每件各扣一次。</p>
     */
    public void settleExplosionDamage(MinecraftServer server) {
        if (pendingExplosions.isEmpty() || server == null) return;
        for (UUID id : new ArrayList<>(pendingExplosions.keySet())) {
            PendingExplosion pending = pendingExplosions.remove(id);
            if (pending == null) continue;
            Construction construction = constructions.get(id);
            if (construction == null) {
                damageResidue.remove(id);
                continue;
            }
            ServerLevel level = levelFor(construction);
            if (level == null) {
                damageResidue.remove(id);
                continue;
            }
            int parts = construction.complete
                ? damageablePartCount(construction)
                : Math.max(1, construction.footprint.size());
            double coverage = Math.min(1.0D, pending.parts().size() / (double) parts);
            double raw = Math.max(0.0D,
                construction.blueprint.definition.durability.explosionDamage) * coverage;
            applyDamage(level, construction, pending.attacker(), DamageKind.EXPLOSION, raw);
            if (constructions.containsKey(id)
                && construction.blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO) {
                FobSupplyTracker.notifyConstructionProgressChanged(
                    level, construction.anchor, construction.team);
            }
        }
    }

    public void damageAt(ServerLevel level, BlockPos pos, @Nullable Entity attacker) {
        damageAt(level, pos, attacker, DamageKind.DIRECT_BREAK);
    }

    public void damageAt(ServerLevel level, BlockPos pos, @Nullable Entity attacker,
                         float damageRatio) {
        damageAt(level, pos, attacker,
            damageRatio <= 0.2F ? DamageKind.EXPLOSION : DamageKind.DIRECT_BREAK);
    }

    public void damageAt(ServerLevel level, BlockPos pos, @Nullable Entity attacker,
                         DamageKind kind) {
        UUID id = positionIndex.get(posKey(level, pos));
        Construction construction = id == null ? null : constructions.get(id);
        if (construction == null) return;
        WorldSlot part = construction.finalSlots.stream()
            .filter(slot -> slot.pos.equals(pos)
                && slot.touch == FortificationTemplateCompiler.Touch.BLOCK)
            .findFirst().orElse(null);
        if (part == null) return;
        if (kind == DamageKind.EXPLOSION) {
            // 爆炸走“tick 末按覆盖比例结算一次”，这里只登记命中；
            // 同一次爆炸的多条钩子在同一个 tick 内由 PendingExplosion 的 Set 去重。
            markPartMissing(level, construction, part, pos);
            noteExplosionHit(construction, pos, attacker);
            return;
        }
        if (!acceptPartDamage(level, construction, part, pos)) return;
        applyDamage(level, construction, attacker, kind, partDamage(construction));
        if (construction.blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO
            && constructions.containsKey(construction.id)) {
            FobSupplyTracker.notifyConstructionProgressChanged(level, construction.anchor, construction.team);
        }
    }

    /**
     * 部件受击去重 + {@code missing} 维护。
     *
     * <p>冷却只挡同一 tick 里被多条爆炸钩子重复结算的同一次命中，不会把伤害锁死；
     * {@code missing} 只记录「方块真的从世界上消失」的部件，否则修复时无法回填、
     * 拆除时又会被 {@code clearFinalBlocks} 误跳过（工事血条到 0 但方块留在原地）。</p>
     */
    private boolean acceptPartDamage(ServerLevel level, Construction construction,
                                     @Nullable WorldSlot part, @Nullable BlockPos pos) {
        if (pos == null) return false;
        long now = level.getGameTime();
        String key = posKey(level, pos);
        Long last = lastPartDamageTick.get(key);
        if (last != null && now - last < PART_DAMAGE_INTERVAL_TICKS) return false;
        lastPartDamageTick.put(key, now);
        markPartMissing(level, construction, part, pos);
        return true;
    }

    /**
     * 部件方块真的从世界上消失时记进 {@code missing}。
     *
     * <p>爆炸改成一 tick 一次结算后不再走 {@link #acceptPartDamage} 的冷却，
     * 但这段记录仍然要每次命中都做——否则修复时回填不回来、拆除时又会被跳过。</p>
     */
    private static void markPartMissing(ServerLevel level, Construction construction,
                                        @Nullable WorldSlot part, @Nullable BlockPos pos) {
        if (pos == null) return;
        if (part != null && part.state != null
            && !level.getBlockState(pos).equals(part.state)) {
            construction.missing.add(pos.immutable());
        }
    }

    /** 炮弹/导弹直接命中工事实体时扣除一次完整度。 */
    public void damageEntity(ServerLevel level, UUID entityId, @Nullable Entity attacker) {
        if (level == null || entityId == null) return;
        UUID constructionId = entityIndex.get(entityId);
        Construction construction = constructionId == null ? null : constructions.get(constructionId);
        if (construction == null || !Boolean.TRUE.equals(damageableEntityIndex.get(entityId))
            || construction.blueprint.kind == Kind.ENTITY
            || !construction.settledEntityParts.add(entityId)) return;
        applyDamage(level, construction, attacker, DamageKind.PROJECTILE, partDamage(construction));
    }

    /** Entity fortifications are a single integrity part. */
    public void removeEntity(UUID entityId) {
        UUID id = entityIndex.get(entityId);
        Construction construction = id == null ? null : constructions.get(id);
        if (construction == null) return;
        ServerLevel level = levelFor(construction);
        if (!Boolean.TRUE.equals(damageableEntityIndex.get(entityId))) {
            entityIndex.remove(entityId);
            construction.spawnedEntities.remove(entityId);
            return;
        }
        if (!construction.settledEntityParts.add(entityId)) return;
        if (level == null) {
            unregisterConstruction(construction);
        } else if (construction.blueprint.kind == Kind.ENTITY && !construction.fallbackMode) {
            construction.structuralValue = 0;
            destroy(level, construction, null, true);
        } else {
            applyDamage(level, construction, null, DamageKind.DIRECT_BREAK, partDamage(construction));
        }
    }

    private static boolean isCompletedRadioCore(Construction construction, @Nullable BlockPos pos) {
        return pos != null
            && construction.complete
            && construction.blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO
            && pos.equals(construction.anchor);
    }

    /**
     * 单次命中的基础伤害：把工事总完整度摊到每个可受伤部件上。
     *
     * <p>只用于直击（{@link DamageKind#PROJECTILE}）、徒手/铲子拆除
     * （{@link DamageKind#DIRECT_BREAK}）这类“一次只打到一件”的伤害；爆炸不按部件算，
     * 见 {@link #settleExplosionDamage}。</p>
     */
    private static double partDamage(Construction construction) {
        int maximum = construction.complete
            ? construction.blueprint.definition.durability.structuralValue
            : construction.required();
        int parts = construction.complete ? damageablePartCount(construction)
            : Math.max(1, construction.footprint.size());
        return Math.max(1.0D, Math.ceil((double) maximum / parts));
    }

    /**
     * 结算一次伤害。
     *
     * <p>减免后允许出现不足 1 点的伤害：小数部分记在 {@link #damageResidue} 里累计，
     * 攒够 1 点再扣。这样 {@code damage_reduction.projectile = 0.95} 才真的是“只吃 5%”，
     * 而不是被 {@code Math.max(1, …)} 抬成“和 0 减免一模一样”。</p>
     */
    private void applyDamage(ServerLevel level, Construction construction, @Nullable Entity attacker,
                             DamageKind kind, double rawDamage) {
        if (rawDamage <= 0.0D) return;
        double reduction = construction.blueprint.definition.durability.damageReduction.forKind(kind);
        double effective = reduction >= 1.0D ? 0.0D : rawDamage * (1.0D - reduction);
        if (effective <= 0.0D) return;
        double banked = damageResidue.getOrDefault(construction.id, 0.0D) + effective;
        int damage = (int) Math.floor(banked);
        damageResidue.put(construction.id, banked - damage);
        if (damage <= 0) return;
        if (construction.complete) {
            construction.structuralValue = Math.max(0, construction.structuralValue - damage);
            if (construction.structuralValue == 0) destroy(level, construction, attacker, true);
        } else {
            construction.progress = Math.max(0, construction.progress - damage);
            if (construction.progress == 0) destroy(level, construction, attacker, true);
            else updateFoundationStage(level, construction);
        }
    }

    private static int damageablePartCount(Construction construction) {
        if (construction.blueprint.kind == Kind.ENTITY && !construction.fallbackMode) return 1;
        return construction.blueprint.template == null ? 1
            : Math.max(1, construction.blueprint.template.damageablePartCount());
    }

    public boolean contains(ServerLevel level, BlockPos pos) {
        return positionIndex.containsKey(posKey(level, pos));
    }

    public boolean containsEntity(UUID entityId) {
        return entityId != null && entityIndex.containsKey(entityId);
    }

    /**
     * 该位置工事的归属队伍（已是归一化写法）；不属于任何工事时返回 {@code null}。
     */
    @Nullable
    public String teamAt(@Nullable ServerLevel level, @Nullable BlockPos pos) {
        if (level == null || pos == null) {
            return null;
        }
        UUID id = positionIndex.get(posKey(level, pos));
        Construction c = id == null ? null : constructions.get(id);
        return c == null ? null : c.team;
    }

    /**
     * 该实体所属工事的队伍：结构实体查索引，工事生成的载具补给站读 PersistentData。
     * 无归属时返回 {@code null}。
     */
    @Nullable
    public String teamOfEntity(@Nullable Entity entity) {
        if (entity == null) {
            return null;
        }
        UUID id = entityIndex.get(entity.getUUID());
        Construction c = id == null ? null : constructions.get(id);
        if (c != null) {
            return c.team;
        }
        // 兜底：completeEntity 会给工事实体打 espetro_team_<TEAM> 标签
        for (String tag : entity.getTags()) {
            if (tag != null && tag.startsWith("espetro_team_")) {
                String team = tag.substring("espetro_team_".length()).trim();
                if (!team.isEmpty()) {
                    return team;
                }
            }
        }
        CompoundTag data = entity.getPersistentData();
        if (data.contains(VehicleManager.SUPPLY_STATION_TEAM_KEY)) {
            String team = data.getString(VehicleManager.SUPPLY_STATION_TEAM_KEY);
            return team == null || team.isBlank() ? null : team;
        }
        return null;
    }

    /**
     * 玩家是否是给定工事队伍以外的敌方。
     *
     * <p>无队伍的玩家（旁观者/管理员）一律按"非敌方"处理，避免影响观战与地图编辑。</p>
     */
    public static boolean isEnemyOf(@Nullable ServerPlayer player, @Nullable String ownerTeam) {
        if (player == null || ownerTeam == null || ownerTeam.isBlank()) {
            return false;
        }
        String myTeam = normalizeTeam(Espetro.getPlayerTeam(player));
        return myTeam != null && !myTeam.equals(ownerTeam);
    }

    /** 该实体是否是"已启用固定武器"的工事实体。 */
    public boolean isFixedWeaponEntity(@Nullable Entity entity) {
        FortificationConfig.FortificationDef def = definitionOfEntity(entity);
        return def != null && def.fixedWeapon != null && def.fixedWeapon.enabled;
    }

    /** 该实体所属工事的定义；不属于任何工事时返回 null。 */
    @Nullable
    public FortificationConfig.FortificationDef definitionOfEntity(@Nullable Entity entity) {
        if (entity == null) {
            return null;
        }
        UUID id = entityIndex.get(entity.getUUID());
        Construction c = id == null ? null : constructions.get(id);
        if (c != null) {
            return c.blueprint.definition;
        }
        // 兜底：SBW 载具可能是多部件实体，玩家准星命中的子部件 UUID 不在索引里。
        // 固定武器每件武器对应唯一实体类型，因此可以按实体类型回查定义。
        return fixedWeaponDefinitionForType(entity.getType());
    }

    /** 按实体类型找"已启用的固定武器"定义（固定武器一件武器一种实体，类型即唯一键）。 */
    @Nullable
    public FortificationConfig.FortificationDef fixedWeaponDefinitionForType(@Nullable EntityType<?> type) {
        if (type == null) {
            return null;
        }
        ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
        if (key == null) {
            return null;
        }
        String id = key.toString();
        for (FortificationConfig.FortificationDef def : FortificationConfig.list()) {
            if (def == null || def.fixedWeapon == null || !def.fixedWeapon.enabled
                || def.placement == null || def.placement.entityId == null) {
                continue;
            }
            if (id.equalsIgnoreCase(def.placement.entityId.trim())) {
                return def;
            }
        }
        return null;
    }

    public boolean isFoundation(ServerLevel level, BlockPos pos) {
        UUID id = positionIndex.get(posKey(level, pos));
        Construction c = id == null ? null : constructions.get(id);
        return c != null && !c.complete && c.footprint.contains(pos);
    }

    public boolean isAmmoCrateAt(ServerLevel level, BlockPos pos, String team) {
        PlacedFort fort = placed.get(posKey(level, pos));
        if (fort != null) return behaviorOf(level, fort.fortId())
            == FortificationConfig.Behavior.AMMO_CRATE
            && team != null && team.equals(fort.team());
        BastionData radio = BastionManager.getInstance().findBastionByShulkerPos(pos);
        return radio != null && team != null && team.equals(radio.getTeam()) && radio.isAmmoCrateBuilt();
    }

    @Nullable
    public BastionData findRadioForAmmoCrate(ServerLevel level, BlockPos cratePos, String team) {
        PlacedFort fort = placed.get(posKey(level, cratePos));
        if (fort != null && behaviorOf(level, fort.fortId())
            == FortificationConfig.Behavior.AMMO_CRATE
            && team != null && team.equals(fort.team())) {
            BastionData radio = fort.radioId() == null ? null : BastionManager.getInstance().getBastion(fort.radioId());
            if (radio != null && radio.isActive() && radio.isRadio()) return radio;
        }
        return null;
    }

    @Nullable
    public BastionData findVehicleServiceRadio(ServerLevel level, BlockPos vehiclePos, String team) {
        double radiusSq = Math.pow(FortificationConfig.vehicleService().stationRadius, 2);
        for (PlacedFort fort : placed.values()) {
            if (behaviorOf(level, fort.fortId())
                    != FortificationConfig.Behavior.VEHICLE_SUPPLY_STATION
                || !fort.dimension().equals(level.dimension().location().toString())
                || !fort.team().equals(team) || fort.pos().distSqr(vehiclePos) > radiusSq) continue;
            BastionData radio = fort.radioId() == null ? null : BastionManager.getInstance().getBastion(fort.radioId());
            if (radio != null && radio.isActive() && radio.isRadio() && team.equals(radio.getTeam())
                && radio.getLevel() == level) return radio;
        }
        return null;
    }

    @Nullable
    private static FortificationConfig.Behavior behaviorOf(ServerLevel level, String id) {
        FortificationConfig.FortificationDef def = FortificationConfig.get(
            level.dimension().location(), id);
        return def == null ? null : def.behaviorType;
    }

    /** Compatibility entry point; selection now starts a preview instead of placing. */
    @Nullable
    public String place(ServerPlayer player, String fortId) {
        return beginPreview(player, fortId);
    }

    public static boolean canUse(ServerPlayer player, FortificationConfig.FortificationDef def) {
        if (player == null || def == null) {
            return false;
        }
        UUID uuid = player.getUUID();
        boolean roleOk = false;
        for (String raw : def.usableBy == null ? List.<String>of() : def.usableBy) {
            String role = raw.toLowerCase(Locale.ROOT);
            if ("commander".equals(role) && VoteManager.getInstance().isCommander(uuid)) { roleOk = true; break; }
            if ("squad_leader".equals(role) && SquadManager.getInstance().isSquadLeader(uuid)) { roleOk = true; break; }
            if ("fireteam_leader".equals(role) && SquadManager.getInstance().isFireteamLeader(uuid)) { roleOk = true; break; }
        }
        return roleOk && factionAllowed(player, def);
    }

    /**
     * 编制限定检查：{@code requirements.factions} 为空 = 所有编制可用；
     * 非空时只有列表内的编制可用（与角色 {@code usable_by} 是与关系）。
     */
    public static boolean factionAllowed(ServerPlayer player, FortificationConfig.FortificationDef def) {
        if (player == null || def == null || def.requirements == null) {
            return true;
        }
        List<String> allowed = def.requirements.factions;
        if (allowed == null || allowed.isEmpty()) {
            return true;
        }
        String factionId = org.espetro.team.ClassCountManager.getInstance()
            .getPlayerFaction(player.getUUID());
        if (factionId == null || factionId.isBlank()) {
            return false;
        }
        for (String raw : allowed) {
            if (raw != null && raw.equalsIgnoreCase(factionId)) {
                return true;
            }
        }
        return false;
    }

    /** 玩家当前编制（阵营）id；未分配时返回 null。 */
    @Nullable
    public static String currentFaction(@Nullable ServerPlayer player) {
        if (player == null) return null;
        try {
            String faction = org.espetro.team.ClassCountManager.getInstance()
                .getPlayerFaction(player.getUUID());
            return faction == null || faction.isBlank() ? null : faction.trim();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 工事的"数量限制组"：{@code requirements.limit_group} 优先，否则用定义 id 自身。 */
    public static String limitGroupOf(FortificationConfig.FortificationDef def) {
        if (def == null) return "";
        FortificationConfig.Requirements req = def.requirements;
        if (req != null && req.limitGroup != null && !req.limitGroup.isBlank()) {
            return req.limitGroup.trim();
        }
        return def.id == null ? "" : def.id;
    }

    /**
     * 统计某阵营内当前**同时存在**（施工中 + 已建成）的同一限制组数量。
     * 被摧毁/拆除的工事不在 {@code constructions} 中，因此自动释放名额。
     */
    public int countExistingForFaction(@Nullable FortificationConfig.FortificationDef def,
                                       @Nullable String faction) {
        if (def == null || faction == null) return 0;
        String group = limitGroupOf(def);
        if (group.isEmpty()) return 0;
        int count = 0;
        for (Construction c : constructions.values()) {
            if (c == null || c.blueprint == null) continue;
            if (c.faction == null || !faction.equalsIgnoreCase(c.faction)) continue;
            if (group.equalsIgnoreCase(limitGroupOf(c.blueprint.definition))) count++;
        }
        return count;
    }

    /**
     * 阵营数量上限校验；返回 null = 允许。
     *
     * @see FortificationConfig.Requirements#maxPerFaction
     */
    @Nullable
    public String checkFactionLimit(@Nullable ServerPlayer player,
                                    @Nullable FortificationConfig.FortificationDef def) {
        if (def == null || def.requirements == null) return null;
        int max = def.requirements.maxPerFaction;
        if (max <= 0) return null;
        String faction = currentFaction(player);
        if (faction == null) return null;
        String group = limitGroupOf(def);
        int existing = countExistingForFaction(def, faction);
        if (existing < max) return null;
        String groupName = group.equals(def.id == null ? "" : def.id)
            ? def.displayName : group;
        return "§c" + groupName + " 在同一阵营内最多同时存在 " + max + " 座（当前已有 " + existing + " 座）。";
    }

    /** 建造轮盘用：该玩家是否因阵营数量上限暂时不能建这个工事（已满则不显示）。 */
    public boolean isFactionLimitReached(@Nullable ServerPlayer player,
                                         @Nullable FortificationConfig.FortificationDef def) {
        return checkFactionLimit(player, def) != null;
    }

    public static boolean canOpenBuildMenu(ServerPlayer player) {
        return FortificationConfig.list().stream().anyMatch(def -> canUse(player, def));
    }

    /** 查询指定位置附近尚未完工的己方 Radio。 */
    @Nullable
    public RadioConstructionProgress getRadioConstructionProgress(ServerLevel level, BlockPos pos,
                                                                  String team) {
        if (level == null || pos == null || team == null) return null;
        double radius = LogisticsConfig.get().radioBuildRadius;
        double radiusSq = radius * radius;
        String dimension = level.dimension().location().toString();
        Construction best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Construction c : constructions.values()) {
            if (c.complete || c.blueprint.definition.behaviorType != FortificationConfig.Behavior.RADIO
                || !team.equals(c.team)
                || !dimension.equals(c.dimension)) {
                continue;
            }
            double distance = c.anchor.distSqr(pos);
            if (distance <= radiusSq && distance < bestDistance) {
                best = c;
                bestDistance = distance;
            }
        }
        return best == null ? null
            : new RadioConstructionProgress(best.anchor, best.progress, best.required());
    }

    private Blueprint createBlueprint(String id, String team) {
        ResourceLocation dimension = BattlefieldContext.getActiveDimensionKey()
            .map(net.minecraft.resources.ResourceKey::location).orElse(null);
        FortificationConfig.FortificationDef def = dimension == null
            ? FortificationConfig.get(id) : FortificationConfig.get(dimension, id);
        if (def == null) return null;
        FortificationTemplateCompiler.CompiledTemplate template = def.templateFor(team);
        List<Slot> slots = new ArrayList<>();
        if (template != null) {
            for (FortificationTemplateCompiler.OrientedBlock block
                : template.oriented(Direction.NORTH).blocks()) {
                slots.add(new Slot(block.templateIndex(), block.relativePos(), block.state(),
                    block.blockEntityNbt(), block.touch()));
            }
        }
        if (slots.isEmpty() && "structure".equals(def.placement.type)) return null;
        if (slots.isEmpty()) {
            slots.add(new Slot(-1, BlockPos.ZERO, null, null,
                FortificationTemplateCompiler.Touch.EXPLICIT_AIR));
        }
        return new Blueprint("entity".equals(def.placement.type) ? Kind.ENTITY : Kind.STRUCTURE,
            def.id, def.displayName,
            new FortificationConfig.ConstructionProfile(def.construction.requiredProgress,
                def.construction.buildPerHit, def.construction.removePerHit),
            List.copyOf(slots), def, template);
    }

    @Nullable
    private String validateCommon(ServerPlayer player) {
        if (player == null || player.isSpectator() || !player.isAlive()) return "§c当前状态无法建造。";
        if (!BattlefieldWorldManager.getInstance().isStartupReady()
            || !FortificationConfig.isFrozenReady()) {
            return "§c战场启动门禁未就绪，本次会话无法建造工事。";
        }
        GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
        if (phase != GamePhase.DEPLOYING && phase != GamePhase.BATTLE) return "§c当前阶段无法建造工事。";
        if (!(player.level() instanceof ServerLevel level) || !BattlefieldContext.isActiveBattlefield(level)) {
            return "§c只能在当前战场建造工事。";
        }
        return null;
    }

    @Nullable
    private String validateSelectionRole(ServerPlayer player, Blueprint blueprint) {
        if (!canUse(player, blueprint.definition)) {
            return factionAllowed(player, blueprint.definition)
                ? "§c你没有权限建造该工事。"
                : "§c你的编制无法部署该工事。";
        }
        // 电台始终只允许指挥官/小队长：火力组长虽可建其它工事，但不能建电台
        // （与 config/espetro/fortifications.json 的 usable_by 互为双保险）。
        if (blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO) {
            UUID uuid = player.getUUID();
            if (!VoteManager.getInstance().isCommander(uuid)
                && !SquadManager.getInstance().isSquadLeader(uuid)) {
                return "§c只有小队长或指挥官才能部署电台。";
            }
        }
        return null;
    }

    private record PlacementBacking(@Nullable BastionData radio, @Nullable UUID radioId,
                                    @Nullable String error) {
    }

    public long occupiedRadioSlots(String team) {
        if (team == null) return 0;
        long pending=constructions.values().stream().filter(c -> !c.complete
            && c.blueprint.definition.behaviorType==FortificationConfig.Behavior.RADIO && team.equals(c.team)).count();
        return BastionManager.getInstance().getActiveBastionCount(team)+pending;
    }

    private PlacementBacking validateBacking(ServerPlayer player, PreviewSession preview, BlockPos anchor) {
        Blueprint blueprint = preview.blueprint;
        ServerLevel level = player.serverLevel();
        FortificationConfig.Behavior behavior = blueprint.definition.behaviorType;
        if (behavior == FortificationConfig.Behavior.RADIO) {
            LogisticsConfig.RadioPlacementSettings cfg = LogisticsConfig.get().getRadio();
            GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
            if (!cfg.allowsPhase(phase.name())) return new PlacementBacking(null, null, "§c当前阶段不能部署 Radio。" );
            BastionManager manager = BastionManager.getInstance();
            String cooldown = manager.canBuildBastion(player.getUUID(), manager.getEffectiveRadioCooldownSeconds());
            if (cooldown != null) return new PlacementBacking(null, null, cooldown);
            // 只统计“在建”的 Radio：已建成（c.complete）的 Radio 会保留在 constructions 里用于
            // 追踪方块/血量，并且已经计入 getActiveBastionCount(team)；若这里再算一次就会把每个
            // Radio 数两遍，导致上限 4 时实际只能放 2 个。
            if (occupiedRadioSlots(preview.team) >= manager.getBastionLimitPerTeam()) {
                return new PlacementBacking(null, null, "§c本方 Radio 数量已达到上限。" );
            }
            if (manager.wouldRadioCoverageOverlap(level, anchor, preview.team)
                || pendingRadioOverlap(level, anchor, preview.team)) {
                return new PlacementBacking(null, null, "§cRadio 作用范围不能与其他 Radio 重叠。" );
            }
            if (cfg.teammateCount > 0 && countNearbyTeammates(player, preview.team, anchor, cfg.teammateRadius) < cfg.teammateCount) {
                return new PlacementBacking(null, null, "§c部署点附近队友数量不足。" );
            }
            return new PlacementBacking(null, null, null);
        }
        if (behavior == FortificationConfig.Behavior.HAB) {
            List<BastionData> radios = BastionManager.getInstance().findCoveringRadios(level, anchor, preview.team);
            if (radios.isEmpty()) return new PlacementBacking(null, null, "§c兵站必须位于己方 Radio 范围内。" );
            BastionData radio = radios.get(0);
            if (habCountForRadio(radio, preview.team) >= maxHabsFor(player)) {
                return new PlacementBacking(radio, radio.getBastionId(), "§c该 Radio 范围内兵站已达到上限。" );
            }
            if (BastionManager.getInstance().sumConstructionInCoveringRadios(level, anchor, preview.team)
                < blueprint.definition.cost.construction) {
                return new PlacementBacking(radio, radio.getBastionId(), "§c覆盖 Radio 的建材不足。" );
            }
            return new PlacementBacking(radio, radio.getBastionId(), null);
        }
        FortificationConfig.FortificationDef def = blueprint.definition;
        BastionData radio = null;
        if (def.requirements.requireRadioRange) {
            List<BastionData> radios = BastionManager.getInstance().findCoveringRadios(level, anchor, preview.team);
            if (radios.isEmpty()) return new PlacementBacking(null, null, "§c必须在己方 Radio 范围内建造。" );
            radio = radios.get(0);
        }
        if (radio == null && (def.cost.construction > 0 || def.cost.ammunition > 0)) {
            return new PlacementBacking(null, null, "§c该工事需要 Radio 库存。" );
        }
        if (radio != null && (radio.getConstructionSupplies() < def.cost.construction
            || radio.getAmmunitionSupplies() < def.cost.ammunition)) {
            return new PlacementBacking(radio, radio.getBastionId(), "§c建造资源不足。" );
        }
        return new PlacementBacking(radio, radio == null ? null : radio.getBastionId(), null);
    }

    private boolean debitBacking(ServerPlayer player, Blueprint blueprint, PlacementBacking backing,
                                 BlockPos anchor) {
        if (blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO) return true;
        if (blueprint.definition.behaviorType == FortificationConfig.Behavior.HAB) {
            int cost = blueprint.definition.cost.construction;
            return BastionManager.getInstance().tryDebitConstructionFromCoveringRadios(
                player.serverLevel(), anchor, Espetro.getPlayerTeam(player), cost);
        }
        return debit(backing.radio, blueprint.definition.cost.construction,
            blueprint.definition.cost.ammunition);
    }

    private void refundBacking(ServerPlayer player, Blueprint blueprint, PlacementBacking backing) {
        if (blueprint.definition.behaviorType == FortificationConfig.Behavior.HAB
            && backing.radio != null) {
            backing.radio.addConstructionSupplies(blueprint.definition.cost.construction,
                LogisticsConfig.get().maxConstruction);
            FobSupplyTracker.notifySupplyChanged(backing.radio);
        } else if (blueprint.definition.behaviorType != FortificationConfig.Behavior.RADIO) {
            refund(backing.radio, blueprint.definition.cost.construction,
                blueprint.definition.cost.ammunition);
        }
    }

    /** instant 工事：小模板同步立刻建成，超大模板交由分帧队列平滑写入。 */
    private boolean completeImmediateOrQueued(ServerLevel level, Construction c, @Nullable Entity actor) {
        if (c.blueprint.kind == Kind.ENTITY
            || c.finalSlots.size() <= FortificationBuildPipeline.DEFAULT_MAX_BLOCKS_PER_TICK) {
            return complete(level, c, actor);
        }
        return enqueueCompletion(level, c, actor);
    }

    /**
     * 将已达 100% 施工进度的工事提交至分帧真实方块替换队列（每 tick ≤ 128 格）；
     * 纯实体型工事直接清除占位块并生成实体。
     */
    private boolean enqueueCompletion(ServerLevel level, Construction c, @Nullable Entity actor) {
        if (c.complete || c.materializing) {
            return true;
        }
        if (!completionSpaceAvailable(level, c)) {
            return false;
        }
        if (c.blueprint.kind == Kind.ENTITY) {
            return complete(level, c, actor);
        }
        List<WorldSlot> writableSlots = c.finalSlots.stream()
            .filter(slot -> slot.touch != FortificationTemplateCompiler.Touch.IGNORE)
            .toList();
        c.materializing = true;
        List<BlockSnapshot> snapshots = new ArrayList<>(writableSlots.size());
        boolean accepted = buildPipeline.enqueueMaterialize(c.id, writableSlots,
            new FortificationBuildPipeline.MaterializeCallbacks<>() {
                @Override
                public boolean onStart() {
                    if (!constructions.containsKey(c.id) || !completionSpaceAvailable(level, c)) {
                        return false;
                    }
                    removeFoundations(level, c);
                    return true;
                }

                @Override
                public boolean placeSlot(WorldSlot slot) {
                    if (!constructions.containsKey(c.id)) {
                        return false;
                    }
                    try {
                        snapshots.add(snapshot(level, slot.pos));
                        BlockState state = slot.touch == FortificationTemplateCompiler.Touch.EXPLICIT_AIR
                            ? Blocks.AIR.defaultBlockState() : slot.state;
                        if (state == null || !level.setBlock(slot.pos, state, 3)) {
                            return false;
                        }
                        if (slot.blockEntityNbt != null) {
                            BlockEntity target = level.getBlockEntity(slot.pos);
                            if (target == null) {
                                return false;
                            }
                            CompoundTag clean = slot.blockEntityNbt.copy();
                            clean.putInt("x", slot.pos.getX());
                            clean.putInt("y", slot.pos.getY());
                            clean.putInt("z", slot.pos.getZ());
                            target.load(clean);
                            target.setChanged();
                        }
                        return true;
                    } catch (Exception e) {
                        Espetro.LOGGER.error("分帧放置工事方块失败 {} pos={}", c.blueprint.id, slot.pos, e);
                        return false;
                    }
                }

                @Override
                public void onComplete() {
                    if (!constructions.containsKey(c.id)) {
                        return;
                    }
                    List<UUID> spawned = new ArrayList<>();
                    if (!spawnStructureEntities(level, c, spawned)
                        || !activateCompletedBehavior(level, c, actor)) {
                        rollbackSpawnedEntities(level, c, spawned);
                        restore(level, snapshots);
                        placeFoundations(level, c, 6);
                        c.materializing = false;
                        return;
                    }
                    c.complete = true;
                    c.materializing = false;
                    c.structuralValue = c.blueprint.definition.durability.structuralValue;
                    c.missing.clear();
                    if (actor instanceof ServerPlayer player) {
                        sendProgress(player, c, true);
                    }
                    if (c.blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO) {
                        FobSupplyTracker.notifyConstructionProgressChanged(level, c.anchor, c.team);
                    }
                }

                @Override
                public void onFailure() {
                    if (!constructions.containsKey(c.id)) {
                        return;
                    }
                    restore(level, snapshots);
                    placeFoundations(level, c, 6);
                    c.materializing = false;
                }
            });
        if (!accepted) {
            c.materializing = false;
        }
        return accepted;
    }

    private boolean complete(ServerLevel level, Construction c, @Nullable Entity actor) {
        if (!completionSpaceAvailable(level, c)) return false;
        removeFoundations(level, c);
        boolean success = c.blueprint.kind == Kind.ENTITY
            ? completeEntity(level, c) : placeFinalBlocks(level, c);
        if (!success) {
            placeFoundations(level, c, 6);
            return false;
        }
        if (!activateCompletedBehavior(level, c, actor)) {
            clearFinalBlocks(level, c);
            placeFoundations(level, c, 6);
            return false;
        }
        c.complete = true;
        c.materializing = false;
        c.structuralValue = c.blueprint.definition.durability.structuralValue;
        c.missing.clear();
        buildPipeline.clearAutoState(c.id);
        return true;
    }

    private boolean activateCompletedBehavior(ServerLevel level, Construction c, @Nullable Entity actor) {
        FortificationConfig.Behavior behavior = c.blueprint.definition.behaviorType;
        if (behavior == FortificationConfig.Behavior.RADIO) {
            String name = nextBastionName(c.team, true);
            BastionData radio = BastionManager.getInstance().createRadio(level, c.anchor, c.team, name);
            if (radio == null) {
                return false;
            }
            c.bastionId = radio.getBastionId();
            bastionIndex.put(c.bastionId, c.id);
            BastionManager.getInstance().setBastionCooldown(
                actor instanceof ServerPlayer p ? p.getUUID()
                    : (c.builderId != null ? c.builderId : UUID.randomUUID()));
            Espetro.broadcastToTeam(c.team, "§6[Radio] §a" + name + " §a已建成。");
        } else if (behavior == FortificationConfig.Behavior.HAB) {
            String name = nextBastionName(c.team, false);
            BastionData hab = BastionManager.getInstance().createHab(level, c.anchor, c.team, name);
            if (hab == null) {
                return false;
            }
            c.bastionId = hab.getBastionId();
            bastionIndex.put(c.bastionId, c.id);
            Espetro.broadcastToTeam(c.team, "§6[兵站] §a" + name + " §a已建成。");
        } else {
            registerCompletedConfig(c);
        }
        return true;
    }

    private void registerCompletedConfig(Construction c) {
        FortificationConfig.FortificationDef def = c.blueprint.definition;
        PlacedFort fort = new PlacedFort(def.id, c.team, c.radioId, c.dimension, c.anchor,
            c.entityId, c.entityId == null ? c.mapId : c.entityId);
        placed.put(posKey(c.dimension, c.anchor), fort);
        // 新工事可能带固定武器，战术地图快照需要重建。
        org.espetro.api.EspetroAPI.markTacticalMapStateDirty();
        if (c.entityId != null) entityIndex.put(c.entityId, c.id);
        BastionData radio = c.radioId == null ? null : BastionManager.getInstance().getBastion(c.radioId);
        if (def.behaviorType == FortificationConfig.Behavior.AMMO_CRATE && radio != null) {
            radio.setShulkerPos(c.anchor);
            radio.setAmmoCrateBuilt(true);
        }
        if (def.behaviorType == FortificationConfig.Behavior.VEHICLE_SUPPLY_STATION) {
            VehicleManager.getInstance().registerMappedSupplyStation(fort.mapId(), def.displayName,
                c.team, c.dimension, c.anchor);
        }
        FobSupplyTracker.notifySupplyChanged(radio);
    }

    /** Reconcile an externally destroyed Radio/HAB core without recursively destroying it again. */
    public void onBastionDestroyed(UUID bastionId, @Nullable ServerLevel knownLevel,
                                   @Nullable Entity attacker) {
        UUID constructionId = bastionIndex.remove(bastionId);
        Construction construction = constructionId == null ? null : constructions.get(constructionId);
        if (construction == null) return;
        ServerLevel level = knownLevel != null ? knownLevel : levelFor(construction);
        if (level == null) unregisterConstruction(construction);
        else destroy(level, construction, attacker, true, false);
    }

    private void destroy(ServerLevel level, Construction c, @Nullable Entity actor, boolean removeWorld) {
        destroy(level, c, actor, removeWorld, true, false);
    }

    private void destroy(ServerLevel level, Construction c, @Nullable Entity actor,
                         boolean removeWorld, boolean destroyBastionRecord) {
        destroy(level, c, actor, removeWorld, destroyBastionRecord, false);
    }

    private void destroy(ServerLevel level, Construction c, @Nullable Entity actor,
                         boolean removeWorld, boolean destroyBastionRecord, boolean shovelDismantle) {
        unregisterConstruction(c);
        if (removeWorld) {
            for (BlockPos pos : c.footprint) {
                if (level.hasChunkAt(pos) && level.getBlockState(pos).is(BastionItems.ON_BUILDING_BLOCK)) {
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
                }
            }
            if (c.complete) clearFinalBlocks(level, c);
            if (c.entityId != null) {
                Entity entity = level.getEntity(c.entityId);
                if (entity != null) entity.discard();
            }
        }
        if (destroyBastionRecord && c.bastionId != null) {
            BastionData bastion = BastionManager.getInstance().getBastion(c.bastionId);
            if (bastion != null) {
                boolean radio = c.blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO;
                boolean friendlyShovel = shovelDismantle
                    && actor instanceof ServerPlayer player
                    && c.team.equals(normalizeTeam(Espetro.getPlayerTeam(player)));
                if (radio) {
                    BastionManager.getInstance().destroyBastionWithManpower(
                        bastion, actor,
                        RadioLossPolicy.deductManpower(true, friendlyShovel, false));
                } else {
                    BastionManager.getInstance().destroyBastion(bastion, actor);
                }
            }
        }
        PlacedFort fort = placed.remove(posKey(c.dimension, c.anchor));
        if (fort != null) {
            // 工事消失后战术地图上的固定武器图标必须同步消失。
            org.espetro.api.EspetroAPI.markTacticalMapStateDirty();
            VehicleManager.getInstance().unregisterMappedSupplyStation(fort.mapId());
            FortificationConfig.FortificationDef def = FortificationConfig.get(fort.fortId());
            if (def != null && def.behaviorType == FortificationConfig.Behavior.AMMO_CRATE
                && fort.radioId() != null) {
                BastionData radio = BastionManager.getInstance().getBastion(fort.radioId());
                if (radio != null && c.anchor.equals(radio.getShulkerPos())) {
                    radio.setAmmoCrateBuilt(false);
                    radio.setShulkerPos(null);
                    FobSupplyTracker.notifySupplyChanged(radio);
                }
            }
        }
    }

    private void registerConstruction(ServerLevel level, Construction c) {
        constructions.put(c.id, c);
        for (WorldSlot slot : c.finalSlots) positionIndex.put(posKey(level, slot.pos), c.id);
        AABB bounds = boundsOf(c.finalSlots, c.anchor);
        spatialIndex.put(c.id, c.dimension, bounds);
    }

    private void unregisterConstruction(Construction c) {
        constructions.remove(c.id);
        for (WorldSlot slot : c.finalSlots) {
            positionIndex.remove(posKey(c.dimension, slot.pos), c.id);
            lastPartDamageTick.remove(posKey(c.dimension, slot.pos));
        }
        for (BlockPos pos : c.footprint) lastPartDamageTick.remove(posKey(c.dimension, pos));
        for (UUID entityId : c.spawnedEntities) {
            entityIndex.remove(entityId);
            damageableEntityIndex.remove(entityId);
        }
        if (c.entityId != null) {
            entityIndex.remove(c.entityId);
            damageableEntityIndex.remove(c.entityId);
        }
        if (c.bastionId != null) bastionIndex.remove(c.bastionId, c.id);
        spatialIndex.remove(c.id);
        pendingExplosions.remove(c.id);
        damageResidue.remove(c.id);
        buildPipeline.cancel(c.id);
        c.materializing = false;
    }

    private static List<WorldSlot> transform(List<Slot> slots, BlockPos anchor, Direction facing) {
        List<WorldSlot> result = new ArrayList<>(slots.size());
        for (Slot slot : slots) {
            BlockPos relative = FortificationTransform.rotate(slot.offset, facing);
            BlockState state = slot.state == null ? null
                : slot.state.rotate(FortificationTransform.rotation(facing));
            result.add(new WorldSlot(slot.templateIndex, anchor.offset(relative), state,
                slot.blockEntityNbt == null ? null : slot.blockEntityNbt.copy(), slot.touch));
        }
        return result;
    }

    /** Create 6.0.8 蓝图模式：直接按原版 StructureTemplate 的 (Mirror -> Rotation) 将局部方块精确投影到世界。 */
    private static List<WorldSlot> transformBlueprint(Blueprint blueprint, BlockPos anchor,
                                                      Rotation rotation, Mirror mirror) {
        if (blueprint.template == null || blueprint.template.rawBlocks().isEmpty()) {
            return List.of(new WorldSlot(-1, anchor.immutable(), null, null,
                FortificationTemplateCompiler.Touch.EXPLICIT_AIR));
        }
        List<FortificationTemplateCompiler.RawBlock> rawBlocks = blueprint.template.rawBlocks();
        List<WorldSlot> result = new ArrayList<>(rawBlocks.size());
        for (FortificationTemplateCompiler.RawBlock raw : rawBlocks) {
            if (raw.touch() == FortificationTemplateCompiler.Touch.IGNORE) {
                continue;
            }
            BlockPos relative = FortificationTransform.applyBlueprintTransform(raw.local(), rotation, mirror);
            BlockState state = raw.touch() == FortificationTemplateCompiler.Touch.EXPLICIT_AIR
                ? Blocks.AIR.defaultBlockState()
                : FortificationTransform.applyBlueprintTransform(raw.state(), rotation, mirror);
            result.add(new WorldSlot(raw.index(), anchor.offset(relative), state,
                raw.blockEntity() == null ? null : raw.blockEntity().copy(), raw.touch()));
        }
        if (result.isEmpty()) {
            result.add(new WorldSlot(-1, anchor.immutable(), null, null,
                FortificationTemplateCompiler.Touch.EXPLICIT_AIR));
        }
        return result;
    }

    private static List<BlockPos> footprint(List<WorldSlot> slots) {
        int minY = slots.stream()
            .filter(slot -> slot.touch == FortificationTemplateCompiler.Touch.BLOCK)
            .mapToInt(slot -> slot.pos.getY()).min().orElse(
                slots.stream().mapToInt(slot -> slot.pos.getY()).min().orElse(0));
        LinkedHashSet<BlockPos> result = new LinkedHashSet<>();
        for (WorldSlot slot : slots) {
            if (slot.pos.getY() == minY
                && (slot.touch == FortificationTemplateCompiler.Touch.BLOCK || result.isEmpty())) {
                result.add(slot.pos.immutable());
            }
        }
        return List.copyOf(result);
    }

    /**
     * 放置空间是否可用（合并为 1 次联合包围盒实体查询 + 内存精确相交，杜绝 N 次区块扫描）。
     */
    private static boolean spaceIsClear(ServerLevel level, List<WorldSlot> slots, ServerPlayer placer) {
        List<BlockPos> cells = slots.stream().map(slot -> slot.pos).toList();
        return !FortificationPlacementValidator.hasBlockingLivingEntity(level, cells, placer);
    }

    /** 完工空间是否可用：同样合并为 1 次联合包围盒实体查询，只拦活体实体。 */
    private static boolean completionSpaceAvailable(ServerLevel level, Construction c) {
        List<BlockPos> cells = c.finalSlots.stream().map(slot -> slot.pos).toList();
        return !FortificationPlacementValidator.hasBlockingLivingEntity(level, cells, null);
    }

    private static boolean isReplaceable(BlockState state) {
        return state.isAir() || state.is(Blocks.SNOW) || state.canBeReplaced();
    }

    private static AABB boundsOf(List<WorldSlot> slots, BlockPos fallback) {
        AABB box = null;
        for (WorldSlot slot : slots) {
            AABB cell = new AABB(slot.pos);
            box = box == null ? cell : box.minmax(cell);
        }
        return box == null ? new AABB(fallback) : box;
    }

    private static boolean placeFoundations(ServerLevel level, Construction c, int stage) {
        if (BastionItems.ON_BUILDING_BLOCK == null) return false;
        List<BlockSnapshot> snapshots = new ArrayList<>();
        BlockState state = BastionItems.ON_BUILDING_BLOCK.defaultBlockState()
            .setValue(OnBuildingBlock.STAGE, Math.max(0, Math.min(6, stage)));
        for (BlockPos pos : c.footprint) {
            // 不再因为地图方块而拒绝：直接顶掉占位方块。先做快照，任何失败都整体回滚。
            snapshots.add(snapshot(level, pos));
            if (!level.setBlock(pos, state, 3)) {
                restore(level, snapshots);
                return false;
            }
        }
        return true;
    }

    private static void removeFoundations(ServerLevel level, Construction c) {
        for (BlockPos pos : c.footprint) if (level.getBlockState(pos).is(BastionItems.ON_BUILDING_BLOCK)) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
    }

    private static void updateFoundationStage(ServerLevel level, Construction c) {
        int stage = FortificationProgressPolicy.stage(c.progress, c.required());
        for (BlockPos pos : c.footprint) {
            BlockState state = level.getBlockState(pos);
            if (state.is(BastionItems.ON_BUILDING_BLOCK) && state.getValue(OnBuildingBlock.STAGE) != stage) {
                level.setBlock(pos, state.setValue(OnBuildingBlock.STAGE, stage), 2);
            }
        }
    }

    private boolean placeFinalBlocks(ServerLevel level, Construction c) {
        List<BlockSnapshot> snapshots = new ArrayList<>();
        List<UUID> spawned = new ArrayList<>();
        try {
            for (WorldSlot slot : c.finalSlots) {
                if (slot.touch == FortificationTemplateCompiler.Touch.IGNORE) continue;
                snapshots.add(snapshot(level, slot.pos));
                BlockState state = slot.touch == FortificationTemplateCompiler.Touch.EXPLICIT_AIR
                    ? Blocks.AIR.defaultBlockState() : slot.state;
                if (state == null || !level.setBlock(slot.pos, state, 3)) {
                    throw new IllegalStateException("setBlock 返回 false: " + slot.pos);
                }
                if (slot.blockEntityNbt != null) {
                    BlockEntity target = level.getBlockEntity(slot.pos);
                    if (target == null) throw new IllegalStateException("方块实体未创建: " + slot.pos);
                    CompoundTag clean = slot.blockEntityNbt.copy();
                    clean.putInt("x", slot.pos.getX());
                    clean.putInt("y", slot.pos.getY());
                    clean.putInt("z", slot.pos.getZ());
                    target.load(clean);
                    target.setChanged();
                }
            }
            if (!spawnStructureEntities(level, c, spawned)) {
                throw new IllegalStateException("结构实体生成失败");
            }
            return true;
        } catch (Exception e) {
            Espetro.LOGGER.error("工事结构事务放置失败 {}，正在回滚", c.blueprint.id, e);
            rollbackSpawnedEntities(level, c, spawned);
            restore(level, snapshots);
            return false;
        }
    }

    private boolean spawnStructureEntities(ServerLevel level, Construction c, List<UUID> spawnedOut) {
        if (c.blueprint.template == null) {
            return true;
        }
        if (c.blueprintTransform) {
            for (FortificationTemplateCompiler.CompiledEntity info : c.blueprint.template.rawEntities()) {
                CompoundTag tag = info.visualNbt().copy();
                Vec3 relative = FortificationTransform.applyBlueprintTransform(
                    info.localPosition(), c.rotation, c.mirror);
                Entity entity = EntityType.loadEntityRecursive(tag, level, loaded -> {
                    loaded.setPos(c.anchor.getX() + relative.x,
                        c.anchor.getY() + relative.y, c.anchor.getZ() + relative.z);
                    loaded.setYRot(c.facing.toYRot());
                    return loaded;
                });
                if (entity == null || !level.addFreshEntity(entity)) {
                    return false;
                }
                spawnedOut.add(entity.getUUID());
                c.spawnedEntities.add(entity.getUUID());
                entityIndex.put(entity.getUUID(), c.id);
                damageableEntityIndex.put(entity.getUUID(), info.damageable());
            }
            return true;
        }
        for (FortificationTemplateCompiler.OrientedEntity info
            : c.blueprint.template.oriented(c.facing).entities()) {
            CompoundTag tag = info.visualNbt().copy();
            Entity entity = EntityType.loadEntityRecursive(tag, level, loaded -> {
                Vec3 relative = info.relativePosition();
                loaded.setPos(c.anchor.getX() + relative.x,
                    c.anchor.getY() + relative.y, c.anchor.getZ() + relative.z);
                loaded.setYRot(c.facing.toYRot());
                return loaded;
            });
            if (entity == null || !level.addFreshEntity(entity)) {
                return false;
            }
            spawnedOut.add(entity.getUUID());
            c.spawnedEntities.add(entity.getUUID());
            entityIndex.put(entity.getUUID(), c.id);
            damageableEntityIndex.put(entity.getUUID(), info.damageable());
        }
        return true;
    }

    private void rollbackSpawnedEntities(ServerLevel level, Construction c, List<UUID> spawned) {
        for (UUID id : spawned) {
            Entity entity = level.getEntity(id);
            if (entity != null) entity.discard();
            c.spawnedEntities.remove(id);
            entityIndex.remove(id);
            damageableEntityIndex.remove(id);
        }
    }

    private void clearFinalBlocks(ServerLevel level, Construction c) {
        for (WorldSlot slot : c.finalSlots) {
            // 不再跳过 missing：被炮弹扣过血但方块仍在原位的部件同样要拆干净，
            // 否则工事结构值归零后地图上会留下一副拆不掉的「空壳」。
            if (slot.touch == FortificationTemplateCompiler.Touch.BLOCK
                && level.hasChunkAt(slot.pos)
                && slot.state != null && level.getBlockState(slot.pos).equals(slot.state)) {
                level.setBlock(slot.pos, Blocks.AIR.defaultBlockState(), 3);
            }
        }
        for (UUID id : new ArrayList<>(c.spawnedEntities)) {
            Entity entity = level.getEntity(id);
            if (entity != null) entity.discard();
            entityIndex.remove(id);
            damageableEntityIndex.remove(id);
        }
        c.spawnedEntities.clear();
        c.entityId = null;
    }

    private boolean completeEntity(ServerLevel level, Construction c) {
        FortificationConfig.FortificationDef def = c.blueprint.definition;
        ResourceLocation id = ResourceLocation.tryParse(def.placement.entityId);
        EntityType<?> type = id == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
        CompoundTag tag = def.placement.sanitizedEntityNbt == null
            ? new CompoundTag() : def.placement.sanitizedEntityNbt.copy();
        if (id != null) tag.putString("id", id.toString());
        Entity entity = type == null ? null : EntityType.loadEntityRecursive(tag, level, loaded -> loaded);
        if (entity != null) {
            double[] offset = def.placement.spawnOffset;
            double ox = offset != null && offset.length == 3 ? offset[0] : 0.5D;
            double oy = offset != null && offset.length == 3 ? offset[1] : 0.0D;
            double oz = offset != null && offset.length == 3 ? offset[2] : 0.5D;
            entity.setPos(c.anchor.getX() + ox, c.anchor.getY() + oy, c.anchor.getZ() + oz);
            entity.setYRot(c.facing.toYRot());
            entity.setCustomName(Component.literal(def.displayName));
            if (def.behaviorType == FortificationConfig.Behavior.VEHICLE_SUPPLY_STATION) {
                VehicleManager.applySupplyStationMapTags(entity, c.team, "fort_" + entity.getUUID());
            } else {
                entity.addTag("espetro_fortification_" + def.id);
                entity.addTag("espetro_team_" + c.team);
            }
            if (level.addFreshEntity(entity)) {
                c.entityId = entity.getUUID();
                c.spawnedEntities.add(entity.getUUID());
                entityIndex.put(entity.getUUID(), c.id);
                damageableEntityIndex.put(entity.getUUID(), true);
                return true;
            }
        }
        c.fallbackMode = true;
        return c.blueprint.template != null && placeFinalBlocks(level, c);
    }

    private static BlockSnapshot snapshot(ServerLevel level, BlockPos pos) {
        BlockEntity blockEntity = level.getBlockEntity(pos);
        return new BlockSnapshot(pos.immutable(), level.getBlockState(pos),
            blockEntity == null ? null : blockEntity.saveWithFullMetadata());
    }

    private static void restore(ServerLevel level, List<BlockSnapshot> snapshots) {
        for (int i = snapshots.size() - 1; i >= 0; i--) {
            BlockSnapshot snapshot = snapshots.get(i);
            level.setBlock(snapshot.pos, snapshot.state, 3);
            if (snapshot.blockEntityNbt != null) {
                BlockEntity restored = level.getBlockEntity(snapshot.pos);
                if (restored != null) {
                    restored.load(snapshot.blockEntityNbt.copy());
                    restored.setChanged();
                }
            }
        }
    }

    private record BlockSnapshot(BlockPos pos, BlockState state,
                                 @Nullable CompoundTag blockEntityNbt) {
    }

    private static void restoreProportional(ServerLevel level, Construction c) {
        if (c.missing.isEmpty()) return;
        int total = c.complete ? (int) c.finalSlots.stream()
            .filter(slot -> slot.touch == FortificationTemplateCompiler.Touch.BLOCK).count()
            : c.footprint.size();
        int desired = FortificationProgressPolicy.desiredPresentParts(
            c.complete ? c.structuralValue : c.progress,
            c.complete ? c.blueprint.definition.durability.structuralValue : c.required(), total);
        int present = total - c.missing.size();
        if (desired <= present) return;
        if (c.complete) {
            for (WorldSlot slot : c.finalSlots) {
                if (present >= desired) break;
                BlockState current = level.getBlockState(slot.pos);
                if (slot.touch == FortificationTemplateCompiler.Touch.BLOCK
                    && c.missing.contains(slot.pos) && slot.state != null
                    && isReplaceable(current)
                    && level.setBlock(slot.pos, slot.state, 3)) {
                    if (slot.blockEntityNbt != null) {
                        BlockEntity blockEntity = level.getBlockEntity(slot.pos);
                        if (blockEntity != null) {
                            CompoundTag clean = slot.blockEntityNbt.copy();
                            clean.putInt("x", slot.pos.getX());
                            clean.putInt("y", slot.pos.getY());
                            clean.putInt("z", slot.pos.getZ());
                            blockEntity.load(clean);
                            blockEntity.setChanged();
                        }
                    }
                    c.missing.remove(slot.pos);
                    present++;
                }
            }
        } else {
            int stage = FortificationProgressPolicy.stage(c.progress, c.required());
            BlockState marker = BastionItems.ON_BUILDING_BLOCK.defaultBlockState().setValue(OnBuildingBlock.STAGE, stage);
            for (BlockPos pos : c.footprint) {
                if (present >= desired) break;
                BlockState current = level.getBlockState(pos);
                if (c.missing.contains(pos) && (current.isAir() || current.is(Blocks.SNOW))
                    && level.setBlock(pos, marker, 3)) {
                    c.missing.remove(pos);
                    present++;
                }
            }
        }
    }

    private static boolean debit(@Nullable BastionData radio, int construction, int ammunition) {
        if (radio == null) return construction == 0 && ammunition == 0;
        if (construction > 0 && !radio.consumeConstructionSupplies(construction)) return false;
        if (ammunition > 0 && !radio.consumeAmmunitionSupplies(ammunition)) {
            if (construction > 0) radio.addConstructionSupplies(construction, LogisticsConfig.get().maxConstruction);
            return false;
        }
        FobSupplyTracker.notifySupplyChanged(radio);
        return true;
    }

    private static void refund(@Nullable BastionData radio, int construction, int ammunition) {
        if (radio == null) return;
        if (construction > 0) radio.addConstructionSupplies(construction, LogisticsConfig.get().maxConstruction);
        if (ammunition > 0) radio.addAmmunitionSupplies(ammunition, LogisticsConfig.get().maxAmmunition);
        FobSupplyTracker.notifySupplyChanged(radio);
    }

    @Nullable
    private static BlockState resolveBlock(@Nullable String rawId) {
        ResourceLocation id = ResourceLocation.tryParse(rawId);
        if (id == null || !BuiltInRegistries.BLOCK.containsKey(id)) return null;
        Block block = BuiltInRegistries.BLOCK.get(id);
        return block == Blocks.AIR ? null : block.defaultBlockState();
    }

    @Nullable
    private static BlockPos raycastPlacePos(ServerPlayer player) {
        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 end = eye.add(player.getLookAngle().scale(PLACE_REACH));
        BlockHitResult hit = player.level().clip(new ClipContext(eye, end,
            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.getType() == HitResult.Type.MISS) return null;
        return player.level().getBlockState(hit.getBlockPos()).is(Blocks.SNOW)
            ? hit.getBlockPos() : hit.getBlockPos().relative(hit.getDirection());
    }

    private static boolean isLookingAt(ServerPlayer player, BlockPos target) {
        Vec3 eye = player.getEyePosition(1.0F);
        Vec3 end = eye.add(player.getLookAngle().scale(7.0D));
        BlockHitResult hit = player.level().clip(new ClipContext(eye, end,
            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(target);
    }

    private boolean pendingRadioOverlap(ServerLevel level, BlockPos anchor, String team) {
        double min = BastionManager.getInstance().getMinimumRadioCenterDistance();
        String dimension = level.dimension().location().toString();
        return constructions.values().stream().anyMatch(c ->
            c.blueprint.definition.behaviorType == FortificationConfig.Behavior.RADIO
            && c.dimension.equals(dimension)
            && RadioCoveragePolicy.blocksPlacement(c.team, team, c.anchor.distSqr(anchor), min));
    }

    private int habCountForRadio(BastionData radio, String team) {
        double radiusSq = Math.pow(LogisticsConfig.get().radioBuildRadius, 2);
        int count = 0;
        for (BastionData b : BastionManager.getInstance().getAllBastions()) {
            if (b.isActive() && b.isHab() && team.equals(b.getTeam())
                && b.getPosition().distSqr(radio.getPosition()) <= radiusSq) count++;
        }
        for (Construction c : constructions.values()) {
            // 已建成（c.complete）的 HAB 已经是 BastionData，上面那段已经数过；这里只数在建的，
            // 否则每个 HAB 会被数两次，导致 max_habs_per_radio 实际上只有一半生效。
            if (!c.complete
                && c.blueprint.definition.behaviorType == FortificationConfig.Behavior.HAB
                && radio.getBastionId().equals(c.radioId)) count++;
        }
        return count;
    }

    private static int maxHabsFor(ServerPlayer player) {
        String factionId = org.espetro.team.ClassCountManager.getInstance().getPlayerFaction(player.getUUID());
        var faction = factionId == null ? null : org.espetro.team.FactionDataProvider.getOrCreateLoader().getFaction(factionId);
        return faction == null ? 2 : Math.max(0, faction.maxHabsPerRadio);
    }

    private static int countNearbyTeammates(ServerPlayer player, String team, BlockPos center, double radius) {
        int count = 0;
        double radiusSq = radius * radius;
        for (ServerPlayer other : player.serverLevel().players()) {
            if (other != player && other.isAlive() && !other.isSpectator()
                && team.equals(Espetro.getPlayerTeam(other)) && other.blockPosition().distSqr(center) <= radiusSq) count++;
        }
        return count;
    }

    private static String nextBastionName(String team, boolean radio) {
        int number = 1;
        for (BastionData data : BastionManager.getInstance().getAllBastions()) {
            if (data.isActive() && team.equals(data.getTeam()) && (radio ? data.isRadio() : data.isHab())) number++;
        }
        return ("ATTACK".equals(team) ? "进攻" : "防守") + (radio ? "Radio-" : "兵站-") + number;
    }

    private static void sendProgress(ServerPlayer player, Construction c, boolean building) {
        int value = c.complete ? c.structuralValue : c.progress;
        int maximum = c.complete ? c.blueprint.definition.durability.structuralValue : c.required();
        NetworkManager.NET.send(PacketDistributor.PLAYER.with(() -> player),
            new FortificationProgressPacket(c.blueprint.displayName, value, maximum, building));
    }

    @Nullable
    private ServerLevel levelFor(Construction construction) {
        if (Espetro.getServer() == null) return null;
        for (ServerLevel level : Espetro.getServer().getAllLevels()) {
            if (level.dimension().location().toString().equals(construction.dimension)) return level;
        }
        return null;
    }

    private static UUID stableMapId(String dimension, BlockPos pos) {
        return UUID.nameUUIDFromBytes(("espetro-fort|" + dimension + "|" + pos.asLong())
            .getBytes(StandardCharsets.UTF_8));
    }

    private static String posKey(ServerLevel level, BlockPos pos) {
        return posKey(level.dimension().location().toString(), pos);
    }

    private static String posKey(String dimension, BlockPos pos) {
        return dimension + "|" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    @Nullable
    private static String normalizeTeam(@Nullable String team) {
        if (team == null) return null;
        String normalized = team.trim().toUpperCase(Locale.ROOT);
        return "ATTACK".equals(normalized) || "DEFEND".equals(normalized) ? normalized : null;
    }
}
