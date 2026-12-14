package org.espetro.mapconfig;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.espetro.naval.AmphibiousConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Immutable frozen configuration for one registered map / dimension.
 * Activated only when that map wins the vote for a match.
 */
public final class ActiveMapConfig {

    public static final List<String> REQUIRED_ES_CONFIG_FILES = List.of(
        "game.json",
        "spawn_points.json",
        "outposts.json",
        "bastion.json",
        "logistics.json",
        "team_pack.json",
        "VehSpawn.json",
        "SquadTypes.json",
        ESPointsMapSnapshot.TACTICAL_MAP_FILE
    );

    public final String displayName;
    public final String mapFolder;
    public final ResourceLocation dimensionId;
    public final ResourceKey<Level> dimensionKey;
    public final Path templateWorldDir;
    public final Path esConfigDir;
    /** Complete level-stem JSON derived from this template's level.dat. */
    public final String dimensionJson;

    public final GameSettingsSnapshot game;
    public final SpawnPointsSnapshot spawnPoints;
    /** 本轮载具点快照；两栖部署会在激活后替换为合并后的副本（只改内存）。 */
    public VehSpawnSnapshot vehSpawn;
    public final SquadTypesSnapshot squadTypes;
    public final String outpostsJson;
    public final String bastionJson;
    public final String logisticsJson;
    public final String teamPackJson;
    public final ESPointsMapSnapshot esPoints;
    /** 两栖登陆配置；普通地图为 null。 */
    public final AmphibiousConfig amphibious;

    /**
     * 获取 CapturePoints.json 原始内容，供 HCRPoints 运行时使用
     */
    public String capturePointsJson() {
        return esPoints != null ? esPoints.capturePointsJson : null;
    }

    /** 地图尺寸档位：{@code big} / {@code mid} / {@code small}（game.json 的 {@code map_size}，默认 mid）。 */
    public String mapSize() {
        return game == null ? "mid" : game.mapSize;
    }

    /** 地图环境标签：{@code normal} / {@code desert}（game.json 的 {@code environment}，默认 normal）。 */
    public String environment() {
        return game == null ? "normal" : game.environment;
    }

    /** Returns a per-round copy with AAS/RAAS/SEED resolved for the supplied seed. */
    public ActiveMapConfig forRound(long seed) {
        if (!usable || esPoints == null) {
            return this;
        }
        boolean seedMode = org.espetro.team.TeamDisplayNames.isSeedMode(esPoints.objectiveMode);
        GameSettingsSnapshot roundGame = game;
        SpawnPointsSnapshot roundSpawns = spawnPoints;
        ESPointsMapSnapshot roundEsPoints = esPoints.forRound(seed);
        if (seedMode) {
            if (roundEsPoints.objectivePreset.isEmpty()) {
                SituationPresetResolver.ResolvedPreset chosen =
                    SituationPresetResolver.resolveSeedRoundPreset(this, seed);
                if (chosen != null) {
                    roundEsPoints = esPoints.forPreset(
                        chosen.mode(), chosen.presetFile(), chosen.laneId(), seed);
                    if (chosen.spawnPointsOverride() != null && chosen.spawnPointsOverride().valid) {
                        roundSpawns = chosen.spawnPointsOverride();
                    }
                    if (chosen.restrictedZoneOverride() != null && roundGame != null) {
                        roundGame = roundGame.withMainBaseRestrictedZone(chosen.restrictedZoneOverride());
                    }
                    if (chosen.invulnerabilityOverride() != null && roundGame != null) {
                        roundGame = roundGame.withMainBaseInvulnerabilityRadius(
                            chosen.invulnerabilityOverride().effectiveRadius());
                    }
                }
            }
            return new ActiveMapConfig(
                displayName, mapFolder, dimensionId, templateWorldDir, esConfigDir,
                dimensionJson, roundGame, roundSpawns,
                VehSpawnSnapshot.empty(), squadTypes,
                outpostsJson, bastionJson, logisticsJson, teamPackJson,
                roundEsPoints, null, rejectionReasons
            );
        }
        return new ActiveMapConfig(
            displayName, mapFolder, dimensionId, templateWorldDir, esConfigDir,
            dimensionJson, game, roundSpawns,
            org.espetro.naval.AmphibiousDeployment.mergedVehSpawn(vehSpawn), squadTypes,
            outpostsJson, bastionJson, logisticsJson, teamPackJson,
            roundEsPoints, amphibious, rejectionReasons
        );
    }

