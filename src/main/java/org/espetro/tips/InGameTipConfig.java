package org.espetro.tips;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java configuration model for Espetro's configurable in-game tips.
 * Stored on the server at {@code config/espetro/tips.json} and synchronized to clients.
 */
public final class InGameTipConfig {

    public static final String RELATIVE_CONFIG_PATH = "espetro/tips.json";
    public static final int DEFAULT_ACCENT_ONBOARDING = 0xFF5C8CFF;
    public static final int DEFAULT_ACCENT_PERSISTENT = 0xFFFFC24B;

    private static final Gson GSON = new GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create();

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{([a-zA-Z0-9_.:-]+)\\}");

    public enum Category {
        ONBOARDING,
        PERSISTENT
    }

    public static final class TipEntry {
        public String id = "";
        public boolean enabled = true;
        public String category = Category.ONBOARDING.name();
        public String title = "";
        public String body = "";
        public String accentColor = "#5C8CFF";
        /** 0 = stay docked until player presses dismiss key (Y); >0 = auto-close after N seconds. */
        public double durationSeconds = 0.0;
        /** Minimum interval between triggers for repeatable tips (seconds). */
        public double cooldownSeconds = 0.0;
        /** Higher priority cuts ahead in the display queue. */
        public int priority = 10;

        public TipEntry() {
        }

        public TipEntry(String id, boolean enabled, Category category, String title, String body,
                        String accentColor, double durationSeconds, double cooldownSeconds, int priority) {
            this.id = id;
            this.enabled = enabled;
            this.category = category.name();
            this.title = title;
            this.body = body;
            this.accentColor = accentColor;
            this.durationSeconds = durationSeconds;
            this.cooldownSeconds = cooldownSeconds;
            this.priority = priority;
        }

        public Category resolvedCategory() {
            if (category != null && "PERSISTENT".equalsIgnoreCase(category.trim())) {
                return Category.PERSISTENT;
            }
            return Category.ONBOARDING;
        }

        public boolean isOnboarding() {
            return resolvedCategory() == Category.ONBOARDING;
        }

        public double effectiveDurationSeconds(double defaultPersistentSeconds) {
            if (durationSeconds > 0.0) {
                return durationSeconds;
            }
            if (resolvedCategory() == Category.PERSISTENT) {
                return Math.max(1.0, defaultPersistentSeconds);
            }
            return 0.0;
        }

        public int resolvedAccentArgb() {
            int fallback = isOnboarding() ? DEFAULT_ACCENT_ONBOARDING : DEFAULT_ACCENT_PERSISTENT;
            return parseHexColor(accentColor, fallback);
        }

        public TipEntry copy() {
            return new TipEntry(id, enabled, resolvedCategory(), title, body,
                accentColor, durationSeconds, cooldownSeconds, priority);
        }
    }

    public boolean enabled = true;
    public int slideInMs = 220;
    public int slideOutMs = 180;
    public double defaultPersistentDurationSeconds = 5.0;
    public int panelWidth = 172;
    public double verticalAnchorRatio = 0.36;
    public List<TipEntry> tips = new ArrayList<>();

    private transient Map<String, TipEntry> index = Map.of();

    public InGameTipConfig() {
    }

    public static InGameTipConfig createDefault() {
        InGameTipConfig cfg = new InGameTipConfig();
        cfg.enabled = true;
        cfg.slideInMs = 220;
        cfg.slideOutMs = 180;
        cfg.defaultPersistentDurationSeconds = 5.0;
        cfg.panelWidth = 172;
        cfg.verticalAnchorRatio = 0.36;
        cfg.tips = defaultEntries();
        cfg.rebuildIndex();
        return cfg;
    }

