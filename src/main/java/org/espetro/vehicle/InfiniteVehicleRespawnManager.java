package org.espetro.vehicle;

import org.espetro.Espetro;

import javax.annotation.Nullable;

/**
 * 载具无限刷新模式（管理员指令开关）。
 *
 * <p>开启后本局内载具的刷新时间被忽略：载具被击毁后下一 tick 就在原车位重新部署，
 * 指挥官部署载具也不再进入刷新冷却；开局首次部署延时同样被跳过。</p>
 *
 * <p><b>仅本局有效</b>：对局结束（回城 / 强停 / 重置）自动关闭；服务器重启自然回到关闭。
 * 只下发既有字段（冷却置 0、刷新分钟置 0、在场数量 clamp 到上限）给客户端，
 * 不新增网络包、不改协议号，因此旧客户端无需更新。</p>
 */
public final class InfiniteVehicleRespawnManager {

    private static volatile boolean enabled;

    private InfiniteVehicleRespawnManager() {
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /**
     * 设置开关。
     *
     * @param actor 操作者名字（用于广播与日志），控制台可为 null
     * @return 状态是否发生变化
     */
    public static boolean setEnabled(boolean value, @Nullable String actor) {
        if (enabled == value) return false;
        enabled = value;
        String who = actor == null || actor.isBlank() ? "控制台" : actor;
        if (value) {
            Espetro.broadcastToAll("§e[系统] 载具无限刷新模式 §a已开启§e："
                + "本局载具被击毁后将立即在车位重新部署，部署不再进入刷新冷却。");
        } else {
            Espetro.broadcastToAll("§e[系统] 载具无限刷新模式 §c已关闭§e：恢复编制配置的刷新时间。");
        }
        Espetro.LOGGER.info("[VehicleInfinite] {} 将载具无限刷新模式设为 {}（仅本局有效）", who, value);
        VehicleManager.getInstance().onInfiniteModeChanged(value);
        return true;
    }

    /** 本局结束：自动关闭（由 GameStateManager 的回城/强停/重置路径调用）。 */
    public static void onRoundEnded() {
        if (!enabled) return;
        enabled = false;
        Espetro.broadcastToAll("§e[系统] 本局结束，载具无限刷新模式已自动关闭。");
        Espetro.LOGGER.info("[VehicleInfinite] 本局结束，载具无限刷新模式自动关闭");
        VehicleManager.getInstance().onInfiniteModeChanged(false);
    }

    /** 状态文案（/espetro vehinfinite status）。 */
    public static String statusText() {
        return enabled
            ? "§a载具无限刷新模式：开启§7（本局有效，击毁后立即重新部署）"
            : "§7载具无限刷新模式：关闭";
    }
}
