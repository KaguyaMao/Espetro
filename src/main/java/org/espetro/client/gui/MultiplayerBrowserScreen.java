package org.espetro.client.gui;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.EditServerScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.espetro.network.EspetroServerStatus;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Native 2:1 borderless frosted-glass Multiplayer Server Browser styled after
 * Espetro's Tactical Panel ({@link UnifiedDeployScreen}).
 */
@OnlyIn(Dist.CLIENT)
public final class MultiplayerBrowserScreen extends Screen {

    private static final int OUTER_MARGIN = 14;
    private static final int TOP_BAR_H = 24;
    private static final int SPLIT_GAP = 10;
    private static final int ROW_H = 38;
    private static final int ROW_GAP = 4;
    private static final int FOOTER_H = 34;

    private enum FilterMode {
        ALL("全部"),
        ACTIVE("对局中"),
        LOBBY("主城等待");

        final String label;
        FilterMode(String label) { this.label = label; }
    }

    /** Borderless translucent glass button matching Tactical Panel's {@code EspButton}. */
    private final class GlassButton extends Button {
        private boolean selected;
        private boolean primary;

        GlassButton(int x, int y, int w, int h, String label, OnPress onPress) {
            super(x, y, w, h, Component.literal(label), onPress, DEFAULT_NARRATION);
        }

        GlassButton selected(boolean value) {
            this.selected = value;
            return this;
        }

        GlassButton primary(boolean value) {
            this.primary = value;
            return this;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int bx = getX();
            int by = getY();
            int bw = getWidth();
            int bh = getHeight();

            int fill;
            int textColor;
            if (!active) {
                fill = UiTheme.CONTROL_DISABLED;
                textColor = UiTheme.TEXT_DISABLED;
            } else if (selected) {
                fill = UiTheme.CONTROL_SELECTED;
                textColor = UiTheme.TEXT;
            } else if (primary) {
                fill = isHoveredOrFocused() ? UiTheme.CONTROL_HOVER : UiTheme.CONTROL_PRIMARY;
                textColor = UiTheme.TEXT;
            } else {
                fill = isHoveredOrFocused() ? UiTheme.CONTROL_HOVER : UiTheme.CONTROL_NORMAL;
                textColor = UiTheme.TEXT;
            }

            graphics.fill(bx, by, bx + bw, by + bh, fill);
            String text = getMessage().getString();
            int tw = font.width(text);
            graphics.drawString(font, text, bx + (bw - tw) / 2, by + (bh - 8) / 2, textColor, false);
        }
    }

    private final Screen parent;
    private final boolean previewMode;
    private final MultiplayerServerPinger pinger = new MultiplayerServerPinger();

    private ServerList serverList;
    private final List<ServerData> previewServers = new ArrayList<>();
    private final List<ServerData> visibleServers = new ArrayList<>();

    private FilterMode filterMode = FilterMode.ALL;
    private String searchText = "";
    private int selectedIndex = -1;
    private int scrollOffset = 0;
    private long lastClickMs = 0L;
    private int lastClickedIndex = -1;

    private EditBox searchBox;
    private int searchBgX, searchBgY, searchBgW, searchBgH;
    private GlassButton joinButton;
    private GlassButton editButton;
    private GlassButton deleteButton;
    private GlassButton rightJoinButton;
    private ServerData editingServer;

    // Cached layout coordinates for mouse hit-testing
    private int leftX, leftY, leftW, leftH;
    private int rightX, rightY, rightW, rightH;
    private int listTopY, listBottomY;

    public MultiplayerBrowserScreen(Screen parent) {
        this(parent, false);
    }

    private MultiplayerBrowserScreen(Screen parent, boolean previewMode) {
        super(Component.literal("多人游戏"));
        this.parent = parent;
        this.previewMode = previewMode;
    }

    public static MultiplayerBrowserScreen createDevPreview(Screen parent) {
        MultiplayerBrowserScreen screen = new MultiplayerBrowserScreen(parent, true);
        screen.populateDevMocks();
        return screen;
    }