    public static List<TipEntry> defaultEntries() {
        List<TipEntry> list = new ArrayList<>();

        // === 核心新手提示 ===
        list.add(new TipEntry(
            InGameTipIds.FIRST_JOIN_SERVER, true, Category.ONBOARDING,
            "欢迎来到战场主城",
            "按 [{key:key.esvoice.public_voice}] 与周围玩家语音交流，按 [{key:key.espetro.class}] 打开主城浏览器",
            "#5C8CFF", 0.0, 0.0, 20));
        list.add(new TipEntry(
            InGameTipIds.FIRST_JOIN_MATCH, true, Category.ONBOARDING,
            "准备加入战斗",
            "加入小队并选择职业以部署，如果你是防守方进攻单位，请部署到前哨",
            "#5C8CFF", 0.0, 0.0, 20));
        list.add(new TipEntry(
            InGameTipIds.FIRST_DEPLOY, true, Category.ONBOARDING,
            "基础通讯与地图",
            "按 [{key:key.esvoice.public_voice}] 与周围玩家交流，按 [{key:key.esvoice.squad_voice}] 与小队玩家交流，使用 [{key:key.espetro.class}] 打开战术地图，使用 [{key:key.espoints.tactical_map}] 打开小地图",
            "#5C8CFF", 0.0, 0.0, 20));
        list.add(new TipEntry(
            InGameTipIds.FIRST_VEHICLE_MOUNT, true, Category.ONBOARDING,
            "载具驾驶基础",
            "按住左下角提示的发动键以启动引擎，按下 [{key:key.superbwarfare.vehicle_seek}] 进行激光测距装表",
            "#39D7EA", 0.0, 0.0, 25));
        list.add(new TipEntry(
            InGameTipIds.FIRST_ENTER_FOB, true, Category.ONBOARDING,
            "前哨基地（FOB）",
            "您已进入前哨基地（FOB），在 FOB 弹药箱补给弹药",
            "#57D38C", 0.0, 0.0, 20));
        list.add(new TipEntry(
            InGameTipIds.FIRST_FORTIFICATION_DEPLOYED, true, Category.ONBOARDING,
            "新工事等待修建",
            "前往建造工事，前往工地掏出铲子按住左键修建，按住右键拆除",
            "#57D38C", 0.0, 0.0, 25));

        // === 核心常驻提示（5s 自动关闭） ===
        list.add(new TipEntry(
            InGameTipIds.FIRETEAM_ASSIGNED, true, Category.PERSISTENT,
            "火力组分配",
            "你被分配到了 {group} 组",
            "#FFC24B", 5.0, 1.0, 60));
        list.add(new TipEntry(
            InGameTipIds.ROLE_DEMOTED, true, Category.PERSISTENT,
            "职位变动",
            "你已被从{old_role}降级",
            "#FF6B5E", 5.0, 1.0, 65));
        list.add(new TipEntry(
            InGameTipIds.PROMOTED_FIRETEAM_LEADER, true, Category.PERSISTENT,
            "职位晋升",
            "你已被升级为 {group} 组组长",
            "#57D38C", 5.0, 1.0, 65));
        list.add(new TipEntry(
            InGameTipIds.PROMOTED_SQUAD_LEADER, true, Category.PERSISTENT,
            "职位晋升",
            "你已被升级为小队长",
            "#57D38C", 5.0, 1.0, 68));

        // === 队长 / 火力组长 / 指挥官补充提示 ===
        list.add(new TipEntry(
            InGameTipIds.FIRST_SQUAD_LEADER, true, Category.ONBOARDING,
            "小队长职责指南",
            "长按 [{key:key.espetro.radial}] 打开战术轮盘部署电台、队包与工事；按 [{key:key.esvoice.command_voice}] 使用指挥频道沟通；按 [{key:key.espetro.class}] 管理成员与火力组",
            "#FFC24B", 0.0, 0.0, 30));
        list.add(new TipEntry(
            InGameTipIds.FIRST_FIRETEAM_LEADER, true, Category.ONBOARDING,
            "火力组长职责",
            "长按 [{key:key.espetro.radial}] 打开战术轮盘进行标点并布置常规工事，协助小队长侦察与构筑防线",
            "#C08CFF", 0.0, 0.0, 28));
        list.add(new TipEntry(
            InGameTipIds.FIRST_COMMANDER, true, Category.ONBOARDING,
            "指挥官操作指南",
            "长按 [{key:key.espetro.radial}] 可使用指挥官技能与补充载具部署；按 [{key:key.esvoice.command_voice}] 统筹各小队长推进与防线",
            "#FFC24B", 0.0, 0.0, 35));
        list.add(new TipEntry(
            InGameTipIds.FIRST_LEADER_DEPLOYED, true, Category.ONBOARDING,
            "建立前哨基地（FOB）",
            "放置 Radio 电台后可建立前哨基地（FOB），配合后勤补给车卸货即可修建 HAB 重生点与弹药箱",
            "#FFC24B", 0.0, 0.0, 18));

        // === 轮盘操作补充提示 ===
        list.add(new TipEntry(
            InGameTipIds.FIRST_TACTICAL_RADIAL, true, Category.ONBOARDING,
            "战术轮盘操作",
            "移动准星至目标扇区并松开 [{key:key.espetro.radial}] 确认；放置工事预览时按 [{key:key.espetro.fort_rotate}] 顺时针旋转方向",
            "#5C8CFF", 0.0, 0.0, 24));
        list.add(new TipEntry(
            InGameTipIds.FIRST_VEHICLE_WHEEL, true, Category.ONBOARDING,
            "载具交互轮盘",
            "可在此装卸建材与弹药、快速补给或切换载具组员职业；载具侧翻时可长按「重置载具」扶正",
            "#39D7EA", 0.0, 0.0, 24));
        list.add(new TipEntry(
            InGameTipIds.FIRST_RESUPPLY_WHEEL, true, Category.ONBOARDING,
            "补给与换装轮盘",
            "可补充单兵弹药或现场更换职业装备，补给会消耗当前补给点或 FOB 的弹药存量",
            "#57D38C", 0.0, 0.0, 24));

        // === 载具兵与载具交互补充提示 ===
        list.add(new TipEntry(
            InGameTipIds.FIRST_CREWMAN_CLASS, true, Category.ONBOARDING,
            "载具组员指南",
            "仅载具组员可操作装甲载具的驾驶/炮手位；靠近己方载具长按 [{key:key.superbwarfare.interact}] 打开交互轮盘，若需认领请让小队长审批",
            "#39D7EA", 0.0, 0.0, 26));
        list.add(new TipEntry(
            InGameTipIds.VEHICLE_SEAT_DENIED, true, Category.PERSISTENT,
            "载具座位权限受限",
            "该车位需要载具组员职业或小队认领权限，请在载具轮盘/弹药箱切换职业或联系小队长审批",
            "#FF6B5E", 5.0, 6.0, 58));
        list.add(new TipEntry(
            InGameTipIds.FIRST_LOGISTICS_VEHICLE, true, Category.ONBOARDING,
            "后勤补给车用法",
            "在主基地靠近补给点长按 [{key:key.superbwarfare.interact}] 装载建材与弹药，开至己方 FOB 电台附近卸货以支持修建工事与补给",
            "#57D38C", 0.0, 0.0, 26));
        list.add(new TipEntry(
            InGameTipIds.VEHICLE_ENGINE_LOCKED_DEPLOY, true, Category.PERSISTENT,
            "部署阶段引擎锁定",
            "当前处于部署备战阶段，载具引擎已锁定，开战倒计时结束后即可发车",
            "#FFC24B", 5.0, 8.0, 55));
        list.add(new TipEntry(
            InGameTipIds.FIRST_COMBAT_VEHICLE_CONTROLS, true, Category.ONBOARDING,
            "战斗载具进阶键位",
            "按 [{key:key.superbwarfare.change_seat}] 切换座位，按 [{key:key.superbwarfare.release_decoy}] 释放烟雾干扰，按 [{key:key.superbwarfare.active_thermal_imaging}] 切换热成像",
            "#39D7EA", 0.0, 0.0, 22));

        // === 通用实战补充提示 ===
        list.add(new TipEntry(
            InGameTipIds.FIRST_DOWNED, true, Category.ONBOARDING,
            "倒地求援",
            "你已倒地：按 [{key:key.esvoice.public_voice}] 呼叫附近医疗兵救援，放弃治疗将消耗本方兵力票数",
            "#FF6B5E", 0.0, 0.0, 32));
        list.add(new TipEntry(
            InGameTipIds.SQUAD_KICKED, true, Category.PERSISTENT,
            "小队变动",
            "你已被移出当前小队，按 [{key:key.espetro.class}] 重新加入或创建小队",
            "#FF6B5E", 5.0, 2.0, 62));

        return list;
    }

