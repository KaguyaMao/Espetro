package org.espetro.mapconfig;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import javax.annotation.Nullable;
import java.util.List;

/**
 * 敌方主基地禁区警告配置（原 KubeJS 主基地禁区警告内置化）。
 *
 * <p>地图级默认值在 {@code EsWorld/<地图>/EsConfig/game.json} 配置；
 * 火力侦察（SEED）模式可在对应 {@code Points/<预设>.json} 中单独覆盖全部或部分字段。</p>
 */
public record MainBaseRestrictedZoneConfig(
    boolean enabled,
    double radius,
    int checkIntervalTicks,
    int titleIntervalTicks,
    int glowTicks,
    int blindnessAmplifier,
    int slownessAmplifier,
    int punishTicks,
    float damagePerCheck,
    String title,
    String subtitle
) {

    public static final String DEFAULT_TITLE = "\u00a7c\u00a7l请回到正常作战区域内";
    public static final String DEFAULT_SUBTITLE = "\u00a7e你已进入敌方主基地禁区";

    public MainBaseRestrictedZoneConfig {
        radius = Double.isFinite(radius) ? Math.max(0.0, radius) : 0.0;
        checkIntervalTicks = Math.max(1, checkIntervalTicks);
        titleIntervalTicks = Math.max(1, titleIntervalTicks);
        glowTicks = Math.max(0, glowTicks);
        blindnessAmplifier = Math.max(-1, blindnessAmplifier);
        slownessAmplifier = Math.max(-1, slownessAmplifier);
        punishTicks = Math.max(1, punishTicks);
        damagePerCheck = Float.isFinite(damagePerCheck) ? Math.max(0.0f, damagePerCheck) : 0.0f;
        title = title == null || title.isEmpty() ? DEFAULT_TITLE : title;
        subtitle = subtitle == null ? DEFAULT_SUBTITLE : subtitle;
    }

    public static MainBaseRestrictedZoneConfig defaults() {
        return new MainBaseRestrictedZoneConfig(
            true,
            300.0,
            10,
            20,
            60,
            0,
            1,
            60,
            0.0f,
            DEFAULT_TITLE,
            DEFAULT_SUBTITLE
        );
    }

    /** 本局是否启用禁区检查（enabled=true 且 radius > 0）。 */
    public boolean isActive() {
        return enabled && radius > 0.0;
    }

    /**
     * 从 {@code EsConfig/game.json} 解析地图级禁区配置。
     * <p>支持顶层或 {@code game} 节点下的 {@code main_base_restricted_zone}（及别名
     * {@code mainBaseRestrictedZone}/{@code base_warning}/{@code main_base_warning}），
     * 也支持在 {@code game} 节点下直接简写 {@code main_base_restricted_radius} /
     * {@code main_base_restricted_enabled}。</p>
     */
    public static MainBaseRestrictedZoneConfig parseFromGameJson(@Nullable JsonObject root) {
        MainBaseRestrictedZoneConfig base = defaults();
        if (root == null) {
            return base;
        }
        // 1. game 节点内的简写字段（先读，对象配置可继续覆盖）
        if (root.has("game") && root.get("game").isJsonObject()) {
            JsonObject game = root.getAsJsonObject("game");
            boolean enabled = readBool(game, base.enabled,
                "main_base_restricted_enabled", "mainBaseRestrictedEnabled");
            double radius = readDouble(game, base.radius,
                "main_base_restricted_radius", "mainBaseRestrictedRadius");
            if (radius <= 0.0 && hasAny(game, "main_base_restricted_radius", "mainBaseRestrictedRadius")) {
                enabled = false;
            }
            base = new MainBaseRestrictedZoneConfig(
                enabled, radius, base.checkIntervalTicks, base.titleIntervalTicks,
                base.glowTicks, base.blindnessAmplifier, base.slownessAmplifier,
                base.punishTicks, base.damagePerCheck, base.title, base.subtitle);

            JsonObject nested = findSection(game,
                "main_base_restricted_zone", "mainBaseRestrictedZone",
                "base_warning", "baseWarning", "main_base_warning", "mainBaseWarning");
            if (nested != null) {
                base = mergeObject(base, nested);
            }
        }
        // 2. 顶层对象节点（优先级高于 game 节点）
        JsonObject topSection = findSection(root,
            "main_base_restricted_zone", "mainBaseRestrictedZone",
            "base_warning", "baseWarning", "main_base_warning", "mainBaseWarning");
        if (topSection != null) {
            base = mergeObject(base, topSection);
        }
        return base;
    }

    /**
     * 从 SEED 点位预设（{@code Points/*.json}）中解析可选禁区覆盖配置。
     * <p>优先级：
     * <ol>
     *   <li>顶层 {@code seedMainBaseRestrictedZone} / {@code seed_main_base_restricted_zone}</li>
     *   <li>{@code seed} 对象内的 {@code main_base_restricted_zone} / {@code mainBaseRestrictedZone} /
     *       {@code base_warning} / {@code restricted_radius}</li>
     *   <li>顶层 {@code main_base_restricted_zone} / {@code mainBaseRestrictedZone} /
     *       {@code base_warning} / {@code baseWarning} / {@code main_base_warning}</li>
     *   <li>顶层简写字段 {@code seed_restricted_radius} / {@code main_base_restricted_radius} /
     *       {@code restricted_radius}</li>
     * </ol>
     * 未配置任何字段时返回 {@code null}（继续沿用地图 {@code game.json} 配置）。</p>
     */
    public static @Nullable MainBaseRestrictedZoneConfig parseOptionalOverride(
        @Nullable JsonObject presetRoot,
        @Nullable MainBaseRestrictedZoneConfig fallback
    ) {
        if (presetRoot == null) {
            return null;
        }
        MainBaseRestrictedZoneConfig base = fallback == null ? defaults() : fallback;

        // 1. SEED 专用顶层对象
        JsonObject seedDedicated = findSection(presetRoot,
            "seedMainBaseRestrictedZone", "seed_main_base_restricted_zone");
        if (seedDedicated != null) {
            return mergeObject(base, seedDedicated);
        }

        // 2. seed 对象内嵌配置
        if (presetRoot.has("seed") && presetRoot.get("seed").isJsonObject()) {
            JsonObject seedObj = presetRoot.getAsJsonObject("seed");
            JsonObject nested = findSection(seedObj,
                "main_base_restricted_zone", "mainBaseRestrictedZone",
                "base_warning", "baseWarning", "main_base_warning", "mainBaseWarning");
            if (nested != null) {
                return mergeObject(base, nested);
            }
            if (hasAny(seedObj, "restricted_radius", "restrictedRadius",
                "main_base_restricted_radius", "mainBaseRestrictedRadius", "restricted_enabled")) {
                return mergeShorthand(base, seedObj);
            }
        }

        // 3. 顶层通用禁区对象
        JsonObject topSection = findSection(presetRoot,
            "main_base_restricted_zone", "mainBaseRestrictedZone",
            "base_warning", "baseWarning", "main_base_warning", "mainBaseWarning");
        if (topSection != null) {
            return mergeObject(base, topSection);
        }

        // 4. 顶层简写字段
        if (hasAny(presetRoot,
            "seed_restricted_radius", "seedRestrictedRadius",
            "main_base_restricted_radius", "mainBaseRestrictedRadius",
            "restricted_radius", "restrictedRadius",
            "seed_restricted_enabled", "main_base_restricted_enabled")) {
            return mergeShorthand(base, presetRoot);
        }

        return null;
    }

    private static MainBaseRestrictedZoneConfig mergeShorthand(
        MainBaseRestrictedZoneConfig base, JsonObject obj
    ) {
        boolean hasRadius = hasAny(obj,
            "seed_restricted_radius", "seedRestrictedRadius",
            "main_base_restricted_radius", "mainBaseRestrictedRadius",
            "restricted_radius", "restrictedRadius");
        double radius = readDouble(obj, base.radius,
            "seed_restricted_radius", "seedRestrictedRadius",
            "main_base_restricted_radius", "mainBaseRestrictedRadius",
            "restricted_radius", "restrictedRadius");
        boolean hasEnabled = hasAny(obj,
            "seed_restricted_enabled", "main_base_restricted_enabled", "restricted_enabled");
        boolean enabled = hasEnabled
            ? readBool(obj, base.enabled, "seed_restricted_enabled", "main_base_restricted_enabled", "restricted_enabled")
            : (hasRadius ? radius > 0.0 : base.enabled);
        return new MainBaseRestrictedZoneConfig(
            enabled, radius, base.checkIntervalTicks, base.titleIntervalTicks,
            base.glowTicks, base.blindnessAmplifier, base.slownessAmplifier,
            base.punishTicks, base.damagePerCheck, base.title, base.subtitle);
    }

    private static MainBaseRestrictedZoneConfig mergeObject(
        MainBaseRestrictedZoneConfig base, JsonObject obj
    ) {
        boolean hasRadius = hasAny(obj, "radius");
        double radius = readDouble(obj, base.radius, "radius");
        boolean hasEnabled = hasAny(obj, "enabled");
        boolean enabled = hasEnabled
            ? readBool(obj, base.enabled, "enabled")
            : (hasRadius ? radius > 0.0 : base.enabled);
        int checkTicks = readInt(obj, base.checkIntervalTicks,
            "check_ticks", "checkTicks", "check_interval_ticks", "checkIntervalTicks");
        int titleTicks = readInt(obj, base.titleIntervalTicks,
            "title_ticks", "titleTicks", "title_interval_ticks", "titleIntervalTicks");
        int glowTicks = readInt(obj, base.glowTicks, "glow_ticks", "glowTicks");
        int blindness = readInt(obj, base.blindnessAmplifier,
            "blindness_level", "blindnessLevel", "blindness_amplifier", "blindnessAmplifier",
            "punish_blindness", "punishBlindness");
        int slowness = readInt(obj, base.slownessAmplifier,
            "slowness_level", "slownessLevel", "slowness_amplifier", "slownessAmplifier",
            "punish_slowness", "punishSlowness");
        int punishTicks = readInt(obj, base.punishTicks, "punish_ticks", "punishTicks");
        float damage = (float) readDouble(obj, base.damagePerCheck,
            "damage_per_check", "damagePerCheck", "damage");
        String title = readString(obj, base.title, "title");
        String subtitle = readString(obj, base.subtitle, "subtitle");
        return new MainBaseRestrictedZoneConfig(
            enabled, radius, checkTicks, titleTicks, glowTicks,
            blindness, slowness, punishTicks, damage, title, subtitle);
    }

    private static @Nullable JsonObject findSection(JsonObject parent, String... keys) {
        for (String key : keys) {
            if (parent.has(key) && parent.get(key).isJsonObject()) {
                return parent.getAsJsonObject(key);
            }
        }
        return null;
    }

    private static boolean hasAny(JsonObject parent, String... keys) {
        for (String key : keys) {
            if (parent.has(key) && !parent.get(key).isJsonNull()) {
                return true;
            }
        }
        return false;
    }

    private static boolean readBool(JsonObject obj, boolean def, String... keys) {
        for (String key : keys) {
            JsonElement el = obj.get(key);
            if (el != null && el.isJsonPrimitive()) {
                try {
                    return el.getAsBoolean();
                } catch (RuntimeException ignored) {
                }
            }
        }
        return def;
    }

    private static int readInt(JsonObject obj, int def, String... keys) {
        for (String key : keys) {
            JsonElement el = obj.get(key);
            if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
                try {
                    return el.getAsInt();
                } catch (RuntimeException ignored) {
                }
            }
        }
        return def;
    }

    private static double readDouble(JsonObject obj, double def, String... keys) {
        for (String key : keys) {
            JsonElement el = obj.get(key);
            if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
                try {
                    return el.getAsDouble();
                } catch (RuntimeException ignored) {
                }
            }
        }
        return def;
    }

    private static String readString(JsonObject obj, String def, String... keys) {
        for (String key : keys) {
            JsonElement el = obj.get(key);
            if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
                return el.getAsString();
            }
        }
        return def;
    }
}
