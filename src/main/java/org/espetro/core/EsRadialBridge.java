package org.espetro.core;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.espetro.Espetro;
import org.espetro.api.EspetroAPI;
import org.espetro.api.TacticalMapStateSnapshot;
import org.espetro.mapconfig.ActiveMapConfig;
import org.espetro.mapconfig.BattlefieldContext;
import org.espetro.mapconfig.LobbyMapCatalog;
import org.espetro.network.RoundReport;
import org.espetro.stats.RoundScoring;
import org.espetro.team.ClassCountManager;
import org.espetro.team.GamePhase;
import org.espetro.team.GameStateManager;
import org.espetro.team.SquadManager;
import org.espetro.team.TroopCountManager;
import org.espetro.team.VoteManager;
import org.esradial.es.api.BattlefieldSnapshotService;
import org.esradial.es.api.EsServices;
import org.esradial.es.api.MatchContextService;
import org.esradial.es.api.TacticalSnapshot;
import org.esradial.es.api.event.EsBastionEvent;
import org.esradial.es.api.event.EsBattlefieldEvent;
import org.esradial.es.api.event.EsMatchPhaseEvent;
import org.esradial.es.api.event.EsObjectiveEvent;
import org.esradial.es.api.event.EsPlayerTeamChangedEvent;
import org.esradial.es.model.Bounds2D;
import org.esradial.es.model.MatchPhaseKey;
import org.esradial.es.model.ObjectiveModeKey;
import org.esradial.es.model.StaminaProfile;
import org.esradial.es.model.TeamSide;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Espetro 与 EsRadial 共享底座的统一双向契约桥接层。
 *
 * <p>集中负责三件事：</p>
 * <ol>
 *   <li>向 {@link EsServices} 注册 {@link MatchContextService} 与 {@link BattlefieldSnapshotService}，
 *       使 EsPoints / EsVoice / EsICO / EsWeather 通过强类型契约读取对局上下文；</li>
 *   <li>在关键状态跃迁点发布标准 ES 领域事件（战场、阶段、阵营、兵站）；</li>
 *   <li>订阅 {@link EsObjectiveEvent} 响应 EsPoints 占点状态变化，彻底取代原 3 个反向 Mixin。</li>
 * </ol>
 */
@Mod.EventBusSubscriber(modid = Espetro.MOD_ID)
public final class EsRadialBridge {

    private static volatile boolean registered;

    private EsRadialBridge() {
    }

    /** 注册全部服务端共享 SPI（幂等，在 commonSetup 阶段调用）。 */
    public static synchronized void registerServices() {
        if (registered) {
            return;
        }
        registered = true;
        EsServices.register(MatchContextService.class, new MatchContextServiceImpl());
        EsServices.register(BattlefieldSnapshotService.class, new BattlefieldSnapshotServiceImpl());
        Espetro.LOGGER.info("Espetro 已向 EsRadial 共享底座注册 MatchContextService 与 BattlefieldSnapshotService");
    }

    public static MatchPhaseKey toPhaseKey(@Nullable GamePhase phase) {
        return phase == null
            ? MatchPhaseKey.LOBBY
            : MatchPhaseKey.parseOrDefault(phase.name(), MatchPhaseKey.LOBBY);
    }

    @Nullable
    public static TeamSide toTeamSide(@Nullable String rawTeam) {
        return TeamSide.parseNullable(rawTeam);
    }

    // ==================== 领域事件发布入口 ====================

    public static void publishBattlefieldActivated(ActiveMapConfig config, long sessionId) {
        if (config == null) {
            return;
        }
        Bounds2D bounds = resolveBounds(config);
        long seed = config.esPoints != null ? config.esPoints.objectiveSeed : 0L;
        MinecraftForge.EVENT_BUS.post(new EsBattlefieldEvent.Activated(
            config.mapFolder,
            config.dimensionKey,
            sessionId,
            seed,
            config.esConfigDir,
            bounds,
            StaminaProfile.DEFAULT
        ));
    }

    public static void publishBattlefieldCleared(ActiveMapConfig previous, long sessionId) {
        if (previous == null) {
            return;
        }
        MinecraftForge.EVENT_BUS.post(new EsBattlefieldEvent.Cleared(
            previous.mapFolder,
            previous.dimensionKey,
            sessionId
        ));
    }

    public static void publishPhaseChanged(@Nullable GamePhase previous, GamePhase current) {
        MinecraftForge.EVENT_BUS.post(new EsMatchPhaseEvent(
            toPhaseKey(previous),
            toPhaseKey(current)
        ));
    }

