package org.espetro.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.fml.loading.FMLPaths;
import org.espetro.Espetro;
import org.espetro.tips.InGameTipConfig;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Client-side controller for configurable right-docked in-game tips.
 *
 * <p>Lifecycle:
 * <ul>
 *   <li>Server syncs {@code config/espetro/tips.json} on login and on {@code /espetro tips reload}.</li>
 *   <li>Onboarding tips stay docked until the player presses the dismiss key (default {@code Y}) and are persisted in {@code config/espetro-tips-seen.json}.</li>
 *   <li>Persistent tips auto-close after their configured duration (default 5s) and can preempt an idle onboarding tip (re-queueing the onboarding tip immediately afterward).</li>
 *   <li>Highest-priority key interception ensures {@code Y} closes the active tip without toggling the squad roster or leaking into open GUIs, while leaving text input boxes untouched.</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
public final class InGameTipManager {

    public enum Stage {
        IDLE,
        SLIDING_IN,
        SHOWN,
        SLIDING_OUT
    }

    public static final class ActiveTip {
        public final InGameTipConfig.TipEntry entry;
        public final Map<String, String> params;
        public final boolean forcePreview;
        public final double durationSeconds;
        public final long createdNanos;
        public Stage stage = Stage.SLIDING_IN;
        public long stageStartedNanos;
        public long shownAtNanos;

        ActiveTip(InGameTipConfig.TipEntry entry, Map<String, String> params,
                  boolean forcePreview, double durationSeconds, long nowNanos) {
            this.entry = entry;
            this.params = params == null ? Map.of() : Map.copyOf(params);
            this.forcePreview = forcePreview;
            this.durationSeconds = durationSeconds;
            this.createdNanos = nowNanos;
            this.stageStartedNanos = nowNanos;
        }

        public float remainingRatio(long nowNanos) {
            if (durationSeconds <= 0.0 || stage == Stage.SLIDING_IN) {
                return 1.0f;
            }
            if (stage == Stage.SLIDING_OUT) {
                return 0.0f;
            }
            long elapsed = Math.max(0L, nowNanos - shownAtNanos);
            double totalNanos = durationSeconds * 1_000_000_000.0;
            return (float) Math.max(0.0, Math.min(1.0, 1.0 - (elapsed / totalNanos)));
        }

        public double remainingSeconds(long nowNanos) {
            if (durationSeconds <= 0.0) return 0.0;
            if (stage == Stage.SLIDING_IN) return durationSeconds;
            if (stage == Stage.SLIDING_OUT) return 0.0;
            double elapsedSec = Math.max(0L, nowNanos - shownAtNanos) / 1_000_000_000.0;
            return Math.max(0.0, durationSeconds - elapsedSec);
        }
    }

    private record PendingTip(InGameTipConfig.TipEntry entry, Map<String, String> params,
                              boolean forcePreview, long enqueuedNanos) {
    }

    private static final Map<String, String> KEY_ALIASES = Map.ofEntries(
        Map.entry("dismiss", "key.espetro.dismiss_tip"),
        Map.entry("esvoice.public", "key.esvoice.public_voice"),
        Map.entry("esvoice.squad", "key.esvoice.squad_voice"),
        Map.entry("esvoice.command", "key.esvoice.command_voice"),
        Map.entry("espetro.panel", "key.espetro.class"),
        Map.entry("espetro.team", "key.espetro.team"),
        Map.entry("espetro.radial", "key.espetro.radial"),
        Map.entry("espetro.fort_rotate", "key.espetro.fort_rotate"),
        Map.entry("espoints.map", "key.espoints.tactical_map"),
        Map.entry("sbw.seek", "key.superbwarfare.vehicle_seek"),
        Map.entry("sbw.interact", "key.superbwarfare.interact"),
        Map.entry("sbw.change_seat", "key.superbwarfare.change_seat"),
        Map.entry("sbw.decoy", "key.superbwarfare.release_decoy"),
        Map.entry("sbw.thermal", "key.superbwarfare.active_thermal_imaging")
    );

    private static InGameTipConfig config = InGameTipConfig.createDefault();
    private static InGameTipSeenStore seenStore;
    private static ActiveTip active;
    private static final List<PendingTip> queue = new ArrayList<>();
    private static final Map<String, Long> lastShownNanosById = new HashMap<>();
    private static boolean suppressToggleHudThisTick;

    private InGameTipManager() {
    }

