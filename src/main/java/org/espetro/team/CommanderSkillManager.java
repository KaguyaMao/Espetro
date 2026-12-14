package org.espetro.team;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import org.espetro.Espetro;
import org.espetro.commander.ArtilleryStrikeScheduler;
import org.espetro.commander.BuiltInCommanderSkills;
import org.espetro.commander.CommanderSkillContext;
import org.espetro.commander.CommanderSkillDefinition;
import org.espetro.commander.CommanderSkillRegistry;
import org.espetro.network.NetworkManager;
import org.esradial.es.api.ArtillerySupportService;
import org.esradial.es.api.EsServices;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 指挥官与小队长战术技能运行时管理器（纯 Java 实现，无 KubeJS/Rhino 依赖）。
 */
public class CommanderSkillManager {

    private static CommanderSkillManager INSTANCE;
    private static final int MAX_ARTILLERY_REQUEST_HISTORY = 128;

    private final Map<UUID, Map<String, Long>> cooldownEndTicks = new HashMap<>();
    private final List<ArtillerySupportRequest> artillerySupportRequests = new ArrayList<>();
    private final Map<UUID, String> pendingTargetSkillIds = new HashMap<>();

    public record SkillView(String id, String displayName, String description, String stats, String icon) {
    }

    public record SkillStatus(String id,
                              String displayName,
                              boolean registered,
                              boolean commander,
                              boolean phaseAllowed,
                              boolean onCooldown,
                              int cooldownSeconds,
                              boolean targetMap,
                              boolean canUse,
                              String phase) {
        public String getId() { return id; }
        public String getDisplayName() { return displayName; }
        public boolean isRegistered() { return registered; }
        public boolean isCommander() { return commander; }
        public boolean isPhaseAllowed() { return phaseAllowed; }
        public boolean isOnCooldown() { return onCooldown; }
        public int getCooldownSeconds() { return cooldownSeconds; }
        public boolean isTargetMap() { return targetMap; }
        public boolean canUse() { return canUse; }
        public String getPhase() { return phase; }
    }

    public record ArtillerySupportRequest(UUID commanderId,
                                          String commanderName,
                                          String skillId,
                                          String skillName,
                                          String team,
                                          ResourceKey<Level> dimension,
                                          double x,
                                          double y,
                                          double z,
                                          BlockPos blockPos,
                                          long gameTime,
                                          long createdAtMillis) {
        public UUID getCommanderId() { return commanderId; }
        public String getCommanderName() { return commanderName; }
        public String getSkillId() { return skillId; }
        public String getSkillName() { return skillName; }
        public String getTeam() { return team; }
        public ResourceKey<Level> getDimension() { return dimension; }
        public String getDimensionId() { return dimension.location().toString(); }
        public double getX() { return x; }
        public double getY() { return y; }
        public double getZ() { return z; }
        public BlockPos getBlockPos() { return blockPos; }
        public int getBlockX() { return blockPos.getX(); }
        public int getBlockY() { return blockPos.getY(); }
        public int getBlockZ() { return blockPos.getZ(); }
        public long getGameTime() { return gameTime; }
        public long getCreatedAtMillis() { return createdAtMillis; }
        public ServerPlayer getCommander() {
            MinecraftServer server = Espetro.getServer();
            return server == null ? null : server.getPlayerList().getPlayer(commanderId);
        }
    }

    private CommanderSkillManager() {
        INSTANCE = this;
    }