    public ActiveMapConfig withVoteMode(String mode) {
        if (!esPoints.voteModes.contains(mode)) throw new IllegalArgumentException("Unsupported mode: " + mode);
        return new ActiveMapConfig(displayName, mapFolder, dimensionId, templateWorldDir, esConfigDir,
            dimensionJson, game, spawnPoints, vehSpawn, squadTypes, outpostsJson, bastionJson,
            logisticsJson, teamPackJson, esPoints.forMode(mode, 0L), amphibious, rejectionReasons);
    }

    /**
     * 按管理预设战局（{@code /espetro situationset}）解析出的点位序列生成对局配置副本。
     * SEED 模式下会应用点位预设中的独立主基地并清空本局载具配置。
     */
    public ActiveMapConfig withSituationPreset(SituationPresetResolver.ResolvedPreset preset) {
        if (preset == null) {
            throw new IllegalArgumentException("preset 不能为空");
        }
        if (esPoints == null) {
            throw new IllegalArgumentException("地图缺少 ESPoints 配置");
        }
        boolean seedMode = org.espetro.team.TeamDisplayNames.isSeedMode(preset.mode());
        GameSettingsSnapshot effectiveGame = game;
        if (seedMode && game != null) {
            if (preset.restrictedZoneOverride() != null) {
                effectiveGame = effectiveGame.withMainBaseRestrictedZone(
                    preset.restrictedZoneOverride());
            }
            if (preset.invulnerabilityOverride() != null) {
                effectiveGame = effectiveGame.withMainBaseInvulnerabilityRadius(
                    preset.invulnerabilityOverride().effectiveRadius());
            }
        }
        SpawnPointsSnapshot effectiveSpawns =
            (seedMode && preset.spawnPointsOverride() != null && preset.spawnPointsOverride().valid)
                ? preset.spawnPointsOverride()
                : spawnPoints;
        VehSpawnSnapshot effectiveVehSpawn = seedMode ? VehSpawnSnapshot.empty() : vehSpawn;
        AmphibiousConfig effectiveAmphibious = seedMode ? null : amphibious;
        return new ActiveMapConfig(
            displayName, mapFolder, dimensionId, templateWorldDir, esConfigDir,
            dimensionJson, effectiveGame, effectiveSpawns, effectiveVehSpawn, squadTypes,
            outpostsJson, bastionJson, logisticsJson, teamPackJson,
            esPoints.forPreset(preset.mode(), preset.presetFile(), preset.laneId(), 0L),
            effectiveAmphibious, rejectionReasons
        );
    }

    public String voteId() {
        return esPoints == null ? mapFolder : esPoints.objectiveMode + ":" + mapFolder;
    }

    public String voteLabel() {
        return esPoints == null ? displayName : esPoints.objectiveMode + " · " + displayName;
    }

    public final List<String> rejectionReasons;
    public final boolean usable;

