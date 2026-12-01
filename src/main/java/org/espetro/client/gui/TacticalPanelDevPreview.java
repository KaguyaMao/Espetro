package org.espetro.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.espetro.client.HcrTacticalMapBridge;
import org.espetro.network.UnifiedDeployScreenPacket;
import org.espetro.network.UnifiedDeployScreenPacket.BastionItem;
import org.espetro.network.UnifiedDeployScreenPacket.ClassInfo;
import org.espetro.network.UnifiedDeployScreenPacket.LoadoutPreview;
import org.espetro.network.UnifiedDeployScreenPacket.SquadInfo;
import org.espetro.network.UnifiedDeployScreenPacket.SquadMemberInfo;
import org.espetro.network.UnifiedDeployScreenPacket.VariantInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Offline fixture for the production tactical panel. No fixture actions are sent to a server. */
final class TacticalPanelDevPreview {
    static final String MAP_NAME = "越南";
    private static final String FRIENDLY_FLAG = "pla_flag_small.png";
    private final Screen parent;
    private ResourceLocation mapTexture;
    private int textureWidth;
    private int textureHeight;
    private boolean attemptedMapLoad;

    private TacticalPanelDevPreview(Screen parent) {
        this.parent = parent;
    }

    static UnifiedDeployScreen create(Screen parent) {
        var classes = List.of(
            role("leader", "小队长", 1, false, Items.CROSSBOW, "默认装备", "观察套件"),
            role("medic", "医疗兵", 1, false, Items.BOW, "基础急救", "支援套件"),
            role("rifleman", "步枪兵", 2, false, Items.CROSSBOW, "标准型", "光学瞄具"),
            role("automatic_rifleman", "自动步枪手", 2, false, Items.BOW, "标准型"),
            role("grenadier", "掷弹兵", 2, false, Items.CROSSBOW, "标准型"),
            role("light_at", "反装甲兵", 3, true, Items.CROSSBOW, "标准型"),
            role("marksman", "精确射手", 3, false, Items.BOW, "标准型"),
            role("scout", "侦察兵", 4, false, Items.SPYGLASS, "侦察型", "远距观察"),
            role("engineer", "工兵", 4, false, Items.IRON_SHOVEL, "标准型"),
            role("sapper", "工程兵", 4, true, Items.IRON_PICKAXE, "标准型"));
        var members = List.of(
            member("ly01_lin", "小队长", 0, true, true),
            member("niko_4", "步枪兵", 0, false, false),
            member("AlphaRifle", "精确射手", 1, false, true),
            member("BravoMedic", "医疗兵", 1, false, false),
            member("CharlieCrew", "侦察兵", 2, false, true),
            member("Sokach", "工兵", 2, false, false));
        var squads = List.of(
            new SquadInfo(1, "指挥小队", members.size(), 9, false, "ly01_lin", "none", "无", members),
            new SquadInfo(2, "步兵小队", 7, 9, false),
            new SquadInfo(3, "装甲小队", 4, 6, false),
            new SquadInfo(4, "后勤小队", 7, 9, false));
        var bases = List.of(
            new BastionItem(id("main"), "主基地", "30, 70, 30", BastionItem.TYPE_MAIN, ""),
            new BastionItem(id("hab"), "河畔兵站", "620, 70, 460", BastionItem.TYPE_HAB, "HAB 可部署"),
            new BastionItem(id("rally"), "小队集结点", "940, 70, 630", BastionItem.TYPE_RALLY, ""));
        var vehicles = List.of(
            new UnifiedDeployScreenPacket.VehicleInfo("truck", "CTM131 补给车", 2, 1, 0, 5),
            new UnifiedDeployScreenPacket.VehicleInfo("ifv", "轮式步战车", 1, 0, 135, 8));
        var packet = new UnifiedDeployScreenPacket(
            "pla", "第 3 轻装甲侦察营", "摩托化部队", "", classes,
            Map.of("light_at", 1, "sapper", 1), false, "", bases, false, vehicles,
            squads, 1, 1308, "ATTACK", List.of(), 10,
            true, 0, List.of(), 0, true, "rifleman")
            .withPresentation("default", FRIENDLY_FLAG);
        return new UnifiedDeployScreen(packet).devPreview(new TacticalPanelDevPreview(parent));
    }

    private static SquadMemberInfo member(String name, String role, int group, boolean leader, boolean groupLeader) {
        return new SquadMemberInfo(id(name), name, role, leader, false, (byte) group, groupLeader);
    }

    private static UUID id(String name) {
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
    }

