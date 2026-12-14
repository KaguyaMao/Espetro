package org.espetro.network;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class EspetroServerStatusTest {

    @Test
    void activeMatchRoundTripPreservesMapModeFactionsAndIncrementsElapsed() {
        long t0 = 1_000_000L;
        EspetroServerStatus original = new EspetroServerStatus(
            1, false, "BATTLE", "xiaofenggu", "萧风谷", "RAAS", 125,
            new EspetroServerStatus.FactionInfo("us_101", "第101空降师", "us_101/flag.png"),
            new EspetroServerStatus.FactionInfo("ru_76", "第76近卫空降师", "ru_76/flag.png"),
            t0
        );
        JsonObject json = original.toJson();
        EspetroServerStatus parsed = EspetroServerStatus.fromJson(json, t0);
        assertNotNull(parsed);
        assertFalse(parsed.lobbyWaiting());
        assertEquals("xiaofenggu", parsed.mapFolder());
        assertEquals("萧风谷", parsed.mapDisplayName());
        assertEquals("RAAS", parsed.objectiveMode());
        assertEquals(125, parsed.elapsedSeconds());
        assertEquals(135, parsed.currentElapsedSeconds(t0 + 10_000L));
        assertNotNull(parsed.factionA());
        assertEquals("第101空降师", parsed.factionA().name());
        assertEquals("us_101/flag.png", parsed.factionA().flagImage());
        assertNotNull(parsed.factionB());
        assertEquals("第76近卫空降师", parsed.factionB().name());
        assertEquals("ru_76/flag.png", parsed.factionB().flagImage());
    }

    @Test
    void lobbyStatusRoundTripReportsZeroElapsedEvenLater() {
        long t0 = 2_000_000L;
        EspetroServerStatus lobby = new EspetroServerStatus(
            1, true, "LOBBY", "", "主城大厅", "LOBBY", 0, null, null, t0);
        EspetroServerStatus parsed = EspetroServerStatus.fromJson(lobby.toJson(), t0);
        assertNotNull(parsed);
        assertTrue(parsed.lobbyWaiting());
        assertEquals(0, parsed.currentElapsedSeconds(t0 + 60_000L));
        assertNull(parsed.factionA());
        assertNull(parsed.factionB());
    }

    @Test
    void formattingAndUnsupportedFallbackBehaveCleanly() {
        assertEquals("00:00", EspetroServerStatus.formatElapsed(0));
        assertEquals("05:09", EspetroServerStatus.formatElapsed(309));
        assertEquals("1:02:03", EspetroServerStatus.formatElapsed(3723));
        assertEquals("SEED 火力侦察", EspetroServerStatus.formatModeLabel("seed"));
        assertEquals("RAAS 随机推进", EspetroServerStatus.formatModeLabel("RAAS"));
        assertEquals("AAS 攻防模式", EspetroServerStatus.formatModeLabel("AAS"));
        assertEquals("主城等待", EspetroServerStatus.formatModeLabel("LOBBY"));
        assertNull(EspetroServerStatus.fromJson(null, 0L));
    }

    @Test
    void flagResolutionFindsFilesInEsFactionsFlagsDirectory(@TempDir Path tempDir) throws Exception {
        Path flagsDir = tempDir.resolve("EsFactions/flags");
        Files.createDirectories(flagsDir);
        Path usaFlag = flagsDir.resolve("usa_flag_small.png");
        Files.write(usaFlag, new byte[] {1, 2, 3});

        // Direct invocation via reflection keeps test in network package while verifying client package-private resolver
        var method = Class.forName("org.espetro.client.gui.MultiplayerTextureCache")
            .getDeclaredMethod("resolveFlagFile", Path.class, String.class);
        method.setAccessible(true);

        assertEquals(usaFlag, method.invoke(null, tempDir, "usa_flag_small.png"));
        assertEquals(usaFlag, method.invoke(null, tempDir, "flags/usa_flag_small.png"));
        assertEquals(usaFlag, method.invoke(null, tempDir, "usa_flag_small"));
        assertEquals(usaFlag, method.invoke(null, tempDir, "USA_FLAG_SMALL.PNG"));
        assertNull(method.invoke(null, tempDir, "../secret.png"));
    }
}
