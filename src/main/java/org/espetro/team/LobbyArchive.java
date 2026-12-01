package org.espetro.team;

import com.google.gson.Gson;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.loading.FMLPaths;
import org.espetro.Espetro;
import org.espetro.mapconfig.ExternalConfigBootstrap;
import org.espetro.mapconfig.LobbyMapCatalog;
import org.espetro.network.RoundReport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/** Server-thread capture of completed rounds. Live frames never leave the server. */
public final class LobbyArchive {
    private static final Gson JSON = new Gson();
    private static final int SAMPLE_INTERVAL = 1200;
    private static final List<Frame> frames = new ArrayList<>();
    private static MinecraftServer owner;
    private static int startTick;
    private static int nextSample;
    private static UUID roundId;
    private static long started;

    public record Position(UUID player, String name, String side, String dimension, double x, double y, double z) {}
    public record Frame(int tick, List<Position> positions) {}
    public record Faction(String name, String flag) {}
    public record Summary(UUID id, long started, String map, String mode, String winner,
                          Faction attack, Faction defend, int attackTickets, int defendTickets, int duration,
                          LobbyMapCatalog.Bounds bounds) {}
    public record Entry(Summary summary, RoundReport report, List<Frame> frames) {}

    private LobbyArchive() {}

    static void begin(MinecraftServer server) {
        owner = server;
        roundId = UUID.randomUUID();
        started = Instant.now().toEpochMilli();
        frames.clear();
        startTick = server.getTickCount();
        nextSample = startTick + SAMPLE_INTERVAL;
        capture(server);
    }

    public static void tick(MinecraftServer server) {
        if (server == owner && server.getTickCount() >= nextSample
            && GameStateManager.getInstance().getCurrentPhase() == GamePhase.BATTLE) {
            capture(server);
            nextSample = server.getTickCount() + SAMPLE_INTERVAL;
        }
    }

    private static void capture(MinecraftServer server) {
        var positions = new ArrayList<Position>();
        var battle = org.espetro.mapconfig.BattlefieldContext.getOrNull();
        for (var player : server.getPlayerList().getPlayers()) {
            if (battle != null && !player.level().dimension().equals(battle.dimensionKey)) continue;
            String side = Espetro.getPlayerTeam(player);
            if (!"ATTACK".equals(side) && !"DEFEND".equals(side)) continue;
            positions.add(new Position(player.getUUID(), player.getGameProfile().getName(), side,
                player.level().dimension().location().toString(), player.getX(), player.getY(), player.getZ()));
        }
        frames.add(new Frame(server.getTickCount() - startTick, List.copyOf(positions)));
    }

    private static Path directory() {
        return FMLPaths.GAMEDIR.get().resolve("EsRecord");
    }

    private static Path file(UUID id) {
        return directory().resolve(id + ".json");
    }

    public static void finish(MinecraftServer server, String winner, int attackTickets, int defendTickets,
                              RoundReport report) {
        if (server != owner || roundId == null) return;
        var classes = ClassSelectManager.getInstance();
        String map = GameStateManager.getInstance().getCurrentMapFolder();
        var bounds = ExternalConfigBootstrap.findByMapFolder(map).map(LobbyMapCatalog::bounds).orElse(null);
        var summary = new Summary(roundId, started, map,
            org.espetro.mapconfig.BattlefieldContext.getObjectiveMode(), winner,
            faction(classes.getFinalAttackClass()), faction(classes.getFinalDefendClass()),
            attackTickets, defendTickets, report.duration(), bounds);
        try {
            Files.createDirectories(directory());
            Path temporary = Files.createTempFile(directory(), "round-", ".tmp");
            try {
                Files.writeString(temporary, JSON.toJson(new Entry(summary, report, List.copyOf(frames))));
                try {
                    Files.move(temporary, file(roundId), StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temporary, file(roundId));
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
            LobbyPlayerTotals.get(server).record(roundId, report);
        } catch (IOException e) {
            Espetro.LOGGER.error("Could not export round {}", roundId, e);
        } finally {
            reset();
        }
    }

    private static Faction faction(String id) {
        var data = id == null ? null : FactionDataProvider.getOrCreateLoader().getFaction(id);
        if (data == null) return new Faction("", "");
        String name = data.name != null && !data.name.isBlank() ? data.name : data.showName;
        return new Faction(name == null ? "" : name, data.flagImage);
    }

    static void reset() {
        owner = null;
        roundId = null;
        frames.clear();
    }

    public static Entry read(UUID id) {
        try {
            if (!Files.isRegularFile(file(id))) return null;
            try (var reader = Files.newBufferedReader(file(id))) {
                return JSON.fromJson(reader, Entry.class);
            }
        } catch (IOException | RuntimeException e) {
            Espetro.LOGGER.warn("Could not read round {}", id, e);
            return null;
        }
    }

    public static List<Summary> list(int offset) {
        return list("", offset);
    }

    public static List<Summary> list(String query, int offset) {
        if (!Files.isDirectory(directory())) return List.of();
        String search = Objects.toString(query, "").strip().toLowerCase(Locale.ROOT);
        try (var files = Files.list(directory())) {
            return files.filter(path -> path.getFileName().toString().endsWith(".json"))
                .sorted(Comparator.comparingLong(LobbyArchive::modified).reversed().thenComparing(Path::toString))
                .map(path -> {
                    try {
                        String name = path.getFileName().toString();
                        UUID id = UUID.fromString(name.substring(0, name.length() - 5));
                        return readSummary(id);
                    } catch (IllegalArgumentException e) {
                        return null;
                    }
                }).filter(Objects::nonNull).filter(summary -> matches(summary, search))
                .skip(Math.max(0, offset)).limit(24).toList();
        } catch (IOException e) {
            Espetro.LOGGER.warn("Could not list round archives", e);
            return List.of();
        }
    }

    private static boolean matches(Summary summary, String search) {
        if (search.isEmpty()) return true;
        String map = Objects.toString(summary.map(), "");
        String displayName = ExternalConfigBootstrap.findByMapFolder(map).map(config -> config.displayName).orElse("");
        String text = (map + " " + displayName + " " + Objects.toString(summary.mode(), "")).toLowerCase(Locale.ROOT);
        for (String token : search.split("\\s+")) {
            if (!text.contains(token)) return false;
        }
        return true;
    }

    private static Summary readSummary(UUID id) {
        try (var reader = new com.google.gson.stream.JsonReader(Files.newBufferedReader(file(id)))) {
            reader.beginObject();
            while (reader.hasNext()) {
                if (reader.nextName().equals("summary")) return JSON.fromJson(reader, Summary.class);
                reader.skipValue();
            }
        } catch (IOException | RuntimeException e) {
            Espetro.LOGGER.warn("Could not read round summary {}", id, e);
        }
        return null;
    }

    private static long modified(Path file) {
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    public static boolean delete(UUID id) throws IOException {
        return Files.deleteIfExists(file(id));
    }
}
