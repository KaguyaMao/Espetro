package org.espetro.commander;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 纯 Java 指挥官技能注册中心与角色解析单元测试。
 */
class CommanderSkillRegistryTest {

    @AfterEach
    void tearDown() {
        CommanderSkillRegistry.clear();
    }

    @Test
    void builtInSkillsRegisterExpectedRolesAndTriggers() {
        BuiltInCommanderSkills.registerAll();

        CommanderSkillDefinition artillery =
            CommanderSkillRegistry.getDefinition(CommanderSkillRegistry.DEFAULT_ARTILLERY_SKILL_ID);
        assertNotNull(artillery);
        assertTrue(artillery.isTargetMapTrigger());
        assertTrue(artillery.allowsCommander());
        assertFalse(artillery.allowsSquadLeader());
        assertEquals(180, artillery.cooldownSeconds());

        CommanderSkillDefinition drone =
            CommanderSkillRegistry.getDefinition(CommanderSkillRegistry.DRONE_DETECTION_SKILL_ID);
        assertNotNull(drone);
        assertFalse(drone.isTargetMapTrigger());
        assertTrue(drone.allowsCommander());
        assertTrue(drone.allowsSquadLeader());
        assertEquals(60, drone.cooldownSeconds());
    }

    @Test
    void disabledDefinitionRemovesExistingEntry() {
        CommanderSkillDefinition enabled = CommanderSkillDefinition.builder("test_smoke")
            .displayName("烟幕弹幕")
            .trigger(CommanderSkillDefinition.TriggerType.TARGET_LINE)
            .cooldownSeconds(90)
            .build();
        CommanderSkillRegistry.register(enabled, ctx -> true);
        assertTrue(CommanderSkillRegistry.has("test_smoke"));

        CommanderSkillDefinition disabled = CommanderSkillDefinition.builder("test_smoke")
            .enabled(false)
            .build();
        CommanderSkillRegistry.register(disabled, ctx -> true);
        assertFalse(CommanderSkillRegistry.has("test_smoke"));
    }

    @Test
    void roleParserSupportsAliases() {
        assertEquals(SkillUserRole.COMMANDER, SkillUserRole.parse("commander"));
        assertEquals(SkillUserRole.COMMANDER, SkillUserRole.parse("指挥官"));
        assertEquals(SkillUserRole.SQUAD_LEADER, SkillUserRole.parse("squad_leader"));
        assertEquals(SkillUserRole.SQUAD_LEADER, SkillUserRole.parse("队长"));
        assertNull(SkillUserRole.parse("unknown"));
    }
}
