package org.espetro.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.TagParser;
import org.espetro.client.HcrTacticalMapBridge;
import org.espetro.client.aui.GuiElement;

/** Drawing and controls shared by the lobby and party screens. */
final class LobbyUi {
    static final int EDGE = 5;
    static final int BODY = 30;
    static final int PAD = 6;
    private static final ResourceLocation LOGO = new ResourceLocation("espetro", "textures/gui/lobby_logo_55.png");

    private LobbyUi() {}

    static void shell(GuiGraphics g, int width, String title, boolean back) {
        g.fill(EDGE, EDGE, width - EDGE, BODY - 4, UiTheme.GLASS_PANEL_SOFT);
        g.hLine(EDGE, width - EDGE - 1, BODY - 5, UiTheme.HAIRLINE);
        int logoW = 55;
        // GUI fills may tear down blending. Plain blit uses the current blend state.
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            // Sample the complete texture at a fixed GUI size, regardless of its pixel density.
            g.blit(LOGO, width - EDGE - logoW - 5, 5, logoW, 22, 0f, 0f, 1, 1, 1, 1);
        } finally {
            RenderSystem.disableBlend();
        }
        int left = back ? 51 : EDGE + PAD;
        if (back) g.vLine(45, 9, 21, UiTheme.HAIRLINE);
        title(g, title, left, 11, width - left - logoW - 12);
    }

    static void back(GuiElement root, Runnable action) {
        root.addChild(row(8, 8, 37, 15, "‹ 首页", "", "", false, action));
    }

    static void panel(GuiGraphics g, int left, int top, int right, int bottom) {
        if (right > left && bottom > top) g.fill(left, top, right, bottom, UiTheme.GLASS_PANEL);
    }

    static void section(GuiElement root, int x, int y, int width, String label) {
        root.addChild(new GuiElement(x, y, width, 17) {
            @Override public void draw(GuiGraphics g, int rx, int ry, int sw, int sh, int mx, int my, float dt) {
                title(g, label, rx + getX(), ry + getY() + 1, getWidth());
                if (getWidth() > 0) g.hLine(rx + getX(), rx + getX() + getWidth() - 1,
                    ry + getY() + 13, UiTheme.HAIRLINE);
            }
        });
    }

    static void title(GuiGraphics g, String text, int x, int y, int width) {
        var font = Minecraft.getInstance().font;
        if (width < 1 || text == null || text.isBlank()) return;
        String clipped = font.plainSubstrByWidth(text, width);
        g.drawString(font, Component.literal(clipped).withStyle(net.minecraft.ChatFormatting.BOLD),
            x, y, UiTheme.TEXT, false);
    }

    static void parameter(GuiElement root, int x, int y, int w, int h, String name, String value, boolean shaded) {
        root.addChild(new GuiElement(x, y, w, h) {
            @Override public void draw(GuiGraphics g, int rx, int ry, int sw, int sh, int mx, int my, float dt) {
                int left = rx + getX(), top = ry + getY();
                if (shaded) g.fill(left, top, left + w, top + h, UiTheme.CONTROL_NORMAL);
                var font = Minecraft.getInstance().font;
                int textY = top + (h - 8) / 2;
                int valueWidth = name.isBlank() ? w - 8 : w / 2 - 6;
                String clippedValue = font.plainSubstrByWidth(value, Math.max(0, valueWidth));
                String clippedName = font.plainSubstrByWidth(name, Math.max(0, w - font.width(clippedValue) - 12));
                g.drawString(font, clippedName, left + 4, textY, UiTheme.TEXT_SECOND, false);
                g.drawString(font, clippedValue, left + w - 4 - font.width(clippedValue), textY, UiTheme.TEXT, false);
                if (hasFocus()) {
                    setTooltip(!name.equals(clippedName) || !value.equals(clippedValue)
                        ? java.util.List.of(Component.literal(name.isBlank() ? value : name + "  " + value)) : null);
                }
            }
        });
    }

    static GuiElement row(int x, int y, int w, int h, String name, String description, String trailing,
                          boolean selected, Runnable action) {
        return new Row(x, y, w, h, name, description, trailing, selected, action, null, 0);
    }

    static GuiElement imageRow(int x, int y, int w, int h, String name, String description, String trailing,
                               String map, int imageW, Runnable action) {
        return imageRow(x, y, w, h, name, description, trailing, map, imageW, false, action);
    }

    static GuiElement imageRow(int x, int y, int w, int h, String name, String description, String trailing,
                               String map, int imageW, boolean selected, Runnable action) {
        return new Row(x, y, w, h, name, description, trailing, selected, action, map, imageW);
    }

    static GuiElement flagRow(int x, int y, int w, int h, String name, String description, String flag,
                              boolean selected, Runnable action) {
        Row row = new Row(x, y, w, h, name, description, "", selected, action, null, 0);
        row.flag = flag;
        return row;
    }

    static GuiElement roleRow(int x, int y, int w, int h, String name, String icon, boolean selected, Runnable action) {
        Row row = new Row(x, y, w, h, name, "", "", selected, action, null, 0);
        if (icon != null && icon.matches("[a-z0-9_/-]+") && !icon.contains("..")) {
            row.icon = new ResourceLocation("espetro", "textures/gui/roles/" + icon + ".png");
        }
        return row;
    }

    static GuiElement itemRow(int x, int y, int w, int h, String name, String amount, String trailing,
                             ItemStack stack, Runnable action) {
        Row row = new Row(x, y, w, h, name, amount, trailing, false, action, null, 0);
        row.stack = stack;
        return row;
    }

    static ItemStack previewStack(String snbt, String itemId) {
        if (!snbt.isBlank() && snbt.length() <= 65536) {
            try {
                ItemStack stack = ItemStack.of(TagParser.parseTag(snbt));
                if (!stack.isEmpty()) return stack;
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | RuntimeException ignored) {
                // A registry icon is enough for an item with unreadable supplemental data.
            }
        }
        if (itemId.isBlank()) return ItemStack.EMPTY;
        var id = ResourceLocation.tryParse(itemId);
        return id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.getOptional(id).map(ItemStack::new).orElse(ItemStack.EMPTY);
    }

    private static final class Row extends GuiElement {
        private final EspetroAuiWidgets.ControlMotion motion = new EspetroAuiWidgets.ControlMotion();
        private final String name, description, trailing, map;
        private final boolean selected;
        private final Runnable action;
        private final int imageW;
        private String flag;
        private ResourceLocation icon;
        private ItemStack stack = ItemStack.EMPTY;

        Row(int x, int y, int w, int h, String name, String description, String trailing, boolean selected,
            Runnable action, String map, int imageW) {
            super(x, y, w, h);
            this.name = name == null ? "" : name;
            this.description = description == null ? "" : description;
            this.trailing = trailing;
            this.selected = selected;
            this.action = action;
            this.map = map;
            this.imageW = imageW;
            if (!this.name.isBlank())
                setTooltip(java.util.List.of(Component.literal(this.name)));
        }

        @Override public boolean onMouseClick(int x, int y, int button) {
            if (button != 0 || !hasFocus() || action == null) return false;
            action.run();
            return true;
        }

        @Override public void draw(GuiGraphics g, int rx, int ry, int sw, int sh, int mx, int my, float dt) {
            int x = rx + getX(), y = ry + getY(), right = x + getWidth(), h = getHeight();
            if (h < 1 || right <= x) return;
            motion.update(hasFocus(), selected, action != null);
            int color = motion.selectedFirst(UiTheme.CONTROL_NORMAL, UiTheme.CONTROL_HOVER, UiTheme.CONTROL_SELECTED);
            g.fill(x, y, right, y + h, color);
            if (selected) g.fill(x, y, x + 2, y + h, UiTheme.ACCENT);
            int textX = x + PAD;
            if (map != null && imageW > 0) {
                if (!MapVoteScreen.drawLobbyCardPreview(g, map, textX, y + 3, imageW, h - 6)) {
                    g.fill(textX, y + 3, textX + imageW, y + h - 3, UiTheme.SUNKEN);
                    g.drawCenteredString(Minecraft.getInstance().font, "地图", textX + imageW / 2, y + h / 2 - 4,
                        UiTheme.TEXT_THIRD);
                }
                textX += imageW + PAD;
            }
            if (flag != null && !flag.isBlank()) {
                HcrTacticalMapBridge.drawFactionFlag(g, flag, textX, y + (h - 12) / 2, 19, 12);
                textX += 23;
            } else if (icon != null && Minecraft.getInstance().getResourceManager().getResource(icon).isPresent()) {
                g.blit(icon, textX, y + (h - 13) / 2, 13, 13, 0f, 0f, 1, 1, 1, 1);
                textX += 17;
            } else if (!stack.isEmpty()) {
                g.renderItem(stack, textX, y + (h - 16) / 2);
                textX += 20;
            }
            var font = Minecraft.getInstance().font;
            String tail = font.plainSubstrByWidth(trailing, Math.max(0, getWidth() * 3 / 5 - PAD));
            int tailW = tail.isEmpty() ? 0 : font.width(tail) + PAD;
            int nameWidth = right - textX - tailW - PAD;
            int textY = y + h / 2 - (description.isBlank() ? 4 : 10);
            if (h >= 29) title(g, name, textX, textY, nameWidth);
            else g.drawString(font, font.plainSubstrByWidth(name, Math.max(0, nameWidth)), textX, textY, UiTheme.TEXT, false);
            if (!description.isBlank())
                g.drawString(font, font.plainSubstrByWidth(description, Math.max(0, nameWidth)),
                    textX, textY + 11, UiTheme.TEXT_SECOND, false);
            if (tailW > 0)
                g.drawString(font, tail, right - tailW, y + h / 2 - 4, UiTheme.GOLD, false);
        }
    }
}
