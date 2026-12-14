package org.espetro.vehicle;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.entity.EntityMountEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.espetro.Espetro;
import org.espetro.mapconfig.BattlefieldContext;
import org.espetro.team.ClassCountManager;
import org.espetro.team.FactionDataLoader;
import org.espetro.team.FactionDataProvider;
import org.espetro.team.GamePhase;
import org.espetro.team.GameStateManager;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Event-driven, server-authoritative access policy for restricted SBW seats. */
@Mod.EventBusSubscriber(modid = Espetro.MOD_ID)
public final class VehicleSeatAccessPolicy {

    private static final long DENIAL_MESSAGE_INTERVAL_MS = 1_000L;
    private static final Map<UUID, Long> LAST_DENIAL_MESSAGE = new ConcurrentHashMap<>();

    private VehicleSeatAccessPolicy() {
    }

    static boolean requiresVehicleCrew(int requiredSeatCount, int seatIndex) {
        return seatIndex >= 0 && seatIndex < Math.max(0, requiredSeatCount);
    }

    static int firstAvailableUnrestrictedSeat(int requiredSeatCount,
                                              List<?> seatOccupants) {
        if (seatOccupants == null) return -1;
        for (int seatIndex = 0; seatIndex < seatOccupants.size(); seatIndex++) {
            if (seatOccupants.get(seatIndex) == null
                && !requiresVehicleCrew(requiredSeatCount, seatIndex)) {
                return seatIndex;
            }
        }
        return -1;
    }

    public static boolean resolvesVehicleCrew(Boolean configured, String icon) {
        if (configured != null) return configured;
        return icon != null && "crewman".equalsIgnoreCase(icon.trim());
    }

    public static boolean isVehicleCrew(ServerPlayer player) {
        ClassCountManager counts = ClassCountManager.getInstance();
        if (player == null || counts == null) return false;
        String classId = counts.getPlayerClass(player.getUUID());
        if (classId == null || classId.isBlank()) return false;
        FactionDataLoader.ClassKitData kit =
            FactionDataProvider.getOrCreateLoader().getClassKit(classId);
        return kit != null && kit.isVehicleCrew();
    }

    public static boolean mayUseSeat(ServerPlayer player, Entity vehicle, int seatIndex) {
        // 白名单载具：座位权限（组员座位/敌对阵营禁乘）全部豁免。
        if (VehicleNativeWhitelist.isNative(vehicle)) return true;
        if (!isRestrictionActive(player)) return true;
        // 敌对阵营：任何座位都不许用（换座 / 操作武器一并拦截）
        if (VehicleEventHandler.isEnemyVehicle(player, vehicle)) {
            VehicleEventHandler.notifyEnemyVehicle(player);
            return false;
        }
        int requiredSeatCount = getRequiredVehicleCrewSeatCount(vehicle);
        return !requiresVehicleCrew(requiredSeatCount, seatIndex) || isVehicleCrew(player);
    }

    /** Used by the optional SBW changeSeat mixin. */
    public static boolean checkSeatChange(ServerPlayer player, Entity vehicle, int seatIndex) {
        boolean allowed = mayUseSeat(player, vehicle, seatIndex);
        if (!allowed) notifyDenied(player);
        return allowed;
    }

    /** Re-check after a successful class mutation; no polling is required. */
    public static void revalidateCurrentSeat(ServerPlayer player) {
        SbwVehicleSeatResolver.SeatState state =
            SbwVehicleSeatResolver.resolveCurrent(player);
        if (state == null) return;
        // 白名单载具：换职业/退队不把人踢下座位。
        if (VehicleNativeWhitelist.isNative(state.vehicle())) return;
        if (mayUseSeat(player, state.vehicle(), state.seatIndex())) return;
        player.stopRiding();
        notifyDenied(player);
    }

