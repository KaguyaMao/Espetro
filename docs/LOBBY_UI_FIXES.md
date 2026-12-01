# 主城大厅（LobbyScreen）五项问题：诊断与修复方案

日期：2026-12-01 ｜ 模组：Espetro 1.1.6 ｜ 相关类：`client/gui/LobbyScreen.java`、`client/gui/LobbyUi.java`、`network/LobbyQueryPacket.java`、`team/FactionDataLoader.java`

> 本文是修复前的诊断记录 + 实施方案。修复按下表顺序执行，1 → 5，其中第 3 项含数据补全与 UI 档位选项。

| # | 问题 | 根因所在 | 改动量 |
|---|---|---|---|
| 1 | 头像不支持双层皮肤 | 只调了 `PlayerFaceRenderer.draw` 的 5 参重载 | 1 行 |
| 2 | 顶栏 logo 重影 | 素材 256×104 被画成 55×22（4.65× 非整数缩放）+ 素材含 2,351 个 alpha 1–15 的毛边像素 | 1 图 + 1 行 |
| 3 | 部分编制看不到载具 | 编制 JSON 缺 `vehicles` 块；服务端单参查询只读该块 | 数据 + 2 文件 |
| 4 | 移除武器入口 | 编制卡的「武器」标签 + 全量轻武器列表页 | 1 文件，约 -30 行 |
| 5 | 伤害曲线显示异常（qbz191） | y 轴从 0 起算 + x 轴上限「最大数字距离 × 1.3」+ 末点 `"infinite"` 钉右边缘 | 1 文件，约 20 行 |

---

## 1. 头像只画了单层皮肤

**现象**：玩家头像不显示皮肤第二层（帽子/发型/外套）。

**根因**：`src/main/java/org/espetro/client/gui/LobbyScreen.java:1097`

```java
net.minecraft.client.gui.components.PlayerFaceRenderer.draw(gui, skin, 11, y, 25);
```

5 参重载只画底层脸（贴图 `8,8,8,8`），不画帽子层（`40,8,8,8`）。1.20.1 的 `PlayerFaceRenderer` 另有 7 参重载：

```
public static void draw(GuiGraphics, ResourceLocation, int, int, int, boolean hat, boolean flip)
```

**修法**：改用 7 参重载并打开 `hat`。编译时确认第 6/7 参含义（hat、flip）后写死。

**验证**：进入主城大厅 → 首页头像显示帽子/发型层。

---

## 2. 顶栏右上角 logo 有重影

**现象**：右上角 logo 边缘发灰、像有一层偏移的虚影。

**根因**（两层叠加）：

1. **绘制比例非整数**：`src/main/java/org/espetro/client/gui/LobbyUi.java:25-26`
   ```java
   int logoW = 55;
   g.blit(LOGO, width - EDGE - logoW - 5, 5, logoW, 22, 0, 0, 256, 104, 256, 104);
   ```
   素材 256×104 被画到 55×22 → 缩放 4.65×，像素字母的 1px 描边被双线性插值抹成两层灰边。
2. **素材本身脏**：`assets/espetro/textures/gui/lobby_logo.png` 实测 26,624 像素中 `alpha=0` 16,218、`alpha 1–15` **2,351**、`alpha 16–234` 2,906、`alpha≥235` 5,149。那 2,351 个「几乎全透明但非零」的像素是描边抗锯齿毛边，缩小时被平均进字形边缘，叠在深色面板上就是一圈灰雾。

**修法**：

- 重出素材：`alpha < 16` 归零，按面积加权把 256×104 重采样到 **55×22**（或整数倍 32×13），落盘为 `lobby_logo_55.png`；
- 代码改为 **1:1 blit**（源尺寸 = 目标尺寸），彻底不缩放。

**验证**：右上角 logo 边缘干净，无灰边。

---

## 3. 部分编制看不到载具

**现象**：编制卡片点「载具」→ 空列表，提示「该编制没有符合条件的载具」。

**根因**：**数据缺块**，非 UI。

链路：

- 客户端：`LobbyScreen.java:432` 点「载具」→ `open("vehicles", faction)`
- 服务端：`network/LobbyQueryPacket.java:98` → `loader.getFactionVehicles(key)`（**单参**）
- `team/FactionDataLoader.java:806` 单参只读 `factionVehicles`，该表**只由 JSON 的 `vehicles` 块填充**（`:159`）；`mid_map_vehicles` 等进另一张表 `factionTierVehicles`

**实测桌面 20 份编制**（`C:\Users\Administrator\Desktop\编制\*.json`）：

| 存在的块 | 编制数 |
|---|---|
| `mid_map_vehicles` | 20 / 20 |
| `small_map_vehicles` | 13 / 20 |
| `vehicles`（任何档通用） | **1 / 20**（仅 `pla_118th_brigade`） |
| `big_map_vehicles` | 0 / 20 |

只有 118 旅能查到载具 → 与现象吻合。

**连带问题**：`FactionDataLoader.hasVehiclesForTier` 在只有 `mid` 档时没有 `any` 回退，**越南（small）** 上这 7 份编制会被整份跳过（`pla_195th`、`plamc_3th_mesh`、`plamc_5th_amphibious_assault`、`ru_205th`、`ru_6th_tank`、`us_1th_ar`、`usmc_4th`）。