    private static ClassInfo role(String icon, String name, int row, boolean full, Item primary, String... variants) {
        List<VariantInfo> options = new java.util.ArrayList<>(variants.length);
        for (int index = 0; index < variants.length; index++) {
            options.add(new VariantInfo(index == 0 ? "default" : "alternate", variants[index], "",
                4, 0, loadout(index == 0 ? primary : Items.BOW)));
        }
        return new ClassInfo(icon, name, "", "", icon, "", full ? 1 : 9, true, full ? 1 : 0,
            1, 0, 0, false, 0, 0, 0, row, 0, 0, false, options);
    }

    private static LoadoutPreview loadout(Item primary) {
        return new LoadoutPreview(new ItemStack(Items.LEATHER_HELMET), new ItemStack(Items.LEATHER_CHESTPLATE),
            new ItemStack(Items.LEATHER_LEGGINGS), new ItemStack(Items.LEATHER_BOOTS),
            new ItemStack(primary), ItemStack.EMPTY, List.of(
                new ItemStack(Items.ARROW, 32), new ItemStack(Items.PAPER, 4), new ItemStack(Items.COMPASS),
                new ItemStack(Items.SHEARS), new ItemStack(Items.IRON_SHOVEL), new ItemStack(Items.SPYGLASS)));
    }

    String gridAddress(String position) {
        return switch (position) {
            case "30, 70, 30" -> "(A,1,1,1)";
            case "620, 70, 460" -> "(C,2,4,4)";
            case "940, 70, 630" -> "(D,3,1,2)";
            default -> "—";
        };
    }

    Screen parent() {
        return parent;
    }

    void drawMap(GuiGraphics graphics, int x, int y, int width, int height, double gridOpacity) {
        loadMap();
        graphics.fill(x, y, x + width, y + height, 0xFF29352D);
        if (mapTexture != null) {
            var crop = CurrentMapBackgroundRenderer.aspectFillCrop(textureWidth, textureHeight, width, height);
            graphics.blit(mapTexture, x, y, width, height, crop.u(), crop.v(),
                crop.width(), crop.height(), textureWidth, textureHeight);
        }
        for (int index = 1; index < 8; index++) {
            int gx = x + width * index / 8;
            int gy = y + height * index / 8;
            graphics.fill(gx, y, gx + 1, y + height, ((int) Math.round(51 * gridOpacity) << 24) | 0x96B8BA);
            graphics.fill(x, gy, x + width, gy + 1, ((int) Math.round(51 * gridOpacity) << 24) | 0x96B8BA);
        }
        String[] flags = {FRIENDLY_FLAG, FRIENDLY_FLAG, "neutral_flag_small.png", "usa_flag_small.png"};
        for (int index = 0; index < flags.length; index++) {
            int px = x + width * (20 + 19 * index) / 100;
            int py = y + height * (78 - 17 * index) / 100;
            graphics.renderOutline(px - 8, py - 6, 16, 12, 0xBB9FC6F5);
            HcrTacticalMapBridge.drawFactionFlag(graphics, flags[index], px - 6, py - 4, 12, 7);
        }
        graphics.renderOutline(x, y, width, height, 0xA9E7EFE6);
    }

    private void loadMap() {
        if (attemptedMapLoad) return;
        attemptedMapLoad = true;
        Minecraft mc = Minecraft.getInstance();
        var map = mc.gameDirectory.toPath().resolve("EsWorld").resolve(MAP_NAME).resolve("map.png");
        if (!Files.isRegularFile(map)) return;
        try (var input = Files.newInputStream(map)) {
            var image = NativeImage.read(input);
            textureWidth = image.getWidth();
            textureHeight = image.getHeight();
            mapTexture = mc.getTextureManager().register("espetro_dev_tactical_map", new DynamicTexture(image));
        } catch (IOException ignored) {
            // The offline preview still displays its grid and objective samples.
        }
    }

    void drawEquipment(GuiGraphics graphics, LoadoutPreview loadout, int x, int y, int width, int height) {
        graphics.drawString(Minecraft.getInstance().font, "装备预览", x + 4, y + 3, UiTheme.TEXT);
        int middle = x + width / 2 - 8;
        int row = y + Math.max(16, (height - 72) / 2);
        ItemStack[] armor = {loadout.head, loadout.chest, loadout.legs, loadout.feet};
        for (int i = 0; i < armor.length; i++) graphics.renderItem(armor[i], middle, row + i * 18);
        graphics.renderItem(loadout.mainHand, middle - 20, row + 20);
        graphics.renderItem(loadout.offHand, middle + 20, row + 20);
    }

    void close() {
        if (mapTexture != null) Minecraft.getInstance().getTextureManager().release(mapTexture);
    }
}
