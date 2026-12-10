package org.espetro.protection;

import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import org.espetro.config.GameConfig;
import org.espetro.mapconfig.ActiveMapConfig;
import org.espetro.mapconfig.GameSettingsSnapshot;
import org.espetro.mapconfig.MainBaseRestrictedZoneConfig;
import org.espetro.mapconfig.SituationPresetResolver;
import org.espetro.team.SpawnPointConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MainBaseRestrictedZoneTest {

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        try {
            Bootstrap.bootStrap();
        } catch (Throwable ignored) {
        }
    }

    @Test
    void defaultsMatchOriginalKubeJsScript() {
        MainBaseRestrictedZoneConfig def = MainBaseRestrictedZoneConfig.defaults();
        assertTrue(def.isActive());
        assertEquals(300.0, def.radius());
        assertEquals(10, def.checkIntervalTicks());
        assertEquals(20, def.titleIntervalTicks());
        assertEquals(60, def.glowTicks());
        assertEquals(0, def.blindnessAmplifier());
        assertEquals(1, def.slownessAmplifier());
        assertEquals(60, def.punishTicks());
        assertEquals(0.0f, def.damagePerCheck());
        assertEquals("\u00a7c\u00a7l请回到正常作战区域内", def.title());
        assertEquals("\u00a7e你已进入敌方主基地禁区", def.subtitle());
    }

    @Test
    void perMapGameJsonCanCustomizeOrDisableRestrictedZone() {
        GameSettingsSnapshot custom = GameSettingsSnapshot.parse(JsonParser.parseString("""
            {
              "main_base_restricted_zone": {
                "enabled": true,
                "radius": 180.5,
                "check_ticks": 5,
                "title_ticks": 15,
                "glow_ticks": 80,
                "blindness_level": -1,
                "slowness_level": -1,
                "punish_ticks": 40,
                "damage_per_check": 2.0,
                "title": "§c自定义警告",
                "subtitle": "§e即将掉血"
              }
            }
            """).getAsJsonObject());
        var z = custom.mainBaseRestrictedZone;
        assertTrue(z.isActive());
        assertEquals(180.5, z.radius());
        assertEquals(5, z.checkIntervalTicks());
        assertEquals(15, z.titleIntervalTicks());
        assertEquals(80, z.glowTicks());
        assertEquals(-1, z.blindnessAmplifier());
        assertEquals(-1, z.slownessAmplifier());
        assertEquals(40, z.punishTicks());
        assertEquals(2.0f, z.damagePerCheck());
        assertEquals("§c自定义警告", z.title());
        assertEquals("§e即将掉血", z.subtitle());

        // game 节点简写半径 = 0 直接关闭该地图禁区
        GameSettingsSnapshot disabledByRadius = GameSettingsSnapshot.parse(JsonParser.parseString("""
            { "game": { "main_base_restricted_radius": 0 } }
            """).getAsJsonObject());
        assertFalse(disabledByRadius.mainBaseRestrictedZone.isActive());

        GameSettingsSnapshot disabledByFlag = GameSettingsSnapshot.parse(JsonParser.parseString("""
            { "main_base_restricted_zone": { "enabled": false, "radius": 250 } }
            """).getAsJsonObject());
        assertFalse(disabledByFlag.mainBaseRestrictedZone.isActive());
    }

    @Test
    void seedPresetOverridesMapRestrictedZoneWithoutAffectingRaas(@TempDir Path root) throws Exception {
        Path mapDir = createMinimalMap(root.resolve("EsWorld").resolve("arena"), """
            {
              "game": { "objectiveMode": "RAAS" },
              "main_base_restricted_zone": {
                "enabled": true,
                "radius": 260.0,
                "blindness_level": 0,
                "slowness_level": 2
              }
            }
            """);
        Path pointsDir = Files.createDirectories(mapDir.resolve("Points"));
        // 共用预设：RAAS 沿用地图 260 格；SEED 单独覆盖半径 75 格并改用掉血，其余沿用地图配置
        Files.writeString(pointsDir.resolve("shared.json"), """
            {
              "modes": ["RAAS", "SEED"],
              "seedMainBaseRestrictedZone": {
                "radius": 75.0,
                "blindness_level": -1,
                "damage_per_check": 1.5
              },
              "plannedPoints": [
                {"name":"A","batch":1,"pos1":[0,60,0],"pos2":[8,70,8]}
              ]
            }
            """, StandardCharsets.UTF_8);
        // 独立 SEED 预设：直接简写关闭禁区
        Files.writeString(pointsDir.resolve("seed_open.json"), """
            {
              "modes": ["SEED"],
              "main_base_restricted_radius": 0,
              "plannedPoints": [
                {"name":"A","batch":1,"pos1":[0,60,0],"pos2":[8,70,8]}
              ]
            }
            """, StandardCharsets.UTF_8);

        ActiveMapConfig map = ActiveMapConfig.loadFromTemplate(
            "竞技场", "arena", ResourceLocation.fromNamespaceAndPath("espetro", "arena"), mapDir);
        assertTrue(map.usable, () -> String.join("; ", map.rejectionReasons));
        assertEquals(260.0, map.game.mainBaseRestrictedZone.radius());

        // 1. RAAS 保持地图 game.json 的 260 格与失明 0 / 缓慢 2
        var raasPreset = SituationPresetResolver.resolve(map, "RAAS:shared");
        assertNull(raasPreset.restrictedZoneOverride());
        ActiveMapConfig raasMap = map.withSituationPreset(raasPreset);
        assertEquals(260.0, raasMap.game.mainBaseRestrictedZone.radius());
        assertEquals(0, raasMap.game.mainBaseRestrictedZone.blindnessAmplifier());
        assertEquals(2, raasMap.game.mainBaseRestrictedZone.slownessAmplifier());
        assertEquals(0.0f, raasMap.game.mainBaseRestrictedZone.damagePerCheck());

        // 2. SEED 套用预设的 75 格 + 关失明 + 1.5 伤害，并继承地图的 slowness_level=2
        var seedPreset = SituationPresetResolver.resolve(map, "SEED:shared");
        assertNotNull(seedPreset.restrictedZoneOverride());
        ActiveMapConfig seedMap = map.withSituationPreset(seedPreset);
        assertTrue(seedMap.game.mainBaseRestrictedZone.isActive());
        assertEquals(75.0, seedMap.game.mainBaseRestrictedZone.radius());
        assertEquals(-1, seedMap.game.mainBaseRestrictedZone.blindnessAmplifier());
        assertEquals(2, seedMap.game.mainBaseRestrictedZone.slownessAmplifier());
        assertEquals(1.5f, seedMap.game.mainBaseRestrictedZone.damagePerCheck());

        // 3. GameConfig.applySnapshot 正确写入运行时配置
        GameConfig.applySnapshot(seedMap.game);
        assertEquals(75.0, GameConfig.getMainBaseRestrictedZone().radius());
        assertEquals(1.5f, GameConfig.getMainBaseRestrictedZone().damagePerCheck());

        // 4. 独立 SEED 预设可关闭禁区
        var seedOpen = SituationPresetResolver.resolve(map, "seed_open");
        ActiveMapConfig openMap = map.withSituationPreset(seedOpen);
        assertFalse(openMap.game.mainBaseRestrictedZone.isActive());
        assertEquals(0.0, openMap.game.mainBaseRestrictedZone.radius());
    }

    @Test
    void horizontalDistanceCheckRespectsRadiusAndMultipleMainBases() {
        List<SpawnPointConfig.SpawnPoint> bases = List.of(
            new SpawnPointConfig.SpawnPoint(100.0, 64.0, 0.0, 0f, "主基地 #1"),
            new SpawnPointConfig.SpawnPoint(500.0, 80.0, 500.0, 0f, "主基地 #2")
        );

        // 边界内命中
        var hit1 = MainBaseRestrictedZone.findNearestEnemyBaseHit(100.0, 300.0, "ATTACK", bases, 300.0);
        assertNotNull(hit1);
        assertEquals("ATTACK", hit1.enemyTeam());
        assertEquals(300.0, hit1.distance(), 1e-6);

        // 边界外未命中
        assertNull(MainBaseRestrictedZone.findNearestEnemyBaseHit(100.0, 300.1, "ATTACK", bases, 300.0));

        // 命中第二主基地
        var hit2 = MainBaseRestrictedZone.findNearestEnemyBaseHit(530.0, 540.0, "ATTACK", bases, 100.0);
        assertNotNull(hit2);
        assertEquals(50.0, hit2.distance(), 1e-6);

        // 半径为 0 时永远不命中
        assertNull(MainBaseRestrictedZone.findNearestEnemyBaseHit(100.0, 0.0, "ATTACK", bases, 0.0));
    }

    private static Path createMinimalMap(Path mapDir, String gameJson) throws Exception {
        Files.createDirectories(mapDir.resolve("region"));
        Path esConfig = Files.createDirectories(mapDir.resolve("EsConfig"));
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

        Files.writeString(esConfig.resolve("game.json"), gameJson, StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("spawn_points.json"), """
            {"spawnPoints":{"ATTACK":{"x":100.5,"y":65,"z":0.5,"yaw":0},"DEFEND":{"x":-100.5,"y":65,"z":0.5,"yaw":180}}}
            """, StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("outposts.json"), "{\"outposts\":[]}", StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("bastion.json"), "{\"bastion\":{}}", StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("logistics.json"), "{\"logistics\":{}}", StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("team_pack.json"), "{\"team_pack\":{}}", StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("VehSpawn.json"), """
            {"VehTypes":["apc"],"spawn_points":{"apc":[{"id":"apc_1","attack":{"x":10,"y":64,"z":10,"yaw":0},"defend":{"x":-10,"y":64,"z":-10,"yaw":180}}]}}
            """, StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("SquadTypes.json"), "{\"types\":[]}", StandardCharsets.UTF_8);
        Files.writeString(esConfig.resolve("TacticalMap.json"), """
            {"topLeftX":-512,"topLeftZ":-512,"bottomRightX":512,"bottomRightZ":512,"initialRange":512,"minimumRange":64,"backgroundImage":"","showGrid":true,"showLabels":true}
            """, StandardCharsets.UTF_8);
        return mapDir;
    }
}
