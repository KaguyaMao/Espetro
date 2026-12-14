package org.espetro.client.gui;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.client.event.CustomizeGuiOverlayEvent;
import org.espetro.network.MatchStatsSyncPacket;
import org.espetro.network.UnifiedDeployScreenPacket.SquadMemberInfo;
import org.espetro.team.GamePhase;
import org.espetro.vehicle.SbwVehicleSeatResolver;
import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraftforge.client.settings.KeyModifier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** In-match squad roster, heard speakers, compass and vanilla chat placement. */
public final class TacticalHud {
    public static final KeyMapping TOGGLE = new KeyMapping(
        "key.espetro.squad_hud", GLFW.GLFW_KEY_Y, "key.categories.espetro");
    private static final float ON_FOOT_ROSTER_SCALE = 2f / 3f;
    private static final int PREVIOUS_MAX_ROSTER_WIDTH = 122;
    private static final long ROSTER_IDLE_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
    private static final UiMotion.Value ROSTER_OPACITY = new UiMotion.Value(1f);
    private static long lastRosterUpdate = System.nanoTime();
    private static float compassMultiplier = 1f;
    private static final int ROW = 12;
    private static final int MAX_CHAT_LINES = 6;
    private static final String[] DIRECTIONS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
    private static boolean expanded = true;
    private record Speakers(List<Speaker> ordered, Map<UUID, Speaker> byPlayer) {}
    private static volatile Speakers speakers = new Speakers(List.of(), Map.of());
    private static RosterLayout rosterLayout;
    private static VoiceLayout voiceLayout;
    private static final String[] bearings = new String[360];
    private static final int[] bearingWidths = new int[360];
    private static final String[] ticks = new String[24];
    private static final int[] tickWidths = new int[24];
    private static int compassRevision = -1;

    private TacticalHud() { }

    /** Client-only handoff from EsVoice's existing listener-specific speaker list. */
    public record Speaker(UUID id, String name, int channel) { }

    public static boolean inMatch() {
        Minecraft mc = Minecraft.getInstance();
        GamePhase phase = ClientGameState.getCurrentPhase();
        return mc != null && mc.level != null && mc.player != null
            && (phase == GamePhase.DEPLOYING || phase == GamePhase.BATTLE);
    }

    public static void updateSpeakers(List<Speaker> active) {
        if (speakers.ordered.equals(active)) return;
        List<Speaker> ordered = List.copyOf(active);
        Map<UUID, Speaker> byPlayer = new HashMap<>();
        for (Speaker speaker : ordered) byPlayer.put(speaker.id(), speaker);
        speakers = new Speakers(ordered, byPlayer);
    }

    public static void tick(Minecraft mc) {
        if (InGameTipManager.consumeSuppressedToggleKey()) {
            while (TOGGLE.consumeClick()) {
                // Y was consumed to dismiss an active in-game tip
            }
            return;
        }
        while (TOGGLE.consumeClick()) {
            if (mc.screen == null && inMatch()) expanded = !expanded;
        }
    }

    public static void reset() {
        expanded = true;
        updateSpeakers(List.of());
        rosterLayout = null;
        voiceLayout = null;
        rosterUpdated();
        ROSTER_OPACITY.snap(1f);
    }

    static void rosterUpdated() {
        lastRosterUpdate = System.nanoTime();
        ROSTER_OPACITY.to(1f, 180);
    }

    static void setCompassMultiplier(float multiplier) {
        compassMultiplier = multiplier;
    }

    public static boolean moveChat() {
        Minecraft mc = Minecraft.getInstance();
        // Focused history retains vanilla click and scroll coordinates.
        return inMatch() && !(mc.screen instanceof ChatScreen);
    }

    public static int chatLineLimit(int vanillaLines) {
        if (!moveChat()) return vanillaLines;
        Minecraft mc = Minecraft.getInstance();
        int height = mc.getWindow().getGuiScaledHeight();
        int availableHeight = height / 2 - chatTop(height);
        int lines = Math.max(1, availableHeight / chatLinePixels(mc));
        return Math.min(vanillaLines, Math.min(MAX_CHAT_LINES, lines));
    }

    public static void positionChat(CustomizeGuiOverlayEvent.Chat event) {
        if (!moveChat()) return;
        Minecraft mc = Minecraft.getInstance();
        int width = event.getWindow().getGuiScaledWidth();
        int height = event.getWindow().getGuiScaledHeight();
        double scale = mc.gui.getChat().getScale();
        int baseline = height / 2;
        // Forge divides its outer pose translation by chat scale.
        int vanillaBaseline = height - 40;
        event.setPosY(vanillaBaseline + (int) Math.round((baseline - vanillaBaseline) * scale));
        event.setPosX(Math.max(2, (int) Math.round(width * 0.032 - 4 * scale)));
    }

