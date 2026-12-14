package org.espetro.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;
import org.espetro.compat.create.CreateBlueprintNbt;
import org.esradial.es.client.ui.EsTheme;

/**
 * 玩家手持 Espetro 受控 Create 蓝图时的轻量战术操作指引条（原生 {@link GuiGraphics}）。
 */
public final class CreateBlueprintHudOverlay {

    private CreateBlueprintHudOverlay() {
    }

    public static void render(GuiGraphics graphics, Minecraft mc) {
        if (mc == null || mc.player == null || mc.options.hideGui || mc.screen != null) {
            return;
        }
        ItemStack held = mc.player.getMainHandItem();
        if (!CreateBlueprintNbt.isManagedBlueprint(held)) {
            return;
        }
        String name = CreateBlueprintNbt.getFortDisplayName(held);
        String line1 = "§b[工事蓝图] §f" + name;
        String line2 = "§7右键放置投影  |  按住 Alt 切工具（移动/高度/旋转/翻转/确认）  |  潜行+右键 / 丢弃 取消";

        int w1 = mc.font.width(line1);
        int w2 = mc.font.width(line2);
        int boxW = Math.max(w1, w2) + 16;
        int boxH = 28;
        int screenW = mc.getWindow().getGuiScaledWidth();
        int screenH = mc.getWindow().getGuiScaledHeight();
        int x = (screenW - boxW) / 2;
        int y = screenH - 76;

        graphics.fill(x, y, x + boxW, y + boxH, EsTheme.surfaceBg());
        graphics.fill(x, y, x + boxW, y + 1, EsTheme.accentWarning());
        graphics.drawString(mc.font, line1, x + (boxW - w1) / 2, y + 5, EsTheme.textPrimary(), true);
        graphics.drawString(mc.font, line2, x + (boxW - w2) / 2, y + 16, EsTheme.textSecondary(), false);
    }
}
