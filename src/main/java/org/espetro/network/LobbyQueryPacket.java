package org.espetro.network;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import org.espetro.Espetro;
import org.espetro.compat.LobbyEquipmentData;
import org.espetro.logistics.resupply.ResupplySessionManager;
import org.espetro.mapconfig.ExternalConfigBootstrap;
import org.espetro.mapconfig.LobbyMapCatalog;
import org.espetro.mapconfig.SpawnPointsSnapshot;
import org.espetro.team.ClassLoadoutPreviewResolver;
import org.espetro.team.FactionDataLoader;
import org.espetro.team.FactionDataProvider;
import org.espetro.team.GameStateManager;
import org.espetro.team.LobbyArchive;
import org.espetro.team.LobbyPlayerTotals;
import org.espetro.team.PartyManager;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

public record LobbyQueryPacket(String page, String key, int offset) {
    private static final Gson JSON = new Gson();
    private static final int MAX_RESPONSE_BYTES = 524288;
    private static final int MAX_ITEM_PREVIEW_CHARS = 4096;
    private static final int KIT_ITEM_PREVIEW_BUDGET = 65536;
    private static final org.esradial.es.net.SlidingWindowRateLimiter RATE_LIMITER =
        new org.esradial.es.net.SlidingWindowRateLimiter(1000L, 12);
    /** 专用守护线程池，卸载磁盘战报读取与地图缩略图编解码，严禁阻塞服务端主 Tick 线程。 */
    private static final java.util.concurrent.ExecutorService ASYNC_IO =
        java.util.concurrent.Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "Espetro-Lobby-IO");
            thread.setDaemon(true);
            return thread;
        });

    public static void clearPlayer(UUID playerId) {
        RATE_LIMITER.clearPlayer(playerId);
    }

    public static void clearAll() {
        RATE_LIMITER.clearAll();
        LobbyMapCatalog.clearPreviewCache();
    }
    public record Profile(String welcome, RoundReport.Score score, int playTicks, boolean mayDelete) {}
    public record Row(String key, String title, String subtitle, String flag, String icon) {
        public Row(String key, String title, String subtitle) {
            this(key, title, subtitle, null, null);
        }
    }
    public record Base(boolean attack, SpawnPointsSnapshot.Point point) {}
    public record MapDetail(String name, String mode, LobbyMapCatalog.Bounds bounds,
                            List<Base> bases, List<LobbyMapCatalog.Route> routes,
                            String previewVersion, String fallbackPreview) {}
    public record PartyPresence(PartyManager.Invitation invitation, List<Row> candidates) {}
    public record Replay(LobbyArchive.Summary summary, LobbyMapCatalog.Bounds bounds, int initialAttack, int initialDefend,
                         List<RoundReport.Ticket> tickets, LobbyArchive.Frame frame) {}

    static void write(LobbyQueryPacket packet, FriendlyByteBuf buf) {
        buf.writeUtf(packet.page, 24).writeUtf(packet.key, 256).writeVarInt(packet.offset);
    }

    static LobbyQueryPacket read(FriendlyByteBuf buf) {
        return new LobbyQueryPacket(buf.readUtf(24), buf.readUtf(256), buf.readVarInt());
    }

    void handle(Supplier<NetworkEvent.Context> context) {
        var ctx = context.get();
        ctx.enqueueWork(() -> {
            var player = ctx.getSender();
            if (player == null || !GameStateManager.getInstance().getCurrentPhase().isLobbyLike()) return;
            if (!RATE_LIMITER.tryAcquire(player.getUUID())) return;

            if (isAsyncIoPage(page)) {
                UUID playerId = player.getUUID();
                boolean isOp = player.hasPermissions(2);
                net.minecraft.server.MinecraftServer server = player.server;
                ASYNC_IO.execute(() -> {
                    Object asyncResult;
                    try {
                        asyncResult = queryAsyncIo(isOp);
                    } catch (IllegalArgumentException e) {
                        asyncResult = null;
                    } catch (IOException e) {
                        Espetro.LOGGER.warn("Lobby archive operation failed", e);
                        asyncResult = null;
                    }
                    String payload = serializeResponse(asyncResult);
                    server.execute(() -> {
                        ServerPlayer target = server.getPlayerList().getPlayer(playerId);
                        if (target != null && GameStateManager.getInstance().getCurrentPhase().isLobbyLike()) {
                            NetworkManager.NET.send(PacketDistributor.PLAYER.with(() -> target),
                                new Response(page, key, offset, payload));
                        }
                    });
                });
                return;
            }

            Object result;
            try {
                result = query(player);
            } catch (IllegalArgumentException e) {
                result = null;
            } catch (IOException e) {
                Espetro.LOGGER.warn("Lobby archive operation failed", e);
                result = null;
            }
            NetworkManager.NET.send(PacketDistributor.PLAYER.with(() -> player),
                new Response(page, key, offset, serializeResponse(result)));
        });
        ctx.setPacketHandled(true);
    }

    private static boolean isAsyncIoPage(String page) {
        return "maps".equals(page) || "map".equals(page)
            || "archive".equals(page) || "replay".equals(page) || "delete".equals(page);
    }

    private static String serializeResponse(Object result) {
        String payload = JSON.toJson(result);
        if (payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_RESPONSE_BYTES) {
            return "null";
        }
        return payload;
    }

    private Object queryAsyncIo(boolean isOp) throws IOException {
        return switch (page) {
            case "maps" -> ExternalConfigBootstrap.getUsableMaps().stream().map(map -> {
                var bounds = LobbyMapCatalog.bounds(map);
                String size = bounds == null ? "尺寸未配置" :
                    "%.0f × %.0f 格".formatted(bounds.maxX() - bounds.minX(), bounds.maxZ() - bounds.minZ());
                var routes = LobbyMapCatalog.routes(map);
                var modes = routes.stream().map(LobbyMapCatalog.Route::mode).distinct().map(mode ->
                    mode + " " + routes.stream().filter(route -> route.mode().equals(mode))
                        .map(LobbyMapCatalog.Route::preset).distinct().count() + " 套").toList();
                return new Row(map.mapFolder, map.displayName, size + "　" + String.join(" / ", modes));
            }).toList();
            case "map" -> ExternalConfigBootstrap.findByMapFolder(key).filter(map -> map.usable).map(map -> {
                var bases = new java.util.ArrayList<Base>();
                map.spawnPoints.attackPoints.forEach(p -> bases.add(new Base(true, p)));
                map.spawnPoints.defendPoints.forEach(p -> bases.add(new Base(false, p)));
                return new MapDetail(map.displayName, map.esPoints == null ? "" : map.esPoints.objectiveMode,
                    LobbyMapCatalog.bounds(map), bases, LobbyMapCatalog.routes(map),
                    map.esPoints == null ? "" : map.esPoints.backgroundSha256, LobbyMapCatalog.preview(map));
            }).orElse(null);
            case "archive" -> LobbyArchive.list(key, offset);
            case "replay" -> {
                var entry = LobbyArchive.read(UUID.fromString(key));
                if (entry == null) yield null;
                var frame = entry.frames().stream().filter(f -> f.tick() <= offset)
                    .max(java.util.Comparator.comparingInt(LobbyArchive.Frame::tick)).orElse(null);
                var bounds = entry.summary().bounds();
                if (bounds == null) bounds = ExternalConfigBootstrap.findByMapFolder(entry.summary().map())
                    .map(LobbyMapCatalog::bounds).orElse(null);
                var report = entry.report().forPublicDisplay();
                yield new Replay(entry.summary(), bounds, report.initialAttack(), report.initialDefend(),
                    report.tickets(), frame);
            }
            case "delete" -> isOp && LobbyArchive.delete(UUID.fromString(key));
            default -> null;
        };
    }

    private Object query(ServerPlayer player) throws IOException {
        var loader = FactionDataProvider.getOrCreateLoader();
        return switch (page) {
            case "profile" -> new Profile(LobbySettings.welcome(),
                LobbyPlayerTotals.get(player.server).score(player.getUUID()),
                player.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME)), player.hasPermissions(2));
            case "factions" -> loader.getAllFactions().stream()
                .map(f -> new Row(f.id, firstText(f.name, f.showName, f.id),
                    firstText(f.description, f.showName, ""), f.flagImage, null))
                .sorted(java.util.Comparator.comparing(Row::key)).toList();
            case "kits" -> Arrays.stream(loader.getClassesForFaction(key))
                .map(kit -> new Row(kit.id, kit.name, kit.role, null, kit.icon)).toList();
            case "kit" -> kitPreview(player, loader.getClassKit(key));
            case "vehicles" -> {
                // key is "<tier>|<factionId>"; the tier lets the lobby browse the big/mid/small plans.
                int bar = key.indexOf('|');
                String tier = bar < 0 ? FactionDataLoader.TIER_MID : key.substring(0, bar);
                String factionId = bar < 0 ? key : key.substring(bar + 1);
                yield loader.getFactionVehicles(factionId, tier).entrySet().stream()
                .sorted(java.util.Map.Entry.comparingByKey())
                .map(entry -> {
                    var vehicle = entry.getValue();
                    String entity = vehicle.entityTypeStr;
                    if ((entity == null || entity.isBlank()) && vehicle.entities != null && !vehicle.entities.isEmpty())
                        entity = vehicle.entities.get(0);
                    if ((entity == null || entity.isBlank()) && vehicle.slotVehicles != null && !vehicle.slotVehicles.isEmpty())
                        entity = vehicle.slotVehicles.get(0).def().entity;
                    return new Row(entity == null ? entry.getKey() : entity,
                        vehicle.displayName == null ? entry.getKey() : vehicle.displayName,
                        "上限 " + vehicle.max + "　刷新 " + vehicle.respawnMinutes + " 分　兵力 " + vehicle.troopValue);
                }).toList();
            }
            case "weapons" -> LobbyEquipmentData.guns(key, offset).stream()
                .map(gun -> new Row(gun.id(), gun.name(), gun.type())).toList();
            case "weapon" -> LobbyEquipmentData.gun(key);
            case "vehicle" -> LobbyEquipmentData.vehicle(key);
            case "maps" -> ExternalConfigBootstrap.getUsableMaps().stream().map(map -> {
                var bounds = LobbyMapCatalog.bounds(map);
                String size = bounds == null ? "尺寸未配置" :
                    "%.0f × %.0f 格".formatted(bounds.maxX() - bounds.minX(), bounds.maxZ() - bounds.minZ());
                var routes = LobbyMapCatalog.routes(map);
                var modes = routes.stream().map(LobbyMapCatalog.Route::mode).distinct().map(mode ->
                    mode + " " + routes.stream().filter(route -> route.mode().equals(mode))
                        .map(LobbyMapCatalog.Route::preset).distinct().count() + " 套").toList();
                return new Row(map.mapFolder, map.displayName, size + "　" + String.join(" / ", modes));
            }).toList();
            case "map" -> ExternalConfigBootstrap.findByMapFolder(key).filter(map -> map.usable).map(map -> {
                var bases = new java.util.ArrayList<Base>();
                map.spawnPoints.attackPoints.forEach(p -> bases.add(new Base(true, p)));
                map.spawnPoints.defendPoints.forEach(p -> bases.add(new Base(false, p)));
                return new MapDetail(map.displayName, map.esPoints == null ? "" : map.esPoints.objectiveMode,
                    LobbyMapCatalog.bounds(map), bases, LobbyMapCatalog.routes(map),
                    map.esPoints == null ? "" : map.esPoints.backgroundSha256, LobbyMapCatalog.preview(map));
            }).orElse(null);
            case "archive" -> LobbyArchive.list(key, offset);
            case "replay" -> {
                var entry = LobbyArchive.read(UUID.fromString(key));
                if (entry == null) yield null;
                var frame = entry.frames().stream().filter(f -> f.tick() <= offset)
                    .max(java.util.Comparator.comparingInt(LobbyArchive.Frame::tick)).orElse(null);
                var bounds = entry.summary().bounds();
                if (bounds == null) bounds = ExternalConfigBootstrap.findByMapFolder(entry.summary().map())
                    .map(LobbyMapCatalog::bounds).orElse(null);
                var report = entry.report().forPublicDisplay();
                yield new Replay(entry.summary(), bounds, report.initialAttack(), report.initialDefend(),
                    report.tickets(), frame);
            }
            case "delete" -> player.hasPermissions(2) && LobbyArchive.delete(UUID.fromString(key));
            case "party", "invite", "accept", "decline" -> {
                var parties = PartyManager.getInstance();
                String message = switch (page) {
                    case "invite" -> parties.invite(player, UUID.fromString(key));
                    case "accept", "decline" -> parties.answerInvite(player, UUID.fromString(key), page.equals("accept"));
                    default -> null;
                };
                if (message != null) player.sendSystemMessage(Component.literal(message));
                var candidates = parties.canInvite(player.getUUID()) ? player.server.getPlayerList().getPlayers().stream()
                    .filter(target -> !parties.isInParty(target.getUUID()))
                    .map(target -> new Row(target.getUUID().toString(), target.getGameProfile().getName(),
                        parties.invitation(target.getUUID()) == null ? "" : "等待回应"))
                    .limit(128).toList() : List.<Row>of();
                yield new PartyPresence(parties.invitation(player.getUUID()), candidates);
            }
            default -> null;
        };
    }

    private static String firstText(String primary, String secondary, String fallback) {
        if (primary != null && !primary.isBlank()) return primary;
        return secondary != null && !secondary.isBlank() ? secondary : fallback;
    }

    private static JsonObject kitPreview(ServerPlayer player, FactionDataLoader.ClassKitData kit) {
        if (kit == null) return null;
        var view = new JsonObject();
        view.addProperty("name", kit.name);
        view.addProperty("description", kit.description);
        view.addProperty("role", kit.role);
        view.addProperty("icon", kit.icon);
        var variants = new JsonObject();
        view.add("variants", variants);
        if (kit.variants == null) return view;

        int remainingPreviewChars = KIT_ITEM_PREVIEW_BUDGET;
        for (var entry : kit.variants.entrySet()) {
            var variant = entry.getValue();
            var data = new JsonObject();
            data.addProperty("name", variant.name);
            data.addProperty("description", variant.description);
            var inventory = new JsonArray();
            var preview = ClassLoadoutPreviewResolver.resolve(player.server, kit, variant);
            var carried = new ArrayList<ItemStack>(preview.inventory.size() + 2);
            carried.add(preview.mainHand);
            carried.add(preview.offHand);
            carried.addAll(preview.inventory);
            for (var stack : carried) {
                if (stack.isEmpty()) continue;
                var row = itemPreview(stack, stack.getCount());
                remainingPreviewChars -= addStackPreview(row, stack, remainingPreviewChars);
                inventory.add(row);
            }
            data.add("inventory", inventory);
            var supplies = new JsonArray();
            for (var supply : ResupplySessionManager.previewItems(variant.resupply)) {
                var stack = supply.stack();
                var row = itemPreview(stack, supply.count());
                row.addProperty("max", supply.max());
                row.addProperty("ammoCost", supply.ammoCost());
                if (!supply.unavailableReason().isEmpty()) {
                    row.addProperty("unavailable", supply.unavailableReason());
                    if (stack.isEmpty() && supply.configuredId() != null && !supply.configuredId().isBlank()) {
                        row.addProperty("name", Component.Serializer.toJson(Component.literal(supply.configuredId())));
                    }
                }
                remainingPreviewChars -= addStackPreview(row, stack, remainingPreviewChars);
                supplies.add(row);
            }
            data.add("resupply", supplies);
            if (variant.resupply != null && variant.resupply.ammoCost != null) {
                data.addProperty("resupplyAmmoCost", Math.max(0, variant.resupply.ammoCost));
            }
            variants.add(entry.getKey(), data);
        }
        return view;
    }

    private static JsonObject itemPreview(ItemStack stack, int count) {
        var row = new JsonObject();
        row.addProperty("count", count);
        if (stack.isEmpty()) {
            row.addProperty("name", Component.Serializer.toJson(Component.literal("补给项目")));
            return row;
        }
        row.addProperty("itemId", BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        CompoundTag tag = stack.getTag();
        String gunName = null;
        if (tag != null && tag.contains("GunId", Tag.TAG_STRING)) {
            String gun = tag.getString("GunId");
            row.addProperty("_gun", gun);
            gunName = LobbyEquipmentData.gunName(gun);
        }
        Component name = gunName == null || gunName.isBlank() ? stack.getHoverName() : Component.translatable(gunName);
        row.addProperty("name", Component.Serializer.toJson(name));
        return row;
    }

    private static int addStackPreview(JsonObject row, ItemStack stack, int remaining) {
        if (remaining <= 0 || stack.isEmpty() || !stack.hasTag()) return 0;
        // Count is carried separately; normalize the item template for rendering.
        var visual = stack.copy();
        visual.setCount(1);
        String data = visual.save(new CompoundTag()).toString();
        if (data.length() > Math.min(remaining, MAX_ITEM_PREVIEW_CHARS)) return 0;
        row.addProperty("stack", data);
        return data.length();
    }

    public record Response(String page, String key, int offset, String payload) {
        static void write(Response packet, FriendlyByteBuf buf) {
            buf.writeUtf(packet.page, 24).writeUtf(packet.key, 256).writeVarInt(packet.offset)
                .writeByteArray(packet.payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        static Response read(FriendlyByteBuf buf) {
            return new Response(buf.readUtf(24), buf.readUtf(256), buf.readVarInt(),
                new String(buf.readByteArray(MAX_RESPONSE_BYTES), java.nio.charset.StandardCharsets.UTF_8));
        }

        void handle(Supplier<NetworkEvent.Context> context) {
            var ctx = context.get();
            ctx.enqueueWork(() -> net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                net.minecraftforge.api.distmarker.Dist.CLIENT,
                () -> () -> {
                    if (List.of("party", "invite", "accept", "decline").contains(page)) {
                        org.espetro.client.gui.PartyScreen.acceptPresence(JSON.fromJson(payload, PartyPresence.class));
                    } else {
                        org.espetro.client.gui.LobbyScreen.accept(this);
                    }
                }));
            ctx.setPacketHandled(true);
        }
    }
}
