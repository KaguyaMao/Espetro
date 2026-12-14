package org.espetro.tips;

import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.espetro.Espetro;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight server-side event listeners for tip triggers that are best observed via state edge transitions.
 */
@Mod.EventBusSubscriber(modid = Espetro.MOD_ID)
public final class InGameTipServerEvents {

    private static final String REALGRISLY_DOWNED_KEY = "realgrisly_downed";
    private static final Set<UUID> DOWNED_PLAYERS = ConcurrentHashMap.newKeySet();

    private InGameTipServerEvents() {
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END
            || !(event.player instanceof ServerPlayer player)
            || (player.tickCount % 10) != 0) {
            return;
        }
        boolean downed = player.isAlive()
            && !player.isSpectator()
            && player.getPersistentData().getBoolean(REALGRISLY_DOWNED_KEY);
        UUID uuid = player.getUUID();
        if (downed) {
            if (DOWNED_PLAYERS.add(uuid)) {
                InGameTipService.trigger(player, InGameTipIds.FIRST_DOWNED);
            }
        } else {
            DOWNED_PLAYERS.remove(uuid);
        }
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() != null) {
            DOWNED_PLAYERS.remove(event.getEntity().getUUID());
        }
    }
}
