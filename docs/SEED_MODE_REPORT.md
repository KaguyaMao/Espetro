# 火力侦察（SEED）模式与管理预设战局制作报告

> 日期：2026-12-09 · 适用版本：Espetro `1.1.7`（协议 `1.44`） / ESPoints 常规线 `1.1.3`（协议 `25`）

## 1. 需求对照与实现总览

| 需求项 | 实现策略与落点 | 当前状态 |
| --- | --- | --- |
| **1. 主基地位置可不同于 AAS / RAAS，单独在点位中配置** | 在 `Espetro` 的 `SpawnPointsSnapshot` 解析 `Points/*.json` 内的主基地覆盖，仅在 `SEED` 模式下替换 `ActiveMapConfig.spawnPoints`；自动同步给区块预载、主基地无敌区、主基地无限弹药箱、部署界面与 ESPoints 战术地图。 | 已实现并验证 |
| **2. 无任何载具与车辆** | 在 `Espetro` 全链路拦截：`ActiveMapConfig` 使用 `VehSpawnSnapshot.empty()` 并跳过两栖舰船；`VehicleConfig` 不注册任何载具；`VehicleManager` 拦截部署/首发/自动重生/载具坑及主基地载具补给站；`FactionDataLoader` 在 `SEED` 模式下免除 `VehSpawn.json` 载具槽兼容性校验。 | 已实现并验证 |
| **3. 其余整体与 RAAS 类似** | `TeamDisplayNames.isSymmetricMode` 纳入 `SEED`（阵营 A/B、对称起始票数、无攻方等待屏障、无防守前哨、客户端按阵营快照触发据点语音）；ESPoints 对 `SEED` 启用 `raasFrontline = true`（对向推线、独立探明战争迷雾、1–4 倍拉点速率、白旗/夺敌加票、全占扣票与锁标 HUD），同时保留模式名 `SEED`。 | 已实现并验证 |
| **4. 不会出现在票池中** | `ESPointsMapSnapshot` 拆分 `supportedModes`（含 `SEED`）与 `voteModes`（仅 `AAS`/`RAAS`）；`MapVoteManager` 自动排除无投票模式的地图（纯 `SEED` 地图可正常注册，不进投票池）。 | 已实现并验证 |
| **5. 功能优先在 Espetro 实现** | 主基地覆盖、禁载具、票池排除、点位序列解析与 `/espetro situationset` 流程全部在 `Espetro` 实现；`ESPoints` 仅在据点加载边界增加 `SEED` 识别与显式预设/路线透传，未改动任何网络协议版本。 | 已实现并验证 |
| **6. 管理预设战局跳过投票直入部署** | 新增 `/espetro situationset <地图> <点位序列> <队伍A编制> <队伍B编制>`（OP 2 级 + 全参数补全），装载地图后跳过地图投票、揭示、指挥官投票、编制投票与编制揭示，自动均分在线玩家并直接进入 `DEPLOYING` 阶段。 | 已实现并验证 |

---

## 2. 地图作者 SEED 点位制作指南

### 2.1 目录位置

将 `SEED` 点位预设放在地图模板的 `Points/` 目录下（与现有 AAS / RAAS 预设同级）：

```text
EsWorld/<地图名>/
  EsConfig/
    game.json
    spawn_points.json       # AAS / RAAS 默认主基地（SEED 未单独配置时作为回退）
    TacticalMap.json
    VehSpawn.json           # 地图基础校验仍需存在，但 SEED 模式下完全不生效
  Points/
    aas_main.json           # 进入票池
    raas_valley.json        # 进入票池
    seed_skirmish.json      # 仅 SEED：不进入票池，供 situationset 使用
```

### 2.2 独立 SEED 预设示例（带独立主基地）

```json
{
  "modes": ["SEED"],
  "neutralCaptureReinforcement": 50,
  "enemyCaptureReinforcement": 100,
  "ticketBleedPerSecond": 1,
  "spawnPoints": {
    "ATTACK": { "x": 30.5, "y": 64, "z": 5.5, "yaw": 90, "name": "A方侦察基地" },
    "DEFEND": { "x": -30.5, "y": 64, "z": -5.5, "yaw": -90, "name": "B方侦察基地" }
  },
  "raas": {
    "points": [
      { "id": "north_farm", "pos1": [-16, 60, -24], "pos2": [16, 76, 8] },
      { "id": "center_bridge", "pos1": [-12, 60, 24], "pos2": [12, 76, 48] }
    ],
    "lanes": [
      { "id": "center_only", "stages": [["center_bridge"]] },
      { "id": "two_stage", "stages": [["north_farm"], ["center_bridge"]] }
    ]
  }
}
```

