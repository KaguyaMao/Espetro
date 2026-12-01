package org.espetro.team;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.espetro.network.RoundReport;

import java.util.UUID;

public final class LobbyPlayerTotals extends SavedData {
    private final CompoundTag data;

    private LobbyPlayerTotals(CompoundTag data) {
        this.data = data;
    }

    public static LobbyPlayerTotals get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
            LobbyPlayerTotals::new, () -> new LobbyPlayerTotals(new CompoundTag()), "espetro_lobby_totals");
    }

    public RoundReport.Score score(UUID player) {
        var row = data.getCompound("players").getCompound(player.toString());
        return new RoundReport.Score(row.getLong("combat"), row.getLong("logistics"),
            row.getLong("rescue"), row.getLong("capture"));
    }

    void record(UUID round, RoundReport report) {
        var rounds = data.getCompound("rounds");
        if (rounds.contains(round.toString())) return;
        var players = data.getCompound("players");
        for (var player : report.players()) {
            var old = score(player.id());
            var addition = player.score();
            var row = new CompoundTag();
            row.putLong("combat", old.combat() + addition.combat());
            row.putLong("logistics", old.logistics() + addition.logistics());
            row.putLong("rescue", old.rescue() + addition.rescue());
            row.putLong("capture", old.capture() + addition.capture());
            players.put(player.id().toString(), row);
        }
        rounds.putBoolean(round.toString(), true);
        data.put("rounds", rounds);
        data.put("players", players);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        return tag.merge(data);
    }
}
