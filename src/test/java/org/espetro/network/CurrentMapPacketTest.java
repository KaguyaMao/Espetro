package org.espetro.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.espetro.team.GamePhase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CurrentMapPacketTest {

    @Test
    void mapVoteRoundTripsSeparateBallotsForOneMap() {
        String aas = "AAS:arena";
        String raas = "RAAS:arena";
        var cards = java.util.List.of(
            new MapVoteStatePacket.Candidate("arena", "AAS · Arena", "espetro:arena", aas),
            new MapVoteStatePacket.Candidate("arena", "RAAS · Arena", "espetro:arena", raas));
        var votes = java.util.Map.of(aas, 2, raas, 4);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            new MapVoteStatePacket(false, 0, 100L, cards, votes, aas, raas, "RAAS · Arena").write(buffer);
            var decoded = MapVoteStatePacket.read(buffer);
            assertEquals("arena", decoded.candidates.get(1).mapFolder);
            assertEquals(java.util.List.of(aas, raas), decoded.candidates.stream().map(c -> c.voteId).toList());
            assertEquals(votes, decoded.tally);
            assertEquals(aas, decoded.myVoteMapFolder);
            assertEquals(raas, decoded.winnerMapFolder);
            assertEquals("RAAS · Arena", decoded.winnerDisplayName);
        } finally {
            buffer.release();
        }
    }

    @Test
    void gamePhaseRoundTripsCurrentMapFolder() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            new GamePhaseSyncPacket(GamePhase.ROUND_END, "desert_assault", "RAAS", "沙漠突击")
                .write(buffer);
            GamePhaseSyncPacket decoded = GamePhaseSyncPacket.read(buffer);
            assertEquals("ROUND_END", decoded.getPhaseName());
            assertEquals("desert_assault", decoded.getMapFolder());
            assertEquals("RAAS", decoded.getObjectiveMode());
            assertEquals("沙漠突击", decoded.getMapDisplayName());
        } finally {
            buffer.release();
        }
    }

    @Test
    void gameStateRoundTripsCurrentMapFolder() {
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            new GameStateResponsePacket(
                "DEPLOYING", "ATTACK", "army", "ATTACK", 120,
                "urban_front", "AAS", "城市前线").write(buffer);
            GameStateResponsePacket decoded = GameStateResponsePacket.read(buffer);
            assertEquals("urban_front", decoded.getMapFolder());
            assertEquals(120, decoded.getTimeRemaining());
            assertEquals("AAS", decoded.getObjectiveMode());
            assertEquals("城市前线", decoded.getMapDisplayName());
        } finally {
            buffer.release();
        }
    }
}
