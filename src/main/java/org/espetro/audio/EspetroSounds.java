package org.espetro.audio;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import org.espetro.Espetro;

/**
 * Espetro 自定义音效事件注册表。
 *
 * <p>独立于 {@link Espetro} 主类静态初始化块，避免非 Bootstrap 单元测试访问
 * {@code Espetro.LOGGER} 时提前触发原版 {@link Registries} 初始化异常。</p>
 */
public final class EspetroSounds {

    public static final DeferredRegister<SoundEvent> SOUND_EVENTS =
        DeferredRegister.create(Registries.SOUND_EVENT, Espetro.MOD_ID);

    /** 启动视频随片音频事件。 */
    public static final RegistryObject<SoundEvent> SPLASH_AUDIO =
        SOUND_EVENTS.register("splash_audio", () -> SoundEvent.createVariableRangeEvent(
            ResourceLocation.fromNamespaceAndPath(Espetro.MOD_ID, "splash_audio")));

    private EspetroSounds() {
    }

    public static void register(IEventBus modEventBus) {
        SOUND_EVENTS.register(modEventBus);
    }
}
