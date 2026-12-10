package org.espetro.protection;

import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.espetro.Espetro;
import org.espetro.config.GameConfig;
import org.espetro.mapconfig.BattlefieldContext;
import org.espetro.mapconfig.MainBaseRestrictedZoneConfig;
import org.espetro.team.GamePhase;
import org.espetro.team.GameStateManager;
import org.espetro.team.SpawnPointConfig;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 敌方主基地禁区警告（原 KubeJS 脚本内置化实现）。
 *
 * <p>在备战/对战阶段（{@code DEPLOYING} / {@code BATTLE}），进入敌方主基地水平半径内的玩家将被施加：
 * 高亮（Glowing）、持续大标题警告、以及可配置的失明/缓慢/掉血惩罚。
 * 参数来源于活动地图 {@code EsConfig/game.json}，在火力侦察（{@code SEED}）模式下
 * 可由对应 {@code Points/*.json} 点位预设单独覆盖。</p>
 */
@Mod.EventBusSubscriber(modid = Espetro.MOD_ID)
public final class MainBaseRestrictedZone {

    private static final Map<UUID, Long> WARNED_SINCE_TICK = new HashMap<>();
    private static final Map<UUID, Long> LAST_TITLE_TICK = new HashMap<>();
    private static long tickCounter = 0L;

    public record ZoneHit(String enemyTeam, double distance) {
    }

    private MainBaseRestrictedZone() {
    }

    /** 清理本局警告追踪状态（对局结束/换图/阶段离开时调用）。 */
    public static void reset() {
        WARNED_SINCE_TICK.clear();
        LAST_TITLE_TICK.clear();
        tickCounter = 0L;
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        MainBaseRestrictedZoneConfig config = GameConfig.getMainBaseRestrictedZone();
        if (config == null || !config.isActive()) {
            if (!WARNED_SINCE_TICK.isEmpty() || !LAST_TITLE_TICK.isEmpty()) {
                WARNED_SINCE_TICK.clear();
                LAST_TITLE_TICK.clear();
            }
            return;
        }

        GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
        if (phase != GamePhase.DEPLOYING && phase != GamePhase.BATTLE) {
            if (!WARNED_SINCE_TICK.isEmpty() || !LAST_TITLE_TICK.isEmpty()) {
                WARNED_SINCE_TICK.clear();
                LAST_TITLE_TICK.clear();
            }
            return;
        }

        tickCounter++;
        if (tickCounter % config.checkIntervalTicks() != 0) {
            return;
        }

        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !BattlefieldContext.isActive()) {
            return;
        }

        List<SpawnPointConfig.SpawnPoint> attackBases = SpawnPointConfig.getSpawnPoints("ATTACK");
        List<SpawnPointConfig.SpawnPoint> defendBases = SpawnPointConfig.getSpawnPoints("DEFEND");
        if (attackBases.isEmpty() && defendBases.isEmpty()) {
            return;
        }

        java.util.Set<UUID> onlineIds = new java.util.HashSet<>();

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player == null || player.connection == null) {
                continue;
            }
            UUID uuid = player.getUUID();
            onlineIds.add(uuid);

            if (!player.isAlive() || player.isSpectator()
                || !BattlefieldContext.isActiveBattlefield(player.serverLevel())) {
                clearIfWarned(player, uuid);
                continue;
            }

            String team = normalizeTeam(Espetro.getPlayerTeam(player));
            if (team == null) {
                clearIfWarned(player, uuid);
                continue;
            }

            String enemyTeam = "ATTACK".equals(team) ? "DEFEND" : "ATTACK";
            List<SpawnPointConfig.SpawnPoint> enemyBases = "ATTACK".equals(enemyTeam)
                ? attackBases : defendBases;

            ZoneHit hit = findNearestEnemyBaseHit(
                player.getX(), player.getZ(), enemyTeam, enemyBases, config.radius());

            if (hit != null) {
                boolean newlyEntered = !WARNED_SINCE_TICK.containsKey(uuid);
                applyEffects(player, config);
                Long lastTitle = LAST_TITLE_TICK.get(uuid);
                if (newlyEntered || lastTitle == null
                    || (tickCounter - lastTitle) >= config.titleIntervalTicks()) {
                    sendTitle(player, config);
                    LAST_TITLE_TICK.put(uuid, tickCounter);
                }
                if (newlyEntered) {
                    WARNED_SINCE_TICK.put(uuid, tickCounter);
                    Espetro.LOGGER.info("[BaseZone] {} 进入 {} 主基地禁区（{} 格）-> 高亮 + 标题 + 惩罚",
                        player.getGameProfile().getName(), hit.enemyTeam(), Math.round(hit.distance()));
                }
            } else {
                clearIfWarned(player, uuid);
            }
        }

        // 移除已离线玩家的记录
        WARNED_SINCE_TICK.keySet().retainAll(onlineIds);
        LAST_TITLE_TICK.keySet().retainAll(onlineIds);
    }

    /**
     * 纯几何水平距离判定（X/Z 平面，避免高空等待区误判），便于单元测试直接调用。
     */
    public static @Nullable ZoneHit findNearestEnemyBaseHit(
        double playerX,
        double playerZ,
        String enemyTeam,
        List<SpawnPointConfig.SpawnPoint> enemyBases,
        double radius
    ) {
        if (radius <= 0.0 || enemyBases == null || enemyBases.isEmpty()) {
            return null;
        }
        double radiusSqr = radius * radius;
        double nearestSqr = Double.POSITIVE_INFINITY;
        for (SpawnPointConfig.SpawnPoint base : enemyBases) {
            if (base == null) {
                continue;
            }
            double dx = playerX - base.x;
            double dz = playerZ - base.z;
            double distSqr = dx * dx + dz * dz;
            if (distSqr <= radiusSqr && distSqr < nearestSqr) {
                nearestSqr = distSqr;
            }
        }
        if (Double.isFinite(nearestSqr)) {
            return new ZoneHit(enemyTeam, Math.sqrt(nearestSqr));
        }
        return null;
    }

    private static void applyEffects(ServerPlayer player, MainBaseRestrictedZoneConfig config) {
        if (config.glowTicks() > 0) {
            player.addEffect(new MobEffectInstance(
                MobEffects.GLOWING, config.glowTicks(), 0, false, false, false));
        }
        if (config.blindnessAmplifier() >= 0) {
            player.addEffect(new MobEffectInstance(
                MobEffects.BLINDNESS, config.punishTicks(), config.blindnessAmplifier(), false, false, false));
        }
        if (config.slownessAmplifier() >= 0) {
            player.addEffect(new MobEffectInstance(
                MobEffects.MOVEMENT_SLOWDOWN, config.punishTicks(), config.slownessAmplifier(), false, false, false));
        }
        if (config.damagePerCheck() > 0.0f) {
            player.hurt(player.damageSources().generic(), config.damagePerCheck());
        }
    }

    private static void sendTitle(ServerPlayer player, MainBaseRestrictedZoneConfig config) {
        try {
            player.connection.send(new ClientboundSetTitlesAnimationPacket(5, 60, 10));
            player.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(config.subtitle())));
            player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(config.title())));
        } catch (Exception e) {
            Espetro.LOGGER.warn("[BaseZone] 发送主基地禁区标题失败: {}", e.getMessage());
        }
    }

    private static void clearIfWarned(ServerPlayer player, UUID uuid) {
        LAST_TITLE_TICK.remove(uuid);
        if (WARNED_SINCE_TICK.remove(uuid) != null) {
            Espetro.LOGGER.info("[BaseZone] {} 已离开主基地禁区", player.getGameProfile().getName());
        }
    }

    private static @Nullable String normalizeTeam(@Nullable String team) {
        if (team == null || team.isBlank()) {
            return null;
        }
        String normalized = team.trim().toUpperCase(Locale.ROOT);
        return "ATTACK".equals(normalized) || "DEFEND".equals(normalized) ? normalized : null;
    }
}
