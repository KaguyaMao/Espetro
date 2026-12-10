package org.espetro.team;

import org.espetro.mapconfig.BattlefieldContext;
import org.espetro.vehicle.VehicleConfig;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RoundOpeningRulesTest {
    @Test
    void symmetricTicketsAndBothVehicleDelayPathsFollowTheCurrentRound() {
        var type = new VehicleConfig.VehicleTypeConfig(1, 5);
        var slot = new VehicleConfig.VehicleSlotConfig();
        type.initialDeployDelayAttackSeconds = 180;
        type.initialDeployDelayDefendSeconds = 0;
        slot.initialDeployDelayAttackSeconds = 75;
        slot.initialDeployDelayDefendSeconds = 25;
        String previous = BattlefieldContext.getObjectiveMode();
        String lane = BattlefieldContext.getObjectiveLane();
        try {
            for (String mode : new String[]{"AAS", "RAAS", "AAS"}) {
                BattlefieldContext.setResolvedObjective(mode, "");
                for (String team : new String[]{"ATTACK", "DEFEND"}) {
                    boolean attack = mode.equals("RAAS") || team.equals("ATTACK");
                    assertEquals(attack ? 280 : 1200, RoundOpeningRules.forTeam(team, 280, 1200));
                    assertEquals(attack ? 180 : 0, type.initialDeployDelaySeconds(team));
                    assertEquals(attack ? 75 : 25, slot.initialDeployDelaySeconds(team));
                }
            }
        } finally {
            BattlefieldContext.setResolvedObjective(previous, lane);
        }
    }
}
