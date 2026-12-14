# 步兵 HUD 罗盘实现

罗盘由两个客户端模块共同绘制。**Espetro** 在屏幕底部绘制方向刻度、中央指针和当前方位角。**ESPoints** 把本小队的指令转换成相对于玩家的方向，在同一条刻度带上绘制图标和距离。玩家转头时，客户端根据本帧视角重新计算位置；服务端只需同步标记的增删和变更。

本文对应 2026-12-11 核对的 Espetro `1.20.1` 工作树和 ESPoints 常规模式工作树 `codex/map-mode-vote`。以下 Java 片段摘自这两个工作树，部分按表达式换行。

## 1. 绘制入口与显示条件

`EspetroClient` 在 Forge 事件总线上监听 `RenderGuiEvent.Post`。当世界存在且 `mc.screen == null` 时，事件处理器调用 `EspetroHudOverlay.render`。该层检查 `minecraft.options.hideGui`，绘制兵站等 HUD 后再调用：

```java
static void render(GuiGraphics graphics, Minecraft mc, float partialTick) {
    if (!inMatch() || mc.player.isSpectator()) return;
    drawCompass(graphics, mc, partialTick);
    drawRoster(graphics, mc);
}
```

`inMatch()` 要求本地玩家和世界存在，客户端阶段为 `DEPLOYING` 或 `BATTLE`。因此打开聊天或菜单、按 F1 隐藏 HUD、切到旁观模式都会使这层罗盘消失。罗盘与左下角小队名单是同级绘制调用；名单的展开开关、步行缩放和乘车布局都在罗盘调用之外。[事件入口](../src/main/java/org/espetro/EspetroClient.java) · [HUD 外层](../src/main/java/org/espetro/client/gui/EspetroHudOverlay.java) · [TacticalHud](../src/main/java/org/espetro/client/gui/TacticalHud.java)

## 2. 把视角换算成底部刻度

`TacticalHud.drawCompass` 使用 `partialTick` 读取插值后的玩家视角。Minecraft 的 yaw 为 0° 时面向南方，所以先加 180°，再归一到 `[0, 360)`。最终北、东、南、西分别是 0°、90°、180°、270°。

```java
float heading = Mth.positiveModulo(mc.player.getViewYRot(partialTick) + 180f, 360f);
int center = g.guiWidth() / 2;
int halfWidth = Math.min(128, Math.max(56, g.guiWidth() / 5));
int y = g.guiHeight() - 26;
```

左右各显示 60°，水平位置按角差线性映射。下列代码里的 `angle` 可以小于 0 或大于 359，这使跨越正北时的刻度位置连续。取刻度文字时才把角度折回 0–359。

```java
int first = Mth.floor((heading - 60) / 15) * 15;
for (int angle = first; angle <= heading + 60; angle += 15) {
    int x = center + Math.round((angle - heading) * halfWidth / 60);
    if (x < center - halfWidth || x >= center + halfWidth) continue;
    int azimuth = Math.floorMod(angle, 360);
    boolean cardinal = azimuth % 45 == 0;
    g.fill(x, y + (cardinal ? 3 : 6), x + 1, y + 10, UiTheme.WORLD_MUTED);
    int tick = azimuth / 15;
    int labelHalf = (tickWidths[tick] + 1) / 2;
    int distance = Math.abs(x - center);
    if (distance >= bearingHalf + labelHalf + 2 && distance + labelHalf < halfWidth) {
        g.drawString(mc.font, ticks[tick], x - tickWidths[tick] / 2, y + 12, UiTheme.WORLD_MUTED, true);
    }
}
```

每 15° 一条刻度，每 45° 用长刻度和八方位文字（N、NE、E、SE、S、SW、W、NW）。标签同时避开中央方位读数和两端。中央指针由四层逐渐收窄的 `fill` 组成，固定在 `center`。中央读数用 `Math.floorMod(Math.round(heading), 360)`，因此 359.6° 显示为 0°，而刻度带仍按浮点角度滚动。

这些长度都是 **GUI 逻辑坐标**。绘制时以 `(center, y + 22)` 为锚点执行 `translate → scale → translate`，实际倍率为 `0.5f * compassMultiplier`。默认设置 1 倍时，逻辑半宽 128 对应屏幕上的 64 个 GUI 单位；锚点始终在底边上方 4 个 GUI 单位。标记层也在这套变换内，调大罗盘时距离文字、图标与刻度会一起放大。

## 3. 哪些标记进入罗盘

ESPoints 用 `SyncTacticalMarkersMessage` 接收全量列表，用 `TacticalMarkerDeltaMessage` 应用增量，保存在 `ClientTacticalMarkerState` 中。Espetro 在类初始化时查找一次扩展入口，并在绘制刻度前将当前朝向、中心、半宽和纵坐标传过去：

