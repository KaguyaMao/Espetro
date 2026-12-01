package org.espetro.client.gui;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** Short display values derived from the resolved SBW vehicle response. */
final class LobbyVehicleSummary {
    private LobbyVehicleSummary() {}

    record Row(String label, String value) {}

    static List<Row> rows(JsonObject data) {
        return rows(data, "");
    }

    static List<Row> rows(JsonObject data, String deploymentDescription) {
        var rows = new ArrayList<Row>();
        if (data != null) {
            add(rows, "载具类别", vehicleType(text(data, "Type")));
            add(rows, "动力类型", engineType(text(data, "EngineType")));
            add(rows, "最大耐久", number(data, "MaxHealth"));
            add(rows, "车体质量", number(data, "Mass"));
            add(rows, "能源容量", number(data, "MaxEnergy"));
            addSeats(rows, data.get("Seats"));

            JsonObject weapons = object(data.get("Weapons"));
            if (weapons != null) add(rows, "武器槽", Integer.toString(weapons.size()));

            JsonObject engine = object(data.get("EngineInfo"));
            if (engine != null) {
                add(rows, "前进速率", number(engine, "MaxForwardSpeedRate"));
                add(rows, "倒车速率", number(engine, "MaxBackwardSpeedRate"));
            }
            addDecoys(rows, data);

            JsonObject collision = object(data.get("CollisionLevel"));
            if (collision != null) add(rows, "碰撞等级", number(collision, "Level"));
        }
        if (deploymentDescription != null) add(rows, "编制部署", deploymentDescription.strip());
        return List.copyOf(rows);
    }

    private static void addSeats(List<Row> rows, JsonElement element) {
        if (element == null) return;
        int seats = 0;
        int thermal = 0;
        if (element.isJsonArray()) {
            for (JsonElement entry : element.getAsJsonArray()) {
                JsonObject seat = object(entry);
                if (seat == null) continue;
                seats++;
                if (Boolean.TRUE.equals(flag(seat, "HasThermalImaging"))) thermal++;
            }
        } else if (element.isJsonObject()) {
            // SBW also accepts one seat specified directly, as used by emplacements.
            seats = 1;
            if (Boolean.TRUE.equals(flag(element.getAsJsonObject(), "HasThermalImaging"))) thermal++;
        } else {
            return;
        }
        add(rows, "座位", Integer.toString(seats));
        if (thermal > 0) add(rows, "热成像座位", Integer.toString(thermal));
    }

    private static void addDecoys(List<Row> rows, JsonObject data) {
        Boolean hasDecoy = flag(data, "HasDecoy");
        if (hasDecoy == null) return;
        if (!hasDecoy) {
            add(rows, "诱饵", "无");
            return;
        }
        Boolean smoke = flag(data, "SmokeDecoy");
        String label = Boolean.TRUE.equals(smoke) ? "烟幕" : "诱饵";
        String magazine = number(data, "DecoyMagazineSize");
        add(rows, label, magazine.isBlank() || "0".equals(magazine) ? "有" : magazine + " 发");
    }

    private static void add(List<Row> rows, String label, String value) {
        if (!value.isBlank()) rows.add(new Row(label, value));
    }

    private static JsonObject object(JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String text(JsonObject data, String key) {
        var value = data.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
            ? value.getAsString() : "";
    }

    private static String number(JsonObject data, String key) {
        var value = data.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return "";
        String number = value.getAsString();
        return number.matches("-?\\d+\\.0+") ? number.substring(0, number.indexOf('.')) : number;
    }

    private static Boolean flag(JsonObject data, String key) {
        var value = data.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
            ? value.getAsBoolean() : null;
    }

    private static String vehicleType(String type) {
        return switch (type) {
            case "APC" -> "装甲车辆";
            case "Artillery" -> "火炮";
            case "Car" -> "轻型车辆";
            case "Defense" -> "固定武器";
            case "Drone" -> "无人机";
            case "Helicopter" -> "直升机";
            case "Tank" -> "坦克";
            default -> type;
        };
    }

    private static String engineType(String type) {
        return switch (type) {
            case "Fixed" -> "固定式";
            case "Helicopter" -> "旋翼";
            case "Track" -> "履带式";
            case "Wheel" -> "轮式";
            default -> type;
        };
    }
}
