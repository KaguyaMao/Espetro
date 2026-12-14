package org.espetro.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.espetro.client.gui.UiPaint;
import org.espetro.client.gui.UiTheme;
import org.esradial.es.api.EsServices;
import org.esradial.es.api.TacticalMapService;

import java.util.Optional;
import java.util.UUID;

/**
 * 客户端战术地图服务门面：通过 EsRadial 的 {@link TacticalMapService} SPI 强类型调用 EsPoints。
 *
 * <p>彻底消除历史遗留的 5 处断裂字符串反射与每帧异常开销；未安装 EsPoints 时优雅降级为占位面板。</p>
 */
public final class HcrTacticalMapBridge {

    private HcrTacticalMapBridge() {
    }

    private static Optional<TacticalMapService> service() {
        return EsServices.find(TacticalMapService.class);
    }

    public static int rosterStatus(UUID playerId) {
        if (playerId == null) {
            return 0;
        }
        return service().map(s -> s.rosterStatusCode(playerId)).orElse(0);
    }

    public static void drawFactionFlag(GuiGraphics graphics, String path, int x, int y, int width, int height) {
        service().ifPresent(s -> s.drawFactionFlag(graphics, path, x, y, width, height));
    }

    public static String gridAddress(double x, double z) {
        return service().map(s -> s.formatGridAddress(x, z)).orElse("");
    }

    public static void setDisplayOption(int index, double value) {
        service().ifPresent(s -> s.setDisplayOption(index, value));
    }

    public static void renderEmbeddedMap(GuiGraphics graphics, int x, int y, int width, int height, float partialTick) {
        Optional<TacticalMapService> opt = service();
        if (opt.isEmpty()) {
            renderFallback(graphics, x, y, width, height);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        int mouseX = 0;
        int mouseY = 0;
        if (mc != null && mc.getWindow() != null && mc.mouseHandler != null) {
            double scale = Math.max(1.0D, mc.getWindow().getGuiScale());
            mouseX = (int) (mc.mouseHandler.xpos() / scale);
            mouseY = (int) (mc.mouseHandler.ypos() / scale);
        }
        graphics.enableScissor(x, y, x + width, y + height);
        try {
            opt.get().renderEmbeddedMap(graphics, x, y, width, height, mouseX, mouseY, partialTick);
        } finally {
            graphics.disableScissor();
        }
    }

    public static void increaseRenderRange() {
        service().ifPresent(TacticalMapService::increaseRenderRange);
    }

    public static void decreaseRenderRange() {
        service().ifPresent(TacticalMapService::decreaseRenderRange);
    }

    public static void setSelectedDeploymentPoint(double x, double z) {
        service().ifPresent(s -> s.setSelectedDeploymentPoint(x, z));
    }

    public static void clearSelectedDeploymentPoint() {
        service().ifPresent(TacticalMapService::clearSelectedDeploymentPoint);
    }

    /** 关闭 V 键小地图（打开 J 键部署界面时调用）。 */
    public static void hideMinimap() {
        service().ifPresent(TacticalMapService::hideMinimap);
    }

    private static void renderFallback(GuiGraphics graphics, int x, int y, int width, int height) {
        UiPaint.sunken(graphics, x, y, width, height, UiTheme.RADIUS_INNER);
        String text = "战术地图不可用";
        int textWidth = Minecraft.getInstance().font.width(text);
        graphics.drawString(
            Minecraft.getInstance().font,
            Component.literal(text),
            x + (width - textWidth) / 2,
            y + (height - 8) / 2,
            UiTheme.TEXT_THIRD,
            false
        );
    }
}
