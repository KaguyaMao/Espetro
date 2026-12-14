package org.espetro.mixin.network;

import com.mojang.serialization.Codec;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.status.ClientboundStatusResponsePacket;
import net.minecraft.network.protocol.status.ServerStatus;
import org.espetro.network.EspetroServerStatusRegistry;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Extends Minecraft's SLP {@link ClientboundStatusResponsePacket} with Espetro's live match
 * status JSON field on send, and extracts it on receive without breaking vanilla compatibility.
 */
@Mixin(ClientboundStatusResponsePacket.class)
public abstract class StatusResponsePacketMixin {

    @Shadow
    @Final
    private ServerStatus status;

    @Shadow(remap = false)
    @Final
    private String cachedStatus;

    @Inject(method = "write", at = @At("HEAD"), cancellable = true)
    private void espetro$writeAugmentedStatus(FriendlyByteBuf buf, CallbackInfo ci) {
        String augmented = EspetroServerStatusRegistry.encodeAugmentedJson(this.status, this.cachedStatus);
        if (augmented != null) {
            buf.writeUtf(augmented, 262_144);
            ci.cancel();
        }
    }

    @Redirect(
        method = "<init>(Lnet/minecraft/network/FriendlyByteBuf;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/FriendlyByteBuf;readJsonWithCodec(Lcom/mojang/serialization/Codec;)Ljava/lang/Object;"
        )
    )
    private static Object espetro$readAndCaptureStatus(FriendlyByteBuf buf, Codec<?> codec) {
        return EspetroServerStatusRegistry.readAndCapture(buf, codec);
    }
}
