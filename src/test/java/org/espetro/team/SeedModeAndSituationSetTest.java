package org.espetro.team;

import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import org.espetro.command.EspetroCommand;
import org.espetro.mapconfig.ActiveMapConfig;
import org.espetro.mapconfig.BattlefieldContext;
import org.espetro.mapconfig.ESPointsMapSnapshot;
import org.espetro.mapconfig.MainBaseInvulnerabilityZoneConfig;
import org.espetro.mapconfig.SituationPresetResolver;
import org.espetro.mapconfig.SpawnPointsSnapshot;
import org.espetro.vehicle.VehicleConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeedModeAndSituationSetTest {

    @BeforeAll
    static void bootstrapMinecraftRegistries() {
        SharedConstants.tryDetectVersion();
        try {
            Bootstrap.bootStrap();
        } catch (Throwable ignored) {
        }
    }

    @Test
    void seedUsesSymmetricRaasRulesAndDisablesVehicles() {
        assertTrue(TeamDisplayNames.isSymmetricMode("SEED"));
        assertTrue(TeamDisplayNames.isSymmetricMode("seed"));
        assertTrue(TeamDisplayNames.isSeedMode("SEED"));
        assertTrue(TeamDisplayNames.isVehicleDisabled("SEED"));
        assertFalse(TeamDisplayNames.isVehicleDisabled("RAAS"));
        assertFalse(TeamDisplayNames.isVehicleDisabled("AAS"));

        String previousMode = BattlefieldContext.getObjectiveMode();
        String previousLane = BattlefieldContext.getObjectiveLane();
        try {
            BattlefieldContext.setResolvedObjective("SEED", "");
            assertEquals("阵营A", TeamDisplayNames.displayName("ATTACK"));
            assertEquals("阵营B", TeamDisplayNames.displayName("DEFEND"));
            assertEquals(280, RoundOpeningRules.forTeam("ATTACK", 280, 1200));
            assertEquals(280, RoundOpeningRules.forTeam("DEFEND", 280, 1200));
        } finally {
            BattlefieldContext.setResolvedObjective(previousMode, previousLane);
        }
    }

    @Test
    void seedNeverEntersVotePoolEvenWhenMapHasSeedPresets(@TempDir Path root) throws Exception {
        Path config = Files.createDirectories(root.resolve("EsConfig"));
        Path points = Files.createDirectories(root.resolve("Points"));
        writeTactical(config);
        Files.writeString(config.resolve("game.json"), "{\"game\":{\"objectiveMode\":\"AAS\"}}");
        Files.writeString(points.resolve("aas_main.json"), """
            {"modes":["AAS"],"plannedPoints":[{"name":"A","batch":1,"pos1":[0,60,0],"pos2":[8,70,8]}]}
            """, StandardCharsets.UTF_8);
        Files.writeString(points.resolve("raas_main.json"), """
            {"modes":["RAAS"],"plannedPoints":[{"name":"A","batch":1,"pos1":[0,60,0],"pos2":[8,70,8]}]}
            """, StandardCharsets.UTF_8);
        Files.writeString(points.resolve("seed_skirmish.json"), """
            {"modes":["SEED"],"plannedPoints":[{"name":"A","batch":1,"pos1":[0,60,0],"pos2":[8,70,8]}]}
            """, StandardCharsets.UTF_8);

        ESPointsMapSnapshot snapshot = ESPointsMapSnapshot.load(config);
        assertEquals(List.of("AAS", "RAAS"), snapshot.voteModes);
        assertEquals(List.of("AAS", "RAAS", "SEED"), snapshot.supportedModes);
        assertFalse(snapshot.voteModes.contains("SEED"));
    }

    @Test
    void seedOnlyMapRemainsLoadableWithEmptyVoteModes(@TempDir Path root) throws Exception {
        Path config = Files.createDirectories(root.resolve("EsConfig"));
        Path points = Files.createDirectories(root.resolve("Points"));
        writeTactical(config);
        Files.writeString(points.resolve("seed_only.json"), """
            {"modes":["SEED"],"plannedPoints":[{"name":"A","batch":1,"pos1":[0,60,0],"pos2":[8,70,8]}]}
            """, StandardCharsets.UTF_8);

        ESPointsMapSnapshot snapshot = ESPointsMapSnapshot.load(config);
        assertTrue(snapshot.voteModes.isEmpty());
        assertEquals(List.of("SEED"), snapshot.supportedModes);
        assertEquals("SEED", snapshot.objectiveMode);
    }

    @Test
    void seedPresetParsesCustomMainBaseOverridesAndPartialFallback() {
        SpawnPointsSnapshot mapDefaults = SpawnPointsSnapshot.parse(JsonParser.parseString("""
            {
              "spawnPoints": {
                "ATTACK": { "x": 100.5, "y": 65, "z": 0.5, "yaw": 0, "name": "默认A" },
                "DEFEND": { "x": -100.5, "y": 65, "z": 0.5, "yaw": 180, "name": "默认B" }
              }
            }
            """).getAsJsonObject());

        // 两侧均单独配置
        var bothJson = JsonParser.parseString("""
            {
              "modes": ["SEED"],
              "spawnPoints": {
                "ATTACK": { "x": 20.5, "y": 70, "z": 10.5, "yaw": 90, "name": "侦察A基地" },
                "DEFEND": { "x": -20.5, "y": 70, "z": -10.5, "yaw": -90, "name": "侦察B基地" }
              }
            }
            """).getAsJsonObject();
        SpawnPointsSnapshot both = SpawnPointsSnapshot.parseOptionalOverride(bothJson, mapDefaults);
        assertNotNull(both);
        assertEquals(20.5, both.attack.x());
        assertEquals("侦察A基地", both.attack.name());
        assertEquals(-20.5, both.defend.x());
        assertEquals("侦察B基地", both.defend.name());

        // 只覆盖一侧时另一侧回退到地图默认主基地
        var partialJson = JsonParser.parseString("""
            {
              "modes": ["SEED"],
              "seedSpawnPoints": {
                "teamA": [40, 66, 12]
              }
            }
            """).getAsJsonObject();
        SpawnPointsSnapshot partial = SpawnPointsSnapshot.parseOptionalOverride(partialJson, mapDefaults);
        assertNotNull(partial);
        assertEquals(40.0, partial.attack.x());
        assertEquals(-100.5, partial.defend.x());
        assertEquals("默认B", partial.defend.name());

        // 未配置主基地时返回 null
        var noneJson = JsonParser.parseString("""
            {"modes": ["SEED"], "plannedPoints": []}
            """).getAsJsonObject();
        assertNull(SpawnPointsSnapshot.parseOptionalOverride(noneJson, mapDefaults));
    }

    @Test
    void seedPresetParsesInvulnerabilityOverrideAndDeployPhaseSkip() {
        // 1. SEED 专用顶层对象覆盖无敌区半径
        var dedicated = JsonParser.parseString("""
            {
              "modes": ["SEED"],
              "seedMainBaseInvulnerabilityZone": { "enabled": true, "radius": 10.0 }
            }
            """).getAsJsonObject();
        var dedicatedConfig = MainBaseInvulnerabilityZoneConfig.parseOptionalOverride(dedicated, 150.0);
        assertNotNull(dedicatedConfig);
        assertTrue(dedicatedConfig.isActive());
        assertEquals(10.0, dedicatedConfig.radius());
        assertEquals(10.0, dedicatedConfig.effectiveRadius());

        // 2. 顶层简写字段
        var shorthand = JsonParser.parseString("""
            {"modes": ["SEED"], "seed_main_base_invulnerability_radius": 25}
            """).getAsJsonObject();
        var shorthandConfig = MainBaseInvulnerabilityZoneConfig.parseOptionalOverride(shorthand, 150.0);
        assertNotNull(shorthandConfig);
        assertEquals(25.0, shorthandConfig.radius());
        assertEquals(25.0, shorthandConfig.effectiveRadius());

        // 3. seed 节点内嵌对象 + enabled=false 关闭无敌区（生效半径 0）
        var disabled = JsonParser.parseString("""
            {
              "modes": ["SEED"],
              "seed": { "main_base_invulnerability": { "enabled": false, "radius": 30 } }
            }
            """).getAsJsonObject();
        var disabledConfig = MainBaseInvulnerabilityZoneConfig.parseOptionalOverride(disabled, 150.0);
        assertNotNull(disabledConfig);
        assertFalse(disabledConfig.isActive());
        assertEquals(0.0, disabledConfig.effectiveRadius());

        // 4. 未配置时返回 null（沿用地图 game.json）
        var none = JsonParser.parseString("""
            {"modes": ["SEED"], "plannedPoints": []}
            """).getAsJsonObject();
        assertNull(MainBaseInvulnerabilityZoneConfig.parseOptionalOverride(none, 150.0));

        // 5. SEED 无部署阶段，AAS/RAAS 保持原有部署流程
        assertTrue(GameStateManager.skipsDeployPhase("SEED"));
        assertTrue(GameStateManager.skipsDeployPhase(" seed "));
        assertFalse(GameStateManager.skipsDeployPhase("AAS"));
        assertFalse(GameStateManager.skipsDeployPhase("RAAS"));
        assertFalse(GameStateManager.skipsDeployPhase(null));
    }

    @Test
    void situationSetResolvesSeedPresetMainBasesVehiclesAndFactions(@TempDir Path root) throws Exception {
        Path mapDir = createMinimalMapTemplate(root.resolve("EsWorld").resolve("valley"));
        Path pointsDir = Files.createDirectories(mapDir.resolve("Points"));
        Files.writeString(pointsDir.resolve("seed_center.json"), """
            {
              "modes": ["SEED"],
              "spawnPoints": {
                "ATTACK": { "x": 30.5, "y": 64, "z": 5.5, "yaw": 90, "name": "Seed基地A" },
                "DEFEND": { "x": -30.5, "y": 64, "z": -5.5, "yaw": -90, "name": "Seed基地B" }
              },
              "seedMainBaseInvulnerabilityZone": { "enabled": true, "radius": 10.0 },
              "raas": {
                "points": [
                  {"id":"center","pos1":[0,60,0],"pos2":[8,70,8]}
                ],
                "lanes": [
                  {"id":"mid_lane","stages":[["center"]]}
                ]
              }
            }
            """, StandardCharsets.UTF_8);
        Files.writeString(pointsDir.resolve("shared_lane.json"), """
            {
              "modes": ["RAAS", "SEED"],
              "seedSpawnPoints": {
                "ATTACK": { "x": 15.5, "y": 64, "z": 0.5, "yaw": 0 },
                "DEFEND": { "x": -15.5, "y": 64, "z": 0.5, "yaw": 180 }
              },
              "raas": {
                "points": [
                  {"id":"p1","pos1":[0,60,0],"pos2":[4,70,4]},
                  {"id":"p2","pos1":[10,60,0],"pos2":[14,70,4]},
                  {"id":"p3","pos1":[20,60,0],"pos2":[24,70,4]}
                ],
                "lanes": [
                  {"id":"north","stages":[["p1"],["p2"],["p3"]]},
                  {"id":"south","stages":[["p3"],["p2"],["p1"]]}
                ]
              }
            }
            """, StandardCharsets.UTF_8);

        ActiveMapConfig map = ActiveMapConfig.loadFromTemplate(
            "河谷", "valley", ResourceLocation.fromNamespaceAndPath("espetro", "valley"), mapDir);
        assertTrue(map.usable, () -> String.join("; ", map.rejectionReasons));
        // SEED 不进入票池，RAAS 进入票池
        assertEquals(List.of("RAAS"), map.esPoints.voteModes);
        assertEquals(List.of("RAAS", "SEED"), map.esPoints.supportedModes);

        // 1. 解析 SEED 点位序列（含独立主基地）
        var seedResolved = SituationPresetResolver.resolve(map, "seed_center");
        assertEquals("SEED", seedResolved.mode());
        assertEquals("seed_center.json", seedResolved.presetFile());
        assertNotNull(seedResolved.spawnPointsOverride());
        assertEquals(30.5, seedResolved.spawnPointsOverride().attack.x());
        assertEquals(-30.5, seedResolved.spawnPointsOverride().defend.x());
        assertNotNull(seedResolved.invulnerabilityOverride());
        assertEquals(10.0, seedResolved.invulnerabilityOverride().effectiveRadius());

        // 2. 共用预设按 RAAS 解析不覆盖主基地；按 SEED 解析覆盖主基地并支持指定路线
        var raasShared = SituationPresetResolver.resolve(map, "RAAS:shared_lane:north");
        assertEquals("RAAS", raasShared.mode());
        assertEquals("north", raasShared.laneId());
        assertNull(raasShared.spawnPointsOverride());
        assertNull(raasShared.invulnerabilityOverride());

        var seedShared = SituationPresetResolver.resolve(map, "SEED:shared_lane:south");
        assertEquals("SEED", seedShared.mode());
        assertEquals("south", seedShared.laneId());
        assertNotNull(seedShared.spawnPointsOverride());
        assertEquals(15.5, seedShared.spawnPointsOverride().attack.x());
        assertNull(seedShared.invulnerabilityOverride());

        // 3. 非法路线 / 不存在序列报错
        assertThrows(IllegalArgumentException.class,
            () -> SituationPresetResolver.resolve(map, "shared_lane:missing_lane"));
        assertThrows(IllegalArgumentException.class,
            () -> SituationPresetResolver.resolve(map, "nonexistent_preset"));

        // 4. 构造带编制加载器的 prepareSituation 完整校验（SEED 模式忽略载具槽兼容性且清空载具）
        Path factionsDir = Files.createDirectories(root.resolve("EsFactions"));
        Path fA = factionsDir.resolve("alpha_inf.json");
        Path fB = factionsDir.resolve("bravo_inf.json");
        Files.writeString(fA, minimalFactionJson("alpha", "A军步兵", "heavy_tank"), StandardCharsets.UTF_8);
        Files.writeString(fB, minimalFactionJson("bravo", "B军步兵", "gunship"), StandardCharsets.UTF_8);
        FactionDataLoader loader = new FactionDataLoader();
        loader.loadExternalFrozen(Map.of("alpha_inf", fA, "bravo_inf", fB));

        // 常规 RAAS 地图 VehSpawn 不含 heavy_tank，prepareSituation 应拒绝
        assertThrows(IllegalArgumentException.class, () -> GameStateManager.prepareSituation(
            List.of(map), loader, "valley", "RAAS:shared_lane", "alpha_inf", "bravo_inf"));

        // 火力侦察 SEED 模式下无任何载具，即使编制声明了不同车型也兼容，且产出的地图配置无载具、主基地已切换
        var prepared = GameStateManager.prepareSituation(
            List.of(map), loader, "valley", "seed_center", "alpha_inf", "bravo_inf");
        assertEquals("SEED", prepared.configuredMap().esPoints.objectiveMode);
        assertEquals("seed_center.json", prepared.configuredMap().esPoints.objectivePreset);
        assertTrue(prepared.configuredMap().vehSpawn.vehicleTypes.isEmpty());
        assertTrue(prepared.configuredMap().vehSpawn.spawnPointsByType.isEmpty());
        assertEquals(30.5, prepared.configuredMap().spawnPoints.attack.x());
        assertEquals(-30.5, prepared.configuredMap().spawnPoints.defend.x());
        assertEquals(10.0, prepared.configuredMap().game.mainBaseInvulnerabilityRadius);
        assertEquals("alpha_inf", prepared.teamAFactionId());
        assertEquals("bravo_inf", prepared.teamBFactionId());

        // VehicleConfig.applyActiveMap 在 SEED 模式下不注册任何载具
        VehicleConfig.applyActiveMap(prepared.configuredMap());
        assertTrue(VehicleConfig.getAllConfigs().isEmpty());

        // forRound(seed) 保持 SEED 模式、保留独立主基地且清空载具点
        ActiveMapConfig roundCopy = prepared.configuredMap().forRound(12345L);
        assertEquals("SEED", roundCopy.esPoints.objectiveMode);
        assertEquals("seed_center.json", roundCopy.esPoints.objectivePreset);
        assertEquals(12345L, roundCopy.esPoints.objectiveSeed);
        assertTrue(roundCopy.vehSpawn.vehicleTypes.isEmpty());
        assertEquals(30.5, roundCopy.spawnPoints.attack.x());
        assertEquals(-30.5, roundCopy.spawnPoints.defend.x());
        assertEquals(10.0, roundCopy.game.mainBaseInvulnerabilityRadius);

        // ClassSelectManager.forcePresetFactions 直接定案双方编制，跳过投票
        ClassSelectManager selectMgr = ClassSelectManager.getInstance();
        selectMgr.forcePresetFactions(prepared.teamAFactionId(), prepared.teamBFactionId());
        assertFalse(selectMgr.isSelectingActive());
        assertEquals("alpha_inf", selectMgr.getFinalAttackClass());
        assertEquals("bravo_inf", selectMgr.getFinalDefendClass());
        selectMgr.reset();
    }

    @Test
    void registersSituationSetCommandTree() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        EspetroCommand.register(dispatcher);
        var root = dispatcher.getRoot().getChild("espetro");
        assertNotNull(root);
        var sit = root.getChild("situationset");
        assertNotNull(sit);
        var mapNode = sit.getChild("map");
        assertNotNull(mapNode);
        var seqNode = mapNode.getChild("sequence");
        assertNotNull(seqNode);
        var teamANode = seqNode.getChild("teamA_faction");
        assertNotNull(teamANode);
        var teamBNode = teamANode.getChild("teamB_faction");
        assertNotNull(teamBNode);
        assertNotNull(teamBNode.getCommand());

        // 同步验证 /espetro edit capture newseed 与 /espetro edit seedspawn 命令树
        var editNode = root.getChild("edit");
        assertNotNull(editNode);
        var captureNode = editNode.getChild("capture");
        assertNotNull(captureNode);
        assertNotNull(captureNode.getChild("newseed"));
        assertNotNull(captureNode.getChild("newseed").getChild("name"));
        var seedSpawnNode = editNode.getChild("seedspawn");
        assertNotNull(seedSpawnNode);
        assertNotNull(seedSpawnNode.getChild("attack"));
        assertNotNull(seedSpawnNode.getChild("defend"));
        assertNotNull(seedSpawnNode.getChild("show"));
        assertNotNull(seedSpawnNode.getChild("clear"));
    }

    @Test
    void mapEditNewSeedAndSeedSpawnWriteOnlySeedPresetWithoutTouchingDefaultSpawns(@TempDir Path root) throws Exception {
        Path mapDir = createMinimalMapTemplate(root.resolve("EsWorld").resolve("valley"));
        Path esConfig = mapDir.resolve("EsConfig");
        String originalSpawnJson = Files.readString(esConfig.resolve("spawn_points.json"), StandardCharsets.UTF_8);
        String originalVehJson = Files.readString(esConfig.resolve("VehSpawn.json"), StandardCharsets.UTF_8);

        assertEquals("Points/seed_mid.json", org.espetro.dimension.MapEditConfigWriter.normalizeNewSeedTarget("seed_mid"));
        assertEquals("Points/seed_mid.json", org.espetro.dimension.MapEditConfigWriter.normalizeNewSeedTarget("Points/seed_mid.json"));
        assertNull(org.espetro.dimension.MapEditConfigWriter.normalizeNewSeedTarget("../evil"));

        var spawnSnap = SpawnPointsSnapshot.parse(JsonParser.parseString(originalSpawnJson).getAsJsonObject());
        var draft = org.espetro.dimension.MapEditDraft.seedFrom(esConfig, spawnSnap, null);
        draft.beginNewSeedPreset("Points/seed_mid.json");
        assertTrue(draft.isSeedPresetTarget());
        assertEquals(0, draft.pointCount());

        // 空据点必须被草稿校验拦截
        assertFalse(draft.problems().isEmpty());

        // 圈定据点 A（阶段 1）并设置独立 SEED 主基地
        draft.upsertPoint(new org.espetro.dimension.MapEditDraft.PointDraft(
            "a", 1, new org.espetro.dimension.MapEditDraft.Box(0, 60, 0, 10, 72, 10)));
        draft.setSeedSpawn(org.espetro.dimension.MapEditDraft.Side.ATTACK,
            new org.espetro.dimension.MapEditDraft.Spot(25.5, 65.0, 4.5, 90f));
        draft.setSeedSpawn(org.espetro.dimension.MapEditDraft.Side.DEFEND,
            new org.espetro.dimension.MapEditDraft.Spot(-25.5, 65.0, -4.5, 270f));

        // 草稿序列化往返保持 SEED 状态与独立主基地
        var restored = org.espetro.dimension.MapEditDraft.fromJson(draft.toJson());
        assertTrue(restored.isSeedPresetTarget());
        assertEquals("Points/seed_mid.json", restored.captureTarget());
        assertEquals(25.5, restored.seedSpawn(org.espetro.dimension.MapEditDraft.Side.ATTACK).x());
        assertEquals(-25.5, restored.seedSpawn(org.espetro.dimension.MapEditDraft.Side.DEFEND).x());

        // 写入磁盘：只写 Points/seed_mid.json，不改动默认 spawn_points.json 与 VehSpawn.json
        var result = org.espetro.dimension.MapEditConfigWriter.write(
            esConfig, restored, root.resolve("backups"), "20261210-000000");
        assertTrue(result.ok(), () -> "write failed: " + result.error());
        assertEquals(1, result.written().size());
        assertEquals(originalSpawnJson, Files.readString(esConfig.resolve("spawn_points.json"), StandardCharsets.UTF_8));
        assertEquals(originalVehJson, Files.readString(esConfig.resolve("VehSpawn.json"), StandardCharsets.UTF_8));

        Path seedFile = mapDir.resolve("Points").resolve("seed_mid.json");
        assertTrue(Files.isRegularFile(seedFile));

        // 写出的预设可直接被 ActiveMapConfig + SituationPresetResolver 识别为 SEED 且不进票池
        ActiveMapConfig reloaded = ActiveMapConfig.loadFromTemplate(
            "河谷", "valley", ResourceLocation.fromNamespaceAndPath("espetro", "valley"), mapDir);
        assertTrue(reloaded.usable, () -> String.join("; ", reloaded.rejectionReasons));
        assertFalse(reloaded.esPoints.voteModes.contains("SEED"));
        assertTrue(reloaded.esPoints.supportedModes.contains("SEED"));

        var resolved = SituationPresetResolver.resolve(reloaded, "seed_mid");
        assertEquals("SEED", resolved.mode());
        assertEquals("seed_mid.json", resolved.presetFile());
        assertNotNull(resolved.spawnPointsOverride());
        assertEquals(25.5, resolved.spawnPointsOverride().attack.x());
        assertEquals(-25.5, resolved.spawnPointsOverride().defend.x());

        // 切回编辑已有 SEED 预设时，能从磁盘完整重载点位与 SEED 独立主基地
        var reloadDraft = new org.espetro.dimension.MapEditDraft("valley");
        reloadDraft.loadCaptureTargetFromDisk(esConfig, "Points/seed_mid.json");
        assertTrue(reloadDraft.isSeedPresetTarget());
        assertEquals(1, reloadDraft.pointCount());
        assertEquals("A", reloadDraft.points().get(0).name());
        assertEquals(25.5, reloadDraft.seedSpawn(org.espetro.dimension.MapEditDraft.Side.ATTACK).x());
        assertEquals(-25.5, reloadDraft.seedSpawn(org.espetro.dimension.MapEditDraft.Side.DEFEND).x());
    }

    private static Path createMinimalMapTemplate(Path mapDir) throws Exception {
        Files.createDirectories(mapDir.resolve("region"));
        Path esConfig = Files.createDirectories(mapDir.resolve("EsConfig"));
        // 写入最小合法 GZip NBT level.dat（带 minecraft:overworld 维度定义）
        var levelNbt = new net.minecraft.nbt.CompoundTag();
        var dataTag = new net.minecraft.nbt.CompoundTag();
        var worldGen = new net.minecraft.nbt.CompoundTag();
        var dimensions = new net.minecraft.nbt.CompoundTag();
        var overworld = new net.minecraft.nbt.CompoundTag();
        overworld.putString("type", "minecraft:overworld");
        var generator = new net.minecraft.nbt.CompoundTag();
        generator.putString("type", "minecraft:flat");
        var settings = new net.minecraft.nbt.CompoundTag();
        settings.putString("biome", "minecraft:plains");
        settings.put("layers", new net.minecraft.nbt.ListTag());
        generator.put("settings", settings);
        overworld.put("generator", generator);
        dimensions.put("minecraft:overworld", overworld);
        worldGen.put("dimensions", dimensions);
        dataTag.put("WorldGenSettings", worldGen);
        levelNbt.put("Data", dataTag);
        net.minecraft.nbt.NbtIo.writeCompressed(levelNbt, mapDir.resolve("level.dat").toFile());

        Files.writeString(esConfig.resolve("game.json"), """
            {"game":{"objectiveMode":"RAAS","map_size":"mid"},"troops":{"initial_attack":280,"initial_defend":1200}}
            """, StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("spawn_points.json"), """
            {"spawnPoints":{"ATTACK":{"x":100.5,"y":65,"z":0.5,"yaw":0},"DEFEND":{"x":-100.5,"y":65,"z":0.5,"yaw":180}}}
            """, StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("outposts.json"), "{\"outposts\":[]}", StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("bastion.json"), "{\"bastion\":{}}", StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("logistics.json"), "{\"logistics\":{}}", StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("team_pack.json"), "{\"team_pack\":{}}", StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("VehSpawn.json"), """
            {
              "VehTypes": ["apc"],
              "spawn_points": {
                "apc": [
                  {"id":"apc_1","attack":{"x":10,"y":64,"z":10,"yaw":0},"defend":{"x":-10,"y":64,"z":-10,"yaw":180}}
                ]
              }
            }
            """, StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("SquadTypes.json"), """
            {"types":[{"id":"infantry","display_name":"步兵队"}]}
            """, StandardCharsets.UTF_8);
        writeTactical(esConfig);
        return mapDir;
    }

    private static void writeTactical(Path dir) throws Exception {
        Files.writeString(dir.resolve("TacticalMap.json"), """
            {
              "topLeftX":-512,
              "topLeftZ":-512,
              "bottomRightX":512,
              "bottomRightZ":512,
              "initialRange":512,
              "minimumRange":64,
              "backgroundImage":"",
              "showGrid":true,
              "showLabels":true
            }
            """, StandardCharsets.UTF_8);
    }

    private static String minimalFactionJson(String affiliation, String displayName, String vehType) {
        return """
            {
              "VehTypes": ["%s"],
              "faction": {
                "faction_id": "%s",
                "name": "%s",
                "team": "ATTACK",
                "description": "测试编制"
              },
              "vehicles": {
                "%s": {
                  "entity": ["minecraft:minecart"],
                  "per_max_count": 1,
                  "respawn_minutes": 5
                }
              },
              "classes": {
                "%s_rifleman": {
                  "name": "步枪手",
                  "icon": "rifleman",
                  "maxPlayers": 1,
                  "commands": ["minecraft:bread 1"]
                }
              }
            }
            """.formatted(vehType, affiliation, displayName, vehType, affiliation);
    }
}
