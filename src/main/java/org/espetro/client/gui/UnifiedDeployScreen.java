package org.espetro.client.gui;

import org.espetro.client.aui.GuiElement;
import org.espetro.client.aui.GuiRect;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.espetro.client.HcrTacticalMapBridge;
import org.espetro.client.ClientEquipZones;
import org.espetro.network.NetworkManager;
import org.espetro.network.UnifiedDeployScreenPacket;
import org.espetro.network.GovernanceStatePacket;
import org.espetro.network.GovernanceActionPacket;
import org.espetro.team.CommanderSkillManager;
import org.espetro.team.Fireteam;
import org.espetro.team.GamePhase;
import org.lwjgl.glfw.GLFW;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 统一部署/复活主界面 — 基于 mutil GuiElement 树架构
 *
 * Squad-style layout: squads | roles and spawn points | tactical map.
 */
public class UnifiedDeployScreen extends EspetroMenuScreen {

    private static final int BTN_H = 12;
    /** J 菜单内指挥官技能列（替代旧轮盘入口）。 */
    private static final int SKILL_COL_W = 42;   // 2.5 倍后回到 42
    private static final int SKILL_BTN_H = 50;   // 2.5 倍后回到 50
    private static final int SKILL_BTN_GAP = 4;
    private final List<SkillButton> skillButtons = new ArrayList<>();
    private int lastSkillSignature = Integer.MIN_VALUE;
    private static final int CLASS_BTN_H = 22;
    private static final int CLASS_ICON_SIZE = 17;
    private static final int TITLE_H = 27;
    private static final int MAP_FOOTER_H = BTN_H + 8;
    private static final int SECTION_TITLE_H = 10;
    private static final int INNER_PADDING = 3;
    private static final int SCROLLBAR_RESERVED_W = 6;
    private static final int SQUAD_ROW_H = 11;
    /** 班组标题（组名框）行高：比动作按钮略高，便于容纳右侧"加入"按钮与更清晰的文字。 */
    private static final int SQUAD_TITLE_ROW_H = SQUAD_ROW_H + 3;
    /** 未入队时标题行右端"加入"按钮宽度。 */
    private static final int SQUAD_JOIN_BTN_W = 32;
    private static final int SQUAD_MEMBER_ROW_H = 12;
    private static final int FIRETEAM_GUTTER = 11;
    private static final int FIRETEAM_DROP_TOP = 5;
    private static final int SQUAD_ACTION_ROW_H = 10;
    private static final int FIRETEAM_CONTEXT_W = 118;
    private static final int FIRETEAM_CONTEXT_ROW_H = 12;
    private static final int VARIANT_POPUP_W = 180;
    private static final int VARIANT_HEADER_H = 18;
    private static final int VARIANT_ROW_H = 28;
    private static final int VARIANT_MAX_VISIBLE = 6;
    private static final int SQUAD_ROW_GAP = 1;
    /** 需求 3-3：载具信息上拉菜单 —— 宽度、行高、超过多少行启用滚动列表。 */
    private static final int VEHICLE_POPUP_W = 168;
    private static final int VEHICLE_POPUP_ROW_H = BTN_H + 2;
    private static final int VEHICLE_POPUP_MAX_ROWS = 6;
    /** 需求 3-3：就绪载具行的淡金高亮底（对应上拉菜单的"选中项高亮"观感）。 */
    private static int vehicleRowReadyTintColor() { return UiTheme.CONTROL_SELECTED; }
    private static final float UI_TEXT_SCALE = 0.72f;
    private static final float TOOLTIP_TEXT_SCALE = 0.68f;
    private static final float SQUAD_TEXT_SCALE = 0.68f;
    /** 需求 3-2：「创建/退出小队」与「队伍类型」上拉按钮共用同一字号（取两者都放得下的值后夹在此区间）。 */
    private static final float SQUAD_ACTION_TEXT_SCALE_MIN = 0.6f;
    private static final float SQUAD_ACTION_TEXT_SCALE_MAX = 0.8f;
    private static final float SQUAD_MEMBER_TEXT_SCALE = 0.64f;
    /** 需求 7/9：「创建/退出」按钮宽度 = 动作区宽度的 1/5。 */
    private static final int SQUAD_CREATE_BTN_W_DIV = 5;
    /** 本轮需求 2：动作行所有按钮（创建/退出/队伍类型/解散/锁定）高度降为原先（2 倍行高）的一半。 */
    private static final int SQUAD_CREATE_BTN_H_MUL = 1;
    /** 创建小队按钮：正向语义色玻璃底（Tactical Glass 语义色）。 */
    private static int squadCreateBgColor() { return UiTheme.POSITIVE_SOFT; }
    private static int squadCreateBgHoverColor() { return UiTheme.withAlpha(UiTheme.POSITIVE, 0x30); }
    /** 退出小队按钮：与创建小队同位置同尺寸，警示色玻璃底。 */
    private static int squadLeaveBgColor() { return UiTheme.ATTACK_SOFT; }
    private static int squadLeaveBgHoverColor() { return UiTheme.withAlpha(UiTheme.ATTACK, 0x30); }
    /** 队伍类型上拉按钮：与其它菜单一致的中性玻璃底。 */
    private static int squadCategoryBgColor() { return UiTheme.CONTROL_NORMAL; }
    private static int squadCategoryBgHoverColor() { return UiTheme.CONTROL_HOVER; }
    /** 内联「小队名称」输入框：内凹深底 + 亮字。 */
    private static int squadInlineFieldBgColor() { return UiTheme.SUNKEN; }
    private static int squadInlineFieldBgActiveColor() { return UiTheme.SURFACE_2; }
    private static int squadInlineFieldTextColor() { return UiTheme.TEXT; }
    private static int squadInlineFieldDimColor() { return UiTheme.TEXT_THIRD; }
    /** 动作行内元素间距。 */
    private static final int SQUAD_INLINE_GAP = 2;
    /** 退出/解散等二次确认弹窗的深色底（外框略淡 + 内底更实；其它面板保持半透明玻璃）。 */
    private static int squadConfirmOuterBgColor() { return UiTheme.alpha(UiTheme.BACKDROP_TOP, 0.86f); }
    private static int squadConfirmInnerBgColor() { return UiTheme.GLASS_PANEL; }

    // EspButton 颜色：统一圆角玻璃按钮；无自带底色的按钮使用半透明内凹底。
    /** 控件采用与菜单一致的半透明底色。 */
    private static int btnBgPlainBlackColor() { return UiTheme.CONTROL_NORMAL; }
    private static int btnBgHoverColor() { return UiTheme.CONTROL_HOVER; }   // 悬停玻璃底
    /** 禁用态：比常态更淡的玻璃底，禁用按钮依然可见。 */
    private static int btnBgDisabledColor() { return UiTheme.CONTROL_DISABLED; }
    private static int classBgUnavailableColor() { return UiTheme.ATTACK_SOFT; }
    private static int classBgSelectedColor() { return UiTheme.withAlpha(UiTheme.SIGNAL_YELLOW, 0xA0); }

    private int classButtonTint(UnifiedDeployScreenPacket.ClassInfo role) {
        if (Objects.equals(pendingClassId, role.classId)) return UiTheme.withAlpha(UiTheme.TEXTURE_WHITE, 0x58);
        return isSelectedClass(role) ? classBgSelectedColor() : 0;
    }
    private static int classBorderUnavailableColor() { return UiTheme.withAlpha(UiTheme.ATTACK, 0x8C); }
    private static int btnTextColor() { return UiTheme.TEXT; }
    /** 重新部署按钮：警示色系（需二次确认）。 */
    private static int redeployBgNormalColor() { return UiTheme.ATTACK_SOFT; }
    private static int redeployBgHoverColor() { return UiTheme.withAlpha(UiTheme.ATTACK, 0x30); }
    /** 面板底色：全部走玻璃令牌，不再出现裸 ARGB。 */
    private static int chromeBgColor() { return UiTheme.GLASS_PANEL; }
    private static int panelLeftBgColor() { return UiTheme.GLASS_PANEL; }
    private static int panelCenterBgColor() { return UiTheme.GLASS_PANEL; }
    private static int panelMapFooterBgColor() { return UiTheme.GLASS_PANEL; }
    private static int screenShadeColor() { return UiTheme.withAlpha(UiTheme.BACKDROP_BOTTOM, 0xFF); }
    private static int staticDividerColor() { return UiTheme.HAIRLINE_STRONG; }
    private static final Pattern COORDINATE_PATTERN =
        Pattern.compile("[-+]?\\d+(?:\\.\\d+)?");
    private static final ResourceLocation HAB_ICON =
        ResourceLocation.fromNamespaceAndPath("espoints", "textures/gui/map/hab.png");
    private static final ResourceLocation RALLY_ICON =
        ResourceLocation.fromNamespaceAndPath("espoints", "textures/gui/map/rally.png");
    private static final ResourceLocation BASE_ICON =
        ResourceLocation.fromNamespaceAndPath("espetro", "textures/gui/tactical/base.png");

    // 数据字段
    private final String factionId;
    private final String factionName;
    private final String factionDescription;
    private final String factionFlag;
    private final List<UnifiedDeployScreenPacket.ClassInfo> classes;
    private final Map<String, Integer> classCounts;
    private final Map<String, Map<String, Integer>> variantCounts = new HashMap<>();
    private final boolean hasDeployPoint;
    private final String deployPointPos;
    private final List<UnifiedDeployScreenPacket.BastionItem> bastions;
    private final boolean isCommander;
    private final List<UnifiedDeployScreenPacket.SquadInfo> squads;
    private final List<UnifiedDeployScreenPacket.SquadCategoryInfo> squadCategories;
    private int mySquadId;
    private int deployTimeRemaining;
    /** 上次从服务端同步倒计时时的 epoch ms / 秒数，用于本地每秒递减，避免依赖全量包刷新。 */
    private long deployTimerAnchorMs;
    private int deployTimerAnchorSeconds;
    private final String team;
    private boolean waitingForDeploySelection;
    private long outpostRedeployCooldownEndsAt;
    private long classSwitchCooldownEndsAt;
    /** 服务端明确下发的本人职业 ID，不再从可能延迟的小队成员列表反推。 */
    private String selectedClassId;
    private String selectedVariantId;
    private TacticalPanelDevPreview devPreview;

    UnifiedDeployScreen devPreview(TacticalPanelDevPreview preview) {
        devPreview = preview;
        MAP_SETTING_VALUES = LIVE_MAP_SETTING_VALUES.clone();
        setTutorialPreviewMode(true);
        return this;
    }

    private String pendingClassId;
    private String submittedClassId;
    private String submittedVariantId;
    private boolean inventoryExpanded;
    private int inventoryScroll;
    private int lastDisplayedClassSwitchCooldown = -1;
    private boolean lastClassSelectionLocationAllowed;
    private GovernanceStatePacket governanceState = ClientGovernanceState.get();
    private long governanceReceivedAtMs = ClientGovernanceState.getReceivedAtMs();
    /** candidate UUID string → vote button, for in-place label refresh */
    private final Map<String, EspButton> governanceVoteButtons = new HashMap<>();
    /** 数据事件只使相关区域失效；下一客户端 tick 合并后局部重建。 */
    private enum Section {
        SQUAD,
        CLASS,
        DEPLOY,
        MAP_CONTROLS,
    }
    private final EnumSet<Section> dirtySections = EnumSet.noneOf(Section.class);

    /** 班组成员右键上下文菜单（仅数据变更/点击时重建，非 tick 驱动）。 */
    private UUID fireteamContextTarget;
    private int fireteamContextX;
    private int fireteamContextY;
    private final List<FireteamContextEntry> fireteamContextEntries = new ArrayList<>();
    /** MUtil 弹出层；必须始终作为根节点最后一个子元素以拦截下层点击。 */
    private GuiElement fireteamContextRoot;

    // ===== 班组栏底部动作行（改版后单行：创建/退出 + 解散 / 锁定）=====
    /** 动作按钮专用容器：数据原地刷新时只重建这一小块。 */
    private GuiElement squadActionRoot;
    private int squadActionX;
    private int squadActionY;
    private int squadActionW;
    private EspButton squadDisbandButton;
    private EspButton squadLockButton;
    private EspButton squadCreateLeaveButton;

    // ===== 班组栏内联创建（未入队）：名称输入框 + 队伍类型上拉菜单（替代旧创建小窗）=====
    /** 内联「小队名称」输入框。 */
    private SquadInlineNameField squadInlineNameField;
    /** 输入框草稿：班组栏因数据刷新整块重建时保留已输入名称。 */
    private String squadInlineName = "";
    /** 输入框是否处于输入焦点（跨整块重建保留）。 */
    private boolean squadInlineNameTyping;
    /** 上次创建发包时间：防连点重复创建。 */
    private long squadCreateSentAtMs;
    /** 黄色「队伍类型」上拉按钮（未入队时显示在输入框右侧）。 */
    private EspButton squadCategoryDropButton;
    private int squadCategoryButtonX;
    private int squadCategoryButtonY;
    private int squadCategoryButtonW;
    private int squadCategoryButtonH;

    // ===== 载具信息上拉菜单（需求 3-3：取代原独立/常驻的载具信息窗口）=====
    /** 「载具信息」上拉按钮（对战阶段位于地图页脚）。 */
    private EspButton vehicleInfoDropButton;
    private int vehicleInfoButtonX;
    private int vehicleInfoButtonY;
    private int vehicleInfoButtonW;
    private int vehicleInfoButtonH;
    /** 载具信息上拉菜单层（全屏半透明遮罩 + 按钮上方的选项列表）。 */
    private GuiElement vehicleInfoRoot;
    /** 载具较多时启用的滚动列表（保留滚动位置）。 */
    private ScrollableList vehicleInfoScrollList;
    /** 面板包携带的载具快照（为空时菜单显示空态）。 */
    private List<UnifiedDeployScreenPacket.VehicleInfo> vehicleInfos = new ArrayList<>();
    /** 载具快照收到的时刻：包内冷却为秒，本地据此继续倒数。 */
    private long vehicleInfoReceivedAtMs;
    /** 菜单行按钮 ↔ 载具：每秒只刷文案，不重建结构、不丢滚动位置。 */
    private final List<EspButton> vehicleInfoRowButtons = new ArrayList<>();
    private final List<UnifiedDeployScreenPacket.VehicleInfo> vehicleInfoRowVehicles = new ArrayList<>();

    // ===== 班组弹层：队伍类型上拉菜单 / 通用确认框 =====
    /** 当前选中的队伍类型 id（上拉菜单选中项）。 */
    private String squadCreateCategoryId = "none";
    /** 队伍类型上拉菜单层（替代旧的创建小窗，最后添加以拦截下层点击）。 */
    private GuiElement squadCategoryRoot;
    /** 通用确认框（退出/解散/踢人复用）；默认高亮"取消"以防误触。 */
    private GuiElement squadConfirmRoot;
    private String squadConfirmTitle = "";
    private String squadConfirmBody = "";
    private Runnable squadConfirmAction;

    // ===== 按钮引用 =====
    private final List<EspButton> classButtons = new ArrayList<>();
    private final Map<EspButton, Integer> classButtonToClassIndex = new HashMap<>();
    private final List<EspButton> deployButtons = new ArrayList<>();
    private final Map<EspButton, String> deployButtonPositions = new HashMap<>();
    private final Map<EspButton, String> deployButtonCommands = new HashMap<>();
    private final Map<EspButton, String> deployButtonBaseLabels = new HashMap<>();
    /** Rally 行：按钮 → 个人就绪 epoch ms；非 Rally 为 0。 */
    private final Map<EspButton, Long> deployButtonNextWaveAt = new HashMap<>();
    /** 构建部署行时使用的名称片段（不含动态 [波次 Xs]）。 */
    private final Map<EspButton, String> deployButtonNameCores = new HashMap<>();
    /** Rally 行：冷却总秒数 m（用于 n/m 显示）。 */
    private final Map<EspButton, Integer> deployButtonWaveSeconds = new HashMap<>();
    /** HAB 行：激活就绪 epoch ms；0 表示无需等待激活。 */
    private final Map<EspButton, Long> deployButtonHabAvailableAt = new HashMap<>();
    /** HAB 行：激活总秒数（用于倒计时显示）。 */
    private final Map<EspButton, Integer> deployButtonHabActivationSeconds = new HashMap<>();
    private EspButton outpostRedeployButton;
    private EspButton confirmDeployButton;
    private PlainText classTitleText;
    private PlainText statusTimerText;
    /** 右上角倒计时正下方的兵力行（事件驱动 setText，不 rebuild）。 */
    private PlainText troopCountText;
    private PlainText phaseTitleText;
    private PlainText governanceTimerText;
    /** 指挥官空缺治理小窗是否已关闭（最小化为「载具信息」右侧的按钮）。 */
    private boolean governanceWindowMinimized;
    /** 指挥官空缺治理小窗宽度/标题区高度。 */
    private static final int VACANCY_WINDOW_W = 186;
    /** 弹劾投票小窗（"原指挥官 / 挑战者"两行按钮，略宽）。 */
    private static final int IMPEACH_WINDOW_W = 210;
    private static final int VACANCY_WINDOW_HEADER_H = 26;
    private String pendingDeployPosition;
    private String pendingDeployCommand;
    private final Set<Integer> expandedSquadIds = new HashSet<>();
    private int lastMouseX;
    private int lastMouseY;

    // ===== 职业装备人物预览 =====
    /** 预览渲染器实例（懒初始化虚拟玩家实体）。 */
    private final ClassPreviewRenderer previewRenderer = new ClassPreviewRenderer();
    /** 当前正在显示的人物预览（class index + variantId）；-1/null 表示无预览。 */
    private int activePreviewClassIndex = -1;
    private String activePreviewVariantId = null;
    /** 鼠标离开所有预览目标后的宽限截止时刻（epoch ms）；0 表示未在宽限中。 */
    /** 宽限过短时，鼠标在职业格间移动会频繁在战术地图/预览间切换，右侧整块闪烁。 */

    // ===== 滚轮列表 =====
    private ScrollableList classScrollList;
    private ScrollableList deployScrollList;
    private ScrollableList squadScrollList;
    private final List<FireteamBlock> fireteamBlocks = new ArrayList<>();
    private SquadDrag squadDrag;
    private ThemeViewState themeViewState;

    private record ThemeViewState(double squads, double classes, double deploys,
                                  boolean categoriesOpen, boolean vehiclesOpen, double vehicles,
                                  String confirmationTitle, String confirmationBody, Runnable confirmation) { }

    // ===== 可独立重建的区域容器 =====
    private GuiElement squadSectionRoot;
    private GuiElement classSectionRoot;
    private GuiElement deploySectionRoot;
    private GuiElement mapControlsRoot;

    // ===== 区域边界 =====
    private int leftX, leftY, leftW, leftH;
    private int centerX, centerY, centerW, centerH;
    private int squadAreaX, squadAreaY, squadAreaW, squadAreaH;
    private int classAreaX, classAreaY, classAreaW, classAreaH;
    private int deployAreaX, deployAreaY, deployAreaW, deployAreaH;
    private int mapX, mapY, mapW, mapH;

    public UnifiedDeployScreen(UnifiedDeployScreenPacket data) {
        super(Component.literal("战术面板"));
        this.factionId = data.getFactionId();
        this.factionName = data.getFactionName();
        this.factionDescription = data.getFactionDescription();
        this.factionFlag = data.getFactionFlag();
        this.classes = new ArrayList<>(data.getClasses());
        this.classCounts = new HashMap<>(data.getClassCounts());
        replaceVariantCounts(data.getVariantCounts());
        this.hasDeployPoint = data.hasDeployPoint();
        this.deployPointPos = data.getDeployPointPos();
        this.bastions = new ArrayList<>(data.getBastions() == null ? List.of() : data.getBastions());
        this.bastions.sort(Comparator
            .comparing((UnifiedDeployScreenPacket.BastionItem b) -> b.type == null ? "" : b.type)
            .thenComparing(b -> b.id == null ? "" : b.id.toString()));
        this.isCommander = data.isCommander();
        this.squads = new ArrayList<>(data.getSquads());
        this.squadCategories = new ArrayList<>(data.getSquadCategories());
        // 需求 3-3：载具信息改由面板内上拉菜单展示，数据取统一面板包里的载具快照。
        this.vehicleInfos = new ArrayList<>(
            data.getVehicles() == null ? List.of() : data.getVehicles());
        this.vehicleInfoReceivedAtMs = System.currentTimeMillis();
        this.mySquadId = data.getMySquadId();
        if (mySquadId >= 0) expandedSquadIds.add(mySquadId);
        this.team = data.getTeam();
        this.selectedClassId = normalizeSelectedClassId(data.getSelectedClassId());
        this.selectedVariantId = data.getSelectedVariantId();
        this.waitingForDeploySelection = data.isWaitingForDeploySelection();
        this.outpostRedeployCooldownEndsAt = System.currentTimeMillis()
            + data.getOutpostRedeployCooldownRemaining() * 1000L;
        this.classSwitchCooldownEndsAt = System.currentTimeMillis()
            + data.getClassSwitchCooldownRemaining() * 1000L;
        anchorDeployTimer(data.getDeployTimeRemaining());
    }

    private void anchorDeployTimer(int seconds) {
        this.deployTimeRemaining = seconds;
        this.deployTimerAnchorSeconds = seconds;
        this.deployTimerAnchorMs = System.currentTimeMillis();
    }

    /**
     * 需求 3-3：载具快照更新（面板已打开时由服务端推送）。列表变化时刷新按钮文案；
     * 菜单开着则就地重建选项列表。
     */
    public void updateVehicles(List<UnifiedDeployScreenPacket.VehicleInfo> nextVehicles) {
        List<UnifiedDeployScreenPacket.VehicleInfo> next = nextVehicles == null
            ? List.of() : new ArrayList<>(nextVehicles);
        if (vehicleInfosEqual(vehicleInfos, next)) {
            return;
        }
        boolean rowsChanged = !vehicleRowSignatureEqual(vehicleInfos, next);
        vehicleInfos = new ArrayList<>(next);
        vehicleInfoReceivedAtMs = System.currentTimeMillis();
        // bug 修复：数据变化也只就地刷新 —— 绝不 close→reopen（那会丢打开状态与滚动位置）。
        refreshVehicleInfoPopup();
        if (rowsChanged && hasVehicleInfoPopup()) {
            refreshVehicleInfoPopupLayout(true);
        }
    }

