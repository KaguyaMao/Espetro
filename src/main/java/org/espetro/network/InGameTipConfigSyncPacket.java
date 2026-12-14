package org.espetro.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * S→C: Syncs the server's active {@code config/espetro/tips.json} configuration to the client.
 */
public final class InGameTipConfigSyncPacket {

    private static final int MAX_JSON_LENGTH = 262_144;
    private final String configJson;

    public InGameTipConfigSyncPacket(String configJson) {
        this.configJson = configJson == null ? "" : configJson;
    }

    public String getConfigJson() {
        return configJson;
    }

    public static InGameTipConfigSyncPacket read(FriendlyByteBuf buf) {
        return new InGameTipConfigSyncPacket(buf.readUtf(MAX_JSON_LENGTH));
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(configJson, MAX_JSON_LENGTH);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            try {
                Class.forName("org.espetro.client.gui.InGameTipManager")
                    .getMethod("onConfigSync", String.class)
                    .invoke(null, configJson);
            } catch (Exception e) {
                org.espetro.Espetro.LOGGER.warn("[Tips] 客户端应用小贴士配置失败: {}", e.toString());
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