    private void populateDevMocks() {
        previewServers.clear();
        pinger.resetAll();
        long now = System.currentTimeMillis();

        addMock("SquadMC #1 · 萧风谷主战区", "play.squadmc.cn:25565", 68, 80, 26,
            "官服常规战术战区", MultiplayerServerPinger.PingState.ONLINE_ESPETRO,
            new EspetroServerStatus(1, false, "BATTLE", "xiaofenggu", "萧风谷", "RAAS", 34 * 60 + 18,
                new EspetroServerStatus.FactionInfo("us_101", "美国141空降部队", "usa_flag_small.png"),
                new EspetroServerStatus.FactionInfo("ru_76", "俄罗斯陆上部队", "ru_flag_small.png"), now));

        addMock("SquadMC #2 · 火力侦察暖服", "seed.squadmc.cn:25566", 18, 40, 34,
            "无载具步兵对抗", MultiplayerServerPinger.PingState.ONLINE_ESPETRO,
            new EspetroServerStatus(1, false, "BATTLE", "river_outpost", "河谷前哨", "SEED", 11 * 60 + 5,
                new EspetroServerStatus.FactionInfo("pla_heavy", "PLA重型合成旅", "pla_flag_small.png"),
                new EspetroServerStatus.FactionInfo("ru_vdv", "俄罗斯近卫空降军", "T_vdv_flag_small.png"), now));

        addMock("SquadMC #3 · 装甲攻坚战区", "aas.squadmc.cn:25567", 76, 80, 42,
            "重装载具与工事对抗", MultiplayerServerPinger.PingState.ONLINE_ESPETRO,
            new EspetroServerStatus(1, false, "DEPLOYING", "scorched_plant", "焦土工业区", "AAS", 2 * 60 + 40,
                new EspetroServerStatus.FactionInfo("usmc", "美国海军陆战队装甲突击旅", "usmc_flag_small.png"),
                new EspetroServerStatus.FactionInfo("plaagf", "中国人民解放军两栖合成旅", "T_plaagf_flag_small.png"), now));

        addMock("SquadMC #4 · 战术训练服", "train.squadmc.cn:25568", 9, 60, 19,
            "等待玩家集结开局", MultiplayerServerPinger.PingState.ONLINE_ESPETRO,
            new EspetroServerStatus(1, true, "LOBBY", "", "主城大厅", "LOBBY", 0, null, null, now));

        addMock("第三方原版测试服", "127.0.0.1:25565", 2, 20, 4,
            "A Vanilla Minecraft Server", MultiplayerServerPinger.PingState.ONLINE_UNSUPPORTED, null);

        selectedIndex = 0;
    }

    private void addMock(String name, String ip, int online, int max, long ping, String motd,
                         MultiplayerServerPinger.PingState state, @Nullable EspetroServerStatus status) {
        ServerData data = new ServerData(name, ip, false);
        data.motd = Component.literal(motd);
        data.ping = ping;
        data.pinged = true;
        previewServers.add(data);

        MultiplayerServerPinger.LiveEntry entry = pinger.getOrCreate(data);
        entry.state = state;
        entry.espetro = status;
        entry.onlinePlayers = online;
        entry.maxPlayers = max;
        entry.pingMs = ping;
        entry.motd = motd;
        entry.versionName = "1.20.1";
    }

    @Override
    protected void init() {
        super.init();
        if (!previewMode && serverList == null) {
            serverList = new ServerList(minecraft);
            serverList.load();
            pingAllServers();
        }
        rebuildVisibleList();
        computeLayout();
        buildWidgets();
        updateButtonStates();
    }

    private void computeLayout() {
        int innerW = Math.max(360, width - OUTER_MARGIN * 2);
        int innerY = OUTER_MARGIN + TOP_BAR_H + 6;
        int innerH = Math.max(200, height - innerY - OUTER_MARGIN);

        leftW = Math.round((innerW - SPLIT_GAP) * (2f / 3f));
        rightW = innerW - SPLIT_GAP - leftW;
        leftX = OUTER_MARGIN;
        leftY = innerY;
        leftH = innerH;

        rightX = leftX + leftW + SPLIT_GAP;
        rightY = innerY;
        rightH = innerH;

        listTopY = leftY + 24;
        listBottomY = leftY + leftH - FOOTER_H;
    }

    private void buildWidgets() {
        clearWidgets();

        // Top right controls: borderless glass filters + borderless glass search + refresh
        int topY = OUTER_MARGIN + 2;
        int topH = 19;
        int refreshW = 44;
        int searchW = Math.min(130, Math.max(84, width / 6));
        int refreshX = width - OUTER_MARGIN - refreshW;
        int searchX = refreshX - searchW - 5;

        addRenderableWidget(new GlassButton(refreshX, topY, refreshW, topH, "刷新", b -> refreshList()));

        searchBgX = searchX;
        searchBgY = topY;
        searchBgW = searchW;
        searchBgH = topH;
        searchBox = new EditBox(font, searchX + 6, topY + 6, searchW - 12, 12, Component.literal("搜索"));
        searchBox.setBordered(false);
        searchBox.setHint(Component.literal("搜索服名/地图..."));
        searchBox.setValue(searchText);
        searchBox.setTextColor(UiTheme.TEXT);
        searchBox.setTextColorUneditable(UiTheme.TEXT_DISABLED);
        searchBox.setResponder(text -> {
            searchText = text == null ? "" : text.trim();
            scrollOffset = 0;
            rebuildVisibleList();
            updateButtonStates();
        });
        addRenderableWidget(searchBox);

        int filterX = searchX - 6;
        FilterMode[] modes = FilterMode.values();
        for (int i = modes.length - 1; i >= 0; i--) {
            FilterMode mode = modes[i];
            int bw = mode == FilterMode.LOBBY ? 54 : 42;
            filterX -= bw;
            addRenderableWidget(new GlassButton(filterX, topY, bw, topH, mode.label, b -> {
                filterMode = mode;
                scrollOffset = 0;
                rebuildVisibleList();
                buildWidgets();
                updateButtonStates();
            }).selected(filterMode == mode));
            filterX -= 4;
        }

        // Left bottom action bar: borderless frosted glass buttons
        int btnY = leftY + leftH - FOOTER_H + 7;
        int btnH = 20;
        int bx = leftX + 8;
        int gap = 4;

        joinButton = addRenderableWidget(
            new GlassButton(bx, btnY, 70, btnH, "加入服务器", b -> joinSelected()).primary(true));
        bx += 70 + gap;

        addRenderableWidget(new GlassButton(bx, btnY, 56, btnH, "直接连接", b -> openDirectConnect()));
        bx += 56 + gap;

        addRenderableWidget(new GlassButton(bx, btnY, 40, btnH, "添加", b -> openAddServer()));
        bx += 40 + gap;

        editButton = addRenderableWidget(new GlassButton(bx, btnY, 40, btnH, "编辑", b -> openEditSelected()));
        bx += 40 + gap;

        deleteButton = addRenderableWidget(new GlassButton(bx, btnY, 40, btnH, "删除", b -> openDeleteSelected()));

        int backW = 50;
        addRenderableWidget(new GlassButton(leftX + leftW - backW - 8, btnY, backW, btnH, "返回", b -> onClose()));

        // Right detail panel quick-join button
        int rBtnW = Math.min(88, rightW - 20);
        rightJoinButton = addRenderableWidget(
            new GlassButton(rightX + rightW - rBtnW - 10, rightY + rightH - 27, rBtnW, btnH,
                "加入服务器", b -> joinSelected()).primary(true));
    }