    /**
     * 行集合是否变化（类型/名称/上限/刷新周期）：
     * 只有它变了才需要重建行按钮；仅有 current 变化时原地改文案即可。
     */
    private static boolean vehicleRowSignatureEqual(List<UnifiedDeployScreenPacket.VehicleInfo> a,
                                                    List<UnifiedDeployScreenPacket.VehicleInfo> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            UnifiedDeployScreenPacket.VehicleInfo x = a.get(i);
            UnifiedDeployScreenPacket.VehicleInfo y = b.get(i);
            if (!Objects.equals(x.type, y.type)
                || !Objects.equals(x.displayName, y.displayName)
                || x.max != y.max
                || x.respawnMinutes != y.respawnMinutes) {
                return false;
            }
        }
        return true;
    }

    private static boolean vehicleInfosEqual(List<UnifiedDeployScreenPacket.VehicleInfo> a,
                                             List<UnifiedDeployScreenPacket.VehicleInfo> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            UnifiedDeployScreenPacket.VehicleInfo x = a.get(i);
            UnifiedDeployScreenPacket.VehicleInfo y = b.get(i);
            if (!Objects.equals(x.type, y.type)
                || !Objects.equals(x.displayName, y.displayName)
                || x.max != y.max
                || x.current != y.current
                || x.respawnMinutes != y.respawnMinutes) {
                return false;
            }
        }
        return true;
    }

    /**
     * 同步部署点列表。结构不变时只更新 Rally 个人冷却时间戳并改 label，避免 rebuild 高度闪烁。
     */
    public void updateBastions(List<UnifiedDeployScreenPacket.BastionItem> nextBastions) {
        List<UnifiedDeployScreenPacket.BastionItem> next = nextBastions == null
            ? new ArrayList<>() : new ArrayList<>(nextBastions);
        // 固定顺序，避免 Hash 遍历导致「结构变化」误 rebuild。
        next.sort(Comparator
            .comparing((UnifiedDeployScreenPacket.BastionItem b) -> b.type == null ? "" : b.type)
            .thenComparing(b -> b.id == null ? "" : b.id.toString()));
        boolean structureChanged = bastions.size() != next.size();
        if (!structureChanged) {
            for (int i = 0; i < bastions.size(); i++) {
                UnifiedDeployScreenPacket.BastionItem a = bastions.get(i);
                UnifiedDeployScreenPacket.BastionItem b = next.get(i);
                if (!Objects.equals(a.id, b.id)
                    || !Objects.equals(a.type, b.type)
                    || !Objects.equals(a.name, b.name)
                    || !Objects.equals(a.pos, b.pos)
                    || !Objects.equals(a.status, b.status)) {
                    structureChanged = true;
                    break;
                }
            }
        }
        bastions.clear();
        bastions.addAll(next);
        if (structureChanged) {
            invalidateSections(Section.DEPLOY, Section.SQUAD);
            return;
        }
        // 结构相同：只刷新 Rally/HAB 时间戳与 label。
        Map<java.util.UUID, Long> waveById = new HashMap<>();
        Map<java.util.UUID, Integer> totalById = new HashMap<>();
        Map<java.util.UUID, Long> habAtById = new HashMap<>();
        Map<java.util.UUID, Integer> habTotalById = new HashMap<>();
        for (UnifiedDeployScreenPacket.BastionItem item : bastions) {
            waveById.put(item.id, item.nextWaveAtEpochMs);
            totalById.put(item.id, item.waveSeconds);
            habAtById.put(item.id, item.habAvailableAtEpochMs);
            habTotalById.put(item.id, item.habActivationTotalSeconds);
        }
        for (EspButton button : deployButtons) {
            String command = deployButtonCommands.get(button);
            if (command == null || !command.startsWith("bastion select ")) {
                continue;
            }
            String idText = command.substring("bastion select ".length()).trim();
            try {
                java.util.UUID id = java.util.UUID.fromString(idText);
                Long wave = waveById.get(id);
                if (wave != null) {
                    if (wave > 0L) {
                        deployButtonNextWaveAt.put(button, wave);
                    } else {
                        deployButtonNextWaveAt.remove(button);
                    }
                }
                Integer total = totalById.get(id);
                if (total != null && total > 0) {
                    deployButtonWaveSeconds.put(button, total);
                }
                // 同步 HAB 激活时间戳
                Long habAt = habAtById.get(id);
                if (habAt != null && habAt > 0L) {
                    deployButtonHabAvailableAt.put(button, habAt);
                } else {
                    deployButtonHabAvailableAt.remove(button);
                }
                Integer habTotal = habTotalById.get(id);
                if (habTotal != null && habTotal > 0) {
                    deployButtonHabActivationSeconds.put(button, habTotal);
                } else {
                    deployButtonHabActivationSeconds.remove(button);
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        refreshRallyWaveLabels();
        refreshHabActivationLabels();
        refreshConfirmDeployButton();
    }

    public void updateClassCounts(Map<String, Integer> counts) {
        updateClassCounts(counts, null, null);
    }

    public void updateClassCounts(Map<String, Integer> counts,
                                  Map<String, Map<String, Integer>> updatedVariantCounts) {
        updateClassCounts(counts, updatedVariantCounts, null);
    }

    public void updateClassCounts(Map<String, Integer> counts,
                                  Map<String, Map<String, Integer>> updatedVariantCounts,
                                  Map<String, Integer> updatedSquadCounts) {
        boolean countsChanged = counts != null && !counts.equals(this.classCounts);
        boolean variantsChanged = updatedVariantCounts != null
            && !variantCountsEqual(this.variantCounts, updatedVariantCounts);
        boolean squadCountsChanged = false;
        if (updatedSquadCounts != null) {
            for (UnifiedDeployScreenPacket.ClassInfo cls : classes) {
                int next = Math.max(0, updatedSquadCounts.getOrDefault(cls.classId, 0));
                if (cls.squadCurrentCount != next) {
                    cls.squadCurrentCount = next;
                    squadCountsChanged = true;
                }
            }
        }
        if (!countsChanged && !variantsChanged && !squadCountsChanged) {
            return;
        }
        if (countsChanged) {
            this.classCounts.clear();
            this.classCounts.putAll(counts);
        }
        if (variantsChanged) {
            replaceVariantCounts(updatedVariantCounts);
        }
        refreshClassButtons();
    }

    private void replaceVariantCounts(Map<String, Map<String, Integer>> counts) {
        this.variantCounts.clear();
        if (counts == null) return;
        for (Map.Entry<String, Map<String, Integer>> entry : counts.entrySet()) {
            this.variantCounts.put(entry.getKey(), new HashMap<>(entry.getValue()));
        }
    }

    private static boolean variantCountsEqual(Map<String, Map<String, Integer>> a,
                                              Map<String, Map<String, Integer>> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (Map.Entry<String, Map<String, Integer>> e : a.entrySet()) {
            Map<String, Integer> other = b.get(e.getKey());
            if (other == null || !other.equals(e.getValue())) {
                return false;
            }
        }
        return true;
    }

    /**
     * 同步职业元数据与对玩家有效的人数（含 team_count / max_per_squad / 小队当前人数）。
     * 不 rebuild 整页，只刷新按钮 label/enabled；仅职业格子数量/id 变化时重建网格。
     */
    public void updateClasses(List<UnifiedDeployScreenPacket.ClassInfo> nextClasses,
                              Map<String, Integer> counts,
                              Map<String, Map<String, Integer>> updatedVariantCounts) {
        boolean countsChanged = counts != null && !counts.equals(this.classCounts);
        boolean variantsChanged = updatedVariantCounts != null
            && !variantCountsEqual(this.variantCounts, updatedVariantCounts);
        boolean classDataChanged = false;
        boolean classGridChanged = false;

        if (nextClasses != null) {
            classGridChanged = !classGridEquals(this.classes, nextClasses);
            classDataChanged = !classDisplayStateEquals(this.classes, nextClasses);
            // 即使按钮展示态相同，也采用最新描述与装备预览；替换数据本身不会动 GUI 树。
            this.classes.clear();
            this.classes.addAll(nextClasses);
        }
        if (countsChanged) {
            this.classCounts.clear();
            this.classCounts.putAll(counts);
        }
        if (variantsChanged) {
            replaceVariantCounts(updatedVariantCounts);
        }
        if (!classGridChanged && !classDataChanged && !countsChanged && !variantsChanged) {
            return;
        }
        if (classGridChanged) {
            activePreviewClassIndex = -1;
            activePreviewVariantId = null;
            invalidateSections(Section.CLASS);
            return;
        }
        refreshClassButtons();
    }

    public void updateSelectedClass(String updatedSelectedClassId, String updatedVariantId) {
        String next = normalizeSelectedClassId(updatedSelectedClassId);
        boolean confirmed = submittedClassId != null && Objects.equals(submittedClassId, next)
            && Objects.equals(submittedVariantId, updatedVariantId);
        if (confirmed) {
            if (Objects.equals(pendingClassId, submittedClassId)) pendingClassId = null;
            submittedClassId = null;
            submittedVariantId = null;
        }
        if (!confirmed && Objects.equals(this.selectedClassId, next) && Objects.equals(selectedVariantId, updatedVariantId)) {
            return;
        }
        this.selectedClassId = next;
        this.selectedVariantId = updatedVariantId;
        computeRegions();
        rebuildDeploySection();
        refreshDeployButtonStates();
        refreshClassButtons();
    }

    private static String normalizeSelectedClassId(String classId) {
        return classId == null || classId.isBlank() ? null : classId;
    }

    /** 职业交互结构（职业及其变体的数量、ID 与顺序）。 */
    private static boolean classGridEquals(
            List<UnifiedDeployScreenPacket.ClassInfo> a,
            List<UnifiedDeployScreenPacket.ClassInfo> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            UnifiedDeployScreenPacket.ClassInfo x = a.get(i);
            UnifiedDeployScreenPacket.ClassInfo y = b.get(i);
            if (!Objects.equals(x.classId, y.classId)
                || x.variants.size() != y.variants.size()) {
                return false;
            }
            for (int v = 0; v < x.variants.size(); v++) {
                if (!Objects.equals(
                    x.variants.get(v).variantId, y.variants.get(v).variantId)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 影响按钮 label/enabled 的展示态是否一致（含小队当前人数、上限、图标名）。
     */
    private static boolean classDisplayStateEquals(
            List<UnifiedDeployScreenPacket.ClassInfo> a,
            List<UnifiedDeployScreenPacket.ClassInfo> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            UnifiedDeployScreenPacket.ClassInfo x = a.get(i);
            UnifiedDeployScreenPacket.ClassInfo y = b.get(i);
            if (x == y) continue;
            if (x == null || y == null) return false;
            if (x.maxPlayers != y.maxPlayers
                || x.strictCount != y.strictCount
                || x.teamCount != y.teamCount
                || x.maxPerSquad != y.maxPerSquad
                || x.squadCurrentCount != y.squadCurrentCount
                || !Objects.equals(x.classId, y.classId)
                || !Objects.equals(x.name, y.name)
                || !Objects.equals(x.icon, y.icon)
                || !Objects.equals(x.iconImage, y.iconImage)
                || x.variants.size() != y.variants.size()) {
                return false;
            }
            for (int v = 0; v < x.variants.size(); v++) {
                UnifiedDeployScreenPacket.VariantInfo vx = x.variants.get(v);
                UnifiedDeployScreenPacket.VariantInfo vy = y.variants.get(v);
                if (!Objects.equals(vx.variantId, vy.variantId)
                    || vx.maxPlayers != vy.maxPlayers
                    || vx.currentCount != vy.currentCount
                    || !Objects.equals(vx.name, vy.name)) {
                    return false;
                }
            }
        }
        return true;
    }

    public void updateTimeRemaining(int seconds) {
        boolean statusLayoutChanged = (deployTimeRemaining < 0) != (seconds < 0);
        anchorDeployTimer(seconds);
        refreshTitleTimer();
        if (statusLayoutChanged) {
            invalidateSections(Section.SQUAD);
        }
    }

    public void updateBattleTimer() {
        refreshTitleTimer();
    }

    public void updateDeploymentState(boolean waitingForSelection, int redeployCooldownRemaining) {
        boolean columnLayoutChanged = this.waitingForDeploySelection != waitingForSelection;
        this.waitingForDeploySelection = waitingForSelection;
        this.outpostRedeployCooldownEndsAt = System.currentTimeMillis()
            + Math.max(0, redeployCooldownRemaining) * 1000L;
        if (columnLayoutChanged && root != null) {
            // 职业/部署点栏在「等待部署 ⇄ 已部署」间切换显隐与几何：
            // 重建整树（populateGui 依据新 waiting 状态决定是否构建中栏），
            // 下一 tick 生效，旧按钮树随即被整体替换。
            rebuildMenuRoot();
        }
        refreshDeployButtonStates();
    }

    /** 同步服务端权威的个人换职冷却；只刷新职业标题和按钮，不重建 GUI。 */
    public void updateClassSwitchCooldown(int remainingSeconds) {
        this.classSwitchCooldownEndsAt = System.currentTimeMillis()
            + Math.max(0, remainingSeconds) * 1000L;
        refreshClassSwitchCooldown();
    }

    public boolean isWaitingForDeploySelection() {
        return waitingForDeploySelection;
    }

    public void updateSquads(List<UnifiedDeployScreenPacket.SquadInfo> updatedSquads, int updatedMySquadId) {
        List<UnifiedDeployScreenPacket.SquadInfo> nextSquads = updatedSquads == null
            ? List.of() : updatedSquads;
        // 完全一致：无需任何更新。
        if (this.mySquadId == updatedMySquadId && this.squads.equals(nextSquads)) {
            return;
        }
        this.squads.clear();
        this.squads.addAll(nextSquads);
        Set<Integer> availableSquadIds = new HashSet<>();
        for (UnifiedDeployScreenPacket.SquadInfo squad : this.squads) {
            availableSquadIds.add(squad.id);
        }
        expandedSquadIds.retainAll(availableSquadIds);
        this.mySquadId = updatedMySquadId;
        // 成员/火力组变更后关闭上下文菜单，避免指向过时 UUID。
        closeFireteamContextMenu();
        // 成员职业、人数或结构变化都只重建班组区域，其他区域保持原树不动。
        invalidateSections(Section.SQUAD);
        // 入队状态会影响职业按钮是否可用，但无需重建职业网格。
        refreshClassButtons();
    }

    public void updateGovernance(GovernanceStatePacket packet) {
        GovernanceStatePacket.TeamState previous = activeGovernance();
        if (packet != null) {
            ClientGovernanceState.update(packet);
        }
        governanceState = ClientGovernanceState.get();
        governanceReceivedAtMs = ClientGovernanceState.getReceivedAtMs();
        GovernanceStatePacket.TeamState current = activeGovernance();
        if (!sameGovernanceLayout(previous, current)) {
            invalidateSections(Section.MAP_CONTROLS);
        } else {
            refreshGovernanceLabels(current);
        }
    }

    private void refreshGovernanceLabels(GovernanceStatePacket.TeamState current) {
        if (current == null) {
            return;
        }
        if (governanceTimerText != null) {
            governanceTimerText.setText("\u00a7e剩余 "
                + ClientGovernanceState.secondsLeft(current) + "s");
        }
        for (Map.Entry<String, EspButton> e : governanceVoteButtons.entrySet()) {
            try {
                UUID candidate = UUID.fromString(e.getKey());
                e.getValue().setLabel(buildVoteButtonLabel(current, candidate,
                    votePrefixFor(current, candidate)));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private static String votePrefixFor(GovernanceStatePacket.TeamState state, UUID candidate) {
        if (state == null || candidate == null) {
            return "候选人";
        }
        if ("IMPEACHMENT_VOTE".equals(state.state)) {
            if (candidate.equals(state.commander)) {
                return "原指挥官";
            }
            if (candidate.equals(state.challenger)) {
                return "挑战者";
            }
        }
        return "志愿者";
    }

    private static String buildVoteButtonLabel(GovernanceStatePacket.TeamState state,
                                              UUID candidate, String prefix) {
        String name = MatchScoreboardScreen.nameFor(candidate);
        int votes = ClientGovernanceState.voteCount(state, candidate);
        boolean mine = ClientGovernanceState.isMyVote(state, candidate);
        String mark = mine ? "\u00a7a\u2713 " : "\u00a7f";
        return mark + prefix + "\u00a7f\uff1a\u00a7e" + name + "  \u00a7b[" + votes + "\u7968]";
    }

    private static boolean sameGovernanceLayout(GovernanceStatePacket.TeamState a,
                                                GovernanceStatePacket.TeamState b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return Objects.equals(a.state, b.state)
            && Objects.equals(a.commander, b.commander)
            && Objects.equals(a.challenger, b.challenger)
            && Objects.equals(a.volunteers, b.volunteers);
    }

    // ==================== 自定义按钮 ====================

    /** 职业分类图标：黄色渲染（用于每排左侧）。 */
    private static class CategoryIcon extends GuiElement {
        private final ResourceLocation texture;

        CategoryIcon(ResourceLocation texture, int x, int y, int size) {
            super(x, y, size, size);
            this.texture = texture;
        }

        @Override
        public void draw(GuiGraphics graphics, int x, int y, int w, int h, int mx, int my, float tick) {
            if (!isVisible() || texture == null) {
                return;
            }
            int size = getWidth();
            UiPaint.tint(graphics, UiTheme.SIGNAL_YELLOW);
            graphics.blit(texture, x + getX(), y + getY(), size, size, 0.0f, 0.0f, 128, 128, 128, 128);
            graphics.setColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    /** 一条细横线（用于职业排之间）：默认 1px，可指定更粗的线（需求 7）。 */
    private static class Divider extends GuiElement {
        private final int color;
        private final int thickness;

        Divider(int x, int y, int width, int color) {
            this(x, y, width, color, 1);
        }

        Divider(int x, int y, int width, int color, int thickness) {
            super(x, y, Math.max(1, width), Math.max(1, thickness));
            this.color = color;
            this.thickness = Math.max(1, thickness);
        }

        @Override
        public void draw(GuiGraphics graphics, int x, int y, int w, int h, int mx, int my, float tick) {
            if (!isVisible()) {
                return;
            }
            graphics.fill(x + getX(),
                y + getY() + (thickness > 1 ? (thickness - 1) / 2 : 0),
                x + getX() + getWidth(),
                y + getY() + (thickness > 1 ? (thickness + 1) / 2 : 1), color);
        }
    }

    private static class EspButton extends GuiElement {
        private final Runnable action;
        private String label;
        private boolean enabled = true;
        private boolean hovered = false;
        private int normalColor = btnBgPlainBlackColor();
        private int hoverColor = btnBgHoverColor();
        private int disabledColor = btnBgDisabledColor();
        private int disabledBorderColor = UiTheme.TEXT_DISABLED;
        private int disabledTextColor = UiTheme.TEXT_DISABLED;
        private int textColor = btnTextColor();
        private ResourceLocation icon;
        private int iconTextureWidth = 128;
        private int iconTextureHeight = 128;
        private int iconSize = 10;
        private String rightLabel = "";
        private float textScale = UI_TEXT_SCALE;
        private boolean centeredText = true;
        /** 非 0 表示已选中，画成该底色。 */
        private int selectedColor = 0;
        /** true 时保留常态底色，只把 selectedColor 淡淡叠在上面。 */
        private boolean selectedOverlay = false;
        /** 禁用态仍可点击以弹出原因说明（如选职拒绝）。 */
        private Runnable disabledAction;

        EspButton(int x, int y, int w, int h, String label, Runnable action) {
            super(x, y, w, h);
            this.label = label;
            this.action = action;
        }

        void setEnabled(boolean e) { enabled = e; }
        void setLabel(String l) {
            String next = l == null ? "" : l;
            if (java.util.Objects.equals(label, next)) {
                return;
            }
            label = next;
        }
        boolean isEnabled() { return enabled; }
        void setDisabledAction(Runnable r) { disabledAction = r; }
        void setIcon(ResourceLocation icon, int textureWidth, int textureHeight) {
            this.icon = icon;
            this.iconTextureWidth = textureWidth;
            this.iconTextureHeight = textureHeight;
        }
        void setIconSize(int size) { iconSize = Math.max(1, size); }
        void setRightLabel(String value) { rightLabel = value == null ? "" : value; }
        void setTextScale(float scale) { textScale = Math.max(0.5f, Math.min(1.0f, scale)); }
        void setCenteredText(boolean centered) { centeredText = centered; }

        /**
         * 需求 6：黑色半透明平底按钮 —— 原来"有边框、没底色"的按钮统一改用它。
         * 边框已全局不再绘制，这里只负责铺上统一的黑半透底。
         */
        /** 保留旧调用入口，统一采用无边框玻璃三态。 */
        void setTransparentIdle() {
            normalColor = UiTheme.CONTROL_NORMAL;
            hoverColor = UiTheme.CONTROL_HOVER;
        }

        void setPlainBlack() { normalColor = btnBgPlainBlackColor(); }

        void setSelected(boolean selected, int color) { setSelected(selected, color, false); }

        /** overlay=true：先铺常态底色，再把选中色叠上去（用于"很淡的白底"这种轻提示）。 */
        void setSelected(boolean selected, int color, boolean overlay) {
            selectedColor = selected ? color : 0;
            selectedOverlay = selected && overlay;
        }
        /** 禁用态样式；border 参数在需求 6（全局去边框）后不再绘制，保留以兼容现有调用点。 */
        void setDisabledStyle(int background, int border, int text) {
            disabledColor = background;
            disabledBorderColor = border;
            disabledTextColor = text;
        }

        private String squadBadge;
        private boolean ownSquadBadge;

        @Override
        public boolean onMouseClick(int mx, int my, int button) {
            if (button != 0 || !isVisible() || !hasFocus()) return false;
            if (!enabled) {
                if (disabledAction != null) {
                    disabledAction.run();
                    return true;
                }
                return false;
            }
            if (action != null) action.run();
            return true;
        }

        @Override
        public void draw(GuiGraphics graphics, int x, int y, int w, int h, int mx, int my, float tick) {
            if (!isVisible()) return;
            hovered = hasFocus();

            int bx = x + getX(), by = y + getY(), bw = getWidth(), bh = getHeight();

            // 选中 > 禁用 > 悬停 > 常态；平涂无描边（边框在悬停/选中等所有状态下都不画）
            boolean selected = selectedColor != 0;
            // 选中态永远按"可用"渲染：职业一旦被选中，即便当前人数已满或冷却中也不灰显。
            boolean displayEnabled = enabled || selected;
            int fill = selected && !selectedOverlay ? selectedColor
                : !displayEnabled ? disabledColor : hovered ? hoverColor : normalColor;
            if (selected && selectedColor == UiTheme.SIGNAL_YELLOW) {
                graphics.fill(bx, by, bx + bw, by + bh, UiTheme.SIGNAL_YELLOW);
            } else {
                UiPaint.glassPanel(graphics, bx, by, bw, bh, fill);
                if (selectedOverlay) UiPaint.glassPanel(graphics, bx, by, bw, bh, selectedColor);
            }

            int textCol = selected && selectedColor == UiTheme.SIGNAL_YELLOW
                ? UiTheme.TEXT_ON_SIGNAL : displayEnabled ? textColor : disabledTextColor;
            int contentLeft = bx + 3;
            if (icon != null) {
                int drawnIconSize = Math.min(iconSize, bh - 3);
                // Role textures contain a white glyph and a dark outline, not a monochrome mask.
                // Preserve the original full-brightness artwork for the selected role, even when full.
                UiPaint.tint(graphics, selected && selectedColor == UiTheme.SIGNAL_YELLOW
                    ? UiTheme.TEXTURE_WHITE : displayEnabled ? UiTheme.TEXT : UiTheme.TEXT_DISABLED);
                // 需求 3-4：禁用态不再铺底色，改为把图标压暗，仍能区分可用 / 不可用
                if (!displayEnabled) {
                    graphics.setColor(0.45f, 0.45f, 0.45f, 1.0f);
                }
                int iconX = label.isEmpty() && rightLabel.isEmpty() ? bx + (bw - drawnIconSize) / 2 : bx + 2;
                graphics.blit(icon, iconX, by + (bh - drawnIconSize) / 2,
                    drawnIconSize, drawnIconSize, 0.0f, 0.0f,
                    iconTextureWidth, iconTextureHeight, iconTextureWidth, iconTextureHeight);
                graphics.setColor(1.0f, 1.0f, 1.0f, 1.0f);
                contentLeft = bx + drawnIconSize + 4;
            }
            if (squadBadge != null) {
                TacticalHud.drawSquadBadge(graphics, bx + 3, by + (bh - 11) / 2, squadBadge, ownSquadBadge, 1);
                contentLeft += 14;
            }
            int rightLabelWidth = rightLabel.isEmpty() ? 0 : Math.round(
                Minecraft.getInstance().font.width(
                    EspetroAuiWidgets.stripFormatting(rightLabel)) * textScale);
            int rightLabelX = bx + bw - 3 - rightLabelWidth;
            int availableTextWidth = Math.max(8,
                rightLabelX - (rightLabel.isEmpty() ? 0 : 4) - contentLeft);
            int logicalTextWidth = Math.max(8, (int) (availableTextWidth / textScale));
            String drawnLabel = EspetroAuiWidgets.trimToWidth(label, logicalTextWidth);
            if (selected && selectedColor == UiTheme.SIGNAL_YELLOW) {
                drawnLabel = EspetroAuiWidgets.stripFormatting(drawnLabel);
            }
            int textWidth = Math.round(Minecraft.getInstance().font.width(
                EspetroAuiWidgets.stripFormatting(drawnLabel)) * textScale);
            int textX = centeredText
                ? contentLeft + Math.max(0, (availableTextWidth - textWidth) / 2)
                : contentLeft;
            int textHeight = Math.max(1, Math.round(Minecraft.getInstance().font.lineHeight * textScale));
            drawScaledString(graphics, drawnLabel, textX,
                by + Math.max(0, (bh - textHeight) / 2), textCol, textScale);
            if (!rightLabel.isEmpty()) {
                drawScaledString(graphics, selected && selectedColor == UiTheme.SIGNAL_YELLOW
                        ? EspetroAuiWidgets.stripFormatting(rightLabel) : rightLabel, rightLabelX,
                    by + Math.max(0, (bh - textHeight) / 2), textCol, textScale);
            }
        }
    }

    private class SquadMemberRow extends GuiElement {
        private final UnifiedDeployScreenPacket.SquadMemberInfo member;
        private final int squadId;
        private final int groupColor;
        private final boolean joinsPrevious;
        private final boolean joinsNext;
        private final ResourceLocation classIcon;

        SquadMemberRow(int x, int y, int width, UnifiedDeployScreenPacket.SquadMemberInfo member,
                       int squadId, int groupColor, boolean joinsPrevious, boolean joinsNext) {
            super(x, y, width, SQUAD_MEMBER_ROW_H);
            this.member = member;
            this.squadId = squadId;
            this.groupColor = groupColor;
            this.joinsPrevious = joinsPrevious;
            this.joinsNext = joinsNext;
            this.classIcon = classes.stream().filter(info -> member.className.equals(info.name))
                .findFirst().map(info -> RoleIconResources.resolveForScoreboard(info.iconImage, info.icon, info.classId))
                .orElse(null);
        }

        @Override
        public boolean onMouseClick(int mx, int my, int button) {
            if (!isVisible() || !hasFocus()) return false;
            if (button == 1) {
                openFireteamContextMenu(member.uuid, squadId, lastMouseX, lastMouseY);
                return true;
            }
            if (button == 0 && canDragSquadMember(squadId, member)) {
                squadDrag = new SquadDrag(squadId, member.uuid, mx, my);
                return true;
            }
            return false;
        }

        @Override
        public void draw(GuiGraphics graphics, int x, int y, int w, int h, int mx, int my, float tick) {
            int bx = x + getX();
            int by = y + getY();
            if (hasFocus()) graphics.fill(bx, by, bx + getWidth(), by + getHeight(), UiTheme.CONTROL_HOVER);
            int status = HcrTacticalMapBridge.rosterStatus(member.uuid);
            if (status == 2) graphics.fill(bx + 3, by, bx + getWidth(), by + getHeight(), 0x79912D2D);
            TacticalHud.drawRosterStatus(graphics, status, bx + getWidth() - 10, by + (getHeight() - 8) / 2, 1);
            TacticalHud.drawFireteamBar(graphics, bx, by, getHeight(), groupColor, joinsPrevious, joinsNext, 1f);
            TacticalHud.drawHead(graphics, Minecraft.getInstance(), member.uuid, bx + 5, by + 2, 1f);
            if (classIcon != null) TacticalHud.drawRoleIcon(graphics, classIcon, bx + 16, by + 1, UiTheme.WORLD_TEXT);
            else TacticalHud.drawRole(graphics, member.uuid, member.className, bx + 16, by + 1, UiTheme.WORLD_TEXT);
            int textX = bx + 29;
            int limit = Math.max(0, (int) ((getWidth() - 42) / SQUAD_MEMBER_TEXT_SCALE));
            String label = member.playerName + " | " + (member.className.isBlank() ? "未选择职业" : member.className);
            String drawn = EspetroAuiWidgets.trimToWidth(label, limit);
            drawScaledString(graphics, drawn, textX, by + 3, btnTextColor(), SQUAD_MEMBER_TEXT_SCALE);
        }
    }

    private record FireteamBlock(int squadId, Fireteam team, int y, int height) {}
    private record SquadDrag(int squadId, UUID memberId, int startX, int startY) {
        boolean moved(double x, double y) {
            return Math.abs(x - startX) >= 3 || Math.abs(y - startY) >= 3;
        }
    }
    private record SquadDrop(FireteamBlock block, boolean appoint, String label, Runnable action) {}

    private UnifiedDeployScreenPacket.SquadInfo ownSquad() {
        for (var squad : squads) if (squad.id == mySquadId) return squad;
        return null;
    }

    private UnifiedDeployScreenPacket.SquadMemberInfo findLocalSquadMember() {
        var squad = ownSquad();
        var player = Minecraft.getInstance().player;
        if (squad == null || player == null) return null;
        for (var member : squad.members) if (member.uuid.equals(player.getUUID())) return member;
        return null;
    }

    private boolean canDragSquadMember(int squadId, UnifiedDeployScreenPacket.SquadMemberInfo member) {
        var self = findLocalSquadMember();
        return squadId == mySquadId && self != null && !self.uuid.equals(member.uuid)
            && (self.leader || self.fireteamLeader && self.fireteam == member.fireteam);
    }

    private SquadDrop squadDropAt(double x, double y) {
        var drag = squadDrag;
        var list = squadScrollList;
        var squad = ownSquad();
        var self = findLocalSquadMember();
        if (drag == null || list == null || squad == null || self == null || drag.squadId() != squad.id
            || !inside((int) x, (int) y, list.getX(), list.getY(), list.getWidth(), list.getHeight())) return null;
        var target = squad.members.stream().filter(member -> member.uuid.equals(drag.memberId())).findFirst().orElse(null);
        if (target == null || !canDragSquadMember(squad.id, target)) return null;
        int localY = (int) y - list.getY() + (int) list.getOffset();
        for (var block : fireteamBlocks) {
            if (block.squadId() != squad.id || localY < block.y() || localY >= block.y() + block.height()) continue;
            var team = block.team();
            boolean sameTeam = target.fireteam == team.toNetwork();
            if (localY >= block.y() + FIRETEAM_DROP_TOP) {
                if (self.leader && !sameTeam) return new SquadDrop(block, false, "调至" + team.label() + "组",
                    () -> NetworkManager.assignFireteam(target.uuid, team));
                return null;
            }
            if (self.leader && team == Fireteam.A) return new SquadDrop(block, true, "委任为小队长",
                () -> NetworkManager.transferSquadLeader(target.uuid));
            if (self.leader && !(sameTeam && target.fireteamLeader)) {
                return new SquadDrop(block, true, "委任为" + team.label() + "组长",
                    () -> NetworkManager.appointFireteamLeader(target.uuid, team));
            }
            if (!self.leader && self.fireteamLeader && self.fireteam == team.toNetwork() && sameTeam) {
                return new SquadDrop(block, true, "委任为" + team.label() + "组长",
                    () -> NetworkManager.transferFireteamLeader(target.uuid));
            }
            return null;
        }
        return null;
    }

    private void renderSquadDrag(GuiGraphics graphics, int mouseX, int mouseY) {
        if (squadDrag == null || !squadDrag.moved(mouseX, mouseY)) return;
        var drop = squadDropAt(mouseX, mouseY);
        if (drop != null) {
            var list = squadScrollList;
            var block = drop.block();
            int x = list.getX() + FIRETEAM_GUTTER;
            int x2 = list.getX() + list.getWidth();
            int top = list.getY() + block.y() - (int) list.getOffset();
            int color = TacticalHud.fireteamColor(block.team().toNetwork());
            graphics.enableScissor(list.getX(), list.getY(), x2, list.getY() + list.getHeight());
            if (drop.appoint()) graphics.fill(x, top + FIRETEAM_DROP_TOP - 2, x2, top + FIRETEAM_DROP_TOP, color);
            else graphics.fill(x, top + FIRETEAM_DROP_TOP, x2, top + block.height(), UiTheme.withAlpha(color, 48));
            graphics.disableScissor();
        }
        graphics.renderTooltip(font, Component.literal(drop == null ? "此处不可放置" : drop.label()), mouseX, mouseY);
    }

    private record FireteamContextEntry(String label, boolean enabled, Runnable action) {}

    private static void drawScaledString(GuiGraphics graphics, String text, int x, int y,
                                         int color, float scale) {
        UiPaint.textScaled(graphics, text, x, y, color, scale, false);
    }

    /**
     * 班组栏内联「小队名称」输入框（需求 7）：无边框 + 淡灰底色，点击聚焦后可输入。
     * 机制与该界面原有的名称输入框一致（AUI 树内自绘）：聚焦时 UnifiedDeployScreen.keyPressed
     * 优先把按键喂给它并吞掉其它快捷键；字符输入仍由 charTyped 完成。
     */
    private class SquadInlineNameField extends GuiElement {
        private static final int MAX_LENGTH = 18;
        private static final float FIELD_TEXT_SCALE = 0.72f;

        private final String hint;
        private String value = "";
        private boolean typing = false;

        SquadInlineNameField(int x, int y, int width, int height, String hint) {
            super(x, y, width, height);
            this.hint = hint == null ? "" : hint;
        }

        String getValue() {
            return value.trim();
        }

        /** 原始输入内容（不 trim），用于整块重建时无损恢复草稿。 */
        String getRawValue() {
            return value;
        }

        void setValue(String text) {
            value = text == null ? "" : text;
        }

        boolean isTyping() {
            return typing;
        }

        void setTyping(boolean active) {
            typing = active;
        }

        @Override
        public boolean onMouseClick(int mouseX, int mouseY, int button) {
            if (button != 0 || !isVisible()) {
                return false;
            }
            typing = hasFocus();
            return typing;
        }

        @Override
        public boolean onKeyPress(int keyCode, int scanCode, int modifiers) {
            if (!typing) {
                return false;
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                createSquadInline();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !value.isEmpty()) {
                int cut = value.offsetByCodePoints(value.length(), -1);
                value = value.substring(0, cut);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_DELETE) {
                value = "";
                return true;
            }
            return false;
        }

        @Override
        public boolean onCharType(char codePoint, int modifiers) {
            // 167 = '§'，与 SharedConstants.isAllowedChatCharacter 同规则
            if (!typing || value.length() >= MAX_LENGTH
                || codePoint < ' ' || codePoint == 127 || codePoint == 167) {
                return false;
            }
            value += codePoint;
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
            // 半透明内凹底（压在世界/毛玻璃上）+ 聚焦时强调色描边
            int radius = UiTheme.RADIUS_INNER;
            UiPaint.glassPanel(graphics, bx, by, getWidth(), getHeight(),
                typing ? UiTheme.CONTROL_HOVER : UiTheme.CONTROL_NORMAL);

            String drawn = value.isEmpty() ? hint : value;
            int color = value.isEmpty() ? squadInlineFieldDimColor() : squadInlineFieldTextColor();
            int logicalWidth = Math.max(8, (int) ((getWidth() - 8) / FIELD_TEXT_SCALE));
            String trimmed = Minecraft.getInstance().font.plainSubstrByWidth(drawn, logicalWidth);
            int textHeight = Math.max(1,
                Math.round(Minecraft.getInstance().font.lineHeight * FIELD_TEXT_SCALE));
            drawScaledString(graphics, trimmed, bx + 4,
                by + Math.max(1, (getHeight() - textHeight) / 2), color, FIELD_TEXT_SCALE);

            if (typing && (System.currentTimeMillis() / 500) % 2 == 0) {
                int textWidth = Math.round(
                    Minecraft.getInstance().font.width(trimmed) * FIELD_TEXT_SCALE);
                int cursorX = Math.min(bx + getWidth() - 3, bx + 4 + textWidth + 1);
                graphics.fill(cursorX, by + 3, cursorX + 1,
                    by + Math.max(4, getHeight() - 3), UiTheme.ACCENT);
            }
        }
    }

    // ==================== 自定义文本元素（绕过 GuiText，直接用 drawString) ====================

    /** 直接用 Minecraft Font 渲染的文本元素，亮度和按钮文字一致 */
    private static class PlainText extends GuiElement {
        private String text;
        private int color;

        private final float scale;

        PlainText(int x, int y, String text, int color) {
            this(x, y, text, color, UI_TEXT_SCALE);
        }

        PlainText(int x, int y, String text, int color, float scale) {
            super(x, y,
                Math.max(1, Math.round(Minecraft.getInstance().font.width(
                    EspetroAuiWidgets.stripFormatting(text)) * scale)),
                Math.max(1, Math.round(Minecraft.getInstance().font.lineHeight * scale)));
            this.text = text;
            this.color = color;
            this.scale = scale;
        }

        void setColor(int c) { color = c; }
        void setText(String value) {
            String next = value == null ? "" : value;
            if (java.util.Objects.equals(text, next)) {
                return;
            }
            text = next;
        }

        @Override
        public void draw(GuiGraphics graphics, int x, int y, int w, int h, int mx, int my, float tick) {
            if (!isVisible()) return;
            drawScaledString(graphics, text, x + getX(), y + getY(), color, scale);
        }
    }

    // ==================== 界面构建 ====================

    @Override
        protected void init() {
        // 部署面板一出现就关掉战术轮盘：否则轮盘会盖在面板上，
        // 把面板上的点击当成轮盘确认（部署阶段"只能放炮"的根因之一）。
        TacticalRadialController.closeWheelIfOpen();
        // J 菜单打开时立刻关掉 V 键小地图，避免两块地图同时占屏
        org.espetro.client.HcrTacticalMapBridge.hideMinimap();
        // 毛玻璃底图要按这次打开时的画面重新截：换地图/换局后不复用旧快照。
        FrostedBackdrop.invalidate();
        super.init();
    }

    @Override
    protected void buildMenuRoot(GuiElement root) {
        this.root = root;
        dirtySections.clear();
        populateGui();
        if (themeViewState != null) {
            ThemeViewState state = themeViewState;
            themeViewState = null;
            if (squadScrollList != null) squadScrollList.setOffset(state.squads());
            if (classScrollList != null) classScrollList.setOffset(state.classes());
            if (deployScrollList != null) deployScrollList.setOffset(state.deploys());
            if (state.categoriesOpen()) openSquadCategoryPopup();
            if (state.vehiclesOpen()) {
                openVehicleInfoPopup();
                if (vehicleInfoScrollList != null) vehicleInfoScrollList.setOffset(state.vehicles());
            }
            if (state.confirmation() != null) {
                openSquadConfirm(state.confirmationTitle(), state.confirmationBody(), state.confirmation());
            }
        }
        // 打开包已携带服务端最新人数，后续变更也由服务端主动推送，
        // 不再打开界面后立即发起第二次请求。
    }

    @Override
    protected void onThemeChanged() {
        super.onThemeChanged();
        themeViewState = new ThemeViewState(
            squadScrollList == null ? 0 : squadScrollList.getOffset(),
            classScrollList == null ? 0 : classScrollList.getOffset(),
            deployScrollList == null ? 0 : deployScrollList.getOffset(),
            hasSquadCategoryPopup(), hasVehicleInfoPopup(),
            vehicleInfoScrollList == null ? 0 : vehicleInfoScrollList.getOffset(),
            squadConfirmTitle, squadConfirmBody, hasSquadConfirm() ? squadConfirmAction : null);
        FrostedBackdrop.invalidate();
    }

    private void populateGui() {
        this.outpostRedeployButton = null;
        this.confirmDeployButton = null;
        this.classTitleText = null;
        this.statusTimerText = null;
        this.troopCountText = null;
        this.phaseTitleText = null;
        this.governanceTimerText = null;
        this.governanceVoteButtons.clear();
        this.vehicleInfoDropButton = null;
        this.vehicleInfoScrollList = null;
        // Seed from global cache so mid-impeachment open still shows vote UI.
        this.governanceState = ClientGovernanceState.get();
        this.governanceReceivedAtMs = ClientGovernanceState.getReceivedAtMs();
        computeRegions();

        buildTitleBar();

        // 所有非地图区域使用同一层不透明纯黑底；地图视口由桥接渲染器逐帧绘制。
        // 面板底色改由 renderBeforeMenu 动态绘制（部署后透明），这里不再放固定底色的 GuiRect
        boolean combatColumnVisible = waitingForDeploySelection;
        if (combatColumnVisible) {
            // 同上：中列底色由 renderBeforeMenu 动态绘制
        }
        squadSectionRoot = new GuiElement(0, 0, this.width, this.height);
        mapControlsRoot = new GuiElement(0, 0, this.width, this.height);

        root.addChild(squadSectionRoot);
        buildSquadSection(squadSectionRoot);
        if (combatColumnVisible) {
            // 等待部署：构建职业选择与部署点两节（区域宽度已在 computeRegions 中按 3/4 计算）。
            classSectionRoot = new GuiElement(0, 0, this.width, this.height);
            deploySectionRoot = new GuiElement(0, 0, this.width, this.height);
            root.addChild(classSectionRoot);
            buildClassSection(classSectionRoot);
            root.addChild(deploySectionRoot);
            buildDeploySection(deploySectionRoot);
        } else {
            // 已部署（战局中）：职业/部署点栏整体隐藏，树中不含这两节。
            // 数据仍由各 update* 方法缓存，死亡重选时整树重建即可恢复。
            classSectionRoot = null;
            deploySectionRoot = null;
        }
        root.addChild(mapControlsRoot);
        buildMapPanel(mapControlsRoot);
        fireteamContextRoot = new GuiElement(0, 0, this.width, this.height);
        fireteamContextRoot.setVisible(false);
        root.addChild(fireteamContextRoot);
        // 需求 3-3：载具信息上拉菜单层（与队伍类型上拉菜单同为最上层弹层）
        vehicleInfoRoot = new GuiElement(0, 0, this.width, this.height);
        vehicleInfoRoot.setVisible(false);
        root.addChild(vehicleInfoRoot);
        // 班组弹层：队伍类型上拉菜单 / 确认框（始终最后添加，保证在最上层拦截点击）
        squadCategoryRoot = new GuiElement(0, 0, this.width, this.height);
        squadCategoryRoot.setVisible(false);
        squadConfirmRoot = new GuiElement(0, 0, this.width, this.height);
        root.addChild(squadCategoryRoot);
        root.addChild(squadConfirmRoot);
        closeSquadCategoryPopup();
        closeVehicleInfoPopup();
        closeSquadConfirm();
    }

    private void invalidateSections(Section... sections) {
        if (root == null) {
            return;
        }
        dirtySections.addAll(Arrays.asList(sections));
    }

    /** 在 tick 边界合并同一批数据事件，避免渲染遍历期间替换 MUtil 子树。 */
    private void flushDirtySections() {
        if (dirtySections.isEmpty()) {
            return;
        }
        EnumSet<Section> pending = EnumSet.copyOf(dirtySections);
        dirtySections.clear();
        org.espetro.client.aui.AuiScreen.runWithDocument(null, () -> {
            if (pending.contains(Section.SQUAD)) {
                rebuildSquadSection();
            }
            if (pending.contains(Section.CLASS)) {
                rebuildClassSection();
            }
            if (pending.contains(Section.DEPLOY)) {
                rebuildDeploySection();
            }
            if (pending.contains(Section.MAP_CONTROLS)) {
                rebuildMapControls();
            }
        });
    }

    private void rebuildSquadSection() {
        if (squadSectionRoot == null) {
            return;
        }
        double scrollOffset = squadScrollList == null ? 0.0D : squadScrollList.getOffset();
        squadSectionRoot.clearChildren();
        buildSquadSection(squadSectionRoot);
        if (squadScrollList != null) {
            squadScrollList.setOffset(scrollOffset);
        }
    }

    private void rebuildClassSection() {
        if (classSectionRoot == null) {
            return;
        }
        double scrollOffset = classScrollList == null ? 0.0D : classScrollList.getOffset();
        classSectionRoot.clearChildren();
        buildClassSection(classSectionRoot);
        if (classScrollList != null) {
            classScrollList.setOffset(scrollOffset);
        }
    }

    private void rebuildDeploySection() {
        if (deploySectionRoot == null) {
            return;
        }
        double scrollOffset = deployScrollList == null ? 0.0D : deployScrollList.getOffset();
        deploySectionRoot.clearChildren();
        buildDeploySection(deploySectionRoot);
        if (deployScrollList != null) {
            deployScrollList.setOffset(scrollOffset);
        }
        if (pendingDeployCommand != null
            && findDeployButton(pendingDeployPosition, pendingDeployCommand) == null) {
            clearPendingDeploySelection();
        } else {
            refreshConfirmDeployButton();
        }
    }

    private void rebuildMapControls() {
        if (mapControlsRoot == null) {
            return;
        }
        governanceTimerText = null;
        governanceVoteButtons.clear();
        mapControlsRoot.clearChildren();
        buildMapPanel(mapControlsRoot);
    }

    /** 计算所有区域的坐标和尺寸 */
    private void computeRegions() {
        int gap = 3;
        int availableH = Math.max(1, this.height - TITLE_H - gap * 2);
        int minSide = Math.min(88, this.width / 4);
        int usableH = Math.max(1, Math.min(availableH, this.width - 2 * minSide - 4 * gap));
        leftW = Math.max(1, (this.width - usableH - 4 * gap) / 2);
        leftX = gap;
        leftY = this.height - gap - usableH;
        leftH = usableH;
        mapX = leftX + leftW + gap;
        mapY = leftY;
        mapW = waitingForDeploySelection ? usableH : this.width - mapX - gap;
        mapH = usableH;
        centerX = mapX + mapW + gap;
        centerY = leftY;
        centerW = waitingForDeploySelection ? leftW : 0;
        centerH = usableH;

        squadAreaX = leftX + INNER_PADDING;
        squadAreaY = leftY + INNER_PADDING;
        squadAreaW = leftW - INNER_PADDING * 2;
        squadAreaH = usableH - INNER_PADDING * 2;

        classAreaX = centerX + INNER_PADDING;
        classAreaY = centerY + INNER_PADDING;
        classAreaW = Math.max(1, centerW - 2 * INNER_PADDING);
        var rows = classRows();
        classAreaH = SECTION_TITLE_H + 3 + classGridHeight(rows, classGridIconSize(rows));

        deployAreaX = centerX + INNER_PADDING;
        int compactY = inventoryTitleY(detailsClass()) + 13 + inventorySlotSize();
        int compactHeight = centerY + centerH - INNER_PADDING - compactY;
        int extraRows = inventoryExpanded
            ? Math.max(0, Math.min(4, (compactHeight - BTN_H - 35) / inventorySlotSize())) : 0;
        deployAreaY = compactY + extraRows * inventorySlotSize();
        deployAreaW = centerW - 2 * INNER_PADDING;
        deployAreaH = centerY + centerH - INNER_PADDING - deployAreaY;
    }

    // ---------- 标题行 ----------
    private void buildTitleBar() {
        phaseTitleText = new PlainText(32, 6, factionName, UiTheme.TEXT);
        root.addChild(phaseTitleText);

        String teamName = EspetroAuiWidgets.teamName(team);
        String sub = "\u00a7f" + teamName;
        if (factionDescription != null && !factionDescription.isEmpty())
            sub += " \u00a7f· " + factionDescription;
        PlainText subtitle = new PlainText(32, 16,
            EspetroAuiWidgets.trimToWidth(sub, Math.max(80, this.width - 16)), btnTextColor());
        root.addChild(subtitle);

        float statScale = UI_TEXT_SCALE * .85f;
        int textHeight = Math.round(Minecraft.getInstance().font.lineHeight * statScale);
        int statOffset = (6 - textHeight + 1) / 2 + 1;
        statusTimerText = new PlainText(this.width / 2 + 3, 16 + statOffset, "", UiTheme.TEXT, statScale);
        root.addChild(statusTimerText);
        troopCountText = new PlainText(this.width / 2 + 3, 7 + statOffset, "", UiTheme.TEXT, statScale);
        root.addChild(troopCountText);
        refreshTitleTimer();
        updateTroopLabel(TroopCountOverlay.getDisplayLine());
    }

    /**
     * 兵力包 / 阵营变更驱动：只改右上角兵力文案，不 rebuild 整页。
     */
    public void updateTroopLabel(String line) {
        if (troopCountText == null) return;
        if (devPreview != null) {
            troopCountText.setText("265");
            return;
        }
        int tickets = "ATTACK".equals(team) ? TroopCountOverlay.getAttackTroops()
            : TroopCountOverlay.getDefendTroops();
        troopCountText.setText(line == null ? "-" : Integer.toString(tickets));
    }

    private int teamAccentColor() {
        return "ATTACK".equals(team) ? UiTheme.ATTACK : UiTheme.DEFEND;
    }

    // ---------- 班组（左列） ----------
    private void buildSquadSection(GuiElement sectionRoot) {
        fireteamBlocks.clear();
        int sx = squadAreaX;
        int sy = squadAreaY;
        int areaW = squadAreaW;
        int areaH = squadAreaH;

        sectionRoot.addChild(new PlainText(sx, sy, "班组", UiTheme.GOLD));
        // 底部动作行：改版后固定 1 行（需求 7/9）
        // 未入队：[创建小队(1/5 宽·1 倍行高·绿底)] [黄色队伍类型上拉] [名称输入框(等高)]
        // 已入队：[退出小队(同位置同尺寸)]，队长时右侧追加 [解散] [锁定/解锁]（黑半透底）
        int actionsH = squadActionHeight() + 2 + redeployRowHeight();
        int listY = sy + SECTION_TITLE_H + 1;
        int listH = areaH - SECTION_TITLE_H - actionsH - 5;

        squadScrollList = new ScrollableList(sx, listY, areaW, Math.max(SQUAD_ROW_H, listH))
            .setScrollStep(SQUAD_TITLE_ROW_H + SQUAD_ROW_GAP)
            .setAlwaysShowScrollbar(false);
        sectionRoot.addChild(squadScrollList);

        squadActionRoot = new GuiElement(0, 0, this.width, this.height);
        sectionRoot.addChild(squadActionRoot);
        squadActionX = sx;
        squadActionY = sy + areaH - actionsH;
        squadActionW = areaW;
        rebuildSquadActions();
        int redeployY = sy + areaH - redeployRowHeight();
        boolean outpostAvailable = deployTimeRemaining >= 0 && "DEFEND".equals(team)
            && bastions.stream().anyMatch(UnifiedDeployScreenPacket.BastionItem::isOutpost);
        int redeployWidth = outpostAvailable ? areaW / 2 : areaW;
        EspButton redeploy = new EspButton(sx, redeployY, redeployWidth, redeployRowHeight(), "重新部署",
            this::openRedeployConfirm);
        redeploy.normalColor = redeployBgNormalColor();
        redeploy.hoverColor = redeployBgHoverColor();
        redeploy.setTextScale(UI_TEXT_SCALE);
        redeploy.setEnabled(!waitingForDeploySelection);
        sectionRoot.addChild(redeploy);
        outpostRedeployButton = null;
        if (outpostAvailable) {
            outpostRedeployButton = new EspButton(sx + redeployWidth + 2, redeployY,
                areaW - redeployWidth - 2, redeployRowHeight(), buildRedeployLabel(), () -> {
                    var player = Minecraft.getInstance().player;
                    if (player != null) player.connection.sendCommand("outpost redeploy");
                });
            outpostRedeployButton.setPlainBlack();
            outpostRedeployButton.setTextScale(UI_TEXT_SCALE);
            outpostRedeployButton.setEnabled(!waitingForDeploySelection && getRedeployCooldownRemaining() == 0);
            sectionRoot.addChild(outpostRedeployButton);
        }

        int rowW = areaW;
        int rowY = 0;
        for (var squad : squads) {
            boolean mine = squad.id == mySquadId;
            boolean unavailable = squad.isLocked || squad.memberCount >= squad.maxMembers;
            boolean expanded = expandedSquadIds.contains(squad.id);
            // 未入队时，每个班组标题行右端提供"加入"按钮（锁定/满员灰显并提示原因）
            boolean showJoin = !inSquad();
            int titleW = showJoin ? Math.max(40, rowW - SQUAD_JOIN_BTN_W - 2) : rowW;
            String disclosure = expanded ? "\u00a7f\u25bc" : "\u00a7f\u25b6";
                String label = disclosure + " " + squad.name;
            EspButton button = new EspButton(0, rowY, titleW, SQUAD_TITLE_ROW_H,
                label, () -> toggleSquadExpanded(squad.id));
            button.squadBadge = Integer.toString(squad.displayId);
            button.ownSquadBadge = mine;
            button.setTextScale(SQUAD_TEXT_SCALE);
            button.setCenteredText(false);
            button.setRightLabel(squad.memberCount + "/" + squad.maxMembers);
            button.setPlainBlack();   // 需求 6：原"有边框、没底色" → 无边框 + 黑半透底
            // \u884c\u6700\u53f3\u4fa7\u663e\u793a\u5fd7\u613f/\u73ed\u7ec4\u7c7b\u522b\uff08\u521b\u5efa\u65f6\u9009\u62e9\u7684 category\uff09\u3002
            String category = squad.categoryDisplayName;
            if (category != null && !category.isBlank()
                && !"none".equalsIgnoreCase(squad.categoryId)
                && !"\u65e0".equals(category)) {
                button.setRightLabel("\u00a77" + category + "  " + squad.memberCount + "/" + squad.maxMembers);
            }
            if (mine) {
                button.normalColor = UiTheme.CONTROL_SELECTED;
                button.hoverColor = UiTheme.CONTROL_HOVER;
            }
            squadScrollList.addChild(button);
            if (showJoin) {
                // 后添加 → 优先响应点击，避免与标题按钮抢事件
                EspButton join = new EspButton(rowW - SQUAD_JOIN_BTN_W, rowY,
                    SQUAD_JOIN_BTN_W, SQUAD_TITLE_ROW_H, "\u00a7a加入",
                    () -> NetworkManager.joinSquad(squad.id));
                join.setTextScale(SQUAD_TEXT_SCALE);
                join.setPlainBlack();   // 需求 6：默认黑半透底（禁用态也保留一点底），可加入时下面覆盖为绿底
                join.setEnabled(!unavailable);
                if (unavailable) {
                    String reason = squad.isLocked
                        ? "该班组已锁定，无法加入。"
                        : "该班组人数已满。";
                    join.setDisabledAction(() -> EspetroTipNotifier.showDenial("无法加入班组", reason));
                } else {
                    join.normalColor = UiTheme.POSITIVE_SOFT;
                    join.hoverColor = UiTheme.withAlpha(UiTheme.POSITIVE, 0x24);
                }
                squadScrollList.addChild(join);
            }
            rowY += SQUAD_TITLE_ROW_H + SQUAD_ROW_GAP;

            if (!expanded) {
                continue;
            }

            if (squad.members.isEmpty()) {
                squadScrollList.addChild(new PlainText(3, rowY, "暂无成员资料", UiTheme.TEXT_THIRD));
                rowY += SQUAD_MEMBER_ROW_H;
                continue;
            }

            var self = mine ? findLocalSquadMember() : null;
            for (Fireteam ft : Fireteam.values()) {
                var members = squad.members.stream()
                    .filter(member -> (member.leader ? Fireteam.A : Fireteam.fromIndex(member.fireteam)) == ft)
                    .sorted(Comparator.comparingInt(member -> member.leader ? 0 : member.fireteamLeader ? 1 : 2))
                    .toList();
                if (members.isEmpty() && (self == null || !self.leader)) continue;

                int blockHeight = Math.max(1, members.size()) * SQUAD_MEMBER_ROW_H;
                int groupColor = TacticalHud.fireteamColor(ft.toNetwork());
                var block = new FireteamBlock(squad.id, ft, rowY, blockHeight);
                fireteamBlocks.add(block);
                squadScrollList.addChild(new GuiElement(0, rowY, FIRETEAM_GUTTER, blockHeight) {
                    @Override
                    public void draw(GuiGraphics g, int x, int y, int w, int h, int mx, int my, float tick) {
                        var font = Minecraft.getInstance().font;
                        g.drawString(font, ft.label(), x + (FIRETEAM_GUTTER - font.width(ft.label())) / 2,
                            y + getY() + (getHeight() - font.lineHeight) / 2,
                            groupColor, true);
                    }
                });
                int memberY = rowY;
                for (int index = 0; index < members.size(); index++) {
                    squadScrollList.addChild(new SquadMemberRow(FIRETEAM_GUTTER, memberY,
                        rowW - FIRETEAM_GUTTER, members.get(index), squad.id, groupColor,
                        index > 0, index + 1 < members.size()));
                    memberY += SQUAD_MEMBER_ROW_H;
                }
                rowY += blockHeight;
            }
        }
        if (squads.isEmpty()) {
            squadScrollList.addChild(new PlainText(2, 3, "\u00a77暂无班组", UiTheme.TEXT_THIRD));
        }
    }

    /** 底部动作行高度：等于动作按钮高度 = 1 倍行高（本轮需求 2：由 2 倍行高减半）。 */
    private int redeployRowHeight() { return BTN_H; }

    private int squadActionHeight() {
        return SQUAD_ROW_H * SQUAD_CREATE_BTN_H_MUL;
    }

    /** 「创建/退出」按钮宽度：动作区宽度的 1/5（需求 7/9）。 */
    private int squadCreateButtonWidth() {
        return Math.max(24, squadActionW / SQUAD_CREATE_BTN_W_DIV);
    }

    /**
     * 需求 3-2：「创建/退出小队」与「队伍类型」上拉按钮共用同一字号。
     *
     * <p>「创建小队」按 4 个汉字估宽（1.0 倍约 36px）；「▲ + 当前类型名」按
     * 箭头 9px + 空格 4px + 每字 9px 估宽。取两者都放得下的较小值，
     * 再夹到 {@link #SQUAD_ACTION_TEXT_SCALE_MIN}~{@link #SQUAD_ACTION_TEXT_SCALE_MAX}
     * 区间内，保证两个按钮字号一致且文案完整。</p>
     */
    private float squadActionTextScale(int createW, int dropdownW) {
        float createFit = Math.max(0.01f, (createW - 6) / 36.0f);
        String name = EspetroAuiWidgets.stripFormatting(currentSquadCategoryName());
        float labelSpan = 13.0f + Math.max(0, name.length()) * 9.0f;
        float dropFit = Math.max(0.01f, (dropdownW - 6) / labelSpan);
        float fit = Math.min(createFit, dropFit);
        float lower = Math.min(SQUAD_ACTION_TEXT_SCALE_MIN, fit);
        return Math.max(lower, Math.min(SQUAD_ACTION_TEXT_SCALE_MAX, fit));
    }

    /**
     * 重建底部动作行（单行，需求 7/9 + 本轮需求 1~4）。
     * 未入队：[创建小队(1/5 宽·1 倍行高·绿底)] [黄色队伍类型上拉按钮] [名称输入框(等高)]；
     * 已入队：[退出小队(与创建小队同位置同尺寸·红底)]；队长时右侧再排 [解散] [锁定]（黑半透底）。
     * 解散与锁定只对队长可见，对非队长/未入队完全隐藏。
     */
    private void rebuildSquadActions() {
        if (squadActionRoot == null) {
            return;
        }
        // 整块重建前保留输入框草稿与焦点，避免数据刷新丢掉玩家已输入的名称
        if (squadInlineNameField != null) {
            squadInlineName = squadInlineNameField.getRawValue();
            squadInlineNameTyping = squadInlineNameField.isTyping();
        }
        closeSquadCategoryPopup();
        squadActionRoot.clearChildren();
        squadInlineNameField = null;
        squadCategoryDropButton = null;
        squadDisbandButton = null;
        squadLockButton = null;
        squadCreateLeaveButton = null;

        boolean inSquadNow = inSquad();
        boolean leader = inSquadNow && isLocalPlayerLeader();
        boolean locked = isMySquadLocked();
        if (inSquadNow) {
            // 已入队：内联创建控件不显示，顺手清掉输入草稿与焦点
            squadInlineName = "";
            squadInlineNameTyping = false;
        }
        int rowH = squadActionHeight();
        int createW = squadCreateButtonWidth();
        int gap = SQUAD_INLINE_GAP;
        int y = squadActionY;
        // 需求 3-2：「创建/退出小队」与「队伍类型」上拉按钮统一字号：
        // 先按同一套宽度算出两个按钮都放得下的共享字号，再分别 setTextScale(同一个值)。
        int actionRightW = Math.max(0, squadActionW - createW - gap);
        int actionDropW = Math.max(18, Math.min(34, actionRightW / 2));
        float actionTextScale = squadActionTextScale(createW, actionDropW);

        // 「创建小队」/「退出小队」：永远在最左，共用同一位置与尺寸（1/5 宽 · 1 倍行高 · 无边框）
        squadCreateLeaveButton = new EspButton(squadActionX, y, createW, rowH,
            inSquadNow ? "\u00a7c退出小队" : "\u00a7a创建小队",
            inSquadNow ? this::openLeaveSquadConfirm : this::createSquadInline);
        squadCreateLeaveButton.setTextScale(actionTextScale);   // 需求 3-2：与队伍类型按钮同一个字号
        // 需求 6：原本就有底色（绿/红）→ 只去掉边框，底色保留
        squadCreateLeaveButton.normalColor = inSquadNow ? squadLeaveBgColor() : squadCreateBgColor();
        squadCreateLeaveButton.hoverColor = inSquadNow ? squadLeaveBgHoverColor() : squadCreateBgHoverColor();
        squadActionRoot.addChild(squadCreateLeaveButton);

        int rightX = squadActionX + createW + gap;
        int rightW = Math.max(0, squadActionW - createW - gap);

        if (!inSquadNow) {
            if (!squadCategoryIdValid()) {
                squadCreateCategoryId = defaultSquadCategoryId();
            }
            // 需求 1：动作行顺序改为 [创建小队] → [队伍类型下拉] → [队名输入框]
            // 需求 2/3：三者等高（rowH，本轮已降为原先的一半）
            int ddW = actionDropW;   // 需求 3-2：与上面统一字号使用同一个宽度
            int inputX = rightX + ddW + gap;
            int inputW = Math.max(20, rightW - ddW - gap);

            // 队伍类型按钮插在创建按钮与队名输入框之间；原本就有底色 → 只去掉边框
            squadCategoryButtonX = rightX;
            squadCategoryButtonY = y;
            squadCategoryButtonW = ddW;
            squadCategoryButtonH = rowH;
            squadCategoryDropButton = new EspButton(rightX, y, ddW, rowH,
                squadCategoryDropLabel(), this::toggleSquadCategoryPopup);
            squadCategoryDropButton.setTextScale(actionTextScale);   // 需求 3-2：与创建小队同一个字号
            squadCategoryDropButton.normalColor = squadCategoryBgColor();          // 黄色
            squadCategoryDropButton.hoverColor = squadCategoryBgHoverColor();
            squadActionRoot.addChild(squadCategoryDropButton);

            // 队名输入框：与按钮等高（需求 3），无边框 + 淡灰底
            squadInlineNameField = new SquadInlineNameField(
                inputX, y, inputW, rowH, "小队名称");
            squadInlineNameField.setValue(squadInlineName);
            squadInlineNameField.setTyping(squadInlineNameTyping);
            squadActionRoot.addChild(squadInlineNameField);
        } else if (leader) {
            // 解散 / 锁定（缩小 + 只显示「解散」「锁定」两词，需求 9）：排在「退出」右侧
            int disbandW = Math.max(28, (rightW - gap) / 2);
            squadDisbandButton = new EspButton(rightX, y, disbandW, rowH,
                "\u00a7c解散", this::openDisbandSquadConfirm);
            squadDisbandButton.setTextScale(SQUAD_TEXT_SCALE);
            squadDisbandButton.setPlainBlack();   // 需求 4/6：无边框 + 黑色半透明底
            squadActionRoot.addChild(squadDisbandButton);

            int lockX = rightX + disbandW + gap;
            int lockW = Math.max(24, squadActionX + squadActionW - lockX);
            squadLockButton = new EspButton(lockX, y, lockW, rowH,
                locked ? "\u00a7e解锁" : "\u00a7e锁定",
                () -> {
                    if (isMySquadLocked()) {
                        NetworkManager.unlockSquad();
                    } else {
                        NetworkManager.lockSquad();
                    }
                });
            squadLockButton.setTextScale(SQUAD_TEXT_SCALE);
            squadLockButton.setPlainBlack();   // 需求 4/6：无边框 + 黑色半透明底
            squadActionRoot.addChild(squadLockButton);
        }
    }

    /** 本地玩家是否是自己小队的队长（成员列表 leader 标记 + 本地 UUID）。 */
    private boolean isLocalPlayerLeader() {
        if (!inSquad()) {
            return false;
        }
        var player = Minecraft.getInstance().player;
        if (player == null) {
            return false;
        }
        UUID localId = player.getUUID();
        for (UnifiedDeployScreenPacket.SquadInfo squad : squads) {
            if (squad.id != mySquadId) {
                continue;
            }
            for (UnifiedDeployScreenPacket.SquadMemberInfo member : squad.members) {
                if (localId.equals(member.uuid)) {
                    return member.leader;
                }
            }
        }
        return false;
    }

    /** 本地玩家所在小队是否已锁定。 */
    private boolean isMySquadLocked() {
        if (!inSquad()) {
            return false;
        }
        for (UnifiedDeployScreenPacket.SquadInfo squad : squads) {
            if (squad.id == mySquadId) {
                return squad.isLocked;
            }
        }
        return false;
    }

    private void toggleSquadExpanded(int squadId) {
        if (!expandedSquadIds.add(squadId)) {
            expandedSquadIds.remove(squadId);
        }
        invalidateSections(Section.SQUAD);
    }

    /**
     * 内联创建小队（需求 7）：用输入框里的名称 + 上拉菜单选中的队伍类型发包，
     * 不再打开屏幕正中的「创建小队」小窗。发包逻辑与原来的创建小窗完全一致。
     */
    private void createSquadInline() {
        if (inSquad()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - squadCreateSentAtMs < 1200L) {
            return;   // 防连点重复创建
        }
        String name = squadInlineNameField == null
            ? squadInlineName
            : squadInlineNameField.getValue();
        squadInlineName = name == null ? "" : name;
        String categoryId = squadCreateCategoryId == null ? "none" : squadCreateCategoryId;
        squadCreateSentAtMs = now;
        squadInlineNameTyping = false;   // 发完包收起输入焦点（与旧小窗确定后关闭一致）
        if (squadInlineNameField != null) {
            squadInlineNameField.setTyping(false);
        }
        NetworkManager.sendSquadCreateWithCategory(squadInlineName, categoryId);
    }

    /** 队伍类型上拉菜单是否打开。 */
    private boolean hasSquadCategoryPopup() {
        return squadCategoryRoot != null && squadCategoryRoot.isVisible();
    }

    private void closeSquadCategoryPopup() {
        if (squadCategoryRoot != null) {
            squadCategoryRoot.clearChildren();
            squadCategoryRoot.setVisible(false);
        }
    }

    /** 黄色按钮：开/关队伍类型上拉菜单。 */
    private void toggleSquadCategoryPopup() {
        if (hasSquadCategoryPopup()) {
            closeSquadCategoryPopup();
            return;
        }
        openSquadCategoryPopup();
    }

    /** 打开队伍类型上拉菜单：贴在黄色按钮上方，选项取 squadCategoryOptions()。 */
    private void openSquadCategoryPopup() {
        if (squadCategoryRoot == null) {
            return;
        }
        closeSquadCategoryPopup();
        List<UnifiedDeployScreenPacket.SquadCategoryInfo> options = squadCategoryOptions();
        int rowH2 = BTN_H + 2;
        int w = Math.max(64, Math.min(150, squadActionW));
        int h = 4 + options.size() * rowH2;
        int px = Math.max(2, Math.min(this.width - w - 2,
            squadCategoryButtonX + squadCategoryButtonW - w));
        int py = Math.max(2, squadCategoryButtonY - h - 2);   // 上拉：贴在按钮上方
        squadCategoryRoot.clearChildren();
        squadCategoryRoot.setVisible(true);
        // 全屏遮罩：点菜单外 = 关闭（反序遍历，后添加的选项按钮优先响应）
        squadCategoryRoot.addChild(new GuiElement(0, 0, this.width, this.height) {
            @Override
            public boolean onMouseClick(int mx, int my, int button) {
                closeSquadCategoryPopup();
                return true;
            }
        });
        squadCategoryRoot.addChild(EspetroAuiWidgets.panel(px, py, w, h, UiTheme.GLASS_PANEL, UiTheme.HAIRLINE_STRONG));
        int y = py + 2;
        for (var option : options) {
            final String categoryId = option.id;
            EspButton btn = new EspButton(px + 2, y, w - 4, rowH2 - 1,
                categoryLabel(option), () -> selectSquadCreateCategory(categoryId));
            btn.setTextScale(UI_TEXT_SCALE);
            btn.setCenteredText(false);
            btn.setPlainBlack();   // 需求 6：原"有边框、没底色" → 无边框 + 黑半透底
            squadCategoryRoot.addChild(btn);
            y += rowH2;
        }
    }

    /** 切换队伍类型：更新 squadCreateCategoryId、刷新黄色按钮文案，保留输入框名称。 */
    private void selectSquadCreateCategory(String categoryId) {
        if (categoryId == null) {
            return;
        }
        squadCreateCategoryId = categoryId;
        refreshSquadCategoryDropButton();
        closeSquadCategoryPopup();
    }

    /** 黄色上拉按钮文案：当前选中的队伍类型（黑字 + 上三角）。 */
    private String squadCategoryDropLabel() {
        return "\u25b2 " + currentSquadCategoryName();
    }

    private String currentSquadCategoryName() {
        for (UnifiedDeployScreenPacket.SquadCategoryInfo option : squadCategoryOptions()) {
            if (option.id != null && option.id.equals(squadCreateCategoryId)) {
                return option.displayName == null ? "" : option.displayName;
            }
        }
        return "";
    }

    /** 当前选中的队伍类型是否仍在可选列表里。 */
    private boolean squadCategoryIdValid() {
        for (UnifiedDeployScreenPacket.SquadCategoryInfo option : squadCategoryOptions()) {
            if (option.id != null && option.id.equals(squadCreateCategoryId)) {
                return true;
            }
        }
        return false;
    }

    private void refreshSquadCategoryDropButton() {
        if (squadCategoryDropButton != null) {
            squadCategoryDropButton.setLabel(squadCategoryDropLabel());
        }
    }

    /** 队伍类型选项：地图 squadCategories（含"无"兜底）。 */
    private List<UnifiedDeployScreenPacket.SquadCategoryInfo> squadCategoryOptions() {
        if (squadCategories == null || squadCategories.isEmpty()) {
            return List.of(new UnifiedDeployScreenPacket.SquadCategoryInfo("none", "无"));
        }
        return squadCategories;
    }

    private String defaultSquadCategoryId() {
        List<UnifiedDeployScreenPacket.SquadCategoryInfo> options = squadCategoryOptions();
        return options.get(0).id;
    }

    private String categoryLabel(UnifiedDeployScreenPacket.SquadCategoryInfo option) {
        boolean selected = option.id.equals(squadCreateCategoryId);
        return (selected ? "\u00a7a\u25b6 " : "\u00a7f   ") + option.displayName;
    }

    // ===== 载具信息上拉菜单（需求 3-3：取代原独立载具信息窗口）=====

    /** 载具信息上拉菜单是否打开。 */
    private boolean hasVehicleInfoPopup() {
        return vehicleInfoRoot != null && vehicleInfoRoot.isVisible();
    }

    private void closeVehicleInfoPopup() {
        if (vehicleInfoRoot != null) {
            vehicleInfoRoot.clearChildren();
            vehicleInfoRoot.setVisible(false);
        }
        vehicleInfoScrollList = null;
        vehicleInfoRowButtons.clear();
        vehicleInfoRowVehicles.clear();
    }

    /** 页脚「载具」按钮：开/关载具信息上拉菜单。 */
    private void toggleVehicleInfoPopup() {
        if (hasVehicleInfoPopup()) {
            closeVehicleInfoPopup();
            return;
        }
        openVehicleInfoPopup();
    }

    /**
     * 打开载具信息上拉菜单：排版与「队伍类型」上拉菜单一致 ——
     * 一个按钮 + 按钮上方弹出选项列表 + 全屏半透明遮罩（点菜单外关闭）；
     * 选项超过 {@link #VEHICLE_POPUP_MAX_ROWS} 行时列表可滚动（带滚动条）。
     */
    private void openVehicleInfoPopup() {
        if (vehicleInfoRoot == null) {
            return;
        }
        closeSquadCategoryPopup();   // 两个上拉菜单互斥
        renderVehicleInfoPopup(false);
    }

    /**
     * bug 修复：弹层已打开时就地重建内容 —— 不改变“是否打开”的状态，
     * 滚动偏移按需保留，hover 由每帧 focus 计算自动恢复。
     * 用于地图控制区重建（技能冷却每秒触发）与载具行集合变化。
     */
    private void refreshVehicleInfoPopupLayout(boolean preserveScroll) {
        if (vehicleInfoRoot == null || !hasVehicleInfoPopup()) {
            return;
        }
        renderVehicleInfoPopup(preserveScroll);
    }

    /** 只重建弹层子节点与行按钮，不负责打开/关闭（可见性由调用方语义决定）。 */
    private void renderVehicleInfoPopup(boolean preserveScroll) {
        if (vehicleInfoRoot == null) {
            return;
        }
        double keepOffset = preserveScroll && vehicleInfoScrollList != null
            ? vehicleInfoScrollList.getOffset() : 0.0D;
        vehicleInfoRoot.clearChildren();
        vehicleInfoScrollList = null;
        vehicleInfoRowButtons.clear();
        vehicleInfoRowVehicles.clear();
        int rowH = VEHICLE_POPUP_ROW_H;
        int count = vehicleInfos.size();
        int visibleRows = Math.min(Math.max(1, count), VEHICLE_POPUP_MAX_ROWS);
        boolean scrollable = count > VEHICLE_POPUP_MAX_ROWS;
        int w = Math.max(96, Math.min(VEHICLE_POPUP_W, this.width - 8));
        int listH = visibleRows * rowH;
        int headerH = 18;
        int h = listH + headerH + 4;
        int px = Math.max(2, Math.min(this.width - w - 2,
            mapX + mapW - 3 - w));
        int py = vehicleInfoButtonY - h - 2;   // 上拉：贴在按钮上方
        if (py < 2) {
            // 上方放不下（按钮太靠上）时退化为下拉，保证菜单完整可见
            py = Math.min(this.height - h - 2, vehicleInfoButtonY + vehicleInfoButtonH + 2);
        }
        py = Math.max(2, py);

        vehicleInfoRoot.setVisible(true);
        // 全屏遮罩：点菜单外 = 关闭（后添加的列表优先响应点击）
        vehicleInfoRoot.addChild(new GuiElement(0, 0, this.width, this.height) {
            @Override
            public boolean onMouseClick(int mx, int my, int button) {
                closeVehicleInfoPopup();
                return true;
            }
        });
        vehicleInfoRoot.addChild(new GuiRect(px, py, w, h, MAP_INFO_SURFACE));
        vehicleInfoRoot.addChild(new PlainText(px + 8, py + 6, "载具信息", UiTheme.TEXT));

        vehicleInfoScrollList = new ScrollableList(px + 6, py + headerH, w - 12, listH)
            .setScrollStep(rowH)
            .setAlwaysShowScrollbar(scrollable);
        vehicleInfoRoot.addChild(vehicleInfoScrollList);

        if (vehicleInfos.isEmpty()) {
            EspButton empty = new EspButton(2, 0, w - 16, rowH - 1,
                "\u00a77当前编制暂无载具信息", null);
            empty.setTextScale(UI_TEXT_SCALE);
            empty.setCenteredText(false);
            empty.setTransparentIdle();
            empty.setEnabled(false);
            vehicleInfoScrollList.addChild(empty);
            return;
        }
        int rowW = w - 16 - (scrollable ? 6 : 0);   // 滚动时给滚动条留位
        int y = 0;
        for (UnifiedDeployScreenPacket.VehicleInfo vehicle : vehicleInfos) {
            EspButton row = new EspButton(2, y, rowW, rowH - 1,
                vehicleInfoRowLabel(vehicle), null);
            row.setTextScale(UI_TEXT_SCALE);
            row.setCenteredText(false);
            row.setTransparentIdle();
            vehicleInfoScrollList.addChild(row);
            vehicleInfoRowButtons.add(row);
            vehicleInfoRowVehicles.add(vehicle);
            y += rowH;
        }
        vehicleInfoRoot.setVisible(true);
        if (preserveScroll && vehicleInfoScrollList != null) {
            vehicleInfoScrollList.setOffset(keepOffset);   // bug 修复：重建后恢复滚动位置
        }
    }

    /**
     * 每秒刷新：按钮文案 + 菜单内冷却倒计时/就绪数/可用高亮。
     * bug 修复：这里只原地改 label 与 selected，绝不重建节点、绝不 close→reopen，
     * 因此弹层会一直保持打开，滚动位置与 hover 都不受影响。
     */
    private void refreshVehicleInfoPopup() {
        if (vehicleInfoDropButton != null) {
            vehicleInfoDropButton.setLabel(vehicleInfoDropLabel());
        }
        if (!hasVehicleInfoPopup()) {
            return;
        }
        for (int i = 0; i < vehicleInfoRowButtons.size(); i++) {
            UnifiedDeployScreenPacket.VehicleInfo vehicle = vehicleInfoRowVehicles.get(i);
            vehicleInfoRowButtons.get(i).setLabel(vehicleInfoRowLabel(vehicle));
        }
    }

    /** 按钮文案：无数据时「载具信息 ▲」，有数据时「载具 就绪数/总数 ▲」。 */
    private String vehicleInfoDropLabel() {
        if (vehicleInfos.isEmpty()) {
            return "\u00a7b载具信息 \u00a77\u25b2";
        }
        int ready = 0;
        for (UnifiedDeployScreenPacket.VehicleInfo vehicle : vehicleInfos) {
            if (vehicleReady(vehicle)) {
                ready++;
            }
        }
        return "\u00a7b载具 \u00a7f" + ready + "\u00a77/\u00a7f" + vehicleInfos.size()
            + " \u00a77\u25b2";
    }

    /** 载具是否可用：不在冷却中且未达编制上限。 */
    private boolean vehicleReady(UnifiedDeployScreenPacket.VehicleInfo vehicle) {
        return vehicleCooldownSeconds(vehicle) <= 0 && vehicle.current < vehicle.max;
    }

    /** 冷却剩余秒数（包内 cooldownRemaining 为秒；用快照时刻在本地继续倒数）。 */
    private int vehicleCooldownSeconds(UnifiedDeployScreenPacket.VehicleInfo vehicle) {
        int base = Math.max(0, vehicle.cooldownRemaining);
        if (base <= 0 || vehicleInfoReceivedAtMs <= 0L) {
            return 0;
        }
        long elapsed = Math.max(0L,
            System.currentTimeMillis() - vehicleInfoReceivedAtMs) / 1000L;
        return (int) Math.max(0L, base - elapsed);
    }

    /**
     * 冷却文案统一格式：分钟:秒（{@code m:ss}），秒数不足两位补零
     * （例如 {@code 0:05}、{@code 12:05}）。技能按钮与载具行共用这一份实现。
     */
    static String formatCooldown(int seconds) {
        int safe = Math.max(0, seconds);
        int minutes = safe / 60;
        int rest = safe % 60;
        return minutes + ":" + (rest < 10 ? "0" : "") + rest;
    }

    /** 单行文案：沿用原载具窗口的关键信息（名称 + 就绪/冷却/已满 + 刷新周期）。 */
    private String vehicleInfoRowLabel(UnifiedDeployScreenPacket.VehicleInfo vehicle) {
        int remaining = vehicleCooldownSeconds(vehicle);
        String name = vehicle.displayName == null ? vehicle.type : vehicle.displayName;
        String marker;
        String nameColor;
        String status;
        if (remaining > 0) {
            marker = "\u00a77  ";
            nameColor = "\u00a78";
            status = "\u00a7c冷却 " + formatCooldown(remaining);
        } else if (vehicle.current >= vehicle.max) {
            marker = "\u00a77  ";
            nameColor = "\u00a78";
            status = "\u00a76已满 " + vehicle.current + "/" + vehicle.max;
        } else {
            marker = "\u00a7a\u25b6 ";
            nameColor = "\u00a7f";
            status = "\u00a7a就绪 " + vehicle.current + "/" + vehicle.max;
        }
        String respawn = vehicle.respawnMinutes > 0
            ? " \u00a77(" + vehicle.respawnMinutes + "分刷新)" : "";
        return marker + nameColor + name + "  " + status + respawn;
    }

    // ===== 通用确认框（退出 / 解散 / 踢人）=====

    private void openLeaveSquadConfirm() {
        openSquadConfirm("退出小队",
            "退出后将清空你的职业与装备。确定退出当前小队？",
            () -> NetworkManager.leaveSquad());
    }

    private void openDisbandSquadConfirm() {
        if (!inSquad() || !isLocalPlayerLeader()) {
            return;
        }
        openSquadConfirm("解散小队",
            "解散后全队成员都会离队，且所有成员的职业与装备都会被清空。确定解散？",
            () -> NetworkManager.deleteSquad(mySquadId));
    }

    /**
     * 红色「重新部署」按钮（载具信息右侧）：二次确认后请求服务端立刻击杀自己。
     * 对战阶段按阵亡规则扣除兵力，部署阶段不扣。
     */
    private void openRedeployConfirm() {
        boolean battle = devPreview != null || ClientGameState.getCurrentPhase() == GamePhase.BATTLE;
        openSquadConfirm("重新部署",
            battle
                ? "对战阶段重新部署会立刻阵亡，并按本职业扣除兵力。确定重新部署？"
                : "部署阶段重新部署不会扣除兵力，会立刻阵亡并重选部署点。确定？",
            NetworkManager::requestRedeploy);
    }

    /**
     * 打开居中确认框；默认高亮"取消"以防误触（Enter 不会命中确定）。
     */
    private void openSquadConfirm(String title, String body, Runnable onConfirm) {
        if (squadConfirmRoot == null) {
            return;
        }
        closeFireteamContextMenu();
        closeSquadCategoryPopup();
        squadConfirmTitle = title == null ? "" : title;
        squadConfirmBody = body == null ? "" : body;
        squadConfirmAction = onConfirm;

        squadConfirmRoot.clearChildren();
        int w = Math.min(320, Math.max(200, this.width - 40));
        int h = 46 + BTN_H + 10;
        int x = (this.width - w) / 2;
        int y = (this.height - h) / 2;
        squadConfirmRoot.addChild(new GuiElement(0, 0, this.width, this.height) {
            @Override
            public boolean onMouseClick(int mx, int my, int button) {
                closeSquadConfirm();
                return true;
            }
        });
        // 二次确认弹窗：玻璃卡片（自带阴影/发丝边，比底层面板更"实"以压住背景）
        squadConfirmRoot.addChild(EspetroAuiWidgets.panel(x, y, w, h, UiTheme.GLASS_PANEL, UiTheme.HAIRLINE_STRONG));
        squadConfirmRoot.addChild(new PlainText(x + 8, y + 6,
            squadConfirmTitle, UiTheme.GOLD));
        squadConfirmRoot.addChild(new PlainText(x + 8, y + 22,
            EspetroAuiWidgets.trimToWidth("\u00a7f" + squadConfirmBody,
                Math.max(60, (int) ((w - 16) / UI_TEXT_SCALE))),
            UiTheme.TEXT_SECOND));

        int by = y + h - BTN_H - 5;
        EspButton ok = new EspButton(x + w - 8 - 64, by, 64, BTN_H, "\u00a7c确定",
            () -> {
                Runnable action = squadConfirmAction;
                closeSquadConfirm();
                if (action != null) {
                    action.run();
                }
            });
        ok.setTextScale(UI_TEXT_SCALE);
        ok.normalColor = UiTheme.ATTACK_SOFT;
        ok.hoverColor = UiTheme.withAlpha(UiTheme.ATTACK, 0x30);
        squadConfirmRoot.addChild(ok);
        // 默认高亮"取消"：视觉上加亮 + 置于左侧（Enter 无绑定，避免误确认）
        EspButton cancel = new EspButton(x + 8, by, 64, BTN_H, "\u00a7e取消",
            this::closeSquadConfirm);
        cancel.setTextScale(UI_TEXT_SCALE);
        cancel.normalColor = UiTheme.POSITIVE_SOFT;
        cancel.hoverColor = UiTheme.withAlpha(UiTheme.POSITIVE, 0x24);
        squadConfirmRoot.addChild(cancel);

        squadConfirmRoot.setVisible(true);
    }

    private void closeSquadConfirm() {
        squadConfirmTitle = "";
        squadConfirmBody = "";
        squadConfirmAction = null;
        if (squadConfirmRoot != null) {
            squadConfirmRoot.clearChildren();
            squadConfirmRoot.setVisible(false);
        }
    }

    private boolean hasSquadConfirm() {
        return squadConfirmRoot != null && squadConfirmRoot.isVisible();
    }

    /** 供外部（数据包）刷新队伍类型列表；保留内联输入框名称与当前选中项。 */
    public void updateSquadCategories(List<UnifiedDeployScreenPacket.SquadCategoryInfo> updated) {
        if (updated == null) {
            return;
        }
        boolean changed = !sameSquadCategories(squadCategories, updated);
        squadCategories.clear();
        squadCategories.addAll(updated);
        if (!changed) {
            return;
        }
        if (!squadCategoryIdValid()) {
            squadCreateCategoryId = defaultSquadCategoryId();
        }
        refreshSquadCategoryDropButton();
        if (hasSquadCategoryPopup()) {
            openSquadCategoryPopup();   // 上拉菜单开着：按新列表重建
        }
    }

    private static boolean sameSquadCategories(
            List<UnifiedDeployScreenPacket.SquadCategoryInfo> a,
            List<UnifiedDeployScreenPacket.SquadCategoryInfo> b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!Objects.equals(a.get(i).id, b.get(i).id)
                || !Objects.equals(a.get(i).displayName, b.get(i).displayName)) {
                return false;
            }
        }
        return true;
    }

    private static final int ICON_BTN = 13;
    private static final int ICON_GRID_GAP = 1;
    private static final int CLASS_ROW_GAP = 4;

    /** 职业分类图标：命令支援 / 直接战斗 / 火力支援 / 专业兵（黄色渲染）。 */
    private static final ResourceLocation[] ROW_CATEGORY_ICONS = {
        ResourceLocation.fromNamespaceAndPath("espetro", "textures/gui/roles/role_category_commandsupport.png"),
        ResourceLocation.fromNamespaceAndPath("espetro", "textures/gui/roles/role_category_directcombat.png"),
        ResourceLocation.fromNamespaceAndPath("espetro", "textures/gui/roles/role_category_firesupport.png"),
        ResourceLocation.fromNamespaceAndPath("espetro", "textures/gui/roles/role_category_specialist.png"),
    };

    private List<List<UnifiedDeployScreenPacket.ClassInfo>> classRows() {
        List<List<UnifiedDeployScreenPacket.ClassInfo>> rows = List.of(
            new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        for (var role : classes) {
            int category = role.row >= 1 && role.row <= 4 ? role.row - 1 : 3;
            rows.get(category).add(role);
        }
        return rows;
    }

    private int classGridIconSize(List<List<UnifiedDeployScreenPacket.ClassInfo>> rows) {
        int maxRoles = rows.stream().mapToInt(List::size).max().orElse(0);
        return Math.max(9, Math.min(ICON_BTN, classAreaW / (maxRoles + 1) - ICON_GRID_GAP));
    }

    private int classGridColumns(int size) {
        return Math.max(1, (classAreaW - size - 2) / (size + ICON_GRID_GAP));
    }

    private int classRowHeight(int count, int size) {
        int columns = classGridColumns(size);
        return Math.max(1, (count + columns - 1) / columns) * (size + ICON_GRID_GAP) - ICON_GRID_GAP;
    }

    private int classGridHeight(List<List<UnifiedDeployScreenPacket.ClassInfo>> rows, int size) {
        return rows.stream().mapToInt(row -> classRowHeight(row.size(), size)).sum()
            + (rows.size() - 1) * CLASS_ROW_GAP;
    }

    private void buildClassSection(GuiElement sectionRoot) {
        classTitleText = new PlainText(classAreaX, classAreaY, buildClassTitle(), UiTheme.GOLD);
        sectionRoot.addChild(classTitleText);
        lastDisplayedClassSwitchCooldown = getClassSwitchCooldownRemaining();
        lastClassSelectionLocationAllowed = isClassSelectionLocationAllowed();

        var rows = classRows();
        int size = classGridIconSize(rows);
        int step = size + ICON_GRID_GAP;
        int columns = classGridColumns(size);
        classScrollList = new ScrollableList(classAreaX, classAreaY + SECTION_TITLE_H + 1,
            classAreaW, classGridHeight(rows, size)).hideScrollbar();
        sectionRoot.addChild(classScrollList);
        classButtons.clear();
        classButtonToClassIndex.clear();

        int rowY = 0;
        for (int category = 0; category < rows.size(); category++) {
            var row = rows.get(category);
            classScrollList.addChild(new CategoryIcon(ROW_CATEGORY_ICONS[category], 0, rowY, size));
            for (int index = 0; index < row.size(); index++) {
                int x = size + 2 + index % columns * step;
                int y = rowY + index / columns * step;
                addClassIconButton(row.get(index), x, y, size);
            }
            rowY += classRowHeight(row.size(), size);
            if (category + 1 < rows.size()) {
                classScrollList.addChild(new Divider(0, rowY + (CLASS_ROW_GAP - 1) / 2,
                    classAreaW, UiTheme.HAIRLINE_STRONG, 1));
                rowY += CLASS_ROW_GAP;
            }
        }
    }

    private void addClassIconButton(UnifiedDeployScreenPacket.ClassInfo cls,
                                     int bx, int by, int size) {
        int clsIdx = classes.indexOf(cls);
        boolean disabled = isClassButtonDisabled(cls);
        boolean emphasizeRed = isClassEmphasizeRed(cls, disabled);

        EspButton btn = new EspButton(bx, by, size, size, "", () -> selectClass(clsIdx));
        btn.setTransparentIdle();   // 职业栏保持透明（仅悬停高亮 / 选中淡黄）
        btn.setSelected(true, classButtonTint(cls));
        btn.setIcon(RoleIconResources.resolve(cls.iconImage, cls.icon),
            RoleIconResources.TEXTURE_SIZE, RoleIconResources.TEXTURE_SIZE);
        btn.setIconSize(size - 2);
        btn.setCenteredText(false);
        btn.setEnabled(!disabled);
        btn.setDisabledAction(() -> selectClass(clsIdx));
        if (disabled) {
            boolean coolingDown = getClassSwitchCooldownRemaining() > 0;
            // 需求 3-4：职业按钮任何状态都不铺底色（禁用只靠图标变暗 + 文字变色）
            btn.setDisabledStyle(
                UiTheme.ATTACK_SOFT,
                coolingDown ? UiTheme.TEXT_DISABLED : classBorderUnavailableColor(),
                coolingDown ? UiTheme.TEXT_THIRD : UiTheme.ATTACK);
        }
        classScrollList.addChild(btn);
        classButtons.add(btn);
        classButtonToClassIndex.put(btn, clsIdx);
    }

    // ---------- 部署点（中下，滚轮列表）----------
    private void buildDeploySection(GuiElement sectionRoot) {
        int sx = deployAreaX, sy = deployAreaY;
        int areaW = deployAreaW, areaH = deployAreaH;

        // 标题 + 倒计时
        sectionRoot.addChild(new PlainText(sx, sy, buildDeployTitle(), UiTheme.GOLD));

        // 滚轮列表区域
        int listY = sy + SECTION_TITLE_H + 2;
        int confirmH = BTN_H;
        int listH = areaH - SECTION_TITLE_H - confirmH - 6;

        deployScrollList = new ScrollableList(sx, listY, areaW, listH)
            .setScrollStep(BTN_H + 1)
            .setAlwaysShowScrollbar(true);
        sectionRoot.addChild(deployScrollList);

        deployButtons.clear();
        deployButtonPositions.clear();
        deployButtonCommands.clear();
        deployButtonBaseLabels.clear();
        deployButtonNextWaveAt.clear();
        deployButtonNameCores.clear();
        deployButtonWaveSeconds.clear();
        deployButtonHabAvailableAt.clear();
        deployButtonHabActivationSeconds.clear();
        int btnW = areaW - SCROLLBAR_RESERVED_W - 4;
        int btnSpacing = 0;
        int row = 0;

        // 主基地
        if (hasDeployPoint && bastions.stream().noneMatch(item -> item.isMain()
                && java.util.Arrays.equals(parseDeploymentCoordinates(item.pos), parseDeploymentCoordinates(deployPointPos)))) {
            String deployLabel = "主基地";
            String deployCommand = "bastion deploy";
            EspButton btn = new EspButton(
                2, row * (BTN_H + btnSpacing), btnW, BTN_H,
                deployLabel,
                () -> selectDeploymentPoint(deployPointPos, deployCommand)
            );
            btn.setIcon(BASE_ICON, 128, 128);
            btn.setRightLabel(deploymentGridAddress(deployPointPos));
            btn.setEnabled(waitingForDeploySelection);
            registerDeployButton(btn, deployPointPos, deployCommand, deployLabel, 0L, deployLabel, 0);
            row++;
        }

        // 兵站/前哨列表。重新部署入口放在底部状态栏。
        for (var b : bastions) {
            final var bid = b.id;
            if (b.isMain()) {
                String deployCmd = "bastion deploy " + (b.getMainIndex() + 1);
                String deployLabel = b.name
                    + (b.status.isBlank() ? "" : " \u00a77[" + b.status + "]");
                EspButton mainButton = new EspButton(
                    2, row * (BTN_H + btnSpacing), btnW, BTN_H,
                    deployLabel,
                    () -> selectDeploymentPoint(b.pos, deployCmd)
                );
                mainButton.setIcon(BASE_ICON, 128, 128);
                mainButton.setRightLabel(deploymentGridAddress(b.pos));
                mainButton.setEnabled(waitingForDeploySelection);
                registerDeployButton(mainButton, b.pos, deployCmd, deployLabel,
                    0L, deployLabel, 0);
                row++;
                continue;
            }
            if (b.isOutpost()) {
                String deployCmd = "outpost deploy " + (b.getOutpostIndex() + 1);
                String deployLabel = "\u00a7d\u25c6 " + b.name
                    + (b.status.isBlank() ? "" : " \u00a77[" + b.status + "]");
                EspButton selectButton = new EspButton(
                    2, row * (BTN_H + btnSpacing), btnW, BTN_H,
                    deployLabel,
                    () -> selectDeploymentPoint(b.pos, deployCmd)
                );
                selectButton.setEnabled(waitingForDeploySelection);
                registerDeployButton(selectButton, b.pos, deployCmd, deployLabel, 0L, deployLabel, 0);
            } else {
                String cmd = "bastion select " + bid;
                String markerColor = b.isRally() ? "\u00a7a" : "\u00a79";
                String marker = b.isRally() ? "\u2691 " : "\u25a0 ";
                String nameCore = b.name;
                long waveAt = b.isRally() ? b.nextWaveAtEpochMs : 0L;
                // HAB 激活倒计时使用客户端本地计时，不再依赖静态 status 字符串
                String habActivationPart = b.isRally() ? ""
                    : formatHabStatus(b.habAvailableAtEpochMs, b.habActivationTotalSeconds);
                String statusPart = b.isRally()
                    ? formatWaveStatus(waveAt, b.waveSeconds)
                    : (habActivationPart.isEmpty()
                        ? (b.status.isBlank() ? "" : " \u00a77[" + b.status + "]")
                        : habActivationPart);
                String deployLabel = nameCore + statusPart;
                // HAB：habAvailableAtEpochMs > 0 时用时间戳判断可部署性；
                // 无激活倒计时时仍用原有字符串匹配。
                boolean habReady;
                if (b.isRally()) {
                    habReady = true;
                } else if (b.habAvailableAtEpochMs > 0L) {
                    habReady = b.habAvailableAtEpochMs <= System.currentTimeMillis();
                } else {
                    habReady = "HAB 可部署".equals(b.status);
                }
                EspButton btn = new EspButton(
                    2, row * (BTN_H + btnSpacing), btnW, BTN_H,
                    deployLabel,
                    () -> selectDeploymentPoint(b.pos, cmd)
                );
                btn.setIcon(b.isRally() ? RALLY_ICON : HAB_ICON,
                    128, 128);
                btn.setRightLabel(deploymentGridAddress(b.pos));
                btn.setEnabled(waitingForDeploySelection && habReady);
                if (waitingForDeploySelection && !habReady) {
                    final String habCountdown = (b.habAvailableAtEpochMs > 0L && !habReady)
                        ? "HAB 启用中 " + Math.max(1,
                            (b.habAvailableAtEpochMs - System.currentTimeMillis() + 999L) / 1000L) + "s"
                        : "";
                    final String reason = !habCountdown.isEmpty() ? habCountdown
                        : ((b.status == null || b.status.isBlank())
                            ? "该兵站当前不可用" : b.status);
                    btn.setDisabledAction(() -> EspetroTipNotifier.showDenial(
                        "无法部署到该兵站", reason));
                } else {
                    btn.setDisabledAction(null);
                }
                registerDeployButton(btn, b.pos, cmd, deployLabel, waveAt, nameCore, b.waveSeconds);
                // 追踪 HAB 激活倒计时以便本地更新
                if (b.habAvailableAtEpochMs > 0L) {
                    deployButtonHabAvailableAt.put(btn, b.habAvailableAtEpochMs);
                    deployButtonHabActivationSeconds.put(btn, b.habActivationTotalSeconds);
                }
            }
            row++;
        }

        confirmDeployButton = new EspButton(
            sx, sy + areaH - confirmH, areaW, confirmH,
            "\u00a77选择部署点",
            this::confirmDeploymentPoint
        );
        confirmDeployButton.setPlainBlack();   // 需求 6：原"有边框、没底色" → 无边框 + 黑半透底
        confirmDeployButton.setEnabled(false);
        sectionRoot.addChild(confirmDeployButton);
    }

    private void registerDeployButton(EspButton button, String positionText, String command,
                                      String baseLabel, long nextWaveAtEpochMs, String nameCore,
                                      int waveSeconds) {
        button.setCenteredText(false);
        button.setRightLabel(deploymentGridAddress(positionText));
        deployScrollList.addChild(button);
        deployButtons.add(button);
        deployButtonPositions.put(button, positionText);
        deployButtonCommands.put(button, command);
        deployButtonBaseLabels.put(button, baseLabel);
        deployButtonNameCores.put(button, nameCore);
        if (nextWaveAtEpochMs > 0L) {
            deployButtonNextWaveAt.put(button, nextWaveAtEpochMs);
        } else {
            deployButtonNextWaveAt.remove(button);
        }
        if (waveSeconds > 0) {
            deployButtonWaveSeconds.put(button, waveSeconds);
        } else {
            deployButtonWaveSeconds.remove(button);
        }
        button.setPlainBlack();   // 部署点按钮统一黑底（原来是完全透明的，压在毛玻璃上看不出是按钮）
        button.setLabel(buildDeployButtonLabel(
            buildLiveDeployBaseLabel(button, baseLabel), positionText, command));
    }

    private String formatWaveStatus(long nextWaveAtEpochMs, int waveSeconds) {
        if (nextWaveAtEpochMs <= 0L) {
            return "";
        }
        long remaining = Math.max(0L,
            (nextWaveAtEpochMs - System.currentTimeMillis() + 999L) / 1000L);
        if (remaining <= 0L) {
            return " " + "\u00a7" + "7[就绪]";
        }
        int total = waveSeconds > 0 ? waveSeconds : (int) remaining;
        return " " + "\u00a7" + "7[冷却 " + remaining + "/" + total + "s]";
    }

    private String formatHabStatus(long habAvailableAtEpochMs, int totalSeconds) {
        if (habAvailableAtEpochMs <= 0L) {
            return "";
        }
        long remaining = Math.max(0L,
            (habAvailableAtEpochMs - System.currentTimeMillis() + 999L) / 1000L);
        if (remaining <= 0L) {
            return ""; // 已激活，不再显示倒计时
        }
        return " " + "\u00a7" + "7[启用中 " + remaining + "s]";
    }

    private String buildLiveDeployBaseLabel(EspButton button, String fallbackBase) {
        Long waveAt = deployButtonNextWaveAt.get(button);
        String nameCore = deployButtonNameCores.get(button);
        if (waveAt == null || waveAt <= 0L || nameCore == null) {
            return fallbackBase;
        }
        int total = deployButtonWaveSeconds.getOrDefault(button, 0);
        return nameCore + formatWaveStatus(waveAt, total);
    }

    private void refreshRallyWaveLabels() {
        for (EspButton button : deployButtons) {
            Long waveAt = deployButtonNextWaveAt.get(button);
            if (waveAt == null || waveAt <= 0L) {
                continue;
            }
            String base = buildLiveDeployBaseLabel(button, deployButtonBaseLabels.get(button));
            button.setLabel(buildDeployButtonLabel(
                base,
                deployButtonPositions.get(button),
                deployButtonCommands.get(button)));
            // 同步 baseLabels，避免选中刷新时退回旧秒数。
            deployButtonBaseLabels.put(button, base);
        }
    }

    private void refreshHabActivationLabels() {
        long now = System.currentTimeMillis();
        for (Map.Entry<EspButton, Long> entry : deployButtonHabAvailableAt.entrySet()) {
            EspButton button = entry.getKey();
            long habAt = entry.getValue();
            int total = deployButtonHabActivationSeconds.getOrDefault(button, 0);
            String nameCore = deployButtonNameCores.get(button);
            if (nameCore == null) continue;
            String habPart = formatHabStatus(habAt, total);
            // 如果已激活（habPart 为空），不再显示倒计时
            String base = nameCore + (habPart.isEmpty() ? "" : habPart);
            // 如果激活完成且 status 不是 "HAB 可部署"，补充显示最终状态
            if (habAt > 0L && habAt <= now) {
                base = nameCore; // 已激活，显示干净名称
            }
            button.setLabel(buildDeployButtonLabel(
                base,
                deployButtonPositions.get(button),
                deployButtonCommands.get(button)));
            deployButtonBaseLabels.put(button, base);
            // HAB 激活完成后启用按钮
            if (habAt > 0L && habAt <= now && waitingForDeploySelection) {
                button.setEnabled(true);
            }
        }
    }

    private int getRedeployCooldownRemaining() {
        long remainingMillis = outpostRedeployCooldownEndsAt - System.currentTimeMillis();
        return remainingMillis <= 0 ? 0 : (int) ((remainingMillis + 999L) / 1000L);
    }

    private void selectDeploymentPoint(String positionText, String command) {
        if (!waitingForDeploySelection) {
            return;
        }
        if (!hasLocalPlayerSelectedClass()) {
            EspetroTipNotifier.showDenial("未选择职业", "请先选择职业，再选择部署点。");
            return;
        }

        pendingDeployPosition = positionText;
        pendingDeployCommand = command;
        updateSelectedDeploymentPoint(positionText);
        refreshDeployButtonLabels();
        refreshConfirmDeployButton();
    }

    private void confirmDeploymentPoint() {
        if (!waitingForDeploySelection || pendingDeployCommand == null) {
            return;
        }
        if (!hasLocalPlayerSelectedClass()) {
            EspetroTipNotifier.showDenial("未选择职业", "请先选择职业，再确认部署。");
            return;
        }
        // 冷却中的 Rally 仍可确认排队，但确认按钮保持冷却文案。
        double[] coordinates = parseDeploymentCoordinates(pendingDeployPosition);
        if (coordinates != null) {
            HcrTacticalMapBridge.setSelectedDeploymentPoint(coordinates[0], coordinates[1]);
        } else {
            HcrTacticalMapBridge.clearSelectedDeploymentPoint();
        }

        var player = Minecraft.getInstance().player;
        if (player != null) {
            player.connection.sendCommand(pendingDeployCommand);
            boolean rallyQueued = isPendingRallyOnCooldown();
            if (!rallyQueued) {
                waitingForDeploySelection = false;
                clearPendingDeploySelection();
                refreshDeployButtonStates();
                // 落地部署成功：关闭面板，避免 isPauseScreen=false 下继续跟镜头闪。
                // 战斗中仍可按 J 重新打开。
                Minecraft.getInstance().setScreen(null);
            } else {
                // 仍在等待自动部署，只刷新确认按钮文案。
                refreshConfirmDeployButton();
            }
        }
    }

    private EspButton findDeployButton(String positionText, String command) {
        for (EspButton button : deployButtons) {
            if (Objects.equals(deployButtonPositions.get(button), positionText)
                && Objects.equals(deployButtonCommands.get(button), command)) {
                return button;
            }
        }
        return null;
    }

    private boolean isPendingRallyOnCooldown() {
        if (pendingDeployCommand == null || !pendingDeployCommand.startsWith("bastion select ")) {
            return false;
        }
        EspButton button = findDeployButton(pendingDeployPosition, pendingDeployCommand);
        if (button == null) {
            return false;
        }
        Long waveAt = deployButtonNextWaveAt.get(button);
        if (waveAt == null || waveAt <= 0L) {
            return false;
        }
        return waveAt > System.currentTimeMillis();
    }

    private void refreshConfirmDeployButton() {
        if (confirmDeployButton == null) {
            return;
        }
        if (!waitingForDeploySelection || pendingDeployCommand == null) {
            confirmDeployButton.setLabel("\u00a77选择部署点");
            confirmDeployButton.setEnabled(false);
            return;
        }
        EspButton button = findDeployButton(pendingDeployPosition, pendingDeployCommand);
        Long waveAt = button == null ? null : deployButtonNextWaveAt.get(button);
        int total = button == null ? 0 : deployButtonWaveSeconds.getOrDefault(button, 0);
        if (waveAt != null && waveAt > System.currentTimeMillis()) {
            long remaining = Math.max(1L, (waveAt - System.currentTimeMillis() + 999L) / 1000L);
            int m = total > 0 ? total : (int) remaining;
            confirmDeployButton.setLabel(
                "\u00a7e当前队包部署冷却时间[" + remaining + "/" + m + "]");
            confirmDeployButton.setEnabled(true);
            return;
        }
        confirmDeployButton.setLabel("\u00a7a部署");
        confirmDeployButton.setEnabled(true);
    }

    private void updateSelectedDeploymentPoint(String positionText) {
        double[] coordinates = parseDeploymentCoordinates(positionText);
        if (coordinates != null) {
            HcrTacticalMapBridge.setSelectedDeploymentPoint(coordinates[0], coordinates[1]);
        } else {
            HcrTacticalMapBridge.clearSelectedDeploymentPoint();
        }
    }

    private boolean isPendingDeploySelection(String positionText, String command) {
        return Objects.equals(pendingDeployPosition, positionText)
            && Objects.equals(pendingDeployCommand, command);
    }

    private void clearPendingDeploySelection() {
        pendingDeployPosition = null;
        pendingDeployCommand = null;
        HcrTacticalMapBridge.clearSelectedDeploymentPoint();
        if (confirmDeployButton != null) {
            confirmDeployButton.setLabel("\u00a77选择部署点");
            confirmDeployButton.setEnabled(false);
        }
    }

    private static double[] parseDeploymentCoordinates(String positionText) {
        if (positionText == null || positionText.isBlank()) {
            return null;
        }

        Matcher matcher = COORDINATE_PATTERN.matcher(positionText);
        double[] values = new double[3];
        int count = 0;
        while (matcher.find() && count < values.length) {
            try {
                values[count++] = Double.parseDouble(matcher.group());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return count >= 3 ? new double[] {values[0], values[2]} : null;
    }

    private String buildRedeployLabel() {
        int remaining = getRedeployCooldownRemaining();
        // 与地图页脚新的通用「重新部署」按钮区分：此按钮仅防守方、仅布防期、走 /outpost redeploy
        return remaining > 0 ? "\u00a77前哨重部署 " + remaining + "s" : "\u00a7c前哨重部署";
    }

    @Override
    public void tick() {
        super.tick();
        flushDirtySections();
        // 动态文案（Rally 冷却 / 重新部署 / 治理倒计时）按整秒节流，避免每 tick 改 label。
        if (!onceEverySecond()) {
            return;
        }
        // 本地推进阶段倒计时（服务端全量包不保证每秒到达）。每秒闸只
        // 消费一次，避免旧实现的第二次 onceEverySecond() 永远提前返回。
        tickLocalDeployTimer();
        if (outpostRedeployButton != null) {
            outpostRedeployButton.setLabel(buildRedeployLabel());
            outpostRedeployButton.setEnabled(
                !waitingForDeploySelection && getRedeployCooldownRemaining() == 0);
        }
        // 指挥官技能：冷却倒数每秒刷新；技能列表变化时按需重建整段。
        int skillSignature = TacticalRadialController.skillSnapshotSignature();
        if (skillSignature != lastSkillSignature) {
            invalidateSections(Section.MAP_CONTROLS);
        } else {
            for (SkillButton button : skillButtons) {
                button.refresh();
            }
        }
        // 仅更新 Rally 个人冷却文案，不重建部署区域。
        refreshRallyWaveLabels();
        deployButtonPositions.forEach((button, position) -> button.setRightLabel(deploymentGridAddress(position)));
        // 更新 HAB 激活倒计时文案，激活完成后自动启用按钮。
        refreshHabActivationLabels();
        refreshConfirmDeployButton();
        refreshClassSwitchCooldown();
        refreshClassSelectionLocation();
        // 需求 3-3：载具上拉按钮文案与菜单内冷却倒计时每秒刷新
        refreshVehicleInfoPopup();
        GovernanceStatePacket.TeamState governance = activeGovernance();
        if (governanceTimerText != null && governance != null) {
            governanceTimerText.setText("\u00a7e剩余 "
                + ClientGovernanceState.secondsLeft(governance) + "s");
        }
    }

    private void tickLocalDeployTimer() {
        boolean changed = false;
        if (deployTimerAnchorSeconds >= 0) {
            int elapsed = (int) ((System.currentTimeMillis() - deployTimerAnchorMs) / 1000L);
            int display = Math.max(0, deployTimerAnchorSeconds - elapsed);
            if (display != deployTimeRemaining) {
                deployTimeRemaining = display;
                changed = true;
            }
        }
        // 此方法只在每秒节流闸之后调用；战斗计时使用 ClientGameState 的
        // 本地锚点，因此即使部署锚未变化也必须刷新标题。
        if (changed || ClientGameState.getCurrentPhase() == GamePhase.BATTLE) {
            refreshTitleTimer();
        }
    }

    @Override
    public void removed() {
        squadDrag = null;
        if (devPreview == null) clearPendingDeploySelection();
        else devPreview.close();
        previewRenderer.clear();
        closeSquadCategoryPopup();
        closeVehicleInfoPopup();
        closeSquadConfirm();
        super.removed();
    }

    // ---------- 战术地图（右半屏，由 HCR AAD / ESPoints 绘制）----------
    /**
     * 指挥官技能列：J 菜单地图面板左侧空白处竖排。
     * 每个按钮三段居中：图标 / 名称 / 冷却（可用时显示「可用」）。
     */
    private void buildSkillColumn(GuiElement sectionRoot) {
        skillButtons.clear();
        // 只对本队指挥官显示技能列：isCommander 来自服务端 UnifiedDeployScreenPacket（权威）。
        // 旧实现只信技能快照里的 isCommander，而该字段实际是「有技能入口」，且同步包只在
        // 入服/当选时下发——被弹劾、换人、跨回合后客户端会残留 true，导致非指挥官也看到技能按钮。
        if (!isCommander || !TacticalRadialController.hasSkillSnapshot()) {
            lastSkillSignature = Integer.MIN_VALUE;
            return;
        }
        List<CommanderSkillManager.SkillView> skills = TacticalRadialController.skillSnapshot();
        if (skills.isEmpty()) {
            lastSkillSignature = Integer.MIN_VALUE;
            return;
        }
        int x = mapX + 9;   // 相对地图面板左下内边右移 5 像素
        int y = mapY + 28;
        int maxY = mapY + mapH - MAP_FOOTER_H - 6;
        for (CommanderSkillManager.SkillView skill : skills) {
            if (y + SKILL_BTN_H > maxY) {
                break;   // 放不下就不再往下堆（技能数量通常 3~5 个）
            }
            SkillButton button = new SkillButton(x, y, SKILL_COL_W, SKILL_BTN_H, skill);
            skillButtons.add(button);
            sectionRoot.addChild(button);
            y += SKILL_BTN_H + SKILL_BTN_GAP;
        }
        lastSkillSignature = TacticalRadialController.skillSnapshotSignature();
    }

    /** 技能按钮：自绘（半透明灰底 + 白边 + 居中图标/名称/冷却）。 */
    private static final class SkillButton extends GuiElement {
        private static final int ICON_SIZE = 16;
        private final String skillId;
        private final String skillName;
        private final ResourceLocation skillIcon;
        private int cooldownSeconds;
        /** 防抖：同一次按住/拖动/连点只算一次，避免误触连发火炮。 */
        private long lastActivateMs;

        SkillButton(int x, int y, int width, int height, CommanderSkillManager.SkillView skill) {
            super(x, y, width, height);
            this.skillId = skill.id();
            this.skillName = skill.displayName();
            this.skillIcon = TacticalRadialController.skillIcon(skill);
            refresh();
        }

        /** 每秒调用：取全局锚点推算出的剩余秒数（重建菜单也不会重新计时）。 */
        void refresh() {
            cooldownSeconds = isDebugNoCooldown()
                ? 0 : TacticalRadialController.skillCooldownSeconds(skillId);
        }

        /** 部署阶段所有技能不可用（服务端同样会拒绝）。 */
        private static boolean isDeployPhase() {
            return ClientGameState.getCurrentPhase() == GamePhase.DEPLOYING;
        }

        /** 调试模式（/gamerule espetroSkillNoCooldown true）：忽略冷却。 */
        private static boolean isDebugNoCooldown() {
            net.minecraft.client.multiplayer.ClientLevel level = Minecraft.getInstance().level;
            return level != null && org.espetro.debug.EspetroDebugRules
                .skillNoCooldown(level.getGameRules());
        }

        private boolean isUsable() {
            return (cooldownSeconds <= 0 || isDebugNoCooldown())
                && !CommanderSkillTargetRequest.isPending(skillId)
                && !isDeployPhase();
        }

        @Override
        public boolean onMouseClick(int mouseX, int mouseY, int button) {
            // 关键：GuiElement 不会替叶子元素做范围判定（它只转发给子元素），
            // 所以必须自己判断命中，否则这个按钮会吞掉整个界面的左键点击。
            if (mouseX < getX() || mouseX >= getX() + getWidth()
                || mouseY < getY() || mouseY >= getY() + getHeight()) {
                return false;
            }
            if (button != 0 || !isUsable()) {
                return false;
            }
            long now = System.currentTimeMillis();
            if (now - lastActivateMs < 600L) {
                return true;   // 600ms 内的重复触发直接吞掉
            }
            lastActivateMs = now;
            // 不再关闭 J 菜单：需要选点的技能由服务端回包进入火炮选点模式，
            // 指挥官直接在这张地图上操作即可。
            CommanderSkillTargetRequest.arm(skillId);
            NetworkManager.sendCommanderSkillActivate(skillId);
            return true;
        }

        @Override
        public void draw(GuiGraphics graphics, int x, int y, int width, int height,
                         int mouseX, int mouseY, float partialTick) {
            if (!isVisible()) {
                return;
            }
            int px = x + getX();
            int py = y + getY();
            int w = getWidth();
            int h = getHeight();
            boolean deployLocked = isDeployPhase();
            boolean usable = isUsable();
            boolean pending = CommanderSkillTargetRequest.isPending(skillId);
            boolean hover = usable && mouseX >= px && mouseX < px + w
                && mouseY >= py && mouseY < py + h;

            // 待用（已点击、尚未使用）金色高亮；可用为玻璃底 + 悬停提亮；冷却/不可用压暗
            int fill;
            if (pending) {
                fill = UiTheme.CONTROL_SELECTED;
            } else if (usable) {
                fill = hover ? UiTheme.CONTROL_HOVER : UiTheme.CONTROL_NORMAL;
            } else {
                fill = UiTheme.CONTROL_DISABLED;
            }
            int radius = UiTheme.RADIUS_CONTROL;
            UiPaint.roundRect(graphics, px, py, w, h, radius, fill);

            var font = Minecraft.getInstance().font;
            int centerX = px + w / 2;

            // ① 技能图标（居中）
            if (skillIcon != null) {
                UiPaint.tint(graphics, usable ? UiTheme.TEXT : UiTheme.TEXT_DISABLED);
                graphics.blit(skillIcon, centerX - ICON_SIZE / 2, py + 4, 0, 0,
                    ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
                graphics.setColor(1f, 1f, 1f, 1f);
            }

            // ② 技能名称（居中；列窄时自动缩小以完整显示）
            int nameColor = pending ? UiTheme.GOLD : usable ? UiTheme.TEXT : UiTheme.TEXT_THIRD;
            int nameWidth = font.width(skillName);
            float nameScale = nameWidth + 6 <= w ? 1.0f : Math.max(0.5f, (w - 6f) / nameWidth);
            graphics.pose().pushPose();
            graphics.pose().translate(centerX, py + 22, 0.0D);
            graphics.pose().scale(nameScale, nameScale, 1.0f);
            graphics.drawCenteredString(font, skillName, 0, 0, nameColor);
            graphics.pose().popPose();

            // ③ 冷却 / 可用（居中，字体更小）
            String cooldownText = deployLocked ? "不可用"
                : pending ? "选点中"
                : usable ? "可用" : formatCooldown(cooldownSeconds);
            int cooldownColor = deployLocked ? UiTheme.TEXT_THIRD
                : usable ? UiTheme.POSITIVE : UiTheme.TEXT_SECOND;
            graphics.pose().pushPose();
            graphics.pose().translate(centerX, py + 37, 0.0D);
            graphics.pose().scale(0.75f, 0.75f, 1.0f);
            graphics.drawCenteredString(font, cooldownText, 0, 0, cooldownColor);
            graphics.pose().popPose();

            super.draw(graphics, x, y, width, height, mouseX, mouseY, partialTick);
        }

        /** 冷却文案统一走外层 UnifiedDeployScreen#formatCooldown（m:ss）。 */
        private static String formatCooldown(int seconds) {
            return UnifiedDeployScreen.formatCooldown(seconds);
        }
    }

    private void buildMapPanel(GuiElement sectionRoot) {
        // bug 修复：地图控制区重建（rebuildMapControls 会被“技能冷却每秒变化”等
        // tick 事件触发）时**不得**关闭载具上拉菜单，否则玩家打开后一两秒就会看到
        // 弹层自己关掉。这里只释放按钮引用，弹层保持打开，重建后重新贴靠（见下方）。
        vehicleInfoDropButton = null;
        buildSkillColumn(sectionRoot);
        governanceVoteButtons.clear();
        int bx = mapX + 5;
        int by = mapY + mapH - BTN_H - 4;
        int nextX = bx;

        GovernanceStatePacket.TeamState state = activeGovernance();
        boolean battle = devPreview != null || ClientGameState.getCurrentPhase() == GamePhase.BATTLE;
        boolean idle = state == null || "IDLE".equals(state.state);

        if (battle && idle) {
            EspButton impeach = new EspButton(squadAreaX + squadAreaW - 52, squadAreaY - 1, 52, SECTION_TITLE_H + 1, "\u00a7c发起弹劾",
                () -> NetworkManager.sendGovernanceAction(
                    GovernanceActionPacket.Action.START_IMPEACHMENT, null));
            impeach.setTextScale(UI_TEXT_SCALE);
            impeach.setPlainBlack();   // 需求 6：原"有边框、没底色" → 无边框 + 黑半透底
            sectionRoot.addChild(impeach);
        }
        if (battle) {
            vehicleInfoButtonX = mapX + mapW - 4 * MAP_TOOL_SIZE - 3;
            vehicleInfoButtonY = mapY + mapH - MAP_TOOL_SIZE - 3;
            vehicleInfoButtonW = MAP_TOOL_SIZE;
            vehicleInfoButtonH = MAP_TOOL_SIZE;
            // bug 修复：弹层若开着 → 就地重建并重新贴靠到新按钮位置（保持打开与滚动位置）
            refreshVehicleInfoPopupLayout(true);
        } else {
            // 已不在对战阶段、按钮消失：关闭弹层，避免留下无主浮层
            closeVehicleInfoPopup();
        }

        if (idle) {
            return;
        }

        // 所有指挥官治理投票（弹劾 / 空缺志愿 / 空缺公投）一律使用地图右侧可关闭的小窗，
        // 不再整块盖住战术地图；关闭后最小化为「载具信息」右侧的按钮，点击重新打开。
        boolean impeachment = "IMPEACHMENT_VOTE".equals(state.state);
        if (governanceWindowMinimized) {
            EspButton restore = new EspButton(nextX, by, 60, BTN_H,
                impeachment ? "\u00a7c弹劾投票" : "\u00a7a指挥官补位",
                () -> {
                    governanceWindowMinimized = false;
                    invalidateSections(Section.MAP_CONTROLS);
                });
            restore.setTextScale(UI_TEXT_SCALE);
            restore.setPlainBlack();   // 需求 6：原"有边框、没底色" → 无边框 + 黑半透底
            sectionRoot.addChild(restore);
        } else {
            buildGovernanceWindow(sectionRoot, state);
        }
    }

    /** 需求 3-3：载具信息上拉菜单的入口按钮（位置与尺寸沿用原「载具信息」按钮）。 */
    private void buildVehicleInfoButton(GuiElement sectionRoot, int x, int y) {
        vehicleInfoButtonX = x;
        vehicleInfoButtonY = y;
        vehicleInfoButtonW = 64;
        vehicleInfoButtonH = BTN_H;
        vehicleInfoDropButton = new EspButton(x, y, vehicleInfoButtonW, vehicleInfoButtonH,
            vehicleInfoDropLabel(), this::toggleVehicleInfoPopup);
        vehicleInfoDropButton.setTextScale(UI_TEXT_SCALE);
        vehicleInfoDropButton.setPlainBlack();   // 需求 6：无边框 + 黑半透底
        sectionRoot.addChild(vehicleInfoDropButton);
    }

    /** 指挥官治理（弹劾 / 空缺志愿 / 空缺公投）：贴在地图右侧的小窗，可关闭（最小化）为页脚按钮。 */
    private void buildGovernanceWindow(GuiElement sectionRoot, GovernanceStatePacket.TeamState state) {
        boolean volunteerPhase = "VACANCY_VOLUNTEER".equals(state.state);
        boolean impeachment = "IMPEACHMENT_VOTE".equals(state.state);
        int w = Math.min(impeachment ? IMPEACH_WINDOW_W : VACANCY_WINDOW_W, Math.max(120, mapW - 16));
        int x = mapX + mapW - w - 6;
        int y = mapY + 6;

        // 高度按内容行数估算：标题区 + 投票/志愿行 + 已志愿文本
        int bodyH = 10 + BTN_H + 2
            + (impeachment ? 36 : volunteerPhase ? 10 : Math.max(1, state.volunteers.size()) * 18);
        int h = Math.min(VACANCY_WINDOW_HEADER_H + bodyH + 6,
            Math.max(64, mapH - MAP_FOOTER_H - 16));

        sectionRoot.addChild(new GuiRect(x - 3, y - 3, w + 6, h + 6, UiTheme.TRANSPARENT));
        sectionRoot.addChild(new GuiRect(x, y, w, h, UiTheme.TRANSPARENT));

        sectionRoot.addChild(new PlainText(x + 6, y + 4,
            (impeachment ? "弹劾投票" : volunteerPhase ? "指挥官空缺" : "空缺公投"),
            UiTheme.GOLD));
        governanceTimerText = new PlainText(x + 6, y + 17,
            "\u00a7e剩余 " + ClientGovernanceState.secondsLeft(state) + "s", UiTheme.GOLD);
        sectionRoot.addChild(governanceTimerText);

        // 关闭：最小化为「载具信息」右侧按钮
        EspButton close = new EspButton(x + w - 36, y + 3, 32, BTN_H, "\u00a7c关闭",
            () -> {
                governanceWindowMinimized = true;
                invalidateSections(Section.MAP_CONTROLS);
            });
        close.setTextScale(UI_TEXT_SCALE);
        close.setPlainBlack();   // 需求 6：原"有边框、没底色" → 无边框 + 黑半透底
        sectionRoot.addChild(close);

        int contentX = x + 6;
        int contentW = w - 12;
        int cy = y + VACANCY_WINDOW_HEADER_H;
        if (impeachment) {
            int y2 = cy;
            addGovernanceVoteButton(sectionRoot, state, state.commander, "原指挥官",
                contentX, y2, contentW, GovernanceActionPacket.Action.VOTE_IMPEACHMENT);
            y2 += 18;
            addGovernanceVoteButton(sectionRoot, state, state.challenger, "挑战者",
                contentX, y2, contentW, GovernanceActionPacket.Action.VOTE_IMPEACHMENT);
        } else if (volunteerPhase) {
            EspButton volunteer = new EspButton(contentX, cy, contentW, BTN_H, "\u00a7a志愿补位",
                () -> NetworkManager.sendGovernanceAction(
                    GovernanceActionPacket.Action.VOLUNTEER_VACANCY, null));
            volunteer.setTextScale(UI_TEXT_SCALE);
            volunteer.setPlainBlack();   // 需求 6：原"有边框、没底色" → 无边框 + 黑半透底
            sectionRoot.addChild(volunteer);
            cy += BTN_H + 3;
            if (!state.volunteers.isEmpty()) {
                String names = state.volunteers.stream()
                    .map(MatchScoreboardScreen::nameFor)
                    .reduce((a, b) -> a + ", " + b).orElse("");
                sectionRoot.addChild(new PlainText(contentX, cy,
                    EspetroAuiWidgets.trimToWidth("\u00a77已志愿: " + names,
                        Math.max(8, (int) (contentW / UI_TEXT_SCALE))),
                    UiTheme.TEXT_SECOND));
            }
        } else {
            int y2 = cy;
            for (UUID volunteer : state.volunteers) {
                addGovernanceVoteButton(sectionRoot, state, volunteer, "志愿者",
                    contentX, y2, contentW, GovernanceActionPacket.Action.VOTE_VACANCY);
                y2 += 18;
                if (y2 + 16 > y + h - 4) break;
            }
        }
    }

    private void addGovernanceVoteButton(GuiElement sectionRoot,
                                         GovernanceStatePacket.TeamState state,
                                         UUID candidate, String prefix,
                                         int x, int y, int width,
                                         GovernanceActionPacket.Action action) {
        if (candidate == null) return;
        EspButton button = new EspButton(x, y, Math.max(80, width), BTN_H,
            buildVoteButtonLabel(state, candidate, prefix),
            () -> NetworkManager.sendGovernanceAction(action, candidate));
        button.setTextScale(UI_TEXT_SCALE);
        button.setPlainBlack();   // 需求 6：原"有边框、没底色" → 无边框 + 黑半透底
        sectionRoot.addChild(button);
        governanceVoteButtons.put(candidate.toString(), button);
    }

    private GovernanceStatePacket.TeamState activeGovernance() {
        GovernanceStatePacket.TeamState cached = ClientGovernanceState.forTeam(team);
        if (cached != null) {
            return cached;
        }
        for (GovernanceStatePacket.TeamState state : governanceState.teams) {
            if (team.equals(state.team)) return state;
        }
        return null;
    }

    private String buildDeployTitle() {
        return "部署点";
    }

    private String formatTime(int seconds) {
        int safeSeconds = Math.max(0, seconds);
        return safeSeconds > 60
            ? (safeSeconds / 60) + ":" + String.format("%02d", safeSeconds % 60)
            : safeSeconds + "s";
    }

    private void refreshTitleTimer() {
        if (statusTimerText == null) return;

        String teamColor = EspetroAuiWidgets.teamPrefix(team);
        GamePhase phase = ClientGameState.getCurrentPhase();

        // 左上角阶段名
        String phaseName = switch (phase) {
            case WAITING_FOR_PLAYERS -> "\u00a76\u00a7l等待";
            case LOBBY -> "\u00a76\u00a7l主城等待";
            case MAP_VOTE -> "\u00a76\u00a7l地图投票";
            case MAP_REVEAL -> "\u00a76\u00a7l地图揭晓";
            case MAP_LOADING -> "\u00a76\u00a7l地图加载";
            case TEAM_SELECT -> "\u00a76\u00a7l选边";
            case TEAM_ASSIGN_SHOW -> "\u00a76\u00a7l队伍分配";
            case COMMANDER_VOTE, ATTACK_COMMANDER_VOTE, DEFEND_COMMANDER_VOTE -> "\u00a76\u00a7l指挥官投票";
            case ATTACK_FACTION_SELECT, DEFEND_FACTION_SELECT -> "\u00a76\u00a7l编制选择";
            case FACTION_LOCK_REVEAL -> "\u00a76\u00a7l编制指定";
            case FACTION_REVEAL -> "\u00a76\u00a7l编制揭示";
            case DEPLOYING -> "\u00a76\u00a7l部署阶段";
            case BATTLE -> "\u00a76\u00a7l战斗阶段";
            case ROUND_END -> "\u00a76\u00a7l结算";
            case CLEANUP -> "\u00a76\u00a7l清理";
        };
        String objectiveMode = ClientGameState.getObjectiveMode();
        String modePart = objectiveMode != null
            && (phase == GamePhase.DEPLOYING || phase == GamePhase.BATTLE)
            ? " \u00a78· \u00a7e" + objectiveMode
            : "";
        phaseTitleText.setText(EspetroAuiWidgets.trimToWidth(factionName,
            Math.max(40, this.width / 2 - 42)));

        // 右上角倒计时
        int battleRemaining = ClientGameState.getBattleTimeRemaining();
        String timer;
        if (devPreview != null) {
            timer = "21:48";
        } else if (phase == GamePhase.BATTLE && battleRemaining >= 0) {
            timer = formatTime(battleRemaining);
        } else if (deployTimeRemaining >= 0) {
            timer = formatTime(deployTimeRemaining);
        } else {
            timer = "";
        }
        statusTimerText.setText(timer);
        int timerWidth = Math.round(
            Minecraft.getInstance().font.width(timer) * UI_TEXT_SCALE);

        // 兵力贴在时间正下方
        if (troopCountText != null) {
            updateTroopLabel(TroopCountOverlay.getDisplayLine());
        }
    }

    /** 本地玩家是否已有职业（由服务端按接收玩家独立同步）。 */
    private boolean hasLocalPlayerSelectedClass() {
        return selectedClassId != null;
    }

    private void refreshDeployButtonStates() {
        if (!waitingForDeploySelection) {
            clearPendingDeploySelection();
        }
        boolean hasClass = hasLocalPlayerSelectedClass();
        for (EspButton button : deployButtons) {
            String command = deployButtonCommands.get(button);
            boolean ready = isDeployButtonSelectable(command);
            button.setEnabled(waitingForDeploySelection && ready && hasClass);
            String position = deployButtonPositions.get(button);
            // 选中的重生点：保持黑底，只叠一层很淡的白，避免整块变亮抢视线
            button.setSelected(pendingDeployPosition != null
                && pendingDeployPosition.equals(position),
                UiTheme.withAlpha(UiTheme.TEXTURE_WHITE, 0x5C), true);
            if (waitingForDeploySelection && ready && !hasClass) {
                button.setDisabledAction(() ->
                    EspetroTipNotifier.showDenial("未选择职业", "请先选择职业，再选择部署点。"));
            } else {
                button.setDisabledAction(null);
            }
        }
        refreshDeployButtonLabels();
        if (outpostRedeployButton != null) {
            outpostRedeployButton.setLabel(buildRedeployLabel());
            outpostRedeployButton.setEnabled(
                !waitingForDeploySelection && getRedeployCooldownRemaining() == 0);
        }
    }

    /**
     * HAB 仅在状态为「可部署」时可点；原部署点 / 前哨 / Rally 在等待部署时均可点。
     * 有 habAvailableAtEpochMs 时，用客户端本地时间戳判断是否已激活。
     */
    private boolean isDeployButtonSelectable(String command) {
        if (command == null || !command.startsWith("bastion select ")) {
            return true;
        }
        String idText = command.substring("bastion select ".length()).trim();
        try {
            java.util.UUID id = java.util.UUID.fromString(idText);
            for (UnifiedDeployScreenPacket.BastionItem item : bastions) {
                if (item == null || item.id == null || !item.id.equals(id)) {
                    continue;
                }
                if (item.isRally()) {
                    return true;
                }
                if (item.habAvailableAtEpochMs > 0L) {
                    return item.habAvailableAtEpochMs <= System.currentTimeMillis();
                }
                return "HAB 可部署".equals(item.status);
            }
        } catch (IllegalArgumentException ignored) {
        }
        return true;
    }

    private void refreshDeployButtonLabels() {
        for (EspButton button : deployButtons) {
            String baseLabel = deployButtonBaseLabels.get(button);
            if (baseLabel == null) {
                continue;
            }
            String liveBase = buildLiveDeployBaseLabel(button, baseLabel);
            // 保持 base 与当前波次一致，避免选中态刷新时退回旧秒数。
            if (deployButtonNextWaveAt.containsKey(button)) {
                deployButtonBaseLabels.put(button, liveBase);
            }
            button.setLabel(buildDeployButtonLabel(
                liveBase,
                deployButtonPositions.get(button),
                deployButtonCommands.get(button)
            ));
        }
    }

    private String buildDeployButtonLabel(String baseLabel, String positionText, String command) {
        if (!isPendingDeploySelection(positionText, command)) {
            return baseLabel;
        }

        String suffix = " \u00a7a\u25b6";
        int coordinateStart = baseLabel.indexOf(" \u00a77(");
        if (coordinateStart >= 0) {
            return baseLabel.substring(0, coordinateStart) + suffix + baseLabel.substring(coordinateStart);
        }
        return baseLabel + suffix;
    }

    private static final int MAP_INFO_SURFACE = 0xEC19201D;
    private static final int MAP_TOOL_SIZE = 18;
    private static final String[] MAP_TOOL_ICONS = {"info", "vehicles", "legend", "tickets", "settings"};
    private static final String[] MAP_TOOL_TITLES = {"地图信息", "载具信息", "图例", "兵力价值", "地图设置"};
    private static final String[] MAP_SETTING_ICONS = {"spawn", "fob", "supply", "roles", "grid", "links", "scale"};
    private static final String[] MAP_SETTING_TITLES = {"重生点显示", "FOB 半径显示", "前哨补给资源显示",
        "玩家兵种可见", "网格可见度", "据点连线可见度", "地图图标缩放比例"};
    private static final double[] LIVE_MAP_SETTING_VALUES = {1, 1, 1, 1, 1, 1, 1};
    private double[] MAP_SETTING_VALUES = LIVE_MAP_SETTING_VALUES;
    private int activeMapTool = -1;
    private int activeMapSlider = -1;
    private boolean draggingMapSlider;

    private String deploymentGridAddress(String position) {
        if (devPreview != null) return devPreview.gridAddress(position);
        double[] coords = parseDeploymentCoordinates(position);
        String address = coords == null ? "" : HcrTacticalMapBridge.gridAddress(coords[0], coords[1]);
        return address.isBlank() ? "—" : address;
    }

    private static void drawPanelIcon(GuiGraphics graphics, String name, int x, int y, int size) {
        graphics.blit(ResourceLocation.fromNamespaceAndPath("espetro", "textures/gui/tactical/" + name + ".png"),
            x, y, size, size, 0, 0, size, size, size, size);
    }

    private boolean clickMapTools(int mx, int my) {
        int right = mapX + mapW - 3;
        int bottom = mapY + mapH - 3;
        int top = bottom - MAP_TOOL_SIZE;
        int toolbarLeft = right - MAP_TOOL_ICONS.length * MAP_TOOL_SIZE;
        if (inside(mx, my, toolbarLeft, top, right - toolbarLeft, MAP_TOOL_SIZE)) {
            int tool = (mx - toolbarLeft) / MAP_TOOL_SIZE;
            boolean wasActive = activeMapTool == tool || tool == 1 && hasVehicleInfoPopup();
            closeVehicleInfoPopup();
            activeMapTool = wasActive ? -1 : tool;
            activeMapSlider = -1;
            if (tool == 1 && !wasActive) toggleVehicleInfoPopup();
            return true;
        }
        int settingsX = right - MAP_TOOL_SIZE;
        if (activeMapTool == 4 && mx >= settingsX && mx < right && my < top) {
            int index = (top - 1 - my) / MAP_TOOL_SIZE;
            if (index < MAP_SETTING_ICONS.length) {
                if (index < 4) {
                    MAP_SETTING_VALUES[index] = 1 - MAP_SETTING_VALUES[index];
                    if (devPreview == null) HcrTacticalMapBridge.setDisplayOption(index, MAP_SETTING_VALUES[index]);
                } else {
                    activeMapSlider = activeMapSlider == index ? -1 : index;
                }
                return true;
            }
        }
        if (activeMapTool == 4 && activeMapSlider >= 4) {
            int y = top - (activeMapSlider + 1) * MAP_TOOL_SIZE;
            if (inside(mx, my, settingsX - 144, y, 144, MAP_TOOL_SIZE)) {
                draggingMapSlider = true;
                updateMapSlider(mx);
                return true;
            }
        }
        return false;
    }

    private void updateMapSlider(double mouseX) {
        int track = mapX + mapW - 3 - MAP_TOOL_SIZE - 68;
        double fraction = Math.max(0, Math.min(1, (mouseX - track) / 45.0));
        double value = activeMapSlider == 6 ? 0.5 + fraction * 1.5 : fraction;
        MAP_SETTING_VALUES[activeMapSlider] = value;
        if (devPreview == null) HcrTacticalMapBridge.setDisplayOption(activeMapSlider, value);
    }

    public boolean blocksTacticalMapInput(double mx, double my) {
        if (draggingMapSlider) return true;
        int right = mapX + mapW - 3;
        int top = mapY + mapH - 3 - MAP_TOOL_SIZE;
        int x = (int) mx;
        int y = (int) my;
        if (inside(x, y, right - MAP_TOOL_ICONS.length * MAP_TOOL_SIZE, top,
                MAP_TOOL_ICONS.length * MAP_TOOL_SIZE, MAP_TOOL_SIZE)) return true;
        if (activeMapTool == 4) {
            int settingsX = right - MAP_TOOL_SIZE;
            if (inside(x, y, settingsX, top - 7 * MAP_TOOL_SIZE, MAP_TOOL_SIZE, 7 * MAP_TOOL_SIZE)) return true;
            return activeMapSlider >= 4 && inside(x, y, settingsX - 144,
                top - (activeMapSlider + 1) * MAP_TOOL_SIZE, 144, MAP_TOOL_SIZE);
        }
        if (activeMapTool == 0 || activeMapTool == 2 || activeMapTool == 3) {
            int rows = activeMapTool == 2 ? 5 : 4;
            return inside(x, y, Math.max(mapX, right - 156), top - rows * 15 - 25,
                Math.min(156, right - mapX), rows * 15 + 25);
        }
        return hasVehicleInfoPopup() && vehicleInfoScrollList != null
            && inside(x, y, vehicleInfoScrollList.getX(), vehicleInfoScrollList.getY(),
                vehicleInfoScrollList.getWidth(), vehicleInfoScrollList.getHeight());
    }

    private void renderMapTools(GuiGraphics g, int mx, int my) {
        if (!shouldRenderTacticalMap()) return;
        int right = mapX + mapW - 3;
        int top = mapY + mapH - 3 - MAP_TOOL_SIZE;
        int x = right - MAP_TOOL_ICONS.length * MAP_TOOL_SIZE;
        String tooltip = null;
        for (int i = 0; i < MAP_TOOL_ICONS.length; i++) {
            int bx = x + i * MAP_TOOL_SIZE;
            boolean hover = inside(mx, my, bx, top, MAP_TOOL_SIZE, MAP_TOOL_SIZE);
            g.fill(bx, top, bx + MAP_TOOL_SIZE, top + MAP_TOOL_SIZE,
                activeMapTool == i ? 0x70C79C43 : hover ? 0xC03B4240 : 0x90131917);
            if (i == 0) g.drawCenteredString(Minecraft.getInstance().font, "★", bx + 9, top + 5, UiTheme.TEXT);
            else drawPanelIcon(g, MAP_TOOL_ICONS[i], bx + 3, top + 3, 12);
            if (hover) tooltip = MAP_TOOL_TITLES[i];
        }
        if (activeMapTool == 4) {
            int settingsX = right - MAP_TOOL_SIZE;
            for (int i = 0; i < MAP_SETTING_ICONS.length; i++) {
                int y = top - (i + 1) * MAP_TOOL_SIZE;
                boolean hover = inside(mx, my, settingsX, y, MAP_TOOL_SIZE, MAP_TOOL_SIZE);
                g.fill(settingsX, y, right, y + MAP_TOOL_SIZE,
                    i < 4 && MAP_SETTING_VALUES[i] > 0 ? 0x70C79C43 : hover ? 0xC03B4240 : 0x90131917);
                drawPanelIcon(g, MAP_SETTING_ICONS[i], settingsX + 3, y + 3, 12);
                if (hover) tooltip = MAP_SETTING_TITLES[i];
                if (activeMapSlider == i) {
                    double value = MAP_SETTING_VALUES[i];
                    double ratio = i == 6 ? (value - 0.5) / 1.5 : value;
                    g.fill(settingsX - 144, y, settingsX, y + MAP_TOOL_SIZE, 0xE018201D);
                    drawScaledString(g, MAP_SETTING_TITLES[i], settingsX - 140, y + 5, UiTheme.TEXT, 0.7f);
                    g.fill(settingsX - 68, y + 8, settingsX - 23, y + 10, 0xFF808984);
                    int handle = settingsX - 68 + (int) Math.round(ratio * 45);
                    g.fill(handle - 1, y + 5, handle + 2, y + 13, UiTheme.TEXT);
                    drawScaledString(g, String.format(java.util.Locale.ROOT, "%.1f", value),
                        settingsX - 20, y + 5, UiTheme.TEXT, 0.7f);
                }
            }
        } else if (activeMapTool == 0 || activeMapTool == 2 || activeMapTool == 3) {
            renderMapToolInfo(g, right, top);
        }
        if (tooltip != null) g.renderTooltip(Minecraft.getInstance().font, Component.literal(tooltip), mx, my - 12);
    }

    private static final int VARIANT_BUTTON_H = 13;
    private static final int INVENTORY_COLUMNS = 9;

    private UnifiedDeployScreenPacket.ClassInfo detailsClass() {
        String wanted = pendingClassId == null ? selectedClassId : pendingClassId;
        return classes.stream().filter(role -> Objects.equals(role.classId, wanted)).findFirst().orElse(null);
    }

    private String preferredVariantId(UnifiedDeployScreenPacket.ClassInfo role) {
        if (isSelectedClass(role) && selectedVariantId != null && !selectedVariantId.isBlank()) {
            return selectedVariantId;
        }
        return resolveDefaultVariantId(role);
    }

    private int variantColumns() {
        return Math.max(1, classAreaW / 33);
    }

    private int variantRows(UnifiedDeployScreenPacket.ClassInfo role) {
        return role == null ? 1 : Math.max(1, (role.variants.size() + variantColumns() - 1) / variantColumns());
    }

    private int variantButtonY() {
        return classAreaY + classAreaH + 11;
    }

    private int inventoryTitleY(UnifiedDeployScreenPacket.ClassInfo role) {
        return variantButtonY() + variantRows(role) * VARIANT_BUTTON_H + 2;
    }

    private int inventorySlotSize() {
        return Math.max(1, Math.min(16, classAreaW / INVENTORY_COLUMNS));
    }

    private int inventoryVisibleRows() {
        int compactY = inventoryTitleY(detailsClass()) + 13 + inventorySlotSize();
        return 1 + Math.max(0, (deployAreaY - compactY) / inventorySlotSize());
    }

    private int variantAt(UnifiedDeployScreenPacket.ClassInfo role, int x, int y) {
        if (role == null || deploySectionRoot == null) return -1;
        int width = classAreaW / variantColumns();
        int top = variantButtonY();
        if (!inside(x, y, classAreaX, top, width * variantColumns(), variantRows(role) * VARIANT_BUTTON_H)) return -1;
        int index = (y - top) / VARIANT_BUTTON_H * variantColumns() + (x - classAreaX) / width;
        return index < role.variants.size() ? index : -1;
    }

    private boolean availableVariant(UnifiedDeployScreenPacket.ClassInfo role, UnifiedDeployScreenPacket.VariantInfo variant) {
        if (isSelectedClass(role) && Objects.equals(selectedVariantId, variant.variantId)) return true;
        if (isClassButtonDisabled(role)) return false;
        if (freeUnlockMode) return true;
        int count = variantCounts.getOrDefault(role.classId, Collections.emptyMap())
            .getOrDefault(variant.variantId, variant.currentCount);
        return !role.strictCount || count < variant.maxPlayers;
    }

    private UnifiedDeployScreenPacket.LoadoutPreview selectedLoadout(UnifiedDeployScreenPacket.ClassInfo role) {
        if (role == null || role.variants.isEmpty()) return null;
        return role.variants.stream().filter(v -> Objects.equals(v.variantId, preferredVariantId(role)))
            .findFirst().orElse(role.variants.get(0)).preview;
    }

    private List<net.minecraft.world.item.ItemStack> previewItems(UnifiedDeployScreenPacket.LoadoutPreview loadout) {
        if (loadout == null) return List.of();
        List<net.minecraft.world.item.ItemStack> items = new ArrayList<>();
        for (var stack : List.of(loadout.mainHand, loadout.offHand)) {
            if (!stack.isEmpty()) items.add(stack);
        }
        items.addAll(loadout.inventory);
        return items;
    }

    private boolean clickVariantDetails(int mx, int my) {
        var role = detailsClass();
        if (deploySectionRoot == null) return false;
        int index = variantAt(role, mx, my);
        if (index >= 0) {
            var variant = role.variants.get(index);
            if (availableVariant(role, variant)) {
                submittedClassId = role.classId;
                submittedVariantId = variant.variantId;
                if (devPreview != null) updateSelectedClass(role.classId, variant.variantId);
                else ClassSelectionGui.selectClass(factionId, role.classId, variant.variantId);
            } else {
                EspetroTipNotifier.showDenial("无法选择变体", "该变体当前不可用");
            }
            return true;
        }
        if (previewItems(selectedLoadout(role)).size() > INVENTORY_COLUMNS
            && inside(mx, my, classAreaX + classAreaW - 28, inventoryTitleY(role), 28, 10)) {
            inventoryExpanded = !inventoryExpanded;
            inventoryScroll = 0;
            computeRegions();
            rebuildDeploySection();
            return true;
        }
        return false;
    }

    private net.minecraft.world.item.ItemStack renderLoadoutDetails(GuiGraphics g,
            UnifiedDeployScreenPacket.LoadoutPreview hovered, int mouseX, int mouseY) {
        var hoveredStack = net.minecraft.world.item.ItemStack.EMPTY;
        var role = detailsClass();
        drawScaledString(g, "职业变体", classAreaX, classAreaY + classAreaH + 1, UiTheme.TEXT, .8f);
        if (role != null) {
            int width = classAreaW / variantColumns();
            for (int i = 0; i < role.variants.size(); i++) {
                var variant = role.variants.get(i);
                int x = classAreaX + i % variantColumns() * width;
                int y = variantButtonY() + i / variantColumns() * VARIANT_BUTTON_H;
                boolean selected = isSelectedClass(role) && Objects.equals(selectedVariantId, variant.variantId);
                int fill = selected ? classBgSelectedColor()
                    : availableVariant(role, variant) ? UiTheme.CONTROL_NORMAL : UiTheme.ATTACK_SOFT;
                g.fill(x, y, x + width - 1, y + VARIANT_BUTTON_H - 1, fill);
                drawScaledString(g, EspetroAuiWidgets.trimToWidth(variant.name, (int) ((width - 4) / .72)),
                    x + 2, y + 3, UiTheme.TEXT, .72f);
            }
        }
        int titleY = inventoryTitleY(role);
        drawScaledString(g, "物品栏预览", classAreaX, titleY, UiTheme.TEXT, .8f);
        var items = previewItems(hovered == null ? selectedLoadout(role) : hovered);
        if (previewItems(selectedLoadout(role)).size() > INVENTORY_COLUMNS) {
            int x = classAreaX + classAreaW - 28;
            g.fill(x, titleY - 1, x + 28, titleY + 9, UiTheme.CONTROL_NORMAL);
            drawScaledString(g, inventoryExpanded ? "收起" : "展开", x + 4, titleY, UiTheme.TEXT, .8f);
        }
        int slot = inventorySlotSize();
        int shown = INVENTORY_COLUMNS * inventoryVisibleRows();
        int offset = Math.min(inventoryScroll, maxInventoryScroll(items.size()));
        for (int i = 0; i < shown; i++) {
            int x = classAreaX + i % INVENTORY_COLUMNS * slot;
            int y = titleY + 10 + i / INVENTORY_COLUMNS * slot;
            g.fill(x, y, x + slot - 1, y + slot - 1, UiTheme.CONTROL_NORMAL);
            if (i + offset >= items.size()) continue;
            var stack = items.get(i + offset);
            if (inside(mouseX, mouseY, x, y, slot, slot)) hoveredStack = stack;
            g.pose().pushPose();
            g.pose().translate(x + 1, y + 1, 0);
            float scale = Math.max(1, slot - 2) / 16f;
            g.pose().scale(scale, scale, 1);
            g.renderItem(stack, 0, 0);
            g.renderItemDecorations(Minecraft.getInstance().font, stack, 0, 0);
            g.pose().popPose();
        }
        return hoveredStack;
    }

    private int maxInventoryScroll(int size) {
        int rows = (size + INVENTORY_COLUMNS - 1) / INVENTORY_COLUMNS;
        return Math.max(0, rows - inventoryVisibleRows()) * INVENTORY_COLUMNS;
    }

    private void renderMapToolInfo(GuiGraphics g, int right, int bottom) {
        String[] lines = switch (activeMapTool) {
            case 0 -> {
                var radius = org.espetro.logistics.LogisticsConfig.get();
                yield new String[] {String.valueOf(ClientGameState.getCurrentMapLabel()),
                    ClientGameState.getObjectiveMode() + "  ·  " + EspetroAuiWidgets.teamName(team),
                    "FOB 排除半径  " + Math.round(radius.radioExclusionRadius) + " 格",
                    "FOB 施工半径  " + Math.round(radius.radioBuildRadius) + " 格"};
            }
            case 2 -> new String[] {"主基地", "小队集结点", "前哨基地 / 兵站", "友军载具", "玩家职业"};
            default -> {
                var role = detailsClass();
                int infantry = role == null ? 1 : role.troopValue;
                int commander = infantry + org.espetro.config.GameConfig.getCommanderDeathPenalty();
                int fob = org.espetro.bastion.BastionManager.getInstance().getDestroyTroopPenalty();
                yield new String[] {EspetroAuiWidgets.teamName(team) + "  ·  " + ClientGameState.getObjectiveMode(),
                    "当前职业阵亡  −" + infantry, "指挥官额外阵亡扣分  −" + (commander - infantry),
                    "前哨摧毁  −" + fob};
            }
        };
        int x = Math.max(mapX, right - 156);
        int y = bottom - lines.length * 15 - 25;
        g.fill(x, y, right, bottom - 2, MAP_INFO_SURFACE);
        g.drawString(Minecraft.getInstance().font, MAP_TOOL_TITLES[activeMapTool], x + 8, y + 6, UiTheme.TEXT);
        for (int i = 0; i < lines.length; i++) {
            int rowY = y + 21 + i * 15;
            if (activeMapTool == 2) {
                String[] textures = {"mainspawn", "rally", "hab", "truck", "soldier"};
                g.blit(ResourceLocation.fromNamespaceAndPath("espoints", "textures/gui/map/" + textures[i] + ".png"),
                    x + 8, rowY - 1, 10, 10, 0, 0, 10, 10, 10, 10);
            }
            g.drawString(Minecraft.getInstance().font, lines[i], x + (activeMapTool == 2 ? 24 : 8), rowY, UiTheme.TEXT);
        }
    }

    // ==================== 渲染 ====================

    @Override
    protected void renderBeforeMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // The common Aui host has already drawn the blurred backdrop.
        if (waitingForDeploySelection) {
            String mapFolder = devPreview == null ? ClientGameState.getCurrentMapFolder() : TacticalPanelDevPreview.MAP_NAME;
            CurrentMapBackgroundRenderer.render(graphics, this.width, this.height, mapFolder);
        }
        computeRegions();
        updatePreviewTarget(mouseX, mouseY);
        // 已部署下来（不再等待部署选择）时面板转为浮在画面上的薄卡，仍保证白字可读。
        // 各栏底色统一为"黑色半透明"平涂，透出后面的世界色块。
        int leftBg = UiTheme.CONTROL_NORMAL;
        int centerBg = waitingForDeploySelection ? UiTheme.CONTROL_NORMAL : UiTheme.TRANSPARENT;
        int chromeBg = UiTheme.CONTROL_NORMAL;
        int footerBg = panelMapFooterBgColor();
        if (deploySectionRoot != null) deploySectionRoot.setVisible(getActivePreview() == null);
        if (shouldRenderTacticalMap()) {
            renderTacticalMap(graphics, partialTick);
        } else {
            // 旧式治理覆盖层（弹劾投票等）整块盖住地图时不再绘制地图。
            int viewportH = Math.max(1, mapH - MAP_FOOTER_H);
            if (UiTheme.visible(footerBg)) {
                UiPaint.roundRect(graphics, mapX, mapY, mapW, viewportH,
                    UiTheme.RADIUS_CARD, footerBg);
            }
        }
        // 地图/预览可能改动全局 RenderSystem；复位后再画 MUtil 树，避免左栏整页闪。
        resetGuiRenderState(graphics);
        // Map/model drawing completes before the single foreground glass tint.
        if (UiTheme.visible(leftBg)) {
            UiPaint.glassPanel(graphics, leftX, leftY, leftW, leftH, leftBg);
        }
        if (UiTheme.visible(centerBg)) {
            UiPaint.glassPanel(graphics, centerX, centerY, centerW, centerH, centerBg);
        }
        if (UiTheme.visible(chromeBg)) {
            UiPaint.glassPanel(graphics, 3, 2, Math.max(1, this.width - 6), TITLE_H - 2, chromeBg);
        }
        renderStaticDividers(graphics);
        HcrTacticalMapBridge.drawFactionFlag(graphics, factionFlag, 7, 3, 22, TITLE_H - 6);
        drawPanelIcon(graphics, "ticket", this.width / 2 - 6, 7, 6);
        drawPanelIcon(graphics, "clock", this.width / 2 - 6, 16, 6);
        String mode = devPreview == null ? ClientGameState.getObjectiveMode() : "AAS";
        // 右上角标题：优先地图显示名（如「萧风谷」），缺失时回退地图目录名。
        String map = devPreview == null
            ? ClientGameState.getCurrentMapLabel() : TacticalPanelDevPreview.MAP_NAME;
        if (map != null) graphics.drawString(Minecraft.getInstance().font, map,
            Math.max(this.width / 2 + 34, this.width - Minecraft.getInstance().font.width(map) - 8),
            6, UiTheme.TEXT, false);
        if (mode != null) graphics.drawString(Minecraft.getInstance().font, mode,
            this.width - Minecraft.getInstance().font.width(mode) - 8, 16, UiTheme.TEXT_THIRD, false);
    }

    /**
     * 战术地图是否照常渲染：治理空闲，或指挥官空缺/志愿类治理已改为右侧小窗
     * （不再整块盖住地图）时地图继续显示；仅旧式覆盖层（弹劾投票等）盖住地图时省略。
     */
    private boolean shouldRenderTacticalMap() {
        if (devPreview != null) return true;
        GovernanceStatePacket.TeamState state = activeGovernance();
        if (state == null || "IDLE".equals(state.state)) {
            return true;
        }
        return "VACANCY_VOLUNTEER".equals(state.state)
            || "VACANCY_VOTE".equals(state.state);
    }

    /**
     * 仅依赖当前窗口布局的装饰线。它们与阵营强调条同属稳定背景层，
     * 不加入任何会因网络数据更新而清空、替换的 MUtil 区域容器。
     */
    private void renderStaticDividers(GuiGraphics graphics) {
        UiPaint.hairline(graphics, 4, TITLE_H, Math.max(1, this.width - 8), staticDividerColor());

        int dividerBottom = Math.max(TITLE_H + 2, this.height - 2);
        UiPaint.dividerV(graphics, leftX + leftW, TITLE_H + 2,
            Math.max(1, dividerBottom - (TITLE_H + 2)));
        // 中栏隐藏（已部署战局内）时没有列间分隔线可画。
        if (centerW > 0) {
            UiPaint.dividerV(graphics, centerX + centerW, TITLE_H + 2,
                Math.max(1, dividerBottom - (TITLE_H + 2)));

        }

    }

    private static void resetGuiRenderState(GuiGraphics graphics) {
        graphics.flush();
        graphics.setColor(1f, 1f, 1f, 1f);
        com.mojang.blaze3d.systems.RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        com.mojang.blaze3d.systems.RenderSystem.disableDepthTest();
        com.mojang.blaze3d.systems.RenderSystem.depthMask(true);
        com.mojang.blaze3d.systems.RenderSystem.disableCull();
    }

    @Override
    protected void renderAfterMenu(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        computeRegions();

        // 在 GUI 元素树绘制完成后解析悬停目标，此时 EspButton.hovered 已被更新。
        updatePreviewTarget(mouseX, mouseY);
        var preview = getActivePreview();
        var hoveredStack = net.minecraft.world.item.ItemStack.EMPTY;
        if (deploySectionRoot != null) {
            hoveredStack = renderLoadoutDetails(graphics, preview, mouseX, mouseY);
            if (preview != null) renderClassPreview(graphics, preview, mouseX, mouseY);
        }
        renderMapTools(graphics, mouseX, mouseY);

        renderClassTooltip(graphics, mouseX, mouseY);
        renderSquadDrag(graphics, mouseX, mouseY);
        if (!hoveredStack.isEmpty() && !hasSquadConfirm() && !hasVehicleInfoPopup()) {
            graphics.renderTooltip(Minecraft.getInstance().font, hoveredStack, mouseX, mouseY);
        }
    }

    private void renderTacticalMap(GuiGraphics graphics, float partialTick) {
        int viewportH = mapViewportHeight();
        if (devPreview != null) {
            devPreview.drawMap(graphics, mapX, mapY, mapW, viewportH, MAP_SETTING_VALUES[4]);
            return;
        }
        // 实心底再画地图（每帧），避免限频导致地图空白闪烁。
        renderMapViewportBackground(graphics, viewportH);
        graphics.flush();
        HcrTacticalMapBridge.renderEmbeddedMap(
            graphics,
            mapX,
            mapY,
            mapW,
            viewportH,
            partialTick
        );
        resetGuiRenderState(graphics);
    }

    /**
     * 在右侧地图区域绘制人物预览，替代战术地图。
     * 使用 scissor 限制模型只能在 mapX/mapY/mapW/mapH 范围内显示。
     */
    private void renderClassPreview(GuiGraphics graphics,
                                    UnifiedDeployScreenPacket.LoadoutPreview preview,
                                    int mouseX, int mouseY) {
        previewRenderer.update(preview);
        if (!previewRenderer.isReady()) {
            if (devPreview != null) devPreview.drawEquipment(graphics, preview, deployAreaX, deployAreaY, deployAreaW, deployAreaH);
            return;
        }
        int viewportH = Math.max(1, deployAreaH);
        int centerX = deployAreaX + deployAreaW / 2;
        int centerY = deployAreaY + viewportH * 4 / 5;
        int scale = Math.max(8, Math.min(deployAreaW, viewportH) / 3);
        // 注意符号必须与原版 InventoryScreen 保持一致：
        //   原版调用为 (leftPos + 51) - xMouse 与 (topPos + 75 - 10) - yMouse，
        //   即 center - mouse（减法）。若写成 mouse - center，人物朝向会左右反转。
        float mouseDeltaX = (float) (centerX - mouseX);
        float mouseDeltaY = (float) (centerY - mouseY);

        graphics.enableScissor(deployAreaX, deployAreaY, deployAreaX + deployAreaW, deployAreaY + viewportH);
        try {
            previewRenderer.render(graphics, centerX, centerY, scale, mouseDeltaX, mouseDeltaY);
        } finally {
            graphics.disableScissor();
        }
        resetGuiRenderState(graphics);
    }

    private int mapViewportHeight() {
        return Math.max(1, mapH);
    }

    private void renderMapViewportBackground(GuiGraphics graphics, int viewportH) {
        UiPaint.roundRect(graphics, mapX, mapY, mapW, viewportH,
            UiTheme.RADIUS_CARD, panelMapFooterBgColor());
    }

    /**
     * 解析当前鼠标悬停的预览目标，更新 activePreview* 状态。
     * <p>
     * 解析规则：
     * <ol>
     *   <li>有变体弹窗时：鼠标在变体行上 → 显示该变体；其他位置（标题、空白、关闭按钮）
     *       → 显示父职业的 default 或首个变体预览。</li>
     *   <li>无弹窗时：鼠标悬停任意职业按钮 → 显示该职业的 default 或首个变体预览。
     *       不检查按钮 isEnabled()，禁用按钮也可预览。</li>
     *   <li>鼠标离开所有目标后：进入宽限时间（约 100ms）；宽限期内进入新目标立即更新；
     *       宽限期结束后清除预览，恢复战术地图。</li>
     * </ol>
     */
    private void updatePreviewTarget(int mouseX, int mouseY) {
        activePreviewClassIndex = -1;
        activePreviewVariantId = null;
        var role = detailsClass();
        int variantIndex = variantAt(role, mouseX, mouseY);
        if (variantIndex >= 0) {
            activePreviewClassIndex = classes.indexOf(role);
            activePreviewVariantId = role.variants.get(variantIndex).variantId;
            return;
        }
        int index = hoveredClassIndex(mouseX, mouseY);
        if (index >= 0) {
            activePreviewClassIndex = index;
            activePreviewVariantId = preferredVariantId(classes.get(index));
        }
    }

    private int hoveredClassIndex(int mouseX, int mouseY) {
        if (classScrollList == null || !inside(mouseX, mouseY, classScrollList.getX(), classScrollList.getY(),
                classScrollList.getWidth(), classScrollList.getHeight())) return -1;
        for (EspButton button : classButtons) {
            if (!inside(mouseX, mouseY, classScrollList.getX() + button.getX(),
                    classScrollList.getY() + button.getY() - (int) classScrollList.getOffset(),
                    button.getWidth(), button.getHeight())) continue;
            Integer index = classButtonToClassIndex.get(button);
            if (index != null && index >= 0 && index < classes.size()) return index;
        }
        return -1;
    }

    /**
     * 解析职业的默认变体 ID：优先 variantId=="default"，否则取第一个变体。
     * 没有任何变体时返回 null（仍可显示裸体人物模型）。
     */
    private String resolveDefaultVariantId(UnifiedDeployScreenPacket.ClassInfo cls) {
        if (cls.variants.isEmpty()) return null;
        for (UnifiedDeployScreenPacket.VariantInfo v : cls.variants) {
            if ("default".equals(v.variantId)) return v.variantId;
        }
        return cls.variants.get(0).variantId;
    }

    /**
     * 返回当前应显示的预览数据；返回 null 表示应恢复战术地图。
     * <p>
     * 处理以下情况：
     * <ul>
     *   <li>当前 class index 越界（例如数据刷新后职业消失）→ 返回 null，恢复地图。</li>
     *   <li>当前 variantId 不存在 → 退回父职业默认/首个变体；若父职业也无变体，
     *       返回空预览（仍显示裸体人物）。</li>
     *   <li>宽限时间已过 → 返回 null，恢复地图。</li>
     * </ul>
     */
    private UnifiedDeployScreenPacket.LoadoutPreview getActivePreview() {
        if (activePreviewClassIndex < 0 || activePreviewClassIndex >= classes.size()) {
            return null;
        }
        UnifiedDeployScreenPacket.ClassInfo cls = classes.get(activePreviewClassIndex);
        if (cls.variants.isEmpty()) {
            return UnifiedDeployScreenPacket.LoadoutPreview.empty();
        }
        // 先按 variantId 精确匹配。
        for (UnifiedDeployScreenPacket.VariantInfo v : cls.variants) {
            if (Objects.equals(v.variantId, activePreviewVariantId)) {
                return v.preview;
            }
        }
        // 变体已消失：退回 default，否则首个变体。
        String fallbackId = resolveDefaultVariantId(cls);
        for (UnifiedDeployScreenPacket.VariantInfo v : cls.variants) {
            if (Objects.equals(v.variantId, fallbackId)) {
                return v.preview;
            }
        }
        return cls.variants.get(0).preview;
    }

    private void renderClassTooltip(GuiGraphics graphics, int mx, int my) {
        for (EspButton btn : classButtons) {
            if (!btn.hovered) continue;
            Integer clsIdx = classButtonToClassIndex.get(btn);
            if (clsIdx == null || clsIdx < 0 || clsIdx >= classes.size()) continue;
            var cls = classes.get(clsIdx);
            boolean enabled = btn.isEnabled();
            List<String> lines = new ArrayList<>();
            lines.add((enabled ? "\u00a76\u00a7l" : "\u00a7c") + cls.name);
            if (enabled) {
                if (cls.role != null && !cls.role.isBlank()) {
                    lines.add("\u00a7f" + cls.role);
                }
                if (cls.description != null && !cls.description.isBlank()) {
                    lines.add("\u00a77" + cls.description);
                }
                String bonuses = "";
                if (cls.healthBonus != 0) {
                    bonuses += "\u00a7c\u2764 +" + cls.healthBonus;
                }
                if (cls.speedBonus != 0) {
                    bonuses += (bonuses.isEmpty() ? "" : "  ")
                        + "\u00a7b\u26a1 +" + String.format("%.1f", cls.speedBonus);
                }
                if (!bonuses.isEmpty()) {
                    lines.add(bonuses);
                }
            }
            int c = classCounts.getOrDefault(cls.classId, cls.currentCount);
            if (!inSquad()) {
                if (cls.teamCount) {
                    lines.add("\u00a7c需先加入班组小队");
                } else {
                    lines.add((c >= cls.maxPlayers ? "\u00a7c" : "\u00a7a")
                        + c + "/" + cls.maxPlayers
                        + " \u00a77\u00b7兵力" + cls.troopValue);
                }
                lines.add("\u00a77入队后可选职业");
            } else {
                int squadCur = Math.max(0, cls.squadCurrentCount);
                int squadCap = getSquadDisplayCap(cls);
                lines.add((squadCur >= squadCap ? "\u00a7c" : "\u00a7a")
                    + squadCur + "/" + squadCap
                    + " \u00a77\u00b7兵力" + cls.troopValue);
            }
            // 禁用原因
            if (!enabled) {
                String denial = resolveClassDenialMessage(cls);
                if (!denial.isEmpty()) {
                    // 去掉颜色代码以便在 tooltip 中显示
                    String clean = denial.replaceAll("(?i)\u00a7[0-9A-FK-OR]", "");
                    lines.add("\u00a7c" + clean);
                }
            }

            int lineH = Math.max(6,
                Math.round(this.font.lineHeight * TOOLTIP_TEXT_SCALE) + 1);
            int pw = 132;
            int ph = 5 + lines.size() * lineH;
            int px = mx + 8;
            int py = my - ph / 2;
            if (px + pw > this.width) px = mx - pw - 8;
            if (py < 3) py = 3;
            if (py + ph > this.height) {
                py = this.height - ph - 2;
            }

            UiPaint.card(graphics, px, py, pw, ph);

            int logicalWidth = Math.max(8, (int) ((pw - 7) / TOOLTIP_TEXT_SCALE));
            int ty = py + 3;
            for (String line : lines) {
                drawScaledString(graphics,
                    EspetroAuiWidgets.trimToWidth(line, logicalWidth),
                    px + 4, ty, btnTextColor(), TOOLTIP_TEXT_SCALE);
                ty += lineH;
            }
            break;
        }
    }

    // ==================== 输入事件 ====================

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (devPreview != null && button == 0) {
            if (clickMapTools((int) mx, (int) my) || clickVariantDetails((int) mx, (int) my)) return true;
            int classIndex = hoveredClassIndex((int) mx, (int) my);
            if (classIndex >= 0) selectClass(classIndex);
            return true;
        }
        if (tutorialPreviewMode) return super.mouseClicked(mx, my, button);
        if (squadDrag != null) return true;
        if (button == 0 && !hasSquadConfirm() && (clickMapTools((int) mx, (int) my) || clickVariantDetails((int) mx, (int) my))) return true;
        lastMouseX = (int) mx;
        lastMouseY = (int) my;
        // 点击内联名称输入框以外的地方：取消它的输入焦点
        if (squadInlineNameField != null && squadInlineNameField.isTyping()
            && !inside((int) mx, (int) my,
                squadInlineNameField.getX(), squadInlineNameField.getY(),
                squadInlineNameField.getWidth(), squadInlineNameField.getHeight())) {
            squadInlineNameField.setTyping(false);
            squadInlineNameTyping = false;
        }
        // 班组确认框打开时：交由弹层容器（含全屏遮罩）处理，避免穿透到下层按钮。
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        var role = detailsClass();
        if (inventoryExpanded && inside((int) mx, (int) my, classAreaX, inventoryTitleY(role) + 10,
            classAreaW, inventorySlotSize() * inventoryVisibleRows())) {
            int max = maxInventoryScroll(previewItems(selectedLoadout(role)).size());
            inventoryScroll = Math.max(0, Math.min(max, inventoryScroll - (int) Math.signum(delta) * INVENTORY_COLUMNS));
            return true;
        }
        // 弹层打开时吞掉滚轮，避免滚动下层列表
        if (hasSquadConfirm()) {
            return true;
        }
        return super.mouseScrolled(mx, my, delta);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && draggingMapSlider && activeMapSlider >= 4) {
            updateMapSlider(mx);
            return true;
        }
        if (button == 0 && squadDrag != null) return true;
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && draggingMapSlider) {
            draggingMapSlider = false;
            return true;
        }
        if (button == 0 && squadDrag != null) {
            var drop = squadDrag.moved(mx, my) ? squadDropAt(mx, my) : null;
            squadDrag = null;
            if (drop != null) drop.action().run();
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (devPreview != null && keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && squadDrag != null) {
            squadDrag = null;
            return true;
        }
        // 内联「小队名称」输入框聚焦时：键盘只喂给输入框，避免触发其它快捷键
        // （字符输入走 charTyped，与 keyPressed 的返回值无关）。
        SquadInlineNameField inline = squadInlineNameField;
        if (inline != null && inline.isTyping()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                inline.setTyping(false);
                squadInlineNameTyping = false;
                return true;   // 先取消输入焦点，不关闭界面
            }
            inline.onKeyPress(keyCode, scanCode, modifiers);
            return true;   // 吞掉其余按键（含 C / B / T 等快捷键）
        }
        // 弹层优先级：队伍类型上拉菜单 → 确认框 → 成员右键菜单 → 职业变体弹窗
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && hasSquadCategoryPopup()) {
            closeSquadCategoryPopup();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && hasSquadConfirm()) {
            closeSquadConfirm();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && hasFireteamContextMenu()) {
            closeFireteamContextMenu();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_C) {
            HcrTacticalMapBridge.increaseRenderRange();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_B) {
            HcrTacticalMapBridge.decreaseRenderRange();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    // ==================== 业务逻辑 ====================

    /** 是否已加入班组（mySquadId 有效）。 */
    private boolean inSquad() {
        return mySquadId >= 0;
    }

    private int mySquadSize() {
        if (!inSquad()) {
            return 0;
        }
        for (UnifiedDeployScreenPacket.SquadInfo squad : squads) {
            if (squad.id == mySquadId) {
                return squad.members.size();
            }
        }
        return 0;
    }

    /**
     * 职业按钮右侧人数文案（只显示一组 [当前/上限]）。
     * 未入队：不显示任何人数，避免在尚不能选职时造成可选错觉。
     * 已入队：显示 [本小队当前/本小队上限]
     *   （team_count → maxPlayers；否则 max_per_squad>0 → max_per_squad；无则回退 maxPlayers）。
     */
    private String buildClassCountRightLabel(UnifiedDeployScreenPacket.ClassInfo cls,
                                            boolean disabled) {
        String color = disabled ? "§c" : "§a";
        if (!inSquad()) {
            return "";
        }
        int squadCur = Math.max(0, cls.squadCurrentCount);
        int squadCap = getSquadDisplayCap(cls);
        return color + "[" + squadCur + "/" + squadCap + "]";
    }

    /** 客户端侧选职拒绝原因（与服务端规则对齐的展示层）。 */
    private String resolveClassDenialMessage(UnifiedDeployScreenPacket.ClassInfo cls) {
        if (!isClassSelectionLocationAllowed()) {
            return "只能在选择部署点时、主基地附近或己方 Radio 轮盘中选择职业。";
        }
        if (getClassSwitchCooldownRemaining() > 0) {
            return "职业切换冷却中，还需等待 " + getClassSwitchCooldownRemaining() + " 秒。";
        }
        if (!inSquad()) {
            return "请先加入班组小队后再选择职业。";
        }
        // 装备完全解锁模式：不再报人数类拒绝原因
        if (freeUnlockMode) {
            return "";
        }
        if (cls.teammatesNeed > 0 && mySquadSize() < cls.teammatesNeed) {
            return "小队达到 " + cls.teammatesNeed + " 人后才能选择该职业。";
        }
        // unlock_min_squad 优先级高于 unlock_per_n
        if (cls.unlockMinSquad > 0 && mySquadSize() < cls.unlockMinSquad) {
            return "小队达到 " + cls.unlockMinSquad + " 人后才能解锁该职业。";
        }
        int squadCur = Math.max(0, cls.squadCurrentCount);
        if (cls.unlockPerN > 0) {
            int available = mySquadSize() / cls.unlockPerN;
            if (available <= 0) {
                return "小队需满 " + cls.unlockPerN + " 人才能解锁 1 个该职业名额。";
            }
            if (squadCur >= available) {
                return "该职业名额已用完（每 " + cls.unlockPerN + " 人解锁 1 个，当前 " + available + " 个）。";
            }
        }
        if (cls.teamCount) {
            if (squadCur >= cls.maxPlayers) {
                return "本小队该职业人数已满（" + squadCur + "/" + cls.maxPlayers + "）。";
            }
            return "";
        }
        int teamCur = classCounts.getOrDefault(cls.classId, cls.currentCount);
        if (teamCur >= cls.maxPlayers) {
            return "该职业全队人数已满（" + teamCur + "/" + cls.maxPlayers
                + "），小队显示未满也不能再选。";
        }
        if (cls.maxPerSquad > 0 && squadCur >= cls.maxPerSquad) {
            return "本小队该职业人数已满（" + squadCur + "/" + cls.maxPerSquad + "）。";
        }
        return "";
    }

    /** 本小队该职业显示用上限。 */
    private int getSquadDisplayCap(UnifiedDeployScreenPacket.ClassInfo cls) {
        if (cls.teamCount) {
            return Math.max(1, cls.maxPlayers);
        }
        if (cls.maxPerSquad > 0) {
            return cls.maxPerSquad;
        }
        return Math.max(1, cls.maxPlayers);
    }

    /**
     * 未入队全部禁用；入队后 team_count 看小队满，非 team_count 看编制总限 + max_per_squad。
     */
    /** 服务端下发的"装备完全解锁模式"状态（包级字段）。 */
    private static volatile boolean freeUnlockMode;

    /**
     * 更新完全解锁状态。
     *
     * @return 状态是否发生变化（变化时调用方应刷新职业按钮）
     */
    public static boolean applyFreeUnlock(boolean value) {
        if (freeUnlockMode == value) return false;
        freeUnlockMode = value;
        return true;
    }

    public static boolean isFreeUnlockMode() {
        return freeUnlockMode;
    }

    /** 开关状态变化后刷新职业格子（置灰/提示文案）。 */
    public void refreshForFreeUnlock() {
        refreshClassButtons();
    }

    private boolean isClassButtonDisabled(UnifiedDeployScreenPacket.ClassInfo cls) {        if (!isClassSelectionLocationAllowed()) {
            return true;
        }
        if (getClassSwitchCooldownRemaining() > 0) {
            return true;
        }
        if (!inSquad()) {
            return true;
        }
        // 装备完全解锁模式：人数类限制一律放行（位置/冷却/入队仍如上保留）
        if (freeUnlockMode) {
            return false;
        }
        if (cls.teammatesNeed > 0 && mySquadSize() < cls.teammatesNeed) {
            return true;
        }
        // unlock_min_squad 优先级高于 unlock_per_n
        if (cls.unlockMinSquad > 0 && mySquadSize() < cls.unlockMinSquad) {
            return true;
        }
        int squadCur = Math.max(0, cls.squadCurrentCount);
        if (isSelectedClass(cls)) return false;
        if (cls.unlockPerN > 0) {
            int available = mySquadSize() / cls.unlockPerN;
            if (available <= 0 || squadCur >= available) {
                return true;
            }
        }
        if (cls.teamCount) {
            return squadCur >= cls.maxPlayers;
        }
        int teamCount = classCounts.getOrDefault(cls.classId, cls.currentCount);
        if (teamCount >= cls.maxPlayers) {
            return true;
        }
        return cls.maxPerSquad > 0 && squadCur >= cls.maxPerSquad;
    }

    private boolean isClassEmphasizeRed(UnifiedDeployScreenPacket.ClassInfo cls, boolean disabled) {
        if (!isClassSelectionLocationAllowed()) {
            return true;
        }
        if (getClassSwitchCooldownRemaining() > 0) {
            return false;
        }
        if (!disabled) {
            return false;
        }
        if (!inSquad()) {
            return true;
        }
        if (cls.teammatesNeed > 0 && mySquadSize() < cls.teammatesNeed) {
            return true;
        }
        if (cls.unlockMinSquad > 0 && mySquadSize() < cls.unlockMinSquad) {
            return true;
        }
        int squadCur = Math.max(0, cls.squadCurrentCount);
        if (cls.unlockPerN > 0) {
            int available = mySquadSize() / cls.unlockPerN;
            if (available <= 0 || squadCur >= available) {
                return true;
            }
        }
        if (cls.teamCount) {
            return squadCur >= cls.maxPlayers;
        }
        int teamCount = classCounts.getOrDefault(cls.classId, cls.currentCount);
        if (teamCount >= cls.maxPlayers) {
            return true;
        }
        return cls.maxPerSquad > 0 && squadCur >= cls.maxPerSquad;
    }

    /**
     * J 键界面的本地即时灰显。服务端仍会在 ClassSelectPacket 中按同样规则复核。
     * 等待选点时放行；落地后只认服务端同步的本方原部署点黄框。
     */
    private boolean isClassSelectionLocationAllowed() {
        if (devPreview != null) return true;
        if (waitingForDeploySelection) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return false;
        }
        for (var zone : ClientEquipZones.getZones()) {
            if (!"spawn".equals(zone.type())) {
                continue;
            }
            double dx = mc.player.getX() - zone.x();
            double dy = mc.player.getY() - zone.y();
            double dz = mc.player.getZ() - zone.z();
            double range = Math.max(0.1, zone.range());
            if (dx * dx + dy * dy + dz * dz < range * range) {
                return true;
            }
        }
        return false;
    }

    /** 该职业是否就是本地玩家当前选中的职业（选中的职业永远黄底、不灰显）。 */
    private boolean isSelectedClass(UnifiedDeployScreenPacket.ClassInfo cls) {
        return cls != null && selectedClassId != null && selectedClassId.equals(cls.classId);
    }

    private void refreshClassButtons() {
        boolean coolingDown = getClassSwitchCooldownRemaining() > 0;
        for (EspButton btn : classButtons) {
            Integer clsIdx = classButtonToClassIndex.get(btn);
            if (clsIdx == null || clsIdx < 0 || clsIdx >= classes.size()) continue;
            var cls = classes.get(clsIdx);
            boolean disabled = isClassButtonDisabled(cls);
            boolean emphasizeRed = isClassEmphasizeRed(cls, disabled);
            boolean isSelected = selectedClassId != null && selectedClassId.equals(cls.classId);
            // 仅非图标按钮（compact list）更新文字 label；图标按钮保持图标不变
            boolean isCompactBtn = btn.getWidth() > ICON_BTN + 4;
            if (isCompactBtn) {
                btn.setLabel("\u00a7f" + cls.name);
                btn.setRightLabel(buildClassCountRightLabel(cls, emphasizeRed));
            } else {
                btn.setLabel("");
                btn.setRightLabel(null);
            }
            btn.setIcon(RoleIconResources.resolve(cls.iconImage, cls.icon),
                RoleIconResources.TEXTURE_SIZE, RoleIconResources.TEXTURE_SIZE);
            btn.setEnabled(!disabled);
            final int classIndex = clsIdx;
            btn.setDisabledAction(() -> selectClass(classIndex));
            // 选中状态与"能不能点"解耦：被选中的职业永远黄底、永远不灰显。
            btn.setSelected(true, classButtonTint(cls));
            if (disabled) {
                if (isSelected) {
                    btn.setDisabledStyle(
                        classBgSelectedColor(),
                        UiTheme.GOLD_LINE,
                        UiTheme.TEXT);
                } else {
                    // 需求 3-4：禁用态同样不铺底色（只靠图标压暗 + 文字变色）
                    btn.setDisabledStyle(
                        UiTheme.ATTACK_SOFT,
                        coolingDown ? UiTheme.TEXT_DISABLED : classBorderUnavailableColor(),
                        coolingDown ? UiTheme.TEXT_THIRD : UiTheme.ATTACK);
                }
            } else {
                btn.setDisabledAction(null);
                // 统一黑底 + 无边框（悬停高亮 / 选中黄底覆盖黑底）。
                // 这里必须跟随刷新，否则会覆盖构建时的透明态、重新铺上黑底。
                btn.setTransparentIdle();
            }
        }
    }

    private int getClassSwitchCooldownRemaining() {
        long remainingMs = classSwitchCooldownEndsAt - System.currentTimeMillis();
        return remainingMs <= 0L ? 0 : (int) ((remainingMs + 999L) / 1000L);
    }

    private String buildClassTitle() {
        int remaining = getClassSwitchCooldownRemaining();
        return remaining > 0
            ? "职业选择 \u00a77| \u00a7e" + remaining + "秒后可更换"
            : "职业选择";
    }

    private void refreshClassSwitchCooldown() {
        int remaining = getClassSwitchCooldownRemaining();
        if (remaining == lastDisplayedClassSwitchCooldown) {
            return;
        }
        lastDisplayedClassSwitchCooldown = remaining;
        if (classTitleText != null) {
            classTitleText.setText(buildClassTitle());
        }
        refreshClassButtons();
    }

    private void refreshClassSelectionLocation() {
        boolean allowed = isClassSelectionLocationAllowed();
        if (allowed == lastClassSelectionLocationAllowed) {
            return;
        }
        lastClassSelectionLocationAllowed = allowed;
        refreshClassButtons();
    }

    private void selectClass(int index) {
        if (index >= 0 && index < classes.size()) {
            var cls = classes.get(index);
            if (!isSelectedClass(cls) && isClassButtonDisabled(cls)) {
                String reason = resolveClassDenialMessage(cls);
                if (reason.isEmpty()) {
                    reason = "当前无法选择该职业。";
                }
                EspetroTipNotifier.showDenial("无法选择职业", reason);
                return;
            }
            pendingClassId = cls.classId;
            refreshClassButtons();
            inventoryScroll = 0;
            inventoryExpanded = false;
            computeRegions();
            rebuildDeploySection();
        }
    }

    private boolean hasFireteamContextMenu() {
        return fireteamContextTarget != null
            && fireteamContextRoot != null
            && fireteamContextRoot.isVisible()
            && !fireteamContextEntries.isEmpty();
    }

    private void closeFireteamContextMenu() {
        fireteamContextTarget = null;
        fireteamContextEntries.clear();
        if (fireteamContextRoot != null) {
            fireteamContextRoot.clearChildren();
            fireteamContextRoot.setVisible(false);
        }
    }

    /**
     * 右键成员卡：按本机权限构建静态菜单项（仅此时计算一次，直至关闭/数据刷新）。
     */
    private void openFireteamContextMenu(UUID targetUuid, int squadId, int mouseX, int mouseY) {
        closeFireteamContextMenu();
        if (targetUuid == null) {
            return;
        }
        UnifiedDeployScreenPacket.SquadInfo squad = null;
        for (UnifiedDeployScreenPacket.SquadInfo s : squads) {
            if (s.id == squadId) {
                squad = s;
                break;
            }
        }
        if (squad == null) {
            return;
        }
        UnifiedDeployScreenPacket.SquadMemberInfo target = null;
        UnifiedDeployScreenPacket.SquadMemberInfo self = null;
        UUID localId = Minecraft.getInstance().player != null
            ? Minecraft.getInstance().player.getUUID() : null;
        for (UnifiedDeployScreenPacket.SquadMemberInfo m : squad.members) {
            if (m.uuid.equals(targetUuid)) {
                target = m;
            }
            if (localId != null && m.uuid.equals(localId)) {
                self = m;
            }
        }
        if (target == null || self == null) {
            return;
        }
        // 只能管理本小队
        if (squad.id != mySquadId) {
            return;
        }
        boolean selfIsSquadLeader = self.leader;
        boolean selfIsFtLeader = self.fireteamLeader;
        boolean sameFireteam = self.fireteam == target.fireteam;
        final UUID targetId = target.uuid;
        final byte targetFt = target.fireteam;
        final String targetName = target.playerName == null ? "" : target.playerName;
        boolean isSelf = targetId.equals(self.uuid);

        List<FireteamContextEntry> entries = new ArrayList<>();
        if (selfIsSquadLeader && !isSelf) {
            entries.add(new FireteamContextEntry("转移队长？", true, () -> {
                NetworkManager.transferSquadLeader(targetId);
                closeFireteamContextMenu();
            }));
            for (Fireteam ft : Fireteam.values()) {
                boolean already = targetFt == ft.toNetwork();
                final Fireteam assignFt = ft;
                entries.add(new FireteamContextEntry(
                    "将该队员移至" + ft.label() + "组",
                    !already,
                    already ? null : () -> {
                        NetworkManager.assignFireteam(targetId, assignFt);
                        closeFireteamContextMenu();
                    }));
            }
            for (Fireteam ft : new Fireteam[]{Fireteam.B, Fireteam.C}) {
                boolean alreadyLeader = targetFt == ft.toNetwork() && target.fireteamLeader;
                final Fireteam appointFt = ft;
                entries.add(new FireteamContextEntry(
                    "指认为" + ft.label() + "组长",
                    !alreadyLeader,
                    alreadyLeader ? null : () -> {
                        NetworkManager.appointFireteamLeader(targetId, appointFt);
                        closeFireteamContextMenu();
                    }));
            }
            // 踢出小队：队长对非自己成员可用；二次确认后执行（被踢者职业与装备会被清空）
            entries.add(new FireteamContextEntry("\u00a7c踢出小队", true, () -> {
                closeFireteamContextMenu();
                openSquadConfirm("踢出队员",
                    "确定将 " + targetName + " 踢出小队？其职业与装备会被清空。",
                    () -> NetworkManager.sendMatchStatsAction(
                        org.espetro.network.MatchStatsActionPacket.Action.KICK_FROM_SQUAD,
                        targetId));
            }));
        }
        // 小队长只交接“队长”；不能通过火力组菜单卸掉 A 组长身份。
        if (!selfIsSquadLeader && selfIsFtLeader && sameFireteam && !isSelf) {
            entries.add(new FireteamContextEntry("转移组长？", true, () -> {
                NetworkManager.transferFireteamLeader(targetId);
                closeFireteamContextMenu();
            }));
        }
        if (entries.isEmpty()) {
            return;
        }
        fireteamContextTarget = targetUuid;
        fireteamContextEntries.clear();
        fireteamContextEntries.addAll(entries);
        int menuH = 6 + entries.size() * FIRETEAM_CONTEXT_ROW_H;
        fireteamContextX = Math.max(3, Math.min(this.width - FIRETEAM_CONTEXT_W - 3, mouseX + 6));
        fireteamContextY = Math.max(3, Math.min(this.height - menuH - 3, mouseY + 4));
        if (fireteamContextRoot == null) {
            return;
        }
        fireteamContextRoot.clearChildren();
        fireteamContextRoot.setVisible(true);
        // MUtil 反序遍历子元素：遮罩先添加，后添加的按钮优先响应。
        fireteamContextRoot.addChild(new GuiElement(0, 0, this.width, this.height) {
            @Override
            public boolean onMouseClick(int mx, int my, int button) {
                closeFireteamContextMenu();
                return true;
            }
        });
        fireteamContextRoot.addChild(EspetroAuiWidgets.panel(
            fireteamContextX, fireteamContextY,
            FIRETEAM_CONTEXT_W, menuH));
        int y = fireteamContextY + 3;
        for (FireteamContextEntry entry : fireteamContextEntries) {
            EspButton button = new EspButton(
                fireteamContextX + 2, y,
                FIRETEAM_CONTEXT_W - 4, FIRETEAM_CONTEXT_ROW_H - 1,
                entry.label, entry.action);
            button.setEnabled(entry.enabled);
            button.setTextScale(SQUAD_MEMBER_TEXT_SCALE);
            button.setCenteredText(false);
            button.setPlainBlack();   // 需求 6：原"有边框、没底色" → 无边框 + 黑半透底
            fireteamContextRoot.addChild(button);
            y += FIRETEAM_CONTEXT_ROW_H;
        }
    }

    private static boolean inside(int x, int y, int left, int top, int width, int height) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return !isDeploymentSelectionRequired();
    }

    @Override
    public void onClose() {
        if (devPreview != null) {
            Minecraft.getInstance().setScreen(devPreview.parent());
            return;
        }
        // 不再硬锁：未选完部署点时也允许 Esc 关闭面板，
        // 避免"除了放炮什么也干不了、还退不出去"的死锁体验。
        super.onClose();
    }

    private boolean isDeploymentSelectionRequired() {
        // 只有尚未完成部署点选择时强制锁定主 GUI。
        // 选完部署点后（waitingForDeploySelection=false）允许 Esc/关闭；
        // 部署阶段内仍可按 J 再次打开以改职业或班组。
        return waitingForDeploySelection;
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
