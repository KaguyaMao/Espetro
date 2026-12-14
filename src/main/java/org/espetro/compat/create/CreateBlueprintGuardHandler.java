package org.espetro.compat.create;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.espetro.Espetro;
import org.espetro.bastion.FortificationManager;

import java.util.UUID;

/**
 * 受控 Create 工事蓝图防泄漏事件守卫。
 *
 * <p>确保临时签发的工事蓝图无法被丢弃、无法因死亡掉落、无法被塞入箱子或蓝图大炮，
 * 且玩家切维/登出/关闭预览时自动销毁并归还原有装备。</p>
 */
@Mod.EventBusSubscriber(modid = Espetro.MOD_ID)
public final class CreateBlueprintGuardHandler {

    private CreateBlueprintGuardHandler() {
    }

    /** 玩家按 Q 丢出受控蓝图：拦截掉落、直接取消本次工事部署并恢复原装备。 */
    @SubscribeEvent
    public static void onItemToss(ItemTossEvent event) {
        ItemEntity entity = event.getEntity();
        if (entity == null || !CreateBlueprintNbt.isManagedBlueprint(entity.getItem())) {
            return;
        }
        event.setCanceled(true);
        entity.discard();
        if (event.getPlayer() instanceof ServerPlayer player) {
            UUID token = CreateBlueprintNbt.getToken(entity.getItem());
            FortificationManager.getInstance().cancelPreview(player, token);
            player.displayClientMessage(Component.literal("§7已取消工事蓝图部署。"), true);
        }
    }

    /** 玩家死亡前立刻回收受控蓝图，避免在战场上掉落蓝图物品。 */
    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            FortificationManager.getInstance().cancelActivePreviewForPlayer(player);
        }
    }

    /** 玩家登出或切换维度时回收受控蓝图。 */
    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            FortificationManager.getInstance().cancelActivePreviewForPlayer(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            FortificationManager.getInstance().cancelActivePreviewForPlayer(player);
        }
    }

    /** 玩家打开任意非自身背包容器（箱子、载具、蓝图大炮等）时立刻终止蓝图预览并回收物品。 */
    @SubscribeEvent
    public static void onContainerOpen(PlayerContainerEvent.Open event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (event.getContainer() != player.inventoryMenu) {
            boolean hadManaged = FortificationManager.getInstance().hasCreatePreview(player.getUUID())
                || CreateBlueprintBridge.removeAllManagedFromInventory(player);
            if (hadManaged) {
                FortificationManager.getInstance().cancelActivePreviewForPlayer(player);
            }
        }
    }

    /** 每 10 tick 轻检非玩家容器与超期会话，兜底清除任何意外滞留的受控蓝图。 */
    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        if ((player.tickCount & 15) != 0) {
            return;
        }
        // 清理打开的外部容器槽位中混入的任何受控蓝图
        if (player.containerMenu != player.inventoryMenu) {
            boolean dirty = false;
            for (Slot slot : player.containerMenu.slots) {
                if (slot.container != player.getInventory()
                    && CreateBlueprintNbt.isManagedBlueprint(slot.getItem())) {
                    slot.set(ItemStack.EMPTY);
                    dirty = true;
                }
            }
            if (dirty) {
                player.containerMenu.broadcastChanges();
            }
        }
        // 若服务端预览已过期/不存在但身上仍残留受控蓝图，立刻销毁
        if (!FortificationManager.getInstance().hasCreatePreview(player.getUUID())) {
            CreateBlueprintBridge.removeAllManagedFromInventory(player);
        }
    }
}
