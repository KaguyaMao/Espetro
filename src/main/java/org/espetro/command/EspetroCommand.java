package org.espetro.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.espetro.Espetro;
import org.espetro.bastion.BastionManager;
import org.espetro.team.ClassEquipment;
import org.espetro.team.ClassCountManager;
import org.espetro.team.FactionDataLoader;
import org.espetro.team.FactionDataProvider;
import org.espetro.team.GameStateManager;
import org.espetro.team.TeamDisplayNames;
import org.espetro.team.TeamManager;
import org.espetro.team.SpawnPointConfig;
import org.espetro.team.TroopCountManager;

import static org.espetro.Espetro.MOD_ID;

/**
 * Espetro指令
 */
public class EspetroCommand {

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        // 工事可视化编辑器（/espetro fort ...，仅管理员）。Brigadier 会自动合并到下面的子树。
        FortCommand.register(dispatcher);
        // 地图编辑维度内的点位/出生点/载具点编辑（/espetro edit point|spawn|veh|capture ...，仅管理员）
        MapEditCommands.register(dispatcher);
        // 管理员载具指令（/espetro vehinfinite、/espetro vehforce，仅管理员；服务端功能）
        VehicleAdminCommands.register(dispatcher);
        dispatcher.register(Commands.literal("espetro")
            .requires(source -> source.hasPermission(2)) // 需要管理员权限
            .then(Commands.literal("edit")
                .then(Commands.argument("map", StringArgumentType.word())
                    .suggests((ctx, builder) -> {
                        for (org.espetro.mapconfig.ActiveMapConfig candidate
                                : org.espetro.mapconfig.ExternalConfigBootstrap.getUsableMaps()) {
                            builder.suggest(candidate.mapFolder, Component.literal(candidate.displayName));
                        }
                        return builder.buildFuture();
                    })
                    .executes(ctx -> org.espetro.dimension.MapEditManager.getInstance()
                        .create(ctx.getSource(), StringArgumentType.getString(ctx, "map"))))
                .then(Commands.literal("in")
                    .executes(ctx -> org.espetro.dimension.MapEditManager.getInstance()
                        .enter(ctx.getSource()))))
            // 与上面的 /espetro edit <map> 等价，但用 greedyString 接收参数，允许中文地图名。
            // Brigadier 的 word() 只认 [0-9A-Za-z_-.+]，中文名（如「萧风谷」「越南」）会解析失败，
            // 所以单独留一个可用中文的入口：/espetro editmap 萧风谷
            .then(Commands.literal("editmap")
                .then(Commands.argument("map", StringArgumentType.greedyString())
                    .suggests((ctx, builder) -> {
                        for (org.espetro.mapconfig.ActiveMapConfig candidate
                                : org.espetro.mapconfig.ExternalConfigBootstrap.getUsableMaps()) {
                            builder.suggest(candidate.mapFolder, Component.literal(candidate.displayName));
                        }
                        return builder.buildFuture();
                    })
                    .executes(ctx -> org.espetro.dimension.MapEditManager.getInstance()
                        .create(ctx.getSource(), StringArgumentType.getString(ctx, "map")))))
            .then(Commands.literal("editsave")
                .executes(ctx -> org.espetro.dimension.MapEditManager.getInstance()
                    .save(ctx.getSource())))
            .then(Commands.literal("editabandon")
                .executes(ctx -> org.espetro.dimension.MapEditManager.getInstance()
                    .abandon(ctx.getSource())))
            .then(Commands.literal("freeunlock")
                .executes(ctx -> {
                    ctx.getSource().sendSystemMessage(Component.literal(
                        org.espetro.team.FreeUnlockManager.statusText()));
                    ctx.getSource().sendSystemMessage(Component.literal(
                        "§7用法：/espetro freeunlock <on|off|status>（仅本局有效，对局结束自动关闭）"));
                    return 1;
                })
                .then(Commands.literal("on").executes(ctx -> {
                    boolean changed = org.espetro.team.FreeUnlockManager.setEnabled(true,
                        ctx.getSource().getTextName());
                    ctx.getSource().sendSystemMessage(Component.literal(changed
                        ? "§a装备完全解锁模式已开启（本局有效）"
                        : "§7装备完全解锁模式本来就是开启状态"));
                    return 1;
                }))
                .then(Commands.literal("off").executes(ctx -> {
                    boolean changed = org.espetro.team.FreeUnlockManager.setEnabled(false,
                        ctx.getSource().getTextName());
                    ctx.getSource().sendSystemMessage(Component.literal(changed
                        ? "§e装备完全解锁模式已关闭"
                        : "§7装备完全解锁模式本来就是关闭状态"));
                    return 1;
                }))
                .then(Commands.literal("status").executes(ctx -> {
                    ctx.getSource().sendSystemMessage(Component.literal(
                        org.espetro.team.FreeUnlockManager.statusText()));
                    return 1;
                }))
            )
            .then(Commands.literal("reload")
                .executes(ctx -> {
                    Espetro.reloadAllConfigs();
                    ctx.getSource().sendSystemMessage(Component.literal(
                        "§e[Espetro] 外部地图/编制/EsConfig 不支持热重载；修改将在重启后生效。"));
                    return 1;
                })
            )
            .then(Commands.literal("prestart")
                .executes(ctx -> {
                    boolean started = GameStateManager.getInstance().prestart(ctx.getSource().getServer());
                    ctx.getSource().sendSystemMessage(Component.literal(started
                        ? "§a[Espetro] 已开始地图投票。"
                        : "§c[Espetro] 无法开始：必须处于主城、至少一人在线且存在有效地图/编制。"));
                    return started ? 1 : 0;
                })
            )
            .then(Commands.literal("situationset")
                .then(Commands.argument("map", StringArgumentType.string())
                    .suggests((ctx, builder) -> {
                        for (org.espetro.mapconfig.ActiveMapConfig candidate
                                : org.espetro.mapconfig.ExternalConfigBootstrap.getUsableMaps()) {
                            builder.suggest(
                                org.espetro.mapconfig.SituationPresetResolver.formatBrigadierString(candidate.mapFolder),
                                Component.literal(candidate.displayName));
                        }
                        return builder.buildFuture();
                    })
                    .then(Commands.argument("sequence", StringArgumentType.string())
                        .suggests((ctx, builder) -> {
                            try {
                                String mapArg = StringArgumentType.getString(ctx, "map");
                                var map = GameStateManager.findUsableMap(
                                    org.espetro.mapconfig.ExternalConfigBootstrap.getUsableMaps(), mapArg);
                                if (map != null) {
                                    for (var suggestion : org.espetro.mapconfig.SituationPresetResolver.suggestSequences(map)) {
                                        builder.suggest(suggestion.token(), Component.literal(suggestion.tooltip()));
                                    }
                                }
                            } catch (IllegalArgumentException ignored) {
                            }
                            return builder.buildFuture();
                        })
                        .then(Commands.argument("teamA_faction", StringArgumentType.string())
                            .suggests((ctx, builder) -> {
                                FactionDataLoader loader = FactionDataProvider.getOrCreateLoader();
                                for (FactionDataLoader.FactionData faction : loader.getAllFactions()) {
                                    if (faction != null && faction.id != null) {
                                        builder.suggest(
                                            org.espetro.mapconfig.SituationPresetResolver.formatBrigadierString(faction.id),
                                            Component.literal(faction.name != null ? faction.name : faction.id));
                                    }
                                }
                                return builder.buildFuture();
                            })
                            .then(Commands.argument("teamB_faction", StringArgumentType.string())
                                .suggests((ctx, builder) -> {
                                    FactionDataLoader loader = FactionDataProvider.getOrCreateLoader();
                                    for (FactionDataLoader.FactionData faction : loader.getAllFactions()) {
                                        if (faction != null && faction.id != null) {
                                            builder.suggest(
                                                org.espetro.mapconfig.SituationPresetResolver.formatBrigadierString(faction.id),
                                                Component.literal(faction.name != null ? faction.name : faction.id));
                                        }
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> {
                                    String mapArg = StringArgumentType.getString(ctx, "map");
                                    String sequenceArg = StringArgumentType.getString(ctx, "sequence");
                                    String teamAFaction = StringArgumentType.getString(ctx, "teamA_faction");
                                    String teamBFaction = StringArgumentType.getString(ctx, "teamB_faction");
                                    var result = GameStateManager.getInstance().situationSet(
                                        ctx.getSource().getServer(),
                                        mapArg, sequenceArg, teamAFaction, teamBFaction);
                                    ctx.getSource().sendSystemMessage(Component.literal(
                                        (result.success() ? "§a[Espetro] " : "§c[Espetro] ") + result.message()));
                                    return result.success() ? 1 : 0;
                                })
                            )
                        )
                    )
                )
            )
            .then(Commands.literal("stop")
                .executes(ctx -> {
                    CommandSourceStack source = ctx.getSource();
                    boolean stopping = GameStateManager.getInstance().forceStopGame(
                        source.getServer(),
                        result -> source.sendSystemMessage(Component.literal(result.success()
                            ? "§a[Espetro] 强制结束完成：玩家已回到主城，战场存档副本已删除。"
                            : "§c[Espetro] 玩家已回到主城，但战场存档副本删除失败："
                                + result.error())));
                    source.sendSystemMessage(Component.literal(stopping
                        ? "§e[Espetro] 正在强制结束游戏并将所有玩家送回主城……"
                        : "§c[Espetro] 已有一个强制结束流程正在执行。"));
                    return stopping ? 1 : 0;
                })
            )
            .then(Commands.literal("end")
                .then(Commands.argument("winner", StringArgumentType.word())
                    .executes(ctx -> {
                        String winner = StringArgumentType.getString(ctx, "winner");
                        boolean ended = GameStateManager.getInstance().endRound(winner);
                        ctx.getSource().sendSystemMessage(Component.literal(ended
                            ? "§a[Espetro] 已结束本回合。"
                            : "§c[Espetro] 仅战斗阶段可结束，winner 必须是 attack/defend/draw。"));
                        return ended ? 1 : 0;
                    })))
            .then(Commands.literal("maps")
                .executes(ctx -> {
                    var maps = org.espetro.mapconfig.ExternalConfigBootstrap.getAllMaps();
                    ctx.getSource().sendSystemMessage(Component.literal("§6========== 地图注册状态 =========="));
                    for (var map : maps) {
                        boolean formationsPlayable = map.usable
                            && FactionDataProvider.getOrCreateLoader().isMapPlayable(map);
                        String status = formationsPlayable ? "§a可用" : "§c拒绝";
                        String reason;
                        if (!map.rejectionReasons.isEmpty()) {
                            reason = " §7- " + String.join("; ", map.rejectionReasons);
                        } else if (!formationsPlayable) {
                            reason = " §7- 至少需要两个 faction_id 不同且与 VehSpawn 兼容的编制";
                        } else {
                            reason = "";
                        }
                        ctx.getSource().sendSystemMessage(Component.literal(
                            status + " §f" + map.displayName + " §7[" + map.dimensionId + "]" + reason));
                    }
                    for (String error : org.espetro.mapconfig.ExternalConfigBootstrap.getBootstrapErrors()) {
                        ctx.getSource().sendSystemMessage(Component.literal("§c" + error));
                    }
                    return maps.size();
                }))
            .then(org.espetro.naval.NavalCommand.node())
            .then(Commands.literal("mapfolders")
                .executes(ctx -> {
                    java.nio.file.Path root = mapFoldersRoot();
                    java.util.List<org.espetro.mapconfig.WorldFolderTools.Entry> entries;
                    try {
                        entries = org.espetro.mapconfig.WorldFolderTools.list(root);
                    } catch (java.io.IOException ex) {
                        ctx.getSource().sendSystemMessage(Component.literal("§c[Espetro] 读取 EsWorld 失败：" + ex.getMessage()));
                        return 0;
                    }
                    ctx.getSource().sendSystemMessage(Component.literal("§6========== EsWorld 目录 =========="));
                    for (var entry : entries) {
                        ctx.getSource().sendSystemMessage(Component.literal("§7[" + entry.index() + "] §f"
                            + entry.display() + (entry.nameValid() ? "" : " §c（名称损坏，需改名）")));
                    }
                    ctx.getSource().sendSystemMessage(Component.literal(
                        "§7改名：/espetro mapfolders rename <序号> <新名称>（新名称仅限字母/数字/下划线/短横线）"));
                    return entries.size();
                })
                .then(Commands.literal("rename")
                    .then(Commands.argument("index", IntegerArgumentType.integer(0))
                        .then(Commands.argument("name", StringArgumentType.word())
                            .executes(ctx -> {
                                int index = IntegerArgumentType.getInteger(ctx, "index");
                                String name = StringArgumentType.getString(ctx, "name");
                                try {
                                    java.nio.file.Path target = org.espetro.mapconfig.WorldFolderTools
                                        .rename(mapFoldersRoot(), index, name);
                                    ctx.getSource().sendSystemMessage(Component.literal(
                                        "§a[Espetro] 已改名 -> " + target.getFileName()
                                            + " §7（如需注册为可用地图，请把它加入 EsDimensions.json 后重启）"));
                                    return 1;
                                } catch (Exception ex) {
                                    ctx.getSource().sendSystemMessage(Component.literal(
                                        "§c[Espetro] 改名失败：" + ex.getMessage()));
                                    return 0;
                                }
                            })))))
            .then(Commands.literal("reset")
                .executes(ctx -> {
                    var server = ctx.getSource().getServer();

                    // 重置职业人数
                    ClassCountManager.getInstance().resetAll();

                    // 清空所有在线玩家的装备
                    for (var player : server.getPlayerList().getPlayers()) {
                        ClassEquipment.clearEquipment(player);
                    }

                    // 重置游戏状态
                    GameStateManager.getInstance().resetGame();
                    BastionManager.getInstance().reset();
                    org.espetro.team.TeamPackManager.getInstance().reset();

                    ctx.getSource().sendSystemMessage(Component.literal("§6[Espetro] 已重置所有玩家状态和职业人数"));
                    return 1;
                })
            )
            .then(Commands.literal("start")
                .executes(ctx -> {
                    boolean started = GameStateManager.getInstance().prestart(ctx.getSource().getServer());
                    ctx.getSource().sendSystemMessage(Component.literal(started
                        ? "§a[Espetro] /start 兼容别名已开始地图投票。"
                        : "§c[Espetro] 当前无法开始。"));
                    return started ? 1 : 0;
                })
            )
            .then(Commands.literal("status")
                .executes(ctx -> {
                    var server = ctx.getSource().getServer();
                    var gameState = GameStateManager.getInstance();

                    ctx.getSource().sendSystemMessage(Component.literal("§6========== 对局状态 =========="));
                    ctx.getSource().sendSystemMessage(Component.literal("§e阶段: §f" + gameState.getCurrentPhase().name()
                        + " §7(" + gameState.getCurrentPhase().getDisplayName() + ")"));
                    ctx.getSource().sendSystemMessage(Component.literal("§e在线玩家: §f" + server.getPlayerCount() + " 人"));
                    ctx.getSource().sendSystemMessage(Component.literal(
                        "§e已选边: §f" + gameState.getTeamSelectedCount() + " 人"));
                    var startup = org.espetro.dimension.BattlefieldWorldManager.getInstance()
                        .getStartupPreparation();
                    ctx.getSource().sendSystemMessage(Component.literal(
                        "§e战场启动门禁: §f" + startup.status() + " §7prepared="
                            + startup.preparedCount()
                            + (startup.error() == null ? "" : " §c" + startup.error())));
                    org.espetro.mapconfig.BattlefieldContext.get().ifPresent(map ->
                        ctx.getSource().sendSystemMessage(Component.literal(
                            "§e战场: §f" + map.displayName + " §7[" + map.dimensionId + "]")));
                    ctx.getSource().sendSystemMessage(Component.literal("§6================================"));
                    return 1;
                })
            )
            .then(Commands.literal("teams")
                .executes(ctx -> {
                    var server = ctx.getSource().getServer();
                    int attackCount = TeamManager.getTeamSize(server, TeamManager.ATTACK_TEAM_ID);
                    int defendCount = TeamManager.getTeamSize(server, TeamManager.DEFEND_TEAM_ID);
                    ctx.getSource().sendSystemMessage(Component.literal("§6========== 队伍信息 =========="));
                    ctx.getSource().sendSystemMessage(Component.literal("§c进攻方: §f" + attackCount + " 人"));
                    ctx.getSource().sendSystemMessage(Component.literal("§9防守方: §f" + defendCount + " 人"));
                    ctx.getSource().sendSystemMessage(Component.literal("§6=============================="));
                    return 1;
                })
            )
            .then(Commands.literal("factions")
                .executes(ctx -> {
                    FactionDataLoader loader = FactionDataProvider.getOrCreateLoader();
                    ctx.getSource().sendSystemMessage(Component.literal("§6========== 可用阵营 =========="));
                    for (FactionDataLoader.FactionData faction : loader.getAllFactions()) {
                        ctx.getSource().sendSystemMessage(Component.literal(faction.icon + " §e" + faction.name + " §7- " + faction.description));
                    }
                    ctx.getSource().sendSystemMessage(Component.literal("§6================================"));
                    return 1;
                })
            )
            .then(Commands.literal("spawnpoint")
                .executes(ctx -> {
                    var gameState = GameStateManager.getInstance();
                    var spawnPoints = gameState.getAllSpawnPoints();
                    ctx.getSource().sendSystemMessage(Component.literal("§6========== 复活点配置 =========="));
                    for (var entry : spawnPoints.entrySet()) {
                        SpawnPointConfig.SpawnPoint sp = entry.getValue();
                        ctx.getSource().sendSystemMessage(Component.literal("§e" + entry.getKey() + ": §7x=" + sp.x + " y=" + sp.y + " z=" + sp.z + " yaw=" + sp.yaw));
                    }
                    ctx.getSource().sendSystemMessage(Component.literal("§6================================"));
                    return 1;
                })
                .then(Commands.literal("set")
                    .then(Commands.argument("team", StringArgumentType.string())
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                            .then(Commands.argument("y", IntegerArgumentType.integer())
                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                    .executes(ctx -> {
                                        String team = StringArgumentType.getString(ctx, "team").toUpperCase();
                                        if (!team.equals("ATTACK") && !team.equals("DEFEND")) {
                                            ctx.getSource().sendSystemMessage(Component.literal("§c队伍必须是 ATTACK 或 DEFEND"));
                                            return 0;
                                        }
                                        int x = IntegerArgumentType.getInteger(ctx, "x");
                                        int y = IntegerArgumentType.getInteger(ctx, "y");
                                        int z = IntegerArgumentType.getInteger(ctx, "z");
                                        float yaw = team.equals("ATTACK") ? 0f : 180f;
                                        
                                        GameStateManager.getInstance().setTeamSpawnPoint(team, x, y, z, yaw);
                                        ctx.getSource().sendSystemMessage(Component.literal("§a已设置 " + team + " 复活点: (" + x + ", " + y + ", " + z + ")"));
                                        return 1;
                                    })
                                    .then(Commands.argument("yaw", FloatArgumentType.floatArg())
                                        .executes(ctx -> {
                                            String team = StringArgumentType.getString(ctx, "team").toUpperCase();
                                            if (!team.equals("ATTACK") && !team.equals("DEFEND")) {
                                                ctx.getSource().sendSystemMessage(Component.literal("§c队伍必须是 ATTACK 或 DEFEND"));
                                                return 0;
                                            }
                                            int x = IntegerArgumentType.getInteger(ctx, "x");
                                            int y = IntegerArgumentType.getInteger(ctx, "y");
                                            int z = IntegerArgumentType.getInteger(ctx, "z");
                                            float yaw = FloatArgumentType.getFloat(ctx, "yaw");
                                            
                                            GameStateManager.getInstance().setTeamSpawnPoint(team, x, y, z, yaw);
                                            ctx.getSource().sendSystemMessage(Component.literal("§a已设置 " + team + " 复活点: (" + x + ", " + y + ", " + z + ") yaw=" + yaw));
                                            return 1;
                                        })
                                    )
                                )
                            )
                        )
                    )
                )
                .then(Commands.literal("here")
                    .then(Commands.argument("team", StringArgumentType.string())
                        .executes(ctx -> {
                            String team = StringArgumentType.getString(ctx, "team").toUpperCase();
                            if (!team.equals("ATTACK") && !team.equals("DEFEND")) {
                                ctx.getSource().sendSystemMessage(Component.literal("§c队伍必须是 ATTACK 或 DEFEND"));
                                return 0;
                            }
                            
                            if (!(ctx.getSource().getEntity() instanceof ServerPlayer player)) {
                                ctx.getSource().sendSystemMessage(Component.literal("§c此命令需要在游戏中执行"));
                                return 0;
                            }
                            
                            int x = (int) player.getX();
                            int y = (int) player.getY();
                            int z = (int) player.getZ();
                            float yaw = player.getYRot();
                            float pitch = player.getXRot();
                            
                            GameStateManager.getInstance().setTeamSpawnPoint(team, x, y, z, yaw);
                            ctx.getSource().sendSystemMessage(Component.literal("§a已设置 " + team + " 复活点为当前位置: (" + x + ", " + y + ", " + z + ") yaw=" + yaw));
                            return 1;
                        })
                    )
                )
            )
            .then(Commands.literal("setclass")
                .then(Commands.argument("faction", StringArgumentType.string())
                    .then(Commands.argument("class", StringArgumentType.string())
                        .then(Commands.argument("player", StringArgumentType.string())
                    .suggests((ctx, builder) -> net.minecraft.commands.SharedSuggestionProvider
                        .suggest(ctx.getSource().getServer().getPlayerNames(), builder))
                            .executes(ctx -> {
                                String factionId = StringArgumentType.getString(ctx, "faction");
                                String classId = StringArgumentType.getString(ctx, "class");
                                String playerName = StringArgumentType.getString(ctx, "player");

                                FactionDataLoader loader = FactionDataProvider.getOrCreateLoader();
                                FactionDataLoader.ClassKitData kit = loader.getClassKit(classId);

                                if (kit == null) {
                                    ctx.getSource().sendSystemMessage(Component.literal("§c无效的职业: " + classId));
                                    // 显示可用职业
                                    ctx.getSource().sendSystemMessage(Component.literal("§7可用职业: " + String.join(", ", loader.getClassIdsForFaction(factionId))));
                                    return 0;
                                }
                                if (!factionId.equals(kit.factionId)) {
                                    ctx.getSource().sendSystemMessage(Component.literal("§c职业 " + classId
                                        + " 不属于编制 " + factionId));
                                    return 0;
                                }
                                if (kit.variants == null || kit.variants.size() != 1) {
                                    ctx.getSource().sendSystemMessage(Component.literal("§c职业 " + classId
                                        + " 有多个装备变体，请使用 /espetro setclass " + factionId + " "
                                        + classId + " variant <变体ID> " + playerName));
                                    return 0;
                                }

                                var server = ctx.getSource().getServer();
                                var player = server.getPlayerList().getPlayerByName(playerName);
                                if (player == null) {
                                    ctx.getSource().sendSystemMessage(Component.literal("§c玩家不在线: " + playerName));
                                    return 0;
                                }

                                ClassEquipment.equipPlayer(player, factionId, classId);
                                ctx.getSource().sendSystemMessage(Component.literal("§a已为 " + playerName + " 装备: " + kit.name));
                                return 1;
                            })
                        )
                        .then(Commands.literal("variant")
                            .then(Commands.argument("variant", StringArgumentType.string())
                                .then(Commands.argument("player", StringArgumentType.string())
                    .suggests((ctx, builder) -> net.minecraft.commands.SharedSuggestionProvider
                        .suggest(ctx.getSource().getServer().getPlayerNames(), builder))
                                    .executes(ctx -> {
                                        String factionId = StringArgumentType.getString(ctx, "faction");
                                        String classId = StringArgumentType.getString(ctx, "class");
                                        String variantId = StringArgumentType.getString(ctx, "variant");
                                        String playerName = StringArgumentType.getString(ctx, "player");
                                        FactionDataLoader loader = FactionDataProvider.getOrCreateLoader();
                                        FactionDataLoader.ClassKitData kit = loader.getClassKit(classId);
                                        FactionDataLoader.ClassVariantData variant =
                                            loader.getClassVariant(classId, variantId);
                                        if (kit == null || !factionId.equals(kit.factionId) || variant == null) {
                                            ctx.getSource().sendSystemMessage(Component.literal(
                                                "§c无效的职业装备变体: " + factionId + "/" + classId + "/" + variantId));
                                            return 0;
                                        }
                                        var player = ctx.getSource().getServer().getPlayerList()
                                            .getPlayerByName(playerName);
                                        if (player == null) {
                                            ctx.getSource().sendSystemMessage(Component.literal(
                                                "§c玩家不在线: " + playerName));
                                            return 0;
                                        }
                                        ClassEquipment.equipPlayer(player, factionId, classId, variantId);
                                        ctx.getSource().sendSystemMessage(Component.literal("§a已为 " + playerName
                                            + " 装备: " + kit.name + " / " + variant.name));
                                        return 1;
                                    })
                                )
                            )
                        )
                    )
                )
            )
            // 兵力管理命令
            .then(Commands.literal("troops")
                .executes(ctx -> {
                    // 显示当前兵力
                    int attack = TroopCountManager.getInstance().getAttackTroops();
                    int defend = TroopCountManager.getInstance().getDefendTroops();
                    ctx.getSource().sendSystemMessage(Component.literal("§6========== 当前兵力 =========="));
                    ctx.getSource().sendSystemMessage(Component.literal("§c■ 进攻方: §f" + attack));
                    ctx.getSource().sendSystemMessage(Component.literal("§9■ 防守方: §f" + defend));
                    ctx.getSource().sendSystemMessage(Component.literal("§6================================"));
                    return 1;
                })
                .then(Commands.literal("set")
                    .then(Commands.argument("team", StringArgumentType.string())
                        .then(Commands.argument("value", IntegerArgumentType.integer())
                            .executes(ctx -> {
                                String team = StringArgumentType.getString(ctx, "team").toUpperCase();
                                int value = IntegerArgumentType.getInteger(ctx, "value");
                                if (!team.equals("ATTACK") && !team.equals("DEFEND")) {
                                    ctx.getSource().sendSystemMessage(Component.literal("§c队伍必须是 ATTACK 或 DEFEND"));
                                    return 0;
                                }
                                if (value < 0) {
                                    ctx.getSource().sendSystemMessage(Component.literal("§c兵力值不能为负数"));
                                    return 0;
                                }
                                if ("ATTACK".equals(team)) {
                                    TroopCountManager.getInstance().setAttackTroops(value);
                                    Espetro.broadcastToAll("§6[管理] 攻方兵力已设置为: §c" + value);
                                } else {
                                    TroopCountManager.getInstance().setDefendTroops(value);
                                    Espetro.broadcastToAll("§6[管理] 守方兵力已设置为: §9" + value);
                                }
                                return 1;
                            })
                        )
                    )
                )
                .then(Commands.literal("add")
                    .then(Commands.argument("team", StringArgumentType.string())
                        .then(Commands.argument("value", IntegerArgumentType.integer())
                            .executes(ctx -> {
                                String team = StringArgumentType.getString(ctx, "team").toUpperCase();
                                int value = IntegerArgumentType.getInteger(ctx, "value");
                                if (!team.equals("ATTACK") && !team.equals("DEFEND")) {
                                    ctx.getSource().sendSystemMessage(Component.literal("§c队伍必须是 ATTACK 或 DEFEND"));
                                    return 0;
                                }
                                if ("ATTACK".equals(team)) {
                                    int current = TroopCountManager.getInstance().getAttackTroops();
                                    TroopCountManager.getInstance().setAttackTroops(current + value);
                                    Espetro.broadcastToTeam("ATTACK", "§6[管理] 攻方兵力增加了 " + value + " (当前: §c" + (current + value) + "§6)");
                                } else {
                                    int current = TroopCountManager.getInstance().getDefendTroops();
                                    TroopCountManager.getInstance().setDefendTroops(current + value);
                                    Espetro.broadcastToTeam("DEFEND", "§6[管理] 守方兵力增加了 " + value + " (当前: §9" + (current + value) + "§6)");
                                }
                                return 1;
                            })
                        )
                    )
                )
                .then(Commands.literal("reset")
                    .executes(ctx -> {
                        TroopCountManager.getInstance().initializeTroops();
                        ctx.getSource().sendSystemMessage(Component.literal("§a兵力已重置为初始值: 攻方280 | 守方1200"));
                        return 1;
                    })
                )
            )
            // 组队匹配管理
            .then(Commands.literal("party")
                .then(Commands.literal("maxsize")
                    .then(Commands.argument("size", IntegerArgumentType.integer(1, 100))
                        .executes(ctx -> {
                            int size = IntegerArgumentType.getInteger(ctx, "size");
                            org.espetro.team.PartyManager.setMaxPartySize(size);
                            ctx.getSource().sendSystemMessage(Component.literal(
                                "§a组队上限已设置为 " + size + " 人。"));
                            return 1;
                        })
                    )
                )
            )
            // 碰撞体积（F3+B）显示策略：/espetro hitbox on|off
            .then(Commands.literal("hitbox")
                .then(Commands.literal("on")
                    .executes(ctx -> {
                        org.espetro.network.HitboxPolicyController.setRenderHitBoxesOnServer(true);
                        ctx.getSource().sendSystemMessage(Component.literal(
                            "§a已允许玩家查看碰撞体积（F3+B）。"));
                        return 1;
                    })
                )
                .then(Commands.literal("off")
                    .executes(ctx -> {
                        org.espetro.network.HitboxPolicyController.setRenderHitBoxesOnServer(false);
                        ctx.getSource().sendSystemMessage(Component.literal(
                            "§e已禁止玩家查看碰撞体积（F3+B 强制关闭）。"));
                        return 1;
                    })
                )
                .executes(ctx -> {
                    boolean current = org.espetro.network.HitboxPolicyController.isRenderHitBoxesEnabled();
                    ctx.getSource().sendSystemMessage(Component.literal(
                        "§6[Espetro] 碰撞体积显示: " + (current ? "§a开启" : "§c关闭")
                            + "§7（使用 /espetro hitbox on|off 切换）"));
                    return 1;
                })
            )
            // 管理员跳边：/espetro changeteam <玩家名>
            .then(Commands.literal("changeteam")
                .then(Commands.argument("player", StringArgumentType.string())
                    .suggests((ctx, builder) -> net.minecraft.commands.SharedSuggestionProvider
                        .suggest(ctx.getSource().getServer().getPlayerNames(), builder))
                    .executes(ctx -> {
                        String playerName = StringArgumentType.getString(ctx, "player");
                        var target = ctx.getSource().getServer().getPlayerList()
                            .getPlayerByName(playerName);
                        if (target == null) {
                            ctx.getSource().sendSystemMessage(Component.literal(
                                "§c玩家不在线: " + playerName));
                            return 0;
                        }
                        String team = GameStateManager.getInstance().adminChangeTeam(target);
                        if (team == null) {
                            ctx.getSource().sendSystemMessage(Component.literal(
                                "§c跳边失败：玩家不存在或状态异常。"));
                            return 0;
                        }
                        ctx.getSource().sendSystemMessage(Component.literal(
                            "§a已将 " + playerName + " 跳边至 "
                                + TeamDisplayNames.coloredDisplayName(team)));
                        return 1;
                    })
                )
            )
            // 管理员观战：/espetro observer <玩家名>
            .then(Commands.literal("observer")
                .then(Commands.argument("player", StringArgumentType.string())
                    .suggests((ctx, builder) -> net.minecraft.commands.SharedSuggestionProvider
                        .suggest(ctx.getSource().getServer().getPlayerNames(), builder))
                    .executes(ctx -> {
                        String playerName = StringArgumentType.getString(ctx, "player");
                        var target = ctx.getSource().getServer().getPlayerList()
                            .getPlayerByName(playerName);
                        if (target == null) {
                            ctx.getSource().sendSystemMessage(Component.literal(
                                "§c玩家不在线: " + playerName));
                            return 0;
                        }
                        boolean ok = GameStateManager.getInstance().adminSetObserver(target);
                        if (!ok) {
                            ctx.getSource().sendSystemMessage(Component.literal(
                                "§c操作失败。"));
                            return 0;
                        }
                        ctx.getSource().sendSystemMessage(Component.literal(
                            "§a已将 " + playerName + " 切换为观察者（本局结束后自动恢复）。"));
                        return 1;
                    })
                )
            )
            // 局内小贴士管理：/espetro tips <reload|list|reset|test>
            .then(Commands.literal("tips")
                .then(Commands.literal("reload")
                    .executes(ctx -> {
                        boolean ok = org.espetro.tips.InGameTipService.loadOrReload(ctx.getSource().getServer());
                        ctx.getSource().sendSystemMessage(Component.literal(ok
                            ? "§a[Tips] 已重新加载并同步局内小贴士配置 (" + org.espetro.tips.InGameTipService.configPath() + ")。"
                            : "§c[Tips] 重新加载失败，请检查服务端日志与 tips.json 格式。"));
                        return ok ? 1 : 0;
                    })
                )
                .then(Commands.literal("list")
                    .executes(ctx -> {
                        var cfg = org.espetro.tips.InGameTipService.getConfig();
                        ctx.getSource().sendSystemMessage(Component.literal(
                            "§6[Tips] 总开关=" + cfg.enabled + "，共 " + cfg.tips.size() + " 条："));
                        for (var entry : cfg.tips) {
                            String state = entry.enabled ? "§a启用" : "§c禁用";
                            ctx.getSource().sendSystemMessage(Component.literal(
                                "§7- §f" + entry.id + " §8[" + entry.resolvedCategory().name() + ", " + state + "§8] §7" + entry.title));
                        }
                        return 1;
                    })
                )
                .then(Commands.literal("reset")
                    .executes(ctx -> {
                        ServerPlayer self = ctx.getSource().getPlayerOrException();
                        org.espetro.tips.InGameTipService.resetSeen(self);
                        ctx.getSource().sendSystemMessage(Component.literal("§a[Tips] 已重置你的新手小贴士已读记录。"));
                        return 1;
                    })
                    .then(Commands.argument("player", StringArgumentType.string())
                        .suggests((ctx, builder) -> net.minecraft.commands.SharedSuggestionProvider
                            .suggest(ctx.getSource().getServer().getPlayerNames(), builder))
                        .executes(ctx -> {
                            String playerName = StringArgumentType.getString(ctx, "player");
                            ServerPlayer target = ctx.getSource().getServer().getPlayerList()
                                .getPlayerByName(playerName);
                            if (target == null) {
                                ctx.getSource().sendSystemMessage(Component.literal("§c玩家不在线: " + playerName));
                                return 0;
                            }
                            org.espetro.tips.InGameTipService.resetSeen(target);
                            ctx.getSource().sendSystemMessage(Component.literal(
                                "§a[Tips] 已重置 " + playerName + " 的新手小贴士已读记录。"));
                            return 1;
                        })
                    )
                )
                .then(Commands.literal("test")
                    .then(Commands.argument("tipId", StringArgumentType.string())
                        .suggests((ctx, builder) -> net.minecraft.commands.SharedSuggestionProvider
                            .suggest(org.espetro.tips.InGameTipService.tipIds(), builder))
                        .executes(ctx -> {
                            ServerPlayer self = ctx.getSource().getPlayerOrException();
                            String tipId = StringArgumentType.getString(ctx, "tipId");
                            if (org.espetro.tips.InGameTipService.getConfig().find(tipId) == null) {
                                ctx.getSource().sendSystemMessage(Component.literal("§c未找到小贴士 ID: " + tipId));
                                return 0;
                            }
                            org.espetro.tips.InGameTipService.preview(self, tipId,
                                java.util.Map.of("group", "B", "old_role", "组长", "fortification", "沙袋墙"));
                            ctx.getSource().sendSystemMessage(Component.literal("§a[Tips] 已触发预览: " + tipId));
                            return 1;
                        })
                    )
                )
            )
        );
        
        // 简短别名
        dispatcher.register(Commands.literal(MOD_ID)
            .requires(source -> source.hasPermission(2))
            .executes(ctx -> {
                ctx.getSource().sendSystemMessage(Component.literal("§6[Espetro] 战术小队模组 v1.0"));
                ctx.getSource().sendSystemMessage(Component.literal("§7使用 /espetro factions 查看可用阵营"));
                ctx.getSource().sendSystemMessage(Component.literal("§7使用 /espetro troops 查看/管理兵力"));
                return 1;
            })
        );


        // 新手教程已移除（教程命令与主城入口一并下线）。

    }

    /** EsWorld 根目录（与 ExternalConfigBootstrap 的解析方式一致）。 */
    private static java.nio.file.Path mapFoldersRoot() {
        return net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get()
            .resolve(org.espetro.mapconfig.ExternalConfigBootstrap.WORLD_DIR);
    }
}
