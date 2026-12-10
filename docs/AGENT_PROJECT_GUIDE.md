# STM 模组项目接手指南

STM 是运行在 Minecraft 1.20.1、Forge 47.x 上的小队协作服务器。Espetro 管理一局比赛的生命周期。玩家在主城组队，投票选择地图和模式，加入阵营、编制和小队，选择职业与出生点后部署。战斗会改变据点、兵力和个人统计，回合结束后结算并归档。要追一个游戏内问题，通常需要同时找到**谁决定状态、谁把状态发给玩家、谁负责画出来**。

本文按 2026-12-09 本机源码和预发布客户端整理。文中的版本和路径是接手定位用的快照。跨机器时先确认工作树、模组 ID 和目标实例。

## 从任务找到仓库

本机主项目目录为 `D:\minecraft\modp`。下表中的 Java 类名可在对应仓库用 `rg --files | rg 类名` 定位。

| 项目与本机位置 | 负责的内容 | 建议先读 |
| --- | --- | --- |
| **Espetro** · `Espetro` · `1.20.1` | 战局阶段、地图投票、阵营与编制、组队和小队、职业与部署、兵力、载具、工事和后勤。客户端包括主城 J 菜单、战术面板外框、轮盘业务和小队 HUD。 | `org.espetro.Espetro`、`EspetroClient`、`GameStateManager`、`EspetroAPI` |
| **ESPoints** · 常规模式用下节列出的 worktree | 服务端选据点预设与路线、判定占领和阵营可见性；客户端绘制战术地图、据点 HUD、标记和连线。地图嵌在 Espetro 战术面板里。 | `ESPointsMod`、`EspetroBattlefieldIntegration`、`CapturePointManager`、`ClientBattleState`、`TacticalMapHUD` |
| **EsRadial** · `EsRadial` | 通用轮盘。扇区几何、选区和布局在 `core`，Forge 客户端控件和渲染在 `forge`。指挥、装卸、补给等动作的资格判定和执行由调用方实现。 | `core/src/main/java/org/esradial/core`、`RadialMenuBuilder`；Espetro 侧看 `TacticalRadialController`、`VehicleWheelController` |
| **EsVoice** · `EsVoice` · `main` | 基于 Simple Voice Chat 的战术语音。小队与指挥频道读取 Espetro 阵营和身份；播放设备、输入和音量问题从语音工程查起。编制入场音乐、据点播报则从 Espetro 音频代码查起。 | `org.esvoice.Esvoice`、`VoiceChannelRouter`、`EsvoiceVoiceKeys`、`WelcomeClient`；另见 Espetro 的 `FactionAudioCoordinator` |
| **RealGrisly** · `realgrisly` | 倒地、濒死、救援及其同步。小队名单图标由显示名单的一侧绘制，救起计分在 Espetro 和 RealGrisly 的交界处。 | `DownedState`、`DownedClient`、Espetro 的 `CompletedReviveMixin` |
| **EsICO** · Mod ID `esico` | Espetro 可选的体力集成。载具上车和换座读条在 Espetro。预发布客户端有 `esico-1.0.0.jar`；本次在主项目相邻目录未定位到 EsICO 源码。 | Espetro 的 `build.gradle`、`META-INF/mods.toml` 及 `rg -in esico src/main/java` |
| **EsUI** · `EsUI` | 基于 ApricityUI 的独立工程，含数据包驱动的多页提示、轮盘和编辑器，也有本地开发实例 `EsUI/run`。开发实例里预览 Espetro 菜单时，实际菜单代码仍应追到对应模组。 | `EsUI/README.md`、`org.kaguya.esui.Esui`、`EsUI/build.gradle`；该目录本次未检测到 Git 仓库 |

### ESPoints 有两条开发线

| 用途 | 本机工作树 | 本次核对的分支与源码版本 |
| --- | --- | --- |
| 常规 AAS / RAAS、按模式投票、战争迷雾、拉点倍率、锁标 HUD | `C:\Users\Administrator\.codex\worktrees\map-mode-vote\EsPoints` | `codex/map-mode-vote`，1.1.3。最近部署到预发布客户端的常规包从这里构建。 |
| KOTH / 山头模式 | `D:\minecraft\modp\EsPoints` | `espetro_hill_pigs`，1.1.4。对接了 KOTH 专用阶段。 |

用 `git -C D:\minecraft\modp\EsPoints worktree list` 找到对应目录，然后在目标目录运行 `git status --short --branch`。本机还有 detached 的 `EsPoints-raasfix2`。常规工作树与另一个工作树可以具有相同 HEAD 和不同的未提交源码；仅比较提交号或挑选版本号最大的 JAR 都可能选错实现。Espetro 的 `build.gradle` 还明确排除了历史目录 `com/example/hcrpoints/**`；当前据点玩法源码在 ESPoints 的 `com/example/espoints`。

