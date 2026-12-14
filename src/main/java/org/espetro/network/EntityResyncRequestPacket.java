package org.espetro.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.network.NetworkEvent;
import org.espetro.Espetro;
import org.esradial.es.net.SlidingWindowRateLimiter;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 客户端→服务端：请求重发某个补加实体的位置与同步数据。
 *
 * <p>安全边界：</p>
 * <ul>
 *   <li>仅允许查询发送者<strong>当前维度</strong>、已加载区块内且距离不超过 128 格的实体，严禁跨维透视；</li>
 *   <li>拒绝返回非同队在线玩家实体的坐标与数据，杜绝将此包滥用为全图 ESP；</li>
 *   <li>施加每玩家滑动窗口限流（12 次/秒），防止恶意刷包放大流量。</li>
 * </ul>
 */
public class EntityResyncRequestPacket {

    private static final double MAX_RESYNC_DISTANCE_SQ = 128.0D * 128.0D;
    private static final SlidingWindowRateLimiter RATE_LIMITER = new SlidingWindowRateLimiter(1000L, 12);

    private final int entityId;

    public EntityResyncRequestPacket(int entityId) {
        this.entityId = entityId;
    }

    public static EntityResyncRequestPacket read(FriendlyByteBuf buf) {
        return new EntityResyncRequestPacket(buf.readInt());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeInt(entityId);
    }

    public static void clearPlayer(UUID playerId) {
        RATE_LIMITER.clearPlayer(playerId);
    }

    public static void clearAll() {
        RATE_LIMITER.clearAll();
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> {
            if (!context.getDirection().getReceptionSide().isServer()) {
                return;
            }
            ServerPlayer player = context.getSender();
            if (player == null || player.connection == null) {
                return;
            }
            if (!RATE_LIMITER.tryAcquire(player.getUUID())) {
                return;
            }
            Entity entity = findAuthorizedEntity(player, entityId);
            if (entity == null) {
                // 同维且合法范围内不存在：仅当确实不存在该实体时通知客户端清理幽灵实体
                ServerLevel level = player.serverLevel();
                if (level == null || level.getEntity(entityId) == null) {
                    player.connection.send(new ClientboundRemoveEntitiesPacket(entityId));
                }
                return;
            }
            player.connection.send(new ClientboundTeleportEntityPacket(entity));
            List<SynchedEntityData.DataValue<?>> data = entity.getEntityData().getNonDefaultValues();
            player.connection.send(new ClientboundSetEntityDataPacket(
                entity.getId(), data == null ? List.of() : data));
        });
        context.setPacketHandled(true);
    }

    /** 仅在玩家当前维度、已加载区块、有效追踪半径内查找并校验目标可见性。 */
    @Nullable
    private static Entity findAuthorizedEntity(ServerPlayer requester, int entityId) {
        ServerLevel level = requester.serverLevel();
        if (level == null) {
            return null;
        }
        Entity target = level.getEntity(entityId);
        if (target == null || !target.isAlive() || target.isInvisible()) {
            return null;
        }
        if (!level.hasChunk(target.chunkPosition().x, target.chunkPosition().z)) {
            return null;
        }
        if (requester.distanceToSqr(target) > MAX_RESYNC_DISTANCE_SQ) {
            return null;
        }
        // 禁止借助实体补加协议探查敌对玩家位置
        if (target instanceof ServerPlayer other && !other.getUUID().equals(requester.getUUID())) {
            String requesterTeam = Espetro.getPlayerTeam(requester);
            String otherTeam = Espetro.getPlayerTeam(other);
            if (requesterTeam == null || !requesterTeam.equals(otherTeam)) {
                return null;
            }
        }
        return target;
    }
}
