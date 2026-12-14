package org.espetro.mixin.create;

import com.simibubi.create.content.schematics.SchematicItem;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.espetro.compat.create.CreateBlueprintNbt;
import org.espetro.compat.create.CreateBlueprintTemplateCache;
import org.espetro.network.NetworkManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.UUID;

/**
 * Create 6.0.8 {@link SchematicItem} 集成补丁（仅在 Create 存在时由 {@code EspetroMixinPlugin} 启用）。
 *
 * <ol>
 *   <li>拦截 {@code loadSchematic}：对 Espetro 受控工事蓝图直接从内存缓存返回清洗后的
 *       {@link StructureTemplate}，彻底零磁盘 IO；</li>
 *   <li>拦截 {@code onItemUse}：禁止受控蓝图弹出 Create 原生编辑/选文件界面，
 *       改为潜行主手右键快速取消当前工事部署。</li>
 * </ol>
 */
@Pseudo
@Mixin(value = SchematicItem.class, remap = false)
public abstract class CreateSchematicItemMixin {

    @Inject(method = "loadSchematic", at = @At("HEAD"), cancellable = true, require = 0)
    private static void espetro$loadManagedSchematic(Level world, ItemStack blueprint,
                                                     CallbackInfoReturnable<StructureTemplate> cir) {
        if (!CreateBlueprintNbt.isManagedBlueprint(blueprint)) {
            return;
        }
        String hash = CreateBlueprintNbt.getBlueprintHash(blueprint);
        StructureTemplate cached = CreateBlueprintTemplateCache.loadTemplate(world, hash);
        cir.setReturnValue(cached != null ? cached : new StructureTemplate());
    }

    @Inject(method = "onItemUse", at = @At("HEAD"), cancellable = true, require = 0)
    private void espetro$blockNativeEditScreen(Player player, InteractionHand hand,
                                               CallbackInfoReturnable<Boolean> cir) {
        if (player == null || hand != InteractionHand.MAIN_HAND) {
            return;
        }
        ItemStack stack = player.getItemInHand(hand);
        if (!CreateBlueprintNbt.isManagedBlueprint(stack)) {
            return;
        }
        if (player.isShiftKeyDown()) {
            if (player.level().isClientSide()) {
                UUID token = CreateBlueprintNbt.getToken(stack);
                if (token != null) {
                    NetworkManager.sendFortificationCancel(token);
                }
            }
            cir.setReturnValue(true);
            return;
        }
        cir.setReturnValue(false);
    }
}
