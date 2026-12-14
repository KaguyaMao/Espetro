package org.espetro.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * S→C: Requests the client to display a configured in-game tip (with optional placeholder params).
 */
public final class InGameTipTriggerPacket {

    private final String tipId;
    private final boolean forcePreview;
    private final Map<String, String> params;

    public InGameTipTriggerPacket(String tipId, boolean forcePreview, Map<String, String> params) {
        this.tipId = tipId == null ? "" : tipId;
        this.forcePreview = forcePreview;
        this.params = params == null ? Map.of() : Map.copyOf(params);
    }

    public String getTipId() {
        return tipId;
    }

    public boolean isForcePreview() {
        return forcePreview;
    }

    public Map<String, String> getParams() {
        return params;
    }

    public static InGameTipTriggerPacket read(FriendlyByteBuf buf) {
        String id = buf.readUtf(256);
        boolean force = buf.readBoolean();
        int count = Math.max(0, Math.min(32, buf.readVarInt()));
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            String k = buf.readUtf(64);
            String v = buf.readUtf(256);
            map.put(k, v);
        }
        return new InGameTipTriggerPacket(id, force, map);
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(tipId, 256);
        buf.writeBoolean(forcePreview);
        buf.writeVarInt(params.size());
        for (Map.Entry<String, String> entry : params.entrySet()) {
            buf.writeUtf(entry.getKey() == null ? "" : entry.getKey(), 64);
            buf.writeUtf(entry.getValue() == null ? "" : entry.getValue(), 256);
        }
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            try {
                Class.forName("org.espetro.client.gui.InGameTipManager")
                    .getMethod("onServerTrigger", String.class, Map.class, boolean.class)
                    .invoke(null, tipId, params, forcePreview);
            } catch (Exception e) {
                org.espetro.Espetro.LOGGER.warn("[Tips] 客户端处理小贴士触发失败: {}", e.toString());
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
