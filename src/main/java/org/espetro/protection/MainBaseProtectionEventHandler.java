package org.espetro.protection;

import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.espetro.Espetro;

/**
 * 在标准 Forge 伤害管线的三个阶段提供主基地安全区保护。
 *
 * <p>同时在独立服与单人/局域网集成服生效：通过 {@code isClientSide()} 快速短路保证客户端逻辑零侵入。</p>
 */
@Mod.EventBusSubscriber(modid = Espetro.MOD_ID)
public final class MainBaseProtectionEventHandler {

    private MainBaseProtectionEventHandler() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingAttack(LivingAttackEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (MainBaseProtection.isProtected(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingHurt(LivingHurtEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (MainBaseProtection.isProtected(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingDamage(LivingDamageEvent event) {
        if (event.getEntity().level().isClientSide()) {
            return;
        }
        if (MainBaseProtection.isProtected(event.getEntity())) {
            event.setCanceled(true);
        }
    }
}