    public void normalize() {
        slideInMs = Math.max(0, Math.min(2000, slideInMs));
        slideOutMs = Math.max(0, Math.min(2000, slideOutMs));
        if (defaultPersistentDurationSeconds <= 0.0) {
            defaultPersistentDurationSeconds = 5.0;
        }
        panelWidth = Math.max(130, Math.min(300, panelWidth));
        if (Double.isNaN(verticalAnchorRatio) || verticalAnchorRatio < 0.08 || verticalAnchorRatio > 0.85) {
            verticalAnchorRatio = 0.36;
        }
        if (tips == null) {
            tips = new ArrayList<>();
        }
        List<TipEntry> cleaned = new ArrayList<>();
        for (TipEntry entry : tips) {
            if (entry == null || entry.id == null || entry.id.isBlank()) {
                continue;
            }
            entry.id = entry.id.trim();
            if (entry.title == null) entry.title = "";
            if (entry.body == null) entry.body = "";
            if (entry.category == null || entry.category.isBlank()) {
                entry.category = Category.ONBOARDING.name();
            }
            if (entry.durationSeconds < 0.0) entry.durationSeconds = 0.0;
            if (entry.cooldownSeconds < 0.0) entry.cooldownSeconds = 0.0;
            cleaned.add(entry);
        }
        tips = cleaned;
        rebuildIndex();
    }

