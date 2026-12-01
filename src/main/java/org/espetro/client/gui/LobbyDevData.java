package org.espetro.client.gui;

import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import org.espetro.compat.LobbyEquipmentData;
import org.espetro.mapconfig.LobbyMapCatalog;
import org.espetro.mapconfig.SpawnPointsSnapshot;
import org.espetro.network.LobbyQueryPacket;
import org.espetro.network.PartyListPacket;
import org.espetro.network.RoundReport;
import org.espetro.team.LobbyArchive;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Fixed data for the existing UI preview command. This never sends requests to a server. */
final class LobbyDevData {
    private static final UUID ID = new UUID(0, 51);
    private static final LobbyMapCatalog.Bounds BOUNDS = new LobbyMapCatalog.Bounds(0, 0, 2558, 1534);
    private static final LobbyArchive.Summary ROUND = new LobbyArchive.Summary(ID, 1796040000000L, "越南", "AAS",
        "ATTACK", new LobbyArchive.Faction("第 3 轻装甲侦察营", "pla_flag_small.png"),
        new LobbyArchive.Faction("第 1 步兵师", "usa_flag_small.png"), 186, 0, 51120, BOUNDS);

    private LobbyDevData() {}

    static Object get(LobbyQueryPacket request) {
        return switch (request.page()) {
            case "profile" -> new LobbyQueryPacket.Profile("STM服务器欢迎您",
                new RoundReport.Score(18450, 12380, 7600, 6250), 8932320, false);
            case "factions" -> List.of(new LobbyQueryPacket.Row("pla", "第 3 轻装甲侦察营", "中国人民解放军", "pla_flag_small.png", ""),
                new LobbyQueryPacket.Row("usa", "第 1 步兵师", "美国陆军", "usa_flag_small.png", ""),
                new LobbyQueryPacket.Row("rus", "第 49 旅", "俄罗斯陆军", "ru_flag_small.png", ""));
            case "kits" -> List.of(new LobbyQueryPacket.Row("rifleman", "步枪兵", "直接作战", "", "rifleman"),
                new LobbyQueryPacket.Row("medic", "医疗兵", "支援", "", "medic"),
                new LobbyQueryPacket.Row("driver", "车组成员", "载具操作", "", "crewman"));
            case "kit" -> JsonParser.parseString("""
                {"name":"步枪兵","variants":{"standard":{"name":"标准型","description":"小队步枪装备",
                "inventory":[{"name":"{\\\"text\\\":\\\"QBZ-191\\\"}","count":1,"_gun":"cib:qbz191","stack":"{id:'tacz:modern_kinetic_gun',Count:1b,tag:{GunId:'cib:qbz191'}}"},
                {"name":"{\\\"text\\\":\\\"绷带\\\"}","count":2,"itemId":"minecraft:paper"}]},
                "scope":{"name":"光学瞄具","inventory":[{"name":"{\\\"translate\\\":\\\"item.tacz.modern_kinetic_gun\\\"}","count":1,"_gun":"cib:qbz191",
                "stack":"{id:'tacz:modern_kinetic_gun',Count:1b,tag:{GunId:'cib:qbz191',AttachmentSCOPE:{id:'tacz:attachment',Count:1b,tag:{AttachmentId:'cib:qmk171'}}}}"}]}}}
                """);
            case "weapons" -> List.of(row("cib:qbz191", "QBZ-191", "突击步枪"), row("cib:qsz92", "QSZ-92", "手枪"));
            case "weapon" -> JsonParser.parseString("""
                {"rpm":750,"ammo_amount":30,"draw_time":0.3,"aim_time":0.12,"weight":3.4,"inaccuracy":{"aim":0.125},"fire_mode":["auto","semi"],
                "bullet":{"damage":8,"speed":265,"life":0.75,"extra_damage":{"damage_adjust":[
                {"distance":40,"damage":8},{"distance":60,"damage":7},{"distance":"infinite","damage":6}]}},
                "recoil":{"pitch":[{"time":0,"value":[0.4,0.4]},{"time":0.25,"value":[-0.125,-0.125]},
                {"time":0.33,"value":[0,0]}],"yaw":[{"time":0,"value":[-0.25,0.25]},{"time":0.33,"value":[0,0]}]}}
                """);
            case "vehicles" -> List.of(row("dragonrise_reforge:zbd04a", "ZBD04A", "上限 1　刷新 8 分　兵力 8"),
                row("dragonrise_reforge:zsl92a", "ZSL92A", "上限 2　刷新 5 分　兵力 6"));
            case "vehicle" -> vehicle(request.key());
            case "maps" -> List.of(row("越南", "越南", "2558 × 1534 格　AAS 3 套"),
                row("island", "群岛", "3000 × 3000 格　AAS 2 套 / RAAS 2 套"),
                row("server_battlefield", "北部战区", "1800 × 1800 格　AAS 2 套"));
            case "map" -> new LobbyQueryPacket.MapDetail(request.key(), "AAS", BOUNDS,
                List.of(new LobbyQueryPacket.Base(true, new SpawnPointsSnapshot.Point(270, 64, 1300, 0, "西南主基地")),
                    new LobbyQueryPacket.Base(false, new SpawnPointsSnapshot.Point(2180, 68, 260, 0, "东北主基地"))),
                List.of(new LobbyMapCatalog.Route("河畔村", "AAS", "河畔村", List.of(
                    new LobbyMapCatalog.Point("河畔村", 1, 675, 1110),
                    new LobbyMapCatalog.Point("变电站 A", 2, 1320, 790),
                    new LobbyMapCatalog.Point("北部哨站", 3, 1945, 350)))), "", "");
            case "archive" -> List.of(ROUND, new LobbyArchive.Summary(new UUID(0, 52), 1796020000000L, "island",
                "RAAS", "DEFEND", ROUND.attack(), ROUND.defend(), 0, 136, 39000, BOUNDS));
            case "replay" -> replay(request.offset());
            default -> null;
        };
    }