> 常规 `RAAS` 的 `raas.lanes` 要求至少 3 个阶段；`SEED` 模式的 `raas.lanes` 允许 **1 个及以上阶段**，也同样支持固定 `plannedPoints` 写法。

### 2.3 独立主基地配置规则

- **字段优先级**（仅在 `SEED` 模式下生效）：
  1. `seedSpawnPoints` / `seed_spawn_points`
  2. `seed.spawnPoints` / `seed.spawn_points` / `seed.mainBases` / `seed.main_bases`
  3. `spawnPoints` / `spawn_points` / `mainBases` / `main_bases`
- **阵营键兼容**：
  - 阵营 A：`ATTACK`、`attack`、`teamA`、`TEAM_A`、`A`
  - 阵营 B：`DEFEND`、`defend`、`teamB`、`TEAM_B`、`B`
- **点位格式兼容**：单主基地对象 `{x, y, z, yaw?, name?}`、多主基地数组 `[{...}, ...]`（最多 8 个）、或坐标简写数组 `[x, y, z]`。
- **单侧回退**：仅覆盖一侧时，另一侧自动沿用 `EsConfig/spawn_points.json`；两侧均未写时全部回退地图默认主基地。
- **与 RAAS 共用预设**：`"modes": ["RAAS", "SEED"]` 的预设运行 `RAAS` 时仍使用 `EsConfig/spawn_points.json`，运行 `SEED` 时才会启用预设中的独立主基地。
- **主基地无敌区覆盖（1.1.9 起）**：预设可额外声明 `seedMainBaseInvulnerabilityZone`（或 `seed_main_base_invulnerability_zone`、`seedMainBaseInvulnerability`、`seed.main_base_invulnerability`）对象 `{ "enabled": true, "radius": 10.0 }`，或简写 `seed_main_base_invulnerability_radius` / `main_base_invulnerability_radius`；未声明时沿用地图 `game.json` 的 `main_base_invulnerability_radius`（默认 150）。`enabled=false` 等价于半径 0（关闭该局无敌区）。

### 2.4 服务器编辑模式纯指令制作 SEED 点位

```text
/espetro edit <地图文件夹名>
/espetro edit in
/espetro edit capture newseed seed_center      # 新建干净的 Points/seed_center.json（自动带 ["SEED"]）
/espetro edit point corner A                   # 站两处对角各执行一次
/espetro edit point apply A 1                  # 提交据点 A 到阶段 1
/espetro edit seedspawn attack                 # 设阵营A独立主基地（不改 spawn_points.json）
/espetro edit seedspawn defend                 # 设阵营B独立主基地（不改 spawn_points.json）
/espetro edit seedspawn show                   # 粒子预览（clear 可清除并回退默认主基地）
/espetro edit configsave                       # 仅写回 Points/seed_center.json，重启生效
```

---

## 3. 管理员预设战局使用说明

```text
/espetro situationset <地图> <点位序列> <队伍A编制> <队伍B编制>
```

- 权限：管理员（OP 2 级），支持全参数 Tab 补全。
- 前置条件：主城阶段（非对局中），至少 1 名在线玩家。
- `<点位序列>` 支持写法：
  - `seed_skirmish` / `seed_skirmish.json`（指定预设文件）
  - `"seed_skirmish:center_only"`（指定预设 + 路线）
  - `"SEED:shared_lane"` / `"shared_lane@SEED"` / `"SEED:shared_lane:south"`（多模式预设显式指定模式与可选路线）
  - `CapturePoints` / `default`（旧版 `EsConfig/CapturePoints.json`）
  - `SEED` / `RAAS` / `AAS`（按模式从预设池随机抽取）