    public void rebuildIndex() {
        Map<String, TipEntry> map = new LinkedHashMap<>();
        if (tips != null) {
            for (TipEntry entry : tips) {
                if (entry != null && entry.id != null && !entry.id.isBlank()) {
                    map.put(entry.id, entry);
                }
            }
        }
        this.index = Collections.unmodifiableMap(map);
    }

    @Nullable
    public TipEntry find(String id) {
        if (id == null || id.isBlank()) return null;
        if (index.isEmpty() && tips != null && !tips.isEmpty()) {
            rebuildIndex();
        }
        return index.get(id.trim());
    }

    public Map<String, TipEntry> entriesById() {
        if (index.isEmpty() && tips != null && !tips.isEmpty()) {
            rebuildIndex();
        }
        return index;
    }

    public String toJson() {
        return GSON.toJson(this);
    }

    public static InGameTipConfig fromJson(String json) {
        if (json == null || json.isBlank()) {
            return createDefault();
        }
        InGameTipConfig parsed = GSON.fromJson(json, InGameTipConfig.class);
        if (parsed == null) {
            return createDefault();
        }
        parsed.normalize();
        return parsed;
    }

    public static InGameTipConfig loadOrCreate(Path path) throws IOException {
        if (Files.notExists(path)) {
            InGameTipConfig defaults = createDefault();
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            Files.writeString(path, defaults.toJson(), StandardCharsets.UTF_8);
            return defaults;
        }
        String raw = Files.readString(path, StandardCharsets.UTF_8);
        try {
            InGameTipConfig parsed = fromJson(raw);
            if (parsed.tips.isEmpty()) {
                parsed.tips = defaultEntries();
                parsed.rebuildIndex();
            }
            return parsed;
        } catch (JsonParseException e) {
            throw new IOException("Invalid tips JSON in " + path + ": " + e.getMessage(), e);
        }
    }

    /**
     * Resolves {@code {key:...}} placeholders and runtime variables ({@code {group}}, {@code {old_role}}, etc.).
     * Pure helper so both the client renderer and unit tests share identical placeholder semantics.
     */
    public static String resolvePlaceholders(String template,
                                             Map<String, String> params,
                                             Function<String, String> keyLabelResolver) {
        if (template == null || template.isEmpty()) {
            return "";
        }
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(template);
        StringBuffer out = new StringBuffer(template.length() + 16);
        while (matcher.find()) {
            String token = matcher.group(1);
            String replacement = null;
            if (token.startsWith("key:")) {
                String keyId = token.substring("key:".length()).trim();
                String resolved = keyLabelResolver != null ? keyLabelResolver.apply(keyId) : null;
                replacement = (resolved == null || resolved.isBlank()) ? keyId : resolved;
            } else if (params != null && params.containsKey(token)) {
                String value = params.get(token);
                replacement = value == null ? "" : value;
            }
            if (replacement == null) {
                matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(0)));
            } else {
                matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
            }
        }
        matcher.appendTail(out);
        return out.toString();
    }

    public static int parseHexColor(@Nullable String hex, int fallback) {
        if (hex == null || hex.isBlank()) {
            return fallback;
        }
        String cleaned = hex.trim();
        if (cleaned.startsWith("#")) {
            cleaned = cleaned.substring(1);
        } else if (cleaned.toLowerCase(Locale.ROOT).startsWith("0x")) {
            cleaned = cleaned.substring(2);
        }
        try {
            if (cleaned.length() == 6) {
                return 0xFF000000 | Integer.parseInt(cleaned, 16);
            }
            if (cleaned.length() == 8) {
                return (int) Long.parseLong(cleaned, 16);
            }
        } catch (NumberFormatException ignored) {
            return fallback;
        }
        return fallback;
    }
}
