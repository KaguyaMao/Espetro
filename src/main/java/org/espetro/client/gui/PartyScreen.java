package org.espetro.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.network.chat.Component;
import org.espetro.client.aui.GuiElement;
import org.espetro.network.LobbyQueryPacket;
import org.espetro.network.NetworkManager;
import org.espetro.network.PartyListPacket;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 主城 J 键组队面板。
 * 显示队伍列表 + 创建/加入/退出/锁定/踢人操作。
 */
public final class PartyScreen extends EspetroMenuScreen {

    private static final int CONTENT_X = 11;
    private static final int CONTENT_TOP = LobbyUi.BODY + 5;
    private static final int SEARCH_Y = CONTENT_TOP + 19;
    private static final int SEARCH_H = 15;
    private static final int ROW_H = 17;
    private static final int ROW_STEP = ROW_H + 2;
    private static final int LIST_GUTTER = 6;
    private static final int ACTION_W = 49;

    private static PartyListPacket latest;
    private static ClientPacketListener latestConnection;
    private static final PartyListPacket EMPTY = new PartyListPacket(List.of(), 7, null, false);

    private final boolean preview;
    private final net.minecraft.client.gui.screens.Screen parent;
    private final ClientPacketListener connection;
    private int refreshTimer;
    private LobbyQueryPacket.PartyPresence presence;
    private EditBox playerSearch;
    private ScrollableList memberList, publicList, onlineList;
    private UUID displayedPartyId;
    private boolean settingsOpen;
    private boolean receivedList;

    public PartyScreen() {
        this(null, false);
    }

    public PartyScreen(net.minecraft.client.gui.screens.Screen parent) {
        this(parent, false);
    }

    PartyScreen(net.minecraft.client.gui.screens.Screen parent, boolean preview) {
        super(Component.literal("组队匹配"));
        this.parent = parent;
        this.preview = preview;
        this.connection = Minecraft.getInstance().getConnection();
        receivedList = preview || latest != null && latestConnection == connection;
        if (preview) presence = LobbyDevData.partyPresence();
    }

    public static void update(PartyListPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        latest = packet;
        latestConnection = mc.getConnection();
        if (mc.screen instanceof PartyScreen screen && screen.connection == latestConnection && !screen.preview) {
            screen.receivedList = true;
            screen.rebuildMenuRoot();
        }
    }

