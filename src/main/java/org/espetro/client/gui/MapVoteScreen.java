package org.espetro.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.espetro.network.MapVoteStatePacket;
import org.espetro.network.NetworkManager;
import org.espetro.client.aui.GuiElement;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Forced global map-vote screen with up to six candidates in a 2×3 grid. */
public final class MapVoteScreen extends EspetroMenuScreen {
    private static final int COLUMNS = 3;
    private static final int MAX_ROWS = 2;
    private static final int MAX_CANDIDATES = COLUMNS * MAX_ROWS;
    /** 与编制选择 ClassSelectScreen 同级的卡片间距。 */
    private static final int CARD_PAD = 4;
    /** 最底部仅保留名称/票数一行。 */
    private static final int FOOTER_H = 14;

    private static MapVoteStatePacket latest = new MapVoteStatePacket(
        false, 0, 0L, List.of(), java.util.Map.of(), null, null, null);

    /** 缓存已从客户端 EsWorld 目录解码的地图预览纹理：mapFolder → 纹理与源尺寸。 */
    private static final Map<String, PreviewTexture> previewTextureCache = new LinkedHashMap<>();

    private record PreviewTexture(ResourceLocation location, int texW, int texH) {
    }

    private final List<MapCardButton> mapButtons = new ArrayList<>();
    private long receivedAtMs;
    private int receivedRemaining;
    private int page;
    private VotePhase phaseHeader;
    /** 上次写入顶栏的显示秒，避免每 tick 改字符串加重闪烁感。 */
    private int lastStatusSecond = Integer.MIN_VALUE;

    public MapVoteScreen() {
        super(Component.literal("地图投票"));
        receivedAtMs = System.currentTimeMillis();
        receivedRemaining = latest.remainingSeconds;
        preloadPreviewTextures();
    }

    /** 从客户端游戏根目录 EsWorld/&lt;mapFolder&gt;.png 解码并注册纹理。 */
    private static void preloadPreviewTextures() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;

