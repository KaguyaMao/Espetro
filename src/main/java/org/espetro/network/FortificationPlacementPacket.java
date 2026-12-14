package org.espetro.network;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraftforge.network.NetworkEvent;
import org.espetro.bastion.FortificationManager;
import org.espetro.bastion.FortificationTransform;
import org.esradial.es.network.EsBufCodec;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * 确认或取消服务端签发的工事部署预览（兼容原生线框模式与 Create 蓝图模式）。
 */
public record FortificationPlacementPacket(Action action, UUID token,
                                           BlockPos anchor, Direction facing,
                                           Rotation rotation, Mirror mirror) {

    public enum Action {
        /** 原生线框预览确认（保留 originOffset/pivot）。 */
        CONFIRM,
        /** 取消预览并回收受控蓝图。 */
        CANCEL,
        /** Create 6.0.8 蓝图全息投影确认（携带精确 anchor + Rotation + Mirror）。 */
        CONFIRM_BLUEPRINT
    }

    public FortificationPlacementPacket(Action action, UUID token, BlockPos anchor, Direction facing) {
        this(action, token, anchor,
            facing == null || !facing.getAxis().isHorizontal() ? Direction.NORTH : facing,
            FortificationTransform.rotation(
                facing == null || !facing.getAxis().isHorizontal() ? Direction.NORTH : facing),
            Mirror.NONE);
    }

    public static FortificationPlacementPacket confirmBlueprint(UUID token, BlockPos anchor,
                                                                Rotation rotation, Mirror mirror) {
        Rotation safeRot = rotation == null ? Rotation.NONE : rotation;
        Mirror safeMirror = mirror == null ? Mirror.NONE : mirror;
        return new FortificationPlacementPacket(
            Action.CONFIRM_BLUEPRINT, token,
            anchor == null ? BlockPos.ZERO : anchor,
            FortificationTransform.toHorizontalFacing(safeRot),
            safeRot, safeMirror);
    }

    public static FortificationPlacementPacket cancel(UUID token) {
        return new FortificationPlacementPacket(
            Action.CANCEL, token, BlockPos.ZERO, Direction.NORTH, Rotation.NONE, Mirror.NONE);
    }

    public static FortificationPlacementPacket read(FriendlyByteBuf buf) {
        Action action = EsBufCodec.readEnum(buf, Action.class, "fortPlacementAction");
        UUID token = buf.readUUID();
        BlockPos anchor = buf.readBlockPos();
        Direction facing = EsBufCodec.readEnum(buf, Direction.class, "fortPlacementFacing");
        Rotation rotation = EsBufCodec.readEnum(buf, Rotation.class, "fortPlacementRotation");
        Mirror mirror = EsBufCodec.readEnum(buf, Mirror.class, "fortPlacementMirror");
        return new FortificationPlacementPacket(action, token, anchor, facing, rotation, mirror);
    }

    public void write(FriendlyByteBuf buf) {
        EsBufCodec.writeEnum(buf, action);
        buf.writeUUID(token);
        buf.writeBlockPos(anchor);
        EsBufCodec.writeEnum(buf, facing);
        EsBufCodec.writeEnum(buf, rotation);
        EsBufCodec.writeEnum(buf, mirror);
    }

    public void handle(Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null) return;
            String error = switch (action) {
                case CANCEL -> FortificationManager.getInstance().cancelPreview(player, token);
                case CONFIRM -> FortificationManager.getInstance().confirmPreview(player, token, anchor, facing);
                case CONFIRM_BLUEPRINT -> FortificationManager.getInstance()
                    .confirmBlueprintPreview(player, token, anchor, rotation, mirror);
            };
            if (error != null) {
                player.sendSystemMessage(Component.literal(error));
            }
        });
        context.setPacketHandled(true);
    }
}