    private ActiveMapConfig(
        String displayName,
        String mapFolder,
        ResourceLocation dimensionId,
        Path templateWorldDir,
        Path esConfigDir,
        String dimensionJson,
        GameSettingsSnapshot game,
        SpawnPointsSnapshot spawnPoints,
        VehSpawnSnapshot vehSpawn,
        SquadTypesSnapshot squadTypes,
        String outpostsJson,
        String bastionJson,
        String logisticsJson,
        String teamPackJson,
        ESPointsMapSnapshot esPoints,
        AmphibiousConfig amphibious,
        List<String> rejectionReasons
    ) {
        this.displayName = displayName;
        this.mapFolder = mapFolder;
        this.dimensionId = dimensionId;
        this.dimensionKey = ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, dimensionId);
        this.templateWorldDir = templateWorldDir;
        this.esConfigDir = esConfigDir;
        this.dimensionJson = dimensionJson;
        this.game = game;
        this.spawnPoints = spawnPoints;
        this.vehSpawn = vehSpawn;
        this.squadTypes = squadTypes;
        this.outpostsJson = outpostsJson;
        this.bastionJson = bastionJson;
        this.logisticsJson = logisticsJson;
        this.teamPackJson = teamPackJson;
        this.esPoints = esPoints;
        this.amphibious = amphibious;
        this.rejectionReasons = List.copyOf(rejectionReasons);
        this.usable = rejectionReasons.isEmpty();
    }

    public static ActiveMapConfig rejected(String displayName, String mapFolder, ResourceLocation dimensionId, String reason) {
        return new ActiveMapConfig(
            displayName, mapFolder, dimensionId, null, null, null,
            GameSettingsSnapshot.defaults(),
            new SpawnPointsSnapshot(null, null, false, reason),
            new VehSpawnSnapshot(List.of(), java.util.Map.of(), List.of(reason)),
            SquadTypesSnapshot.defaults(),
            null, null, null, null, null, null,
            List.of(reason)
        );
    }

    public static ActiveMapConfig loadFromTemplate(
        String displayName,
        String mapFolder,
        ResourceLocation dimensionId,
        Path templateWorldDir
    ) {
        List<String> errors = new ArrayList<>();
        if (templateWorldDir == null || !Files.isDirectory(templateWorldDir)) {
            return rejected(displayName, mapFolder, dimensionId, "地图目录不存在: " + mapFolder);
        }
        if (!Files.isRegularFile(templateWorldDir.resolve("level.dat"))) {
            errors.add("地图缺少 level.dat（必须提供完整原版世界存档）: " + mapFolder);
        }
        Path region = templateWorldDir.resolve("region");
        if (!Files.isDirectory(region)) {
            errors.add("地图缺少 region/ 目录（不是完整世界）: " + mapFolder);
        }
        Path esConfig = templateWorldDir.resolve("EsConfig");
        if (!Files.isDirectory(esConfig)) {
            errors.add("地图缺少 EsConfig/ 目录: " + mapFolder);
            return rejected(displayName, mapFolder, dimensionId, String.join("; ", errors));
        }

        for (String required : REQUIRED_ES_CONFIG_FILES) {
            Path f = esConfig.resolve(required);
            if (!Files.isRegularFile(f)) {
                errors.add("缺少必需配置: EsConfig/" + required);
            }
        }
        if (!errors.isEmpty()) {
            return rejected(displayName, mapFolder, dimensionId, String.join("; ", errors));
        }

        try {
            Gson gson = new Gson();
            String dimensionJson = gson.toJson(
                LevelDatDimensionReader.readDimensionJson(templateWorldDir.resolve("level.dat")));
            GameSettingsSnapshot game = GameSettingsSnapshot.parse(readJson(esConfig.resolve("game.json")));
            if (game.deprecatedRequiredPlayersPresent) {
                // warning only — not a rejection
            }
            SpawnPointsSnapshot spawnPoints = SpawnPointsSnapshot.parse(readJson(esConfig.resolve("spawn_points.json")));
            if (!spawnPoints.valid) {
                errors.add(spawnPoints.error);
            }
            VehSpawnSnapshot vehSpawn = VehSpawnSnapshot.parse(readJson(esConfig.resolve("VehSpawn.json")));
            errors.addAll(vehSpawn.errors);
            SquadTypesSnapshot squadTypes = SquadTypesSnapshot.parse(readJson(esConfig.resolve("SquadTypes.json")));
            errors.addAll(squadTypes.errors);

            String outpostsJson = Files.readString(esConfig.resolve("outposts.json"), StandardCharsets.UTF_8);
            String bastionJson = Files.readString(esConfig.resolve("bastion.json"), StandardCharsets.UTF_8);
            String logisticsJson = Files.readString(esConfig.resolve("logistics.json"), StandardCharsets.UTF_8);
            String teamPackJson = Files.readString(esConfig.resolve("team_pack.json"), StandardCharsets.UTF_8);
            ESPointsMapSnapshot esPoints = ESPointsMapSnapshot.load(esConfig);
            AmphibiousConfig amphibious = AmphibiousConfig.load(esConfig).orElse(null);
            if (amphibious != null && amphibious.enabled) {
                for (String error : amphibious.errors) {
                    errors.add(" amphibious: " + error);
                }
            }

            // Validate JSON syntax of remaining configs
            validateOutposts(outpostsJson, errors);
            validateObjectSection(bastionJson, "bastion.json", "bastion", errors);
            validateObjectSection(logisticsJson, "logistics.json", "logistics", errors);
            validateObjectSection(teamPackJson, "team_pack.json", "team_pack", errors);

            if (!errors.isEmpty()) {
                return rejected(displayName, mapFolder, dimensionId, String.join("; ", errors));
            }

            return new ActiveMapConfig(
                displayName, mapFolder, dimensionId, templateWorldDir, esConfig, dimensionJson,
                game, spawnPoints, vehSpawn, squadTypes,
                outpostsJson, bastionJson, logisticsJson, teamPackJson, esPoints, amphibious,
                List.of()
            );
        } catch (Exception e) {
            return rejected(displayName, mapFolder, dimensionId, "加载 EsConfig 失败: " + e.getMessage());
        }
    }

    private static JsonObject readJson(Path path) throws IOException {
        String text = Files.readString(path, StandardCharsets.UTF_8);
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static JsonObject parseObjectOrError(String json, String name, List<String> errors) {
        try {
            var parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                errors.add(name + " 根节点必须是 JSON 对象");
                return null;
            }
            return parsed.getAsJsonObject();
        } catch (Exception e) {
            errors.add(name + " JSON 语法错误: " + e.getMessage());
            return null;
        }
    }

    private static void validateObjectSection(
        String json, String fileName, String section, List<String> errors
    ) {
        JsonObject root = parseObjectOrError(json, fileName, errors);
        if (root == null) {
            return;
        }
        if (!root.has(section) || !root.get(section).isJsonObject()) {
            errors.add(fileName + " 缺少对象节点 " + section);
        }
    }

    private static void validateOutposts(String json, List<String> errors) {
        JsonObject root = parseObjectOrError(json, "outposts.json", errors);
        if (root == null) {
            return;
        }
        if (!root.has("outposts") || !root.get("outposts").isJsonArray()) {
            errors.add("outposts.json 缺少 outposts 数组");
            return;
        }
        int index = 0;
        for (var element : root.getAsJsonArray("outposts")) {
            index++;
            if (!element.isJsonObject()) {
                errors.add("outposts.json 第 " + index + " 个前哨必须是对象");
                continue;
            }
            JsonObject outpost = element.getAsJsonObject();
            for (String coordinate : List.of("x", "y", "z")) {
                if (!outpost.has(coordinate)
                    || !outpost.get(coordinate).isJsonPrimitive()
                    || !outpost.getAsJsonPrimitive(coordinate).isNumber()) {
                    errors.add("outposts.json 第 " + index + " 个前哨缺少数值 " + coordinate);
                }
            }
        }
    }

    public Optional<String> deprecationWarnings() {
        List<String> w = new ArrayList<>();
        if (game.deprecatedRequiredPlayersPresent) {
            w.add(mapFolder + ": game.required_players 已废弃，忽略");
        }
        if (game.deprecatedTutorialPresent) {
            w.add(mapFolder + ": tutorial 段已废弃，忽略");
        }
        return w.isEmpty() ? Optional.empty() : Optional.of(String.join("; ", w));
    }
}
