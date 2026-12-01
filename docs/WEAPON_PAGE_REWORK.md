# 主城武器页改版与曲线修复

日期：2026-12-01 ｜ 模组：Espetro 1.1.6（`mod_version` 未变）｜ 文件：`src/main/java/org/espetro/client/gui/LobbyScreen.java`（另有 `LobbyUi.java` 一处）

需求来自主城武器页的两个问题：**伤害/后坐力曲线画错**，以及**排版要按草图重做并显示带配件的枪械模型**。

---

## 一、需求原文（要点）

1. qbz191 的曲线仍然有问题：
   - 横轴要扩展到 `infinite` 前一个距离的 **+50%**；
   - 后坐力曲线要平滑；
   - 图标被水平压缩要修；
   - 标题显示的是命名空间而不是枪名；
   - 增加**详细 / 简略**切换，简略模式只显示 RPM、出膛速度、瞄准时间、保险模式以及两个曲线。
2. 武器页排版按草图：左侧大块是枪械模型，右上伤害、右下后座，下方是“其余条目”；
   **对有配件的职业，进入后看到的模型应当带配件。**

---

## 二、根因

### 1. 横轴出现天文数字

`bullet.extra_damage.damage_adjust` 的原始数据是：

```json
[{"distance":40,"damage":8},{"distance":60,"damage":7},{"distance":"infinite","damage":6}]
```

TaCZ 解析后把 `"infinite"` 变成了一个巨大哨兵值（界面里显示成 `1941199499439252500000000000000000000 格`），旧代码把它当成真实距离参与刻度计算 → 横轴被拉爆，曲线挤成一条竖线。

### 2. 后坐力曲线像阶梯

TaCZ 的 `recoil.pitch` 只有 3 个关键帧（`time 0 → 0.25 → 0.33`），`recoil.yaw` 只有 2 个；旧代码直接用直线连接，在 100+ 像素宽的图里就是折线/台阶。

### 3. 图标被水平压缩

枪械图标走 `blit(texture, x, y, w, h, 0,0,w,h, w,h)`，把任意长宽比的贴图硬拉成方块 → 横向压扁。

### 4. 标题是命名空间

职业里的枪是 `tacz:modern_kinetic_gun` 物品，其显示名恒为 `item.tacz.modern_kinetic_gun`。真正的枪名在 TaCZ 索引里，命名规则是：

```
<命名空间>.gun.<枪 id>.name     例：cib.gun.qbz191.name → 建设工业 QBZ-191 突击步枪
```

### 5. 从列表点枪会显示“上一把枪”的模型

`weaponStack`（带配件的物品 SNBT）只在从职业套装进入时赋值，从左侧枪械列表进入时不会清空 → 残留上一把枪的模型。

---

## 三、改动明细

### `LobbyScreen.java`

| 位置 | 改动 |
|---|---|
| `:87` / `:89` | 新增字段 `private String weaponStack = "";`、`private boolean weaponCompact;` |
| `:487-488` | 列表入口 `openEquipment(...)`：清空 `weaponStack`，标题走 `gunDisplayName(...)` |
| `:587-588` | 职业套装入入口：`weaponStack = field(item, "stack")`（带配件的 SNBT）、`detailName = gunDisplayName(gun, name)` |
| `:620` | 标题右侧新增切换按钮：`weaponCompact ? "详细" : "简略"` |
| `:641-644` | 武器页内容起始 `top = cardTop + 22 + WEAPON_BAND_H + 8`；`weaponCompact` 时只画速览后 return |
| `:697` | 新增 `compactWeaponStats(...)`：射速 / 出膛速度 / 瞄准时间 / 保险模式 四格 |
| `:708` / `:716` | 新增 `numberText(...)`（千分位、整数不补小数）、`fireModeText(...)`（`auto/semi/burst` → 全自动/半自动/三连发） |
| `:1127` | `renderBeforeMenu` 调用改为 `drawWeaponPanels(...)` |
| `:1315` | 新增 `WEAPON_BAND_H = 104`（模型 + 双图区域高度） |
| `:1319` | 新增 `textureSize(...)`：用 `ResourceManager.getResource` + `NativeImage` 读真实像素尺寸并缓存（图标等比缩放用） |
| `:1338` | 新增 `gunDisplayName(...)`：拼 `<ns>.gun.<id>.name` 翻译，失败回落 |
| `:1346` | 新增 `drawWeaponPanels(...)`：模型块 42% 宽 + 右侧上下两个图表（各 50 高） |
| `:1360` | 新增 `drawWeaponModel(...)`：`ItemStack.of(TagParser.parseTag(weaponStack))` → 居中缩放渲染；失败回落 HUD 图标（等比） |
| `:1391` / `:1409` | 新增 `curvePoints(...)`（排序）/ `sampleCurve(...)`（**Catmull-Rom** 插值） |
| `:1447` | 重写 `drawWeaponChart(..., width, height, recoil, ...)` |