## 一局比赛如何跨模组运行

1. **选图与开局。** Espetro 的 `MapVoteManager` 收集选票，`GameStateManager` 推进阶段，`BattlefieldContext` 激活本局地图。常规线按“地图 + 模式”出票；同模式多份点位方案在开局抽取。阶段和转场细节分别查 `GamePhase` 和 `GameStateManager`。
2. **装载据点。** Espetro 发出 `BattlefieldLifecycleEvent.Activated`；ESPoints 的 `EspetroBattlefieldIntegration` 接收地图路径、模式和种子，交给 `PointsPresetLoader`、`TeamfightJsonConfig` 和 `ObjectiveLayout`。ESPoints 将最终模式及路线回写 Espetro。排查“两边以为是不同模式”时从这一段查。
3. **部署与作战。** Espetro 校验入队、职业、载具、出生点和开局限制；ESPoints 按有效玩家、据点归属和前线计算进度。ESPoints 确认占领奖励后通过 `EspetroAPI.modifyTeamTroops` 修改 Espetro 的权威票数。改奖励金额看 ESPoints；改开局票数、票数记录或载具首次刷新看 Espetro。
4. **向玩家显示。** 服务端按接收者阵营生成据点快照，经 `SyncCapturePointsMessage` 送到 `ClientBattleState`。地图与步兵据点 HUD 读取这份快照。玩家在客户端点按钮后由服务端复核资格；调整画面时要能区分服务器发错、客户端缓存陈旧和绘制错位。
5. **结算与清理。** 结算、兵力变化与玩家统计在 Espetro。主城战局回顾由 `LobbyArchive` 读写游戏根目录的 `EsRecord`，位置采样间隔为 1,200 个服务器 tick。清理后重新开局要检查双方状态、可见据点与缓存是否重新初始化。

### 常见修改应从哪处追

| 游戏内现象 | 第一个检查点 | 接着检查 |
| --- | --- | --- |
| 战术面板侧栏、职业变体、装备预览或部署按钮异常 | Espetro 的 `UnifiedDeployScreen` | `ClassCountManager`、`ClassLoadoutPreviewResolver`，以及相应请求包的服务端处理 |
| 地图显示错误据点，或未探明点泄露 | ESPoints 的 `CapturePointManager.getSerializablePointsForMap` | `RaasDiscovery`、`ObjectiveMapRules`、`CapturePointPresentation`；声音另查 `CaptureVoiceFallback` 和 Espetro 的 `FactionAudioCoordinator` |
| 拉点倍率、进度条箭头或锁标不一致 | ESPoints 的 `CapturePoint`、`CaptureProgressIntegrator` | 检查服务端有效人数、序列化的 `progressArrows`、`ClientBattleState`、`CurrentCapturePointHUD` |
| 地图标点、路线或队员连线异常 | ESPoints 的 `TacticalMarkerManager`、`TacticalMapHUD` | 区分标记所有者、接收阵营和地图显示设置；指挥轮盘入口还会经过 Espetro |
| 载具开局 CD、不能发动、补给轮盘选项异常 | Espetro 的 `VehicleConfig`、`VehicleManager`、`EngineStartGate` | 首次部署延迟、摧毁后刷新和引擎锁是三处独立规则；轮盘交互看 `VehicleWheelController` |
| 主城菜单、匹配邀请或战局回顾异常 | Espetro 的 `LobbyScreen`、`PartyManager`、`LobbyArchive` | `LobbyQueryPacket` 与服务端查询结果；页面快捷键可被玩家重绑 |

常规线当前约定：RAAS 双方各自探明点位，已探明点在本局持续可见；前线实际丢失归属才回退。AAS 与 RAAS 都按点内净人数优势计算拉点速度，平手暂停，净多 1–3、4–7、8–11、12 人以上（含 12）依次为 1、2、3、4 倍。已知锁定点可显示 HUD，未探明点继续由服务器过滤。[AAS / RAAS 配置与验收](RAAS_ADAPTER.md)

## 运行数据、依赖与开发实例

