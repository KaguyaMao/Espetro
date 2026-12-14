package org.espetro.client;

import org.espetro.network.*;
import org.espetro.team.GamePhase;

/**
 * 客户端数据包处理器
 * 所有客户端专属的GUI操作、Minecraft类引用均集中在此，
 * packet 类通过 Class.forName + 反射调用此处的静态方法，
 * 确保 packet 字节码不包含任何客户端类引用。
 */
public class ClientPacketHandlers {

    public static void handleHitboxPolicy(HitboxPolicyPacket packet) {
        org.espetro.client.vehicle.HitboxPolicyController.onPolicy(packet);
    }

    public static void handleResupplyCatalog(ResupplyCatalogPacket packet) {
        org.espetro.client.gui.ResupplyRadialController.onCatalog(packet);
    }

    public static void handleResupplyDelta(ResupplyEntryDeltaPacket packet) {
        org.espetro.client.gui.ResupplyRadialController.onDelta(packet);
    }

    /** 己方载具名单：用于准心“按 X 来互动”提示的归属判断。 */
    public static void handleFriendlyVehicles(FriendlyVehiclesPacket packet) {
        org.espetro.client.vehicle.ClientFriendlyVehicles.update(packet.getVehicles());
    }

    /** 本地玩家是否处于旁观（观战）模式：观战者在投票阶段只显示等待提示。 */
    private static boolean isLocalSpectator() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc != null && mc.gameMode != null
            && mc.gameMode.getPlayerMode() == net.minecraft.world.level.GameType.SPECTATOR;
    }

    // ==================== OpenFactionScreenPacket ====================

    public static void handleOpenFactionScreen() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null) {
            org.espetro.client.gui.ClientGameState.setPlayerTeam(null);
            org.espetro.client.gui.ClientGameState.setPlayerFactionId(null);
            if (!(mc.screen instanceof org.espetro.client.gui.TeamSelectionScreen)) {
                mc.setScreen(new org.espetro.client.gui.TeamSelectionScreen());
            }
        }
    }

    // ==================== WaitingStatusPacket ====================

    public static void handleWaitingStatus(String message, boolean isActionBar) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null) {
            net.minecraft.network.chat.Component component =
                net.minecraft.network.chat.Component.literal(message);
            if (isActionBar) {
                mc.player.displayClientMessage(component, true);
            } else {
                mc.player.sendSystemMessage(component);
            }
        }
    }

    // ==================== ClassSelectScreenPacket ====================

    public static void handleClassSelectScreen(ClassSelectScreenPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;

        org.espetro.client.gui.ClientGameState.setPlayerTeam(packet.getTeam());

        if (mc.screen instanceof org.espetro.client.gui.ClassSelectScreen screen
            && !screen.isFadeOutClosing()) {
            // 已在编制选择界面，刷新本方/对方倒计时和当前权限
            screen.updateFromPacket(packet);
        } else {
            org.espetro.client.aui.AuiScreen.openWithFade(
                new org.espetro.client.gui.ClassSelectScreen(
                    packet.getTeam(), packet.isCommander(), packet.getFactions(),
                    packet.getTimeRemaining(), packet.getOpponentTeamName(),
                    packet.getOpponentFaction(), packet.getOpponentTimeRemaining(),
                    packet.getSelectedFactionId()),
                mc.screen);
        }
    }

    // ==================== OpenClassSelectionPacket ====================

    public static void handleOpenClassSelection(OpenClassSelectionPacket packet) {
        org.espetro.client.gui.ClientGameState.setPlayerFactionId(packet.getFactionId());
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null) {
            mc.setScreen(new org.espetro.client.gui.ClassSelectionScreen(
                packet.getFactionId(),
                packet.getFactionName(),
                packet.getFactionDescription(),
                packet.getFactionIcon(),
                packet.getClasses()
            ));
        }
    }

    // ==================== CommanderVotePacket ====================

    public static void handleCommanderVote(CommanderVotePacket packet) {
        org.espetro.client.gui.ClientGameState.setPlayerTeam(packet.getTeam());
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.screen instanceof org.espetro.client.gui.CommanderVoteScreen screen
            && screen.isForTeam(packet.getTeam()) && !screen.isFadeOutClosing()) {
            screen.updatePhaseData(packet.getPlayers(), packet.getTimeRemaining(),
                packet.getOpponentTeamName(), packet.getOpponentFaction(),
                packet.getOpponentTimeRemaining());
        } else {
            org.espetro.client.gui.CommanderVoteScreen.open(
                packet.getTeam(), packet.getPlayers(), packet.getTimeRemaining(),
                packet.getOpponentTeamName(), packet.getOpponentFaction(),
                packet.getOpponentTimeRemaining());
        }
    }

    // ==================== VoteDataPacket ====================

    public static void handleVoteData(VoteDataPacket packet) {
        org.espetro.client.gui.CommanderVoteScreen.updateVoteData(
            packet.getVoteCounts(), packet.getTimeRemaining(), packet.getOpponentTimeRemaining());
    }

    // ==================== TeamAssignPacket / MapRevealPacket ====================

    public static void handleTeamAssign(org.espetro.network.TeamAssignPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        org.espetro.client.gui.ClientGameState.setPlayerTeam(packet.getTeam());
        org.espetro.client.aui.AuiScreen.openWithFade(
            new org.espetro.client.gui.TeamAssignIntroScreen(
                packet.getTeam(), packet.getDurationSeconds()),
            mc.screen);
    }

    public static void handleMapReveal(org.espetro.network.MapRevealPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        // 揭晓页已带显示名：顺手缓存，供战术面板标题使用（后续阶段同步会覆盖）。
        org.espetro.client.gui.ClientGameState.setCurrentMapDisplayName(packet.getMapDisplayName());
        org.espetro.client.aui.AuiScreen.openWithFade(
            new org.espetro.client.gui.MapRevealScreen(
                packet.getMapDisplayName(), packet.getMapFolder(), packet.getDurationSeconds()),
            mc.screen);
    }

    // ==================== FactionLockRevealPacket ====================

    public static void handleFactionLockReveal(org.espetro.network.FactionLockRevealPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        org.espetro.client.aui.AuiScreen.openWithFade(
            new org.espetro.client.gui.FactionLockRevealScreen(
                packet.getTeam(),
                packet.getFactionDisplayName(),
                packet.getFactionSelectionImage(),
                packet.getDurationSeconds()),
            mc.screen);
    }

    // ==================== FactionRevealPacket ====================

    public static void handleFactionReveal(FactionRevealPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null) {
            if (!(mc.screen instanceof org.espetro.client.gui.FactionRevealScreen screen)
                || !screen.matches(packet.getAttackFactionName(), packet.getDefendFactionName())) {
                org.espetro.client.aui.AuiScreen.openWithFade(
                    new org.espetro.client.gui.FactionRevealScreen(
                        packet.getAttackFactionName(),
                        packet.getDefendFactionName(),
                        packet.getAttackFactionImage(),
                        packet.getDefendFactionImage(),
                        packet.getDurationSeconds()),
                    mc.screen);
            }
        }
    }

    // ==================== TroopCountSyncPacket ====================

    public static void handleTroopCount(TroopCountSyncPacket packet) {
        org.espetro.client.gui.TroopCountOverlay.updateTroopCounts(
            packet.getAttackTroops(), packet.getDefendTroops());
    }

    // ==================== ClassCountSyncPacket ====================

    public static void handleClassCountSync(ClassCountSyncPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (packet.isError()) {
            String msg = packet.getErrorMessage();
            if (mc.screen instanceof org.espetro.client.gui.ClassSelectionScreen screen) {
                screen.showError(msg);
            }
            // 右侧 AuraTip（无模组时降级聊天）
            org.espetro.client.gui.EspetroTipNotifier.showRaw(msg);
            return;
        }

        if (mc.screen instanceof org.espetro.client.gui.ClassSelectionScreen screen) {
            screen.updateClassCounts(packet.getClassCounts(), packet.getVariantCounts());
        } else if (mc.screen instanceof org.espetro.client.gui.UnifiedDeployScreen screen) {
            screen.updateClassCounts(packet.getClassCounts(), packet.getVariantCounts(),
                packet.getSquadClassCounts());
        }
    }

    // ==================== GamePhaseSyncPacket ====================

    public static void handleGamePhase(String phaseName) {
        handleGamePhase(phaseName, "", "");
    }

    public static void handleGamePhase(String phaseName, String mapFolder) {
        handleGamePhase(phaseName, mapFolder, "");
    }

    public static void handleGamePhase(String phaseName, String mapFolder, String objectiveMode) {
        handleGamePhase(phaseName, mapFolder, objectiveMode, "");
    }

    public static void handleGamePhase(String phaseName, String mapFolder, String objectiveMode,
                                       String mapDisplayName) {
        org.espetro.client.gui.ClientGameState.setCurrentMapFolder(mapFolder);
        org.espetro.client.gui.ClientGameState.setCurrentMapDisplayName(mapDisplayName);
        org.espetro.client.gui.ClientGameState.setObjectiveMode(objectiveMode);
        try {
            GamePhase phase = GamePhase.valueOf(phaseName);
            org.espetro.client.gui.ClientGameState.setCurrentPhase(phase);
            if (phase.isLobbyLike() || phase == GamePhase.ROUND_END || phase == GamePhase.CLEANUP) {
                org.espetro.client.gui.ClientGovernanceState.clear();
                org.espetro.client.ClientEquipZones.clear();
                org.espetro.client.gui.ClientGameState.setBattleTimeRemaining(-1);
            }
            if (phase.isLobbyLike() || phase == GamePhase.CLEANUP) {
                org.espetro.client.audio.ClientFormationAudioManager.onRoundCleanup();
            }

            net.minecraft.client.Minecraft phaseMc = net.minecraft.client.Minecraft.getInstance();
            // 地图投票结束进入揭晓页：关闭投票屏（揭晓页由 MapRevealPacket 打开）。
            // 若投票屏已在淡出中（MapRevealPacket 已排队新屏），勿再追加关闭动作。
            if ((phase == GamePhase.MAP_REVEAL || phase == GamePhase.MAP_LOADING)
                && phaseMc.screen instanceof org.espetro.client.gui.MapVoteScreen screen) {
                if (!screen.isFadingOut()) {
                    org.espetro.client.aui.AuiScreen.closeWithFade(screen);
                }
            }
            // 揭晓/分配页结束后由对应数据包推进，这里兜底清理
            if (phase == GamePhase.MAP_LOADING
                && phaseMc.screen instanceof org.espetro.client.gui.MapRevealScreen) {
                phaseMc.setScreen(null);
            }
            if (phase.isLobbyLike()
                && phaseMc.screen instanceof org.espetro.client.gui.RoundEndScreen) {
                phaseMc.setScreen(null);
            }

            // 攻方开始进攻时前哨已销毁，关闭仍包含旧前哨按钮的布防面板。
            if (phase == GamePhase.BATTLE) {
                net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                if (mc.screen instanceof org.espetro.client.gui.UnifiedDeployScreen screen
                    && !screen.isWaitingForDeploySelection()) {
                    mc.setScreen(null);
                }
            }

            // 阶段变化时刷新已打开的部署界面的标题（阶段名 + 倒计时）
            {
                net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                if (mc.screen instanceof org.espetro.client.gui.UnifiedDeployScreen screen) {
                    screen.updateBattleTimer();
                }
            }
        } catch (IllegalArgumentException ignored) {
        }
    }

    // ==================== VehicleDeployScreenPacket ====================

    public static void handleVehicleDeployScreen(VehicleDeployScreenPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        if (mc.screen instanceof org.espetro.client.gui.VehicleDeployScreen screen) {
            screen.updateFromPacket(packet.getVehicles());
        } else if (packet.shouldOpenScreen()) {
            mc.setScreen(new org.espetro.client.gui.VehicleDeployScreen(packet.getVehicles()));
        }
    }

    // ==================== DeployPointSelectPacket ====================

    public static void handleDeployPointSelect(DeployPointSelectPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null) {
            mc.setScreen(new org.espetro.client.gui.DeployPointSelectScreen(
                packet.hasDeployPoint(), packet.getDeployPointPos(), packet.getBastions()));
        }
    }

    public static void handleDeployPointSync(DeployPointSyncPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.screen instanceof org.espetro.client.gui.UnifiedDeployScreen screen) {
            screen.updateBastions(packet.getDeployPoints());
        }
    }

    // ==================== UnifiedDeployScreenPacket ====================

    public static void handleUnifiedDeployScreen(UnifiedDeployScreenPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;

        // 装备完全解锁模式状态（包级字段；变化时下面刷新职业按钮）
        boolean freeUnlockChanged = org.espetro.client.gui.UnifiedDeployScreen
            .applyFreeUnlock(packet.isFreeUnlock());

        // 记录当前阵营/编制ID
        org.espetro.client.gui.ClientGameState.setPlayerFactionId(packet.getFactionId());
        org.espetro.client.gui.ClientGameState.setPlayerTeam(packet.getTeam());
        org.espetro.client.gui.InGameTipManager.triggerClient(
            org.espetro.tips.InGameTipIds.FIRST_JOIN_MATCH);
        if (org.espetro.client.gui.ClientGameState.getCurrentPhase() == GamePhase.BATTLE
            && packet.getDeployTimeRemaining() >= 0) {
            org.espetro.client.gui.ClientGameState.setBattleTimeRemaining(
                packet.getDeployTimeRemaining());
        }
        org.espetro.client.gui.ClientTacticalState.updateSquads(
            packet.getSquads(), packet.getMySquadId(),
            packet.getCommanderNames(), packet.getTeammateNameTagDistance());

        if (mc.screen instanceof org.espetro.client.gui.UnifiedDeployScreen screen) {
            // 已在统一界面中，只更新数据（避免 setScreen 整页重开）。
            // 顺序：可能触发 rebuild 的 bastions/squads 在前；classes 只刷按钮。
            screen.updateTimeRemaining(packet.getDeployTimeRemaining());
            screen.updateDeploymentState(
                packet.isWaitingForDeploySelection(),
                packet.getOutpostRedeployCooldownRemaining());
            screen.updateClassSwitchCooldown(packet.getClassSwitchCooldownRemaining());
            screen.updateBastions(packet.getBastions());
            screen.updateSquads(packet.getSquads(), packet.getMySquadId());
            screen.updateSquadCategories(packet.getSquadCategories());
            screen.updateClasses(packet.getClasses(), packet.getClassCounts(), packet.getVariantCounts());
            // 需求 3-3：载具快照 —— 面板内「载具」上拉菜单的数据源
            // （空列表时面板显示空态；updateVehicles 内部已做 null 判空，不会 NPE）
            screen.updateVehicles(packet.getVehicles());
            screen.updateSelectedClass(packet.getSelectedClassId(), packet.getSelectedVariantId());
            if (freeUnlockChanged) {
                screen.refreshForFreeUnlock();
            }
        } else if (packet.shouldOpenScreen()) {
            // J 菜单（统一部署面板，含职业/班组/载具/地图）：从下方滑入，关闭时滑出
            org.espetro.client.aui.AuiScreen.showWithSlideUp(
                new org.espetro.client.gui.UnifiedDeployScreen(packet));
        }
    }

    // ==================== SquadSyncPacket ====================

    public static void handleSquadSync(SquadSyncPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;

        org.espetro.client.gui.ClientTacticalState.updateSquads(
            packet.getSquads(), packet.getMySquadId(),
            packet.getCommanderNames(), packet.getTeammateNameTagDistance());

        if (mc.screen instanceof org.espetro.client.gui.UnifiedDeployScreen screen) {
            screen.updateSquads(packet.getSquads(), packet.getMySquadId());
            screen.updateSelectedClass(packet.getSelectedClassId(), packet.getSelectedVariantId());
        }
    }

    // ==================== GameStateResponsePacket ====================

    public static void handleGameStateResponse(org.espetro.network.GameStateResponsePacket packet) {
        // 更新客户端游戏状态
        org.espetro.client.gui.ClientGameState.setCurrentMapFolder(packet.getMapFolder());
        org.espetro.client.gui.ClientGameState.setCurrentMapDisplayName(packet.getMapDisplayName());
        org.espetro.client.gui.ClientGameState.setObjectiveMode(packet.getObjectiveMode());
        try {
            org.espetro.client.gui.ClientGameState.setCurrentPhase(
                GamePhase.valueOf(packet.getPhaseName()));
        } catch (IllegalArgumentException ignored) {
        }

        String playerTeam = packet.getPlayerTeam();
        org.espetro.client.gui.ClientGameState.setPlayerTeam(
            playerTeam != null && !playerTeam.isEmpty() ? playerTeam : null);

        String playerFaction = packet.getPlayerFaction();
        org.espetro.client.gui.ClientGameState.setPlayerFactionId(
            playerFaction != null && !playerFaction.isEmpty() ? playerFaction : null);

        // 根据阶段自动打开对应界面
        String phaseName = packet.getPhaseName();
        String activeTeam = packet.getActiveTeam();
        String myTeam = org.espetro.client.gui.ClientGameState.getPlayerTeam();

        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;

        // 主城弹窗已整体移除：LOBBY / WAITING_FOR_PLAYERS 阶段不再自动打开任何界面。
        if ("MAP_VOTE".equals(phaseName)) {
            if (!(mc.screen instanceof org.espetro.client.gui.MapVoteScreen)) {
                mc.setScreen(new org.espetro.client.gui.MapVoteScreen());
            }
            return;
        }
        if ("TEAM_SELECT".equals(phaseName)) {
            if (!(mc.screen instanceof org.espetro.client.gui.TeamSelectionScreen)) {
                mc.setScreen(new org.espetro.client.gui.TeamSelectionScreen());
            }
            return;
        }

        // 如果是投票阶段且是当前投票方，打开投票界面
        if (("DEFEND_COMMANDER_VOTE".equals(phaseName) && "DEFEND".equals(myTeam)) ||
            ("ATTACK_COMMANDER_VOTE".equals(phaseName) && "ATTACK".equals(myTeam))) {
            // 投票界面由服务端主动发送 CommanderVotePacket 打开
            return;
        }

        // 如果是编制选择阶段且是当前选择方且是指挥官，打开编制界面
        if (("DEFEND_FACTION_SELECT".equals(phaseName) && "DEFEND".equals(myTeam)) ||
            ("ATTACK_FACTION_SELECT".equals(phaseName) && "ATTACK".equals(myTeam))) {
            // 编制界面由服务端主动发送 ClassSelectScreenPacket 打开
            return;
        }

        // K键请求的响应：如果在允许打开阵营选择的阶段且未选择队伍，打开阵营选择
        if (org.espetro.client.gui.ClientGameState.canOpenTeamSelection()) {
            if (myTeam == null || myTeam.isEmpty()) {
                if (!(mc.screen instanceof org.espetro.client.gui.TeamSelectionScreen)) {
                    mc.setScreen(new org.espetro.client.gui.TeamSelectionScreen());
                }
            }
        }
    }

    // ==================== CommanderSkillSyncPacket ====================

    public static void handleCommanderSkillSync(org.espetro.network.CommanderSkillSyncPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;

        // 更新 MUtil 轮盘技能缓存。
        org.espetro.client.gui.TacticalRadialController.updateSkills(
            packet.isCommander(), packet.getCooldowns(), packet.getSkills());

        // 如果 CommanderSkillScreen 恰好已打开，同步更新数据
        if (mc.screen instanceof org.espetro.client.gui.CommanderSkillScreen screen) {
            screen.updateData(packet.isCommander(), packet.getCooldowns(), packet.getSkills());
        }
    }

    // ==================== Multi-dimension flow ====================

    /**
     * 关闭当前打开的对局内模组界面（被设为观察者/移出对局时由服务端调用）。
     * 服务端已清空队伍/小队/职业记录；客户端同步置空己方队伍/编制并关闭残留的
     * 部署、投票、选职等界面，避免其残留到后续阶段。组队面板(PartyScreen)不属于对局界面，保留。
     */
    public static void handleCloseModScreens() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        org.espetro.client.gui.ClientGameState.setPlayerTeam(null);
        org.espetro.client.gui.ClientGameState.setPlayerFactionId(null);
        net.minecraft.client.gui.screens.Screen screen = mc.screen;
        if (screen == null) return;
        boolean modRoundScreen =
            screen instanceof org.espetro.client.gui.UnifiedDeployScreen
            || screen instanceof org.espetro.client.gui.ClassSelectionScreen
            || screen instanceof org.espetro.client.gui.ClassSelectScreen
            || screen instanceof org.espetro.client.gui.CommanderVoteScreen
            || screen instanceof org.espetro.client.gui.CommanderSkillScreen
            || screen instanceof org.espetro.client.gui.MapVoteScreen
            || screen instanceof org.espetro.client.gui.MapRevealScreen
            || screen instanceof org.espetro.client.gui.FactionRevealScreen
            || screen instanceof org.espetro.client.gui.FactionSelectionScreen
            || screen instanceof org.espetro.client.gui.TeamSelectionScreen
            || screen instanceof org.espetro.client.gui.TeamAssignIntroScreen
            || screen instanceof org.espetro.client.gui.VehicleDeployScreen
            || screen instanceof org.espetro.client.gui.DeployPointSelectScreen
            || screen instanceof org.espetro.client.gui.MatchScoreboardScreen
            || screen instanceof org.espetro.client.gui.RoundEndScreen;
        if (!modRoundScreen) return;
        // AuiScreen 淡出关闭（黑幕过渡），普通屏直接关闭。
        org.espetro.client.aui.AuiScreen.closeWithFade(screen);
    }

    public static void handleOpenHubScreen(OpenHubScreenPacket packet) {
        // 主城窗口已彻底移除：即使服务端仍下发该包，客户端也不打开任何界面，
        // 只清理队伍/编制状态，避免残留。
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null) return;
        org.espetro.client.gui.ClientGameState.setPlayerTeam(null);
        org.espetro.client.gui.ClientGameState.setPlayerFactionId(null);
    }

    public static void handleClassSelectTimer(ClassSelectTimerPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.screen instanceof org.espetro.client.gui.ClassSelectScreen screen) {
            screen.updateTimer(
                packet.getTimeRemaining(),
                packet.getOpponentTimeRemaining(),
                packet.getSelectedFactionId(),
                packet.isCommander());
        }
    }

    public static void handleEquipZoneSync(EquipZoneSyncPacket packet) {
        org.espetro.client.ClientEquipZones.setZones(packet.getZones());
    }

    public static void handleBattleTimer(BattleTimerPacket packet) {
        org.espetro.client.gui.ClientGameState.setBattleTimeRemaining(packet.getRemainingSeconds());
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.screen instanceof org.espetro.client.gui.UnifiedDeployScreen screen) {
            screen.updateBattleTimer();
        }
    }

    public static void handleMapVoteState(MapVoteStatePacket packet) {
        org.espetro.client.gui.MapVoteScreen.update(packet);
    }

    public static void handleOpenMapVoteScreen() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null && !(mc.screen instanceof org.espetro.client.gui.MapVoteScreen)) {
            org.espetro.client.aui.AuiScreen.openWithFade(
                new org.espetro.client.gui.MapVoteScreen(), mc.screen);
        }
    }

    public static void handleTeamSelectState(TeamSelectStatePacket packet) {
        org.espetro.client.gui.TeamSelectionScreen.updateTeamState(packet);
    }

    public static void handleMatchStats(MatchStatsSyncPacket packet) {
        org.espetro.client.gui.MatchScoreboardScreen.updateStats(packet);
    }

    public static void handleGovernanceState(GovernanceStatePacket packet) {
        org.espetro.client.gui.ClientGovernanceState.update(packet);
        org.espetro.client.gui.MatchScoreboardScreen.updateGovernance(packet);
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.screen instanceof org.espetro.client.gui.UnifiedDeployScreen screen) {
            screen.updateGovernance(packet);
        } else if (mc.screen instanceof org.espetro.client.gui.MatchScoreboardScreen scoreboard
            && scoreboard.getParent() instanceof org.espetro.client.gui.UnifiedDeployScreen parent) {
            // Keep parent deploy panel in sync while scoreboard is open.
            parent.updateGovernance(packet);
        }
    }

    public static void handleRoundEnd(RoundEndPacket packet) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null) {
            mc.setScreen(new org.espetro.client.gui.RoundEndScreen(
                packet.winner, packet.displaySeconds,
                packet.winnerShowName, packet.loserShowName,
                packet.attackTickets, packet.defendTickets,
                packet.resultLevel, packet.attackerTimeout, packet.report));
        }
    }

    public static void handleAudioCue(AudioCuePacket packet) {
        org.espetro.client.audio.ClientFormationAudioManager.handle(packet);
    }

    // ==================== TutorialSyncPacket ====================

    public static void handleTutorialSync(byte action, String stepId, int index, int total, boolean allowSkip) {
        if (action == org.espetro.network.TutorialSyncPacket.ACTION_CLEAR) {
            org.espetro.client.gui.TutorialOverlay.clear();
            return;
        }
        org.espetro.client.gui.TutorialOverlay.show(stepId, index, total, allowSkip);
    }

    // ==================== PartyListPacket ====================

    public static void handlePartyList(PartyListPacket packet) {
        org.espetro.client.gui.PartyScreen.update(packet);
    }

    // ==================== VehicleSupplySyncPacket ====================

    public static void handleVehicleSupplySync(VehicleSupplySyncPacket packet) {
        org.espetro.client.gui.VehicleWheelController.updateSupply(packet);
    }

    public static void handleMountProgress(MountProgressPacket packet) {
        org.espetro.client.vehicle.VehicleInteractionKind kind =
            org.espetro.client.vehicle.VehicleInteractionState.kind();
        if (!packet.active()) {
            if (packet.progress() >= 0.999f) {
                org.espetro.client.vehicle.VehicleInteractionState.setMount(1f);
            } else if (kind == org.espetro.client.vehicle.VehicleInteractionKind.MOUNT) {
                org.espetro.client.vehicle.VehicleInteractionState.clear();
            }
            return;
        }
        float local = org.espetro.client.vehicle.VehicleInteractionState.progress();
        float merged = local < 0f ? packet.progress() : Math.max(local, packet.progress());
        org.espetro.client.vehicle.VehicleInteractionState.setMount(merged);
    }

    // ==================== FobSupplySyncPacket ====================

    public static void handleFobSupplySync(FobSupplySyncPacket packet) {
        org.espetro.client.gui.FobSupplyHud.update(packet);
    }

    public static void handleOutpostSupplySync(OutpostSupplySyncPacket packet) {
        org.espetro.client.gui.OutpostSupplyHud.update(packet);
    }

    /** 固定武器兑换轮盘：服务端下发数据后打开轮盘。 */
    public static void handleFixedWeaponWheel(FixedWeaponWheelPacket packet) {
        org.espetro.client.gui.FixedWeaponWheelController.update(packet);
    }

    public static void handleFortificationCatalog(FortificationCatalogPacket packet) {
        org.espetro.client.gui.TacticalRadialController
            .updateFortifications(packet.entries(),packet.radioAvailable(),packet.radioLimit());
    }

    public static void handleFortificationPreview(FortificationPreviewPacket packet) {
        org.espetro.client.FortificationPlacementController.begin(packet);
    }

    public static void handleFortificationWand(
            org.espetro.network.FortificationWandPacket packet) {
        org.espetro.client.FortificationWandOverlay.update(packet);
    }

    public static void handleFortificationProgress(FortificationProgressPacket packet) {
        org.espetro.client.FortificationPlacementController.clear();
        org.espetro.client.gui.FortificationProgressHud.update(packet);
    }
}