    public static CommanderSkillManager getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new CommanderSkillManager();
        }
        return INSTANCE;
    }

    public static void init() {
        INSTANCE = new CommanderSkillManager();
        BuiltInCommanderSkills.registerAll();
    }

    public boolean activateSkill(ServerPlayer commander, CommanderSkillType skillType) {
        if (commander == null || skillType == null) {
            return false;
        }
        return activateSkill(commander, skillType.getId());
    }

    public boolean activateSkill(ServerPlayer commander, String skillId) {
        if (commander == null || skillId == null || skillId.isBlank()) {
            return false;
        }
        CommanderSkillDefinition definition = CommanderSkillRegistry.getDefinition(skillId);
        if (definition == null) {
            Espetro.sendToPlayer(commander, "§c未注册的指挥官技能: " + skillId);
            return false;
        }
        if (!canPlayerUseSkill(commander, definition)) {
            Espetro.sendToPlayer(commander, "§c你没有权限使用该技能（需要: "
                + definition.allowedRolesWire() + "）");
            return false;
        }
        GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
        if (phase != GamePhase.BATTLE) {
            Espetro.sendToPlayer(commander, phase == GamePhase.DEPLOYING
                ? "§c部署阶段不可使用指挥官技能，进入对战阶段后才开放。"
                : "§c当前阶段无法使用技能！");
            return false;
        }
        if (isOnCooldown(commander.getUUID(), skillId)) {
            int remaining = getRemainingCooldownSeconds(commander.getUUID(), skillId);
            Espetro.sendToPlayer(commander, "§c技能冷却中，剩余 " + remaining + " 秒");
            return false;
        }

        if (definition.isTargetMapTrigger()) {
            return beginArtilleryTargetSelection(commander, definition.id());
        }

        CommanderSkillContext ctx = CommanderSkillContext.activate(
            definition, commander, normalizeTeam(Espetro.getPlayerTeam(commander)));
        boolean success = CommanderSkillRegistry.execute(definition.id(), ctx);
        if (success) {
            finishCommanderSkill(commander, definition.id(), definition.displayName(),
                definition.cooldownSeconds() * 20L);
        }
        return success;
    }

    /** 玩家是否满足技能声明的使用角色（指挥官 / 小队长）。 */
    public boolean canPlayerUseSkill(ServerPlayer player, CommanderSkillDefinition definition) {
        if (player == null || definition == null) {
            return false;
        }
        UUID uuid = player.getUUID();
        if (definition.allowsCommander() && VoteManager.getInstance().isCommander(uuid)) {
            return true;
        }
        return definition.allowsSquadLeader() && SquadManager.getInstance().isSquadLeader(uuid);
    }

    public boolean canPlayerUseSkill(ServerPlayer player, String skillId) {
        return canPlayerUseSkill(player, CommanderSkillRegistry.getDefinition(skillId));
    }

    public boolean beginArtilleryTargetSelection(ServerPlayer commander) {
        return beginArtilleryTargetSelection(commander, CommanderSkillRegistry.DEFAULT_ARTILLERY_SKILL_ID);
    }

    public boolean beginArtilleryTargetSelection(ServerPlayer commander, String skillId) {
        if (commander == null) {
            return false;
        }
        Optional<ArtillerySupportService> service = EsServices.find(ArtillerySupportService.class);
        if (service.isEmpty()) {
            Espetro.sendToPlayer(commander, "§c该指挥官技能需要安装 ESPoints 才能打开战术选点地图。");
            return false;
        }
        String resolvedSkillId = (skillId == null || skillId.isBlank())
            ? CommanderSkillRegistry.DEFAULT_ARTILLERY_SKILL_ID : skillId;
        String targetMode = artilleryTargetMode(resolvedSkillId);
        boolean opened = service.get().openTargetMap(commander, targetMode);
        if (opened) {
            pendingTargetSkillIds.put(commander.getUUID(), resolvedSkillId);
        }
        return opened;
    }

    /** 技能的选点形态：徐进弹幕为 {@code line}，其余为 {@code point}。 */
    public static String artilleryTargetMode(String skillId) {
        CommanderSkillDefinition definition = CommanderSkillRegistry.getDefinition(skillId);
        if (definition == null) {
            return "point";
        }
        return definition.triggerType() == CommanderSkillDefinition.TriggerType.TARGET_LINE
            ? "line" : "point";
    }

    /**
     * 提交徐进弹幕起止线段：统一复用 {@link CommanderSkillRegistry} 与 {@link ArtilleryStrikeScheduler}。
     */
    public boolean submitBarrageTarget(ServerPlayer commander, double startX, double startZ,
                                       double endX, double endZ) {
        if (commander == null || !Double.isFinite(startX) || !Double.isFinite(startZ)
            || !Double.isFinite(endX) || !Double.isFinite(endZ)) {
            return false;
        }
        TargetCheckResult check = validateTargetSubmission(commander);
        if (check == null) {
            return false;
        }

        ServerLevel level = commander.serverLevel();
        BlockPos startBlock = resolveArtilleryTargetBlock(level, startX, startZ);
        BlockPos endBlock = resolveArtilleryTargetBlock(level, endX, endZ);
        ArtillerySupportRequest request = new ArtillerySupportRequest(
            commander.getUUID(), commander.getName().getString(),
            check.definition().id(), check.definition().displayName(),
            check.team(), level.dimension(), startX, startBlock.getY(), startZ,
            startBlock, level.getGameTime(), System.currentTimeMillis());

        CommanderSkillContext ctx = CommanderSkillContext.lineTarget(
            check.definition(), request, commander, level, startBlock, endX, endZ);
        if (!CommanderSkillRegistry.execute(check.definition().id(), ctx)) {
            return false;
        }
        recordRequest(request);
        finishCommanderSkill(commander, check.definition().id(), check.definition().displayName(),
            check.definition().cooldownSeconds() * 20L);

        ArtilleryZoneBridge.showZone(
            check.team(), "line", startX, startZ, endX, endZ,
            ArtilleryZoneBridge.COVERAGE_RADIUS, check.definition().icon(),
            level.dimension().location().toString(), ArtilleryZoneBridge.ZONE_DURATION_MS);
        Espetro.LOGGER.info("指挥官 {} 提交 {} 徐进弹幕: ({}, {}) → ({}, {})",
            commander.getName().getString(), check.definition().displayName(),
            startBlock.getX(), startBlock.getZ(), endBlock.getX(), endBlock.getZ());
        return true;
    }

    /** 提交定点炮击坐标。 */
    public boolean submitArtillerySupportTarget(ServerPlayer commander, double x, double z) {
        if (commander == null || !Double.isFinite(x) || !Double.isFinite(z)) {
            return false;
        }
        TargetCheckResult check = validateTargetSubmission(commander);
        if (check == null) {
            return false;
        }

        ServerLevel level = commander.serverLevel();
        BlockPos targetBlock = resolveArtilleryTargetBlock(level, x, z);
        ArtillerySupportRequest request = new ArtillerySupportRequest(
            commander.getUUID(), commander.getName().getString(),
            check.definition().id(), check.definition().displayName(),
            check.team(), level.dimension(), x, targetBlock.getY(), z,
            targetBlock, level.getGameTime(), System.currentTimeMillis());

        CommanderSkillContext ctx = CommanderSkillContext.pointTarget(
            check.definition(), request, commander, level, targetBlock);
        if (!CommanderSkillRegistry.execute(check.definition().id(), ctx)) {
            return false;
        }
        recordRequest(request);
        finishCommanderSkill(commander, check.definition().id(), check.definition().displayName(),
            check.definition().cooldownSeconds() * 20L);

        ArtilleryZoneBridge.showZone(
            check.team(), "circle", x, z, 0.0D, 0.0D,
            ArtilleryZoneBridge.COVERAGE_RADIUS, check.definition().icon(),
            level.dimension().location().toString(), ArtilleryZoneBridge.ZONE_DURATION_MS);
        Espetro.LOGGER.info("指挥官 {} 提交 {} 定点坐标: {} {} {} ({})",
            commander.getName().getString(), check.definition().displayName(),
            targetBlock.getX(), targetBlock.getY(), targetBlock.getZ(), request.getDimensionId());
        return true;
    }

    private record TargetCheckResult(CommanderSkillDefinition definition, String team) {
    }

    private TargetCheckResult validateTargetSubmission(ServerPlayer commander) {
        UUID commanderId = commander.getUUID();
        String skillId = pendingTargetSkillIds.remove(commanderId);
        if (skillId == null || skillId.isBlank()) {
            skillId = CommanderSkillRegistry.DEFAULT_ARTILLERY_SKILL_ID;
        }
        CommanderSkillDefinition definition = CommanderSkillRegistry.getDefinition(skillId);
        String skillName = definition != null ? definition.displayName() : "选点技能";
        if (definition == null || !canPlayerUseSkill(commander, definition)) {
            Espetro.sendToPlayer(commander, "§c你没有权限提交" + skillName + "坐标！");
            return null;
        }
        if (!definition.isTargetMapTrigger()) {
            Espetro.sendToPlayer(commander, "§c" + skillName + "不支持战术地图选点。");
            return null;
        }
        GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
        if (phase != GamePhase.BATTLE) {
            Espetro.sendToPlayer(commander, "§c仅在对战阶段可提交" + skillName + "坐标！");
            return null;
        }
        if (isOnCooldown(commanderId, definition.id())) {
            int remaining = getRemainingCooldownSeconds(commanderId, definition.id());
            Espetro.sendToPlayer(commander, "§c" + skillName + "冷却中，剩余 " + remaining + " 秒");
            return null;
        }
        String team = normalizeTeam(Espetro.getPlayerTeam(commander));
        if (team == null) {
            Espetro.sendToPlayer(commander, "§c你不属于任何阵营，无法提交" + skillName + "坐标！");
            return null;
        }
        return new TargetCheckResult(definition, team);
    }

    private void recordRequest(ArtillerySupportRequest request) {
        synchronized (artillerySupportRequests) {
            while (artillerySupportRequests.size() >= MAX_ARTILLERY_REQUEST_HISTORY) {
                artillerySupportRequests.remove(0);
            }
            artillerySupportRequests.add(request);
        }
    }

    private BlockPos resolveArtilleryTargetBlock(ServerLevel level, double x, double z) {
        int blockX = Mth.floor(x);
        int blockZ = Mth.floor(z);
        int y = level.hasChunk(blockX >> 4, blockZ >> 4)
            ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ)
            : level.getSeaLevel();
        return new BlockPos(blockX, y, blockZ);
    }

    private void finishCommanderSkill(ServerPlayer commander, String skillId, String displayName, long cooldownTicks) {
        if (org.espetro.debug.EspetroDebugRules.skillNoCooldown()) {
            cooldownTicks = 0L;
        }
        cooldownEndTicks
            .computeIfAbsent(commander.getUUID(), k -> new HashMap<>())
            .put(skillId, getServerTick() + cooldownTicks);

        NetworkManager.sendCommanderSkillSync(commander);

        String team = Espetro.getPlayerTeam(commander);
        if (team != null) {
            String roleLabel = VoteManager.getInstance().isCommander(commander.getUUID())
                ? "指挥官"
                : (SquadManager.getInstance().isSquadLeader(commander.getUUID()) ? "队长" : "玩家");
            Espetro.broadcastToTeam(team, "§6⚡ " + roleLabel + " "
                + commander.getName().getString() + " 发动了 " + displayName + "！");
        }
    }

    /** 进入对战阶段时统一为所有有权限者起算初始冷却。 */
    public void armSkillCooldownsOnBattleStart() {
        MinecraftServer server = Espetro.getServer();
        if (server == null || org.espetro.debug.EspetroDebugRules.skillNoCooldown(server)) {
            return;
        }
        long now = getServerTick();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Map<String, Long> perSkill = cooldownEndTicks.computeIfAbsent(player.getUUID(), k -> new HashMap<>());
            boolean changed = false;
            for (CommanderSkillDefinition definition : CommanderSkillRegistry.getDefinitions()) {
                if (definition == null || !definition.enabled() || !canPlayerUseSkill(player, definition)) {
                    continue;
                }
                perSkill.put(definition.id(), now + definition.cooldownSeconds() * 20L);
                changed = true;
            }
            if (changed) {
                NetworkManager.sendCommanderSkillSync(player);
            }
        }
        Espetro.LOGGER.info("对战阶段开始：已为在线指挥官与队长起算技能冷却");
    }

    public boolean isOnCooldown(UUID uuid, CommanderSkillType type) {
        return type != null && isOnCooldown(uuid, type.getId());
    }

    public boolean isOnCooldown(UUID uuid, String skillId) {
        if (org.espetro.debug.EspetroDebugRules.skillNoCooldown()) {
            return false;
        }
        Map<String, Long> map = cooldownEndTicks.get(uuid);
        if (map == null) return false;
        Long endTick = map.get(skillId);
        return endTick != null && getServerTick() < endTick;
    }

    public int getRemainingCooldownSeconds(UUID uuid, CommanderSkillType type) {
        return type == null ? 0 : getRemainingCooldownSeconds(uuid, type.getId());
    }

    public int getRemainingCooldownSeconds(UUID uuid, String skillId) {
        Map<String, Long> map = cooldownEndTicks.get(uuid);
        if (map == null) return 0;
        Long endTick = map.get(skillId);
        if (endTick == null) return 0;
        long remaining = endTick - getServerTick();
        return remaining <= 0 ? 0 : (int) Math.ceil(remaining / 20.0);
    }

    public Map<String, Integer> getCooldownData(UUID uuid) {
        Map<String, Integer> data = new HashMap<>();
        for (SkillView view : getSkillViews()) {
            data.put(view.id(), getRemainingCooldownSeconds(uuid, view.id()));
        }
        return data;
    }

    public SkillStatus getSkillStatus(ServerPlayer commander, String skillId) {
        String normalizedSkillId = skillId == null ? "" : skillId.trim();
        CommanderSkillDefinition definition = CommanderSkillRegistry.getDefinition(normalizedSkillId);
        GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
        boolean commanderAllowed = commander != null && VoteManager.getInstance().isCommander(commander.getUUID());
        boolean roleAllowed = canPlayerUseSkill(commander, definition);
        boolean phaseAllowed = phase == GamePhase.BATTLE;
        int cooldownSeconds = commander == null ? 0 : getRemainingCooldownSeconds(commander.getUUID(), normalizedSkillId);
        boolean onCooldown = cooldownSeconds > 0;
        boolean registered = definition != null;
        boolean canUse = registered && roleAllowed && phaseAllowed && !onCooldown;

        return new SkillStatus(
            normalizedSkillId,
            definition != null ? definition.displayName() : normalizedSkillId,
            registered, commanderAllowed, phaseAllowed, onCooldown, cooldownSeconds,
            definition != null && definition.isTargetMapTrigger(), canUse, phase.name());
    }

    public List<SkillView> getSkillViews() {
        return CommanderSkillRegistry.getDefinitions().stream()
            .map(CommanderSkillManager::toSkillView)
            .toList();
    }

    /** 仅返回该玩家角色允许使用的技能列表。 */
    public List<SkillView> getSkillViewsFor(ServerPlayer player) {
        if (player == null) {
            return List.of();
        }
        List<SkillView> views = new ArrayList<>();
        for (CommanderSkillDefinition definition : CommanderSkillRegistry.getDefinitions()) {
            if (canPlayerUseSkill(player, definition)) {
                views.add(toSkillView(definition));
            }
        }
        return views;
    }

    private static SkillView toSkillView(CommanderSkillDefinition definition) {
        String stats = definition.stats().isBlank()
            ? "§8冷却: " + definition.cooldownSeconds() + "秒"
            : definition.stats();
        return new SkillView(definition.id(), definition.displayName(),
            definition.description(), stats, definition.icon());
    }

    public ArtillerySupportRequest getLatestArtillerySupportRequest() {
        synchronized (artillerySupportRequests) {
            return artillerySupportRequests.isEmpty()
                ? null : artillerySupportRequests.get(artillerySupportRequests.size() - 1);
        }
    }

    public ArtillerySupportRequest getLatestCommanderSkillTargetRequest() {
        return getLatestArtillerySupportRequest();
    }

    public List<ArtillerySupportRequest> getArtillerySupportRequestsSnapshot() {
        synchronized (artillerySupportRequests) {
            return List.copyOf(artillerySupportRequests);
        }
    }

    public List<ArtillerySupportRequest> getCommanderSkillTargetRequestsSnapshot() {
        return getArtillerySupportRequestsSnapshot();
    }

    public List<ArtillerySupportRequest> drainArtillerySupportRequests() {
        synchronized (artillerySupportRequests) {
            List<ArtillerySupportRequest> drained = List.copyOf(artillerySupportRequests);
            artillerySupportRequests.clear();
            return drained;
        }
    }

    public List<ArtillerySupportRequest> drainCommanderSkillTargetRequests() {
        return drainArtillerySupportRequests();
    }

    private String normalizeTeam(String team) {
        if (team == null || team.isBlank()) {
            return null;
        }
        String normalized = team.toLowerCase(Locale.ROOT);
        if (normalized.contains("attack") || normalized.contains("attacker")
            || team.contains("进攻") || team.contains("攻方")) {
            return "ATTACK";
        }
        if (normalized.contains("defend") || normalized.contains("defender")
            || team.contains("防守") || team.contains("守方")) {
            return "DEFEND";
        }
        return null;
    }

    private long getServerTick() {
        MinecraftServer server = Espetro.getServer();
        return server == null ? 0L : server.getTickCount();
    }

    public void onServerTick() {
    }

    public void reset() {
        cooldownEndTicks.clear();
        pendingTargetSkillIds.clear();
        synchronized (artillerySupportRequests) {
            artillerySupportRequests.clear();
        }
        ArtilleryStrikeScheduler.clearAll();
    }
}
