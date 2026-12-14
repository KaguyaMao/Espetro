package org.espetro.tips;

import org.espetro.client.gui.InGameTipSeenStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class InGameTipConfigTest {

    @Test
    void defaultConfigContainsAllTwentyFourTipsWithExpectedDurations() {
        InGameTipConfig cfg = InGameTipConfig.createDefault();
        assertTrue(cfg.enabled);
        assertEquals(24, cfg.tips.size());

        List<String> onboardingIds = List.of(
            InGameTipIds.FIRST_JOIN_SERVER,
            InGameTipIds.FIRST_JOIN_MATCH,
            InGameTipIds.FIRST_DEPLOY,
            InGameTipIds.FIRST_VEHICLE_MOUNT,
            InGameTipIds.FIRST_ENTER_FOB,
            InGameTipIds.FIRST_FORTIFICATION_DEPLOYED,
            InGameTipIds.FIRST_SQUAD_LEADER,
            InGameTipIds.FIRST_FIRETEAM_LEADER,
            InGameTipIds.FIRST_COMMANDER,
            InGameTipIds.FIRST_LEADER_DEPLOYED,
            InGameTipIds.FIRST_TACTICAL_RADIAL,
            InGameTipIds.FIRST_VEHICLE_WHEEL,
            InGameTipIds.FIRST_RESUPPLY_WHEEL,
            InGameTipIds.FIRST_CREWMAN_CLASS,
            InGameTipIds.FIRST_LOGISTICS_VEHICLE,
            InGameTipIds.FIRST_COMBAT_VEHICLE_CONTROLS,
            InGameTipIds.FIRST_DOWNED
        );
        for (String id : onboardingIds) {
            InGameTipConfig.TipEntry entry = cfg.find(id);
            assertNotNull(entry, "Missing onboarding tip: " + id);
            assertTrue(entry.isOnboarding(), "Expected ONBOARDING: " + id);
            assertEquals(0.0, entry.effectiveDurationSeconds(cfg.defaultPersistentDurationSeconds),
                "Onboarding tip should stay until dismissed: " + id);
        }

        List<String> persistentIds = List.of(
            InGameTipIds.FIRETEAM_ASSIGNED,
            InGameTipIds.ROLE_DEMOTED,
            InGameTipIds.PROMOTED_FIRETEAM_LEADER,
            InGameTipIds.PROMOTED_SQUAD_LEADER,
            InGameTipIds.VEHICLE_SEAT_DENIED,
            InGameTipIds.VEHICLE_ENGINE_LOCKED_DEPLOY,
            InGameTipIds.SQUAD_KICKED
        );
        for (String id : persistentIds) {
            InGameTipConfig.TipEntry entry = cfg.find(id);
            assertNotNull(entry, "Missing persistent tip: " + id);
            assertFalse(entry.isOnboarding(), "Expected PERSISTENT: " + id);
            assertEquals(5.0, entry.effectiveDurationSeconds(cfg.defaultPersistentDurationSeconds),
                "Persistent tip should auto-close after 5s: " + id);
        }
    }

    @Test
    void jsonRoundTripAndLoadOrCreatePreservesCustomizations(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("espetro/tips.json");
        InGameTipConfig created = InGameTipConfig.loadOrCreate(file);
        assertTrue(Files.isRegularFile(file));
        assertEquals(24, created.tips.size());

        created.panelWidth = 260;
        created.find(InGameTipIds.FIRST_JOIN_SERVER).title = "自定义主城欢迎";
        created.find(InGameTipIds.FIRETEAM_ASSIGNED).durationSeconds = 7.5;
        Files.writeString(file, created.toJson());

        InGameTipConfig reloaded = InGameTipConfig.loadOrCreate(file);
        assertEquals(260, reloaded.panelWidth);
        assertEquals("自定义主城欢迎", reloaded.find(InGameTipIds.FIRST_JOIN_SERVER).title);
        assertEquals(7.5, reloaded.find(InGameTipIds.FIRETEAM_ASSIGNED).durationSeconds);
    }

    @Test
    void placeholderResolutionReplacesDynamicKeysAndRuntimeParams() {
        String template = "按 [{key:key.esvoice.public_voice}] 语音，按 [{key:key.espetro.class}] 开面板，"
            + "你被分配到了 {group} 组，原职位 {old_role}，保留 {unknown}";
        String resolved = InGameTipConfig.resolvePlaceholders(
            template,
            Map.of("group", "C", "old_role", "队长"),
            keyId -> switch (keyId) {
                case "key.esvoice.public_voice" -> "V";
                case "key.espetro.class" -> "Caps Lock";
                default -> "未绑定";
            }
        );
        assertEquals("按 [V] 语音，按 [Caps Lock] 开面板，你被分配到了 C 组，原职位 队长，保留 {unknown}", resolved);
    }

    @Test
    void hexColorParsingHandlesRgbArgbAndFallback() {
        assertEquals(0xFF5C8CFF, InGameTipConfig.parseHexColor("#5C8CFF", 0xFF000000));
        assertEquals(0x80FFC24B, InGameTipConfig.parseHexColor("#80FFC24B", 0xFF000000));
        assertEquals(0xFF123456, InGameTipConfig.parseHexColor("not-a-color", 0xFF123456));
    }

    @Test
    void seenStorePersistsPerScopeAndResetsCleanly(@TempDir Path tempDir) {
        Path file = tempDir.resolve("espetro-tips-seen.json");
        InGameTipSeenStore store = new InGameTipSeenStore(file);
        store.load();
        assertFalse(store.hasSeen("srv1|p1", InGameTipIds.FIRST_DEPLOY));
        assertTrue(store.markSeen("srv1|p1", InGameTipIds.FIRST_DEPLOY));
        assertFalse(store.markSeen("srv1|p1", InGameTipIds.FIRST_DEPLOY));
        assertTrue(store.hasSeen("srv1|p1", InGameTipIds.FIRST_DEPLOY));
        assertFalse(store.hasSeen("srv2|p1", InGameTipIds.FIRST_DEPLOY));

        InGameTipSeenStore reloaded = new InGameTipSeenStore(file);
        reloaded.load();
        assertTrue(reloaded.hasSeen("srv1|p1", InGameTipIds.FIRST_DEPLOY));

        reloaded.resetScope("srv1|p1");
        assertFalse(reloaded.hasSeen("srv1|p1", InGameTipIds.FIRST_DEPLOY));
    }
}