    private static synchronized InGameTipSeenStore seenStore() {
        if (seenStore == null) {
            Path path = FMLPaths.CONFIGDIR.get().resolve(InGameTipSeenStore.FILE_NAME);
            seenStore = new InGameTipSeenStore(path);
            seenStore.load();
        }
        return seenStore;
    }

    public static InGameTipConfig getConfig() {
        return config;
    }

    @Nullable
    public static ActiveTip getActiveTip() {
        return active;
    }

    public static int getQueuedCount() {
        return queue.size();
    }

    public static boolean isTipVisible() {
        return active != null && active.stage != Stage.IDLE && active.stage != Stage.SLIDING_OUT;
    }

    /** Called by {@link TacticalHud#tick} so pressing Y to close a tip never also toggles the squad roster. */
    public static boolean consumeSuppressedToggleKey() {
        if (!suppressToggleHudThisTick) {
            return false;
        }
        suppressToggleHudThisTick = false;
        return true;
    }

    /** Invoked reflectively by {@link org.espetro.network.InGameTipConfigSyncPacket}. */
    public static void onConfigSync(String configJson) {
        try {
            config = InGameTipConfig.fromJson(configJson);
            if (!config.enabled) {
                clearAllActive();
            }
        } catch (Exception e) {
            Espetro.LOGGER.warn("[Tips] 解析同步配置失败，回退默认配置: {}", e.toString());
            config = InGameTipConfig.createDefault();
        }
    }

    /** Invoked reflectively by {@link org.espetro.network.InGameTipTriggerPacket}. */
    public static void onServerTrigger(String tipId, Map<String, String> params, boolean forcePreview) {
        triggerInternal(tipId, params, forcePreview);
    }

    /** Invoked reflectively by {@link org.espetro.network.InGameTipControlPacket}. */
    public static void onServerControl(String actionName) {
        if ("RESET_SEEN".equalsIgnoreCase(actionName)) {
            seenStore().resetScope(currentScope());
            lastShownNanosById.clear();
        } else if ("CLEAR_QUEUE".equalsIgnoreCase(actionName)) {
            clearAllActive();
        }
    }

    public static void triggerClient(String tipId) {
        triggerInternal(tipId, Map.of(), false);
    }

    public static void triggerClient(String tipId, Map<String, String> params) {
        triggerInternal(tipId, params, false);
    }

    /** Used by {@link InGameTipDevScreen} and {@code /espetro tips test}. */
    public static void triggerPreview(String tipId, Map<String, String> params) {
        triggerInternal(tipId, params, true);
    }

    public static void resetSeenForCurrentScope() {
        seenStore().resetScope(currentScope());
        lastShownNanosById.clear();
    }

    public static void onClientLogout() {
        clearAllActive();
        lastShownNanosById.clear();
        suppressToggleHudThisTick = false;
    }

    public static void clearAllActive() {
        active = null;
        queue.clear();
    }

    private static void triggerInternal(String tipId, Map<String, String> params, boolean forcePreview) {
        if (tipId == null || tipId.isBlank()) return;
        InGameTipConfig cfg = config;
        if (!forcePreview && !cfg.enabled) return;

        InGameTipConfig.TipEntry entry = cfg.find(tipId);
        if (entry == null) return;
        if (!forcePreview && !entry.enabled) return;

        long now = System.nanoTime();
        String scope = currentScope();

        if (!forcePreview) {
            if (entry.isOnboarding() && seenStore().hasSeen(scope, entry.id)) {
                return;
            }
            if (entry.cooldownSeconds > 0.0) {
                Long last = lastShownNanosById.get(entry.id);
                long cooldownNanos = (long) (entry.cooldownSeconds * 1_000_000_000.0);
                if (last != null && (now - last) < cooldownNanos) {
                    return;
                }
            }
            // Deduplicate active or already queued same tip
            if (active != null && active.entry.id.equals(entry.id) && active.stage != Stage.SLIDING_OUT) {
                return;
            }
            for (PendingTip pending : queue) {
                if (pending.entry.id.equals(entry.id)) {
                    return;
                }
            }
        }

        // Preempt an idle onboarding tip if a higher-priority auto-closing persistent tip arrives,
        // re-queueing the onboarding tip so the player never loses it.
        if (active != null
            && active.stage == Stage.SHOWN
            && active.entry.isOnboarding()
            && !entry.isOnboarding()
            && entry.priority > active.entry.priority) {
            queue.add(0, new PendingTip(active.entry, active.params, active.forcePreview, active.createdNanos));
            activate(new PendingTip(entry, params == null ? Map.of() : params, forcePreview, now), now);
            return;
        }

        PendingTip item = new PendingTip(entry, params == null ? Map.of() : params, forcePreview, now);
        if (active == null) {
            activate(item, now);
        } else {
            queue.add(item);
            queue.sort(Comparator
                .comparingInt((PendingTip p) -> p.entry.priority).reversed()
                .thenComparingLong(PendingTip::enqueuedNanos));
        }
    }

