package org.espetro.commander;

/**
 * 指挥官技能执行器契约。
 */
@FunctionalInterface
public interface CommanderSkillHandler {
    /**
     * 执行技能逻辑。
     *
     * @return {@code true} 表示技能成功生效并应进入冷却；{@code false} 表示执行失败不扣冷却
     */
    boolean execute(CommanderSkillContext context);
}
