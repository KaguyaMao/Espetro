package org.espetro.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import org.espetro.team.GamePhase;

import java.util.function.Supplier;

/**
 * 游戏阶段同步数据包
 * 服务端广播当前游戏阶段到客户端
 */
public class GamePhaseSyncPacket {

    private final String phaseName;
    private final String mapFolder;
    private final String objectiveMode;
    /** 当前地图显示名称（如「萧风谷」）；用于战术面板标题，空串表示未知。 */
    private final String mapDisplayName;

    public GamePhaseSyncPacket(GamePhase phase) {
        this(phase, "");
    }

    public GamePhaseSyncPacket(GamePhase phase, String mapFolder) {
        this(phase, mapFolder, "");
    }

    public GamePhaseSyncPacket(GamePhase phase, String mapFolder, String objectiveMode) {
        this(phase, mapFolder, objectiveMode, "");
    }

    public GamePhaseSyncPacket(GamePhase phase, String mapFolder, String objectiveMode,
                               String mapDisplayName) {
        this.phaseName = phase.name();
        this.mapFolder = mapFolder == null ? "" : mapFolder;
        this.objectiveMode = objectiveMode == null ? "" : objectiveMode;
        this.mapDisplayName = mapDisplayName == null ? "" : mapDisplayName;
    }

    public static GamePhaseSyncPacket read(FriendlyByteBuf buf) {
        String phaseName = buf.readUtf();
        String mapFolder = buf.readUtf();
        String objectiveMode = buf.readUtf();
        String mapDisplayName = buf.readUtf();
        try {
            return new GamePhaseSyncPacket(GamePhase.valueOf(phaseName), mapFolder, objectiveMode,
                mapDisplayName);
        } catch (IllegalArgumentException e) {
            return new GamePhaseSyncPacket(GamePhase.LOBBY, mapFolder, objectiveMode, mapDisplayName);
        }
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeUtf(phaseName);
        buf.writeUtf(mapFolder);
        buf.writeUtf(objectiveMode);
        buf.writeUtf(mapDisplayName);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        final String phaseNameRef = this.phaseName;
        final String mapFolderRef = this.mapFolder;
        final String objectiveModeRef = this.objectiveMode;
        final String mapDisplayNameRef = this.mapDisplayName;

        ctx.get().enqueueWork(() -> {
            try {
                Class.forName("org.espetro.client.ClientPacketHandlers")
                    .getMethod("handleGamePhase", String.class, String.class, String.class,
                        String.class)
                    .invoke(null, phaseNameRef, mapFolderRef, objectiveModeRef, mapDisplayNameRef);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        ctx.get().setPacketHandled(true);
    }

    public String getPhaseName() { return phaseName; }
    public String getMapFolder() { return mapFolder; }
    public String getObjectiveMode() { return objectiveMode; }
    public String getMapDisplayName() { return mapDisplayName; }
}
