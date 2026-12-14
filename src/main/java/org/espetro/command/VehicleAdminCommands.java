package org.espetro.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.espetro.Espetro;
import org.espetro.team.ClassCountManager;
import org.espetro.vehicle.InfiniteVehicleRespawnManager;
import org.espetro.vehicle.VehicleConfig;
import org.espetro.vehicle.VehicleManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 管理员载具指令（服务端功能，不依赖客户端更新）。
 *
 * <ul>
 *   <li>{@code /espetro vehinfinite <on|off|status>}：本局载具无限刷新模式（击毁后立即部署）；</li>
 *   <li>{@code /espetro vehforce <类型> [槽位] [replace]}：强制刷新一辆指定载具到车位，
 *       超出编制上限的记为额外载具（击毁后不自动刷新）。</li>
 * </ul>
 *
 * <p>与 {@link EspetroCommand} 共用 {@code /espetro} 根节点（Brigadier 自动合并子树）。</p>
 */
public final class VehicleAdminCommands {

    /** 槽位补全/参数上限：地图载具车位远小于此值，仅用于参数校验。 */
    private static final int SLOT_ARG_MAX = 32;

    /** 载具类型补全：优先给执行者所在编制的载具类型，控制台回落到全部类型。 */
    private static final SuggestionProvider<CommandSourceStack> VEHICLE_TYPE_SUGGESTIONS =
        (context, builder) -> {
            ServerPlayer player = context.getSource().getPlayer();
            List<String> types = new ArrayList<>();
            String factionId = player == null ? null
                : ClassCountManager.getInstance().getPlayerFaction(player.getUUID());
            if (factionId != null && !factionId.isBlank()) {
                types.addAll(VehicleConfig.getFactionVehicles(factionId).keySet());
            } else {
                types.addAll(VehicleConfig.getAllVehicleTypeKeys());
            }
            for (String type : types) {
                builder.suggest(type);
            }
            return builder.buildFuture();
        };

    private VehicleAdminCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("espetro")
            .then(Commands.literal("vehinfinite")
                .requires(source -> source.hasPermission(2))
                .executes(context -> infiniteHelp(context.getSource()))
                .then(Commands.literal("on").executes(context -> setInfinite(context.getSource(), true)))
                .then(Commands.literal("off").executes(context -> setInfinite(context.getSource(), false)))
                .then(Commands.literal("status")
                    .executes(context -> infiniteStatus(context.getSource()))))
            .then(Commands.literal("vehforce")
                .requires(source -> source.hasPermission(2))
                .executes(context -> forceUsage(context.getSource()))
                .then(Commands.argument("vehicleType", StringArgumentType.word())
                    .suggests(VEHICLE_TYPE_SUGGESTIONS)
                    .executes(context -> forceRefresh(context, 0, false))
                    .then(Commands.literal("replace")
                        .executes(context -> forceRefresh(context, 0, true)))
                    .then(Commands.argument("slot", IntegerArgumentType.integer(1, SLOT_ARG_MAX))
                        .executes(context -> forceRefresh(context,
                            IntegerArgumentType.getInteger(context, "slot"), false))
                        .then(Commands.literal("replace")
                            .executes(context -> forceRefresh(context,
                                IntegerArgumentType.getInteger(context, "slot"), true)))))));
    }

    private static int setInfinite(CommandSourceStack source, boolean value) {
        boolean changed = InfiniteVehicleRespawnManager.setEnabled(value, source.getTextName());
        String message;
        if (changed) {
            message = value
                ? "§a载具无限刷新模式已开启（本局有效，对局结束自动关闭）"
                : "§e载具无限刷新模式已关闭";
        } else {
            message = value
                ? "§7载具无限刷新模式本来就是开启状态"
                : "§7载具无限刷新模式本来就是关闭状态";
        }
        source.sendSuccess(() -> Component.literal(message), true);
        return changed ? 1 : 0;
    }

    private static int infiniteStatus(CommandSourceStack source) {
        source.sendSuccess(
            () -> Component.literal(InfiniteVehicleRespawnManager.statusText()), false);
        return 1;
    }

    private static int infiniteHelp(CommandSourceStack source) {
        infiniteStatus(source);
        source.sendSuccess(() -> Component.literal(
            "§7用法：/espetro vehinfinite <on|off|status>（仅本局有效，对局结束自动关闭）"), false);
        return 1;
    }

    private static int forceUsage(CommandSourceStack source) {
        source.sendSuccess(() -> Component.literal(
            "§6强制刷新载具：/espetro vehforce <类型> [槽位] [replace]"), false);
        source.sendSuccess(() -> Component.literal(
            "§7需在游戏内执行；槽位从 1 开始，缺省自动选空车位；超出编制上限的额外载具击毁后不自动刷新。"), false);
        return 1;
    }

    private static int forceRefresh(CommandContext<CommandSourceStack> context,
                                    int requestedSlot, boolean replace) {
        CommandSourceStack source = context.getSource();
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("§c该指令需要在游戏内执行（以玩家身份确定编制与阵营）。"));
            return 0;
        }
        String factionId = ClassCountManager.getInstance().getPlayerFaction(player.getUUID());
        if (factionId == null || factionId.isBlank()) {
            source.sendFailure(Component.literal("§c你没有选择编制！"));
            return 0;
        }
        String team = Espetro.getPlayerTeam(player);
        String vehicleType = StringArgumentType.getString(context, "vehicleType");
        VehicleManager.ForceRefreshResult result = VehicleManager.getInstance()
            .forceRefreshVehicle(team, factionId, vehicleType, requestedSlot, replace,
                source.getTextName());
        if (result.success()) {
            source.sendSuccess(() -> Component.literal(result.message()), true);
        } else {
            source.sendFailure(Component.literal(result.errorMessage()));
        }
        return result.success() ? 1 : 0;
    }
}
