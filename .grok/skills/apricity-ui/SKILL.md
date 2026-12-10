---
name: apricity-ui
description: >
  Write and debug ApricityUI (AUI) HTML/CSS/JS screens, overlays, HUD, radials,
  toasts, and containers for Espetro and EsPoints. Use whenever creating or
  editing AUI pages, replacing AuraTip/MUtil GUI, opening ApricityScreen or
  createDocument, using Ore theme, or the user mentions AUI / ApricityUI /
  晴雪UI. Use when the user runs /apricity-ui.
---

# ApricityUI 开发参考

写任何 AUI 页面前，先读本 skill 的官方原文：

`references/ai-skill.md`

那是 https://doc.sighs.cc/ApricityUI/skill 的完整副本。更细的专题（Screen / Overlay / Web API / 扩展元素 / Ore）以 https://doc.sighs.cc/ApricityUI/ 和 GitHub `Tower-of-Sighs/AUI` 的 `docs/` 为准。

本工程是 **环境 A（Java 模组依赖 AUI）**，不是纯 KubeJS 整合包。热路径用 Java 改 DOM，页面内 JS 只做展示辅助。

## 与投票、战术面板同风格的页面

先定位目标 Screen 的实际宿主。当前 Espetro 的 MapVoteScreen、UnifiedDeployScreen 通过 EspetroMenuScreen 绘制 Java 控件树。制作同风格的新页面时，先从这两处和 VotePhase、UiTheme、UiPaint 核对标题、底部阶段轨、玻璃底板与按钮各状态，再决定目标页面使用哪些已有控件。HTML 型页面继续按下文的 Document 生命周期工作。

在离线稿中按 ARGB 合成真实背景。默认、悬停、选中、主操作、禁用分别取对应 CONTROL_* 令牌，暗色 GOLD 为暖白，当前阶段用 SIGNAL_YELLOW。功能分隔线、焦点和进度条保留各自的语义。按当前需求决定是否使用阶段轨。以同一 GUI 缩放核对渲染图与实机，记录本轮覆盖的状态。完整视觉约定见 [Espetro UI 风格指南](../../../docs/ui-style-guide.md)。

## 本仓库约定

- 按当前工程 `gradle.properties` 的 `apricityui_version` 核对构建所用版本，`modId=apricityui`。
- 模组内页面放 `src/main/resources/assets/<modid>/apricity/`，逻辑路径不带 `assets/` 前缀（如 `overlays/radial.html`）。
- 每个 Overlay / Screen **create 一次**，之后只改 text/class/属性。禁止每帧 `createDocument` 或 `refresh()`。
- Overlay 打开时不要整树替换（对标旧 AuraTip：活跃期间禁止 `setMenus` / close+open）。
- 轮盘：持久 Overlay + Java 算悬停角；**不要扇形底景**。补给成功不要弹「无法操作」。
- 战术地图瓦片引擎、右侧快捷栏、工事世界线框不改成 HTML；部署页用自定义元素嵌入现有绘制。
- Ore 主题：写样式前读完整 `ore.css` / `example.html`（见原文第五步），不要猜类名。Overlay 检查 Ore 根规则会不会铺满整页背景。
- 客户端线程才能碰 Document；网络回调先 `Minecraft.getInstance().execute(...)`。
- `createDocument` 失败返回 null。refresh 后旧 Element 全部作废。

## 调试

开发实例打开 `config/apricityui-client.toml`：

```toml
[debug]
autoReload = true
aiAutoScreenshot = true
```

改 `run/apricity/` 或资源页后读 `run/screenshots/aui/` 最新图，日志搜 `[AUI HTML]` / `[AUI CSS]` / `[AUI JS]`。

## 交付前

对照 `references/ai-skill.md` 文末自查清单，再确认没有重新引入 `cc.sighs.auratip` 或 `se.mickelus.mutil`。
