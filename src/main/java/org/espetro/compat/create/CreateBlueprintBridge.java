package org.espetro.compat.create;

import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.ModList;
import org.espetro.Espetro;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Create 6.0.8 软依赖隔离桥接器：负责受控工事蓝图的签发、安全槽位管理与原子回收。
 *
 * <p>顶层零 Create import；仅当 {@code ModList.get().isLoaded("create")} 为真时，
 * 才触碰延迟静态内部类 {@link CreateItemFactory} 构造 {@code AllItems.SCHEMATIC}。</p>
 */
public final class CreateBlueprintBridge {

    private static final String CREATE_MOD_ID = "create";

    private CreateBlueprintBridge() {
    }

    /** 记录签发蓝图时使用的槽位与原物品暂存位置，用于零丢装备还原。 */
    public record IssuedSlot(int blueprintHotbarSlot, int previousSelectedSlot, int stashedItemSlot) {
    }

    /** 运行时是否已加载 Create 模组。 */
    public static boolean isCreateLoaded() {
        try {
            return ModList.get() != null && ModList.get().isLoaded(CREATE_MOD_ID);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 为玩家签发一张受控 Create 蓝图并放入快捷栏（严格遵循零丢装备策略）。
     *
     * <ol>
     *   <li>先清理该玩家身上可能残留的旧受控蓝图；</li>
     *   <li>优先找快捷栏（0..8）空位，直接放入并切槽，不移动玩家已有武器；</li>
     *   <li>若快捷栏全满，则在主背包（9..35）找空位，把当前主手物品安全转移至该空位，
     *       再将受控蓝图放入当前主手槽位；</li>
     *   <li>若整个 36 格背包全满，则返回 {@code null}，由调用方无缝降级至原生线框预览。</li>
     * </ol>
     */
    @Nullable
    public static IssuedSlot issueManagedBlueprint(ServerPlayer player, UUID token, String fortId,
                                                   String displayName, String blueprintHash,
                                                   Vec3i bounds) {
        if (player == null || !isCreateLoaded()) {
            return null;
        }
        ItemStack blueprintStack;
        try {
            blueprintStack = CreateItemFactory.createEmptySchematicStack();
        } catch (Throwable t) {
            Espetro.LOGGER.warn("构造 Create 蓝图物品失败，降级为原生线框预览: {}", t.getMessage());
            return null;
        }
        if (blueprintStack.isEmpty()) {
            return null;
        }
        CreateBlueprintNbt.writeManagedTag(blueprintStack, player.getGameProfile().getName(),
            token, fortId, displayName, blueprintHash, bounds);

        Inventory inv = player.getInventory();
        int prevSelected = inv.selected;
        // 清理可能残留的旧受控蓝图
        removeAllManagedFromInventory(player);

        // 策略 1：优先使用快捷栏空位
        int emptyHotbar = -1;
        for (int slot = 0; slot < Inventory.getSelectionSize(); slot++) {
            if (inv.getItem(slot).isEmpty()) {
                emptyHotbar = slot;
                break;
            }
        }
        if (emptyHotbar >= 0) {
            inv.setItem(emptyHotbar, blueprintStack);
            inv.selected = emptyHotbar;
            syncCarriedAndInventory(player, emptyHotbar);
            return new IssuedSlot(emptyHotbar, prevSelected, -1);
        }

        // 策略 2：快捷栏已满，寻找主背包空位安全暂存当前主手物品
        int emptyMain = -1;
        for (int slot = Inventory.getSelectionSize(); slot < inv.items.size(); slot++) {
            if (inv.getItem(slot).isEmpty()) {
                emptyMain = slot;
                break;
            }
        }
        if (emptyMain >= 0) {
            ItemStack currentHeld = inv.getItem(prevSelected).copy();
            inv.setItem(emptyMain, currentHeld);
            inv.setItem(prevSelected, blueprintStack);
            syncCarriedAndInventory(player, prevSelected);
            return new IssuedSlot(prevSelected, prevSelected, emptyMain);
        }

        // 策略 3：36 格背包全满，绝不覆写玩家装备，返回 null 降级原生预览
        return null;
    }

    /** 回收受控蓝图并按 {@link IssuedSlot} 还原玩家原主手物品与快捷栏选中槽位。 */
    public static void reclaimManagedBlueprint(ServerPlayer player, @Nullable IssuedSlot issued) {
        if (player == null) {
            return;
        }
        Inventory inv = player.getInventory();
        removeAllManagedFromInventory(player);

        if (issued != null) {
            // 若此前将主手物品暂存到了主背包空位，原样换回主手
            if (issued.stashedItemSlot() >= Inventory.getSelectionSize()
                && issued.stashedItemSlot() < inv.items.size()
                && issued.blueprintHotbarSlot() >= 0
                && issued.blueprintHotbarSlot() < Inventory.getSelectionSize()
                && inv.getItem(issued.blueprintHotbarSlot()).isEmpty()) {
                ItemStack stashed = inv.getItem(issued.stashedItemSlot());
                if (!stashed.isEmpty() && !CreateBlueprintNbt.isManagedBlueprint(stashed)) {
                    inv.setItem(issued.blueprintHotbarSlot(), stashed.copy());
                    inv.setItem(issued.stashedItemSlot(), ItemStack.EMPTY);
                }
            }
            if (issued.previousSelectedSlot() >= 0
                && issued.previousSelectedSlot() < Inventory.getSelectionSize()) {
                inv.selected = issued.previousSelectedSlot();
                syncCarriedAndInventory(player, issued.previousSelectedSlot());
                return;
            }
        }
        player.inventoryMenu.broadcastChanges();
    }

    /** 扫描并销毁玩家背包、副手、护甲与光标中的全部受控工事蓝图。 */
    public static boolean removeAllManagedFromInventory(@Nullable ServerPlayer player) {
        if (player == null) {
            return false;
        }
        boolean removed = false;
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (CreateBlueprintNbt.isManagedBlueprint(inv.getItem(i))) {
                inv.setItem(i, ItemStack.EMPTY);
                removed = true;
            }
        }
        if (CreateBlueprintNbt.isManagedBlueprint(player.containerMenu.getCarried())) {
            player.containerMenu.setCarried(ItemStack.EMPTY);
            removed = true;
        }
        if (removed) {
            player.inventoryMenu.broadcastChanges();
        }
        return removed;
    }

    private static void syncCarriedAndInventory(ServerPlayer player, int selectedSlot) {
        player.inventoryMenu.broadcastChanges();
        if (player.connection != null) {
            player.connection.send(new ClientboundSetCarriedItemPacket(selectedSlot));
        }
    }

    /** 通过原版注册表获取 {@code create:schematic} 物品堆，避免强依赖 Registrate 编译传递类。 */
    private static final class CreateItemFactory {
        private static final ResourceLocation SCHEMATIC_ITEM_ID = new ResourceLocation("create", "schematic");

        static ItemStack createEmptySchematicStack() {
            Item item = BuiltInRegistries.ITEM.getOptional(SCHEMATIC_ITEM_ID).orElse(null);
            return item == null ? ItemStack.EMPTY : new ItemStack(item);
        }
    }
}