    public static void acceptPresence(LobbyQueryPacket.PartyPresence result) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof PartyScreen screen && screen.connection == mc.getConnection() && !screen.preview) {
            screen.presence = result;
            screen.rebuildMenuRoot();
        }
    }

    private boolean canAct() {
        return !preview && !tutorialPreviewMode && connection != null && minecraft.getConnection() == connection;
    }

    private void requestPresence(String action, String id) {
        if (canAct()) NetworkManager.NET.sendToServer(new LobbyQueryPacket(action, id, 0));
    }

    private int split() {
        return Math.max(112, width * 35 / 100);
    }

    @Override
    protected void init() {
        boolean restoreFocus = playerSearch != null && playerSearch.isFocused();
        super.init();
        int searchX = split() + 14;
        int searchWidth = Math.max(16, width - searchX - 29);
        if (playerSearch == null) {
            playerSearch = new EditBox(font, searchX, SEARCH_Y, searchWidth, SEARCH_H,
                Component.literal("搜索在线玩家"));
            playerSearch.setBordered(false);
            playerSearch.setCanLoseFocus(true);
            playerSearch.setMaxLength(64);
            playerSearch.setHint(Component.literal("搜索在线玩家"));
            playerSearch.setResponder(value -> {
                if (onlineList != null) onlineList.setOffset(0);
                rebuildMenuRoot();
            });
        } else {
            playerSearch.setX(searchX);
            playerSearch.setY(SEARCH_Y);
            playerSearch.setWidth(searchWidth);
        }
        addRenderableWidget(playerSearch);
        if (restoreFocus) {
            setFocused(playerSearch);
            playerSearch.setFocused(true);
        }
    }

    @Override
    protected void renderBeforeMenu(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (preview && minecraft.level == null) CurrentMapBackgroundRenderer.render(g, width, height, "越南");
        LobbyUi.shell(g, width, "组队匹配", parent != null);
        LobbyUi.panel(g, LobbyUi.EDGE, LobbyUi.BODY, split(), height - LobbyUi.EDGE);
        LobbyUi.panel(g, split() + 4, LobbyUi.BODY, width - LobbyUi.EDGE, height - LobbyUi.EDGE);
    }

    @Override
    protected void renderAfterMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (playerSearch == null) return;
        graphics.fill(split() + 10, SEARCH_Y, width - 11, SEARCH_Y + SEARCH_H,
            playerSearch.isFocused() ? UiTheme.CONTROL_HOVER : UiTheme.GLASS_PANEL_SOFT);
        playerSearch.setTextColor(UiTheme.TEXT);
        playerSearch.setTextColorUneditable(UiTheme.TEXT_DISABLED);
        playerSearch.render(graphics, mouseX, mouseY, partialTick);
        if (!playerSearch.getValue().isEmpty()) {
            graphics.drawCenteredString(font, "×", width - 19, SEARCH_Y + 4, UiTheme.TEXT_SECOND);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && playerSearch != null && !playerSearch.getValue().isEmpty()
            && mouseX >= width - 27 && mouseX < width - 11 && mouseY >= SEARCH_Y && mouseY < SEARCH_Y + SEARCH_H) {
            playerSearch.setValue("");
            setFocused(playerSearch);
            playerSearch.setFocused(true);
            return true;
        }
        if (playerSearch != null && playerSearch.isFocused() && !playerSearch.isMouseOver(mouseX, mouseY)) {
            setFocused(null);
            playerSearch.setFocused(false);
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (tutorialPreviewMode) return super.mouseScrolled(x, y, amount);
        // The wheel uses this event's coordinates, including movement since the last frame.
        for (var list : new ScrollableList[] {memberList, publicList, onlineList}) {
            if (list == null) continue;
            list.updateFocusState(0, 0, (int) x, (int) y);
            if (list.hasFocus()) {
                list.onMouseScroll(x, y, amount);
                return true;
            }
        }
        return super.mouseScrolled(x, y, amount);
    }

    @Override
    protected void buildMenuRoot(GuiElement root) {
        var data = preview ? LobbyDevData.parties() : latestConnection == connection && latest != null ? latest : EMPTY;
        int x = CONTENT_X, y = CONTENT_TOP, w = split() - CONTENT_X - LobbyUi.PAD;
        if (parent != null) LobbyUi.back(root, this::onClose);
        LobbyUi.section(root, x, y, w, "我的队伍");
        var mine = data.parties.stream().filter(p -> p.partyId.equals(data.myPartyId)).findFirst().orElse(null);
        if (!java.util.Objects.equals(displayedPartyId, data.myPartyId)) {
            displayedPartyId = data.myPartyId;
            memberList = null;
            settingsOpen = false;
        }
        Map<String, PlayerInfo> online = onlineProfiles();
        int publicTop = addMyParty(root, data, mine, online, x, y + 19, w);
        addPublicParties(root, data, x, publicTop, w);
        addOnlinePlayers(root, data, mine, online, split() + 10, width - split() - 21);
    }

    private int addMyParty(GuiElement root, PartyListPacket data, PartyListPacket.PartyInfo mine,
                           Map<String, PlayerInfo> online, int x, int y, int w) {
        if (!receivedList) {
            root.addChild(EspetroAuiWidgets.text(x, y + 4, "正在读取队伍…", UiTheme.TEXT_SECOND));
            return y + 24;
        }
        if (mine == null) {
            root.addChild(LobbyUi.row(x, y, w, 27, "尚未加入队伍", "可创建或加入队伍", "", false, null));
            root.addChild(EspetroAuiWidgets.primaryButton(x, y + 31, Math.min(w, 69), ROW_H, "创建队伍",
                () -> { if (canAct()) minecraft.setScreen(new CreatePartyScreen(this)); }));
            return y + 57;
        }

        String occupancy = mine.memberCount + " / " + data.maxPartySize + " 人";
        String restriction = mine.locked ? " · 已锁定" : mine.hasPassword ? " · 需要密码" : "";
        root.addChild(LobbyUi.row(x, y, w, 27, mine.ownerName + " 的队伍", occupancy + restriction, "", false, null));
        y += 31;
        int contentLeft = height - LobbyUi.EDGE - y;
        int controlsHeight = settingsOpen && data.isOwner ? ROW_STEP * 2 : ROW_STEP;
        int scrollHeight = Math.min(mine.memberNames.size() * ROW_STEP - 2,
            Math.min(contentLeft / 2, contentLeft - controlsHeight - 44));
        double previousOffset = offsetOf(memberList);
        memberList = null;
        if (scrollHeight > 0) {
            memberList = new ScrollableList(x, y, w, scrollHeight).setAlwaysShowScrollbar(false).setScrollStep(ROW_STEP);
            int rowY = 0;
            for (String member : mine.memberNames) {
                boolean leader = member.equals(mine.ownerName);
                var info = online.get(member);
                UUID target = info == null ? null : info.getProfile().getId();
                boolean canKick = data.isOwner && !leader && target != null;
                addPerson(memberList, w - LIST_GUTTER, rowY, member, target,
                    leader ? "队长" : member.equals("离线") ? "离线" : "成员",
                    canKick ? "踢出" : "", UiTheme.NEGATIVE,
                    canKick ? () -> confirmKick(mine.partyId, target, member) : null);
                rowY += ROW_STEP;
            }
            memberList.setOffset(previousOffset);
            root.addChild(memberList);
            y += scrollHeight + 5;
        }
        if (data.isOwner) {
            int buttonWidth = Math.min(70, (w - 4) / 2);
            root.addChild(EspetroAuiWidgets.button(x, y, buttonWidth, ROW_H, "队伍设置", () -> {
                settingsOpen = !settingsOpen;
                rebuildMenuRoot();
            }));
            root.addChild(EspetroAuiWidgets.button(x + buttonWidth + 4, y, buttonWidth, ROW_H, "退出队伍", () -> {
                if (canAct()) NetworkManager.sendPartyLeave();
            }));
            y += ROW_STEP;
            if (settingsOpen) {
                int settingWidth = (w - 8) / 3;
                root.addChild(EspetroAuiWidgets.button(x, y, settingWidth, ROW_H, mine.locked ? "解锁" : "锁定", () -> {
                    if (canAct()) NetworkManager.sendPartyToggleLock(mine.partyId);
                }));
                root.addChild(EspetroAuiWidgets.button(x + settingWidth + 4, y, settingWidth, ROW_H, "密码", () -> {
                    if (canAct()) minecraft.setScreen(new SetPartyPasswordScreen(this, mine.partyId));
                }));
                root.addChild(EspetroAuiWidgets.button(x + (settingWidth + 4) * 2, y, settingWidth, ROW_H, "解散",
                    () -> confirmDisband(mine)).setTextColor(UiTheme.NEGATIVE));
                y += ROW_STEP;
            }
        } else {
            root.addChild(EspetroAuiWidgets.button(x, y, Math.min(69, w), ROW_H, "退出队伍", () -> {
                if (canAct()) NetworkManager.sendPartyLeave();
            }));
            y += ROW_STEP;
        }
        return y + 9;
    }

    private void confirmKick(UUID partyId, UUID target, String member) {
        if (!canAct()) return;
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed && canAct()) NetworkManager.sendPartyKick(partyId, target);
            minecraft.setScreen(this);
        }, Component.literal("踢出队员"), Component.literal(member)));
    }

    private void confirmDisband(PartyListPacket.PartyInfo party) {
        if (!canAct()) return;
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed && canAct()) NetworkManager.sendPartyDisband(party.partyId);
            minecraft.setScreen(this);
        }, Component.literal("解散队伍"), Component.literal(party.ownerName + " 的队伍")));
    }

    private void addPublicParties(GuiElement root, PartyListPacket data, int x, int y, int w) {
        LobbyUi.section(root, x, y, w, "公开队伍");
        y += 18;
        double previousOffset = offsetOf(publicList);
        publicList = null;
        var parties = data.parties.stream().filter(p -> !p.partyId.equals(data.myPartyId)).toList();
        if (parties.isEmpty()) {
            if (receivedList) root.addChild(EspetroAuiWidgets.text(x, y + 3, "暂无公开队伍", UiTheme.TEXT_SECOND));
            return;
        }
        int viewportHeight = Math.max(0, height - LobbyUi.EDGE - LobbyUi.PAD - y);
        publicList = new ScrollableList(x, y, w, viewportHeight).setAlwaysShowScrollbar(false).setScrollStep(ROW_STEP);
        int rowY = 0;
        for (var party : parties) {
            int rowWidth = w - LIST_GUTTER;
            boolean full = party.memberCount >= data.maxPartySize;
            boolean canJoin = data.myPartyId == null && !party.locked && !full;
            String status = party.memberCount + " / " + data.maxPartySize
                + (party.locked ? "  锁定" : full ? "  已满" : party.hasPassword ? "  密码" : "");
            var row = LobbyUi.row(0, rowY, canJoin ? rowWidth - ACTION_W - 3 : rowWidth, ROW_H,
                party.ownerName + " 的队伍", "", status, false, null);
            row.setTooltip(List.of(Component.literal(party.ownerName + " 的队伍"), Component.literal(status)));
            publicList.addChild(row);
            if (canJoin) publicList.addChild(EspetroAuiWidgets.button(rowWidth - ACTION_W, rowY, ACTION_W, ROW_H, "加入", () -> {
                if (!canAct()) return;
                if (party.hasPassword) minecraft.setScreen(new JoinPartyScreen(this, party.partyId));
                else NetworkManager.sendPartyJoin(party.partyId, "");
            }));
            rowY += ROW_STEP;
        }
        publicList.setOffset(previousOffset);
        root.addChild(publicList);
    }

    private Map<String, PlayerInfo> onlineProfiles() {
        var result = new LinkedHashMap<String, PlayerInfo>();
        if (connection != null && !preview) {
            for (PlayerInfo player : connection.getOnlinePlayers()) {
                result.put(player.getProfile().getName(), player);
            }
        }
        return result;
    }

    private void addOnlinePlayers(GuiElement root, PartyListPacket data, PartyListPacket.PartyInfo mine,
                                  Map<String, PlayerInfo> online, int x, int w) {
        LobbyUi.section(root, x, CONTENT_TOP, w, "在线玩家");
        int y = SEARCH_Y + SEARCH_H + 4;
        var invite = presence == null ? null : presence.invitation();
        if (invite != null) {
            String title = invite.ownerName() + " 的邀请";
            var row = LobbyUi.row(x, y, w - 82, ROW_H, title, "", "", true, null);
            row.setTooltip(List.of(Component.literal(title)));
            root.addChild(row);
            root.addChild(EspetroAuiWidgets.primaryButton(x + w - 79, y, 38, ROW_H, "接受",
                () -> requestPresence("accept", invite.party().toString())));
            root.addChild(EspetroAuiWidgets.button(x + w - 38, y, 38, ROW_H, "拒绝",
                () -> requestPresence("decline", invite.party().toString())));
            y += ROW_STEP;
        }

        var candidates = new LinkedHashMap<String, LobbyQueryPacket.Row>();
        if (presence != null) for (var row : presence.candidates()) candidates.put(row.key(), row);
        var people = new LinkedHashMap<String, String>();
        UUID self = minecraft.player == null ? null : minecraft.player.getUUID();
        for (PlayerInfo player : online.values()) {
            if (!player.getProfile().getId().equals(self)) {
                people.put(player.getProfile().getId().toString(), player.getProfile().getName());
            }
        }
        for (var candidate : candidates.values()) people.putIfAbsent(candidate.key(), candidate.title());

        String query = playerSearch == null ? "" : playerSearch.getValue().strip().toLowerCase(Locale.ROOT);
        var names = new ArrayList<>(people.entrySet());
        names.removeIf(pair -> !pair.getValue().toLowerCase(Locale.ROOT).contains(query));
        names.sort(Comparator.comparing(Map.Entry<String, String>::getValue, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Map.Entry::getKey));

        double previousOffset = offsetOf(onlineList);
        onlineList = null;
        if (names.isEmpty()) {
            String state = !query.isEmpty() ? "没有匹配的玩家" : presence == null ? "正在读取在线玩家…" : "暂无其他在线玩家";
            root.addChild(EspetroAuiWidgets.text(x, y + 3, state, UiTheme.TEXT_SECOND));
            return;
        }
        onlineList = new ScrollableList(x, y, w, Math.max(0, height - LobbyUi.EDGE - LobbyUi.PAD - y))
            .setAlwaysShowScrollbar(false).setScrollStep(ROW_STEP);
        boolean ownerCanInvite = data.isOwner && mine != null && !mine.locked && mine.memberCount < data.maxPartySize;
        int rowY = 0;
        for (var person : names) {
            var candidate = candidates.get(person.getKey());
            boolean inMyParty = mine != null && mine.memberNames.contains(person.getValue());
            String status = inMyParty ? "本队成员" : "在线";
            if (candidate != null && !candidate.subtitle().isBlank()) status = candidate.subtitle();
            else if (!inMyParty && ownerCanInvite && presence != null && candidate == null) status = "不可邀请";
            boolean canInvite = candidate != null && candidate.subtitle().isBlank() && ownerCanInvite && !inMyParty;
            PlayerInfo info = online.get(person.getValue());
            UUID profileId = info == null ? null : info.getProfile().getId();
            addPerson(onlineList, w - LIST_GUTTER, rowY, person.getValue(), profileId, status,
                canInvite ? "邀请加入" : "", UiTheme.WARNING,
                canInvite ? () -> requestPresence("invite", person.getKey()) : null);
            rowY += ROW_STEP;
        }
        onlineList.setOffset(previousOffset);
        root.addChild(onlineList);
    }

    private void addPerson(ScrollableList list, int w, int y, String name, UUID player, String status,
                           String action, int actionColor, Runnable callback) {
        boolean hasAction = callback != null;
        int buttonWidth = hasAction ? (status.equals("成员") ? 25 : ACTION_W) : 0;
        int rowWidth = w - (hasAction ? buttonWidth + 3 : 0);
        var entry = new GuiElement(0, y, rowWidth, ROW_H) {
            @Override
            public void draw(GuiGraphics g, int refX, int refY, int sw, int sh, int mx, int my, float partialTick) {
                int x = refX + getX(), top = refY + getY();
                g.fill(x, top, x + rowWidth, top + ROW_H, UiTheme.CONTROL_NORMAL);
                var info = player == null || connection == null ? null : connection.getPlayerInfo(player);
                UUID portraitId = player == null ? UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)) : player;
                var skin = info == null ? DefaultPlayerSkin.getDefaultSkin(portraitId) : info.getSkinLocation();
                PlayerFaceRenderer.draw(g, skin, x + 4, top + 3, 11);
                int statusWidth = hasAction && !status.equals("成员") ? 0 : font.width(status);
                int textWidth = Math.max(0, rowWidth - 23 - statusWidth);
                g.drawString(font, font.plainSubstrByWidth(name, textWidth), x + 19, top + 5, UiTheme.TEXT, false);
                if (statusWidth > 0) {
                    g.drawString(font, status, x + rowWidth - statusWidth - 4, top + 5, UiTheme.TEXT_SECOND, false);
                }
            }
        };
        entry.setTooltip(List.of(Component.literal(name), Component.literal(status)));
        list.addChild(entry);
        if (hasAction) {
            var button = EspetroAuiWidgets.button(w - buttonWidth, y, buttonWidth, ROW_H, action, callback)
                .setTextColor(actionColor);
            if (actionColor == UiTheme.WARNING) {
                button.setColors(UiTheme.WARNING_SOFT, UiTheme.CONTROL_HOVER, UiTheme.CONTROL_SELECTED);
            }
            list.addChild(button);
        }
    }

    private static double offsetOf(ScrollableList list) {
        return list == null ? 0 : list.getOffset();
    }

    @Override
    public void tick() {
        super.tick();
        if (playerSearch != null) playerSearch.tick();
        refreshTimer++;
        if (refreshTimer == 1 || refreshTimer % 60 == 0) {
            if (canAct()) {
                requestPresence("party", "");
                NetworkManager.requestPartyList();
            }
        }
    }

    @Override
    public void onClose() {
        if (parent == null) super.onClose();
        else if (!isFadingOut()) openWithFade(parent, this);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ==================== 子界面：创建队伍 ====================

    /** 原版输入行为保留，外观与纸墨面板统一，并随亮暗主题实时更新。 */
    private static void drawPasswordField(GuiGraphics graphics, EditBox field,
                                          int mouseX, int mouseY, float partialTick) {
        if (field == null) return;
        field.setBordered(false);
        field.setTextColor(UiTheme.TEXT);
        field.setTextColorUneditable(UiTheme.TEXT_DISABLED);
        int x = field.getX() - UiTheme.GAP_XS;
        int y = field.getY() - UiTheme.HAIRLINE_WIDTH;
        int w = field.getWidth() + UiTheme.GAP_XS * 2;
        int h = field.getHeight() + UiTheme.HAIRLINE_WIDTH * 2;
        UiPaint.glassPanel(graphics, x, y, w, h,
            field.isFocused() ? UiTheme.CONTROL_HOVER : UiTheme.CONTROL_NORMAL);

        field.render(graphics, mouseX, mouseY, partialTick);
    }

    /** 简单输入密码并创建队伍。 */
    private static final class CreatePartyScreen extends EspetroMenuScreen {
        private final PartyScreen parent;
        private EditBox passwordField;

        CreatePartyScreen(PartyScreen parent) {
            super(Component.literal("创建队伍"));
            this.parent = parent;
        }

        @Override
        protected void init() {
            boolean passwordFocused = passwordField == null || passwordField.isFocused();
            super.init();
            int pw = Math.min(280, width - 40);
            int px = (width - pw) / 2;
            int py = (height - 100) / 2;
            int bw = pw - 60;
            int bx = px + 30;
            if (passwordField == null) {
                passwordField = new EditBox(Minecraft.getInstance().font, bx, py + 42, bw, 14,
                    Component.literal("密码"));
            } else {
                // Reuse the widget so chat returns and resizing retain cursor and selection.
                passwordField.setX(bx);
                passwordField.setY(py + 42);
                passwordField.setWidth(bw);
            }
            passwordField.setMaxLength(64);
            passwordField.setBordered(false);
            passwordField.setCanLoseFocus(true);
            addRenderableWidget(passwordField);
            setFocused(passwordFocused ? passwordField : null);
            passwordField.setFocused(passwordFocused);
        }

        @Override
        protected void renderBeforeMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            EspetroAuiWidgets.drawScreenShade(graphics, this.width, this.height);
        }

        @Override
        protected void renderAfterMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            drawPasswordField(graphics, passwordField, mouseX, mouseY, partialTick);
        }

        @Override
        protected void buildMenuRoot(GuiElement root) {
            int pw = Math.min(280, width - 40);
            int ph = 100;
            int px = (width - pw) / 2;
            int py = (height - ph) / 2;

            root.addChild(EspetroAuiWidgets.card(px, py, pw, ph));
            EspetroAuiWidgets.Text createTitle = EspetroAuiWidgets.centeredText(px, py + 6, pw,
                "创建新队伍", UiTheme.ACCENT);
            createTitle.setTextScale(UiTheme.TYPE_HEADING).setShadow(true);
            root.addChild(createTitle);
            root.addChild(EspetroAuiWidgets.centeredText(px, py + 22, pw,
                "输入密码（留空则不设密码）", UiTheme.TEXT_THIRD));

            int bw = pw - 60;
            int bx = px + 30;
            root.addChild(EspetroAuiWidgets.button(bx, py + 60, bw / 2 - 4, 14,
                "创建（无密码）", () -> {
                    if (!tutorialPreviewMode) {
                        NetworkManager.sendPartyCreate("");
                        Minecraft.getInstance().setScreen(parent);
                    }
                })
                .setTextColor(UiTheme.POSITIVE));
            root.addChild(EspetroAuiWidgets.button(bx + bw / 2 + 4, py + 60, bw / 2 - 4, 14,
                "创建", () -> {
                    if (!tutorialPreviewMode) {
                        String pwd = passwordField != null ? passwordField.getValue().trim() : "";
                        NetworkManager.sendPartyCreate(pwd);
                        Minecraft.getInstance().setScreen(parent);
                    }
                })
                .setTextColor(UiTheme.GOLD));

            int cbw = EspetroAuiWidgets.textButtonWidth("返回");
            root.addChild(EspetroAuiWidgets.button(px + pw / 2 - cbw / 2, py + 78, cbw, 14,
                "返回", () -> Minecraft.getInstance().setScreen(parent))
                .setTextColor(UiTheme.TEXT_SECOND));
        }

        @Override
        public void onClose() { Minecraft.getInstance().setScreen(parent); }

        @Override
        public boolean shouldCloseOnEsc() { return true; }
        @Override
        public boolean isPauseScreen() { return false; }
    }

    // ==================== 子界面：设置队伍密码 ====================

    private static final class SetPartyPasswordScreen extends EspetroMenuScreen {
        private final PartyScreen parent;
        private final UUID partyId;
        private EditBox passwordField;

        SetPartyPasswordScreen(PartyScreen parent, UUID partyId) {
            super(Component.literal("设置队伍密码"));
            this.parent = parent;
            this.partyId = partyId;
        }

        @Override
        protected void init() {
            boolean passwordFocused = passwordField == null || passwordField.isFocused();
            super.init();
            int pw = Math.min(260, width - 40);
            int px = (width - pw) / 2;
            int py = (height - 84) / 2;
            int bw = pw - 60;
            int bx = px + 30;
            if (passwordField == null) {
                passwordField = new EditBox(Minecraft.getInstance().font, bx, py + 28, bw, 14,
                    Component.literal("队伍密码"));
            } else {
                passwordField.setX(bx);
                passwordField.setY(py + 28);
                passwordField.setWidth(bw);
            }
            passwordField.setMaxLength(64);
            passwordField.setBordered(false);
            passwordField.setCanLoseFocus(true);
            addRenderableWidget(passwordField);
            setFocused(passwordFocused ? passwordField : null);
            passwordField.setFocused(passwordFocused);
        }

        @Override
        protected void renderBeforeMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            EspetroAuiWidgets.drawScreenShade(graphics, this.width, this.height);
        }

        @Override
        protected void renderAfterMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            drawPasswordField(graphics, passwordField, mouseX, mouseY, partialTick);
        }

        @Override
        protected void buildMenuRoot(GuiElement root) {
            int pw = Math.min(260, width - 40);
            int ph = 84;
            int px = (width - pw) / 2;
            int py = (height - ph) / 2;

            root.addChild(EspetroAuiWidgets.card(px, py, pw, ph));
            EspetroAuiWidgets.Text pwdTitle = EspetroAuiWidgets.centeredText(px, py + 6, pw,
                "设置队伍密码", UiTheme.ACCENT);
            pwdTitle.setTextScale(UiTheme.TYPE_HEADING).setShadow(true);
            root.addChild(pwdTitle);
            root.addChild(EspetroAuiWidgets.centeredText(px, py + 18, pw,
                "留空保存 = 清除密码（有密码时需密码才能加入）", UiTheme.TEXT_THIRD));

            int bw = pw - 60;
            int bx = px + 30;
            root.addChild(EspetroAuiWidgets.button(bx, py + 52, bw / 2 - 4, 14,
                "保存密码", () -> {
                    if (!tutorialPreviewMode) {
                        String pwd = passwordField != null ? passwordField.getValue().trim() : "";
                        NetworkManager.sendPartySetPassword(partyId, pwd);
                        Minecraft.getInstance().setScreen(parent);
                    }
                })
                .setTextColor(UiTheme.POSITIVE));
            root.addChild(EspetroAuiWidgets.button(bx + bw / 2 + 4, py + 52, bw / 2 - 4, 14,
                "返回", () -> Minecraft.getInstance().setScreen(parent))
                .setTextColor(UiTheme.TEXT_SECOND));
        }

        @Override
        public void onClose() { Minecraft.getInstance().setScreen(parent); }

        @Override
        public boolean shouldCloseOnEsc() { return true; }
        @Override
        public boolean isPauseScreen() { return false; }
    }

    // ==================== 子界面：加入队伍 ====================

    private static final class JoinPartyScreen extends EspetroMenuScreen {
        private final PartyScreen parent;
        private final UUID partyId;
        private EditBox passwordField;

        JoinPartyScreen(PartyScreen parent, UUID partyId) {
            super(Component.literal("输入密码"));
            this.parent = parent;
            this.partyId = partyId;
        }

        @Override
        protected void init() {
            boolean passwordFocused = passwordField == null || passwordField.isFocused();
            super.init();
            int pw = Math.min(240, width - 40);
            int px = (width - pw) / 2;
            int py = (height - 70) / 2;
            int bw = pw - 60;
            int bx = px + 30;
            if (passwordField == null) {
                passwordField = new EditBox(Minecraft.getInstance().font, bx, py + 26, bw, 14,
                    Component.literal("队伍密码"));
            } else {
                passwordField.setX(bx);
                passwordField.setY(py + 26);
                passwordField.setWidth(bw);
            }
            passwordField.setMaxLength(64);
            passwordField.setBordered(false);
            passwordField.setCanLoseFocus(true);
            addRenderableWidget(passwordField);
            setFocused(passwordFocused ? passwordField : null);
            passwordField.setFocused(passwordFocused);
        }

        @Override
        protected void renderBeforeMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            EspetroAuiWidgets.drawScreenShade(graphics, this.width, this.height);
        }

        @Override
        protected void renderAfterMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            drawPasswordField(graphics, passwordField, mouseX, mouseY, partialTick);
        }

        @Override
        protected void buildMenuRoot(GuiElement root) {
            int pw = Math.min(240, width - 40);
            int ph = 78;
            int px = (width - pw) / 2;
            int py = (height - ph) / 2;

            root.addChild(EspetroAuiWidgets.card(px, py, pw, ph));
            EspetroAuiWidgets.Text joinTitle = EspetroAuiWidgets.centeredText(px, py + 7, pw,
                "输入队伍密码", UiTheme.ACCENT);
            joinTitle.setTextScale(UiTheme.TYPE_HEADING).setShadow(true);
            root.addChild(joinTitle);

            int bw = pw - 60;
            int bx = px + 30;
            root.addChild(EspetroAuiWidgets.button(bx, py + 48, bw / 2 - 4, 14,
                "确认加入", () -> {
                    if (!tutorialPreviewMode) {
                        String pwd = passwordField != null ? passwordField.getValue().trim() : "";
                        NetworkManager.sendPartyJoin(partyId, pwd);
                        Minecraft.getInstance().setScreen(parent);
                    }
                })
                .setTextColor(UiTheme.POSITIVE));
            root.addChild(EspetroAuiWidgets.button(bx + bw / 2 + 4, py + 48, bw / 2 - 4, 14,
                "返回", () -> Minecraft.getInstance().setScreen(parent))
                .setTextColor(UiTheme.TEXT_SECOND));
        }

        @Override
        public void onClose() { Minecraft.getInstance().setScreen(parent); }

        @Override
        public boolean shouldCloseOnEsc() { return true; }
        @Override
        public boolean isPauseScreen() { return false; }
    }


}
