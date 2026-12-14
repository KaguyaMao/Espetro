package org.espetro.client.aui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 原生 {@link GuiGraphics} 轻量化控件树基类。
 *
 * <p>已彻底剥离历史残留的 ApricityUI DOM 壳对象，仅保留纯 Java 矩形布局、
 * 焦点/事件分发与分层绘制语义，供 Espetro 全部菜单与 HUD 复用。</p>
 */
public class GuiElement {
    protected boolean hasFocus;
    private final List<GuiElement> children = new ArrayList<>();
    private int x;
    private int y;
    private int width;
    private int height;
    private boolean visible = true;
    private List<Component> tooltipLines = List.of();

    public GuiElement(int x, int y, int width, int height) {
        this(x, y, width, height, "");
    }

    public GuiElement(int x, int y, int width, int height, String ignoredStyleClass) {
        this.x = x;
        this.y = y;
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
    }

    public int getX() {
        return x;
    }

    public int getY() {
        return y;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public void setX(int x) {
        this.x = x;
    }

    public void setY(int y) {
        this.y = y;
    }

    public void setWidth(int width) {
        this.width = Math.max(0, width);
    }

    public void setHeight(int height) {
        this.height = Math.max(0, height);
    }

    public boolean isVisible() {
        return visible;
    }

    public void setVisible(boolean visible) {
        this.visible = visible;
    }

    public boolean hasFocus() {
        return hasFocus;
    }

    public void addChild(GuiElement child) {
        if (child != null) {
            children.add(child);
        }
    }

    public void clearChildren() {
        children.clear();
    }

    public List<GuiElement> getChildren() {
        return Collections.unmodifiableList(children);
    }

    public void setTooltip(List<Component> lines) {
        tooltipLines = lines == null ? List.of() : List.copyOf(lines);
    }

    public List<Component> getTooltipLines() {
        if (!tooltipLines.isEmpty() && hasFocus && visible) {
            return tooltipLines;
        }
        for (GuiElement child : children) {
            List<Component> nested = child.getTooltipLines();
            if (nested != null && !nested.isEmpty()) {
                return nested;
            }
        }
        return List.of();
    }

    public void updateAnimations() {
        for (GuiElement child : children) {
            child.updateAnimations();
        }
    }

    public void updateFocusState(int refX, int refY, int mouseX, int mouseY) {
        boolean next = visible
            && mouseX >= refX + x && mouseX < refX + x + width
            && mouseY >= refY + y && mouseY < refY + y + height;
        if (next != hasFocus) {
            hasFocus = next;
            if (hasFocus) {
                onFocus();
            } else {
                onBlur();
            }
        }
        for (GuiElement child : children) {
            if (child.isVisible()) {
                child.updateFocusState(refX + x, refY + y, mouseX, mouseY);
            }
        }
    }

    public boolean onMouseClick(int mouseX, int mouseY, int button) {
        for (int i = children.size() - 1; i >= 0; i--) {
            GuiElement child = children.get(i);
            if (child.isVisible() && child.onMouseClick(mouseX, mouseY, button)) {
                return true;
            }
        }
        return false;
    }

    public void onMouseRelease(int mouseX, int mouseY, int button) {
        for (GuiElement child : children) {
            child.onMouseRelease(mouseX, mouseY, button);
        }
    }

    public boolean onMouseScroll(double mouseX, double mouseY, double delta) {
        for (int i = children.size() - 1; i >= 0; i--) {
            GuiElement child = children.get(i);
            if (child.isVisible() && child.onMouseScroll(mouseX, mouseY, delta)) {
                return true;
            }
        }
        return false;
    }

    public boolean onKeyPress(int keyCode, int scanCode, int modifiers) {
        for (GuiElement child : children) {
            if (child.onKeyPress(keyCode, scanCode, modifiers)) {
                return true;
            }
        }
        return false;
    }

    public boolean onKeyRelease(int keyCode, int scanCode, int modifiers) {
        for (GuiElement child : children) {
            if (child.onKeyRelease(keyCode, scanCode, modifiers)) {
                return true;
            }
        }
        return false;
    }

    public boolean onCharType(char codePoint, int modifiers) {
        for (GuiElement child : children) {
            if (child.onCharType(codePoint, modifiers)) {
                return true;
            }
        }
        return false;
    }

    public void draw(GuiGraphics graphics, int x, int y, int width, int height,
                     int mouseX, int mouseY, float partialTick) {
        if (!visible) {
            return;
        }
        drawChildren(graphics, x + this.x, y + this.y, width, height, mouseX, mouseY, partialTick);
    }

    protected void drawChildren(GuiGraphics graphics, int refX, int refY, int screenWidth,
                                int screenHeight, int mouseX, int mouseY, float opacity) {
        for (GuiElement child : children) {
            if (child.isVisible()) {
                child.draw(graphics, refX, refY, screenWidth, screenHeight, mouseX, mouseY, opacity);
            }
        }
    }

    protected void onFocus() {
    }

    protected void onBlur() {
    }
}
