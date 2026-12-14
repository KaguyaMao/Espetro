package org.espetro.network;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.espetro.mapconfig.ActiveMapConfig;
import org.espetro.mapconfig.BattlefieldContext;
import org.espetro.team.ClassSelectManager;
import org.espetro.team.FactionDataLoader;
import org.espetro.team.FactionDataProvider;
import org.espetro.team.GamePhase;
import org.espetro.team.GameStateManager;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Lightweight Espetro match summary embedded into Minecraft's Server List Ping (SLP) JSON
 * under the {@code "espetro"} key. Vanilla clients ignore unknown fields safely.
 */
public record EspetroServerStatus(
    int version,
    boolean lobbyWaiting,
    String phase,
    String mapFolder,
    String mapDisplayName,
    String objectiveMode,
    int elapsedSeconds,
    @Nullable FactionInfo factionA,
    @Nullable FactionInfo factionB,
    long receivedAtMs
) {
    public static final int FORMAT_VERSION = 1;
    public static final String JSON_KEY = "espetro";

    public record FactionInfo(String id, String name, String flagImage) {
        public JsonObject toJson() {
            JsonObject obj = new JsonObject();
            obj.addProperty("id", id == null ? "" : id);
            obj.addProperty("name", name == null ? "" : name);
            obj.addProperty("flag", flagImage == null ? "" : flagImage);
            return obj;
        }

        @Nullable
        public static FactionInfo fromJson(@Nullable JsonElement el) {
            if (el == null || !el.isJsonObject()) return null;
            JsonObject obj = el.getAsJsonObject();
            String id = readString(obj, "id");
            String name = readString(obj, "name");
            String flag = readString(obj, "flag");
            if (id.isEmpty() && name.isEmpty() && flag.isEmpty()) return null;
            return new FactionInfo(id, name.isEmpty() ? id : name, flag);
        }
    }

    public int currentElapsedSeconds(long nowMs) {
        if (lobbyWaiting) return 0;
        long deltaSec = Math.max(0L, (nowMs - receivedAtMs) / 1000L);
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, elapsedSeconds) + deltaSec);
    }

    public JsonObject toJson() {
        JsonObject obj = new JsonObject();
        obj.addProperty("v", version);
        obj.addProperty("lobby", lobbyWaiting);
        obj.addProperty("phase", phase == null ? "" : phase);
        obj.addProperty("mapFolder", mapFolder == null ? "" : mapFolder);
        obj.addProperty("mapName", mapDisplayName == null ? "" : mapDisplayName);
        obj.addProperty("mode", objectiveMode == null ? "" : objectiveMode);
        obj.addProperty("elapsed", Math.max(0, elapsedSeconds));
        if (factionA != null) obj.add("factionA", factionA.toJson());
        if (factionB != null) obj.add("factionB", factionB.toJson());
        return obj;
    }

    @Nullable
    public static EspetroServerStatus fromJson(@Nullable JsonElement el, long nowMs) {
        if (el == null || !el.isJsonObject()) return null;
        JsonObject obj = el.getAsJsonObject();
        int v = obj.has("v") && obj.get("v").isJsonPrimitive() ? obj.get("v").getAsInt() : FORMAT_VERSION;
        boolean lobby = obj.has("lobby") && obj.get("lobby").isJsonPrimitive() && obj.get("lobby").getAsBoolean();
        String phase = readString(obj, "phase");
        String mapFolder = readString(obj, "mapFolder");
        String mapName = readString(obj, "mapName");
        String mode = readString(obj, "mode");
        int elapsed = obj.has("elapsed") && obj.get("elapsed").isJsonPrimitive()
            ? Math.max(0, obj.get("elapsed").getAsInt()) : 0;
        FactionInfo fA = FactionInfo.fromJson(obj.get("factionA"));
        FactionInfo fB = FactionInfo.fromJson(obj.get("factionB"));
        return new EspetroServerStatus(v, lobby, phase, mapFolder,
            mapName.isEmpty() ? mapFolder : mapName, mode, elapsed, fA, fB, nowMs);
    }

    /** Captures live server status for SLP responses; never throws. */
    public static EspetroServerStatus captureServerLive() {
        long now = System.currentTimeMillis();
        try {
            GameStateManager gsm = GameStateManager.getInstance();
            GamePhase phase = gsm != null ? gsm.getCurrentPhase() : GamePhase.LOBBY;
            boolean activeMatch = phase == GamePhase.DEPLOYING || phase == GamePhase.BATTLE;
            if (!activeMatch) {
                return new EspetroServerStatus(
                    FORMAT_VERSION, true, phase.name(), "", "主城大厅", "LOBBY", 0, null, null, now);
            }
            ActiveMapConfig map = BattlefieldContext.getOrNull();
            String mapFolder = map != null && map.mapFolder != null ? map.mapFolder : "";
            String mapName = map != null && map.displayName != null && !map.displayName.isBlank()
                ? map.displayName : mapFolder;
            String mode = BattlefieldContext.getObjectiveMode();
            if (mode == null || mode.isBlank()) {
                mode = "RAAS";
            }
            int elapsed = gsm.getMatchElapsedSeconds();
            ClassSelectManager csm = ClassSelectManager.getInstance();
            FactionInfo fA = resolveFactionInfo(csm != null ? csm.getFinalAttackClass() : null);
            FactionInfo fB = resolveFactionInfo(csm != null ? csm.getFinalDefendClass() : null);
            return new EspetroServerStatus(
                FORMAT_VERSION, false, phase.name(), mapFolder, mapName,
                mode.trim().toUpperCase(Locale.ROOT), elapsed, fA, fB, now);
        } catch (Throwable ignored) {
            return new EspetroServerStatus(
                FORMAT_VERSION, true, GamePhase.LOBBY.name(), "", "主城大厅", "LOBBY", 0, null, null, now);
        }
    }

    @Nullable
    private static FactionInfo resolveFactionInfo(@Nullable String factionId) {
        if (factionId == null || factionId.isBlank()) return null;
        try {
            FactionDataLoader loader = FactionDataProvider.getOrCreateLoader();
            FactionDataLoader.FactionData data = loader != null ? loader.getFaction(factionId) : null;
            if (data == null) {
                return new FactionInfo(factionId, factionId, "");
            }
            // 优先使用编制 JSON 中 "faction" -> "name" 的详细编制名称，旗帜严格引用 "flag_image"
            String display = firstNonBlank(data.name, data.showName, factionId);
            String flag = data.flagImage == null ? "" : data.flagImage.trim();
            return new FactionInfo(factionId, display, flag);
        } catch (Throwable ignored) {
            return new FactionInfo(factionId, factionId, "");
        }
    }

    public static String formatElapsed(int totalSeconds) {
        int clamped = Math.max(0, totalSeconds);
        int hours = clamped / 3600;
        int minutes = (clamped % 3600) / 60;
        int seconds = clamped % 60;
        if (hours > 0) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.ROOT, "%02d:%02d", minutes, seconds);
    }

    public static String formatModeLabel(@Nullable String mode) {
        if (mode == null || mode.isBlank()) return "未知模式";
        return switch (mode.trim().toUpperCase(Locale.ROOT)) {
            case "RAAS" -> "RAAS 随机推进";
            case "AAS" -> "AAS 攻防模式";
            case "SEED" -> "SEED 火力侦察";
            case "LOBBY" -> "主城等待";
            default -> mode.trim().toUpperCase(Locale.ROOT);
        };
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return "";
    }

    private static String readString(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) return "";
        String value = obj.get(key).getAsString();
        return value == null ? "" : value.trim();
    }
}
