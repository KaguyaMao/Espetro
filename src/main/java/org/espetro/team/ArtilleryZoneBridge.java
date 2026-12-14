package org.espetro.team;

import org.esradial.es.api.ArtillerySupportService;
import org.esradial.es.api.EsServices;

/**
 * 炮击覆盖区广播桥接器：通过 EsRadial 的 {@link ArtillerySupportService} 强类型契约通知 EsPoints。
 *
 * <p>当未安装 EsPoints 时静默跳过，不影响火炮实体落弹。</p>
 */
public final class ArtilleryZoneBridge {

    /** 一次覆盖的持续时长（毫秒）：覆盖 30s 延迟 + 20s 校射间隔 + 8 轮 × 7s 覆盖。 */
    public static final long ZONE_DURATION_MS = 150_000L;

    /** 155 火炮默认覆盖半径（格）。 */
    public static final double COVERAGE_RADIUS = 45.0D;

    private ArtilleryZoneBridge() {
    }

    /**
     * 广播一块火炮覆盖区（仅该队伍可见）。
     *
     * @param kind {@code "circle"}（定点炮击）或 {@code "line"}（徐进弹幕）
     */
    public static void showZone(String team, String kind, double x, double z,
                                double endX, double endZ, double radius,
                                String icon, String dimension, long durationMs) {
        if (team == null || team.isBlank()) {
            return;
        }
        EsServices.find(ArtillerySupportService.class).ifPresent(service ->
            service.broadcastArtilleryZone(team, kind, x, z, endX, endZ, radius, icon, dimension, durationMs));
    }
}