```java
private static final java.lang.reflect.Method POINT_COMPASS = findPointCompass();
private static java.lang.reflect.Method findPointCompass() {
    try {
        return Class.forName("com.example.espoints.client.MarkerCompass").getMethod("render",
            GuiGraphics.class,float.class,int.class,int.class,int.class);
    } catch (ReflectiveOperationException ignored) { return null; }
}
```

实际调用为 `POINT_COMPASS.invoke(null, g, heading, center, halfWidth, y)`。查找不到该方法时仍会继续绘制基础刻度。如果刻度正常、所有指令标记都消失，首先核对两边的方法签名。查找和调用处都忽略了 `ReflectiveOperationException`。

标记必须属于同一阵营，并通过 `TacticalMarker.linksTo` 的小队及火力组判断：

```java
public boolean linksTo(int squad, int fireteam) {
    return type.squadOrder() && squad >= 0 && squad == ownerSquadId && (slot == 0 || slot == fireteam);
}
```

可进入罗盘的是进攻、防守、移动、观察和建造五类小队指令。小队长的 0 号槽对本小队可见，B/C 火力组成员还可见本组组长标。小队长、B 组长、C 组长的图标分别为绿、紫、天青色。关注点、精确标记、绘图与其他小队的指令均不通过上述筛选。

## 4. 标记投影、边缘吸附与距离

下段是 `MarkerCompass.render` 的核心循环。`points` 已按阵营和小队筛选，并按目标的绝对方位排序。`span` 是 Espetro 传入的逻辑半宽，`last` 保存三个显示行各自最后一次绘制的横坐标。

```java
for (var mark : points) {
    double dx = mark.x() - mc.player.getX(), dz = mark.z() - mc.player.getZ();
    float turn = Mth.wrapDegrees((float)Math.toDegrees(Math.atan2(dx, -dz)) - heading);
    int x = cx + Math.round(Mth.clamp(turn, -60, 60) * span / 60), row = 0;
    while (row < last.length - 1 && Math.abs((long)last[row] - x) < 18) row++;
    last[row] = x;
    int py = y - 14 - row * 22;
    TacticalMapMarkerWheel.icon(g, TacticalMarkerIcons.textureFor(mark.type()),
        x - 5, py, 10, mark.colorFor(squad));
    g.drawCenteredString(mc.font, Integer.toString(distanceLabel(Math.hypot(dx, dz))),
        x, py - 9, 0xFFFFFFFF);
}
```

- **方向**：北对应世界坐标 `−Z`，东对应 `+X`，因此目标绝对方位用 `atan2(dx, -dz)`。`wrapDegrees` 给出最短有符号角差。例如玩家朝 350°、目标在 10°，目标出现在右侧 20° 处。
- **边缘**：角差超过 ±60° 时，图标固定在对应的左端或右端。这个范围由罗盘刻度带决定，与游戏设置的相机 FOV 无关。
- **避让**：同一行相邻标记横向间距小于 18 个逻辑单位时上移一行，每行相差 22。第三行是最后一行。图标为 10 × 10，距离数字居中绘制在图标上方。
- **距离**：`Math.hypot(dx, dz)` 计算水平格数。目标和玩家的高度差不会改变读数。50 格以内（含 50）四舍五入到 1 格，超过 50 格取最接近的 50 的倍数：

```java
public static int distanceLabel(double distance) {
    return distance<=50 ? (int)Math.round(distance) : 50*(int)Math.round(distance/50);
}
```

例如 18.3 格显示 `18`，61 格显示 `50`，75 格显示 `100`。ESPoints 的 `MarkerRefactorTest` 已有距离和组标可见性断言。

## 5. 配置、缓存与核对位置

客户端命令 `/espetro compass size 1.5x` 即时设置倍率，并保存到实例的 `config/espetro-ui.properties`，键名为 `compass.size`，范围 0.5–2，默认 1。字宽缓存包含 360 个中央方位字符串和 24 个刻度标签；资源重载时 `HudTextMetrics.onResourceReload()` 增加修订号，下一次绘制重新测量字体。玩家朝向、刻度和投影位置仍逐帧计算，ESPoints 也逐帧筛选、排序当前标记。[命令](../src/main/java/org/espetro/client/gui/ClientUiCommands.java) · [偏好设置](../src/main/java/org/espetro/client/gui/ClientUiPreferences.java) · [字体缓存](../src/main/java/org/espetro/client/gui/HudTextMetrics.java)

要在游戏里核对两层是否对齐，可朝正北，在 `+X` 放置本组移动标。它应先贴在右端；向右转到正东，标记应移到中央 90° 指针上方。随后调整罗盘倍率，二者应保持同一中心线。若改了刻度视角范围，还应同步调整 ESPoints 投影里的两处 60。

ESPoints 部分的源码位于常规工作树的 `src/main/java/com/example/espoints/`，主要文件为 `client/MarkerCompass.java`、`tactical/TacticalMarker.java` 和 `tactical/ClientTacticalMarkerState.java`。工作树路径及构建方式见[项目接手指南](AGENT_PROJECT_GUIDE.md)。