### 曲线算法（伤害）

```
有限点：distance 为数字且 0 < distance <= 5000
无限点：distance 非数字，或 > 5000，或 <= 0   → 记为开尾
轴上限 axisMax = max(1, 最后一个有限 distance) * 1.5     ← 需求里的“+50%”
纵轴：floor = lowest - margin, top = highest + margin, margin = max((high-low)*0.12, 0.5)
      → 曲线在框内铺满，不再被压成顶部一条线
开尾：最后补一条水平线到右边缘
提示框：仅对有限点显示 “%.0f 格 · 伤害 %.1f”
```

qbz191 效果：横轴 0–90 格（有限点 40/60 → 上限 60×1.5），曲线在 60 格处转平后水平延伸到右边缘。

### 后坐力

`curvePoints` 取 `recoil.pitch` / `recoil.yaw` 并按 `time` 排序，`sampleCurve` 用 Catmull-Rom（含端点钳制与通道 0/1 双线）逐像素采样 → 平滑曲线；纵轴按全数据最大绝对值归一。

### 布局

```
┌───────────────────────────┬──────────────┐
│                           │  伤害衰减     │   高 50
│        枪械模型            ├──────────────┤
│   renderItem(带配件)       │  后坐力       │   高 50
├───────────────────────────┴──────────────┤
│  详细参数（详细模式）/ 速览（简略模式）      │
└──────────────────────────────────────────┘
```

模型块宽 `max(72, total*42/100)`，右侧两张图各 `(104-4)/2 = 50` 高。

---

## 四、验证

1. 编译：`.\gradlew.bat compileJava --no-daemon --offline "-PauratipJar=…"` → `BUILD SUCCESSFUL`。
2. 打包：`.\gradlew.bat build -x test --no-daemon --offline "-PauratipJar=…"` → `espetro-1.1.6.jar` **9,580,387 B**。
3. 双端部署：客户端 `…\versions\Squad预发布测试\mods\espetro-1.1.6.jar`（sha256 前 16 位 `E821086ED767749B`）；服务端 `pf2.mjs up` → `server size 9580387 MATCH`。
4. 重启（0 人在线时）：`status=3`、`战场地图启动准备: status=READY prepared=4 warnings=0 error=null`、`[载具注册表] 已加载 50 条（校验失败 0）`、`Espetro 启动配置已冻结：4 个可用地图，20 个 EsFactions 编制`。

### 实机验收清单

- [ ] qbz191：横轴 0–90 格、曲线平滑、无天文数字；
- [ ] 标题显示中文枪名（不是 `item.tacz.modern_kinetic_gun` / 命名空间）；
- [ ] 右上角能切「简略/详细」，简略只剩四格数据 + 两张图；
- [ ] 带配件的职业枪，模型上能看到配件；
- [ ] 从左侧列表连续点两把不同的枪，模型跟着换（不再残留）。

---

## 五、踩过的坑

- **`ResourceManager.getResource()` 返回 `Optional`**，不能写成 `try (var h = …getResource(id))`（javac 报 “try-with-resources 不兼容的类型”）；要 `var r = …getResource(id); if (r.isEmpty()) …; try (var in = r.get().open())`。
- **PowerShell 重定向 `*>` 写的是 UTF-16**，直接用 Python `utf-8` 读会失败；读构建日志要 `open(...,'rb').read().decode('utf-16')`。
- **`"infinite"` 有两种形态**：JSON 里是字符串，TaCZ 解析后是哨兵大数 —— 两种都要当开尾处理。
