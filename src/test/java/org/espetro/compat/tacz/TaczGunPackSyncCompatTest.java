package org.espetro.compat.tacz;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class TaczGunPackSyncCompatTest {

    @AfterEach
    void cleanup() {
        TaczGunPackSyncCompat.invalidateCache();
    }

    @Test
    void reusesPreparedSyncForSameCacheReferenceAndRebuildsOnForceRefreshOrChange() throws Exception {
        Map<String, Map<String, String>> raw = new LinkedHashMap<>();
        Map<String, String> guns = new LinkedHashMap<>();
        guns.put("tacz:ak47", "{\"damage\":10}");
        raw.put("GUN_DATA", guns);

        TaczGunPackSyncCompat.PreparedSync first = TaczGunPackSyncCompat.prepareFromRawCache(raw, false);
        TaczGunPackSyncCompat.PreparedSync second = TaczGunPackSyncCompat.prepareFromRawCache(raw, false);
        assertSame(first, second, "同一份未变更缓存应直接复用分片结果与 CRC32");

        // 强制刷新（模拟 /reload）必须重建
        TaczGunPackSyncCompat.PreparedSync refreshed = TaczGunPackSyncCompat.prepareFromRawCache(raw, true);
        assertNotSame(first, refreshed);
        assertEquals(first.checksum(), refreshed.checksum());

        // 内容条数变更也必须触发重建
        guns.put("tacz:m4a1", "{\"damage\":9}");
        TaczGunPackSyncCompat.PreparedSync updated = TaczGunPackSyncCompat.prepareFromRawCache(raw, false);
        assertNotSame(refreshed, updated);
    }
}