- 执行后跳过地图投票、揭示、指挥官投票、编制投票与编制揭示，自动均分玩家并直接开战；`SEED` 模式**没有部署阶段**（不等布防倒计时，装载完成即进入 `BATTLE`，玩家仍按原有流程一次性选择职业与部署点），`AAS`/`RAAS` 仍进入 `DEPLOYING` 部署阶段。

---

## 4. 本地理论验证与客户端部署交付记录

### 4.1 测试结果

- **Espetro 定向回归**：29 / 29 全部通过（含新增 `SeedModeAndSituationSetTest` 7 项，含地图编辑 `newseed`/`seedspawn` 验证）。
- **Espetro 全量对照**：224 / 242 通过（17 项既有失败与 2026-12-09 基线一致，另 1 项受前置 `FortificationConfigTest` 同 JVM `Registries` 静态初始化异常连带影响，独立运行全部通过）。
- **ESPoints 常规线全量**：126 / 126 全部通过（退出码 0）。

### 4.2 预发布客户端交付记录（2026-12-09）

- **目标实例**：`D:\minecraft\squadMC预发布测试\versions\Squad预发布测试\mods`
- **备份目录**：`D:\minecraft\squadMC预发布测试\versions\Squad预发布测试\backups\seed-edit-20261210-002213`
- **构建工作树**：
  - Espetro：`D:\minecraft\modp\Espetro`（`1.20.1`）
  - ESPoints：`C:\Users\Administrator\.codex\worktrees\map-mode-vote\EsPoints`（`codex/map-mode-vote`）
- **产物与 SHA-256 核对**：
  - `espetro-1.1.7.jar`（9,651,300 字节）：`D185910952B7BC8537D01C09D0C73C144820CCDB5A743797168648F5B763CAE6`（源/目标一致）
  - `espoints-1.1.3.jar`（2,598,395 字节）：`0DF93BCCFA17EE7937E1E2C56725B8F8A4E1871E73454A628B79BA78EBE80DD5`（源/目标一致）

---

## 5. 1.1.9 更新：SEED 无敌区覆盖 + 无部署阶段

> 日期：2026-12-10 · Espetro `1.1.9`（协议保持 `1.45`，无网络变更）

### 5.1 SEED 预设覆盖主基地无敌区

- 新增 `org.espetro.mapconfig.MainBaseInvulnerabilityZoneConfig`，解析顺序与禁区一致：
  1. 顶层 `seedMainBaseInvulnerabilityZone` / `seed_main_base_invulnerability_zone`（别名 `seedMainBaseInvulnerability` / `seed_main_base_invulnerability`）
  2. `seed.main_base_invulnerability_zone` / `seed.mainBaseInvulnerabilityZone`（别名 `main_base_invulnerability`）
  3. 顶层通用对象 `main_base_invulnerability_zone` / `mainBaseInvulnerabilityZone`
  4. 简写字段 `seed_main_base_invulnerability_radius`、`main_base_invulnerability_radius`、`seed_invulnerability_radius`，以及对应的 `*_enabled`
- SEED 局解析出的覆盖值通过 `ActiveMapConfig.forRound` / `withSituationPreset` 写入 `GameSettingsSnapshot`，
  再由 `GameConfigBridge.apply` 灌入 `GameConfig.getMainBaseInvulnerabilityRadius()`，
  `MainBaseProtection` 无需改动即按新半径判定（中心仍为该队第一个主基地点）。
- 地图级默认仍读取 `EsConfig/game.json` 的 `main_base_invulnerability_radius`（缺省 150）。
- 萧风谷 `seed1.json` 已同步写入 `seedMainBaseInvulnerabilityZone { enabled: true, radius: 10.0 }`，与禁区半径 10 对齐。

### 5.2 SEED 无部署阶段

- `GameStateManager.startDeploying()` 在完成部署初始化后调用 `skipsDeployPhase(...)`：
  `SEED` 模式打日志 `SEED 模式无部署阶段，直接进入对战` 并立即 `startBattle()`，不再等待 `deploy_timeout_seconds`。
- 玩家仍沿用原开战流程（选择职业 + 选择部署点后一次性落地），但不再有布防倒计时；`AAS`/`RAAS` 行为不变。
- `/espetro situationset` 的返回文案在 SEED 下变为「装载完成后将直接进入对战（SEED 无部署阶段）」。