    private static void activate(PendingTip pending, long nowNanos) {
        double duration = pending.entry.effectiveDurationSeconds(config.defaultPersistentDurationSeconds);
        active = new ActiveTip(pending.entry, pending.params, pending.forcePreview, duration, nowNanos);
        active.stage = config.slideInMs <= 0 ? Stage.SHOWN : Stage.SLIDING_IN;
        active.stageStartedNanos = nowNanos;
        active.shownAtNanos = nowNanos;
        if (!pending.forcePreview) {
            lastShownNanosById.put(pending.entry.id, nowNanos);
        }
    }

    public static void dismissCurrent() {
        if (active == null || active.stage == Stage.SLIDING_OUT) {
            return;
        }
        long now = System.nanoTime();
        markActiveSeenIfNeeded(active);
        if (config.slideOutMs <= 0) {
            advanceQueue(now);
            return;
        }
        active.stage = Stage.SLIDING_OUT;
        active.stageStartedNanos = now;
    }

    private static void markActiveSeenIfNeeded(ActiveTip tip) {
        if (tip != null && !tip.forcePreview && tip.entry.isOnboarding()) {
            seenStore().markSeen(currentScope(), tip.entry.id);
        }
    }

    private static void advanceQueue(long nowNanos) {
        active = null;
        while (!queue.isEmpty()) {
            PendingTip next = queue.remove(0);
            if (!next.forcePreview && next.entry.isOnboarding()
                && seenStore().hasSeen(currentScope(), next.entry.id)) {
                continue;
            }
            activate(next, nowNanos);
            return;
        }
    }

