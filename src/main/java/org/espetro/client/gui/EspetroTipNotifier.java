package org.espetro.client.gui;

import org.esradial.es.client.ui.EsToastOverlay;
import org.esradial.es.util.UiMath;

/**
 * 右侧滑入短提示统一入口，基于 {@link EsToastOverlay} 绘制。
 *
 * <p>同时支持游戏内 HUD 层与打开全屏菜单时的顶层渲染，不再依赖 AuraTip。</p>
 */
public final class EspetroTipNotifier {

    private static final long DEBOUNCE_MS = 1500L;
    private static final long TIP_DURATION_MS = 2600L;

    private static String lastKey = "";
    private static long lastShownAt;

    private EspetroTipNotifier() {
    }

    public static void showDenial(String title, String body) {
        show(title, body, EsToastOverlay.Level.ERROR, "denial:" + title + ":" + body);
    }

    public static void showInfo(String title, String body) {
        show(title, body, EsToastOverlay.Level.INFO, "info:" + title + ":" + body);
    }

    public static void showSuccess(String title, String body) {
        show(title, body, EsToastOverlay.Level.SUCCESS, "success:" + title + ":" + body);
    }

    public static void showRaw(String message) {
        if (message == null || message.isBlank()) {
            return;
        }
        String stripped = UiMath.stripFormatting(message);
        show("无法操作", stripped, EsToastOverlay.Level.ERROR, "raw:" + stripped);
    }

    public static void reset() {
        lastKey = "";
        lastShownAt = 0L;
    }

    private static void show(String title, String body, EsToastOverlay.Level level, String debounceKey) {
        long now = System.currentTimeMillis();
        if (debounceKey.equals(lastKey) && now - lastShownAt < DEBOUNCE_MS) {
            return;
        }
        lastKey = debounceKey;
        lastShownAt = now;
        EsToastOverlay.push(title == null ? "" : title, body == null ? "" : body, level, TIP_DURATION_MS);
    }
}