    private List<ServerData> allServers() {
        if (previewMode) {
            return previewServers;
        }
        List<ServerData> list = new ArrayList<>();
        if (serverList != null) {
            for (int i = 0; i < serverList.size(); i++) {
                list.add(serverList.get(i));
            }
        }
        return list;
    }

    private void rebuildVisibleList() {
        ServerData previousSelection = getSelectedServer();
        visibleServers.clear();
        String q = searchText.toLowerCase(Locale.ROOT);
        for (ServerData data : allServers()) {
            MultiplayerServerPinger.LiveEntry live = pinger.get(data);
            EspetroServerStatus es = live != null ? live.espetro : null;
            if (filterMode == FilterMode.ACTIVE) {
                if (es == null || es.lobbyWaiting()) continue;
            } else if (filterMode == FilterMode.LOBBY) {
                if (es == null || !es.lobbyWaiting()) continue;
            }
            if (!q.isEmpty()) {
                String haystack = ((data.name == null ? "" : data.name) + " "
                    + (data.ip == null ? "" : data.ip) + " "
                    + (es != null ? es.mapDisplayName() + " " + es.objectiveMode() : "")).toLowerCase(Locale.ROOT);
                if (!haystack.contains(q)) continue;
            }
            visibleServers.add(data);
        }
        if (visibleServers.isEmpty()) {
            selectedIndex = -1;
        } else if (previousSelection != null) {
            int idx = visibleServers.indexOf(previousSelection);
            selectedIndex = idx >= 0 ? idx : Math.min(Math.max(0, selectedIndex), visibleServers.size() - 1);
        } else if (selectedIndex < 0 || selectedIndex >= visibleServers.size()) {
            selectedIndex = 0;
        }
        clampScroll();
    }