**修法（本轮按用户要求：补全大中小三种 + 做成选项）**：

1. **数据补全**：给 20 份编制补齐 `big_map_vehicles` 与缺失的 `small_map_vehicles`。
   - 现状已有 `mid_map_vehicles`（20 份）、`small_map_vehicles`（13 份）；
   - `big` 暂无对应地图（六祈岛已改 mid），本轮按「与 mid 同构」补，日后可单独调；
   - `small` 缺失的 7 份按「与 mid 同构」补（越南点位容量 = CREATE_PLUS：mbt2/mgs3/ifv3/acv3/apc3/car4/truck2/supply2/heli2，与 mid 一致，不会超容量）；
   - 保留 `vehicles`（仅 118 旅有）不动。
   - 脚本：`build/tmp/tier/fill_tiers.py`，产物先落 `build/tmp/tier/filled/`，校验后上传。
2. **服务端查询支持档位**：`FactionDataLoader` 增加 `getFactionVehicles(String factionId, String tier)`（`any` 与目标档合并，目标档优先）；
   `LobbyQueryPacket` 的 `vehicles` 分支解析 `key` 形如 `"<tier>|<factionId>"`（无 `|` 时按 `mid`），**不改包结构、不升协议号**。
3. **客户端档位选项**：编制卡「载具」页顶部加 `大 / 中 / 小` 三个 tab，切换时以 `<tier>|<faction>` 重新查询并显示对应载具；默认 `中`。

**验证**：任一编制（如 112 旅、第 3 海军陆战队重型营）在三个 tab 下都能列出载具；越南图上不再有编制被跳过（`[编制兼容] … 跳过` 日志为空）。

---

## 4. 移除武器入口

**现象**：编制卡里「武器」标签跳去全量轻武器列表；根级也有「轻武器列表」页。

**修法**（都在 `LobbyScreen.java`）：

- 删除编制卡的武器标签：`:431`
  ```java
  tab(root, x + 46, cardTop + 22, 42, "武器", false, () -> open("weapons", ""));
  ```
  删除后「职业 / 载具」两个 tab 左移对齐（`x` 与 `x + 46`）。
- 删除全量列表页：`:460-469` `weaponList(GuiElement root)`，以及
  - `:246` `case "weapons" -> weaponList(root);`
  - `:176` `case "weapons"` 加载分支
  - `:139/303/308/310/315` 中 `"weapons"` 搜索分支
  - `:1216/1222` `page.equals("weapons")` 分页判断
- **保留**职业入口 → 武器详情：`:594` `open("weapon", gun)` 与 `:1088` `drawWeaponCharts`。
- 修正返回路径：`weaponReturn = "weapons"`（`:53`）与 `:613 page = "weapons"` 改为回到 `kits`（职业页），否则返回会落到已删除的页面。

**验证**：编制卡只剩「职业 / 载具」；职业 → 武器详情 → 返回回到职业列表。

---

## 5. 伤害曲线显示不正常（qbz191）

**现象**：部分武器（如 QBZ-191）的伤害曲线看起来是一条贴顶的平线 / 末段被拉长。

**数据侧实测**（1528 个 gun 数据文件）：

```
damage_adjust 为 list[dict]      914
有 extra_damage 但无 damage_adjust  94
无 extra_damage                 518
解析失败                            2
qbz191（suffuse）: [{1,7.3}, {25,6.8}, {55,6.5}, {"infinite",6}]
```

**绘制侧根因**（`LobbyScreen.java:1328-1342`）：

```java
double distance = 1, peak = 1;
int py = y + 72 - (int) (point.get("damage").getAsDouble() / peak * 48);
int px = numeric ? axis(dist, 0, distance * 1.3, ...) : x + width - 7;
```

1. **y 轴恒从 0 起算**：qbz191 的 7.3 / 6.8 / 6.5 / 6 跨度只有 18%，四条线段全挤在顶部 8 像素内，下方 40 像素空白 → 视觉上是「一条平线」。跨度大的武器才正常，故表现为「部分武器」。
2. **x 轴上限 = 最大数字距离 × 1.3，末点 `"infinite"` 直接钉在右边缘**：55×1.3 = 71.5，55 →「无限远」被硬拉成 22% 宽度，看起来像曲线断了一截。
3. **写死常量**：`y + 72`、`48` 未使用函数参数的 `height`，布局一改就错位。

**修法**：

- y 轴按数据 `min..max` 归一（上下各留 10% 边距），数据全等时退化为中线；
- `"infinite"` 作为开口端点：画到右边界，但不参与横轴刻度与 tooltip 距离换算；
- 用 `y + height` / `height - 24` 这类参数替换写死的 72 / 48。

**验证**：qbz191 曲线呈可见的下降阶梯；40→6 这类大跨度武器仍正常；无曲线的武器仍显示「数据源未提供曲线」。

---

## 执行顺序

1. #1 头像双层 → #2 logo → #4 移除入口 → #5 曲线 → #3 数据补全 + 档位选项
2. 编译 → 构建 `espetro-1.1.6.jar` → 覆盖开发端 + 上传服务端 → 重启（0 人时）
3. 上传 20 份补齐档位的编制 JSON → 重启验证 `[编制兼容]` 无跳过
