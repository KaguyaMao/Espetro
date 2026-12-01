package org.espetro.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.ModList;
import org.espetro.Espetro;
import org.espetro.client.gui.UiPaint;
import org.espetro.client.gui.UiTheme;

import java.lang.reflect.Method;

/**
 * Optional bridge to HCR AAD / ESPoints' tactical map HUD.
 *
 * Espetro must not compile against ESPoints because ESPoints depends on Espetro.
 */
public final class HcrTacticalMapBridge {
    private static final String HUD_CLASS_NAME = "com.example.espoints.hud.TacticalMapHUD";

    private static Class<?> hudClass;
    private static Method getInstanceMethod;
    private static Method renderEmbeddedMapMethod;
    private static Method increaseRenderRangeMethod;
    private static Method decreaseRenderRangeMethod;
    private static Method setSelectedDeploymentPointMethod;
    private static Method clearSelectedDeploymentPointMethod;
    private static Method hideMinimapMethod;
    private static Object hudInstance;
    private static Boolean espointsLoaded;
    private static boolean unavailableLogged;

    private HcrTacticalMapBridge() {
    }

    private static Method rosterStatusMethod;

    public static int rosterStatus(java.util.UUID playerId) {
        try {
            if (rosterStatusMethod == null) {
                rosterStatusMethod = hudClass().getMethod("rosterStatus", java.util.UUID.class);
            }
            return (int) rosterStatusMethod.invoke(getHudInstance(), playerId);
        } catch (ReflectiveOperationException ignored) {
            return 0;
        }
    }

    private static Method factionFlagMethod;

    public static void drawFactionFlag(GuiGraphics graphics, String path, int x, int y, int width, int height) {
        try {
            if (factionFlagMethod == null) {
                factionFlagMethod = Class.forName("com.example.espoints.hud.CapturePointPresentation")
                    .getMethod("drawFactionFlag", GuiGraphics.class, String.class, int.class, int.class, int.class, int.class);
            }
            factionFlagMethod.invoke(null, graphics, path, x, y, width, height);
        } catch (ReflectiveOperationException ignored) {
            // The banner is optional when using the internal map fallback.
        }
    }

    public static String gridAddress(double x, double z) {
        try {
            return (String) hudClass().getMethod("deploymentGridAddress", double.class, double.class)
                .invoke(null, x, z);
        } catch (ReflectiveOperationException ignored) {
            return "";
        }
    }

    public static void setDisplayOption(int index, double value) {
        try {
            hudClass().getMethod("setEmbeddedDisplayOption", int.class, double.class)
                .invoke(null, index, value);
        } catch (ReflectiveOperationException ignored) {
            // Older EsPoints builds can still render the map.
        }
    }

    public static void renderEmbeddedMap(GuiGraphics graphics, int x, int y, int width, int height, float partialTick) {
        if (!isAvailable()) {
            renderFallback(graphics, x, y, width, height);
            return;
        }

        graphics.enableScissor(x, y, x + width, y + height);
        try {
            renderEmbeddedMapMethod().invoke(getHudInstance(), graphics, x, y, width, height, partialTick);
        } catch (Throwable e) {
            renderFallback(graphics, x, y, width, height);
            logUnavailable(e);
            return;
        } finally {
            graphics.disableScissor();
        }
    }

    public static void increaseRenderRange() {
        if (!isAvailable()) {
            return;
        }
        invokeRangeMethod(true);
    }

    public static void decreaseRenderRange() {
        if (!isAvailable()) {
            return;
        }
        invokeRangeMethod(false);
    }

    public static void setSelectedDeploymentPoint(double x, double z) {
        if (!isAvailable()) {
            return;
        }
        try {
            setSelectedDeploymentPointMethod().invoke(getHudInstance(), x, z);
        } catch (Throwable e) {
            logUnavailable(e);
        }
    }

    /** 关闭 V 键小地图（J 菜单打开时调用）。 */
    public static void hideMinimap() {
        if (!isAvailable()) {
            return;
        }
        try {
            hideMinimapMethod().invoke(getHudInstance());
        } catch (ReflectiveOperationException error) {
            logUnavailable(error);
        }
    }

    public static void clearSelectedDeploymentPoint() {
        if (!isAvailable()) {
            return;
        }
        try {
            clearSelectedDeploymentPointMethod().invoke(getHudInstance());
        } catch (Throwable e) {
            logUnavailable(e);
        }
    }

    private static void invokeRangeMethod(boolean increase) {
        try {
            Method method = increase ? increaseRenderRangeMethod() : decreaseRenderRangeMethod();
            method.invoke(getHudInstance());
        } catch (Throwable e) {
            logUnavailable(e);
        }
    }

    private static Object getHudInstance() throws ReflectiveOperationException {
        if (hudInstance == null) {
            hudInstance = getInstanceMethod().invoke(null);
        }
        return hudInstance;
    }

    private static Class<?> hudClass() throws ClassNotFoundException {
        if (hudClass == null) {
            hudClass = Class.forName(HUD_CLASS_NAME);
        }
        return hudClass;
    }

    private static boolean isAvailable() {
        if (espointsLoaded == null) {
            espointsLoaded = ModList.get().isLoaded("espoints");
        }
        return espointsLoaded;
    }

    private static Method getInstanceMethod() throws ReflectiveOperationException {
        if (getInstanceMethod == null) {
            getInstanceMethod = hudClass().getMethod("getInstance");
        }
        return getInstanceMethod;
    }

    private static Method renderEmbeddedMapMethod() throws ReflectiveOperationException {
        if (renderEmbeddedMapMethod == null) {
            renderEmbeddedMapMethod = hudClass().getMethod(
                "renderEmbeddedMap",
                GuiGraphics.class,
                int.class,
                int.class,
                int.class,
                int.class,
                float.class
            );
        }
        return renderEmbeddedMapMethod;
    }

    private static Method increaseRenderRangeMethod() throws ReflectiveOperationException {
        if (increaseRenderRangeMethod == null) {
            increaseRenderRangeMethod = hudClass().getMethod("increaseRenderRange");
        }
        return increaseRenderRangeMethod;
    }

    private static Method decreaseRenderRangeMethod() throws ReflectiveOperationException {
        if (decreaseRenderRangeMethod == null) {
            decreaseRenderRangeMethod = hudClass().getMethod("decreaseRenderRange");
        }
        return decreaseRenderRangeMethod;
    }

    private static Method setSelectedDeploymentPointMethod() throws ReflectiveOperationException {
        if (setSelectedDeploymentPointMethod == null) {
            setSelectedDeploymentPointMethod = hudClass().getMethod(
                "setSelectedDeploymentPoint", double.class, double.class);
        }
        return setSelectedDeploymentPointMethod;
    }

    private static Method hideMinimapMethod() throws ReflectiveOperationException {
        if (hideMinimapMethod == null) {
            hideMinimapMethod = hudClass().getMethod("hideMinimap");
        }
        return hideMinimapMethod;
    }

    private static Method clearSelectedDeploymentPointMethod() throws ReflectiveOperationException {
        if (clearSelectedDeploymentPointMethod == null) {
            clearSelectedDeploymentPointMethod = hudClass().getMethod("clearSelectedDeploymentPoint");
        }
        return clearSelectedDeploymentPointMethod;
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

    private static void logUnavailable(Throwable e) {
        if (unavailableLogged) {
            return;
        }
        unavailableLogged = true;
        Espetro.LOGGER.warn("HCR AAD / ESPoints 战术地图桥接不可用，部署界面将显示占位地图: {}", e.toString());
    }
}
