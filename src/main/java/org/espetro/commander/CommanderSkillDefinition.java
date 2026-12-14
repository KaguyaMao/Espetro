package org.espetro.commander;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 不可变指挥官技能定义模型。
 *
 * <p>脱离 KubeJS / Rhino 后以纯 Java 定义并通过 {@link CommanderSkillRegistry} 统一管理，
 * 支持按角色、触发类型与冷却时间进行静态与动态校验。</p>
 */
public final class CommanderSkillDefinition {

    public enum TriggerType {
        /** 立即在玩家当前位置或全局触发（如无人机侦测）。 */
        ACTIVATE("activate"),
        /** 在战术地图选择单点坐标触发（如 155 定点炮击）。 */
        TARGET_POINT("target_map"),
        /** 在战术地图绘制起止线段触发（如 155 徐进弹幕）。 */
        TARGET_LINE("artillery_line");

        private final String wireName;

        TriggerType(String wireName) {
            this.wireName = wireName;
        }

        public String wireName() {
            return wireName;
        }

        public boolean requiresTargetMap() {
            return this == TARGET_POINT || this == TARGET_LINE;
        }
    }

    private final String id;
    private final String displayName;
    private final String description;
    private final String stats;
    private final String icon;
    private final TriggerType triggerType;
    private final int cooldownSeconds;
    private final boolean enabled;
    private final Set<SkillUserRole> allowedRoles;

    private CommanderSkillDefinition(Builder builder) {
        this.id = builder.id;
        this.displayName = builder.displayName == null || builder.displayName.isBlank()
            ? builder.id : builder.displayName;
        this.description = builder.description == null ? "" : builder.description;
        this.stats = builder.stats == null ? "" : builder.stats;
        this.icon = builder.icon == null ? "" : builder.icon.trim();
        this.triggerType = builder.triggerType == null ? TriggerType.ACTIVATE : builder.triggerType;
        this.cooldownSeconds = Math.max(0, builder.cooldownSeconds);
        this.enabled = builder.enabled;
        this.allowedRoles = builder.allowedRoles.isEmpty()
            ? Collections.unmodifiableSet(SkillUserRole.defaultRoles())
            : Collections.unmodifiableSet(EnumSet.copyOf(builder.allowedRoles));
    }

    public static Builder builder(String id) {
        return new Builder(id);
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public String stats() {
        return stats;
    }

    public String icon() {
        return icon;
    }

    public TriggerType triggerType() {
        return triggerType;
    }

    public String triggerWire() {
        return triggerType.wireName();
    }

    public boolean isTargetMapTrigger() {
        return triggerType.requiresTargetMap();
    }

    public int cooldownSeconds() {
        return cooldownSeconds;
    }

    public boolean enabled() {
        return enabled;
    }

    public Set<SkillUserRole> allowedRoles() {
        return allowedRoles;
    }

    public boolean allows(SkillUserRole role) {
        return role != null && allowedRoles.contains(role);
    }

    public boolean allowsCommander() {
        return allows(SkillUserRole.COMMANDER);
    }

    public boolean allowsSquadLeader() {
        return allows(SkillUserRole.SQUAD_LEADER);
    }

    public String allowedRolesWire() {
        return allowedRoles.stream()
            .map(SkillUserRole::wireName)
            .collect(Collectors.joining(","));
    }

    public static final class Builder {
        private final String id;
        private String displayName = "";
        private String description = "";
        private String stats = "";
        private String icon = "";
        private TriggerType triggerType = TriggerType.ACTIVATE;
        private int cooldownSeconds = 60;
        private boolean enabled = true;
        private final EnumSet<SkillUserRole> allowedRoles = EnumSet.noneOf(SkillUserRole.class);

        private Builder(String rawId) {
            String trimmed = rawId == null ? "" : rawId.trim().toLowerCase(Locale.ROOT);
            if (trimmed.isEmpty() || trimmed.length() > 128) {
                throw new IllegalArgumentException("非法指挥官技能 ID: " + rawId);
            }
            this.id = trimmed;
        }

        public Builder displayName(String displayName) {
            this.displayName = displayName;
            return this;
        }

        public Builder description(String description) {
            this.description = description;
            return this;
        }

        public Builder stats(String stats) {
            this.stats = stats;
            return this;
        }

        public Builder icon(String icon) {
            this.icon = icon;
            return this;
        }

        public Builder trigger(TriggerType triggerType) {
            this.triggerType = triggerType;
            return this;
        }

        public Builder cooldownSeconds(int cooldownSeconds) {
            this.cooldownSeconds = Math.max(0, cooldownSeconds);
            return this;
        }

        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        public Builder usableBy(SkillUserRole... roles) {
            this.allowedRoles.clear();
            if (roles != null) {
                for (SkillUserRole role : roles) {
                    if (role != null) {
                        this.allowedRoles.add(role);
                    }
                }
            }
            return this;
        }

        public CommanderSkillDefinition build() {
            return new CommanderSkillDefinition(this);
        }
    }
}
