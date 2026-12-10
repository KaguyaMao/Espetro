package org.espetro.vehicle;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EngineStartGateTest {
    @Test
    void blocksBothRaasSidesAndOnlyTheAasAttackerDuringDeployment() {
        assertTrue(EngineStartGate.blocksTeamDuringDeployment("ATTACK", true));
        assertTrue(EngineStartGate.blocksTeamDuringDeployment("DEFEND", true));
        assertFalse(EngineStartGate.blocksTeamDuringDeployment(null, true));
        assertTrue(EngineStartGate.blocksTeamDuringDeployment("ATTACK", false));
        assertFalse(EngineStartGate.blocksTeamDuringDeployment("DEFEND", false));
    }
}
