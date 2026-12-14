package org.espetro.mixin.create;

import com.simibubi.create.content.schematics.client.SchematicHandler;
import com.simibubi.create.content.schematics.client.SchematicTransformation;
import com.simibubi.create.content.schematics.client.tools.ToolType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import org.espetro.compat.create.CreateBlueprintNbt;
import org.espetro.network.NetworkManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.UUID;

/**
 * Create 6.0.8 客户端 {@link SchematicHandler} 集成补丁（仅在 Create 存在时启用）。
 *
 * <ol>
 *   <li>在生存模式下为受控工事蓝图开放包含 {@code PRINT}（确认部署）在内的全部 6 个蓝图工具；</li>
 *   <li>拦截 {@code printInstantly}：禁止发送 Create 原生创造放置包 {@code SchematicPlacePacket}，
 *       改为提取精确 {@code anchor / Rotation / Mirror} 并发送 Espetro 权威确认包，进入
 *       「先占位块 -> 过一会变真实方块」管线；</li>
 *   <li>拦截 {@code sync}：跳过受控蓝图向 Create 服务端发送的无意义 NBT 同步包。</li>
 * </ol>
 */
@Pseudo
@Mixin(value = SchematicHandler.class, remap = false)
public abstract class CreateSchematicHandlerMixin {

    @Shadow
    private ItemStack activeSchematicItem;

    @Shadow
    private SchematicTransformation transformation;

    @Shadow
    private boolean active;

    @Shadow
    private boolean deployed;

    @Unique
    private boolean espetro$isManagedActive() {
        if (CreateBlueprintNbt.isManagedBlueprint(this.activeSchematicItem)) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.player != null
            && CreateBlueprintNbt.isManagedBlueprint(mc.player.getMainHandItem());
    }

    @Redirect(
        method = "init",
        at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/schematics/client/tools/ToolType;getTools(Z)Ljava/util/List;"),
        require = 0
    )
    private List<ToolType> espetro$enableAllToolsOnInit(boolean creative) {
        return ToolType.getTools(creative || espetro$isManagedActive());
    }

    @Redirect(
        method = "deploy",
        at = @At(value = "INVOKE",
            target = "Lcom/simibubi/create/content/schematics/client/tools/ToolType;getTools(Z)Ljava/util/List;"),
        require = 0
    )
    private List<ToolType> espetro$enableAllToolsOnDeploy(boolean creative) {
        return ToolType.getTools(creative || espetro$isManagedActive());
    }

    @Inject(method = "printInstantly", at = @At("HEAD"), cancellable = true, require = 0)
    private void espetro$confirmManagedBlueprint(CallbackInfo ci) {
        ItemStack stack = CreateBlueprintNbt.isManagedBlueprint(this.activeSchematicItem)
            ? this.activeSchematicItem
            : (Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getMainHandItem() : ItemStack.EMPTY);
        if (!CreateBlueprintNbt.isManagedBlueprint(stack)) {
            return;
        }
        ci.cancel();
        UUID token = CreateBlueprintNbt.getToken(stack);
        if (token == null || this.transformation == null) {
            return;
        }
        BlockPos anchor = this.transformation.getAnchor();
        StructurePlaceSettings settings = this.transformation.toSettings();
        NetworkManager.sendFortificationBlueprintConfirm(
            token, anchor, settings.getRotation(), settings.getMirror());
        this.deployed = false;
        this.active = false;
    }

    @Inject(method = "sync", at = @At("HEAD"), cancellable = true, require = 0)
    private void espetro$skipManagedSync(CallbackInfo ci) {
        if (espetro$isManagedActive()) {
            ci.cancel();
        }
    }
}
