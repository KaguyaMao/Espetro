package org.espetro.client.gui;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ResolvedServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.network.protocol.status.ClientStatusPacketListener;
import net.minecraft.network.protocol.status.ClientboundPongResponsePacket;
import net.minecraft.network.protocol.status.ClientboundStatusResponsePacket;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.network.protocol.status.ServerboundPingRequestPacket;
import net.minecraft.network.protocol.status.ServerboundStatusRequestPacket;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.espetro.network.EspetroServerStatus;
import org.espetro.network.EspetroServerStatusRegistry;
import org.jetbrains.annotations.Nullable;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Asynchronous SLP pinger used by {@link MultiplayerBrowserScreen} to query vanilla server metrics
 * and Espetro's embedded live match status ({@link EspetroServerStatus}) directly without touching
 * fragile anonymous inner classes.
 */
@OnlyIn(Dist.CLIENT)
final class MultiplayerServerPinger {

    enum PingState {
        PENDING,
        PINGING,
        ONLINE_ESPETRO,
        ONLINE_UNSUPPORTED,
        OFFLINE
    }

    static final class LiveEntry {
        volatile PingState state = PingState.PENDING;
        @Nullable volatile EspetroServerStatus espetro;
        volatile int onlinePlayers = -1;
        volatile int maxPlayers = -1;
        volatile long pingMs = -1L;
        volatile String motd = "";
        volatile String versionName = "";
        volatile String error = "";
    }

    private static final ExecutorService RESOLVER_POOL = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "Espetro-Server-Pinger");
        t.setDaemon(true);
        return t;
    });

    private final List<Connection> activeConnections = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, LiveEntry> entries = new ConcurrentHashMap<>();

    LiveEntry getOrCreate(ServerData data) {
        return entries.computeIfAbsent(keyOf(data), k -> new LiveEntry());
    }

    @Nullable
    LiveEntry get(ServerData data) {
        return entries.get(keyOf(data));
    }

    void resetAll() {
        removeAll();
        entries.clear();
    }

    void pingServer(ServerData serverData, Runnable onUpdated) {
        LiveEntry entry = getOrCreate(serverData);
        entry.state = PingState.PINGING;
        entry.error = "";
        entry.espetro = null;

        String rawIp = serverData.ip;
        RESOLVER_POOL.execute(() -> {
            try {
                ServerAddress parsed = ServerAddress.parseString(rawIp);
                Optional<InetSocketAddress> resolved = ServerNameResolver.DEFAULT
                    .resolveAddress(parsed)
                    .map(ResolvedServerAddress::asInetSocketAddress);
                if (resolved.isEmpty()) {
                    markOffline(serverData, entry, "无法解析服务器地址", onUpdated);
                    return;
                }
                InetSocketAddress socketAddress = resolved.get();
                boolean useEpoll = Minecraft.getInstance().options.useNativeTransport();
                Connection connection = Connection.connectToServer(socketAddress, useEpoll);
                activeConnections.add(connection);

                connection.setListener(new ClientStatusPacketListener() {
                    private boolean receivedStatus;
                    private boolean receivedPong;
                    private long pingSentAt;

                    @Override
                    public void handleStatusResponse(ClientboundStatusResponsePacket packet) {
                        if (receivedStatus) {
                            connection.disconnect(Component.translatable("multiplayer.status.unrequested"));
                            return;
                        }
                        receivedStatus = true;
                        ServerStatus status = packet.status();
                        serverData.motd = status.description();
                        entry.motd = status.description().getString();
                        status.version().ifPresent(v -> {
                            serverData.version = Component.literal(v.name());
                            serverData.protocol = v.protocol();
                            entry.versionName = v.name();
                        });
                        status.players().ifPresent(p -> {
                            entry.onlinePlayers = p.online();
                            entry.maxPlayers = p.max();
                            serverData.status = Component.literal(p.online() + "/" + p.max());
                        });
                        status.favicon().ifPresent(f -> serverData.setIconBytes(f.iconBytes()));

                        EspetroServerStatus espetroStatus = EspetroServerStatusRegistry.get(status);
                        if (espetroStatus != null) {
                            entry.espetro = espetroStatus;
                            entry.state = PingState.ONLINE_ESPETRO;
                        } else {
                            entry.espetro = null;
                            entry.state = PingState.ONLINE_UNSUPPORTED;
                        }
                        serverData.pinged = true;
                        onUpdated.run();

                        pingSentAt = Util.getMillis();
                        connection.send(new ServerboundPingRequestPacket(pingSentAt));
                    }

                    @Override
                    public void handlePongResponse(ClientboundPongResponsePacket packet) {
                        long rtt = Math.max(1L, Util.getMillis() - pingSentAt);
                        entry.pingMs = rtt;
                        serverData.ping = rtt;
                        receivedPong = true;
                        onUpdated.run();
                        connection.disconnect(Component.translatable("multiplayer.status.finished"));
                    }

                    @Override
                    public void onDisconnect(Component reason) {
                        if (!receivedStatus) {
                            markOffline(serverData, entry, reason == null ? "连接失败" : reason.getString(), onUpdated);
                        } else if (!receivedPong && entry.pingMs < 0) {
                            entry.pingMs = Math.max(1L, Util.getMillis() - pingSentAt);
                            onUpdated.run();
                        }
                    }

                    @Override
                    public boolean isAcceptingMessages() {
                        return connection.isConnected();
                    }
                });

                connection.send(new ClientIntentionPacket(
                    parsed.getHost(), parsed.getPort(), ConnectionProtocol.STATUS));
                connection.send(new ServerboundStatusRequestPacket());
            } catch (Throwable t) {
                markOffline(serverData, entry, "无法连接到服务器", onUpdated);
            }
        });
    }

    private void markOffline(ServerData serverData, LiveEntry entry, String msg, Runnable onUpdated) {
        entry.state = PingState.OFFLINE;
        entry.espetro = null;
        entry.pingMs = -1L;
        entry.error = msg == null ? "离线" : msg;
        serverData.motd = Component.literal(entry.error);
        serverData.ping = -1L;
        onUpdated.run();
    }

    void tick() {
        synchronized (activeConnections) {
            Iterator<Connection> it = activeConnections.iterator();
            while (it.hasNext()) {
                Connection conn = it.next();
                if (conn.isConnected()) {
                    conn.tick();
                } else {
                    it.remove();
                    conn.handleDisconnection();
                }
            }
        }
    }

    void removeAll() {
        synchronized (activeConnections) {
            Iterator<Connection> it = activeConnections.iterator();
            while (it.hasNext()) {
                Connection conn = it.next();
                if (conn.isConnected()) {
                    it.remove();
                    conn.disconnect(Component.translatable("multiplayer.status.cancelled"));
                }
            }
            activeConnections.clear();
        }
    }

    private static String keyOf(ServerData data) {
        return (data.name == null ? "" : data.name) + "|" + (data.ip == null ? "" : data.ip);
    }
}
