package org.espetro.compat.create;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Create 受控工事蓝图的 NBT 契约工具类（零 Create 类引用，双端与单测均可安全调用）。
 *
 * <p>同时写入 Create 6.0.8 {@code SchematicItem} 所需的全部标准字段（{@code Deployed}、
 * {@code Owner}、{@code File}、{@code Anchor}、{@code Rotation}、{@code Mirror}、
 * {@code Bounds}），以及 Espetro 受控元数据，确保 Create 原生渲染器可直接工作，
 * 同时 Mixin 与事件护卫可 O(1) 精准识别受控工事蓝图。</p>
 */
public final class CreateBlueprintNbt {

    public static final String TAG_MANAGED = "EspetroManaged";
    public static final String TAG_TOKEN = "EspetroToken";
    public static final String TAG_FORT_ID = "EspetroFortId";
    public static final String TAG_FORT_NAME = "EspetroFortName";
    public static final String TAG_HASH = "EspetroHash";

    private CreateBlueprintNbt() {
    }

    /** 判断指定物品堆是否为 Espetro 临时签发的受控 Create 工事蓝图。 */
    public static boolean isManagedBlueprint(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.hasTag()) {
            return false;
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.getBoolean(TAG_MANAGED) && tag.hasUUID(TAG_TOKEN);
    }

    /** 将 Create 标准字段与 Espetro 受控元数据写入蓝图物品堆。 */
    public static void writeManagedTag(ItemStack stack, String ownerName, UUID token,
                                       String fortId, String displayName, String blueprintHash,
                                       Vec3i bounds) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        CompoundTag tag = stack.getOrCreateTag();
        // Create 6.0.8 SchematicItem 标准字段
        tag.putBoolean("Deployed", false);
        tag.putString("Owner", ownerName == null ? "" : ownerName);
        tag.putString("File", "espetro_" + sanitizeFileStem(fortId) + ".nbt");
        tag.put("Anchor", NbtUtils.writeBlockPos(BlockPos.ZERO));
        tag.putString("Rotation", Rotation.NONE.name());
        tag.putString("Mirror", Mirror.NONE.name());

        ListTag boundsTag = new ListTag();
        int bx = bounds == null ? 1 : Math.max(1, bounds.getX());
        int by = bounds == null ? 1 : Math.max(1, bounds.getY());
        int bz = bounds == null ? 1 : Math.max(1, bounds.getZ());
        boundsTag.add(IntTag.valueOf(bx));
        boundsTag.add(IntTag.valueOf(by));
        boundsTag.add(IntTag.valueOf(bz));
        tag.put("Bounds", boundsTag);

        // Espetro 受控字段
        tag.putBoolean(TAG_MANAGED, true);
        tag.putUUID(TAG_TOKEN, token);
        tag.putString(TAG_FORT_ID, fortId == null ? "" : fortId);
        tag.putString(TAG_FORT_NAME, displayName == null ? "" : displayName);
        tag.putString(TAG_HASH, blueprintHash == null ? "" : blueprintHash);

        stack.setHoverName(Component.literal("§b[工事蓝图] §f"
            + (displayName == null || displayName.isBlank() ? fortId : displayName)));
    }

    @Nullable
    public static UUID getToken(@Nullable ItemStack stack) {
        if (!isManagedBlueprint(stack)) {
            return null;
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.hasUUID(TAG_TOKEN) ? tag.getUUID(TAG_TOKEN) : null;
    }

    public static String getFortId(@Nullable ItemStack stack) {
        if (!isManagedBlueprint(stack)) {
            return "";
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(TAG_FORT_ID, Tag.TAG_STRING)
            ? tag.getString(TAG_FORT_ID) : "";
    }

    public static String getFortDisplayName(@Nullable ItemStack stack) {
        if (!isManagedBlueprint(stack)) {
            return "";
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(TAG_FORT_NAME, Tag.TAG_STRING)
            ? tag.getString(TAG_FORT_NAME) : getFortId(stack);
    }

    public static String getBlueprintHash(@Nullable ItemStack stack) {
        if (!isManagedBlueprint(stack)) {
            return "";
        }
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(TAG_HASH, Tag.TAG_STRING)
            ? tag.getString(TAG_HASH) : "";
    }

    private static String sanitizeFileStem(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "fort";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9') || c == '_' || c == '-') {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        return sb.length() == 0 ? "fort" : sb.toString();
    }
}
