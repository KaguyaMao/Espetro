package org.espetro.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import org.esradial.es.net.CodecBounds;
import org.esradial.es.network.EsBufCodec;

import java.util.function.Supplier;

/**
 * 服务端向客户端下发清洗后的工事 Create 蓝图模板（Gzip 压缩 Structure NBT）。
 *
 * <p>配合服务端按玩家维护的已发送哈希集合：同一工事第二次预览时仅发元数据与槽位切换，
 * {@code compressedNbt} 为空字节数组，零重复带宽开销。</p>
 */
public record FortificationBlueprintSyncPacket(String blueprintHash, String fortId,
                                             String displayName, byte[] compressedNbt,
                                             int selectHotbarSlot) {

    /** 单个压缩模板最大 512KB，严防恶意超大包耗尽内存。 */
    public static final int MAX_BLUEPRINT_BYTES = 512 * 1024;

    public FortificationBlueprintSyncPacket {
        blueprintHash = blueprintHash == null ? "" : blueprintHash;
        fortId = fortId == null ? "" : fortId;
        displayName = displayName == null ? fortId : displayName;
        compressedNbt = compressedNbt == null ? new byte[0] : compressedNbt.clone();
    }

    public static FortificationBlueprintSyncPacket read(FriendlyByteBuf buf) {
        String hash = EsBufCodec.readBoundedUtf(buf, 64);
        String fortId = EsBufCodec.readBoundedUtf(buf, 64);
        String displayName = EsBufCodec.readBoundedUtf(buf, 128);
        int len = CodecBounds.requireCount(buf.readVarInt(), MAX_BLUEPRINT_BYTES, "blueprintNbt");
        byte[] data = new byte[len];
        if (len > 0) {
            buf.readBytes(data);
        }
        int slot = buf.readByte();
        return new FortificationBlueprintSyncPacket(hash, fortId, displayName, data, slot);
    }

    public void write(FriendlyByteBuf buf) {
        EsBufCodec.writeBoundedUtf(buf, blueprintHash, 64);
        EsBufCodec.writeBoundedUtf(buf, fortId, 64);
        EsBufCodec.writeBoundedUtf(buf, displayName, 128);
        int len = Math.min(MAX_BLUEPRINT_BYTES, compressedNbt.length);
        buf.writeVarInt(len);
        if (len > 0) {
            buf.writeBytes(compressedNbt, 0, len);
        }
        buf.writeByte(selectHotbarSlot);
    }

    public void handle(Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            try {
                Class.forName("org.espetro.client.ClientPacketHandlers")
                    .getMethod("handleFortificationBlueprintSync", FortificationBlueprintSyncPacket.class)
                    .invoke(null, this);
            } catch (ReflectiveOperationException e) {
                org.espetro.Espetro.LOGGER.error("处理工事蓝图模板同步失败", e);
            }
        });
        context.setPacketHandled(true);
    }
}
