package org.espetro.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.espetro.tips.InGameTipConfig;
import org.espetro.tips.InGameTipIds;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Interactive preview screen registered in {@link UiDevPreviews} ({@code /esui dev} / TitleScreen F8)
 * to inspect and trigger every configured in-game tip right on top of a real GUI screen.
 */
@OnlyIn(Dist.CLIENT)
final class InGameTipDevScreen extends Screen {

    private static final int PAGE_SIZE = 10;
    private static final Map<String, String> SAMPLE_PARAMS = Map.of(
        "group", "B",
        "old_role", "组长",
        "fortification", "沙袋墙",
        "vehicle", "主战坦克"
    );

    private final Screen parent;
    private int page;
    private String filter = "ALL"; // ALL | ONBOARDING | PERSISTENT

    InGameTipDevScreen(Screen parent) {
        super(Component.literal("局内小贴士 · UI 预览"));
        this.parent = parent;
    }

    private List<InGameTipConfig.TipEntry> filteredEntries() {
        List<InGameTipConfig.TipEntry> all = InGameTipManager.getConfig().tips;
        if ("ALL".equals(filter)) {
            return all;
        }
        List<InGameTipConfig.TipEntry> result = new ArrayList<>();
        for (InGameTipConfig.TipEntry entry : all) {
            if ("ONBOARDING".equals(filter) && entry.isOnboarding()) {
                result.add(entry);
            } else if ("PERSISTENT".equals(filter) && !entry.isOnboarding()) {
                result.add(entry);
            }
        }
        return result;
    }

    @Override
    protected void init() {
        clearWidgets();
        List<InGameTipConfig.TipEntry> entries = filteredEntries();
        int totalPages = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page >= totalPages) page = totalPages - 1;
        if (page < 0) page = 0;

        int leftX = 18;
        int topY = 34;

        // Filter tabs
        addRenderableWidget(Button.builder(
            Component.literal(("ALL".equals(filter) ? "● " : "") + "全部(" + InGameTipManager.getConfig().tips.size() + ")"),
            b -> { filter = "ALL"; page = 0; init(); })
            .bounds(leftX, topY, 74, 18).build());
        addRenderableWidget(Button.builder(
            Component.literal(("ONBOARDING".equals(filter) ? "● " : "") + "新手提示"),
            b -> { filter = "ONBOARDING"; page = 0; init(); })
            .bounds(leftX + 78, topY, 68, 18).build());
        addRenderableWidget(Button.builder(
            Component.literal(("PERSISTENT".equals(filter) ? "● " : "") + "常驻提示"),
            b -> { filter = "PERSISTENT"; page = 0; init(); })
            .bounds(leftX + 150, topY, 68, 18).build());

        // Quick scenario buttons
        int actionY = topY + 22;
        addRenderableWidget(Button.builder(Component.literal("连发队列(3条)"), b -> {
            InGameTipManager.clearAllActive();
            InGameTipManager.triggerPreview(InGameTipIds.FIRST_JOIN_SERVER, SAMPLE_PARAMS);
            InGameTipManager.triggerPreview(InGameTipIds.FIRST_DEPLOY, SAMPLE_PARAMS);
            InGameTipManager.triggerPreview(InGameTipIds.FIRST_VEHICLE_MOUNT, SAMPLE_PARAMS);
        }).bounds(leftX, actionY, 84, 18).build());

        addRenderableWidget(Button.builder(Component.literal("测试常驻插队"), b -> {
            InGameTipManager.clearAllActive();
            InGameTipManager.triggerPreview(InGameTipIds.FIRST_SQUAD_LEADER, SAMPLE_PARAMS);
            InGameTipManager.triggerPreview(InGameTipIds.PROMOTED_FIRETEAM_LEADER, SAMPLE_PARAMS);
        }).bounds(leftX + 88, actionY, 86, 18).build());

        addRenderableWidget(Button.builder(Component.literal("关闭当前(Y)"), b ->
            InGameTipManager.dismissCurrent())
            .bounds(leftX + 178, actionY, 74, 18).build());

        addRenderableWidget(Button.builder(Component.literal("切换主题"), b ->
            UiTheme.setMode(UiTheme.mode() == UiTheme.Mode.DARK ? UiTheme.Mode.LIGHT : UiTheme.Mode.DARK))
            .bounds(leftX + 256, actionY, 62, 18).build());

        // Tip entry buttons (left column so right side stays clear for live sliding overlay!)
        int listTop = actionY + 24;
        int start = page * PAGE_SIZE;
        int end = Math.min(entries.size(), start + PAGE_SIZE);
        int buttonW = Math.min(318, Math.max(200, width / 2 + 20));
        for (int i = start; i < end; i++) {
            InGameTipConfig.TipEntry entry = entries.get(i);
            int row = i - start;
            String tag = entry.isOnboarding() ? "[新手] " : "[5s] ";
            String label = tag + entry.title + "  (" + entry.id + ")";
            addRenderableWidget(Button.builder(Component.literal(label), b ->
                InGameTipManager.triggerPreview(entry.id, SAMPLE_PARAMS))
                .bounds(leftX, listTop + row * 21, buttonW, 19).build());
        }

        // Pagination + back controls
        int bottomY = Math.min(height - 26, listTop + PAGE_SIZE * 21 + 6);
        addRenderableWidget(Button.builder(Component.literal("上一页"), b -> {
            if (page > 0) { page--; init(); }
        }).bounds(leftX, bottomY, 56, 18).build());

        addRenderableWidget(Button.builder(Component.literal("下一页"), b -> {
            if (page + 1 < totalPages) { page++; init(); }
        }).bounds(leftX + 60, bottomY, 56, 18).build());

        addRenderableWidget(Button.builder(Component.literal("清空队列"), b ->
            InGameTipManager.clearAllActive())
            .bounds(leftX + 122, bottomY, 64, 18).build());

        addRenderableWidget(Button.builder(Component.literal("返回目录"), b -> onClose())
            .bounds(leftX + 192, bottomY, 64, 18).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        graphics.drawString(font, title, 18, 12, UiTheme.TEXT, false);
        String hint = "点击左侧任意条目可在右侧最高层弹出实时小贴士，直接按 ["
            + InGameTipManager.dismissKeyLabel() + "] 测试关闭滑出动画";
        graphics.drawString(font, hint, 18, 22, UiTheme.TEXT_SECOND, false);

        List<InGameTipConfig.TipEntry> entries = filteredEntries();
        int totalPages = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        String pageInfo = "第 " + (page + 1) + " / " + totalPages + " 页 · 当前主题: " + UiTheme.mode().name();
        graphics.drawString(font, pageInfo, 270, Math.min(height - 22, 80 + PAGE_SIZE * 21 + 10),
            UiTheme.TEXT_THIRD, false);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        InGameTipManager.clearAllActive();
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }
}
