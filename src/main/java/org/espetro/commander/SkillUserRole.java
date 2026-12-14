package org.espetro.commander;

import javax.annotation.Nullable;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * 指挥官技能允许的调用者角色。
 */
public enum SkillUserRole {
    COMMANDER("commander"),
    SQUAD_LEADER("squad_leader");

    private final String wireName;

    SkillUserRole(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    /** 默认仅指挥官可用。 */
    public static Set<SkillUserRole> defaultRoles() {
        return EnumSet.of(COMMANDER);
    }

    /** 解析角色字符串，支持中英文别名。 */
    @Nullable
    public static SkillUserRole parse(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "commander", "cmd", "指挥官" -> COMMANDER;
            case "squad_leader", "squadleader", "leader", "sl", "队长", "小队长" -> SQUAD_LEADER;
            default -> null;
        };
    }
}