    private void clampScroll() {
        int viewportH = Math.max(1, listBottomY - listTopY - 8);
        int contentH = visibleServers.size() * (ROW_H + ROW_GAP);
        int maxScroll = Math.max(0, contentH - viewportH);
        scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset));
    }

    @Nullable
    private ServerData getSelectedServer() {
        if (selectedIndex < 0 || selectedIndex >= visibleServers.size()) return null;
        return visibleServers.get(selectedIndex);
    }

    private void updateButtonStates() {
        ServerData selected = getSelectedServer();
        boolean hasSel = selected != null;
        if (joinButton != null) joinButton.active = hasSel && !previewMode;
        if (editButton != null) editButton.active = hasSel && !previewMode;
        if (deleteButton != null) deleteButton.active = hasSel && !previewMode;
        if (rightJoinButton != null) {
            rightJoinButton.active = hasSel && !previewMode;
            MultiplayerServerPinger.LiveEntry live = hasSel ? pinger.get(selected) : null;
            boolean isLobby = live != null && live.espetro != null && live.espetro.lobbyWaiting();
            rightJoinButton.setMessage(Component.literal(isLobby ? "进入主城" : "加入服务器"));
        }
    }

    private void pingAllServers() {
        if (previewMode) return;
        pinger.resetAll();
        for (ServerData data : allServers()) {
            pinger.pingServer(data, () -> {
                if (minecraft != null) {
                    minecraft.execute(() -> {
                        rebuildVisibleList();
                        updateButtonStates();
                    });
                }
            });
        }
    }

    private void refreshList() {
        if (previewMode) {
            populateDevMocks();
            rebuildVisibleList();
            updateButtonStates();
            return;
        }
        serverList = new ServerList(minecraft);
        serverList.load();
        pingAllServers();
        rebuildVisibleList();
        updateButtonStates();
    }

    private void joinSelected() {
        ServerData selected = getSelectedServer();
        if (selected == null || previewMode || minecraft == null) return;
        connectTo(selected);
    }

    private void connectTo(ServerData data) {
        pinger.removeAll();
        ConnectScreen.startConnecting(this, minecraft, ServerAddress.parseString(data.ip), data, false);
    }

    private void openDirectConnect() {
        if (previewMode || minecraft == null) return;
        editingServer = new ServerData("Minecraft Server", "", false);
        minecraft.setScreen(new DirectJoinServerScreen(this, accepted -> {
            if (accepted && editingServer != null && !editingServer.ip.isBlank()) {
                connectTo(editingServer);
            } else {
                minecraft.setScreen(this);
            }
        }, editingServer));
    }

    private void openAddServer() {
        if (previewMode || minecraft == null) return;
        editingServer = new ServerData("Minecraft Server", "", false);
        minecraft.setScreen(new EditServerScreen(this, accepted -> {
            if (accepted && editingServer != null) {
                serverList.add(editingServer, false);
                serverList.save();
                pinger.pingServer(editingServer, () -> minecraft.execute(() -> {
                    rebuildVisibleList();
                    updateButtonStates();
                }));
                rebuildVisibleList();
            }
            minecraft.setScreen(this);
        }, editingServer));
    }

    private void openEditSelected() {
        ServerData selected = getSelectedServer();
        if (selected == null || previewMode || minecraft == null) return;
        editingServer = new ServerData(selected.name, selected.ip, false);
        editingServer.copyFrom(selected);
        minecraft.setScreen(new EditServerScreen(this, accepted -> {
            if (accepted && editingServer != null) {
                selected.name = editingServer.name;
                selected.ip = editingServer.ip;
                selected.copyFrom(editingServer);
                serverList.save();
                pinger.pingServer(selected, () -> minecraft.execute(() -> {
                    rebuildVisibleList();
                    updateButtonStates();
                }));
                rebuildVisibleList();
            }
            minecraft.setScreen(this);
        }, editingServer));
    }

    private void openDeleteSelected() {
        ServerData selected = getSelectedServer();
        if (selected == null || previewMode || minecraft == null) return;
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed && serverList != null) {
                serverList.remove(selected);
                serverList.save();
                rebuildVisibleList();
                updateButtonStates();
            }
            minecraft.setScreen(this);
        }, Component.literal("确定要移除该服务器吗？"),
            Component.literal("「" + selected.name + "」将被永久从服务器列表中删除。"),
            Component.literal("删除"), CommonComponents.GUI_CANCEL));
    }

    @Override
    public void tick() {
        super.tick();
        if (searchBox != null) searchBox.tick();
        if (!previewMode) {
            pinger.tick();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (minecraft == null) return;

        // 1. FancyMenu slideshow backdrop
        MultiplayerSlideshowBackdrop.render(graphics, minecraft, width, height);

        int textPrimary = UiTheme.TEXT;
        int textSecondary = UiTheme.TEXT_SECOND;
        int textMuted = UiTheme.TEXT_THIRD;
        int cardBg = UiTheme.CONTROL_NORMAL;

        // Top-left header: strictly "多人游戏" only
        graphics.drawString(font, "多人游戏", OUTER_MARGIN, OUTER_MARGIN + 7, textPrimary, false);

        // Borderless glass backdrop for top-right search bar
        int searchFill = (searchBox != null && searchBox.isFocused())
            ? UiTheme.CONTROL_HOVER : UiTheme.CONTROL_NORMAL;
        if (!FancyMenuGlass.draw(graphics, searchBgX, searchBgY, searchBgW, searchBgH,
                UiTheme.GLASS_BLUR_RADIUS, searchFill, 0.0F)) {
            graphics.fill(searchBgX, searchBgY, searchBgX + searchBgW, searchBgY + searchBgH, searchFill);
        }

        // 2. Left 2/3 Borderless Frosted Glass Panel
        drawBorderlessGlass(graphics, leftX, leftY, leftW, leftH, UiTheme.GLASS_PANEL);
        renderLeftPanel(graphics, mouseX, mouseY, textPrimary, textSecondary, textMuted, cardBg);

        // 3. Right 1/3 Borderless Frosted Glass Detail Panel
        drawBorderlessGlass(graphics, rightX, rightY, rightW, rightH, UiTheme.GLASS_PANEL);
        renderRightPanel(graphics, textPrimary, textSecondary, textMuted, cardBg);

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void drawBorderlessGlass(GuiGraphics graphics, int x, int y, int w, int h, int tint) {
        if (!FancyMenuGlass.draw(graphics, x, y, w, h, UiTheme.GLASS_BLUR_RADIUS, tint, 0.0F)) {
            graphics.fill(x, y, x + w, y + h, tint);
        }
    }

    private void renderLeftPanel(GuiGraphics graphics, int mouseX, int mouseY,
                                 int textPrimary, int textSecondary, int textMuted,
                                 int cardBg) {
        // Column headers (no divider lines — clean minimal Tactical Panel style)
        int colY = leftY + 8;
        int nameX = leftX + 12;
        int modeX = leftX + Math.round(leftW * 0.50f);
        int stateX = leftX + Math.round(leftW * 0.66f);
        int playersX = leftX + Math.round(leftW * 0.82f);
        int pingRightX = leftX + leftW - 12;

        graphics.drawString(font, "服务器 / 地图", nameX, colY, textMuted, false);
        graphics.drawString(font, "模式", modeX, colY, textMuted, false);
        graphics.drawString(font, "状态", stateX, colY, textMuted, false);
        graphics.drawString(font, "人数", playersX, colY, textMuted, false);
        String pingHdr = "延迟";
        graphics.drawString(font, pingHdr, pingRightX - font.width(pingHdr), colY, textMuted, false);

        if (visibleServers.isEmpty()) {
            String emptyMsg = allServers().isEmpty() ? "暂无服务器，请点击下方「添加」" : "没有符合筛选条件的服务器";
            graphics.drawCenteredString(font, emptyMsg, leftX + leftW / 2, (listTopY + listBottomY) / 2 - 4, textMuted);
            return;
        }

        // Scissored borderless server rows
        graphics.enableScissor(leftX + 4, listTopY, leftX + leftW - 4, listBottomY);
        long nowMs = System.currentTimeMillis();
        int rowX = leftX + 8;
        int rowW = leftW - 16;

        for (int i = 0; i < visibleServers.size(); i++) {
            int ry = listTopY + 2 + i * (ROW_H + ROW_GAP) - scrollOffset;
            if (ry + ROW_H < listTopY || ry > listBottomY) continue;

            ServerData data = visibleServers.get(i);
            MultiplayerServerPinger.LiveEntry live = pinger.get(data);
            EspetroServerStatus es = live != null ? live.espetro : null;

            boolean selected = (i == selectedIndex);
            boolean hovered = mouseX >= rowX && mouseX < rowX + rowW
                && mouseY >= Math.max(listTopY, ry) && mouseY < Math.min(listBottomY, ry + ROW_H);

            int rowFill = selected ? UiTheme.CONTROL_SELECTED
                : hovered ? UiTheme.CONTROL_HOVER : cardBg;
            graphics.fill(rowX, ry, rowX + rowW, ry + ROW_H, rowFill);

            // Server name & map/address subtitle
            int maxNameW = Math.max(60, modeX - nameX - 8);
            String titleStr = trimToWidth(data.name == null || data.name.isBlank() ? data.ip : data.name, maxNameW);
            graphics.drawString(font, titleStr, nameX, ry + 7, textPrimary, false);

            String sub = (es != null && !es.lobbyWaiting() && !es.mapDisplayName().isBlank())
                ? es.mapDisplayName() + " · " + data.ip
                : data.ip;
            graphics.drawString(font, trimToWidth(sub, maxNameW), nameX, ry + 20, textMuted, false);

            // Mode
            String modeBadge;
            int modeColor = textSecondary;
            if (live == null || live.state == MultiplayerServerPinger.PingState.PINGING
                || live.state == MultiplayerServerPinger.PingState.PENDING) {
                modeBadge = "探测中";
                modeColor = textMuted;
            } else if (live.state == MultiplayerServerPinger.PingState.OFFLINE) {
                modeBadge = "离线";
                modeColor = UiTheme.NEGATIVE;
            } else if (live.state == MultiplayerServerPinger.PingState.ONLINE_UNSUPPORTED || es == null) {
                modeBadge = "非支持";
                modeColor = textMuted;
            } else if (es.lobbyWaiting()) {
                modeBadge = "主城";
                modeColor = UiTheme.SIGNAL_YELLOW;
            } else {
                modeBadge = es.objectiveMode();
                modeColor = textPrimary;
            }
            graphics.drawString(font, modeBadge, modeX, ry + 14, modeColor, false);

            // Elapsed time or Lobby Waiting
            String stateStr;
            int stateColor = textSecondary;
            if (live == null || live.state == MultiplayerServerPinger.PingState.PINGING
                || live.state == MultiplayerServerPinger.PingState.PENDING) {
                stateStr = "...";
                stateColor = textMuted;
            } else if (live.state == MultiplayerServerPinger.PingState.OFFLINE) {
                stateStr = "--";
                stateColor = textMuted;
            } else if (live.state == MultiplayerServerPinger.PingState.ONLINE_UNSUPPORTED || es == null) {
                stateStr = "常规";
                stateColor = textMuted;
            } else if (es.lobbyWaiting()) {
                stateStr = "主城等待";
                stateColor = UiTheme.SIGNAL_YELLOW;
            } else {
                stateStr = EspetroServerStatus.formatElapsed(es.currentElapsedSeconds(nowMs));
                stateColor = textPrimary;
            }
            graphics.drawString(font, stateStr, stateX, ry + 14, stateColor, false);

            // Players + subtle load bar
            if (live != null && live.onlinePlayers >= 0 && live.maxPlayers > 0) {
                String pStr = live.onlinePlayers + "/" + live.maxPlayers;
                graphics.drawString(font, pStr, playersX, ry + 10, textPrimary, false);
                int barW = Math.max(28, Math.min(46, pingRightX - playersX - 38));
                float ratio = Math.max(0f, Math.min(1f, live.onlinePlayers / (float) live.maxPlayers));
                graphics.fill(playersX, ry + 23, playersX + barW, ry + 25, UiTheme.CONTROL_DISABLED);
                graphics.fill(playersX, ry + 23, playersX + Math.round(barW * ratio), ry + 25,
                    ratio >= 0.9f ? UiTheme.WARNING : UiTheme.POSITIVE);
            } else {
                graphics.drawString(font, "-/-", playersX, ry + 14, textMuted, false);
            }

            // Ping
            if (live != null && live.pingMs >= 0) {
                String pText = live.pingMs + "ms";
                int pColor = live.pingMs <= 50 ? UiTheme.POSITIVE
                    : live.pingMs <= 110 ? UiTheme.WARNING : UiTheme.NEGATIVE;
                graphics.drawString(font, pText, pingRightX - font.width(pText), ry + 14, pColor, false);
            } else {
                String dash = "--";
                graphics.drawString(font, dash, pingRightX - font.width(dash), ry + 14, textMuted, false);
            }
        }
        graphics.disableScissor();
    }

    private void renderRightPanel(GuiGraphics graphics, int textPrimary, int textSecondary,
                                  int textMuted, int cardBg) {
        ServerData selected = getSelectedServer();
        if (selected == null) {
            graphics.drawCenteredString(font, "请选择左侧服务器查看详情",
                rightX + rightW / 2, rightY + rightH / 2 - 4, textMuted);
            return;
        }

        MultiplayerServerPinger.LiveEntry live = pinger.get(selected);
        MultiplayerServerPinger.PingState state = live != null ? live.state : MultiplayerServerPinger.PingState.PENDING;
        EspetroServerStatus es = live != null ? live.espetro : null;

        int pad = 10;
        int innerX = rightX + pad;
        int innerW = rightW - pad * 2;
        int bannerH = Math.max(76, Math.min(126, Math.round(rightW * 0.48f)));

        // Top 16:9 showcase banner area (flush, borderless)
        renderDetailBanner(graphics, live, state, es, rightX, rightY, rightW, bannerH, textMuted);

        int cursorY = rightY + bannerH + 10;

        // Server display name
        String serverTitle = selected.name == null || selected.name.isBlank() ? selected.ip : selected.name;
        graphics.drawString(font, trimToWidth(serverTitle, innerW), innerX, cursorY, textPrimary, false);
        cursorY += 13;

        if (state == MultiplayerServerPinger.PingState.ONLINE_UNSUPPORTED) {
            int noticeH = 42;
            graphics.fill(innerX, cursorY + 4, innerX + innerW, cursorY + 4 + noticeH,
                UiTheme.mode() == UiTheme.Mode.LIGHT ? 0x26D97706 : 0x26FFC24B);

            List<FormattedCharSequence> warnLines = font.split(
                Component.literal("该服务器可能不是支持游戏的服务器"), innerW - 14);
            int wy = cursorY + 11;
            for (FormattedCharSequence line : warnLines) {
                graphics.drawString(font, line, innerX + 8, wy, UiTheme.WARNING, false);
                wy += 11;
            }
            cursorY += noticeH + 12;

            if (live != null && live.motd != null && !live.motd.isBlank()) {
                graphics.drawString(font, "服务器简介", innerX, cursorY, textMuted, false);
                cursorY += 11;
                List<FormattedCharSequence> motdLines = font.split(Component.literal(live.motd), innerW);
                int maxLines = Math.min(3, motdLines.size());
                for (int i = 0; i < maxLines; i++) {
                    graphics.drawString(font, motdLines.get(i), innerX, cursorY, textSecondary, false);
                    cursorY += 10;
                }
            }
        } else if (state == MultiplayerServerPinger.PingState.PINGING || state == MultiplayerServerPinger.PingState.PENDING) {
            graphics.fill(innerX, cursorY + 6, innerX + innerW, cursorY + 40, cardBg);
            graphics.drawCenteredString(font, "正在探测服务器战局信息...", innerX + innerW / 2, cursorY + 19, textMuted);
        } else if (state == MultiplayerServerPinger.PingState.OFFLINE) {
            graphics.fill(innerX, cursorY + 6, innerX + innerW, cursorY + 44,
                UiTheme.mode() == UiTheme.Mode.LIGHT ? 0x20DC2626 : 0x22FF5C5C);
            String err = live != null && !live.error.isBlank() ? live.error : "无法连接到服务器";
            graphics.drawCenteredString(font, trimToWidth(err, innerW - 12),
                innerX + innerW / 2, cursorY + 21, UiTheme.NEGATIVE);
        } else if (es != null && es.lobbyWaiting()) {
            int boxH = 42;
            graphics.fill(innerX, cursorY + 4, innerX + innerW, cursorY + 4 + boxH,
                UiTheme.mode() == UiTheme.Mode.LIGHT ? 0x22B45309 : 0x22FFD45C);
            graphics.drawString(font, "主城等待", innerX + 8, cursorY + 11, UiTheme.SIGNAL_YELLOW, false);
            graphics.drawString(font, trimToWidth("当前处于主城等待，尚未开始对局", innerW - 14),
                innerX + 8, cursorY + 25, textSecondary, false);
        } else if (es != null) {
            long nowMs = System.currentTimeMillis();
            int cardGap = 6;
            int halfW = (innerW - cardGap) / 2;
            int metricH = 34;

            graphics.fill(innerX, cursorY + 2, innerX + halfW, cursorY + 2 + metricH, cardBg);
            graphics.drawString(font, "游戏模式", innerX + 7, cursorY + 7, textMuted, false);
            graphics.drawString(font, trimToWidth(EspetroServerStatus.formatModeLabel(es.objectiveMode()), halfW - 12),
                innerX + 7, cursorY + 20, textPrimary, false);

            int rightCardX = innerX + halfW + cardGap;
            graphics.fill(rightCardX, cursorY + 2, rightCardX + halfW, cursorY + 2 + metricH, cardBg);
            graphics.drawString(font, "已进行时长", rightCardX + 7, cursorY + 7, textMuted, false);
            graphics.drawString(font, EspetroServerStatus.formatElapsed(es.currentElapsedSeconds(nowMs)),
                rightCardX + 7, cursorY + 20, textPrimary, false);

            cursorY += metricH + 12;

            // Two full-width horizontal rows for detailed faction names ("faction" -> "name")
            graphics.drawString(font, "对战双方编制", innerX, cursorY, textMuted, false);
            cursorY += 12;

            int footerTop = rightY + rightH - 36;
            int rowGap = 5;
            int availTotalH = Math.max(46, footerTop - cursorY - 6);
            int rowH = Math.max(20, Math.min(28, (availTotalH - rowGap) / 2));

            renderFactionNameRow(graphics, es.factionA(), innerX, cursorY, innerW, rowH, cardBg, textPrimary);
            renderFactionNameRow(graphics, es.factionB(), innerX, cursorY + rowH + rowGap, innerW, rowH, cardBg, textPrimary);
        }

        // Bottom address (no divider line)
        int addrMaxW = Math.max(40, rightW - (rightJoinButton != null ? rightJoinButton.getWidth() : 80) - 24);
        graphics.drawString(font, trimToWidth(selected.ip, addrMaxW),
            innerX, rightY + rightH - 21, textMuted, false);
    }

    private void renderDetailBanner(GuiGraphics graphics,
                                    @Nullable MultiplayerServerPinger.LiveEntry live,
                                    MultiplayerServerPinger.PingState state,
                                    @Nullable EspetroServerStatus es,
                                    int x, int y, int w, int h,
                                    int textMuted) {
        boolean isLobby = es != null && es.lobbyWaiting();
        MultiplayerTextureCache.LoadedTexture tex = null;
        if (state == MultiplayerServerPinger.PingState.ONLINE_ESPETRO && es != null) {
            tex = MultiplayerTextureCache.resolveMapPreview(minecraft, es.mapFolder(), isLobby);
        }

        if (tex != null) {
            MultiplayerTextureCache.drawCover(graphics, tex, x, y, w, h);
            // Subtle top gradient for map title legibility + soft bottom gradient for flags
            graphics.fillGradient(x, y, x + w, y + Math.min(34, h / 2), 0xAA0D110F, 0x00000000);
            graphics.fillGradient(x, y + h - Math.min(36, h / 2), x + w, y + h, 0x00000000, 0x880D110F);
        } else {
            boolean light = UiTheme.mode() == UiTheme.Mode.LIGHT;
            int top = light ? 0x38222B26 : 0x771A221E;
            int bot = light ? 0x551C2420 : 0xBB0E1311;
            graphics.fillGradient(x, y, x + w, y + h, top, bot);
            if (state != MultiplayerServerPinger.PingState.ONLINE_ESPETRO) {
                String centerText = switch (state) {
                    case ONLINE_UNSUPPORTED -> "非支持服务器";
                    case OFFLINE -> "服务器离线";
                    default -> "正在连接...";
                };
                graphics.drawCenteredString(font, centerText, x + w / 2, y + h / 2 - 4, textMuted);
            }
        }

        // Top-right player/ping chip
        int rightChipWidth = 0;
        if (live != null && live.onlinePlayers >= 0 && live.maxPlayers > 0) {
            String chip = live.onlinePlayers + "/" + live.maxPlayers
                + (live.pingMs >= 0 ? " · " + live.pingMs + "ms" : "");
            int cw = font.width(chip) + 10;
            rightChipWidth = cw + 12;
            graphics.fill(x + w - cw - 6, y + 6, x + w - 6, y + 19, 0x990E1210);
            graphics.drawString(font, chip, x + w - cw - 1, y + 9, 0xFFF0F2E8, false);
        }

        // Top-left map display name over banner (moved to top!)
        if (state == MultiplayerServerPinger.PingState.ONLINE_ESPETRO && es != null) {
            String bannerTitle = isLobby ? "主城等待" : es.mapDisplayName();
            if (bannerTitle != null && !bannerTitle.isBlank()) {
                int maxTitleW = Math.max(40, w - rightChipWidth - 14);
                graphics.drawString(font, trimToWidth(bannerTitle, maxTitleW),
                    x + 8, y + 8, isLobby ? UiTheme.SIGNAL_YELLOW : 0xFFF5F6F0, true);
            }
        }

        // Bottom-left and bottom-right raw faction flags hugging the map image corners (same compact size as previous version, trimmed padding, no backdrop/border)
        if (state == MultiplayerServerPinger.PingState.ONLINE_ESPETRO && es != null && !isLobby) {
            int maxFlagW = Math.max(22, Math.min(28, w / 8));
            int maxFlagH = Math.max(11, Math.min(15, h / 8));
            int edgeMargin = 4;

            MultiplayerTextureCache.LoadedTexture flagA = es.factionA() != null
                ? MultiplayerTextureCache.resolveFactionFlag(minecraft, es.factionA().flagImage())
                : null;
            if (flagA != null) {
                MultiplayerTextureCache.drawCornerFlag(
                    graphics, flagA, x + edgeMargin, y + h - edgeMargin, maxFlagW, maxFlagH, false);
            }

            MultiplayerTextureCache.LoadedTexture flagB = es.factionB() != null
                ? MultiplayerTextureCache.resolveFactionFlag(minecraft, es.factionB().flagImage())
                : null;
            if (flagB != null) {
                MultiplayerTextureCache.drawCornerFlag(
                    graphics, flagB, x + w - edgeMargin, y + h - edgeMargin, maxFlagW, maxFlagH, true);
            }
        }
    }

    /** Borderless neutral horizontal row displaying the full detailed faction name ("faction" -> "name"). */
    private void renderFactionNameRow(GuiGraphics graphics, @Nullable EspetroServerStatus.FactionInfo info,
                                      int x, int y, int w, int h, int cardBg, int textPrimary) {
        graphics.fill(x, y, x + w, y + h, cardBg);
        String factionName = (info == null || info.name() == null || info.name().isBlank()) ? "未选定" : info.name();
        String trimmed = trimToWidth(factionName, Math.max(24, w - 16));
        graphics.drawString(font, trimmed, x + 8, y + (h - 8) / 2, textPrimary, false);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= leftX + 8 && mouseX < leftX + leftW - 8
            && mouseY >= listTopY && mouseY < listBottomY) {
            int relY = (int) mouseY - (listTopY + 2) + scrollOffset;
            if (relY >= 0) {
                int idx = relY / (ROW_H + ROW_GAP);
                int within = relY % (ROW_H + ROW_GAP);
                if (idx >= 0 && idx < visibleServers.size() && within < ROW_H) {
                    long now = Util.getMillis();
                    boolean doubleClick = (idx == lastClickedIndex) && (now - lastClickMs < 320L);
                    selectedIndex = idx;
                    lastClickedIndex = idx;
                    lastClickMs = now;
                    updateButtonStates();
                    if (doubleClick && !previewMode) {
                        joinSelected();
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= leftX && mouseX < leftX + leftW && mouseY >= listTopY && mouseY < listBottomY) {
            scrollOffset -= (int) Math.round(delta * 24.0);
            clampScroll();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (searchBox != null && searchBox.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                searchBox.setFocused(false);
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (keyCode == GLFW.GLFW_KEY_DOWN && !visibleServers.isEmpty()) {
            selectedIndex = Math.min(visibleServers.size() - 1, selectedIndex + 1);
            ensureSelectedVisible();
            updateButtonStates();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_UP && !visibleServers.isEmpty()) {
            selectedIndex = Math.max(0, selectedIndex - 1);
            ensureSelectedVisible();
            updateButtonStates();
            return true;
        }
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) && !previewMode) {
            joinSelected();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_F5) {
            refreshList();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void ensureSelectedVisible() {
        if (selectedIndex < 0) return;
        int rowTop = selectedIndex * (ROW_H + ROW_GAP);
        int rowBottom = rowTop + ROW_H;
        int viewportH = Math.max(1, listBottomY - listTopY - 8);
        if (rowTop < scrollOffset) {
            scrollOffset = rowTop;
        } else if (rowBottom > scrollOffset + viewportH) {
            scrollOffset = rowBottom - viewportH;
        }
        clampScroll();
    }

    @Override
    public void onClose() {
        pinger.removeAll();
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public void removed() {
        pinger.removeAll();
        super.removed();
    }

    private String trimToWidth(String text, int maxWidth) {
        if (text == null) return "";
        if (maxWidth <= 8 || font.width(text) <= maxWidth) return text;
        return font.plainSubstrByWidth(text, Math.max(4, maxWidth - font.width("..."))) + "...";
    }
}
