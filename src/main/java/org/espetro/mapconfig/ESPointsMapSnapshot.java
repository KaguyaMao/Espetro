package org.espetro.mapconfig;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Frozen EsConfig/ snapshot for ESPoints: tactical map background + raw
 * CapturePoints.json. AAS/RAAS selection is performed by ESPoints itself
 * using {@link #objectiveSeed} and the on-disk EsConfig path.
 */
public final class ESPointsMapSnapshot {

    public static final String TACTICAL_MAP_FILE = "TacticalMap.json";
    public static final String CAPTURE_POINTS_FILE = "CapturePoints.json";
    public static final String MODE_AAS = "AAS";
    public static final String MODE_RAAS = "RAAS";
    public static final String MODE_SEED = "SEED";

    /** 允许的最大 BGR 单边尺寸 */
    private static final int MAX_BGR_SIDE = 30_000;
    /** 允许的最大 BGR 像素面积 */
    private static final long MAX_BGR_PIXELS = 100_000_000L;

    public final String tacticalMapJson;
    public final String capturePointsJson;
    public final String backgroundImage;
    public final String backgroundSha256;
    public final int backgroundWidth;
    public final int backgroundHeight;
    /** Configured mode ({@code AAS}/{@code RAAS}/{@code SEED}); lane is resolved by ESPoints. */
    public final String objectiveMode;
    /** Votable modes only ({@code AAS}/{@code RAAS}); {@code SEED} never enters the vote pool. */
    public final List<String> voteModes;
    /** All modes supported by this map's presets (including {@code SEED}). */
    public final List<String> supportedModes;
    /** Explicit preset filename (e.g. {@code seed_center.json}) for admin preset rounds, or empty. */
    public final String objectivePreset;
    public final String objectiveLane;
    public final long objectiveSeed;

    private final byte[] background;

    private ESPointsMapSnapshot(String tacticalMapJson, String capturePointsJson,
                                String backgroundImage, byte[] backgroundBytes,
                                PngMetadata pngMeta,
                                String objectiveMode, String objectivePreset, String objectiveLane,
                                long objectiveSeed, List<String> voteModes, List<String> supportedModes) {
        this.tacticalMapJson = tacticalMapJson;
        this.capturePointsJson = capturePointsJson;
        this.backgroundImage = backgroundImage;
        // All constructor callers own the byte array; public access returns a defensive copy.
        this.background = backgroundBytes == null ? new byte[0] : backgroundBytes;
        this.backgroundSha256 = pngMeta != null ? pngMeta.sha256 : "";
        this.backgroundWidth = pngMeta != null ? pngMeta.width : 0;
        this.backgroundHeight = pngMeta != null ? pngMeta.height : 0;
        this.objectiveMode = objectiveMode == null ? "" : objectiveMode;
        this.objectivePreset = objectivePreset == null ? "" : objectivePreset;
        this.objectiveLane = objectiveLane == null ? "" : objectiveLane;
        this.objectiveSeed = objectiveSeed;
        this.voteModes = List.copyOf(voteModes);
        this.supportedModes = List.copyOf(supportedModes);
    }

    public static ESPointsMapSnapshot load(Path esConfigDir) throws IOException {
        Path tacticalPath = esConfigDir.resolve(TACTICAL_MAP_FILE);
        if (!Files.isRegularFile(tacticalPath)) {
            throw new IOException("缺少 " + TACTICAL_MAP_FILE);
        }
        String tacticalJson = Files.readString(tacticalPath, StandardCharsets.UTF_8);
        JsonObject tacticalObj = JsonParser.parseString(tacticalJson).getAsJsonObject();

        String bgImage = "";
        if (tacticalObj.has("backgroundImage")) {
            bgImage = tacticalObj.get("backgroundImage").getAsString();
        }

        // 安全校验：背景图路径不得包含 ".." 或绝对路径
        if (!bgImage.isEmpty()) {
            if (bgImage.contains("..") || bgImage.contains("\\") || bgImage.startsWith("/")) {
                throw new IOException("backgroundImage 必须是安全相对路径，禁止 \"..\" 或绝对路径");
            }
        }

        Path capturePath = esConfigDir.resolve(CAPTURE_POINTS_FILE);
        boolean hasLegacy = Files.isRegularFile(capturePath);
        String captureJson = hasLegacy ? Files.readString(capturePath, StandardCharsets.UTF_8) : "{}";
        JsonObject legacy = JsonParser.parseString(captureJson).getAsJsonObject();
        String configuredMode = readConfiguredMode(legacy);
        Path gameFile = esConfigDir.resolve("game.json");
        if (Files.isRegularFile(gameFile)) {
            JsonObject game = JsonParser.parseString(Files.readString(gameFile)).getAsJsonObject();
            if (game.has("game") && game.get("game").isJsonObject()) game = game.getAsJsonObject("game");
            if (game.has("objectiveMode")) configuredMode = readConfiguredMode(game);
        }
        Set<String> supported = new TreeSet<>();
        if (hasLegacy) {
            boolean tagged = legacy.has("objectiveMode") || legacy.has("raasFrontline") || legacy.has("raasSymmetric");
            String legacyMode = tagged || legacy.has("raas") || legacy.has("seed")
                ? readConfiguredMode(legacy) : configuredMode;
            if (hasPointData(legacy, legacyMode)) supported.add(legacyMode);
            if (legacy.has("raas") && hasPointData(legacy, MODE_RAAS) && !MODE_SEED.equals(legacyMode)) {
                supported.add(MODE_RAAS);
            }
        }
        Path presets = esConfigDir.resolveSibling("Points");
        if (Files.isDirectory(presets)) {
            try (var files = Files.newDirectoryStream(presets, "*.json")) {
                for (Path file : files) {
                    try {
                        JsonObject preset = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                        if (preset.has("modes") && preset.get("modes").isJsonArray()) {
                            for (var mode : preset.getAsJsonArray("modes")) {
                                if (!mode.isJsonPrimitive()) continue;
                                String name = mode.getAsString().trim().toUpperCase(Locale.ROOT);
                                if (isKnownMode(name) && hasPointData(preset, name)) supported.add(name);
                            }
                        } else {
                            String mode = readConfiguredMode(preset);
                            if (MODE_SEED.equals(mode) && hasPointData(preset, MODE_SEED)) {
                                supported.add(MODE_SEED);
                            } else {
                                if ((preset.has("raas") || MODE_RAAS.equals(mode)) && hasPointData(preset, MODE_RAAS)) {
                                    supported.add(MODE_RAAS);
                                }
                                if (hasPointData(preset, MODE_AAS) && !MODE_RAAS.equals(mode)) {
                                    supported.add(MODE_AAS);
                                }
                            }
                        }
                    } catch (RuntimeException invalid) {
                        org.espetro.Espetro.LOGGER.warn("跳过无法读取的据点预设 {}", file, invalid);
                    }
                }
            }
        }
        if (supported.isEmpty()) throw new IOException("缺少 CapturePoints.json 或可用的 Points/*.json");
        // 火力侦察（SEED）不进入票池
        List<String> votable = supported.stream().filter(m -> !MODE_SEED.equals(m)).toList();
        if (!supported.contains(configuredMode)) {
            configuredMode = !votable.isEmpty() ? votable.get(0) : supported.iterator().next();
        }

        byte[] bgBytes = null;
        PngMetadata pngMeta = null;
        if (!bgImage.isEmpty()) {
            Path bgPath = esConfigDir.resolve(bgImage);
            if (!Files.isRegularFile(bgPath)) {
                throw new IOException("背景图文件不存在: " + bgImage);
            }
            bgBytes = Files.readAllBytes(bgPath);
            pngMeta = validatePng(bgBytes, bgPath.getFileName().toString());
        }

        return new ESPointsMapSnapshot(tacticalJson, captureJson, bgImage, bgBytes,
            pngMeta, configuredMode, "", "", 0L, votable, List.copyOf(supported));
    }

    /**
     * Stamps the per-round seed. CapturePoints selection is performed by ESPoints
     * from {@code EsConfig/CapturePoints.json} using this seed.
     */
    public ESPointsMapSnapshot forRound(long seed) {
        return forPreset(objectiveMode, objectivePreset, objectiveLane, seed);
    }

    ESPointsMapSnapshot forMode(String mode, long seed) {
        return forPreset(mode, "", "", seed);
    }

    public ESPointsMapSnapshot forPreset(String mode, String presetFile, String laneId, long seed) {
        PngMetadata pngMeta = hasBackground()
            ? new PngMetadata(backgroundWidth, backgroundHeight, backgroundSha256)
            : null;
        return new ESPointsMapSnapshot(
            tacticalMapJson,
            capturePointsJson,
            backgroundImage,
            background,
            pngMeta,
            mode,
            presetFile,
            laneId,
            seed,
            voteModes,
            supportedModes
        );
    }

    public static boolean isKnownMode(String mode) {
        return MODE_AAS.equals(mode) || MODE_RAAS.equals(mode) || MODE_SEED.equals(mode);
    }

    public static boolean hasPointData(JsonObject root, String mode) {
        if ((MODE_RAAS.equals(mode) || MODE_SEED.equals(mode))
            && root.has("raas") && root.get("raas").isJsonObject()) {
            JsonObject raas = root.getAsJsonObject("raas");
            return nonEmpty(raas, "points") && nonEmpty(raas, "lanes");
        }
        if (MODE_SEED.equals(mode) && root.has("seed") && root.get("seed").isJsonObject()) {
            JsonObject seedObj = root.getAsJsonObject("seed");
            if (nonEmpty(seedObj, "points") && nonEmpty(seedObj, "lanes")) {
                return true;
            }
        }
        return nonEmpty(root, "plannedPoints") || nonEmpty(root, "points") || nonEmpty(root, "capturePoints");
    }

    private static boolean nonEmpty(JsonObject root, String key) {
        var value = root.get(key);
        return value != null && (value.isJsonArray() && value.getAsJsonArray().size() > 0
            || value.isJsonObject() && value.getAsJsonObject().size() > 0);
    }

    public static String readConfiguredMode(JsonObject captureObj) {
        if (!captureObj.has("objectiveMode")) {
            if (captureObj.has("seed") && captureObj.get("seed").isJsonObject()) {
                return MODE_SEED;
            }
            if (captureObj.has("raasFrontline") && captureObj.get("raasFrontline").getAsBoolean()
                || captureObj.has("raasSymmetric") && captureObj.get("raasSymmetric").getAsBoolean()
                || captureObj.has("raas") && !hasPointData(captureObj, MODE_AAS)) return MODE_RAAS;
            return MODE_AAS;
        }
        String raw = captureObj.get("objectiveMode").getAsString().trim().toUpperCase(Locale.ROOT);
        if (MODE_RAAS.equals(raw)) {
            return MODE_RAAS;
        }
        if (MODE_SEED.equals(raw)) {
            return MODE_SEED;
        }
        if (MODE_AAS.equals(raw) || raw.isEmpty()) {
            return MODE_AAS;
        }
        // RANDOM 已废弃：配置应只写 AAS/RAAS/SEED
        throw new IllegalArgumentException(
            "objectiveMode 只能是 AAS、RAAS 或 SEED（已移除 RANDOM）: " + raw);
    }

    public boolean hasBackground() {
        return !backgroundImage.isEmpty() && background.length > 0;
    }

    /** 返回背景图字节数据的防御性拷贝。 */
    public byte[] backgroundBytes() {
        byte[] copy = new byte[background.length];
        System.arraycopy(background, 0, copy, 0, background.length);
        return copy;
    }

    private static PngMetadata validatePng(byte[] data, String fileName) throws IOException {
        if (data.length < 24) {
            throw new IOException(fileName + " 不是有效的 PNG 文件（数据太短）");
        }
        // PNG 签名
        byte[] signature = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        for (int i = 0; i < 8; i++) {
            if (data[i] != signature[i]) {
                throw new IOException(fileName + " 不是有效的 PNG 文件（签名不匹配）");
            }
        }
        // IHDR 在偏移 16 处：宽(4) 高(4)
        int width = readInt(data, 16);
        int height = readInt(data, 20);
        if (width <= 0 || height <= 0) {
            throw new IOException(fileName + " 的 PNG 尺寸无效 (" + width + "x" + height + ")");
        }
        if (width > MAX_BGR_SIDE || height > MAX_BGR_SIDE) {
            throw new IOException(fileName + " 的 PNG 单边最多 " + MAX_BGR_SIDE
                + " 像素，实际 " + Math.max(width, height));
        }
        long pixels = (long) width * (long) height;
        if (pixels > MAX_BGR_PIXELS) {
            throw new IOException(fileName + " 的 PNG 像素数超限 (" + pixels + " > " + MAX_BGR_PIXELS + ")");
        }

        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(data);
            String sha256 = HexFormat.of().formatHex(hash);
            return new PngMetadata(width, height, sha256);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 不可用", e);
        }
    }

    private static int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24)
            | ((data[offset + 1] & 0xFF) << 16)
            | ((data[offset + 2] & 0xFF) << 8)
            | (data[offset + 3] & 0xFF);
    }

    private record PngMetadata(int width, int height, String sha256) {}
}
