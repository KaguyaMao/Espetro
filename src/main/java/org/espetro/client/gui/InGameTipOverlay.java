package org.espetro.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ScreenEvent;
import org.espetro.tips.InGameTipConfig;

import java.util.List;

/**
 * Highest-layer right-docked compact sliding card renderer for Espetro's in-game tips.
 * Borderless, divider-free translucent surface with right-aligned dismiss hint and countdown bar.
 */
@OnlyIn(Dist.CLIENT)
public final class InGameTipOverlay {

    private static final float UI_SCALE = 0.85f;
    private static final int RIGHT_MARGIN = 8;
    private static final int ACCENT_WIDTH = 2;
    private static final int PAD_X = 7;
    private static final int PAD_TOP = 5;
    private static final int PAD_BOTTOM = 5;
    private static final int LINE_HEIGHT = 10;
    private static final int FOOTER_HEIGHT = 11;
    private static final int Z_LAYER = 2000;

    private InGameTipOverlay() {
    }

    public static void onRenderHudPost(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.screen != null) {
            return;
        }
        render(event.getGuiGraphics(), mc);
    }

    public static void onScreenRenderPost(ScreenEvent.Render.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || event.getScreen() == null) {
            return;
        }
        render(event.getGuiGraphics(), mc);
    }

    public static void render(GuiGraphics graphics, Minecraft mc) {
        if (graphics == null || mc == null || mc.getWindow() == null) {
            return;
        }
        long now = System.nanoTime();
        InGameTipManager.updateFrame(now);
        InGameTipManager.ActiveTip tip = InGameTipManager.getActiveTip();
        if (tip == null || tip.stage == InGameTipManager.Stage.IDLE) {
            return;
        }

        float slide = InGameTipManager.slideProgress(tip, now);
        if (slide <= 0.005f) {
            return;
        }

        InGameTipConfig cfg = InGameTipManager.getConfig();
        Font font = mc.font;
        int screenW = mc.getWindow().getGuiScaledWidth();
        int screenH = mc.getWindow().getGuiScaledHeight();

        int maxLogicalW = Math.max(130, Math.round((screenW - 20) / UI_SCALE));
        int cardW = Math.min(Math.max(130, cfg.panelWidth), maxLogicalW);
        int textMaxW = cardW - ACCENT_WIDTH - PAD_X * 2;

        String titleText = InGameTipManager.resolveText(tip.entry.title, tip.params);
        String bodyText = InGameTipManager.resolveText(tip.entry.body, tip.params);
        List<FormattedCharSequence> bodyLines = font.split(Component.literal(bodyText), textMaxW);

        int headerH = 10;
        int titleH = titleText.isBlank() ? 0 : 11;
        int bodyH = Math.max(1, bodyLines.size()) * LINE_HEIGHT;
        int progressBarH = tip.durationSeconds > 0.0 ? 2 : 0;
        int cardH = PAD_TOP + headerH + (titleH > 0 ? titleH + 1 : 0) + 2 + bodyH + 4 + FOOTER_HEIGHT + PAD_BOTTOM + progressBarH;

        float scaledW = cardW * UI_SCALE;
        float scaledH = cardH * UI_SCALE;

        float anchoredY = (float) (screenH * cfg.verticalAnchorRatio - scaledH * 0.5);
        float drawY = Math.max(8f, Math.min(screenH - scaledH - 8f, anchoredY));

        float hiddenX = screenW + 6f;
        float shownX = screenW - scaledW - RIGHT_MARGIN;
        float drawX = hiddenX + (shownX - hiddenX) * slide;

        int accent = tip.entry.resolvedAccentArgb();
        boolean light = UiTheme.mode() == UiTheme.Mode.LIGHT;
        // Translucent, borderless glass plate
        int bgColor = light ? 0x99EEF0E8 : 0x88101412;
        int trackColor = light ? 0x26151719 : 0x26FFFFFF;
        int titleColor = light ? 0xFF151719 : 0xFFF5F6F0;
        int bodyColor = light ? 0xFF282E27 : 0xFFD8DDD2;
        int mutedColor = light ? 0xFF5A6258 : 0xFFA2AA9C;

        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(drawX, drawY, Z_LAYER);
        pose.scale(UI_SCALE, UI_SCALE, 1.0f);

        // Borderless translucent backdrop (no outer stroke, no divider lines)
        UiPaint.roundRect(graphics, 0, 0, cardW, cardH, 2, bgColor);
        // Slim semantic accent bar on the left edge
        graphics.fill(0, 0, ACCENT_WIDTH, cardH, accent);

        int contentX = ACCENT_WIDTH + PAD_X;
        int cursorY = PAD_TOP;

        // Compact category label + optional queue counter
        String badge = tip.entry.isOnboarding() ? "新手提示" : "战术提示";
        graphics.drawString(font, badge, contentX, cursorY, accent, false);

        int queued = InGameTipManager.getQueuedCount();
        if (queued > 0) {
            String queueText = "1/" + (queued + 1);
            int qw = font.width(queueText);
            graphics.drawString(font, queueText, cardW - PAD_X - qw, cursorY, mutedColor, false);
        } else if (tip.forcePreview) {
            String previewTag = "预览";
            int pw = font.width(previewTag);
            graphics.drawString(font, previewTag, cardW - PAD_X - pw, cursorY, mutedColor, false);
        }
        cursorY += headerH + 1;

        // Title
        if (!titleText.isBlank()) {
            graphics.drawString(font, titleText, contentX, cursorY, titleColor, false);
            cursorY += titleH + 2;
        }

        // Wrapped body lines
        for (FormattedCharSequence line : bodyLines) {
            graphics.drawString(font, line, contentX, cursorY, bodyColor, false);
            cursorY += LINE_HEIGHT;
        }

        // Footer: optional countdown on the left, "按 [Y] 关闭" right-aligned
        int footerY = cardH - PAD_BOTTOM - progressBarH - FOOTER_HEIGHT + 2;
        if (tip.durationSeconds > 0.0) {
            double rem = tip.remainingSeconds(now);
            String secText = String.format(java.util.Locale.ROOT, "%.1fs", rem);
            graphics.drawString(font, secText, contentX, footerY, accent, false);
        }

        String dismissKey = InGameTipManager.dismissKeyLabel();
        String dismissHint = "按 [" + dismissKey + "] 关闭";
        int dismissW = font.width(dismissHint);
        graphics.drawString(font, dismissHint, cardW - PAD_X - dismissW, footerY, mutedColor, false);

        // Keep bottom countdown progress bar for auto-closing tips
        if (tip.durationSeconds > 0.0) {
            int barY = cardH - progressBarH;
            int barFullW = cardW - ACCENT_WIDTH;
            float ratio = tip.remainingRatio(now);
            graphics.fill(ACCENT_WIDTH, barY, cardW, cardH, trackColor);
            int fillW = Math.max(0, Math.round(barFullW * ratio));
            if (fillW > 0) {
                graphics.fill(ACCENT_WIDTH, barY, ACCENT_WIDTH + fillW, cardH, accent);
            }
        }

        pose.popPose();
    }
}
