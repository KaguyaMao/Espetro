# SquadMC 客户端 / 模组综合更新报告（2026-12-14）

> 本次更新涉及 **Espetro (`1.1.9`)**、**ESPoints (`1.1.9`)**、**EsVoice (`1.1.9`)**、**RealGrisly (`1.0.0`)** 四个模组，**未在 ES 系列之间或对外部模组新增任何编译期或运行期前置依赖**。全部更新已完成单元测试、构建与预发布测试客户端部署。

---

## 一、默认键位调整与冲突消除

| 功能 | 所属模组 | KeyMapping ID | 变更前 | 变更后 | 说明 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **战术面板 / 主城浏览器** | Espetro | `key.espetro.team` / `key.espetro.class` | `K` / `J` | **`Caps Lock`** | 统一键位 |
| **战术交互轮盘（长按）** | Espetro | `key.espetro.radial` | `Left Alt` | **`T`** | 配合整合包聊天键 `Enter` |
| **关闭局内小贴士（新增）** | Espetro | `key.espetro.dismiss_tip` | — | **`Y`** | 有小贴士时最高优先级消费 `Y` 关闭贴士，不触发 `key.espetro.squad_hud` 小队名单切换 |
| **小地图 / 战术地图** | ESPoints | `key.espoints.tactical_map` | `V` | **`M`** | 解除与 EsVoice 公共语音 `V` 键冲突 |
| **麦克风静音** | EsVoice | `key.esvoice.mute_microphone` | `M` | **未绑定** | 解除与 ESPoints 小地图 `M` 键冲突 |

- 同步更新了中英文语言文件中的键位与教程文案（`zh_cn.json` / `en_us.json`）。

---

## 二、全量可配置局内小贴士系统（Espetro）

### 1. 架构与可配置性
- **服务端外部配置**：`config/espetro/tips.json`（首次启动自动生成全部 **24 条**默认小贴士，支持全局开关、滑入/滑出时长、面板宽度、垂直锚点、单条启用/标题/正文/分类/强调色/自动关闭秒数/冷却/队列优先级）。
- **动态键位与变量占位符**：客户端实时遍历原版 `options.keyMappings` 解析所有 `{key:...}`（跨 EsVoice / Espetro / ESPoints / SuperbWarfare 等，零硬依赖），未绑定自动回退显示 `未绑定`；同时支持 `{group}`、`{old_role}`、`{fortification}` 等运行时变量。
- **网络同步（Espetro 协议 `1.46`）**：新增 `InGameTipConfigSyncPacket`、`InGameTipTriggerPacket`、`InGameTipControlPacket`。
- **管理指令**：
  - `/espetro tips reload`：热重载 `tips.json` 并实时同步全服在线客户端；
  - `/espetro tips list`：列出全部小贴士 ID、分类及启停状态；
  - `/espetro tips reset [玩家]`：重置新手提示已读记录（本地持久化于 `config/espetro-tips-seen.json`）；
  - `/espetro tips test <tipId>`：立即触发预览任意一条小贴士。

### 2. UI 样式与交互（二次精简重设计）
- **紧凑无边框半透明卡片**：去掉所有外边框、分割线与重阴影，半透明底色（暗色 `0x88101412` / 亮色 `0x99EEF0E8`），默认宽度缩至 `172` 并配合 `0.85x` 缩放。
- **最高层级渲染与控制**：同时挂载于 `RenderGuiEvent.Post` 与 `ScreenEvent.Render.Post`（`EventPriority.LOWEST`、`z = 2000`）；`Y` 键以 `EventPriority.HIGHEST` 拦截关闭（输入框聚焦时不误触发）。
- **底栏与进度条**：`按 [Y] 关闭` 靠右对齐；5 秒常驻提示底部保留 `2px` 倒计时进度条，左下显示剩余秒数，并支持常驻提示优先插队（播完自动恢复原新手提示）。

### 3. 已接入的 24 条触发场景
- **核心新手提示（6 条，按 `Y` 关闭并记录已读）**：首次入服、首次加入战局、首次部署、首次上载具、首次进入 FOB、同 FOB 范围新工事部署。
- **核心常驻提示（4 条，5 秒自动关闭）**：分配至火力组（`你被分配到了 {group} 组`）、职位降级（`你已被从{old_role}降级`）、拆分的晋升提示（`你已被升级为 {group} 组组长` / `你已被升级为小队长`）。
- **扩展提示（14 条）**：队长/火力组长/指挥官/队长首落（4 条）、三大轮盘首次开启（3 条）、载具组员/座位受限/后勤补给车/部署引擎锁定/战斗载具进阶控制（5 条）、首次倒地求援与被踢出小队（2 条）。

---

## 三、倒地 UI 非阻塞化与扶起即死修复（RealGrisly）

