package org.espetro.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.toasts.ToastComponent;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ToastComponent.class)
public abstract class TestingNoticeMixin {
    @Unique private static final String espetro$notice =
        "本项目处于中期测试阶段，可能会出现bug与问题，请耐心上报管理";

    @Inject(method = "render", at = @At("RETURN"), require = 1)
    private void espetro$testingNotice(GuiGraphics graphics, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        // The toast pass also runs while fonts and shaders are being loaded.
        if (mc.getOverlay() instanceof LoadingOverlay || GameRenderer.getRendertypeTextSeeThroughShader() == null) return;

        int screenWidth = graphics.guiWidth();
        int textWidth = mc.font.width(espetro$notice);
        if (screenWidth <= 6 || textWidth <= 0) return;
        float scale = Math.min(0.7f, (screenWidth - 6f) / textWidth);
        var pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate(screenWidth * 0.5f, 2f, 0f);
            pose.scale(scale, scale, 1f);
            mc.font.drawInBatch(espetro$notice, -textWidth * 0.5f, 0f, 0x66F0F2E8, false,
                pose.last().pose(), graphics.bufferSource(), Font.DisplayMode.SEE_THROUGH, 0, LightTexture.FULL_BRIGHT);
        } finally {
            pose.popPose();
        }
    }
}