        for (MapVoteStatePacket.Candidate c : latest.candidates) {
            loadPreview(c.mapFolder);
        }
    }

    private static PreviewTexture loadPreview(String key) {
        var cached = previewTextureCache.get(key);
        if (cached != null) return cached;
        var mc = Minecraft.getInstance();
        return loadPreview(key, MapVotePreviewResolver.resolve(mc.gameDirectory.toPath(), key));
    }

    private static PreviewTexture loadPreview(String key, Path previewPath) {
            var cached = previewTextureCache.get(key);
            if (cached != null) return cached;
            var mc = Minecraft.getInstance();
            if (previewPath == null) return null;

            try (InputStream in = Files.newInputStream(previewPath)) {
                NativeImage image = NativeImage.read(in);
                int texW = image.getWidth();
                int texH = image.getHeight();
                DynamicTexture texture = new DynamicTexture(image);
                ResourceLocation rl = ResourceLocation.fromNamespaceAndPath(
                    "espetro", "map_preview/" + Integer.toHexString(key.hashCode()));
                mc.getTextureManager().register(rl, texture);
                var result = new PreviewTexture(rl, texW, texH);
                previewTextureCache.put(key, result);
                return result;
            } catch (IOException e) {
                return null;
            }
    }

    static boolean drawLobbyPreview(GuiGraphics graphics, String map, int x, int y, int w, int h) {
        return blitPreview(graphics, loadPreview(map), x, y, w, h);
    }

    static boolean drawLobbyCardPreview(GuiGraphics graphics, String map, int x, int y, int w, int h) {
        var preview = loadPreview(map);
        if (preview == null || w <= 0 || h <= 0) return false;
        var crop = CurrentMapBackgroundRenderer.aspectFillCrop(preview.texW(), preview.texH(), w, h);
        graphics.blit(preview.location(), x, y, w, h, crop.u(), crop.v(), crop.width(), crop.height(),
            preview.texW(), preview.texH());
        return true;
    }

    static boolean drawLobbyTactical(GuiGraphics graphics, String map, int x, int y, int w, int h) {
        if (org.espetro.mapconfig.PathSafety.validateMapFolderName(map).isPresent()) return false;
        String key = "tactical:" + map;
        var cached = previewTextureCache.get(key);
        if (cached != null) return blitPreview(graphics, cached, x, y, w, h);
        try {
            Path root = Minecraft.getInstance().gameDirectory.toPath().resolve("EsWorld");
            Path folder = org.espetro.mapconfig.PathSafety.resolveChildDir(root, map);
            Path image = folder.resolve("map.png");
            if (!Files.isRegularFile(image, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
            return blitPreview(graphics, loadPreview(key, image), x, y, w, h);
        } catch (IOException e) {
            return false;
        }
    }

    static boolean drawLobbyTacticalFallback(GuiGraphics graphics, String version, String fallback,
                                            int x, int y, int w, int h) {
        if (version == null || !version.matches("[a-f0-9]{64}") || fallback == null || fallback.isEmpty()) return false;
        String key = "remote:" + version;
        var cached = previewTextureCache.get(key);
        if (cached == null) {
            try (var input = new java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(fallback))) {
                NativeImage image = NativeImage.read(input);
                var id = new ResourceLocation("espetro", "map_preview/remote_" + version);
                cached = new PreviewTexture(id, image.getWidth(), image.getHeight());
                Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(image));
                previewTextureCache.put(key, cached);
            } catch (IOException | IllegalArgumentException e) {
                return false;
            }
        }
        return blitPreview(graphics, cached, x, y, w, h);
    }

    private static boolean blitPreview(GuiGraphics graphics, PreviewTexture preview, int x, int y, int w, int h) {
        if (preview == null || w <= 0 || h <= 0) return false;
        graphics.blit(preview.location(), x, y, w, h, 0, 0, preview.texW(), preview.texH(),
            preview.texW(), preview.texH());
        return true;
    }

    public static void update(MapVoteStatePacket packet) {
        boolean changed = !latest.candidates.stream().map(c -> c.voteId).toList()
            .equals(packet.candidates.stream().map(c -> c.voteId).toList());
        latest = packet;
        preloadPreviewTextures();
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof MapVoteScreen screen) {
            if (changed) screen.page = 0;
            screen.receivedAtMs = System.currentTimeMillis();
            screen.receivedRemaining = packet.remainingSeconds;
            if (changed) screen.rebuildMenuRoot();
            else screen.refreshLabels();
        }
    }

    @Override
    protected void renderBeforeMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        CurrentMapBackgroundRenderer.render(
            graphics, this.width, this.height, resolveBackgroundMapFolder());
    }

    /** 本局背景地图：本人投票 → 胜出地图 → 已加载地图 → 首个候选。其它阶段页复用同一回退链。 */
    static String resolveBackgroundMapFolder() {
        for (var candidate : latest.candidates) {
            if (candidate.voteId.equals(latest.myVoteMapFolder)) return candidate.mapFolder;
        }
        for (var candidate : latest.candidates) {
            if (candidate.voteId.equals(latest.winnerMapFolder)) return candidate.mapFolder;
        }
        String current = ClientGameState.getCurrentMapFolder();
        if (current != null && !current.isBlank()) {
            return current;
        }
        return latest.candidates.isEmpty() ? null : latest.candidates.get(0).mapFolder;
    }

    /**
     * 候选卡片紧凑居中，逐行居中排列，底部始终预留真实阶段与倒计时。
     */
    @Override
    protected void buildMenuRoot(GuiElement root) {
        mapButtons.clear();
        phaseHeader = VotePhase.add(root, width, height, "全局地图投票",
            "按地图与模式分别计票，票数最高的选项胜出", () -> buildResultText(computeDisplaySeconds()),
            () -> VotePhase.Stage.MAP);
        int count = Math.min(latest.candidates.size() - page * MAX_CANDIDATES, MAX_CANDIDATES);
        VotePhase.Grid layout = VotePhase.grid(width, height, count, 3, FOOTER_H);

        for (int i = 0; i < count; i++) {
            MapVoteStatePacket.Candidate candidate = latest.candidates.get(page * MAX_CANDIDATES + i);
            var button = new MapCardButton(
                layout.x(i), layout.y(i),
                layout.cardWidth(), layout.cardHeight(),
                Math.max(1, layout.cardWidth() - CARD_PAD * 2),
                Math.max(1, layout.cardHeight() - FOOTER_H - 4),
                candidate,
                () -> {
                    if (tutorialPreviewMode) {
                        return;
                    }
                    NetworkManager.sendMapVoteCast(candidate.voteId);
                });
            mapButtons.add(button);
            root.addChild(button);
        }
        refreshLabels();
    }

    private void refreshLabels() {
        for (int i = 0; i < mapButtons.size() && i < latest.candidates.size(); i++) {
            var candidate = latest.candidates.get(page * MAX_CANDIDATES + i);
            int votes = latest.tally.getOrDefault(candidate.voteId, 0);
            boolean selected = candidate.voteId.equals(latest.myVoteMapFolder);
            mapButtons.get(i).update(candidate, votes, selected, latest.active);
        }
        updateStatusHeader(true);
    }

    private int computeDisplaySeconds() {
        int elapsed = (int) ((System.currentTimeMillis() - receivedAtMs) / 1000L);
        return Math.max(0, receivedRemaining - elapsed);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        int last = Math.max(0, (latest.candidates.size() - 1) / MAX_CANDIDATES);
        int next = Math.max(0, Math.min(last, page - (int)Math.signum(delta)));
        if (next == page) return super.mouseScrolled(x, y, delta);
        page = next;
        rebuildMenuRoot();
        return true;
    }

    private String buildResultText(int remaining) {
        String pages = latest.candidates.size() > MAX_CANDIDATES
            ? "  ·  滚轮翻页 " + (page + 1) + "/" + ((latest.candidates.size() + MAX_CANDIDATES - 1) / MAX_CANDIDATES) : "";
        return latest.active ? "剩余 " + remaining + " 秒" + pages
            : "胜出地图：" + (latest.winnerDisplayName == null ? "随机" : latest.winnerDisplayName);
    }

    private void updateStatusHeader(boolean force) {
        if (phaseHeader == null) return;
        int remaining = computeDisplaySeconds();
        if (!force && remaining == lastStatusSecond) return;
        lastStatusSecond = remaining;
        phaseHeader.setStatus(buildResultText(remaining));
    }

    @Override
    public void tick() {
        super.tick();
        updateStatusHeader(false);
    }

    @Override
    public void onClose() {
        if (!latest.active) super.onClose();
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return !latest.active;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** 16:9 预览图卡片，显示地图截图或占位文本；尺寸由外层布局计算。 */
    private static final class MapCardButton extends GuiElement {
        private MapVoteStatePacket.Candidate candidate;
        private int votes;
        private boolean selected;
        private boolean enabled;
        private final int imgW;
        private final int imgH;
        private final Runnable action;

        private MapCardButton(int x, int y, int width, int height,
                              int imgW, int imgH,
                              MapVoteStatePacket.Candidate candidate, Runnable action) {
            super(x, y, width, height);
            this.imgW = Math.max(1, imgW);
            this.imgH = Math.max(1, imgH);
            this.candidate = candidate;
            this.action = action;
        }

        private void update(MapVoteStatePacket.Candidate candidate, int votes,
                            boolean selected, boolean enabled) {
            this.candidate = candidate;
            this.votes = votes;
            this.selected = selected;
            this.enabled = enabled;
        }

        @Override
        public boolean onMouseClick(int mouseX, int mouseY, int button) {
            if (button != 0 || !enabled || !isVisible() || !hasFocus()) {
                return false;
            }
            if (action != null) {
                action.run();
            }
            return true;
        }

        @Override
        public void draw(GuiGraphics graphics, int x, int y, int width, int height,
                         int mouseX, int mouseY, float partialTick) {
            if (!isVisible()) {
                return;
            }
            int bx = x + getX();
            int by = y + getY();
            int bw = getWidth();
            int bh = getHeight();

            // 无边框玻璃卡片，以浅色底反馈悬停与选中。
            boolean hovered = hasFocus() && enabled;
            UiPaint.glassPanel(graphics, bx, by, bw, bh,
                selected ? UiTheme.CONTROL_SELECTED
                    : !enabled ? UiTheme.CONTROL_DISABLED
                    : hovered ? UiTheme.CONTROL_HOVER : UiTheme.CONTROL_NORMAL);

            // 预览区：贴卡片顶部水平居中，固定 16:9 横向，尽量放大
            int maxImgW = Math.max(1, bw - CARD_PAD * 2);
            int maxImgH = Math.max(1, bh - FOOTER_H - 4);
            int imgAreaW = Math.max(1, Math.min(imgW, maxImgW));
            int imgAreaH = Math.max(1, imgAreaW * 9 / 16);
            if (imgAreaH > maxImgH) {
                imgAreaH = maxImgH;
                imgAreaW = Math.max(1, imgAreaH * 16 / 9);
            }
            int imgX = bx + (bw - imgAreaW) / 2;
            int imgY = by + 4;

            PreviewTexture preview = previewTextureCache.get(candidate.mapFolder);
            if (preview != null) {
                graphics.blit(preview.location(), imgX, imgY, imgAreaW, imgAreaH,
                    0f, 0f, preview.texW(), preview.texH(),
                    preview.texW(), preview.texH());
            } else {
                UiPaint.sunken(graphics, imgX, imgY, imgAreaW, imgAreaH, UiTheme.RADIUS_CONTROL);
                UiPaint.textCentered(graphics, "暂未添加图片", imgX, imgY + imgAreaH / 2 - 4,
                    imgAreaW, UiTheme.TEXT_THIRD, UiTheme.TYPE_BODY, false);
            }

            // 票数：右下角大号数字（与编制投票页面一致，不再用预览图上的胶囊徽章）
            String voteText = String.valueOf(votes);
            int voteW = Math.round(Minecraft.getInstance().font.width(voteText)
                * UiTheme.TYPE_NUMERAL);
            int voteX = bx + bw - 6 - voteW;
            int voteY = by + bh - 14;
            EspetroAuiWidgets.drawScaledString(graphics, voteText, voteX, voteY,
                enabled ? UiTheme.GOLD : UiTheme.TEXT_THIRD, UiTheme.TYPE_NUMERAL, true);

            // 名称：固定放在外框最底下一行，左侧留出票数宽度
            int nameMaxW = Math.max(8, bw - 12 - voteW);
            String mapName = EspetroAuiWidgets.trimToWidth(
                (selected ? "✔ " : "") + candidate.displayName, nameMaxW);
            UiPaint.text(graphics, mapName, bx + 6, by + bh - 10,
                selected ? UiTheme.GOLD : enabled ? UiTheme.TEXT : UiTheme.TEXT_DISABLED);

            super.draw(graphics, x, y, width, height, mouseX, mouseY, partialTick);
        }
    }
}
