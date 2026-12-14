package org.espetro.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * S→C: Administrative control actions for the client's in-game tip state (reset seen history / clear queue).
 */
public final class InGameTipControlPacket {

    public enum Action {
        RESET_SEEN,
        CLEAR_QUEUE
    }

    private final Action action;

    public InGameTipControlPacket(Action action) {
        this.action = action == null ? Action.CLEAR_QUEUE : action;
    }

    public Action getAction() {
        return action;
    }

    public static InGameTipControlPacket read(FriendlyByteBuf buf) {
        Action action;
        try {
            action = Action.valueOf(buf.readUtf(64));
        } catch (IllegalArgumentException ignored) {
            action = Action.CLEAR_QUEUE;
        }
        return new InGameTipControlPacket(action);
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(action.name(), 64);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            try {
                Class.forName("org.espetro.client.gui.InGameTipManager")
                    .getMethod("onServerControl", String.class)
                    .invoke(null, action.name());
            } catch (Exception e) {
                org.espetro.Espetro.LOGGER.warn("[Tips] 客户端处理小贴士控制包失败: {}", e.toString());
            }
        });
        ctx.get().setPacketHandled(true);
    }
}