    private static int chatTop(int height) {
        if (OutpostSupplyHud.isShowing()) return OutpostSupplyHud.bottomEdge() + 6;
        int naturalTop = Math.round(height * 0.12f);
        return FobSupplyHud.isShowing() ? Math.max(naturalTop, FobSupplyHud.bottomEdge(height) + 6) : naturalTop;
    }

    private static int chatLinePixels(Minecraft mc) {
        return Math.max(1, (int) Math.ceil(9 * (1 + mc.options.chatLineSpacing().get()) * mc.gui.getChat().getScale()));
    }

    static void render(GuiGraphics graphics, Minecraft mc, float partialTick) {
        if (!inMatch() || mc.player.isSpectator()) return;
        drawCompass(graphics, mc, partialTick);
        drawRoster(graphics, mc);
    }

    private static void drawRoster(GuiGraphics g, Minecraft mc) {
        var squad = ClientTacticalState.localSquad();
        List<SquadMemberInfo> members = ClientTacticalState.rosterMembers();
        Speakers snapshot = speakers;
        List<Speaker> active = snapshot.ordered;
        int inset = Math.max(5, Math.round(g.guiWidth() * 0.015f));
        boolean mounted = SbwVehicleSeatResolver.isSupportedVehicle(mc.player.getRootVehicle());
        int bottomInset = Math.max(7, Math.round(g.guiHeight() * 0.025f));
        if (mounted) bottomInset = Math.max(bottomInset, 31);
        else if (mc.gameMode != null && mc.gameMode.canHurtPlayer()
                && mc.player.getHealth() < mc.player.getMaxHealth()) bottomInset = Math.max(bottomInset, 28);
        int bottom = g.guiHeight() - bottomInset;
        int maxWidth = Math.max(52, Math.min(PREVIOUS_MAX_ROSTER_WIDTH * 3 / 2, g.guiWidth() - inset * 2));
        String heading = squad == null ? "" : squad.name;
        RosterLayout layout = rosterLayout(mc.font, members, heading, maxWidth);
        int width = layout.width;
        int x = anchoredX(g.guiWidth(), width, inset, mounted);
        int y = bottom;
        int visibleRows = 0;
        if (squad != null) {
            if (System.nanoTime() - lastRosterUpdate >= ROSTER_IDLE_NANOS) ROSTER_OPACITY.to(0.6f, 250);
            float opacity = ROSTER_OPACITY.get();
            visibleRows = expanded ? Math.min(members.size(), Math.max(0, (bottom - 54) / ROW)) : 0;
            y = bottom - ROW * (visibleRows + (expanded ? 2 : 1));
            g.pose().pushPose();
            try {
                if (!mc.player.isPassenger()) {
                    int screenBottom = g.guiHeight();
                    g.pose().translate(0, screenBottom, 0);
                    g.pose().scale(ON_FOOT_ROSTER_SCALE, ON_FOOT_ROSTER_SCALE, 1f);
                    g.pose().translate(0, -screenBottom, 0);
                }
                g.fill(x, y, x + width, bottom, UiTheme.alpha(UiTheme.HUD_SURFACE, opacity));
                if (expanded) {
                    drawSquadBadge(g, x + 4, y + 1, Integer.toString(squad.displayId), true, opacity);
                    g.drawString(mc.font, layout.headingLabel,
                        x + 19, y + 2, UiTheme.alpha(UiTheme.WORLD_POSITIVE, opacity), true);
                    for (int i = 0; i < visibleRows; i++) {
                        SquadMemberInfo member = members.get(i);
                        int rowY = y + ROW * (i + 1);
                        int state = org.espetro.client.HcrTacticalMapBridge.rosterStatus(member.uuid);
                        if (state == 2) g.fill(x + 6, rowY, x + width, rowY + ROW, UiTheme.alpha(0x79912D2D, opacity));
                        drawRosterStatus(g, state, x + width - 25, rowY + 2, opacity);
                        boolean joinsPrevious = i > 0 && members.get(i - 1).fireteam == member.fireteam;
                        boolean joinsNext = i + 1 < visibleRows && members.get(i + 1).fireteam == member.fireteam;
                        drawFireteamBar(g, x + 3, rowY, ROW, fireteamColor(member.fireteam),
                            joinsPrevious, joinsNext, opacity);
                        Speaker speaking = snapshot.byPlayer.get(member.uuid);
                        int color = UiTheme.alpha(UiTheme.WORLD_TEXT, opacity);
                        drawHead(g, mc, member.uuid, x + 8, rowY + 2, opacity);
                        drawRole(g, member.uuid, member.className, x + 19, rowY + 1, color);
                        g.drawString(mc.font, layout.names[i], x + 32, rowY + 2, color, true);
                        if (speaking != null) drawSpeaker(g, x + width - 14, rowY + 2,
                            UiTheme.alpha(voiceColor(speaking.channel()), opacity));
                    }
                }
                g.drawString(mc.font, layout.hintLabel, x + 5, bottom - ROW + 2,
                    UiTheme.alpha(UiTheme.WORLD_MUTED, opacity), true);
            } finally {
                g.pose().popPose();
            }
        }

        if (active.isEmpty()) return;
        if (voiceLayout == null || voiceLayout.speakers != snapshot || voiceLayout.rosterWidth != width
                || voiceLayout.maxWidth != maxWidth || voiceLayout.revision != HudTextMetrics.revision()) {
            int widest = width;
            for (Speaker speaker : active) widest = Math.max(widest, mc.font.width(speaker.name()) + 61);
            int voiceWidth = Math.min(maxWidth, widest);
            String[] names = new String[active.size()];
            for (int i = 0; i < names.length; i++) names[i] = fit(mc.font, active.get(i).name(), voiceWidth - 61);
            voiceLayout = new VoiceLayout(snapshot, width, maxWidth, HudTextMetrics.revision(), voiceWidth, names);
        }
        int voiceWidth = voiceLayout.width;
        int voiceX = anchoredX(g.guiWidth(), voiceWidth, inset, mounted);
        int voiceY = y - 3;
        for (int i = active.size() - 1; i >= 0 && voiceY >= 54 + ROW; i--) {
            Speaker speaker = active.get(i);
            voiceY -= ROW;
            int color = voiceColor(speaker.channel());
            Integer squadNumber = ClientTacticalState.squadNumber(speaker.id());
            if (squadNumber == null) squadNumber = MatchScoreboardScreen.squadNumberFor(speaker.id());
            String badge = squadNumber == null ? "–" : Integer.toString(squadNumber);
            g.fill(voiceX, voiceY, voiceX + voiceWidth, voiceY + ROW - 1, UiTheme.HUD_SURFACE);
            if (squadNumber != null) drawSquadBadge(g, voiceX + 4, voiceY + 1, badge,
                squad != null && squad.displayId == squadNumber, 1);
            drawHead(g, mc, speaker.id(), voiceX + 19, voiceY + 2, 1f);
            drawRole(g, speaker.id(), ClientTacticalState.className(speaker.id()), voiceX + 30, voiceY + 1, color);
            g.drawString(mc.font, voiceLayout.names[i], voiceX + 43, voiceY + 2, color, true);
            drawSpeaker(g, voiceX + voiceWidth - 14, voiceY + 2, color);
        }
    }