    public static void publishPlayerTeamChanged(ServerPlayer player,
                                                @Nullable String previousTeam,
                                                @Nullable String currentTeam) {
        if (player == null) {
            return;
        }
        MinecraftForge.EVENT_BUS.post(new EsPlayerTeamChangedEvent(
            player,
            toTeamSide(previousTeam),
            toTeamSide(currentTeam)
        ));
    }

    public static void publishBastionBuilt(UUID bastionId, String team, String kind,
                                           ResourceKey<Level> dimension, BlockPos pos) {
        TeamSide side = toTeamSide(team);
        if (side == null || bastionId == null || dimension == null || pos == null) {
            return;
        }
        MinecraftForge.EVENT_BUS.post(new EsBastionEvent.Built(bastionId, side, kind, dimension, pos));
    }

    public static void publishBastionDestroyed(UUID bastionId, String team, String kind,
                                               ResourceKey<Level> dimension, BlockPos pos,
                                               boolean friendlyDismantle) {
        TeamSide side = toTeamSide(team);
        if (side == null || bastionId == null || dimension == null || pos == null) {
            return;
        }
        MinecraftForge.EVENT_BUS.post(new EsBastionEvent.Destroyed(
            bastionId, side, kind, dimension, pos, friendlyDismantle));
    }