### 1. 倒地 UI 不再影响任何其他 UI 开启
- 移除倒地时强占 `mc.screen` 与每 tick 顶回 `DownedScreen` 的逻辑，改为在 `RenderGuiEvent.Post` 以非阻塞 HUD 面板渲染倒地信息与「长按左键放弃」实时进度条；倒地时 Esc 暂停、战术面板（`Caps Lock`）、小地图（`M`）、聊天栏与任意其他模组 UI 均可正常开关，打开其他界面时暂停累计长按放弃。

### 2. 修复「倒地后被扶起立刻死亡」
- **根因**：倒地期间 `PhysicsHooks.tickDowned` 每 tick 将玩家传送至布娃娃躯干中心（平躺离地 `+0.15` 格，`onGround = false`），导致重力持续累加 `player.fallDistance` 至 16–32 格，扶起落地触发 >15 摔落伤害直接命中 `isSpecialDeath()` 秒杀；叠加直接传送至躯干坐标恢复站立易卡墙窒息且仅 1 血无保护帧。
- **修复**：倒地进入与每 tick 清零 `fallDistance` / 火焰 / 氧气消耗；扶起时寻址安全站立点（无方块干涉，兜底至救援者站立位）；传送前后清零摔落距离与速度；扶起设为 `min(maxHealth, 2.0f)` 血量、40 tick 无敌帧与 2 秒环境误杀保护，并清空历史伤害/爆头追踪；将 `KothIntegration` 改为纯反射兼容当前主线 Espetro。

---

## 四、客户端多人游戏界面重构（左 2 : 右 1 无边框毛玻璃 + SLP 扩展）

- **SLP 实时战局探测扩展**：服务端通过 `StatusResponsePacketMixin` 在原版 `ClientboundStatusResponsePacket` JSON 中注入 `"espetro"` 摘要字段（地图名/文件夹、游戏模式、已进行时长、双方编制名称与旗帜、是否主城等待；不含票数等详细战况），兼容原版客户端。
- **原生 2:1 极简无边框毛玻璃 UI**：
  - 复用 FancyMenu `config/fancymenu/slideshows/*/images/` 幻灯片底图与 `FancyMenuGlass` 实时 GPU 毛玻璃；
  - 参考战术面板全面使用无边框毛玻璃按钮 `GlassButton`、无边框毛玻璃搜索框与无边框双栏面板，彻底去掉版面与按钮边缘的所有线条与分割线；左上仅展示「多人游戏」字样；
  - **左 2/3**：筛选（`全部 / 对局中 / 主城等待`）、搜索、刷新、双击直连及完整原版操作栏；
  - **右 1/3**：16:9 地图展示图、游戏模式、实时递增已进行时长、**双方编制与旗帜中性并排展示（无攻防颜色、无票数等详细信息）**；主城阶段显示「主城等待」；不支持的服务器提示「该服务器可能不是支持游戏的服务器」。

---

## 五、`uidev` 预览入口汇总

- 主标题按 **`F8`** 或局内 **`/esui dev`** 新增 **`局内小贴士`**（`/esui dev open tips`）与 **`多人游戏`**（`/esui dev open multiplayer`）两个交互预览页。

---

## 六、测试结果与客户端部署校验

- **Espetro**：`InGameTipConfigTest`（5/5）+ `EspetroServerStatusTest`（3/3）全部通过，`reobfJar` 成功。
- **ESPoints**：全量 `build` 与测试全部通过，`reobfJar` 成功。
- **EsVoice / RealGrisly**：`jar` + `reobfJar` 构建成功。

客户端部署目录：`D:\minecraft\squadMC预发布测试\versions\Squad预发布测试\mods\`

| 模组 JAR | 体积（字节） | 实测 SHA-256 |
| :--- | ---: | :--- |
| `espetro-1.1.9.jar` | 9,789,464 | `80F5A0E7F9715E1E92EC0A108DAC64F2C80BB302E8303C62F6F28C94B4DCC327` |
| `espoints-1.1.9.jar` | 2,598,532 | `88C78BD80CB445DCDCFBB268BD8D6D2283B5F8BA38535B97CC8C20A364884A6F` |
| `esvoice-1.1.9.jar` | 335,280 | `D7EED80B029B63EE0422E3576257392161F9A0F0BAF5DD567E212BA3F70A5939` |
| `realgrisly-1.0.0.jar` | 1,001,925 | `D29DA7C7936C0BC4004ED3964D77ED3B1FAC0FA707EA8A160B1171B82C7D507C` |

> **联机服务端同步提醒**：Espetro 协议已升级至 `1.46`（含小贴士同步与 SLP 状态上报），RealGrisly 扶起即死修复涉及服务端逻辑；联机前请同步替换服务端的 `espetro-1.1.9.jar` 与 `realgrisly-1.0.0.jar`。