    private static Object vehicle(String key) {
        ResourceLocation id = ResourceLocation.tryParse(key);
        if (id != null) {
            var resource = Minecraft.getInstance().getResourceManager().getResource(
                new ResourceLocation(id.getNamespace(), "sbw/vehicles/" + id.getPath() + ".json"));
            if (resource.isPresent()) {
                try (var reader = resource.get().openAsReader()) {
                    return LobbyEquipmentData.vehicleView(JsonParser.parseReader(reader).getAsJsonObject());
                } catch (java.io.IOException | RuntimeException ignored) {
                    // Keep the offline preview available without the vehicle pack.
                }
            }
        }
        return JsonParser.parseString("""
                {"_previewIcon":"dragonrise_reforge:textures/vehicle_icon/zbd04a_icon.png",
                "MaxHealth":350,"Weapons":{"Cannon":{"Name":"30 mm 机炮","RPM":330,"Damage":75,
                "AmmoType":[{"Ammo":"穿甲"},{"Ammo":"高爆","Override":{"Damage":30,"ExplosionRadius":5}}]},
                "MachineGun":{"Name":"并列机枪","RPM":800,"Damage":8}},
                "OBB":[{"Part":"车体","Position":[0,1.3,0],"Size":[1.7,0.8,2.5]}],
                "CollisionLevel":{"Level":3},"DamageModifiers":["全部伤害 × 0.2"]}
                """);
    }

    private static LobbyQueryPacket.Replay replay(int tick) {
        var tickets = new ArrayList<RoundReport.Ticket>();
        var reason = RoundReport.Reason.of(RoundReport.Cause.CAPTURE, "据点票数变动");
        for (int i = 1; i <= 14; i++) {
            tickets.add(new RoundReport.Ticket(i * 3500, true, 600 - (i - 1) * 25, 600 - i * 25, reason));
            tickets.add(new RoundReport.Ticket(i * 3500 + 100, false, 600 - (i - 1) * 40, 600 - i * 40, reason));
        }
        int frame = (tick / 1200) * 1200;
        return new LobbyQueryPacket.Replay(ROUND, BOUNDS, 600, 600, tickets, new LobbyArchive.Frame(frame, List.of(
            new LobbyArchive.Position(ID, "ly01_lin", "ATTACK", "preview", 300 + frame / 60.0, 64, 1100),
            new LobbyArchive.Position(new UUID(0, 61), "Morrow", "DEFEND", "preview", 2000 - frame / 60.0, 65, 420))));
    }

    static PartyListPacket parties() {
        return new PartyListPacket(List.of(
            new PartyListPacket.PartyInfo(ID, "ly01_lin", 2, false, false, ID, List.of("ly01_lin", "niko_4")),
            new PartyListPacket.PartyInfo(new UUID(0, 53), "Morrow", 2, false, false, null, List.of())), 4, ID, true);
    }

    static LobbyQueryPacket.PartyPresence partyPresence() {
        return new LobbyQueryPacket.PartyPresence(null,
            List.of(row("morrow", "Morrow", ""), row("bravo", "BravoMedic", ""), row("alpha", "AlphaRifle", "等待回应")));
    }

    private static LobbyQueryPacket.Row row(String id, String name, String detail) {
        return new LobbyQueryPacket.Row(id, name, detail);
    }
}