    @Nullable
    private static Bounds2D resolveBounds(ActiveMapConfig config) {
        LobbyMapCatalog.Bounds bounds = LobbyMapCatalog.bounds(config);
        if (bounds == null) {
            return null;
        }
        try {
            return new Bounds2D(bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    // ==================== 占点事件监听（取代原 3 个反向 Mixin） ====================

    @SubscribeEvent
    public static void onObjectiveCaptured(EsObjectiveEvent.Captured event) {
        if (event.owner() != null) {
            EspetroAPI.onCapturePointCaptured(event.owner().id());
        }
    }

    @SubscribeEvent
    public static void onObjectiveNeutralized(EsObjectiveEvent.Neutralized event) {
        String previous = event.previousOwner() == null ? null : event.previousOwner().id();
        String aggressor = event.aggressor() == null ? null : event.aggressor().id();
        EspetroAPI.onCapturePointNeutralized(previous, aggressor);
    }

    @SubscribeEvent
    public static void onObjectiveContestedTick(EsObjectiveEvent.ContestedTick event) {
        if (event.elapsedTicks() <= 0) {
            return;
        }
        for (ServerPlayer player : event.playersInZone()) {
            if (player != null) {
                RoundScoring.contested(player, event.elapsedTicks());
            }
        }
    }

    @SubscribeEvent
    public static void onObjectiveBatchCompleted(EsObjectiveEvent.BatchCompleted event) {
        if (event.capturer() != null) {
            EspetroAPI.onCaptureBatchCompleted(event.completedBatch(), event.capturer().id());
        }
    }

    @SubscribeEvent
    public static void onObjectiveVictory(EsObjectiveEvent.Victory event) {
        if (event.isLoopMode() || event.winner() == null) {
            return;
        }
        String winner = event.winner().id();
        // 攻方全占胜利时在结算快照前将守方兵力归零，保证战报曲线准确
        if (event.winner() == TeamSide.ATTACK) {
            TroopCountManager.getInstance().setDefendTroops(0,
                RoundReport.Reason.of(RoundReport.Cause.CAPTURE, "全部据点失守"));
        }
        EspetroAPI.endRound(winner);
    }

    // ==================== SPI 实现 ====================

    private static final class MatchContextServiceImpl implements MatchContextService {

        @Override
        public MatchPhaseKey currentPhase() {
            return toPhaseKey(GameStateManager.getInstance().getCurrentPhase());
        }

        @Nullable
        @Override
        public ResourceKey<Level> activeBattlefieldDimension() {
            return BattlefieldContext.getActiveDimensionKey().orElse(null);
        }

        @Nullable
        @Override
        public ServerLevel activeBattlefieldLevel(MinecraftServer server) {
            return EspetroAPI.getActiveBattlefieldLevel(server).orElse(null);
        }

        @Override
        public long battlefieldSessionId() {
            return BattlefieldContext.getSessionId();
        }

        @Nullable
        @Override
        public TeamSide playerTeam(UUID playerId) {
            if (playerId == null) {
                return null;
            }
            String stored = ClassCountManager.getInstance().getEffectivePlayerTeam(playerId);
            if (stored != null) {
                return TeamSide.parseNullable(stored);
            }
            MinecraftServer server = Espetro.getServer();
            if (server == null) {
                return null;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            return player == null ? null : TeamSide.parseNullable(Espetro.getPlayerTeam(player));
        }

        @Override
        public int playerSquadId(UUID playerId) {
            return playerId == null ? -1 : SquadManager.getInstance().getPlayerSquadId(playerId);
        }

        @Override
        public boolean isSquadLeader(UUID playerId) {
            return playerId != null && SquadManager.getInstance().isSquadLeader(playerId);
        }

        @Override
        public boolean isCommander(UUID playerId) {
            return playerId != null && VoteManager.getInstance().isCommander(playerId);
        }

        @Override
        public boolean canPlacePing(ServerPlayer player) {
            return EspetroAPI.canPlacePing(player);
        }

        @Override
        public StaminaProfile activeStaminaProfile() {
            // 主城大厅与非实战阶段免体力消耗，实战阶段启用标准配置
            return currentPhase().isCombatOrDeploying() ? StaminaProfile.DEFAULT : StaminaProfile.DISABLED;
        }

        @Override
        public void modifyTeamTickets(TeamSide side, int delta, String reason) {
            if (side != null) {
                EspetroAPI.modifyTeamTroops(side.id(), delta, reason);
            }
        }

        @Override
        public void notifyResolvedObjectiveMode(ObjectiveModeKey mode, @Nullable String laneId) {
            EspetroAPI.setResolvedObjectiveMode(mode == null ? "" : mode.name(), laneId == null ? "" : laneId);
        }
    }

    private static final class BattlefieldSnapshotServiceImpl implements BattlefieldSnapshotService {

        @Override
        public TacticalSnapshot snapshotForTeam(TeamSide team) {
            TacticalMapStateSnapshot raw = EspetroAPI.getTacticalMapStateSnapshot();
            List<TacticalSnapshot.MainBasePoint> bases = new ArrayList<>();
            for (TacticalMapStateSnapshot.TeamBaseSnapshot b : raw.teamBases()) {
                TeamSide side = TeamSide.parseNullable(b.team());
                if (side != null) {
                    bases.add(new TacticalSnapshot.MainBasePoint(side, b.name(), b.x(), b.y(), b.z(), true));
                }
            }

            List<TacticalSnapshot.BastionPoint> bastions = new ArrayList<>();
            for (EspetroAPI.FobSnapshot f : raw.structures()) {
                TeamSide side = TeamSide.parseNullable(f.team());
                if (side != null && (team == null || side == team)) {
                    bastions.add(new TacticalSnapshot.BastionPoint(
                        f.id(), side, f.type(), f.x(), f.y(), f.z(),
                        f.construction(), f.ammunition(), f.habOperational(),
                        (int) Math.round(f.buildRadius()), (int) Math.round(f.exclusionRadius()), -1));
                }
            }
            for (TacticalMapStateSnapshot.RallySnapshot r : raw.rallies()) {
                TeamSide side = TeamSide.parseNullable(r.team());
                if (side != null && (team == null || side == team)) {
                    bastions.add(new TacticalSnapshot.BastionPoint(
                        r.id(), side, "RALLY", r.x(), r.y(), r.z(),
                        0, 0, true, 0, 0, r.squadId()));
                }
            }

            List<TacticalSnapshot.SupplyStationPoint> stations = new ArrayList<>();
            for (TacticalMapStateSnapshot.VehicleSupplyStationSnapshot s : raw.vehicleSupplyStations()) {
                TeamSide side = TeamSide.parseNullable(s.team());
                if (side != null && (team == null || side == team)) {
                    stations.add(new TacticalSnapshot.SupplyStationPoint(
                        s.id(), side, s.x(), s.y(), s.z(), 12));
                }
            }

            List<TacticalSnapshot.FixedWeaponPoint> weapons = new ArrayList<>();
            for (TacticalMapStateSnapshot.FixedWeaponSnapshot w : raw.fixedWeapons()) {
                TeamSide side = TeamSide.parseNullable(w.team());
                if (side != null && (team == null || side == team)) {
                    weapons.add(new TacticalSnapshot.FixedWeaponPoint(
                        UUID.nameUUIDFromBytes(w.id().getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                        side, w.fortId(), w.weaponTypeId(), w.mapIcon(), w.x(), w.y(), w.z()));
                }
            }

            return new TacticalSnapshot(raw.battlefieldSession(), raw.revision(), bases, bastions, stations, weapons, List.of());
        }

        @Override
        public long currentRevision() {
            return EspetroAPI.getTacticalMapStateSnapshot().revision();
        }
    }
}
