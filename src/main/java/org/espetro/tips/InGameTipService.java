package org.espetro.tips;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.network.PacketDistributor;
import org.espetro.Espetro;
import org.espetro.logistics.LogisticsConfig;
import org.espetro.network.InGameTipConfigSyncPacket;
import org.espetro.network.InGameTipControlPacket;
import org.espetro.network.InGameTipTriggerPacket;
import org.espetro.network.NetworkManager;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side manager for loading, reloading, syncing, and firing configurable in-game tips.
 */
public final class InGameTipService {

    private static volatile InGameTipConfig activeConfig = InGameTipConfig.createDefault();
    private static volatile String activeJson = activeConfig.toJson();

    private InGameTipService() {
    }

    public static Path configPath() {
        return FMLPaths.CONFIGDIR.get().resolve(InGameTipConfig.RELATIVE_CONFIG_PATH);
    }

    public static InGameTipConfig getConfig() {
        return activeConfig;
    }

    public static synchronized boolean loadOrReload(@Nullable MinecraftServer server) {
        Path path = configPath();
        try {
            InGameTipConfig loaded = InGameTipConfig.loadOrCreate(path);
            activeConfig = loaded;
            activeJson = loaded.toJson();
            Espetro.LOGGER.info("[Tips] 已加载局内小贴士配置: {} (enabled={}, 条目数={})",
                path, loaded.enabled, loaded.tips.size());
            if (server != null) {
                syncConfigToAll(server);
            }
            return true;
        } catch (Exception e) {
            Espetro.LOGGER.error("[Tips] 加载局内小贴士配置失败，保留当前/默认配置: {}", path, e);
            return false;
        }
    }

    public static void syncConfigToPlayer(@Nullable ServerPlayer player) {
        if (player == null) return;
        NetworkManager.NET.send(
            PacketDistributor.PLAYER.with(() -> player),
            new InGameTipConfigSyncPacket(activeJson));
    }

    public static void syncConfigToAll(@Nullable MinecraftServer server) {
        if (server == null) return;
        InGameTipConfigSyncPacket packet = new InGameTipConfigSyncPacket(activeJson);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            NetworkManager.NET.send(PacketDistributor.PLAYER.with(() -> player), packet);
        }
    }

    public static void trigger(@Nullable ServerPlayer player, String tipId) {
        trigger(player, tipId, Map.of(), false);
    }

    public static void trigger(@Nullable ServerPlayer player, String tipId, Map<String, String> params) {
        trigger(player, tipId, params, false);
    }

    public static void triggerByUuid(@Nullable MinecraftServer server, @Nullable UUID uuid,
                                     String tipId, Map<String, String> params) {
        if (server == null || uuid == null) return;
        ServerPlayer player = server.getPlayerList().getPlayer(uuid);
        if (player != null) {
            trigger(player, tipId, params, false);
        }
    }

    public static void preview(@Nullable ServerPlayer player, String tipId, Map<String, String> params) {
        trigger(player, tipId, params, true);
    }

    public static void trigger(@Nullable ServerPlayer player, String tipId,
                               Map<String, String> params, boolean forcePreview) {
        if (player == null || tipId == null || tipId.isBlank()) return;
        InGameTipConfig cfg = activeConfig;
        if (!forcePreview) {
            if (!cfg.enabled) return;
            InGameTipConfig.TipEntry entry = cfg.find(tipId);
            if (entry == null || !entry.enabled) return;
        }
        NetworkManager.NET.send(
            PacketDistributor.PLAYER.with(() -> player),
            new InGameTipTriggerPacket(tipId, forcePreview, params == null ? Map.of() : params));
    }

    /**
     * Triggers a tip for all friendly players inside the same FOB radius around {@code fobCenter}.
     * Used when a new fortification is deployed under construction inside a FOB.
     */
    public static void triggerForFobTeamPlayers(@Nullable ServerLevel level,
                                                @Nullable BlockPos fobCenter,
                                                @Nullable String team,
                                                String tipId,
                                                Map<String, String> params) {
        if (level == null || fobCenter == null || team == null || team.isBlank()) return;
        InGameTipConfig cfg = activeConfig;
        if (!cfg.enabled) return;
        InGameTipConfig.TipEntry entry = cfg.find(tipId);
        if (entry == null || !entry.enabled) return;

        double radius = LogisticsConfig.get().radioBuildRadius;
        double radiusSq = radius * radius;
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator()) continue;
            if (!team.equalsIgnoreCase(Espetro.getPlayerTeam(player))) continue;
            if (player.blockPosition().distSqr(fobCenter) <= radiusSq) {
                trigger(player, tipId, params, false);
            }
        }
    }

    public static void resetSeen(@Nullable ServerPlayer player) {
        if (player == null) return;
        NetworkManager.NET.send(
            PacketDistributor.PLAYER.with(() -> player),
            new InGameTipControlPacket(InGameTipControlPacket.Action.RESET_SEEN));
    }

    public static Collection<String> tipIds() {
        return activeConfig.entriesById().keySet();
    }
}
