package org.espetro.client.gui;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import com.google.gson.reflect.TypeToken;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.espetro.client.aui.GuiElement;
import org.espetro.network.LobbyQueryPacket;
import org.espetro.network.NetworkManager;
import org.espetro.team.LobbyArchive;

import java.lang.reflect.Type;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class LobbyScreen extends EspetroMenuScreen {
    private static final Gson JSON = new Gson();
    private static final Type ROWS = new TypeToken<List<LobbyQueryPacket.Row>>() {}.getType();
    private static final Type ROUNDS = new TypeToken<List<LobbyArchive.Summary>>() {}.getType();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private LobbyQueryPacket request;
    private String page = "profile";
    private String faction = "";
    private String payload;
    private final java.util.Map<Type, Object> decoded = new java.util.HashMap<>();
    private List<LobbyQueryPacket.Row> factions = List.of();
    private List<LobbyQueryPacket.Row> roles = List.of();
    private final List<LobbyQueryPacket.Row> guns = new java.util.ArrayList<>();
    private final Map<String, ItemStack> kitGunStacks = new java.util.HashMap<>();
    private List<LobbyQueryPacket.Row> vehicles = List.of();
    private String activeRole = "";
    private String mapFilter = "";
    private String mapMode = "";
    private String archiveFilter = "";
    private String formationFilter = "";
    private String gunFilter = "";
    private String vehicleFilter = "";
    /** Vehicle catalogue tier shown in the faction card: big / mid / small. */
    private String vehicleTier = "mid";
    private String archiveQuery = "";
    private int archiveNext;
    private boolean loadingList;
    private boolean listError;
    private EditBox searchInput;
    private String searchScope = "";
    private java.util.function.Consumer<String> searchChange;
    private Runnable pendingSearch;
    private int debounce;
    private final Map<String, Double> scrollPositions = new java.util.HashMap<>();
    private final Map<String, ScrollableList> scrollPanels = new java.util.LinkedHashMap<>();
    private int matrixColumns;
    private int matrixColumn;
    private int matrixLeft;
    private int matrixTop;
    private int matrixWidth;
    private int variantLeft;
    private int variantTop;
    private int variantWidth;
    private int variantMax;
    private LobbyQueryPacket.Profile profile;
    private LobbyArchive.Summary selectedRound;
    private List<LobbyArchive.Summary> rounds = List.of();
    private int replayTick;
    private boolean draggingReplay;
    private boolean draggingModel;
    private boolean draggingMap;
    private int activeRoute;
    private double mapZoom = 1;
    private double mapPanX;
    private double mapPanY;
    private String detailName = "";
    private String equipmentSelection = "";
    private String selectedMap = "";
    private String equipmentTab = "";
    private String activeVariant = "";
    private String weaponVariant = "";
    private String selectedGunRow = "";
    private ItemStack weaponStack = ItemStack.EMPTY;
    private boolean weaponCompact = true;
    private boolean vehicleCompact = true;
    private boolean showWeaponStats = true;
    private boolean showVehicleStats = true;
    private final LobbyGunPreview gunPreview = new LobbyGunPreview();
    private PreviewRect modelArea = PreviewRect.EMPTY;
    private PreviewRect statsArea = PreviewRect.EMPTY;
    private PreviewRect statsToggle = PreviewRect.EMPTY;
    private PreviewRect boxesToggle = PreviewRect.EMPTY;
    private PreviewRect collisionToggle = PreviewRect.EMPTY;
    private ResourceLocation gunIcon;
    private int weaponVariantOffset;
    private int variantOffset;
    private final LobbyVehiclePreview vehiclePreview = new LobbyVehiclePreview();
    private final net.minecraft.client.gui.screens.Screen previewParent;
    private final boolean preview;
    private int split;
    private int cardTop;

    public LobbyScreen() {
        this(null, false);
    }

    LobbyScreen(net.minecraft.client.gui.screens.Screen previewParent, boolean preview) {
        super(Component.literal("服务器首页"));
        this.previewParent = previewParent;
        this.preview = preview;
        query("profile", "", 0);
    }

    private void query(String section, String id, int offset) {
        request = new LobbyQueryPacket(section, id, offset);
        if (preview) {
            var response = new LobbyQueryPacket.Response(section, id, offset, JSON.toJson(LobbyDevData.get(request)));
            Minecraft.getInstance().tell(() -> accept(response));
        } else NetworkManager.NET.sendToServer(request);
    }

    @Override
    protected int fadeSlideDistance() {
        return 10;
    }

    // The formation list resolves factions -> kits -> kit through server replies in one pane.
    private static String navigationPane(String page) {
        return switch (page) {
            case "factions", "kits", "kit" -> "formation";
            default -> page;
        };
    }

    private void open(String section, String id) {
        if (isFadingOut()) return;
        if (!navigationPane(section).equals(navigationPane(page))) beginFadeIn();
        draggingModel = false;
        vehiclePreview.endDrag();
        page = section;
        payload = null;
        decoded.clear();
        pendingSearch = null;
        loadingList = false;
        listError = false;
        if (section.equals("map")) {
            activeRoute = 0;
        }
        if (section.equals("map") || section.equals("replay")) {
            mapZoom = 1;
            mapPanX = 0;
            mapPanY = 0;
        }
        if (section.equals("weapon")) {
            gunIcon = weaponIcon(id);
            gunPreview.reset();
        }
        if (section.equals("vehicle")) {
            equipmentTab = "武器与弹种";
            matrixColumn = 0;
        }
        if (section.equals("kit")) {
            activeVariant = "";
            variantOffset = 0;
        }
        if (section.equals("archive")) {
            archiveQuery = archiveFilter.strip();
            fetchList(section, 0);
        } else {
            query(section, id, 0);
        }
        rebuildMenuRoot();
    }

    public static void accept(LobbyQueryPacket.Response response) {
        if (!(Minecraft.getInstance().screen instanceof LobbyScreen screen) || screen.request == null) return;
        var request = screen.request;
        if (!request.page().equals(response.page()) || !request.key().equals(response.key())
            || request.offset() != response.offset()) return;
        screen.payload = response.payload();
        screen.decoded.clear();
        switch (response.page()) {
            case "profile" -> screen.profile = screen.value(LobbyQueryPacket.Profile.class);
            case "factions" -> {
                screen.factions = screen.readRows();
                if (!screen.factions.isEmpty()) {
                    var first = screen.factions.stream().filter(row -> row.key().equals(screen.faction))
                        .findFirst().orElse(screen.factions.get(0));
                    screen.selectFaction(first.key());
                    return;
                }
            }
            case "kits" -> {
                screen.roles = screen.readRows();
                if (!screen.roles.isEmpty()) {
                    var first = screen.roles.stream().filter(row -> row.key().equals(screen.activeRole))
                        .findFirst().orElse(screen.roles.get(0));
                    screen.selectRole(first.key());
                    return;
                }
            }
            case "vehicles" -> screen.vehicles = screen.readRows();
            case "archive" -> {
                var result = screen.<List<LobbyArchive.Summary>>value(ROUNDS);
                var entries = result == null ? List.<LobbyArchive.Summary>of() : result;
                screen.rounds = merge(response.offset() == 0 ? List.of() : screen.rounds, entries, LobbyArchive.Summary::id);
                screen.archiveNext = entries.size() == 24 ? response.offset() + entries.size() : 0;
                screen.loadingList = false;
                screen.listError = "null".equals(response.payload());
            }
            case "delete" -> {
                screen.selectedRound = null;
                screen.open("archive", "");
                return;
            }
        }
        screen.rebuildMenuRoot();
    }

    @SuppressWarnings("unchecked")
    private <T> T value(Type type) {
        return payload == null || payload.equals("null") ? null : (T) decoded.computeIfAbsent(type, k -> JSON.fromJson(payload, k));
    }

    private List<LobbyQueryPacket.Row> readRows() {
        List<LobbyQueryPacket.Row> result = value(ROWS);
        return result == null ? List.of() : result;
    }

    private String heading() {
        return switch (page) {
            case "profile" -> profile == null ? "STM服务器欢迎您" : profile.welcome();
            case "factions", "kits", "kit", "vehicles" -> "编制信息";
            case "weapons", "weapon" -> "编制信息 / 职业武器";
            case "vehicle" -> "编制信息 / 载具查询";
            case "maps" -> "地图查询";
            case "map" -> "地图查询 / " + detailName;
            case "archive" -> "功德林";
            case "replay" -> "功德林 / 战局详情";
            default -> "";
        };
    }

    @Override
    protected void buildMenuRoot(GuiElement root) {
        split = switch (page) {
            case "profile" -> Math.max(105, width * 31 / 100);
            case "archive" -> Math.max(106, width * 34 / 100);
            case "weapon", "vehicle" -> Math.max(88, width * 24 / 100);
            default -> Math.max(98, width * 28 / 100);
        };
        cardTop = LobbyUi.BODY;
        modelArea = statsArea = statsToggle = boxesToggle = collisionToggle = PreviewRect.EMPTY;
        matrixWidth = 0;
        variantWidth = 0;
        boolean hasSearch = List.of("factions", "kits", "kit", "vehicles", "weapon", "vehicle", "maps", "archive").contains(page);
        if (!hasSearch && searchInput != null) {
            searchInput.visible = false;
            if (getFocused() == searchInput) setFocused(null);
            searchScope = "";
        }
        if (!"profile".equals(page)) LobbyUi.back(root, () -> open("profile", ""));
        switch (page) {
            case "profile" -> home(root);
            case "factions", "kits", "kit", "vehicles" -> formations(root);
            case "maps" -> mapList(root);
            case "weapon", "vehicle" -> equipment(root);
            case "map" -> map(root);
            case "archive" -> archive(root);
            case "replay" -> replay(root);
        }
        if (payload == null && !"profile".equals(page)) {
            label(root, split + 12, height - 15, "正在读取服务器资料…");
        } else if ("null".equals(payload)) {
            label(root, split + 12, height - 15, "资料暂不可用");
        }
    }

    private void home(GuiElement root) {
        int x = split + 10;
        int w = width - x - 11;
        int h = Math.max(27, Math.min(37, (height - cardTop - 15) / 5));
        LobbyUi.section(root, 11, cardTop + 5, split - 17, "玩家信息");
        root.addChild(LobbyUi.row(x, cardTop + 6, w, h, "编制信息", "职业、武器和载具", "›", false,
            () -> open("factions", "")));
        root.addChild(LobbyUi.row(x, cardTop + 9 + h, w, h, "地图查询", "地图、进攻路线和双方主基地", "›", false,
            () -> open("maps", "")));
        root.addChild(LobbyUi.row(x, cardTop + 12 + h * 2, w, h, "功德林", "战局档案与地图回顾", "›", false,
            () -> open("archive", "")));
        root.addChild(LobbyUi.row(x, cardTop + 15 + h * 3, w, h, "组队匹配", "创建、加入或邀请队友", "›", false,
            () -> {
                if (!preview) NetworkManager.requestPartyList();
                openWithFade(new PartyScreen(this, preview), this);
            }));
    }

    private void selectFaction(String id) {
        if (!id.equals(faction)) {
            faction = id;
            activeRole = "";
            resetScroll("roles:" + id);
        }
        open("kits", id);
    }

    private void selectRole(String id) {
        if (id.equals(activeRole) && page.equals("kit")) return;
        activeRole = id;
        open("kit", id);
    }

    private static <T, K> List<T> merge(List<T> old, List<T> incoming, java.util.function.Function<T, K> id) {
        Map<K, T> merged = new java.util.LinkedHashMap<>();
        for (T row : old) merged.put(id.apply(row), row);
        for (T row : incoming) merged.put(id.apply(row), row);
        return List.copyOf(merged.values());
    }

    private void fetchList(String section, int offset) {
        loadingList = true;
        listError = false;
        query(section, archiveQuery, offset);
    }

    private void queueSearch(String section, String text) {
        archiveFilter = text;
        resetScroll("rounds");
        if (section.equals("archive")) selectedRound = null;
        // Ignore any response from the old search during the debounce window.
        if (page.equals(section)) request = null;
        pendingSearch = () -> {
            archiveQuery = text.strip();
            archiveNext = 0;
            fetchList(section, 0);
        };
        debounce = 5;
        listError = false;
        rebuildMenuRoot();
    }

    @Override
    public void tick() {
        super.tick();
        if (searchInput != null) searchInput.tick();
        if (pendingSearch != null && --debounce <= 0) {
            var run = pendingSearch;
            pendingSearch = null;
            run.run();
            rebuildMenuRoot();
        }
    }

    @Override
    protected void init() {
        searchInput = new EditBox(font, 0, 0, 1, 16, Component.literal("搜索"));
        searchInput.visible = false;
        searchInput.setMaxLength(90);
        searchInput.setResponder(text -> {
            if (searchChange != null && searchInput.visible) searchChange.accept(text);
        });
        searchScope = "";
        addWidget(searchInput);
        super.init();
    }

    @Override
    protected void beforeMenuRebuild() {
        super.beforeMenuRebuild();
        scrollPanels.forEach((id, view) -> scrollPositions.put(id, view.getOffset()));
        scrollPanels.clear();
    }

    private ScrollableList scroll(GuiElement root, String key, int x, int y, int w, int h) {
        var panel = new ScrollableList(x, y, Math.max(1, w), Math.max(1, h)).setAlwaysShowScrollbar(false).setScrollStep(13);
        scrollPanels.put(key, panel);
        root.addChild(panel);
        return panel;
    }

    private void restore(String key) {
        var panel = scrollPanels.get(key);
        if (panel != null) panel.setOffset(scrollPositions.getOrDefault(key, 0d));
    }

    private void resetScroll(String key) {
        scrollPositions.remove(key);
        scrollPanels.remove(key);
    }

    private void inlineSearch(String scope, int x, int y, int w, String hint, String current,
                              java.util.function.Consumer<String> change) {
        if (searchInput == null) return;
        searchInput.setX(x);
        searchInput.setY(y);
        searchInput.setWidth(Math.max(20, w));
        searchInput.setTextColor(UiTheme.TEXT);
        searchInput.setHint(Component.literal(hint).withStyle(net.minecraft.ChatFormatting.GRAY));
        searchChange = null;
        if (!scope.equals(searchScope)) {
            if (getFocused() == searchInput) setFocused(null);
            searchInput.setValue(current);
            searchScope = scope;
        }
        searchInput.visible = true;
        searchChange = change;
    }

    @Override
    protected void renderAfterMenu(GuiGraphics g, int mx, int my, float frame) {
        if (searchInput != null && searchInput.visible) searchInput.render(g, mx, my, frame);
    }

    private static boolean matches(String name, String filter) {
        return name != null && name.toLowerCase(Locale.ROOT).contains(filter.strip().toLowerCase(Locale.ROOT));
    }

    private static String translated(String title) {
        return title == null ? "" : Component.translatable(title).getString();
    }

    private void formations(GuiElement root) {
        int left = 11, leftW = split - 17, top = cardTop + 43;
        LobbyUi.section(root, left, cardTop + 5, leftW, "服务器编制");
        boolean browseVehicles = page.equals("vehicles");
        inlineSearch(browseVehicles ? "vehicle" : "formation", left, cardTop + 22, leftW,
            browseVehicles ? "搜索该编制的载具" : "搜索编制", browseVehicles ? vehicleFilter : formationFilter, value -> {
                if (browseVehicles) { vehicleFilter = value; resetScroll("vehicle-catalog"); }
                else { formationFilter = value; resetScroll("factions"); }
                rebuildMenuRoot();
            });
        var formationRows = factions.stream().filter(row -> browseVehicles || matches(row.title() + " " + row.subtitle(), formationFilter)).toList();
        var list = scroll(root, "factions", left, top, leftW, height - top - 9);
        for (int i = 0; i < formationRows.size(); i++) {
            var row = formationRows.get(i);
            list.addChild(LobbyUi.flagRow(0, i * 27, leftW - 5, 25, row.title(), row.subtitle(), row.flag(),
                row.key().equals(faction), () -> selectFaction(row.key())));
        }
        restore("factions");
        if (formationRows.isEmpty() && payload != null) label(root, left, top + 9, "未找到匹配的编制");
        int x = split + 10;
        int contentW = width - x - 11;
        String title = factions.stream().filter(row -> row.key().equals(faction))
            .map(LobbyQueryPacket.Row::title).findFirst().orElse("编制信息");
        LobbyUi.section(root, x, cardTop + 5, contentW, title);
        tab(root, x, cardTop + 22, 42, "职业", !browseVehicles, () -> {
            if (!faction.isBlank()) open("kits", faction);
        });
        tab(root, x + 46, cardTop + 22, 42, "载具", browseVehicles, () -> {
            if (!faction.isBlank()) open("vehicles", vehicleTier + "|" + faction);
        });
        if (browseVehicles) {
            int tierY = cardTop + 22 + 20;
            String[] tiers = {"big", "mid", "small"};
            String[] tierLabels = {"大图", "中图", "小图"};
            for (int i = 0; i < tiers.length; i++) {
                String tier = tiers[i];
                tab(root, x + i * 46, tierY, 42, tierLabels[i], tier.equals(vehicleTier), () -> {
                    vehicleTier = tier;
                    if (!faction.isBlank()) open("vehicles", tier + "|" + faction);
                    else rebuildMenuRoot();
                });
            }
            int listTop = tierY + 20;
            var filtered = vehicles.stream().filter(row -> matches(row.title() + " " + row.subtitle(), vehicleFilter)).toList();
            var catalog = scroll(root, "vehicle-catalog", x, listTop, contentW, height - listTop - 9);
            for (int i = 0; i < filtered.size(); i++) {
                var row = filtered.get(i);
                catalog.addChild(LobbyUi.row(0, i * 27, contentW - 5, 25, row.title(), row.subtitle(), "查看 ›",
                    row.key().equals(equipmentSelection), () -> openEquipment(row, true)));
            }
            restore("vehicle-catalog");
            if (filtered.isEmpty() && payload != null) {
                label(root, x, listTop + 5, "该编制在大/中/小图档位下都没有载具");
            }
            return;
        }
        int roleW = Math.max(61, Math.min(128, contentW / 3));
        String scope = "roles:" + faction;
        var roster = scroll(root, scope, x, top, roleW, height - top - 9);
        for (int i = 0; i < roles.size(); i++) {
            var row = roles.get(i);
            roster.addChild(LobbyUi.roleRow(0, i * 22, roleW - 5, 20, row.title(), row.icon(),
                activeRole.equals(row.key()), () -> selectRole(row.key())));
        }
        restore(scope);
        if ("kit".equals(page)) kit(root, x + roleW + 7, top);
        else if ("kits".equals(page) && roles.isEmpty() && payload != null) label(root, x, top + 4, "该编制暂无职业");
    }

    private void addEquipmentList(GuiElement root, List<LobbyQueryPacket.Row> data, boolean vehicle, int y) {
        String key = vehicle ? "vehicle-sidebar" : "guns";
        int w = split - 17;
        var view = scroll(root, key, 11, y, w, height - y - 10);
        var filtered = vehicle ? data.stream().filter(row -> matches(row.title() + " " + row.subtitle(), vehicleFilter)).toList()
            : data.stream().filter(row -> matches(row.title() + " " + row.subtitle(), gunFilter)).toList();
        for (int i = 0; i < filtered.size(); i++) {
            var row = filtered.get(i);
            view.addChild(LobbyUi.row(0, i * 24, w - 5, 22, vehicle ? translated(row.title()) : row.title(), "", "",
                row.key().equals(vehicle ? equipmentSelection : selectedGunRow), () -> openEquipment(row, vehicle)));
        }
        restore(key);
    }

    private void openEquipment(LobbyQueryPacket.Row row, boolean vehicle) {
        if (vehicle) {
            if (page.equals("vehicle") && row.key().equals(equipmentSelection)) return;
            equipmentSelection = row.key();
            detailName = translated(row.title());
            open("vehicle", row.key());
            return;
        }
        if (page.equals("weapon") && row.key().equals(selectedGunRow)) return;
        if (!page.equals("weapon")) {
            weaponVariant = activeVariant;
            weaponVariantOffset = variantOffset;
            resetScroll("guns");
        }
        selectedGunRow = row.key();
        equipmentSelection = row.subtitle();
        weaponStack = kitGunStacks.getOrDefault(selectedGunRow, ItemStack.EMPTY);
        detailName = row.title();
        open("weapon", equipmentSelection);
    }

    private ItemStack currentGunStack() {
        return weaponStack;
    }

    private void mapList(GuiElement root) {
        int w = width - 22;
        LobbyUi.section(root, 11, cardTop + 5, w, "服务器地图");
        inlineSearch("maps", 11, cardTop + 22, 90, "搜索地图名称", mapFilter, value -> {
            mapFilter = value;
            resetScroll("maps");
            rebuildMenuRoot();
        });
        int tabX = 107;
        for (String mode : List.of("", "AAS", "RAAS")) {
            tab(root, tabX, cardTop + 22, 38, mode.isEmpty() ? "全部" : mode, mode.equals(mapMode), () -> {
                mapMode = mode;
                resetScroll("maps");
                rebuildMenuRoot();
            });
            tabX += 42;
        }
        var maps = readRows().stream().filter(row -> matches(row.title(), mapFilter))
            .filter(row -> mapMode.isEmpty() || matches(row.subtitle(), mapMode)).toList();
        int top = cardTop + 43;
        int h = Math.max(36, Math.min(79, (height - top - 12) / 3));
        int imageW = Math.max(58, Math.min(w / 3, (h - 6) * 16 / 9));
        var view = scroll(root, "maps", 11, top, w, height - top - 9);
        for (int i = 0; i < maps.size(); i++) {
            var row = maps.get(i);
            view.addChild(LobbyUi.imageRow(0, i * (h + 3), w - 5, h, row.title(), row.subtitle(),
                "查看地图 ›", row.key(), imageW, row.key().equals(selectedMap), () -> {
                    selectedMap = row.key();
                    detailName = row.title();
                    open("map", row.key());
                }));
        }
        restore("maps");
        if (maps.isEmpty() && payload != null) label(root, 11, top + 7, "没有符合条件的地图");
    }

    private static void tab(GuiElement root, int x, int y, int w, String label, boolean active, Runnable action) {
        root.addChild(LobbyUi.row(x, y, w, 15, label, "", "", active, action));
    }

    private void kit(GuiElement root, int x, int top) {
        JsonObject data = value(JsonObject.class);
        if (data == null) return;
        int space = width - x - 11;
        LobbyUi.section(root, x, top, space, field(data, "name"));
        var variants = data.getAsJsonObject("variants");
        if (variants == null || variants.size() == 0) return;
        if (!variants.has(activeVariant)) activeVariant = variants.entrySet().iterator().next().getKey();
        int tabW = Math.max(43, Math.min(70, space / variants.size() - 3));
        var entries = List.copyOf(variants.entrySet());
        int visible = Math.max(1, (space + 3) / (tabW + 3));
        variantLeft = x;
        variantTop = top + 18;
        variantWidth = space;
        variantMax = Math.max(0, entries.size() - visible);
        variantOffset = Math.min(variantOffset, variantMax);
        for (int i = variantOffset; i < Math.min(entries.size(), variantOffset + visible); i++) {
            var entry = entries.get(i);
            tab(root, x + (tabW + 3) * (i - variantOffset), variantTop, tabW,
                field(entry.getValue().getAsJsonObject(), "name"), entry.getKey().equals(activeVariant), () -> {
                    activeVariant = entry.getKey();
                    rebuildMenuRoot();
                });
        }
        var current = variants.getAsJsonObject(activeVariant);
        label(root, x, top + 37, font.plainSubstrByWidth(field(current, "description"), Math.max(0, space)));
        LobbyUi.section(root, x, top + 51, space, "装备与物资");
        String key = "kit:" + activeRole + ":" + activeVariant;
        var gear = scroll(root, key, x, top + 69, space, height - top - 78);
        guns.clear();
        kitGunStacks.clear();
        int next = kitItems(gear, current.getAsJsonArray("inventory"), space - 5, 0, false);
        if (current.has("resupply")) {
            String cost = field(current, "resupplyAmmoCost");
            LobbyUi.section(gear, 0, next + 3, space - 5, cost.isBlank() ? "补给项目" : "补给项目  ·  " + cost);
            next = kitItems(gear, current.getAsJsonArray("resupply"), space - 5, next + 21, true);
        }
        if (next == 0) label(root, x, top + 70, "该变体暂无物品");
        restore(key);
    }

    private int kitItems(ScrollableList view, com.google.gson.JsonArray items, int w, int y, boolean resupply) {
        if (items == null) return y;
        for (int index = 0; index < items.size(); index++) {
            var item = items.get(index).getAsJsonObject();
            var component = Component.Serializer.fromJson(field(item, "name"));
            String name = component == null ? "" : component.getString();
            String itemId = field(item, "itemId");
            String gunKey = field(item, "_gun");
            ItemStack stack = LobbyUi.previewStack(field(item, "stack"), itemId);
            var tag = stack.getTag();
            if (tag != null && tag.contains("GunId", Tag.TAG_STRING)) gunKey = tag.getString("GunId");
            ResourceLocation gun = gunKey.isBlank() ? null : ResourceLocation.tryParse(gunKey);
            Runnable action = null;
            if (gun != null) {
                if (stack.isEmpty() && itemId.isBlank()) stack = LobbyUi.previewStack("", "tacz:modern_kinetic_gun");
                if (!stack.isEmpty() && (tag == null || !tag.contains("GunId", Tag.TAG_STRING))) {
                    stack.getOrCreateTag().putString("GunId", gun.toString());
                }
                name = gunDisplayName(gun, stack, component);
                String key = (resupply ? "resupply:" : "inventory:") + index;
                var row = new LobbyQueryPacket.Row(key, name, gun.toString());
                guns.add(row);
                kitGunStacks.put(key, stack);
                action = () -> openEquipment(row, false);
            }
            String amount = "×" + field(item, "count");
            if (resupply && item.has("max")) amount += " / " + field(item, "max");
            if (resupply && item.has("ammoCost")) amount += "  ·  " + field(item, "ammoCost") + " 点";
            view.addChild(LobbyUi.itemRow(0, y, w, 22, name, amount, gun == null ? "" : "武器数据 ›", stack, action));
            y += 24;
        }
        return y;
    }

    private void equipment(GuiElement root) {
        boolean vehicle = "vehicle".equals(page);
        String listName = vehicle ? "载具列表" : "职业武器";
        LobbyUi.section(root, 11, cardTop + 5, split - 17, listName);
        tab(root, 11, cardTop + 22, split - 17, vehicle ? "‹ 返回编制载具" : "‹ 返回职业", false, this::backFromEquipment);
        inlineSearch(vehicle ? "vehicle" : "weapons", 11, cardTop + 40, split - 17,
            vehicle ? "搜索载具" : "搜索武器", vehicle ? vehicleFilter : gunFilter, v -> {
                if (vehicle) {
                    vehicleFilter = v;
                    resetScroll("vehicle-sidebar");
                } else {
                    gunFilter = v;
                    resetScroll("guns");
                }
                rebuildMenuRoot();
            });
        addEquipmentList(root, vehicle ? vehicles : guns, vehicle, cardTop + 61);
        int x = split + 12;
        int right = width - 12;
        boolean compact = vehicle ? vehicleCompact : weaponCompact;
        LobbyUi.section(root, x, cardTop + 5, right - x - (vehicle ? 100 : 49), detailName);
        tab(root, right - 46, cardTop + 4, 46, compact ? "详细" : "简略", false, () -> {
            if (vehicle) vehicleCompact = !vehicleCompact;
            else weaponCompact = !weaponCompact;
            rebuildMenuRoot();
        });
        boolean collision = vehicle && !compact && equipmentTab.equals("碰撞与规则");
        if (vehicle && !compact) {
            var tabs = List.of("武器与弹种", "车体与席位", "碰撞与规则");
            int tabW = Math.min(77, Math.max(46, (right - x - 9) / tabs.size()));
            for (int i = 0; i < tabs.size(); i++) {
                String name = tabs.get(i);
                tab(root, x + (tabW + 3) * i, cardTop + 23, tabW, name, name.equals(equipmentTab), () -> {
                    equipmentTab = name;
                    rebuildMenuRoot();
                });
            }
        }
        JsonObject data = value(JsonObject.class);
        if (data == null) return;
        if (compact || collision) {
            int viewTop = cardTop + (compact ? 22 : 45);
            modelArea = new PreviewRect(x, viewTop, compact ? right - x : collisionViewportWidth(), height - 12 - viewTop);
            addPreviewControls(root, data, vehicle, compact);
            if (compact) return;
        } else if (!vehicle) {
            modelArea = new PreviewRect(x, cardTop + 22, (right - x) * 42 / 100, WEAPON_BAND_H);
        }
        var rows = new java.util.ArrayList<Parameter>();
        int top = cardTop + (vehicle ? 45 : 22 + WEAPON_BAND_H + 8);
        if (collision) {
            int viewportW = collisionViewportWidth();
            x += viewportW + 5;
            LobbyUi.section(root, x, top, right - x, "碰撞与伤害规则");
            top += 18;
        } else if (vehicle && equipmentTab.equals("武器与弹种") && data.has("Weapons")) {
            weaponMatrix(root, data, x, top);
            return;
        } else {
            LobbyUi.section(root, x, top, right - x, vehicle ? "车体与席位参数" : "详细参数");
            top += 18;
        }
        for (var entry : data.entrySet()) {
            String key = entry.getKey();
            if (vehicle) {
                if (key.startsWith("_") || key.equals("TerrainCompat") || key.equals("OBB")) continue;
                if (collision != (key.equals("CollisionLevel") || key.equals("DamageModifiers"))) continue;
                if (!collision && equipmentTab.equals("武器与弹种") != key.equals("Weapons")) continue;
            }
            collect(rows, parameterName(key), entry.getValue());
        }
        String paneKey = "parameters:" + equipmentSelection + ":" + (vehicle ? equipmentTab : "weapon");
        int widthAvailable = right - x;
        var values = scroll(root, paneKey, x, top, widthAvailable, height - top - 9);
        int n = !collision && widthAvailable >= 240 ? 2 : 1;
        if (!vehicle) gunParameters(values, data, widthAvailable - 5, n);
        else if (!collision && equipmentTab.equals("车体与席位")) vehicleParameters(values, data, widthAvailable - 5, n);
        else addParameters(values, rows, widthAvailable - 5, 0, n);
        restore(paneKey);
    }

    private void backFromEquipment() {
        if (page.equals("vehicle")) {
            open("vehicles", vehicleTier + "|" + faction);
        } else if (!activeRole.isEmpty()) {
            open("kit", activeRole);
            activeVariant = weaponVariant;
            variantOffset = weaponVariantOffset;
        } else {
            open("kits", faction);
        }
    }

    private record PreviewRect(int x, int y, int w, int h) {
        static final PreviewRect EMPTY = new PreviewRect(0, 0, 0, 0);

        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private void addPreviewControls(GuiElement root, JsonObject data, boolean vehicle, boolean compact) {
        var v = modelArea;
        int right = v.x + v.w - 3;
        if (vehicle) {
            int w = Math.min(65, v.w - 6);
            boxesToggle = new PreviewRect(right - w, v.y + v.h - 18, w, 15);
            tab(root, boxesToggle.x, boxesToggle.y, w, vehiclePreview.boxes ? "碰撞框  开" : "碰撞框  关",
                vehiclePreview.boxes, () -> {
                    vehiclePreview.boxes = !vehiclePreview.boxes;
                    rebuildMenuRoot();
                });
            collisionToggle = new PreviewRect(boxesToggle.x - w - 4, boxesToggle.y, w, 15);
            tab(root, collisionToggle.x, collisionToggle.y, w,
                vehiclePreview.collisions ? "碰撞体  开" : "碰撞体  关",
                vehiclePreview.collisions, () -> {
                    vehiclePreview.collisions = !vehiclePreview.collisions;
                    rebuildMenuRoot();
                });
        }
        if (!compact) return;
        boolean visible = vehicle ? showVehicleStats : showWeaponStats;
        statsToggle = new PreviewRect(right - 48, v.y + 3, 48, 15);
        tab(root, statsToggle.x, statsToggle.y, statsToggle.w, visible ? "收起数据" : "显示数据", visible, () -> {
            if (vehicle) showVehicleStats = !showVehicleStats;
            else showWeaponStats = !showWeaponStats;
            rebuildMenuRoot();
        });
        if (!visible) return;

        List<Parameter> rows;
        if (vehicle) {
            String deployment = vehicles.stream().filter(row -> row.key().equals(equipmentSelection))
                .map(LobbyQueryPacket.Row::subtitle).findFirst().orElse("");
            var combined = new java.util.ArrayList<Parameter>();
            LobbyVehicleSummary.rows(data, deployment).forEach(row -> combined.add(new Parameter(row.label(), row.value())));
            combined.addAll(vehicleWeaponRows(data));
            rows = combined;
        } else {
            rows = compactGunRows(data);
        }
        int w = Math.min(v.w - 6, Math.max(114, Math.min(198, v.w * 37 / 100)));
        int chartH = 49;
        int h = Math.min(v.h - 43, 19 + rows.size() * 13 + (vehicle ? 0 : (chartH + 3) * 2));
        if (h < 18) return;
        statsArea = new PreviewRect(right - w, v.y + 21, w, h);
        var panel = new GuiElement(statsArea.x, statsArea.y, w, h) {
            @Override public void draw(GuiGraphics g, int rx, int ry, int sw, int sh, int mx, int my, float dt) {
                int left = rx + getX(), top = ry + getY();
                g.fill(left, top, left + getWidth(), top + getHeight(), UiTheme.withAlpha(UiTheme.GLASS_PANEL, 235));
                super.draw(g, rx, ry, sw, sh, mx, my, dt);
            }
        };
        root.addChild(panel);
        LobbyUi.section(panel, 4, 2, w - 8, vehicle ? "载具数据" : "枪械数据");
        var body = new ScrollableList(2, 17, w - 4, h - 19).setAlwaysShowScrollbar(false).setScrollStep(13);
        panel.addChild(body);
        int bodyW = w - 9;
        int y = addParameters(body, rows, bodyW, 0, 1);
        if (!vehicle) {
            for (boolean recoil : List.of(false, true)) {
                body.addChild(new GuiElement(0, y, bodyW, chartH) {
                    @Override public void draw(GuiGraphics g, int rx, int ry, int sw, int sh, int mx, int my, float dt) {
                        drawWeaponChart(g, data, rx + getX(), ry + getY(), getWidth(), getHeight(), recoil,
                            hasFocus() ? mx : -1, hasFocus() ? my : -1);
                    }
                });
                y += chartH + 3;
            }
        }
    }

    private static List<Parameter> compactGunRows(JsonObject data) {
        return List.of(new Parameter("射速", statNumber(data, "rpm", " RPM")),
            new Parameter("出膛速度", statNumber(data.getAsJsonObject("bullet"), "speed", " m/s")),
            new Parameter("瞄准时间", statNumber(data, "aim_time", " s")),
            new Parameter("瞄准射击精度", statNumber(data.getAsJsonObject("inaccuracy"), "aim", "°")),
            new Parameter("重量", statNumber(data, "weight", "")),
            new Parameter("射击模式", fireModeText(data.get("fire_mode"))));
    }

    /** Every weapon mounted on the hull, grouped by the seat that controls it. */
    private static List<Parameter> vehicleWeaponRows(JsonObject data) {
        var rows = new java.util.ArrayList<Parameter>();
        var seats = data.getAsJsonArray("Seats");
        var weapons = data.getAsJsonObject("Weapons");
        if (seats == null || weapons == null) return rows;
        var names = data.getAsJsonObject("_weaponNames");
        int turret = wholeNumber(data, "TurretControllerIndex", -1);
        int station = wholeNumber(data, "PassengerWeaponStationControllerIndex", -1);
        for (int i = 0; i < seats.size(); i++) {
            if (!seats.get(i).isJsonObject()) continue;
            var mounted = seats.get(i).getAsJsonObject().getAsJsonArray("Weapons");
            if (mounted == null || mounted.isEmpty()) continue;
            String role = i == turret ? "炮手" : i == station ? "车长" : "乘员 " + (i + 1);
            rows.add(new Parameter(role + " · " + (i + 1) + " 号位", ""));
            for (var entry : mounted) {
                if (!entry.isJsonPrimitive()) continue;
                String key = entry.getAsString();
                var definition = weapons.getAsJsonObject(key);
                if (definition == null || !definition.isJsonObject()) continue;
                weaponRows(rows, key, definition, names == null ? null : names.getAsJsonObject(key));
            }
        }
        return rows;
    }

    private static void weaponRows(List<Parameter> rows, String key, JsonObject definition, JsonObject names) {
        String label = names != null && names.has("name") ? weaponLabel(names.get("name").getAsString()) : weaponLabel(key);
        rows.add(new Parameter("▍ " + label, ""));
        double reload = number(definition, "EmptyReloadTime", 0) / 20.0;
        if (reload > 0) rows.add(new Parameter("　装填时间", plain(reload, 1) + " 秒"));
        double rpm = number(definition, "RPM", 0);
        if (rpm > 0) rows.add(new Parameter("　射速", plain(rpm, 0) + " 发/分"));
        double magazine = number(definition, "Magazine", 0);
        if (magazine > 1) rows.add(new Parameter("　弹匣容量", plain(magazine, 0)));
        var ammo = definition.get("AmmoType");
        if (ammo == null || !ammo.isJsonArray() || ammo.getAsJsonArray().isEmpty()) {
            ballistics(rows, definition, null);
            return;
        }
        var list = ammo.getAsJsonArray();
        for (int i = 0; i < list.size(); i++) {
            JsonObject override = null;
            if (list.get(i).isJsonObject()) {
                var element = list.get(i).getAsJsonObject();
                if (element.has("Override") && element.get("Override").isJsonObject()) {
                    override = element.getAsJsonObject("Override");
                }
            }
            String ammoLabel = null;
            if (names != null) {
                var named = names.getAsJsonArray("ammo");
                if (named != null && named.size() > i && named.get(i).isJsonPrimitive()) {
                    ammoLabel = weaponLabel(named.get(i).getAsString());
                }
            }
            rows.add(new Parameter("　▸ " + (ammoLabel == null ? label : ammoLabel), ""));
            ballistics(rows, definition, override);
        }
    }

    private static void ballistics(List<Parameter> rows, JsonObject definition, JsonObject override) {
        double velocity = stat(override, definition, "Velocity");
        if (velocity > 0) rows.add(new Parameter("　　出膛速度", plain(velocity * 20, 0) + " 米/秒"));
        double damage = stat(override, definition, "Damage");
        if (damage > 0) rows.add(new Parameter("　　命中伤害", plain(damage, 1)));
        double splash = stat(override, definition, "ExplosionDamage");
        if (splash > 0) rows.add(new Parameter("　　爆炸溅射", plain(splash, 1)));
        double radius = stat(override, definition, "ExplosionRadius");
        if (radius > 0) rows.add(new Parameter("　　爆炸半径", plain(radius, 1) + " 格"));
        double spread = stat(override, definition, "Spread");
        if (spread > 0) rows.add(new Parameter("　　扩散", plain(spread, 3)));
    }

    private static double stat(JsonObject override, JsonObject definition, String key) {
        if (override != null && override.has(key) && override.get(key).isJsonPrimitive()
            && override.get(key).getAsJsonPrimitive().isNumber()) {
            return override.get(key).getAsDouble();
        }
        return number(definition, key, 0);
    }

    private static double number(JsonObject group, String key, double fallback) {
        if (group == null || !group.has(key) || !group.get(key).isJsonPrimitive()) return fallback;
        try {
            return group.get(key).getAsDouble();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static int wholeNumber(JsonObject group, String key, int fallback) {
        return (int) Math.round(number(group, key, fallback));
    }

    private static String plain(double value, int decimals) {
        return java.math.BigDecimal.valueOf(value)
            .setScale(decimals, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** Vehicle weapon and ammunition names are translation keys in the dragonrise / fcp data. */
    private static String weaponLabel(String key) {
        if (key == null || key.isBlank()) return "";
        String text = Component.translatable(key).getString();
        if (!text.equals(key)) return text;
        int colon = key.indexOf(':');
        return (colon >= 0 ? key.substring(colon + 1) : key).replace('_', ' ');
    }

    private static String statNumber(JsonObject group, String key, String unit) {
        if (group == null) return "—";
        JsonElement value = group.get(key);
        // TaCZ's resolved spread map can serialize its enum keys in uppercase.
        if (value == null) value = group.get(key.toUpperCase(Locale.ROOT));
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return "—";
        return value.getAsBigDecimal().stripTrailingZeros().toPlainString() + unit;
    }

    private static String fireModeText(com.google.gson.JsonElement element) {
        if (element == null || !element.isJsonArray() || element.getAsJsonArray().isEmpty()) return "—";
        var parts = new java.util.ArrayList<String>();
        for (var entry : element.getAsJsonArray()) {
            String raw = entry.getAsString();
            parts.add(switch (raw.toLowerCase(Locale.ROOT)) {
                case "auto" -> "全自动";
                case "semi" -> "半自动";
                case "burst" -> "三连发";
                default -> raw;
            });
        }
        return String.join(" / ", parts);
    }

    private static int addParameters(GuiElement panel, List<Parameter> rows, int w, int top, int columns) {
        int columnW = Math.max(1, (w - 3 * (columns - 1)) / columns);
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            LobbyUi.parameter(panel, i % columns * (columnW + 3), top + i / columns * 13,
                columnW, 12, row.label(), row.value(), i / columns % 2 == 0);
        }
        return top + (rows.size() + columns - 1) / columns * 13;
    }

    private static void gunParameters(GuiElement panel, JsonObject data, int w, int columns) {
        var groups = List.of("射击与弹道", "操控与散布", "近战与配件", "装填与弹匣");
        var rows = new java.util.LinkedHashMap<String, List<Parameter>>();
        groups.forEach(group -> rows.put(group, new java.util.ArrayList<>()));
        for (var entry : data.entrySet()) {
            String key = entry.getKey(), k = key.toLowerCase(Locale.ROOT);
            if (k.startsWith("_") || k.equals("recoil")) continue;
            String group = k.matches(".*(reload|magazine|ammo_amount|bolt|feed).*") ? groups.get(3)
                : k.matches(".*(melee|attachment|accessory).*") ? groups.get(2)
                : k.matches(".*(aim|sprint|weight|move|spread|accuracy|draw|put_away).*") ? groups.get(1)
                : groups.get(0);
            collect(rows.get(group), parameterName(key), entry.getValue());
        }
        int y = 0;
        for (var group : groups) {
            if (rows.get(group).isEmpty()) continue;
            LobbyUi.section(panel, 0, y, w, group);
            y = addParameters(panel, rows.get(group), w, y + 16, columns) + 6;
        }
    }

    private static void vehicleParameters(GuiElement panel, JsonObject data, int w, int columns) {
        var groups = List.of("车体与炮塔", "动力与机动", "烟幕、损毁与相机", "席位");
        var rows = new java.util.LinkedHashMap<String, List<Parameter>>();
        groups.forEach(group -> rows.put(group, new java.util.ArrayList<>()));
        for (var entry : data.entrySet()) {
            String key = entry.getKey(), k = key.toLowerCase(Locale.ROOT);
            if (k.startsWith("_") || List.of("obb", "terraincompat", "weapons", "collisionlevel", "damagemodifiers").contains(k))
                continue;
            String group = k.matches(".*(seat|passenger).*") ? groups.get(3)
                : k.matches(".*(engine|speed|track|wheel|weight|buoy|steering|brak).*") ? groups.get(1)
                : k.matches(".*(smoke|destroy|camera|flare|decoy).*") ? groups.get(2) : groups.get(0);
            collect(rows.get(group), parameterName(key), entry.getValue());
        }
        int y = 0;
        for (var group : groups) {
            if (rows.get(group).isEmpty()) continue;
            LobbyUi.section(panel, 0, y, w, group);
            y = addParameters(panel, rows.get(group), w, y + 17, columns) + 6;
        }
    }

    private int collisionViewportWidth() {
        return Math.max(50, (width - split - 27) * 3 / 5);
    }

    private record WeaponCell(String label, JsonObject data, JsonObject override) {
        String value(String field) {
            JsonElement v = override.has(field) ? override.get(field) : data.get(field);
            if (v == null) return "—";
            String value = v.isJsonPrimitive() ? v.getAsString() : v.toString();
            return value + (override.has(field) ? " *" : "");
        }
    }

    private void weaponMatrix(GuiElement root, JsonObject vehicle, int x, int y) {
        var weapons = vehicle.getAsJsonObject("Weapons");
        var seats = new java.util.LinkedHashMap<String, String>();
        if (vehicle.has("Seats") && vehicle.get("Seats").isJsonArray()) {
            var roster = vehicle.getAsJsonArray("Seats");
            for (int i = 0; i < roster.size(); i++) {
                if (!roster.get(i).isJsonObject()) continue;
                var slots = roster.get(i).getAsJsonObject().get("Weapons");
                if (slots == null || !slots.isJsonArray()) continue;
                for (var id : slots.getAsJsonArray()) if (id.isJsonPrimitive()) {
                    String slot = id.getAsString();
                    for (String key : weapons.keySet()) if (key.replace('_', ' ').equals(slot)) {
                        seats.putIfAbsent(key, "席位 " + (i + 1));
                    }
                }
            }
        }
        var orderedKeys = new java.util.LinkedHashSet<>(seats.keySet());
        orderedKeys.addAll(weapons.keySet());
        var columns = new java.util.ArrayList<WeaponCell>();
        var extraFields = new java.util.LinkedHashSet<String>();
        for (String key : orderedKeys) {
            if (!weapons.has(key) || !weapons.get(key).isJsonObject()) continue;
            var weapon = weapons.getAsJsonObject(key);
            String name = field(weapon, "Name");
            if (name.isBlank()) name = key.replace('_', ' ');
            if (seats.containsKey(key)) name = seats.get(key) + " · " + name;
            extraFields.addAll(weapon.keySet());
            var ammo = weapon.get("AmmoType");
            if (ammo != null && ammo.isJsonArray()) {
                boolean found = false;
                for (var value : ammo.getAsJsonArray()) {
                    if (value.isJsonPrimitive()) {
                        columns.add(new WeaponCell(name + " / " + value.getAsString(), weapon, new JsonObject()));
                        found = true;
                        continue;
                    }
                    if (!value.isJsonObject()) continue;
                    var item = value.getAsJsonObject();
                    var override = item.has("Override") && item.get("Override").isJsonObject()
                        ? item.getAsJsonObject("Override") : new JsonObject();
                    String label = field(override, "Name");
                    if (label.isBlank()) label = field(item, "Ammo");
                    extraFields.addAll(override.keySet());
                    columns.add(new WeaponCell(label.isBlank() ? name : name + " / " + label, weapon, override));
                    found = true;
                }
                if (found) continue;
            }
            columns.add(new WeaponCell(name, weapon, new JsonObject()));
        }
        int labelWidth = Math.min(75, Math.max(48, (width - x) / 5));
        int available = Math.max(1, width - x - labelWidth - 17);
        int visible = Math.max(1, Math.min(columns.size(), available / 56));
        int columnWidth = Math.max(1, available / visible);
        String[][] mainFields = {{"射击模式", "DefaultFireMode"}, {"射速 RPM", "RPM"},
            {"弹匣容量", "Magazine"}, {"空仓装填", "EmptyReloadTime"}, {"直接伤害", "Damage"},
            {"爆炸伤害", "ExplosionDamage"}, {"爆炸半径", "ExplosionRadius"}, {"弹速", "Velocity"},
            {"重力", "Gravity"}, {"散布", "Spread"}, {"护甲修正", "BypassesArmor"},
            {"穿甲耐久", "ApDurability"}, {"弹丸寿命", "ProjectileLife"}, {"默认缩放", "DefaultZoom"},
            {"射击延迟", "ShootDelayTime"}, {"后坐时间", "RecoilTime"}, {"后坐力度", "RecoilForce"},
            {"单发热量", "HeatPerShoot"}, {"自然冷却", "NaturalCooldown"}, {"音效半径", "SoundRadius"}};
        var fields = new java.util.ArrayList<String[]>();
        for (String[] mainField : mainFields) {
            if (extraFields.remove(mainField[1])) fields.add(mainField);
        }
        extraFields.removeAll(List.of("Name", "AmmoType"));
        for (String field : extraFields) fields.add(new String[]{parameterName(field), field});
        matrixColumns = Math.max(0, columns.size() - visible);
        matrixColumn = Math.min(matrixColumn, matrixColumns);
        matrixLeft = x;
        matrixTop = y;
        matrixWidth = width - x - 12;
        label(root, x, y, matrixColumns > 0 ? "弹种参数 · Shift + 滚轮横移" : "弹种参数 · * 覆盖值");
        int end = Math.min(columns.size(), matrixColumn + visible);
        for (int c = matrixColumn; c < end; c++) {
            int columnX = x + labelWidth + (c - matrixColumn) * columnWidth;
            label(root, columnX, y + 16, font.plainSubstrByWidth(columns.get(c).label(), columnWidth - 3));
        }
        int rowY = y + 30;
        int rowHeight = 14;
        String k = "matrix:" + equipmentSelection;
        var table = scroll(root, k, x, rowY, matrixWidth, height - rowY - 10);
        for (int i = 0; i < fields.size(); i++) {
            var row = fields.get(i);
            LobbyUi.parameter(table, 0, i * rowHeight, labelWidth, rowHeight - 1, row[0], "", true);
            for (int c = matrixColumn; c < end; c++) {
                int columnX = labelWidth + (c - matrixColumn) * columnWidth;
                var cell = columns.get(c);
                LobbyUi.parameter(table, columnX, i * rowHeight, columnWidth, rowHeight - 1,
                    "", cell.value(row[1]), i % 2 == 0);
            }
        }
        restore(k);
    }

    private record Parameter(String label, String value) {}

    private static String parameterName(String key) {
        return switch (key) {
            case "rpm", "RPM" -> "射速（发/分）";
            case "fire_mode", "DefaultFireMode" -> "射击模式";
            case "ammo_amount", "Magazine" -> "弹匣容量";
            case "draw_time" -> "举枪时间";
            case "aim_time" -> "瞄准时间";
            case "put_away_time" -> "收枪时间";
            case "bullet" -> "弹丸";
            case "damage", "Damage" -> "伤害";
            case "speed", "Velocity" -> "弹速";
            case "life", "ProjectileLife" -> "弹丸寿命";
            case "extra_damage" -> "附加伤害";
            case "damage_adjust" -> "衰减";
            case "distance" -> "距离";
            case "MaxHealth" -> "最大耐久";
            case "CollisionLevel" -> "碰撞等级";
            case "DamageModifiers" -> "伤害修正";
            default -> key;
        };
    }

    private static void collect(List<Parameter> rows, String key, JsonElement value) {
        if (value.isJsonObject()) {
            value.getAsJsonObject().entrySet().forEach(child -> collect(rows, key + " › " + parameterName(child.getKey()), child.getValue()));
        } else if (value.isJsonArray()) {
            var array = value.getAsJsonArray();
            if (array.asList().stream().allMatch(JsonElement::isJsonPrimitive)) {
                rows.add(new Parameter(key, String.join(" / ", array.asList().stream().map(JsonElement::getAsString).toList())));
            } else {
                for (int i = 0; i < array.size(); i++) collect(rows, key + " " + (i + 1), array.get(i));
            }
        } else if (value.isJsonPrimitive()) {
            rows.add(new Parameter(key, value.getAsString()));
        }
    }

    private void map(GuiElement root) {
        int left = 11, w = split - 17;
        LobbyUi.section(root, left, cardTop + 5, w, "地图详情");
        tab(root, left, cardTop + 23, w, "‹ 返回地图列表", false, () -> open("maps", ""));
        LobbyQueryPacket.MapDetail detail = value(LobbyQueryPacket.MapDetail.class);
        if (detail == null) return;
        LobbyUi.section(root, left, cardTop + 44, w, detail.name());
        var bounds = detail.bounds();
        String size = bounds == null ? "未提供地图尺寸" :
            "%.0f × %.0f 格".formatted(bounds.maxX() - bounds.minX(), bounds.maxZ() - bounds.minZ());
        label(root, left, cardTop + 61, size);
        LobbyUi.section(root, left, cardTop + 77, w, "进攻路线");
        int top = cardTop + 94, footer = top + Math.max(28, (height - top - 16) * 3 / 5);
        var view = scroll(root, "routes:" + selectedMap, left, top, w, footer - top);
        for (int i = 0; i < detail.routes().size(); i++) {
            int routeIndex = i;
            var route = detail.routes().get(i);
            String name = route.name().replaceFirst("(?i)^CapturePoints[_ -]?([A-Z0-9]+)$", "路线 $1");
            view.addChild(LobbyUi.row(0, i * 18, w - 5, 16, name, "", route.mode(), i == activeRoute,
                () -> { activeRoute = routeIndex; rebuildMenuRoot(); }));
        }
        restore("routes:" + selectedMap);
        LobbyUi.section(root, left, footer + 3, w, "双方主基地");
        var bases = scroll(root, "bases:" + selectedMap, left, footer + 20, w, height - footer - 28);
        for (int i = 0; i < detail.bases().size(); i++) {
            var entry = detail.bases().get(i);
            var point = entry.point();
            String side = entry.attack() ? "攻" : "守";
            String name = point.name() == null || point.name().isBlank() ? "主基地" : point.name();
            bases.addChild(LobbyUi.row(0, i * 18, w - 5, 16, side + " · " + name, "",
                gridLabel(bounds, point.x(), point.z()), false, null));
        }
        restore("bases:" + selectedMap);
        LobbyUi.section(root, split + 12, cardTop + 5, width - split - 24, detail.name() + " / " + detail.mode());
    }

    private static String gridLabel(org.espetro.mapconfig.LobbyMapCatalog.Bounds b, double x, double z) {
        if (b != null && x >= b.minX() && z >= b.minZ() && x < b.maxX() && z < b.maxZ()) {
            // Same 300 / 100 / 100÷3 world-space cells and origin as the EsPoints tactical grid.
            double dx = x - b.minX(), dz = z - b.minZ();
            long column = (long) Math.floor(dx / 300) + 1;
            var letters = new StringBuilder();
            for (long n = column; n > 0; n = (n - 1) / 26) letters.append((char) ('A' + (n - 1) % 26));
            long row = (long) Math.floor(dz / 300) + 1;
            int middle = 1 + (int) (Math.floor(dz / 100) % 3) * 3 + (int) (Math.floor(dx / 100) % 3);
            int inner = 1 + (int) (Math.floor(dz * 3 / 100) % 3) * 3 + (int) (Math.floor(dx * 3 / 100) % 3);
            return "(" + letters.reverse() + "," + row + "," + middle + "," + inner + ")";
        }
        return "%.0f, %.0f".formatted(x, z);
    }

    private void archive(GuiElement root) {
        int left = 11, w = split - 17, x = split + 12, right = width - 12;
        LobbyUi.section(root, left, cardTop + 5, w, "战局列表");
        inlineSearch("archive", left, cardTop + 23, w, "按地图或模式搜索", archiveFilter, v -> queueSearch("archive", v));
        var matches = !preview && pendingSearch == null && !loadingList ? rounds
            : rounds.stream().filter(round -> java.util.Arrays.stream(archiveFilter.strip().split("\\s+"))
                .allMatch(word -> matches(round.map() + " " + round.mode(), word))).toList();
        if (selectedRound == null || matches.stream().noneMatch(row -> row.id().equals(selectedRound.id())))
            selectedRound = matches.isEmpty() ? null : matches.get(0);
        int top = cardTop + 44;
        var view = scroll(root, "rounds", left, top, w, height - top - 9);
        for (int i = 0; i < matches.size(); i++) {
            var round = matches.get(i);
            view.addChild(LobbyUi.row(0, i * 31, w - 5, 29, round.map(),
                stamp(round) + " / " + round.mode(), "", round.equals(selectedRound), () -> {
                    selectedRound = round;
                    rebuildMenuRoot();
                }));
        }
        restore("rounds");
        LobbyUi.section(root, x, cardTop + 5, right - x, "战局概览");
        if (selectedRound == null) {
            if (loadingList || pendingSearch != null) label(root, x, cardTop + 28, "正在读取战局…");
            else if (payload != null) label(root, x, cardTop + 28, "没有符合条件的战局");
            return;
        }
        var round = selectedRound;
        int footer = height - 26;
        boolean canDelete = profile != null && profile.mayDelete();
        root.addChild(LobbyUi.row(x, footer, right - x - (canDelete ? 49 : 0), 17, "进入战局详情", "", "›", true, () -> {
            replayTick = 0;
            resetScroll("events:" + round.id());
            open("replay", round.id().toString());
        }));
        if (canDelete) button(root, right - 44, footer, 44, "删除", () ->
            minecraft.setScreen(new ConfirmScreen(confirmed -> {
                minecraft.setScreen(this);
                if (confirmed) query("delete", round.id().toString(), 0);
            }, Component.literal("删除战局档案"), Component.literal(round.map()))));
    }

    private static String stamp(LobbyArchive.Summary round) {
        return TIME.format(Instant.ofEpochMilli(round.started()).atZone(ZoneId.systemDefault()));
    }

    private static String outcome(LobbyArchive.Summary round) {
        return switch (round.winner()) {
            case "ATTACK" -> "进攻方获胜";
            case "DEFEND" -> "防守方获胜";
            default -> "平局";
        };
    }

    private void replay(GuiElement root) {
        int left = 11, w = split - 17;
        LobbyUi.section(root, left, cardTop + 5, w, "战局时间");
        tab(root, left, cardTop + 23, w, "‹ 返回战局列表", false, () -> {
            if (rounds.isEmpty()) open("archive", "");
            else {
                page = "archive";
                payload = JSON.toJson(rounds);
                decoded.clear();
                rebuildMenuRoot();
            }
        });
        LobbyQueryPacket.Replay data = value(LobbyQueryPacket.Replay.class);
        if (data == null) return;
        int top = cardTop + 43;
        String key = "events:" + data.summary().id();
        var view = scroll(root, key, left, top, w, height - top - 9);
        for (int i = 0; i < data.tickets().size(); i++) {
            var ticket = data.tickets().get(i);
            int tick = ticket.tick();
            view.addChild(LobbyUi.row(0, i * 21, w - 5, 19, clock(tick) + "   " + ticket.reason().label(),
                "", "", replayTick == tick, () -> selectTick(tick)));
        }
        restore(key);
    }

    private void selectTick(int tick) {
        replayTick = tick;
        query("replay", request.key(), tick);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (isFadingOut()) return true;
        y -= currentSlideOffset();
        if (button == 0 && modelHit(x, y)) {
            draggingModel = true;
            if (page.equals("vehicle")) vehiclePreview.beginDrag();
            return true;
        }
        if (button == 0 && mapHit(x, y)) {
            draggingMap = true;
            return true;
        }
        if ("replay".equals(page) && button == 0 && x > split + 12 && x < width - 14
            && y > height - 75 && y < height - 16) {
            LobbyQueryPacket.Replay data = value(LobbyQueryPacket.Replay.class);
            if (data != null) {
                draggingReplay = true;
                setReplayCursor(x, data);
                return true;
            }
        }
        return super.mouseClicked(x, y, button);
    }

    private void setReplayCursor(double x, LobbyQueryPacket.Replay data) {
        double ratio = Math.min(1, Math.max(0, (x - split - 12) / (width - split - 26)));
        replayTick = (int) (ratio * data.summary().duration());
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (isFadingOut()) return true;
        y -= currentSlideOffset();
        if (button == 0 && draggingModel) {
            draggingModel = false;
            vehiclePreview.endDrag();
            return true;
        }
        if (button == 0 && draggingMap) {
            draggingMap = false;
            return true;
        }
        if (button == 0 && draggingReplay) {
            draggingReplay = false;
            selectTick(replayTick);
            return true;
        }
        return super.mouseReleased(x, y, button);
    }

    @Override
    protected void renderBeforeMenu(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (preview && minecraft.level == null) CurrentMapBackgroundRenderer.render(gui, width, height, "越南");
        LobbyUi.shell(gui, width, heading(), !page.equals("profile"));
        if (page.equals("maps")) LobbyUi.panel(gui, 5, cardTop, width - 5, height - 5);
        else {
            LobbyUi.panel(gui, 5, cardTop, split, height - 5);
            LobbyUi.panel(gui, split + 4, cardTop, width - 5, height - 5);
        }
        if ("profile".equals(page)) drawProfile(gui);
        if ("replay".equals(page)) drawReplay(gui);
        if ("archive".equals(page) && selectedRound != null) drawArchive(gui, selectedRound);
        if ("map".equals(page)) drawMap(gui);
        if ("vehicle".equals(page)) drawVehicle(gui, mouseX, mouseY);
        if ("weapon".equals(page)) drawWeaponPanels(gui, mouseX, mouseY);
    }

    /**
     * Head avatar with both skin layers. Vanilla {@code PlayerFaceRenderer} blits the hat layer at
     * exactly the same size, so for skins whose outer layer is plain shading it is invisible; the
     * lobby nudges the outer layer out by one pixel so the two layers actually read as two.
     */
    private static void drawAvatar(GuiGraphics gui, ResourceLocation skin, int x, int y, int size) {
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        gui.blit(skin, x, y, size, size, 8.0F, 8.0F, 8, 8, 64, 64);
        int grow = size >= 16 ? 1 : 0;
        gui.blit(skin, x - grow, y - grow, size + grow * 2, size + grow * 2, 40.0F, 8.0F, 8, 8, 64, 64);
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
    }

    private void drawProfile(GuiGraphics gui) {
        int y = cardTop + 25;
        var player = minecraft.player;
        if (player == null && !preview) return;
        var skin = player == null ? net.minecraft.client.resources.DefaultPlayerSkin.getDefaultSkin()
            : player.getSkinTextureLocation();
        drawAvatar(gui, skin, 11, y, 25);
        LobbyUi.title(gui, player == null ? "ly01_lin" : player.getGameProfile().getName(), 43, y + 2, split - 48);
        if (profile == null) {
            gui.drawString(font, "读取统计…", 43, y + 15, UiTheme.TEXT_SECOND, false);
            return;
        }
        String duration = profile.playTicks() / 72000 + " 小时 " + profile.playTicks() / 1200 % 60 + " 分";
        gui.drawString(font, font.plainSubstrByWidth(duration, Math.max(0, split - 49)), 43, y + 15, UiTheme.TEXT_SECOND, false);
        var score = profile.score();
        String[] labels = {"战斗", "后勤", "救助", "占领"};
        long[] totals = {score.combat(), score.logistics(), score.rescue(), score.capture()};
        int tileW = Math.max(32, (split - 26) / 2), top = y + 33;
        for (int i = 0; i < labels.length; i++) {
            int x = 11 + i % 2 * (tileW + 4);
            int tileY = top + i / 2 * 29;
            LobbyUi.panel(gui, x, tileY, x + tileW, tileY + 25);
            gui.drawString(font, labels[i], x + 4, tileY + 3, UiTheme.TEXT_SECOND, false);
            gui.drawString(font, font.plainSubstrByWidth("%,d".formatted(totals[i]), tileW - 7),
                x + 4, tileY + 14, UiTheme.TEXT, false);
        }
        gui.hLine(11, split - 7, top + 61, UiTheme.HAIRLINE);
        LobbyUi.title(gui, "累计总分", 11, top + 69, split - 18);
        String total = "%,d".formatted(score.total());
        gui.drawString(font, total, Math.max(60, split - 7 - font.width(total)), top + 69, UiTheme.GOLD, false);
    }

    private void drawArchive(GuiGraphics gui, LobbyArchive.Summary round) {
        int x = split + 12, w = width - x - 12;
        int top = cardTop + 25, bottom = height - 59;
        if (bottom > top + 12) {
            LobbyUi.panel(gui, x, top, x + w, bottom);
            MapVoteScreen.drawLobbyCardPreview(gui, round.map(), x, top, w, bottom - top);
            gui.fill(x, bottom - 26, x + w, bottom, 0xB81C231E);
            LobbyUi.title(gui, round.map(), x + 5, bottom - 23, w - 10);
            String meta = round.mode() + "  ·  " + clock(round.duration()) + "  ·  " + outcome(round);
            gui.drawString(font, font.plainSubstrByWidth(meta, Math.max(0, w - 10)), x + 5, bottom - 12,
                UiTheme.LIGHT_INK, false);
        }
        int half = w / 2;
        roundFaction(gui, round.attack(), "攻方", round.attackTickets(), x, bottom + 4, half - 3);
        roundFaction(gui, round.defend(), "守方", round.defendTickets(), x + half, bottom + 4, half);
    }

    private void roundFaction(GuiGraphics gui, LobbyArchive.Faction side, String name, int tickets, int x, int y, int w) {
        if (side.flag() != null && !side.flag().isBlank())
            org.espetro.client.HcrTacticalMapBridge.drawFactionFlag(gui, side.flag(), x, y + 2, 22, 13);
        LobbyUi.title(gui, side.name(), x + 27, y + 1, w - 30);
        gui.drawString(font, name + "  " + tickets + " 票", x + 27, y + 12, UiTheme.TEXT_SECOND, false);
    }

    private void drawVehicle(GuiGraphics gui, int mouseX, int mouseY) {
        JsonObject data = value(JsonObject.class);
        if (data == null) return;
        var icon = ResourceLocation.tryParse(field(data, "_previewIcon"));
        if (icon != null && minecraft.getResourceManager().getResource(icon).isPresent()) {
            gui.pose().pushPose();
            try {
                gui.pose().translate(width - 61, cardTop + 3, 0);
                gui.pose().scale(-1f, 1f, 1f);
                gui.blit(icon, 0, 0, 43, 12, 0f, 0f, 1, 1, 1, 1);
            } finally {
                gui.pose().popPose();
            }
        }
        var v = modelArea;
        if (v.w > 0 && v.h > 0) {
            gui.fill(v.x, v.y, v.x + v.w, v.y + v.h, UiTheme.SUNKEN);
            boolean pick = modelHit(mouseX, mouseY);
            float shift = vehicleCompact && showVehicleStats ? compactModelShift(statsArea.w) : 0f;
            vehiclePreview.render(gui, font, request.key(), data, v.x, v.y, v.w, v.h,
                pick ? mouseX : -1, pick ? mouseY : -1, shift);
            finishModelDrawing(gui, v);
        }
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (isFadingOut()) return true;
        y -= currentSlideOffset();
        if (button == 0 && draggingMap) {
            mapPanX += dx;
            mapPanY += dy;
            return true;
        }
        if (draggingReplay && button == 0 && page.equals("replay")) {
            LobbyQueryPacket.Replay data = value(LobbyQueryPacket.Replay.class);
            if (data != null) setReplayCursor(x, data);
            return true;
        }
        if (button == 0 && draggingModel) {
            if (page.equals("vehicle")) vehiclePreview.rotate(dx, dy);
            else gunPreview.rotate(dx, dy);
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        if (isFadingOut()) return true;
        y -= currentSlideOffset();
        if (modelHit(x, y)) {
            if (page.equals("vehicle")) vehiclePreview.zoom(amount);
            else gunPreview.zoom(amount);
            return true;
        }
        if (variantWidth > 0 && variantMax > 0 && x >= variantLeft && x < variantLeft + variantWidth
            && y >= variantTop && y < variantTop + 16) {
            variantOffset = Math.max(0, Math.min(variantMax, variantOffset - (int) Math.signum(amount)));
            rebuildMenuRoot();
            return true;
        }
        if (matrixWidth > 0 && matrixColumns > 0 && hasShiftDown() && x >= matrixLeft && x < matrixLeft + matrixWidth
            && y >= matrixTop && y < height - 8) {
            matrixColumn = Math.max(0, Math.min(matrixColumns, matrixColumn - (int) Math.signum(amount)));
            rebuildMenuRoot();
            return true;
        }
        if (mapHit(x, y)) {
            double old = mapZoom;
            mapZoom = Math.max(1, Math.min(8, old * Math.pow(1.2, amount)));
            boolean replay = page.equals("replay");
            double centerX = (split + 12 + width - 14) * .5;
            double centerY = replay ? (cardTop + 6 + height - 81) * .5 : (cardTop + 23 + height - 12) * .5;
            mapPanX = x - centerX - (x - centerX - mapPanX) * mapZoom / old;
            mapPanY = y - centerY - (y - centerY - mapPanY) * mapZoom / old;
            if (mapZoom == 1) {
                mapPanX = 0;
                mapPanY = 0;
            }
            return true;
        }
        boolean handled = super.mouseScrolled(x, y, amount);
        String key = page.equals("archive") ? "rounds" : "";
        var view = scrollPanels.get(key);
        if (amount < 0 && !loadingList && pendingSearch == null && !listError && view != null
            && x >= view.getX() && x < view.getX() + view.getWidth()
            && y >= view.getY() && y < view.getY() + view.getHeight()
            && view.getMaxScroll() - view.getOffset() <= 28) {
            if (archiveNext > 0) {
                fetchList(page, archiveNext);
                rebuildMenuRoot();
                return true;
            }
        }
        return handled;
    }

    private boolean mapHit(double x, double y) {
        if (x < split + 12 || x >= width - 14) return false;
        return switch (page) {
            case "map" -> y >= cardTop + 23 && y < height - 12;
            case "replay" -> y >= cardTop + 6 && y < height - 81;
            default -> false;
        };
    }

    private boolean modelHit(double x, double y) {
        return modelArea.contains(x, y) && !statsArea.contains(x, y)
            && !statsToggle.contains(x, y) && !boxesToggle.contains(x, y) && !collisionToggle.contains(x, y);
    }

    /** In compact mode the data panel floats over the right edge of the viewport, so nudge the model left. */
    private static float compactModelShift(int panelWidth) {
        return panelWidth <= 0 ? 0f : -Math.min(96f, Math.max(24f, panelWidth * .42f));
    }

    /** Leave the rendered colour intact but let ordinary 2D controls paint above near model geometry. */
    private static void finishModelDrawing(GuiGraphics gui, PreviewRect v) {
        gui.flush();
        gui.enableScissor(v.x, v.y, v.x + v.w, v.y + v.h);
        try {
            com.mojang.blaze3d.systems.RenderSystem.depthMask(true);
            com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        } finally {
            gui.disableScissor();
        }
    }

    private static ResourceLocation weaponIcon(String key) {
        ResourceLocation id = ResourceLocation.tryParse(key);
        if (id == null || !net.minecraftforge.fml.ModList.get().isLoaded("tacz")) return null;
        try {
            var api = Class.forName("com.tacz.guns.api.TimelessAPI");
            var index = (java.util.Optional<?>) api.getMethod("getClientGunIndex", ResourceLocation.class).invoke(null, id);
            if (index.isEmpty()) return null;
            Object entry = index.get();
            Object display = entry.getClass().getMethod("getDefaultDisplay").invoke(entry);
            var hud = (ResourceLocation) display.getClass().getMethod("getHUDTexture").invoke(display);
            return hud != null ? hud : (ResourceLocation) display.getClass().getMethod("getSlotTexture").invoke(display);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    /** Height of the model + chart band on the weapon sheet. */
    private static final int WEAPON_BAND_H = 104;
    private static final java.util.Map<ResourceLocation, int[]> TEXTURE_SIZES = new java.util.HashMap<>();

    /** Natural pixel size of a GUI texture; cached so icons keep their aspect instead of being squashed. */
    private static int[] textureSize(ResourceLocation id) {
        return TEXTURE_SIZES.computeIfAbsent(id, key -> {
            var resource = net.minecraft.client.Minecraft.getInstance().getResourceManager().getResource(key);
            if (resource.isEmpty()) return new int[]{1, 1};
            try (var stream = resource.get().open()) {
                var image = com.mojang.blaze3d.platform.NativeImage.read(stream);
                int[] size = {image.getWidth(), image.getHeight()};
                image.close();
                return size;
            } catch (Exception e) {
                return new int[]{1, 1};
            }
        });
    }

    private static String gunDisplayName(ResourceLocation id, ItemStack stack, Component serverName) {
        // TaCZ's item name delegates to its resolved client gun index.
        if (!stack.isEmpty()) {
            String clientName = resolvedGunName(stack.getItem().getName(stack), id);
            if (!clientName.isEmpty()) return clientName;
        }
        String fromServer = resolvedGunName(serverName, id);
        if (!fromServer.isEmpty()) return fromServer;
        String conventionalKey = id.getNamespace() + ".gun." + id.getPath() + ".name";
        String localized = resolvedGunName(Component.translatable(conventionalKey), id);
        if (!localized.isEmpty()) return localized;
        return id.getPath().replace('_', ' ').replace('/', ' ').toUpperCase(Locale.ROOT);
    }

    private static String resolvedGunName(Component label, ResourceLocation id) {
        if (label == null) return "";
        if (label.getContents() instanceof TranslatableContents translated && translated.getKey().startsWith("item.tacz.")) {
            return "";
        }
        String name = label.getString();
        return name.isBlank() || name.equals(id.toString()) || name.contains(".gun.") ? "" : name;
    }

    private void drawWeaponPanels(GuiGraphics gui, int mouseX, int mouseY) {
        JsonObject data = value(JsonObject.class);
        var v = modelArea;
        if (data == null || v.w <= 0 || v.h <= 0) return;
        gui.fill(v.x, v.y, v.x + v.w, v.y + v.h, UiTheme.SUNKEN);
        float shift = weaponCompact && showWeaponStats ? compactModelShift(statsArea.w) : 0f;
        boolean rendered = gunPreview.render(gui, request.key(), currentGunStack(), v.x, v.y, v.w, v.h, shift);
        finishModelDrawing(gui, v);
        if (!rendered) drawGunFallback(gui, v);
        String hint = rendered ? "左键拖动旋转 · 滚轮缩放" : "3D 模型不可用";
        gui.drawString(font, font.plainSubstrByWidth(hint, Math.max(0, v.w - 12)), v.x + 6, v.y + v.h - 13,
            UiTheme.TEXT_SECOND, false);
        if (weaponCompact) return;
        int chartX = v.x + v.w + 6, chartW = width - 12 - chartX;
        int chartH = (WEAPON_BAND_H - 4) / 2;
        drawWeaponChart(gui, data, chartX, v.y, chartW, chartH, false, mouseX, mouseY);
        drawWeaponChart(gui, data, chartX, v.y + chartH + 4, chartW, chartH, true, mouseX, mouseY);
    }

    private void drawGunFallback(GuiGraphics gui, PreviewRect v) {
        if (gunIcon != null) {
            int[] size = textureSize(gunIcon);
            float fit = Math.min((v.w - 14f) / Math.max(1, size[0]), (v.h - 26f) / Math.max(1, size[1]));
            int dw = Math.max(1, Math.round(size[0] * fit)), dh = Math.max(1, Math.round(size[1] * fit));
            gui.blit(gunIcon, v.x + (v.w - dw) / 2, v.y + (v.h - dh) / 2, dw, dh,
                0f, 0f, size[0], size[1], size[0], size[1]);
        }
    }

    private static java.util.List<JsonObject> curvePoints(JsonObject recoil, String axis) {
        var out = new java.util.ArrayList<JsonObject>();
        if (recoil == null || !recoil.has(axis)) return out;
        for (var entry : recoil.getAsJsonArray(axis)) out.add(entry.getAsJsonObject());
        out.sort(java.util.Comparator.comparingDouble(point -> point.get("time").getAsDouble()));
        return out;
    }

    private static double curveValue(JsonObject point, int channel) {
        var values = point.getAsJsonArray("value");
        if (values == null || values.size() == 0) return 0;
        return values.get(Math.min(channel, values.size() - 1)).getAsDouble();
    }

    /**
     * Catmull-Rom sample over the keyframes: TaCZ recoil data is three or four sparse keys, and joining
     * them with straight segments reads as a staircase instead of a curve.
     */
    private static double sampleCurve(java.util.List<JsonObject> points, double time, int channel) {
        if (points.isEmpty()) return 0;
        int last = points.size() - 1;
        if (time <= points.get(0).get("time").getAsDouble()) return curveValue(points.get(0), channel);
        if (time >= points.get(last).get("time").getAsDouble()) return curveValue(points.get(last), channel);
        int index = 0;
        while (index < last && points.get(index + 1).get("time").getAsDouble() < time) index++;
        double from = points.get(index).get("time").getAsDouble();
        double to = points.get(index + 1).get("time").getAsDouble();
        double u = to <= from ? 0 : (time - from) / (to - from);
        double p0 = curveValue(points.get(Math.max(0, index - 1)), channel);
        double p1 = curveValue(points.get(index), channel);
        double p2 = curveValue(points.get(index + 1), channel);
        double p3 = curveValue(points.get(Math.min(last, index + 2)), channel);
        double u2 = u * u, u3 = u2 * u;
        return 0.5 * (2 * p1 + (-p0 + p2) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u2 + (-p0 + 3 * p1 - 3 * p2 + p3) * u3);
    }

    private static double sampleDamage(java.util.List<double[]> points, double range) {
        double best = points.get(points.size() - 1)[1];
        for (int i = 0; i < points.size(); i++) {
            double[] point = points.get(i);
            if (point[0] < 0) {
                if (i > 0) best = points.get(i - 1)[1];
                break;
            }
            if (range <= point[0]) {
                if (i == 0) return point[1];
                double[] previous = points.get(i - 1);
                double span = point[0] - previous[0];
                double u = span <= 0 ? 0 : (range - previous[0]) / span;
                return previous[1] + (point[1] - previous[1]) * u;
            }
            best = point[1];
        }
        return best;
    }

    private void drawWeaponChart(GuiGraphics gui, JsonObject data, int x, int y, int width, int height, boolean recoil,
                                 int mouseX, int mouseY) {
        gui.fill(x, y, x + width, y + height, UiTheme.GLASS_PANEL_SOFT);
        LobbyUi.title(gui, recoil ? "后坐力（秒）" : "伤害衰减（格）", x + 5, y + 4, width - 10);
        int left = x + 7, right = x + width - 7, top = y + 17, bottom = y + height - 5;
        if (right - left < 10 || bottom - top < 8) return;
        for (int i = 0; i <= 3; i++) gui.vLine(left + i * (right - left) / 3, top, bottom, UiTheme.HAIRLINE);
        for (int i = 0; i <= 2; i++) gui.hLine(left, right, top + i * (bottom - top) / 2, UiTheme.HAIRLINE);
        boolean hovered = mouseX >= left && mouseX <= right && mouseY >= top && mouseY <= bottom;
        String tooltip = "";
        try {
            if (recoil) {
                var rec = data.getAsJsonObject("recoil");
                var pitch = curvePoints(rec, "pitch");
                var yaw = curvePoints(rec, "yaw");
                double duration = 0.001, span = 0.001;
                for (var points : List.of(pitch, yaw)) {
                    for (var point : points) {
                        duration = Math.max(duration, point.get("time").getAsDouble());
                        for (var value : point.getAsJsonArray("value")) span = Math.max(span, Math.abs(value.getAsDouble()));
                    }
                }
                int mid = (top + bottom) / 2, half = Math.max(4, (bottom - top) / 2 - 2);
                for (var points : List.of(pitch, yaw)) {
                    if (points.isEmpty()) continue;
                    int tint = points == pitch ? UiTheme.SIGNAL_YELLOW : UiTheme.HUD_CYAN;
                    for (int channel = 0; channel < 2; channel++) {
                        int previousX = -1, previousY = 0;
                        for (int px = left; px <= right; px++) {
                            double time = (px - left) / (double) (right - left) * duration;
                            int py = mid - (int) Math.round(sampleCurve(points, time, channel) / span * half);
                            py = Math.max(top, Math.min(bottom, py));
                            if (previousX >= 0) line(gui, previousX, previousY, px, py, tint);
                            previousX = px;
                            previousY = py;
                        }
                    }
                    if (hovered) {
                        double time = (mouseX - left) / (double) (right - left) * duration;
                        tooltip += "%s %.2f s  ".formatted(points == pitch ? "俯仰" : "偏航", sampleCurve(points, time, 0));
                    }
                }
            } else {
                var values = data.getAsJsonObject("bullet").getAsJsonObject("extra_damage").getAsJsonArray("damage_adjust");
                var points = new java.util.ArrayList<double[]>();
                boolean openEnded = false;
                for (var entry : values) {
                    var point = entry.getAsJsonObject();
                    if (!point.has("damage") || !point.get("damage").isJsonPrimitive()) continue;
                    double damage = point.get("damage").getAsDouble();
                    var distance = point.get("distance");
                    boolean numeric = distance != null && distance.isJsonPrimitive()
                        && distance.getAsJsonPrimitive().isNumber();
                    // "infinite" arrives as a string in the data and as a huge sentinel once TaCZ parsed it;
                    // neither is a real range, so the point becomes the open tail of the curve.
                    if (numeric && distance.getAsDouble() > 0 && distance.getAsDouble() <= 5000) {
                        points.add(new double[]{distance.getAsDouble(), damage});
                    } else {
                        openEnded = true;
                        points.add(new double[]{-1, damage});
                    }
                }
                if (!points.isEmpty()) {
                    points.sort(java.util.Comparator.comparingDouble(point -> point[0] < 0 ? Double.MAX_VALUE : point[0]));
                    double lastFinite = 1, lowest = points.get(0)[1], highest = lowest;
                    for (double[] point : points) {
                        if (point[0] > 0) lastFinite = Math.max(lastFinite, point[0]);
                        lowest = Math.min(lowest, point[1]);
                        highest = Math.max(highest, point[1]);
                    }
                    // Run the axis half a step past the last finite range: the infinite step is a tail, not a range.
                    double axisMax = Math.max(1, lastFinite) * 1.5;
                    double margin = Math.max((highest - lowest) * 0.12, 0.5);
                    double floor = lowest - margin;
                    double span = (highest + margin) - floor;
                    int previousX = left, previousY = -1;
                    for (double[] point : points) {
                        int py = bottom - (int) Math.round((point[1] - floor) / span * (bottom - top));
                        py = Math.max(top, Math.min(bottom, py));
                        int px = point[0] < 0 ? right : left + (int) Math.round(point[0] / axisMax * (right - left));
                        px = Math.max(left, Math.min(right, px));
                        if (previousY >= 0) {
                            gui.vLine(previousX, Math.min(previousY, py), Math.max(previousY, py), UiTheme.SIGNAL_YELLOW);
                            gui.hLine(previousX, px, py, UiTheme.SIGNAL_YELLOW);
                        }
                        previousX = px;
                        previousY = py;
                    }
                    if (openEnded) gui.hLine(previousX, right, previousY, UiTheme.SIGNAL_YELLOW);
                    if (hovered) {
                        double range = (mouseX - left) / (double) Math.max(1, right - left) * axisMax;
                        tooltip = "%.0f 格  ·  伤害 %.1f".formatted(range, sampleDamage(points, range));
                    }
                }
            }
        } catch (RuntimeException e) {
            gui.drawString(font, "数据源未提供曲线", x + 5, y + 20, UiTheme.TEXT_THIRD, false);
        }
        if (!tooltip.isBlank()) {
            gui.vLine(mouseX, top, bottom, UiTheme.HAIRLINE);
            String visible = font.plainSubstrByWidth(tooltip.strip(), width - 12);
            gui.fill(x + 3, y + height - 15, x + width - 3, y + height - 1, UiTheme.HUD_SURFACE);
            gui.drawString(font, visible, x + 6, y + height - 11, UiTheme.TEXT, false);
        }
    }

    private void drawMap(GuiGraphics gui) {
        LobbyQueryPacket.MapDetail detail = value(LobbyQueryPacket.MapDetail.class);
        if (detail == null || detail.bounds() == null) return;
        var bounds = detail.bounds();
        int left = split + 12, top = cardTop + 23;
        int viewportW = width - left - 12, viewportH = height - top - 12;
        if (viewportW <= 0 || viewportH <= 0) return;
        double aspect = (bounds.maxX() - bounds.minX()) / (bounds.maxZ() - bounds.minZ());
        if (!Double.isFinite(aspect) || aspect <= 0) return;
        int w = (int) (Math.min(viewportW, viewportH * aspect) * mapZoom);
        int h = (int) (Math.min(viewportH, viewportW / aspect) * mapZoom);
        int x = left + (viewportW - w) / 2 + (int) mapPanX, y = top + (viewportH - h) / 2 + (int) mapPanY;
        gui.enableScissor(left, top, left + viewportW, top + viewportH);
        try {
            if (!MapVoteScreen.drawLobbyTactical(gui, request.key(), x, y, w, h)) {
                MapVoteScreen.drawLobbyTacticalFallback(gui, detail.previewVersion(), detail.fallbackPreview(), x, y, w, h);
            }
            if (activeRoute < detail.routes().size()) {
                var route = detail.routes().get(activeRoute);
                int previousX = -1, previousY = -1;
                int tint = 0xFFACA4F4;
                for (var point : route.points()) {
                    int px = axis(point.x(), bounds.minX(), bounds.maxX(), x, w);
                    int py = axis(point.z(), bounds.minZ(), bounds.maxZ(), y, h);
                    if (previousX >= 0 && route.mode().equals("AAS")) line(gui, previousX, previousY, px, py, tint);
                    marker(gui, px, py, org.espetro.team.TeamDisplayNames.isSymmetricMode(route.mode())
                        ? point.stage() + " · " + point.name() : point.name(), tint,
                        left, left + viewportW, top);
                    previousX = px;
                    previousY = py;
                }
            }
            for (var base : detail.bases()) {
                var point = base.point();
                int px = axis(point.x(), bounds.minX(), bounds.maxX(), x, w);
                int py = axis(point.z(), bounds.minZ(), bounds.maxZ(), y, h);
                String label = point.name() == null || point.name().isBlank()
                    ? (base.attack() ? "进攻方主基地" : "防守方主基地") : point.name();
                marker(gui, px, py, label, base.attack() ? UiTheme.NEGATIVE : UiTheme.HUD_CYAN,
                    left, left + viewportW, top);
            }
        } finally {
            gui.disableScissor();
        }
    }

    private void marker(GuiGraphics gui, int x, int y, String label, int tint, int left, int right, int top) {
        gui.fill(x - 2, y - 2, x + 3, y + 3, tint);
        int labelW = font.width(label), labelY = y - 14;
        if (labelY < top) labelY = y + 5;
        int labelX = Math.max(left + 2, Math.min(right - labelW - 3, x - labelW / 2));
        gui.fill(labelX - 2, labelY - 1, labelX + labelW + 2, labelY + 9, UiTheme.HUD_SURFACE);
        gui.drawString(font, label, labelX, labelY, UiTheme.WORLD_TEXT, false);
    }

    private static int axis(double position, double start, double end, int origin, int size) {
        return origin + (int) ((position - start) / (end - start) * size);
    }

    private static void line(GuiGraphics gui, int x0, int y0, int x1, int y1, int tint) {
        int length = Math.min(2048, Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0)));
        for (int i = 0; i <= length; i++) {
            double f = (double) i / Math.max(1, length);
            int x = (int) Math.round(x0 + f * (x1 - x0));
            int y = (int) Math.round(y0 + f * (y1 - y0));
            gui.fill(x, y, x + 1, y + 1, tint);
        }
    }

    private void drawReplay(GuiGraphics gui) {
        LobbyQueryPacket.Replay data = value(LobbyQueryPacket.Replay.class);
        if (data == null) return;
        int x = split + 12, right = width - 14, top = cardTop + 6, bottom = height - 81;
        gui.fill(x, top, right, bottom, UiTheme.GLASS_PANEL_SOFT);
        var bounds = data.bounds();
        double aspect = bounds == null ? (right - x) / (double) Math.max(1, bottom - top)
            : (bounds.maxX() - bounds.minX()) / Math.max(1, bounds.maxZ() - bounds.minZ());
        int mapW = Math.max(1, (int) (Math.min(right - x, (bottom - top) * Math.max(.01, aspect)) * mapZoom));
        int mapH = Math.max(1, (int) (mapW / Math.max(.01, aspect)));
        int mapX = (int) ((x + right - mapW) * .5 + mapPanX);
        int mapY = (int) ((top + bottom - mapH) * .5 + mapPanY);
        if (bottom > top) {
            gui.enableScissor(x, top, right, bottom);
            try {
                MapVoteScreen.drawLobbyTactical(gui, data.summary().map(), mapX, mapY, mapW, mapH);
                if (data.frame() != null && bounds != null) for (var position : data.frame().positions()) {
                    int px = axis(position.x(), bounds.minX(), bounds.maxX(), mapX, mapW);
                    int py = axis(position.z(), bounds.minZ(), bounds.maxZ(), mapY, mapH);
                    gui.fill(px - 1, py - 1, px + 2, py + 2, "ATTACK".equals(position.side()) ? UiTheme.NEGATIVE : UiTheme.HUD_CYAN);
                }
            } finally {
                gui.disableScissor();
            }
        }
        String snapshot = data.frame() == null ? "位置快照不可用" : "位置快照  " + clock(data.frame().tick());
        gui.fill(x + 3, top + 3, x + 105, top + 17, UiTheme.HUD_SURFACE);
        gui.drawString(font, snapshot, x + 7, top + 6, UiTheme.LIGHT_INK, false);
        int graphTop = height - 75, graphEnd = height - 16;
        gui.fill(x, graphTop, right, graphEnd, UiTheme.GLASS_PANEL_SOFT);
        LobbyUi.title(gui, "票数与时间轴", x + 5, graphTop + 3, right - x - 12);
        String stamp = clock(replayTick) + " / " + clock(data.summary().duration());
        gui.drawString(font, stamp, right - font.width(stamp) - 5, graphTop + 3, UiTheme.TEXT_SECOND, false);
        int attack = data.initialAttack(), defend = data.initialDefend();
        int high = Math.max(1, Math.max(attack, defend));
        for (var ticket : data.tickets()) high = Math.max(high, ticket.after());
        int duration = Math.max(1, data.summary().duration());
        int oldX = x;
        for (var ticket : data.tickets()) {
            int at = x + (int) ((long) (right - x - 1) * ticket.tick() / duration);
            drawStep(gui, oldX, at, graphEnd, high, attack, defend);
            int previous = ticket.attack() ? attack : defend;
            int beforeY = graphEnd - 2 - (int) (previous * 42L / high);
            int afterY = graphEnd - 2 - (int) (ticket.after() * 42L / high);
            gui.vLine(at, Math.min(beforeY, afterY), Math.max(beforeY, afterY),
                ticket.attack() ? UiTheme.NEGATIVE : UiTheme.HUD_CYAN);
            if (ticket.attack()) attack = ticket.after(); else defend = ticket.after();
            oldX = at;
        }
        drawStep(gui, oldX, right - 1, graphEnd, high, attack, defend);
        int selected = x + (int) ((long) (right - x - 1) * replayTick / duration);
        gui.vLine(selected, graphTop, graphEnd - 1, UiTheme.SIGNAL_YELLOW);
    }

    private static void drawStep(GuiGraphics gui, int from, int to, int bottom, int high, int attack, int defend) {
        gui.hLine(from, to, bottom - 2 - (int) (attack * 42L / high), UiTheme.NEGATIVE);
        gui.hLine(from, to, bottom - 2 - (int) (defend * 42L / high), UiTheme.HUD_CYAN);
    }

    private static String clock(int ticks) {
        return "%02d:%02d".formatted(ticks / 1200, ticks / 20 % 60);
    }

    private static String field(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static void button(GuiElement root, int x, int y, int w, String label, Runnable press) {
        root.addChild(EspetroAuiWidgets.button(x, y, w, 19, label, press));
    }

    private static void label(GuiElement root, int x, int y, String text) {
        if (text != null && !text.isBlank()) root.addChild(EspetroAuiWidgets.text(x, y, text, UiTheme.TEXT));
    }

    @Override
    public void onClose() {
        if (!isFadingOut()) openWithFade(preview ? previewParent : null, this);
    }
}
