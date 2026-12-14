package org.espetro.mapconfig;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.espetro.Espetro;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * 解析地图点位序列（{@code Points/*.json} 与旧版 {@code EsConfig/CapturePoints.json}），
 * 供管理预设战局（{@code /espetro situationset}）和火力侦察（{@code SEED}）独立主基地配置使用。
 */
public final class SituationPresetResolver {

    public record ResolvedPreset(
        String mode,
        String presetFile,
        String laneId,
        @Nullable SpawnPointsSnapshot spawnPointsOverride,
        @Nullable MainBaseRestrictedZoneConfig restrictedZoneOverride,
        @Nullable MainBaseInvulnerabilityZoneConfig invulnerabilityOverride,
        String displayLabel
    ) {
        public ResolvedPreset(
            String mode,
            String presetFile,
            String laneId,
            @Nullable SpawnPointsSnapshot spawnPointsOverride,
            @Nullable MainBaseRestrictedZoneConfig restrictedZoneOverride,
            String displayLabel
        ) {
            this(mode, presetFile, laneId, spawnPointsOverride, restrictedZoneOverride, null, displayLabel);
        }

        public ResolvedPreset(
            String mode,
            String presetFile,
            String laneId,
            @Nullable SpawnPointsSnapshot spawnPointsOverride,
            String displayLabel
        ) {
            this(mode, presetFile, laneId, spawnPointsOverride, null, null, displayLabel);
        }
    }

    public record Suggestion(String token, String tooltip) {
    }

    private record PresetFile(
        String fileName,
        String stem,
        Path path,
        JsonObject root,
        List<String> modes,
        List<String> laneIds
    ) {
    }

    private SituationPresetResolver() {
    }

    /**
     * 按管理员输入的点位序列标识解析具体模式、预设文件、可选路线与 SEED 独立主基地。
     *
     * <p>支持格式：
     * <ul>
     *   <li>{@code <预设名>} 或 {@code <预设名>.json}（如 {@code seed_center}）</li>
     *   <li>{@code <预设名>:<路线ID>}（如 {@code raas_valley:north_route}）</li>
     *   <li>{@code <模式>:<预设名>} / {@code <预设名>@<模式>}（多模式共用预设时指定模式）</li>
     *   <li>{@code <模式>:<预设名>:<路线ID>}</li>
     *   <li>{@code CapturePoints} / {@code default}（旧版 CapturePoints.json）</li>
     *   <li>{@code AAS} / {@code RAAS} / {@code SEED}（按模式从池内抽取）</li>
     * </ul>
     */
    public static ResolvedPreset resolve(ActiveMapConfig map, String rawSpec) {
        if (map == null || !map.usable || map.esConfigDir == null) {
            throw new IllegalArgumentException("地图不可用");
        }
        String spec = rawSpec == null ? "" : rawSpec.trim();
        if (spec.isEmpty()) {
            throw new IllegalArgumentException("点位序列不能为空");
        }

        List<PresetFile> files = scanPresets(map);
        PresetFile legacy = loadLegacy(map);

        // 1. 优先直接按预设文件名匹配（支持不带 .json 或带 .json）
        PresetFile direct = findByName(files, spec);
        if (direct != null) {
            String mode = primaryMode(direct, null);
            return buildResolved(map, direct, mode, "");
        }

        // 2. 支持 preset@MODE 写法
        int atIdx = spec.indexOf('@');
        if (atIdx > 0 && atIdx < spec.length() - 1) {
            String left = spec.substring(0, atIdx).trim();
            String explicitMode = normalizeModeOrNull(spec.substring(atIdx + 1).trim());
            if (explicitMode != null) {
                return resolveWithModeAndOptionalLane(map, files, legacy, explicitMode, left);
            }
        }

        // 3. 支持 MODE:preset / MODE:preset:lane / preset:lane 写法
        if (spec.contains(":")) {
            String[] parts = spec.split(":", -1);
            if (parts.length == 2) {
                String firstMode = normalizeModeOrNull(parts[0]);
                if (firstMode != null) {
                    return resolveWithModeAndOptionalLane(map, files, legacy, firstMode, parts[1].trim());
                }
                String secondMode = normalizeModeOrNull(parts[1]);
                PresetFile target = findPresetOrLegacy(files, legacy, parts[0].trim());
                if (target != null) {
                    if (secondMode != null && target.modes.contains(secondMode)) {
                        return buildResolved(map, target, secondMode, "");
                    }
                    String laneId = parts[1].trim();
                    String mode = modeForLane(target, null);
                    validateLane(target, laneId);
                    return buildResolved(map, target, mode, laneId);
                }
            } else if (parts.length == 3) {
                String firstMode = normalizeModeOrNull(parts[0]);
                if (firstMode != null) {
                    PresetFile target = findPresetOrLegacy(files, legacy, parts[1].trim());
                    if (target != null) {
                        if (!target.modes.contains(firstMode)) {
                            throw new IllegalArgumentException(
                                "点位序列 " + target.stem + " 不支持模式 " + firstMode
                                    + "（支持：" + String.join("/", target.modes) + "）");
                        }
                        String laneId = parts[2].trim();
                        validateLane(target, laneId);
                        return buildResolved(map, target, firstMode, laneId);
                    }
                }
            }
        }

        // 4. 旧版 CapturePoints.json
        if (legacy != null && isLegacyToken(spec)) {
            String mode = primaryMode(legacy, null);
            return buildResolved(map, legacy, mode, "");
        }

        // 5. 纯模式名（AAS / RAAS / SEED）
        String modeOnly = normalizeModeOrNull(spec);
        if (modeOnly != null) {
            if (map.esPoints != null && map.esPoints.supportedModes.contains(modeOnly)) {
                return new ResolvedPreset(modeOnly, "", "", null, modeOnly + " (随机预设)");
            }
            throw new IllegalArgumentException("地图 " + map.displayName + " 不支持模式 " + modeOnly);
        }

        List<String> available = listSummaryNames(files, legacy);
        throw new IllegalArgumentException(
            "找不到点位序列 \"" + spec + "\"（地图 " + map.displayName + " 可用："
                + (available.isEmpty() ? "无" : String.join(", ", available)) + "）");
    }

    /**
     * 为 SEED 模式按本局种子解析实际命中的预设与独立主基地覆盖（与 ESPoints 抽点规则一致）。
     */
    @Nullable
    public static ResolvedPreset resolveSeedRoundPreset(ActiveMapConfig map, long seed) {
        if (map == null || !map.usable || map.esConfigDir == null) {
            return null;
        }
        List<PresetFile> files = scanPresets(map);
        List<PresetFile> seedCandidates = new ArrayList<>();
        for (PresetFile file : files) {
            if (file.modes.contains(ESPointsMapSnapshot.MODE_SEED)) {
                seedCandidates.add(file);
            }
        }
        if (!seedCandidates.isEmpty()) {
            seedCandidates.sort(Comparator.comparing(f -> f.fileName));
            PresetFile chosen = seedCandidates.get(new Random(seed).nextInt(seedCandidates.size()));
            return buildResolved(map, chosen, ESPointsMapSnapshot.MODE_SEED, "");
        }
        PresetFile legacy = loadLegacy(map);
        if (legacy != null && legacy.modes.contains(ESPointsMapSnapshot.MODE_SEED)) {
            return buildResolved(map, legacy, ESPointsMapSnapshot.MODE_SEED, "");
        }
        return null;
    }

    /**
     * 为命令补全生成指定地图的全部可用点位序列建议。
     */
    public static List<Suggestion> suggestSequences(ActiveMapConfig map) {
        if (map == null || !map.usable || map.esConfigDir == null) {
            return List.of();
        }
        List<Suggestion> suggestions = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        List<PresetFile> files = scanPresets(map);
        for (PresetFile file : files) {
            if (file.modes.size() == 1) {
                String mode = file.modes.get(0);
                addSuggestion(suggestions, seen, file.stem, "[" + mode + "] " + file.fileName);
                if (file.laneIds.size() > 1) {
                    for (String lane : file.laneIds) {
                        addSuggestion(suggestions, seen, file.stem + ":" + lane,
                            "[" + mode + "] " + file.stem + " 路线 " + lane);
                    }
                }
            } else {
                addSuggestion(suggestions, seen, file.stem,
                    "[" + String.join("/", file.modes) + "] " + file.fileName);
                for (String mode : file.modes) {
                    addSuggestion(suggestions, seen, mode + ":" + file.stem,
                        "[" + mode + "] " + file.fileName);
                }
            }
        }
        PresetFile legacy = loadLegacy(map);
        if (legacy != null) {
            addSuggestion(suggestions, seen, "CapturePoints",
                "[" + String.join("/", legacy.modes) + "] EsConfig/CapturePoints.json");
        }
        return suggestions;
    }

    /** 为 Brigadier StringArgumentType.string() 自动决定是否需要加双引号。 */
    public static String formatBrigadierString(String value) {
        if (value == null || value.isEmpty()) {
            return "\"\"";
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean unquotedOk = (c >= '0' && c <= '9')
                || (c >= 'A' && c <= 'Z')
                || (c >= 'a' && c <= 'z')
                || c == '_' || c == '-' || c == '.' || c == '+';
            if (!unquotedOk) {
                return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
            }
        }
        return value;
    }

    private static void addSuggestion(List<Suggestion> out, Set<String> seen, String raw, String tooltip) {
        String formatted = formatBrigadierString(raw);
        if (seen.add(formatted)) {
            out.add(new Suggestion(formatted, tooltip));
        }
    }

    private static ResolvedPreset resolveWithModeAndOptionalLane(
        ActiveMapConfig map, List<PresetFile> files, @Nullable PresetFile legacy,
        String explicitMode, String targetSpec
    ) {
        String presetToken = targetSpec;
        String laneId = "";
        int colon = targetSpec.indexOf(':');
        if (colon >= 0) {
            presetToken = targetSpec.substring(0, colon).trim();
            laneId = targetSpec.substring(colon + 1).trim();
        }
        PresetFile target = findPresetOrLegacy(files, legacy, presetToken);
        if (target == null) {
            throw new IllegalArgumentException("找不到点位序列 \"" + presetToken + "\"");
        }
        if (!target.modes.contains(explicitMode)) {
            throw new IllegalArgumentException(
                "点位序列 " + target.stem + " 不支持模式 " + explicitMode
                    + "（支持：" + String.join("/", target.modes) + "）");
        }
        if (!laneId.isEmpty()) {
            validateLane(target, laneId);
        }
        return buildResolved(map, target, explicitMode, laneId);
    }

    private static ResolvedPreset buildResolved(
        ActiveMapConfig map, PresetFile file, String mode, String laneId
    ) {
        if (!ESPointsMapSnapshot.hasPointData(file.root, mode)) {
            throw new IllegalArgumentException("点位序列 " + file.fileName + " 缺少适用于 " + mode + " 的据点数据");
        }
        SpawnPointsSnapshot override = null;
        MainBaseRestrictedZoneConfig zoneOverride = null;
        MainBaseInvulnerabilityZoneConfig invulnerabilityOverride = null;
        if (ESPointsMapSnapshot.MODE_SEED.equals(mode)) {
            override = SpawnPointsSnapshot.parseOptionalOverride(file.root, map.spawnPoints);
            MainBaseRestrictedZoneConfig mapZone = map.game != null
                ? map.game.mainBaseRestrictedZone : MainBaseRestrictedZoneConfig.defaults();
            zoneOverride = MainBaseRestrictedZoneConfig.parseOptionalOverride(file.root, mapZone);
            double mapInvulnerabilityRadius = map.game != null
                ? map.game.mainBaseInvulnerabilityRadius
                : MainBaseInvulnerabilityZoneConfig.DEFAULT_RADIUS;
            invulnerabilityOverride = MainBaseInvulnerabilityZoneConfig.parseOptionalOverride(
                file.root, mapInvulnerabilityRadius);
        }
        String label = laneId.isEmpty() ? file.stem : (file.stem + ":" + laneId);
        return new ResolvedPreset(mode, file.fileName, laneId, override, zoneOverride,
            invulnerabilityOverride, label);
    }

    private static void validateLane(PresetFile target, String laneId) {
        if (laneId.isEmpty()) {
            return;
        }
        if (target.laneIds.isEmpty()) {
            throw new IllegalArgumentException("点位序列 " + target.stem + " 不包含可选路线（lanes）");
        }
        if (!target.laneIds.contains(laneId)) {
            throw new IllegalArgumentException(
                "点位序列 " + target.stem + " 不存在路线 \"" + laneId + "\"（可用："
                    + String.join(", ", target.laneIds) + "）");
        }
    }

    private static String modeForLane(PresetFile target, @Nullable String preferred) {
        if (preferred != null && target.modes.contains(preferred)) {
            return preferred;
        }
        if (target.modes.contains(ESPointsMapSnapshot.MODE_SEED)) {
            return ESPointsMapSnapshot.MODE_SEED;
        }
        if (target.modes.contains(ESPointsMapSnapshot.MODE_RAAS)) {
            return ESPointsMapSnapshot.MODE_RAAS;
        }
        return target.modes.get(0);
    }

    private static String primaryMode(PresetFile file, @Nullable String preferred) {
        if (preferred != null && file.modes.contains(preferred)) {
            return preferred;
        }
        return file.modes.get(0);
    }

    @Nullable
    private static PresetFile findPresetOrLegacy(
        List<PresetFile> files, @Nullable PresetFile legacy, String token
    ) {
        PresetFile found = findByName(files, token);
        if (found != null) {
            return found;
        }
        if (legacy != null && isLegacyToken(token)) {
            return legacy;
        }
        return null;
    }

    @Nullable
    private static PresetFile findByName(List<PresetFile> files, String token) {
        String trimmed = token == null ? "" : token.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String withoutExt = trimmed.toLowerCase(Locale.ROOT).endsWith(".json")
            ? trimmed.substring(0, trimmed.length() - 5) : trimmed;
        for (PresetFile file : files) {
            if (file.fileName.equals(trimmed) || file.stem.equals(withoutExt)) {
                return file;
            }
        }
        PresetFile ciMatch = null;
        for (PresetFile file : files) {
            if (file.fileName.equalsIgnoreCase(trimmed) || file.stem.equalsIgnoreCase(withoutExt)) {
                if (ciMatch != null) {
                    return null; // 大小写不唯一，避免误选
                }
                ciMatch = file;
            }
        }
        return ciMatch;
    }

    private static boolean isLegacyToken(String token) {
        return "CapturePoints".equalsIgnoreCase(token)
            || ESPointsMapSnapshot.CAPTURE_POINTS_FILE.equalsIgnoreCase(token)
            || "default".equalsIgnoreCase(token);
    }

    @Nullable
    private static String normalizeModeOrNull(String raw) {
        if (raw == null) {
            return null;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        return ESPointsMapSnapshot.isKnownMode(upper) ? upper : null;
    }

    private static List<PresetFile> scanPresets(ActiveMapConfig map) {
        List<PresetFile> result = new ArrayList<>();
        Path pointsDir = map.esConfigDir.resolveSibling("Points");
        if (!Files.isDirectory(pointsDir)) {
            return result;
        }
        try (var stream = Files.list(pointsDir)) {
            List<Path> paths = stream
                .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json"))
                .filter(Files::isRegularFile)
                .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                .toList();
            for (Path path : paths) {
                PresetFile parsed = readPresetFile(path, null);
                if (parsed != null) {
                    result.add(parsed);
                }
            }
        } catch (IOException e) {
            Espetro.LOGGER.warn("扫描地图 {} 的 Points 目录失败: {}", map.mapFolder, e.getMessage());
        }
        return result;
    }

    @Nullable
    private static PresetFile loadLegacy(ActiveMapConfig map) {
        Path legacyPath = map.esConfigDir.resolve(ESPointsMapSnapshot.CAPTURE_POINTS_FILE);
        if (!Files.isRegularFile(legacyPath)) {
            return null;
        }
        String fallbackMode = map.esPoints != null && !map.esPoints.objectiveMode.isBlank()
            ? map.esPoints.objectiveMode : ESPointsMapSnapshot.MODE_AAS;
        return readPresetFile(legacyPath, fallbackMode);
    }

    @Nullable
    private static PresetFile readPresetFile(Path path, @Nullable String fallbackMode) {
        try {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(content).getAsJsonObject();
            List<String> modes = extractModes(root, fallbackMode);
            if (modes.isEmpty()) {
                return null;
            }
            String fileName = path.getFileName().toString();
            String stem = fileName.toLowerCase(Locale.ROOT).endsWith(".json")
                ? fileName.substring(0, fileName.length() - 5) : fileName;
            List<String> lanes = extractLaneIds(root);
            return new PresetFile(fileName, stem, path, root, modes, lanes);
        } catch (Exception e) {
            Espetro.LOGGER.warn("读取点位预设 {} 失败: {}", path, e.getMessage());
            return null;
        }
    }

    private static List<String> extractModes(JsonObject root, @Nullable String fallbackMode) {
        List<String> modes = new ArrayList<>();
        if (root.has("modes") && root.get("modes").isJsonArray()) {
            for (JsonElement element : root.getAsJsonArray("modes")) {
                if (!element.isJsonPrimitive()) continue;
                String name = element.getAsString().trim().toUpperCase(Locale.ROOT);
                if (ESPointsMapSnapshot.isKnownMode(name)
                    && ESPointsMapSnapshot.hasPointData(root, name)
                    && !modes.contains(name)) {
                    modes.add(name);
                }
            }
            return modes;
        }
        boolean tagged = root.has("objectiveMode") || root.has("raasFrontline")
            || root.has("raasSymmetric") || root.has("raas") || root.has("seed");
        String inferred = tagged
            ? ESPointsMapSnapshot.readConfiguredMode(root)
            : (fallbackMode != null && ESPointsMapSnapshot.isKnownMode(fallbackMode)
                ? fallbackMode : ESPointsMapSnapshot.MODE_AAS);
        if (ESPointsMapSnapshot.MODE_SEED.equals(inferred)) {
            if (ESPointsMapSnapshot.hasPointData(root, ESPointsMapSnapshot.MODE_SEED)) {
                modes.add(ESPointsMapSnapshot.MODE_SEED);
            }
            return modes;
        }
        if ((root.has("raas") || ESPointsMapSnapshot.MODE_RAAS.equals(inferred))
            && ESPointsMapSnapshot.hasPointData(root, ESPointsMapSnapshot.MODE_RAAS)) {
            modes.add(ESPointsMapSnapshot.MODE_RAAS);
        }
        if (ESPointsMapSnapshot.hasPointData(root, ESPointsMapSnapshot.MODE_AAS)
            && !ESPointsMapSnapshot.MODE_RAAS.equals(inferred)) {
            modes.add(ESPointsMapSnapshot.MODE_AAS);
        }
        return modes;
    }

    private static List<String> extractLaneIds(JsonObject root) {
        List<String> laneIds = new ArrayList<>();
        JsonObject routeRoot = null;
        if (root.has("raas") && root.get("raas").isJsonObject()) {
            routeRoot = root.getAsJsonObject("raas");
        } else if (root.has("seed") && root.get("seed").isJsonObject()) {
            routeRoot = root.getAsJsonObject("seed");
        }
        if (routeRoot == null || !routeRoot.has("lanes") || !routeRoot.get("lanes").isJsonArray()) {
            return laneIds;
        }
        JsonArray lanes = routeRoot.getAsJsonArray("lanes");
        for (JsonElement element : lanes) {
            if (!element.isJsonObject()) continue;
            JsonObject lane = element.getAsJsonObject();
            if (lane.has("id") && lane.get("id").isJsonPrimitive()) {
                String id = lane.get("id").getAsString().trim();
                if (!id.isEmpty() && !laneIds.contains(id)) {
                    laneIds.add(id);
                }
            }
        }
        return laneIds;
    }

    private static List<String> listSummaryNames(List<PresetFile> files, @Nullable PresetFile legacy) {
        List<String> out = new ArrayList<>();
        for (PresetFile file : files) {
            out.add(file.stem + "(" + String.join("/", file.modes) + ")");
        }
        if (legacy != null) {
            out.add("CapturePoints(" + String.join("/", legacy.modes) + ")");
        }
        return out;
    }
}
