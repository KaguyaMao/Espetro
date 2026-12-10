package org.espetro.team;

import org.espetro.mapconfig.BattlefieldContext;

/** Selects the opening value without changing faction ownership or spawn positions. */
public final class RoundOpeningRules {
    private RoundOpeningRules() {}

    public static int forTeam(String team, int attackerValue, int defenderValue) {
        return "DEFEND".equalsIgnoreCase(team)
            && !TeamDisplayNames.isSymmetricMode(BattlefieldContext.getObjectiveMode())
            ? defenderValue : attackerValue;
    }
}