    private static int anchoredX(int screenWidth, int width, int inset, boolean right) {
        return right ? screenWidth - inset - width : inset;
    }

    static void drawSquadBadge(GuiGraphics g, int x, int y, String number, boolean own, float opacity) {
        ResourceLocation texture = ResourceLocation.fromNamespaceAndPath("espetro",
            "textures/gui/overhead/" + (own ? "self_squad_leader.png" : "squad_leader.png"));
        g.setColor(1, 1, 1, opacity);
        g.blit(texture, x, y, 11, 11, 0, 0, 64, 64, 64, 64);
        g.setColor(1, 1, 1, 1);
        var font = Minecraft.getInstance().font;
        g.pose().pushPose();
        float scale = .72f;
        g.pose().translate(x + (11 - font.width(number) * scale) / 2f,
            y + (11 - font.lineHeight * scale) / 2f, 0);
        g.pose().scale(scale, scale, 1);
        g.drawString(font, number, 0, 0, UiTheme.alpha(0xFF0B140E, opacity), false);
        g.pose().popPose();
    }

    static void drawRosterStatus(GuiGraphics g, int state, int x, int y, float opacity) {
        if (state == 0) return;
        g.setColor(1, state == 2 ? .36f : 1, state == 2 ? .32f : 1, opacity);
        g.blit(ResourceLocation.fromNamespaceAndPath("espetro",
            "textures/gui/tactical/" + (state == 2 ? "revive" : "deaths") + ".png"),
            x, y, 8, 8, 0, 0, 8, 8, 8, 8);
        g.setColor(1, 1, 1, 1);
    }

