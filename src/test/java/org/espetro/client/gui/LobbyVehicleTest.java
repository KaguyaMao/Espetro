package org.espetro.client.gui;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LobbyVehicleTest {
    @Test
    void summaryReadsResolvedVehicleData() {
        var data = JsonParser.parseString("""
            {"Type":"APC","EngineType":"Track","MaxHealth":350.0,"Mass":22.9,"MaxEnergy":5000000,
             "Seats":[{"HasThermalImaging":false},{"HasThermalImaging":true},{}],
             "Weapons":{"100MM_Cannon":{},"Cannon":{},"MainMachineGun":{}},
             "EngineInfo":{"MaxForwardSpeedRate":1.1051,"MaxBackwardSpeedRate":0.277778},
             "HasDecoy":true,"DecoyMagazineSize":4,"CollisionLevel":{"Level":3},
             "OBB":[{"Size":[1,1,1]}],"_previewIcon":"textures/vehicle.png"}
            """).getAsJsonObject();
        assertEquals(List.of(
            new LobbyVehicleSummary.Row("载具类别", "装甲车辆"),
            new LobbyVehicleSummary.Row("动力类型", "履带式"),
            new LobbyVehicleSummary.Row("最大耐久", "350"),
            new LobbyVehicleSummary.Row("车体质量", "22.9"),
            new LobbyVehicleSummary.Row("能源容量", "5000000"),
            new LobbyVehicleSummary.Row("座位", "3"),
            new LobbyVehicleSummary.Row("热成像座位", "1"),
            new LobbyVehicleSummary.Row("武器槽", "3"),
            new LobbyVehicleSummary.Row("前进速率", "1.1051"),
            new LobbyVehicleSummary.Row("倒车速率", "0.277778"),
            new LobbyVehicleSummary.Row("诱饵", "4 发"),
            new LobbyVehicleSummary.Row("碰撞等级", "3"),
            new LobbyVehicleSummary.Row("编制部署", "上限 1　刷新 8 分　兵力 8")
        ), LobbyVehicleSummary.rows(data, "上限 1　刷新 8 分　兵力 8"));
    }

    @Test
    void summaryHandlesAnEmplacementSingleSeatAndMissingFields() {
        var data = JsonParser.parseString("""
            {"Type":"Defense","Seats":{"Position":[0,0,0]},"Mass":null,
             "EngineInfo":[],"Weapons":false,"HasDecoy":false}
            """).getAsJsonObject();
        assertEquals(List.of(
            new LobbyVehicleSummary.Row("载具类别", "固定武器"),
            new LobbyVehicleSummary.Row("座位", "1"),
            new LobbyVehicleSummary.Row("诱饵", "无")
        ), LobbyVehicleSummary.rows(data));
        assertTrue(LobbyVehicleSummary.rows(null).isEmpty());
    }

    @Test
    void zoomIsBoundedAndResetsOnlyForAChangedVehicle() {
        var preview = new LobbyVehiclePreview();
        assertFalse(preview.boxes);
        assertTrue(preview.selectVehicle("dragonrise_reforge:zbd04a"));
        float fitted = preview.scaleToFit(180, 120);
        preview.zoom(1);
        assertEquals(fitted * 1.18f, preview.scaleToFit(180, 120), .001f);
        assertFalse(preview.selectVehicle("dragonrise_reforge:zbd04a"));
        preview.zoom(-1);
        assertEquals(fitted, preview.scaleToFit(180, 120), .001f);

        preview.zoom(100);
        assertEquals(fitted * 3.5f, preview.scaleToFit(180, 120), .001f);
        preview.zoom(-100);
        assertEquals(fitted * .4f, preview.scaleToFit(180, 120), .001f);
        preview.zoom(Double.NaN);
        assertEquals(fitted * .4f, preview.scaleToFit(180, 120), .001f);

        assertTrue(preview.selectVehicle("dragonrise_reforge:zsl92a"));
        assertEquals(fitted, preview.scaleToFit(180, 120), .001f);
    }
}
