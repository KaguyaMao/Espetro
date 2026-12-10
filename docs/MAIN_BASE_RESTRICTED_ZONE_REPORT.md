# 主基地禁区警告内置化改造报告

> 日期：2026-12-10 · 适用版本：Espetro `1.1.7`（协议 `1.44`，未变更网络协议）

## 1. 改造目标与对照

将原服务器侧 KubeJS 脚本「主基地禁区警告」完整迁入 `Espetro` 模组原生实现，并补齐多图与 `SEED` 模式的精细化配置能力：

| 项目 | 原 KubeJS 脚本 | 模组内置实现 |
| --- | --- | --- |
| **运行机制** | 全局固定常量，依赖 `ServerEvents.tick` + Rhino 反射调用 | Forge `TickEvent.ServerTickEvent` 原生实现，同时兼容独立服务端与集成服务端 |
| **地图差异化** | 全局统一 300 格，无法区分大小图 | 支持每张地图在 `EsWorld/<地图>/EsConfig/game.json` 单独配置半径、惩罚与开关 |
| **SEED 差异化** | 无法针对 `SEED` 近距主基地单独调整 | 支持在 `EsWorld/<地图>/Points/<seed>.json` 按点位预设覆盖全部或部分字段（不影响同图 AAS / RAAS） |
| **多主基地支持** | 仅检测单点 `Espetro.getSpawnPoint` | 遍历 `SpawnPointConfig.getSpawnPoints(enemyTeam)` 全部敌方主基地 |
| **标题节奏稳定性** | 依赖全局 tick 取模，首帧延迟且非倍数周期会跳拍 | 按玩家独立记录 `LAST_TITLE_TICK`：踏入瞬间立即提示，随后严格按 `title_ticks` 续推 |
| **掉血惩罚扩展** | 需手工修改脚本代码 | 内置 `damage_per_check` 字段，JSON 直接可配 |

---

## 2. 配置字段参考

### 2.1 完整参数表

| JSON 字段 | 别名兼容 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `enabled` | `main_base_restricted_enabled` | boolean | `true` | 总开关；`false` 关闭禁区 |
| `radius` | `main_base_restricted_radius` / `restricted_radius` | double | `300.0` | 敌方主基地水平禁区半径（格）；`<= 0` 自动关闭 |
| `check_ticks` | `checkTicks` / `check_interval_ticks` | int | `10` | 检查周期（tick，10 = 0.5 秒） |
| `title_ticks` | `titleTicks` / `title_interval_ticks` | int | `20` | 大标题重推周期（tick，20 = 1 秒） |
| `glow_ticks` | `glowTicks` | int | `60` | 穿墙发光持续时间（tick）；`0` 关闭发光 |
| `blindness_level` | `blindnessLevel` / `blindness_amplifier` / `punish_blindness` | int | `0` | 失明效果等级（`0` = I 级，`-1` = 关闭） |
| `slowness_level` | `slownessLevel` / `slowness_amplifier` / `punish_slowness` | int | `1` | 缓慢效果等级（`1` = II 级，`-1` = 关闭） |
| `punish_ticks` | `punishTicks` | int | `60` | 失明与缓慢持续时间（tick） |
| `damage_per_check` | `damagePerCheck` / `damage` | float | `0.0` | 每次检查造成的通用伤害（`0` 不掉血；`2.0` = 每周期 1 颗心） |
| `title` | — | string | `§c§l请回到正常作战区域内` | 主标题文案 |
| `subtitle` | — | string | `§e你已进入敌方主基地禁区` | 副标题文案 |

### 2.2 地图级配置（`EsConfig/game.json`）

```json
{
  "main_base_restricted_zone": {
    "enabled": true,
    "radius": 240.0,
    "check_ticks": 10,
    "title_ticks": 20,
    "glow_ticks": 60,
    "blindness_level": 0,
    "slowness_level": 1,
    "punish_ticks": 60,
    "damage_per_check": 0.0,
    "title": "§c§l请回到正常作战区域内",
    "subtitle": "§e你已进入敌方主基地禁区"
  }
}
```

也支持在 `"game"` 节点内直接简写 `"main_base_restricted_radius": 180.0`（填 `0` 关闭）。

### 2.3 SEED 点位预设覆盖（`Points/<seed>.json`）

仅在运行 `SEED` 模式时生效；未写字段自动继承该地图 `game.json`：

```json
{
  "modes": ["SEED"],
  "main_base_restricted_zone": {
    "radius": 75.0,
    "blindness_level": -1,
    "damage_per_check": 1.5
  }
}
```

- 优先级：`seedMainBaseRestrictedZone` / `seed_main_base_restricted_zone` > `seed.main_base_restricted_zone` > 顶层 `main_base_restricted_zone` > 顶层简写 `seed_restricted_radius` / `main_base_restricted_radius`。
- 简写 `"main_base_restricted_radius": 0` 可单独关闭该 SEED 预设的主基地禁区。

---

## 3. 代码变更清单（`D:\minecraft\modp\Espetro`）

- `src/main/java/org/espetro/mapconfig/MainBaseRestrictedZoneConfig.java`：新增配置模型、地图解析与 SEED 覆盖合并。
- `src/main/java/org/espetro/protection/MainBaseRestrictedZone.java`：新增服务端主基地禁区检测、效果/伤害/标题推送与重置逻辑。
- `src/main/java/org/espetro/mapconfig/GameSettingsSnapshot.java`、`src/main/java/org/espetro/config/GameConfig.java`、`src/main/java/org/espetro/mapconfig/ExternalConfigBootstrap.java`：接入 `game.json` 解析、运行时快照与默认模板。
- `src/main/java/org/espetro/mapconfig/SituationPresetResolver.java`、`src/main/java/org/espetro/mapconfig/ActiveMapConfig.java`、`src/main/java/org/espetro/mapconfig/BattlefieldContext.java`：接入 SEED 点位覆盖与对局清理重置。
- `src/test/java/org/espetro/protection/MainBaseRestrictedZoneTest.java`：新增 4 项单元测试。

---

## 4. 验证与客户端部署交付记录（2026-12-10）

- **定向测试**：32 / 32 通过（`MainBaseRestrictedZoneTest` 4 项、`MainBaseProtectionTest` 2 项、`GameSettingsSnapshotTest` 5 项、`SeedModeAndSituationSetTest` 7 项、`ESPointsMapSnapshotTest` 9 项、`ExternalMapConfigTest` 5 项）。
- **预发布客户端目标**：`D:\minecraft\squadMC预发布测试\versions\Squad预发布测试\mods\espetro-1.1.7.jar`
- **旧包备份**：`D:\minecraft\squadMC预发布测试\versions\Squad预发布测试\backups\base-zone-20261210-131534`
- **产物校验**：`9,663,806` 字节，SHA-256 `6B14091A8D4B514D4064E9FC30BA28BFE648E7CBE63B022E06982913DE75AF29`（源/目标一致）。
- **上线提醒**：服务端同步更新此 JAR 后，请移除或禁用服务端 `kubejs/server_scripts/` 中旧的主基地禁区脚本。
