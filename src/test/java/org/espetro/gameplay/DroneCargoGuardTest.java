package org.espetro.gameplay;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 无人机禁止挂载爆炸物拦截规则单元测试。
 */
class DroneCargoGuardTest {

    @AfterEach
    void tearDown() {
        DroneCargoGuard.resetDefaults();
    }

    @Test
    void blocksAllDefaultExplosiveCargoOnDrone() {
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:c4_bomb"));
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:rpg_rocket_standard"));
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:rpg_rocket_tbg"));
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:rgo_grenade"));
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:grenade_40mm"));
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:mortar_shell"));
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:tm_62"));
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:blu_43_mine"));
    }

    @Test
    void allowsMedicalKitAndNonDroneEntities() {
        assertFalse(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:medical_kit"));
        assertFalse(DroneCargoGuard.isBlockedCargo("superbwarfare:humvee", "superbwarfare:c4_bomb"));
        assertFalse(DroneCargoGuard.isBlockedCargo("minecraft:villager", "superbwarfare:rgo_grenade"));
    }

    @Test
    void supportsRuntimeBlacklistCustomizationAndReset() {
        DroneCargoGuard.addBlockedItem("superbwarfare:medical_kit");
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:medical_kit"));

        DroneCargoGuard.removeBlockedItem("superbwarfare:c4_bomb");
        assertFalse(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:c4_bomb"));

        DroneCargoGuard.resetDefaults();
        assertTrue(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:c4_bomb"));
        assertFalse(DroneCargoGuard.isBlockedCargo("superbwarfare:drone", "superbwarfare:medical_kit"));
    }
}