    public static void clear(UUID playerId) {
        if (playerId != null) LAST_DENIAL_MESSAGE.remove(playerId);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onMount(EntityMountEvent event) {
        if (event.getLevel().isClientSide() || !event.isMounting()
            || !(event.getEntityMounting() instanceof ServerPlayer player)) {
            return;
        }
        Entity vehicle = event.getEntityBeingMounted();
        if (!SbwVehicleSeatResolver.isSupportedVehicle(vehicle)) return;

        // 白名单载具：不做归属 cancel、不做座位重派，完全走 SBW 原生上车。
        if (VehicleNativeWhitelist.isNative(vehicle)) return;

        // 小队归属准入（主城阶段放行；非队长成员不能上未认领/非本队的载具）。
        // 作为读条通道 tryMount 之外的最后防线，覆盖任何其他上车路径。
        if (!VehicleEventHandler.isMountAllowed(player, vehicle)) {
            event.setCanceled(true);
            return;
        }

        int requiredSeatCount = getRequiredVehicleCrewSeatCount(vehicle);
        if (!isRestrictionActive(player) || isVehicleCrew(player) || requiredSeatCount <= 0) {
            return;
        }

        // Non-crew players do not occupy an empty driver/gunner seat merely because
        // it appears first in SBW's seat list. Route this one mount operation to the
        // first empty unrestricted passenger seat instead.
        List<?> seats = SbwVehicleSeatResolver.getOrderedSeatOccupants(vehicle);
        int targetSeat = firstAvailableUnrestrictedSeat(requiredSeatCount, seats);
        if (targetSeat < 0
            || !SbwVehicleSeatResolver.overrideNextMountSeat(vehicle, player, targetSeat)) {
            event.setCanceled(true);
            notifyNoVacancy(player);
        }
    }

    static int getRequiredVehicleCrewSeatCount(Entity vehicle) {
        if (vehicle == null) return 0;
        VehicleManager manager = VehicleManager.getInstance();
        String factionId = manager.getVehicleFactionId(vehicle.getUUID());
        String vehicleType = manager.getVehicleType(vehicle.getUUID());
        if (factionId != null && vehicleType != null) {
            VehicleConfig.VehicleTypeConfig config =
                VehicleConfig.getVehicleConfig(factionId, vehicleType);
            if (config != null) {
                // 同一槽位可能停不同载具（如 acv 槽既有 0 组员的运兵车、也有 2 组员的步战车），
                // 所以先按“这辆车真实的实体类型”匹配槽位，再用槽位自己的要求。
                String entityId = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                    .getKey(vehicle.getType()).toString();
                return configuredCrewSeats(config, entityId);
            }
        }
        return 0;
    }

    static int configuredCrewSeats(VehicleConfig.VehicleTypeConfig config, String entityId) {
        for (VehicleConfig.VehicleSlotConfig slot : config.slots) {
            if (slot != null && entityId.equals(slot.entityTypeStr) && slot.vehicleCrewSeats != null) {
                return Math.max(0, slot.vehicleCrewSeats);
            }
        }
        return config.vehicleCrewSeats == null ? 0 : Math.max(0, config.vehicleCrewSeats);
    }

    private static boolean isRestrictionActive(ServerPlayer player) {
        if (player == null || !BattlefieldContext.isActiveBattlefield(player.serverLevel())) {
            return false;
        }
        GamePhase phase = GameStateManager.getInstance().getCurrentPhase();
        return phase == GamePhase.DEPLOYING || phase == GamePhase.BATTLE;
    }

    private static void notifyDenied(ServerPlayer player) {
        notify(player, "§c该座位仅限载具组员。");
        org.espetro.tips.InGameTipService.trigger(player,
            org.espetro.tips.InGameTipIds.VEHICLE_SEAT_DENIED);
    }

    private static void notifyNoVacancy(ServerPlayer player) {
        notify(player, "§c载具上没有空余位置了。");
        org.espetro.tips.InGameTipService.trigger(player,
            org.espetro.tips.InGameTipIds.VEHICLE_SEAT_DENIED);
    }

    private static void notify(ServerPlayer player, String message) {
        long now = System.currentTimeMillis();
        Long previous = LAST_DENIAL_MESSAGE.put(player.getUUID(), now);
        if (previous != null && now - previous < DENIAL_MESSAGE_INTERVAL_MS) return;
        player.displayClientMessage(Component.literal(message), true);
    }
}
