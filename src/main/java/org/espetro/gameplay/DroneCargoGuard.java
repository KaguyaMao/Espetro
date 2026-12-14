package org.espetro.gameplay;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import org.espetro.Espetro;
import org.esradial.es.net.SlidingWindowRateLimiter;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 无人机爆炸物挂载拦截器（纯 Java，取代原 {@code 10_espetro_drone_no_explosive_cargo.js}）。
 *
 * <p>在实体交互阶段拦截对 {@code superbwarfare:drone} 挂载 C4/火箭弹/手雷/迫击炮弹/地雷等高爆弹药，
 * 既不消耗物品也允许空手取回与非爆炸物（如医疗包）正常使用。</p>
 */
@Mod.EventBusSubscriber(modid = Espetro.MOD_ID)
public final class DroneCargoGuard {

    public static final String DRONE_ENTITY_ID = "superbwarfare:drone";

    private static final Set<String> DEFAULT_BLOCKED_ITEMS = Set.of(
        "superbwarfare:c4_bomb",
        "superbwarfare:rpg_rocket_standard",
        "superbwarfare:rpg_rocket_tbg",
        "superbwarfare:rgo_grenade",
        "superbwarfare:grenade_40mm",
        "superbwarfare:mortar_shell",
        "superbwarfare:tm_62",
        "superbwarfare:blu_43_mine"
    );

    private static final Set<String> BLOCKED_ITEMS = ConcurrentHashMap.newKeySet();
    private static final SlidingWindowRateLimiter MESSAGE_COOLDOWN = new SlidingWindowRateLimiter(3000L, 1);

    static {
        BLOCKED_ITEMS.addAll(DEFAULT_BLOCKED_ITEMS);
    }

    private DroneCargoGuard() {
    }

    /** 判断给定目标实体 ID 与手持物品 ID 是否触发禁止挂载拦截（纯函数，支持单元测试）。 */
    public static boolean isBlockedCargo(String entityTypeId, String itemId) {
        return DRONE_ENTITY_ID.equals(entityTypeId)
            && itemId != null
            && BLOCKED_ITEMS.contains(itemId);
    }

    public static Set<String> blockedItems() {
        return Collections.unmodifiableSet(BLOCKED_ITEMS);
    }

    public static void addBlockedItem(String itemId) {
        if (itemId != null && !itemId.isBlank()) {
            BLOCKED_ITEMS.add(itemId.trim());
        }
    }

    public static void removeBlockedItem(String itemId) {
        if (itemId != null) {
            BLOCKED_ITEMS.remove(itemId.trim());
        }
    }

    public static void resetDefaults() {
        BLOCKED_ITEMS.clear();
        BLOCKED_ITEMS.addAll(DEFAULT_BLOCKED_ITEMS);
        MESSAGE_COOLDOWN.clearAll();
    }

    public static void clearPlayerCooldown(UUID playerId) {
        if (playerId != null) {
            MESSAGE_COOLDOWN.clearPlayer(playerId);
        }
    }

    @SubscribeEvent
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().isClientSide() || event.getTarget() == null) {
            return;
        }
        ItemStack stack = event.getItemStack();
        if (stack.isEmpty()) {
            return;
        }
        ResourceLocation entityKey = ForgeRegistries.ENTITY_TYPES.getKey(event.getTarget().getType());
        ResourceLocation itemKey = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (entityKey == null || itemKey == null) {
            return;
        }
        if (!isBlockedCargo(entityKey.toString(), itemKey.toString())) {
            return;
        }

        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.FAIL);

        if (event.getEntity() instanceof ServerPlayer player
            && MESSAGE_COOLDOWN.tryAcquire(player.getUUID())) {
            player.level().playSound(null, player.blockPosition(),
                SoundEvents.VILLAGER_NO, SoundSource.PLAYERS, 0.7F, 0.9F);
            player.sendSystemMessage(Component.literal(
                "§c这架无人机不能携带爆炸物类弹药（C4 / 火箭弹 / 手雷 / 迫击炮弹 / 地雷）。"));
        }
    }
}
