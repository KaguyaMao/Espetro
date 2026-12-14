package org.espetro.vehicle;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.server.ServerLifecycleHooks;
import org.espetro.Espetro;
import org.espetro.team.GamePhase;
import org.espetro.team.GameStateManager;
import org.espetro.team.TeamManager;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 部署阶段禁止发动进攻方载具（防守方可提前起车布防）。
 *
 * <p>严格通过延迟加载内部类与 {@link ModList} 守卫隔离 {@code superbwarfare} 软依赖，
 * 未安装 SBW 时零类加载风险。</p>
 */
@Mod.EventBusSubscriber(modid = Espetro.MOD_ID)
public final class EngineStartGate {

    private static final int CHECK_INTERVAL_TICKS = 4;
    private static final int MESSAGE_COOLDOWN_TICKS = 60;
    private static final Component BLOCKED_MESSAGE = Component.literal("§c部署阶段无法发动载具");

    private static final Map<UUID, Long> LAST_MESSAGE_TICK = new HashMap<>();
    private static volatile Boolean sbwLoaded;
    private static int tickCounter;

    private EngineStartGate() {
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (++tickCounter % CHECK_INTERVAL_TICKS != 0) {
            return;
        }
        if (GameStateManager.getInstance().getCurrentPhase() != GamePhase.DEPLOYING) {
            if (!LAST_MESSAGE_TICK.isEmpty()) {
                LAST_MESSAGE_TICK.clear();
            }
            return;
        }
        if (!isSbwPresent()) {
            return;
        }
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            return;
        }
        long now = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!TeamManager.isInAttackTeam(server, player.getGameProfile().getName())) {
                continue;
            }
            Entity vehicle = player.getRootVehicle();
            if (vehicle != null && vehicle != player && SbwEngineBlocker.blockIfVehicle(vehicle)) {
                notifyBlocked(player, now);
            }
        }
    }

    private static boolean isSbwPresent() {
        Boolean cached = sbwLoaded;
        if (cached == null) {
            cached = ModList.get().isLoaded("superbwarfare");
            sbwLoaded = cached;
        }
        return cached;
    }

    private static void notifyBlocked(ServerPlayer player, long now) {
        Long last = LAST_MESSAGE_TICK.get(player.getUUID());
        if (last != null && now - last < MESSAGE_COOLDOWN_TICKS) {
            return;
        }
        LAST_MESSAGE_TICK.put(player.getUUID(), now);
        player.displayClientMessage(BLOCKED_MESSAGE, true);
    }

    /** 仅在确认安装 superbwarfare 后才被 JVM 解析的隔离执行器。 */
    private static final class SbwEngineBlocker {
        private static final String[] ENGINE_CLASS_NAMES = {
            "com.redabysslucia.dragonrise_reforge.entity.vehicle.engine.EngineControl",
            "frontline.combat.fcp.entity.vehicle.engine.EngineControl"
        };
        private static final List<EngineBridge> BRIDGES = resolveAll();

        static boolean blockIfVehicle(Entity entity) {
            if (!(entity instanceof com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity vehicle)) {
                return false;
            }
            boolean attempted = false;
            if (vehicle.getEngineStart()) {
                vehicle.setEngineStart(false);
                attempted = true;
            }
            if (vehicle.getEngineStartOver()) {
                vehicle.setEngineStartOver(false);
                attempted = true;
            }
            for (EngineBridge bridge : BRIDGES) {
                if (bridge.state(vehicle) != 0) {
                    bridge.stop(vehicle);
                    attempted = true;
                }
            }
            return attempted;
        }

        private static List<EngineBridge> resolveAll() {
            Class<?> vehicleClass = com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity.class;
            List<EngineBridge> bridges = new ArrayList<>();
            for (String className : ENGINE_CLASS_NAMES) {
                try {
                    Class<?> type = Class.forName(className);
                    Method state = type.getMethod("state", vehicleClass);
                    Method stop = type.getMethod("stop", vehicleClass);
                    Method applies;
                    try {
                        applies = type.getMethod("appliesTo", vehicleClass);
                    } catch (NoSuchMethodException ignored) {
                        applies = null;
                    }
                    bridges.add(new EngineBridge(className, state, stop, applies));
                } catch (ClassNotFoundException ignored) {
                    // 可选扩展模组未安装，静默跳过
                } catch (NoSuchMethodException error) {
                    Espetro.LOGGER.warn("[部署引擎锁] {} 的引擎 API 不匹配，已跳过", className, error);
                }
            }
            return List.copyOf(bridges);
        }

        private record EngineBridge(String className, Method stateMethod, Method stopMethod, Method appliesMethod) {
            int state(Object vehicle) {
                try {
                    if (appliesMethod != null && !(Boolean) appliesMethod.invoke(null, vehicle)) {
                        return 0;
                    }
                    Object state = stateMethod.invoke(null, vehicle);
                    return state instanceof Byte value ? value : 0;
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                    return 0;
                }
            }

            void stop(Object vehicle) {
                try {
                    stopMethod.invoke(null, vehicle);
                } catch (ReflectiveOperationException | RuntimeException error) {
                    Espetro.LOGGER.debug("[部署引擎锁] {} 熄火失败", className, error);
                }
            }
        }
    }
}