    /** Advances animation/timer stages each frame so transitions stay smooth regardless of tick rate. */
    public static void updateFrame(long nowNanos) {
        if (active == null) {
            if (!queue.isEmpty()) {
                advanceQueue(nowNanos);
            }
            return;
        }
        switch (active.stage) {
            case SLIDING_IN -> {
                long slideInNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(1, config.slideInMs));
                if (nowNanos - active.stageStartedNanos >= slideInNanos) {
                    active.stage = Stage.SHOWN;
                    active.shownAtNanos = nowNanos;
                }
            }
            case SHOWN -> {
                if (active.durationSeconds > 0.0) {
                    long durNanos = (long) (active.durationSeconds * 1_000_000_000.0);
                    if (nowNanos - active.shownAtNanos >= durNanos) {
                        dismissCurrent();
                    }
                }
            }
            case SLIDING_OUT -> {
                long slideOutNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(1, config.slideOutMs));
                if (nowNanos - active.stageStartedNanos >= slideOutNanos) {
                    advanceQueue(nowNanos);
                }
            }
            case IDLE -> advanceQueue(nowNanos);
        }
    }

    /** Returns slide visibility progress in [0..1] (0 = hidden off right edge, 1 = fully docked). */
    public static float slideProgress(ActiveTip tip, long nowNanos) {
        if (tip == null) return 0f;
        return switch (tip.stage) {
            case IDLE -> 0f;
            case SHOWN -> 1f;
            case SLIDING_IN -> {
                long dur = TimeUnit.MILLISECONDS.toNanos(Math.max(1, config.slideInMs));
                float t = Math.max(0f, Math.min(1f, (nowNanos - tip.stageStartedNanos) / (float) dur));
                yield UiMotion.ease(t);
            }
            case SLIDING_OUT -> {
                long dur = TimeUnit.MILLISECONDS.toNanos(Math.max(1, config.slideOutMs));
                float t = Math.max(0f, Math.min(1f, (nowNanos - tip.stageStartedNanos) / (float) dur));
                yield 1f - (t * t * t);
            }
        };
    }

    // ==================== Highest-Priority Y Key Interception ====================

    public static void onScreenKeyPressedPre(ScreenEvent.KeyPressed.Pre event) {
        if (!isTipVisible()) return;
        Screen screen = event.getScreen();
        if (isTypingInScreen(screen)) return;
        if (matchesDismissKey(event.getKeyCode(), event.getScanCode())) {
            dismissCurrent();
            drainDismissAndRosterClicks();
            event.setCanceled(true);
        }
    }

    public static void onKeyInput(InputEvent.Key event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.screen != null) return;
        if (!isTipVisible()) return;
        if (matchesDismissKey(event.getKey(), event.getScanCode())) {
            dismissCurrent();
            suppressToggleHudThisTick = true;
            drainDismissAndRosterClicks();
        }
    }

    private static boolean isTypingInScreen(@Nullable Screen screen) {
        if (screen == null) return false;
        if (screen instanceof ChatScreen) return true;
        if (screen.getFocused() instanceof EditBox editBox && editBox.canConsumeInput()) {
            return true;
        }
        return false;
    }

    private static boolean matchesDismissKey(int keyCode, int scanCode) {
        KeyMapping dismiss = dismissKeyMapping();
        if (dismiss != null && !dismiss.isUnbound()) {
            return dismiss.matches(keyCode, scanCode);
        }
        return keyCode == GLFW.GLFW_KEY_Y;
    }

    private static void drainDismissAndRosterClicks() {
        KeyMapping dismiss = dismissKeyMapping();
        if (dismiss != null) {
            while (dismiss.consumeClick()) {
                // consumed by tip dismissal
            }
        }
        while (TacticalHud.TOGGLE.consumeClick()) {
            // prevent squad roster from toggling on the same Y press
        }
    }

    @Nullable
    public static KeyMapping dismissKeyMapping() {
        return Espetro.KEY_DISMISS_TIP instanceof KeyMapping km ? km : null;
    }

    // ==================== Dynamic Key Placeholder Resolution ====================

    public static String resolveText(String template, Map<String, String> params) {
        return InGameTipConfig.resolvePlaceholders(template, params, InGameTipManager::resolveKeyLabel);
    }

    public static String dismissKeyLabel() {
        return resolveKeyLabel("key.espetro.dismiss_tip");
    }

    public static String resolveKeyLabel(String rawKeyId) {
        if (rawKeyId == null || rawKeyId.isBlank()) {
            return "?";
        }
        String canonical = KEY_ALIASES.getOrDefault(rawKeyId.trim().toLowerCase(Locale.ROOT), rawKeyId.trim());
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.options != null && mc.options.keyMappings != null) {
            for (KeyMapping mapping : mc.options.keyMappings) {
                if (mapping != null && canonical.equals(mapping.getName())) {
                    return formatKeyMapping(mapping);
                }
            }
        }
        // Fallback for direct references when options aren't populated yet
        if ("key.espetro.dismiss_tip".equals(canonical) && dismissKeyMapping() != null) {
            return formatKeyMapping(dismissKeyMapping());
        }
        return fallbackKeyName(canonical);
    }

    private static String formatKeyMapping(KeyMapping mapping) {
        if (mapping.isUnbound() || mapping.getKey().equals(InputConstants.UNKNOWN)) {
            return "未绑定";
        }
        String text = mapping.getTranslatedKeyMessage().getString();
        if (text == null || text.isBlank()) {
            return mapping.getKey().getDisplayName().getString();
        }
        return text;
    }

    private static String fallbackKeyName(String canonical) {
        return switch (canonical) {
            case "key.espetro.dismiss_tip" -> "Y";
            case "key.espetro.class", "key.espetro.team" -> "Caps Lock";
            case "key.espetro.radial" -> "T";
            case "key.espetro.fort_rotate" -> "R";
            case "key.espoints.tactical_map" -> "M";
            case "key.esvoice.public_voice" -> "V";
            case "key.esvoice.squad_voice" -> "B";
            case "key.esvoice.command_voice" -> "G";
            case "key.superbwarfare.vehicle_seek" -> "鼠标按键 4";
            case "key.superbwarfare.interact" -> "F";
            case "key.superbwarfare.change_seat" -> "Left Shift";
            case "key.superbwarfare.release_decoy" -> "X";
            case "key.superbwarfare.active_thermal_imaging" -> "N";
            default -> canonical;
        };
    }

    private static String currentScope() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return "local";
        String playerPart = mc.player != null ? mc.player.getUUID().toString() : "guest";
        ServerData serverData = mc.getCurrentServer();
        String serverPart;
        if (serverData != null && serverData.ip != null && !serverData.ip.isBlank()) {
            serverPart = serverData.ip.trim().toLowerCase(Locale.ROOT);
        } else if (mc.isLocalServer() && mc.getSingleplayerServer() != null) {
            serverPart = "sp:" + mc.getSingleplayerServer().getWorldData().getLevelName();
        } else {
            serverPart = "local";
        }
        return serverPart + "|" + playerPart;
    }
}