    static void drawHead(GuiGraphics g, Minecraft mc, UUID player, int x, int y, float opacity) {
        var connection = mc.getConnection();
        var info = connection == null ? null : connection.getPlayerInfo(player);
        ResourceLocation skin = info == null ? DefaultPlayerSkin.getDefaultSkin(player) : info.getSkinLocation();
        g.setColor(1f, 1f, 1f, opacity);
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            PlayerFaceRenderer.draw(g, skin, x, y, 8, true, false);
        } finally {
            RenderSystem.disableBlend();
            UiPaint.tint(g, UiTheme.TEXTURE_WHITE);
        }
    }

    static void drawRole(GuiGraphics g, UUID player, String className, int x, int y, int color) {
        MatchStatsSyncPacket.Row stats = MatchScoreboardScreen.statsFor(player);
        ResourceLocation icon = stats == null ? null
            : RoleIconResources.resolveForScoreboard(stats.classIconImage, stats.classIcon, stats.classId);
        if (icon == null) icon = RoleIconResources.resolve(className);
        drawRoleIcon(g, icon, x, y, color);
    }

    static void drawRoleIcon(GuiGraphics g, ResourceLocation icon, int x, int y, int color) {
        if (icon != null) {
            UiPaint.tint(g, color);
            int size = RoleIconResources.TEXTURE_SIZE;
            try {
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                g.blit(icon, x, y, 10, 10, 0, 0, size, size, size, size);
            } finally {
                RenderSystem.disableBlend();
                UiPaint.tint(g, UiTheme.TEXTURE_WHITE);
            }
        } else {
            g.fill(x + 4, y + 1, x + 6, y + 9, color);
            g.fill(x + 2, y + 3, x + 8, y + 7, color);
        }
    }

    private static void drawSpeaker(GuiGraphics g, int x, int y, int color) {
        g.fill(x, y + 3, x + 3, y + 7, color);
        g.fill(x + 3, y + 2, x + 4, y + 8, color);
        g.fill(x + 4, y + 1, x + 5, y + 9, color);
        g.fill(x + 6, y + 3, x + 7, y + 7, color);
        g.fill(x + 8, y + 2, x + 9, y + 8, color);
    }

    private record RosterLayout(List<SquadMemberInfo> members, String heading, boolean expanded, int maxWidth,
                                InputConstants.Key key, KeyModifier modifier, int revision, int width,
                                String headingLabel, String hintLabel, String[] names) {}

    private record VoiceLayout(Speakers speakers, int rosterWidth, int maxWidth, int revision, int width, String[] names) {}

    private static RosterLayout rosterLayout(Font font, List<SquadMemberInfo> members, String heading, int maxWidth) {
        RosterLayout last = rosterLayout;
        if (last != null && last.members == members && last.heading.equals(heading) && last.expanded == expanded
                && last.maxWidth == maxWidth && last.key == TOGGLE.getKey() && last.modifier == TOGGLE.getKeyModifier()
                && last.revision == HudTextMetrics.revision()) return last;
        Component hint = Component.translatable(expanded ? "hud.espetro.squad.hide" : "hud.espetro.squad.show",
            TOGGLE.getTranslatedKeyMessage());
        int width = Math.max(52, font.width(hint) + 10);
        if (expanded) {
            width = Math.max(width, font.width(heading) + 25);
            for (SquadMemberInfo member : members) width = Math.max(width, font.width(member.playerName) + 39);
        }
        width = Math.min(Math.round(Math.min(width, PREVIOUS_MAX_ROSTER_WIDTH) * 1.5f), maxWidth);
        String[] names = new String[expanded ? members.size() : 0];
        for (int i = 0; i < names.length; i++) names[i] = fit(font, members.get(i).playerName, width - 50);
        return rosterLayout = new RosterLayout(members, heading, expanded, maxWidth, TOGGLE.getKey(),
            TOGGLE.getKeyModifier(), HudTextMetrics.revision(), width, fit(font, heading, width - 24),
            fit(font, hint.getString(), width - 10), names);
    }

    private static String fit(Font font, String text, int width) {
        int ellipsisWidth = font.width("…");
        if (width < ellipsisWidth) return "";
        return font.width(text) <= width ? text : font.plainSubstrByWidth(text, width - ellipsisWidth) + "…";
    }

    static void drawFireteamBar(GuiGraphics g, int x, int y, int height, int color,
                                boolean joinsPrevious, boolean joinsNext, float opacity) {
        if (color != 0) g.fill(x, y + (joinsPrevious ? 0 : 1), x + 2,
            y + height - (joinsNext ? 0 : 1), UiTheme.alpha(color, opacity));
    }

    static int fireteamColor(byte team) {
        return switch (team) {
            case 0 -> UiTheme.WORLD_POSITIVE;
            case 1 -> UiTheme.HUD_FIRETEAM_PURPLE;
            case 2 -> UiTheme.HUD_CYAN;
            default -> UiTheme.TRANSPARENT;
        };
    }

    private static int voiceColor(int channel) {
        return switch (channel) {
            case 1 -> UiTheme.WORLD_POSITIVE;
            case 2 -> UiTheme.WORLD_WARNING;
            default -> UiTheme.HUD_VOICE_BLUE;
        };
    }

    private static final java.lang.reflect.Method POINT_COMPASS = findPointCompass();
    private static java.lang.reflect.Method findPointCompass() {
        try {
            return Class.forName("com.example.espoints.client.MarkerCompass").getMethod("render",
                GuiGraphics.class,float.class,int.class,int.class,int.class);
        } catch (ReflectiveOperationException ignored) { return null; }
    }

    private static void drawCompass(GuiGraphics g, Minecraft mc, float partialTick) {
        float heading = Mth.positiveModulo(mc.player.getViewYRot(partialTick) + 180f, 360f);
        int center = g.guiWidth() / 2;
        int halfWidth = Math.min(128, Math.max(56, g.guiWidth() / 5));
        int y = g.guiHeight() - 26;
        if (compassRevision != HudTextMetrics.revision()) {
            for (int i = 0; i < bearings.length; i++) {
                bearings[i] = i + "°";
                bearingWidths[i] = mc.font.width(bearings[i]);
            }
            for (int i = 0; i < ticks.length; i++) {
                ticks[i] = i % 3 == 0 ? DIRECTIONS[i / 3] : Integer.toString(i * 15);
                tickWidths[i] = mc.font.width(ticks[i]);
            }
            compassRevision = HudTextMetrics.revision();
        }
        int bearing = Math.floorMod(Math.round(heading), 360);
        int bearingHalf = (bearingWidths[bearing] + 9) / 2;
        float scale = 0.5f * compassMultiplier;
        int bottom = y + 22;
        g.pose().pushPose();
        g.pose().translate(center, bottom, 0);
        g.pose().scale(scale, scale, 1f);
        g.pose().translate(-center, -bottom, 0);
        try {
            if (POINT_COMPASS != null) try {
                POINT_COMPASS.invoke(null,g,heading,center,halfWidth,y);
            } catch (ReflectiveOperationException ignored) {}
            int first = Mth.floor((heading - 60) / 15) * 15;
            for (int angle = first; angle <= heading + 60; angle += 15) {
                int x = center + Math.round((angle - heading) * halfWidth / 60);
                if (x < center - halfWidth || x >= center + halfWidth) continue;
                int azimuth = Math.floorMod(angle, 360);
                boolean cardinal = azimuth % 45 == 0;
                g.fill(x, y + (cardinal ? 3 : 6), x + 1, y + 10, UiTheme.WORLD_MUTED);
                int tick = azimuth / 15;
                int labelHalf = (tickWidths[tick] + 1) / 2;
                int distance = Math.abs(x - center);
                if (distance >= bearingHalf + labelHalf + 2 && distance + labelHalf < halfWidth) {
                    g.drawString(mc.font, ticks[tick], x - tickWidths[tick] / 2, y + 12, UiTheme.WORLD_MUTED, true);
                }
            }
            g.fill(center - 3, y + 1, center + 4, y + 3, UiTheme.WORLD_TEXT);
            g.fill(center - 2, y + 3, center + 3, y + 5, UiTheme.WORLD_TEXT);
            g.fill(center - 1, y + 5, center + 2, y + 7, UiTheme.WORLD_TEXT);
            g.fill(center, y + 7, center + 1, y + 9, UiTheme.WORLD_TEXT);
            g.drawString(mc.font, bearings[bearing], center - bearingWidths[bearing] / 2, y + 12, UiTheme.WORLD_TEXT, true);
        } finally {
            g.pose().popPose();
        }
    }
}
