package org.espetro.commander;

import org.espetro.Espetro;

import javax.annotation.Nullable;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 纯 Java 指挥官技能注册中心，支持扩展模组注册自定义技能与处理器。
 */
public final class CommanderSkillRegistry {

    public static final String DEFAULT_ARTILLERY_SKILL_ID = "artillery_155";
    public static final String DRONE_DETECTION_SKILL_ID = "drone_detection";

    private static final Map<String, RegisteredSkill> SKILLS = new ConcurrentHashMap<>();

    public record RegisteredSkill(CommanderSkillDefinition definition, CommanderSkillHandler handler) {
    }

    private CommanderSkillRegistry() {
    }

    /** 注册或覆盖一条指挥官技能及其执行器。 */
    public static void register(CommanderSkillDefinition definition, CommanderSkillHandler handler) {
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(handler, "handler");
        if (!definition.enabled()) {
            SKILLS.remove(definition.id());
            return;
        }
        SKILLS.put(definition.id(), new RegisteredSkill(definition, handler));
        Espetro.LOGGER.info("已注册指挥官技能: {} ({}) usableBy=[{}]",
            definition.id(), definition.displayName(), definition.allowedRolesWire());
    }

    public static void unregister(String skillId) {
        if (skillId != null) {
            SKILLS.remove(skillId.trim());
        }
    }

    public static void clear() {
        SKILLS.clear();
    }

    @Nullable
    public static CommanderSkillDefinition getDefinition(@Nullable String skillId) {
        RegisteredSkill skill = get(skillId);
        return skill == null ? null : skill.definition();
    }

    @Nullable
    public static RegisteredSkill get(@Nullable String skillId) {
        if (skillId == null || skillId.isBlank()) {
            return null;
        }
        return SKILLS.get(skillId.trim());
    }

    public static boolean has(@Nullable String skillId) {
        return get(skillId) != null;
    }

    public static List<CommanderSkillDefinition> getDefinitions() {
        return SKILLS.values().stream()
            .map(RegisteredSkill::definition)
            .sorted(Comparator.comparing(CommanderSkillDefinition::id))
            .toList();
    }

    /** 执行指定技能，所有异常被兜底拦截防止拖垮服务端主循环。 */
    public static boolean execute(String skillId, CommanderSkillContext context) {
        RegisteredSkill skill = get(skillId);
        if (skill == null || context == null) {
            return false;
        }
        try {
            return skill.handler().execute(context);
        } catch (Throwable error) {
            Espetro.LOGGER.error("执行指挥官技能 {} 异常", skillId, error);
            context.tell("§c技能执行发生内部错误，请查看服务端日志。");
            return false;
        }
    }
}