| 位置或依赖 | 接手时的用途 |
| --- | --- |
| 实例根目录的 `EsWorld/<地图>/` | 地图模板和地图级配置。查 `EsConfig/game.json`、`EsConfig/TacticalMap.json`、`Points/*.json`；旧地图还可能用 `EsConfig/CapturePoints.json`。运行中的战场维度与地图模板分开。 |
| 实例根目录的 `EsFactions/`、`EsAudio/`、`kubejs/` | 分别检查实际加载的编制与职业资源、编制音频、脚本注册及效果。仓库示例、桌面编制副本和实例中的生效文件可能不同。 |
| `D:\minecraft\squadMC预发布测试\versions\Squad预发布测试` | 当前预发布客户端。运行包在 `mods/`，日志在 `logs/`，最近替换的旧包在 `backups/` 下。EsUI 的开发实例另在 `D:\minecraft\modp\EsUI\run`。 |
| ApricityUI、AuraTip、OELib、TetrachordLib、KubeJS | Espetro 当前清单声明的基础依赖，另有 Rhino、Architectury、Forge 和 Minecraft。Espetro 在客户端还要求 EsRadial 和 FancyMenu。EsVoice 当前检出的源码另声明了 MUtil 与 Voice Chat API。每个工程的准确版本、端别查各自的 `mods.toml` 与 `gradle.properties`。 |
| Superb Warfare 及载具附属 | 本机 `GScode` 对应 `dragonrise_reforge`，`Frontline-Combat-Pack` 对应 `fcp`，`vehicle-addition` 对应 `sbw_addition`。车型、武器或引擎本身的问题应核对提供该实体的工程和生效的数据包；Espetro 负责战局内的部署、资格和票数等集成。 |

依赖有方向：Espetro 将 ESPoints 声明为可选，而常规 ESPoints 要求 Espetro。常规 ESPoints 与 KOTH 工作树对 Ping Wheel、EsRadial 等依赖的端别声明也有差异。本机预发布实例的 EsRadial 和 EsVoice 文件名分别为 `0.3.3a` 和 `1.0.1-finala`，当前检出工程的 `gradle.properties` 则为 `0.3.3` 和 `1.0.0-final`。涉及替换这两个包时，先核对 JAR 内部元数据和产物来源。

## 在本机复现常规线构建

Espetro 与 ESPoints 使用 Java 17 工具链。当前 Espetro 源码版本为 1.1.7，Forge 47.4.22；常规 ESPoints 为 1.1.3，Forge 47.4.20。下面是 PowerShell 命令，适用于本机已缓存 ForgeGradle 依赖的环境。

```powershell
$modRoot = 'D:\minecraft\modp'
$espetro = Join-Path $modRoot 'Espetro'
$espoints = 'C:\Users\Administrator\.codex\worktrees\map-mode-vote\EsPoints'
$aura = 'D:\minecraft\Java\Projects\AuraTip\build\libs\auratip-forge-1.20.1-1.1.3-beta-espetro.1.jar'

# 先生成 ESPoints 可以读取的 Espetro JAR，再单独运行 Espetro 全量测试。
& "$espetro\gradlew.bat" -p $espetro --offline "-PauratipJar=$aura" jar
& "$espetro\gradlew.bat" -p $espetro --offline "-PauratipJar=$aura" test

# 显式指定 -p，使用主目录的 wrapper 构建常规模式工作树。
$deps = Join-Path $env:TEMP 'stm-mode-deps.init.gradle'
& "$modRoot\EsPoints\gradlew.bat" -p $espoints --offline -I $deps '-Pespetro_version=1.1.7' build
```

上例的 `$deps` 是本机临时 Gradle 初始化脚本。换机器或临时目录被清理后，可将下列内容保存到该路径，并按实际位置调整两个构建目录：

```groovy
beforeProject { project ->
    project.repositories.flatDir {
        dirs 'D:/minecraft/Java/Projects/Tetrachord-Lib/build/libs',
             'D:/minecraft/modp/Espetro/build/libs'
    }
}
```

JAR 在各自工作树的 `build/libs/`；EsRadial 的 Forge 包在 `forge/build/libs/`。分别检查每条 Gradle 命令的退出码、`build/test-results/test/` 和测试报告，避免把“生成了 JAR”写成“所有测试通过”。改同步包时两端要核对协议；本次核对的 Espetro 协议为 `1.44`、常规 ESPoints 为 `25`。两者均在各自网络注册类中做版本匹配。

**最近一次预发布交付（2026-12-09）**：客户端已替换 Espetro 1.1.7 和常规 ESPoints 1.1.3，并比对构建包与目标文件的 SHA-256。ESPoints 的 131 项离线验证全部通过，其中 7 项双白场景由临时测试目录注入，单独运行仓库默认测试时数量会不同。Espetro 通过 219/236，17 个失败用例与改动前对照完全一致，涉及测试环境、资源及旧断言。此记录只证明该次客户端交付；联机行为仍取决于服务器实际加载的包。后续交接应记录目标实例、工作树、测试结果和目标 JAR 哈希。

## 延伸阅读

- 地图、编制和后勤配置：[配置入口](CONFIGURATION.md)、[后勤配置](LOGISTICS_CONFIG.md)。
- 屏幕和轮盘分工：[UI 风格指南](ui-style-guide.md)、[EsRadial 集成](esradial-integration.md)。
- 脚本与指挥官技能：[KubeJS 集成](KUBEJS_INTEGRATION.md)、[指挥官技能脚本](COMMANDER_SKILL_SCRIPTS.md)。
