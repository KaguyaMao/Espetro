package org.espetro.client.gui;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec2;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.util.Objects;
import java.util.Optional;

/** Renders the gun and its installed attachments through TaCZ's gunsmith renderer path. */
final class LobbyGunPreview {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation GUN_ITEM = ResourceLocation.fromNamespaceAndPath("tacz", "modern_kinetic_gun");
    private static final float DEFAULT_YAW = -14f;
    private static final float DEFAULT_PITCH = 12f;

    private ResourceLocation selectedId;
    private ItemStack baseGun = ItemStack.EMPTY;
    private Object framedModel;
    private float modelSpan = 3.2f;
    private Object failedModel;
    private ItemStack failedStack = ItemStack.EMPTY;
    private float yaw = DEFAULT_YAW;
    private float pitch = DEFAULT_PITCH;
    private float zoom = 1;

    void reset() {
        yaw = DEFAULT_YAW;
        pitch = DEFAULT_PITCH;
        zoom = 1;
    }

    void rotate(double dx, double dy) {
        yaw = (float) ((yaw + dx * .8) % 360);
        pitch = Math.max(-75, Math.min(75, pitch + (float) dy * .8f));
    }

    void zoom(double wheelAmount) {
        zoom = (float) Math.max(.45, Math.min(2.8, zoom * Math.pow(1.18, wheelAmount)));
    }

    /** Returns false when the client cannot display this gun, allowing a flat-icon fallback. */
    boolean render(GuiGraphics gui, String gunId, ItemStack stack, int x, int y, int w, int h, float shiftX) {
        if (w < 20 || h < 20 || gunId == null) return false;
        ResourceLocation id = ResourceLocation.tryParse(gunId);
        TaczApi api = TaczApi.INSTANCE;
        if (id == null || api == null) return false;
        if (!Objects.equals(selectedId, id)) {
            selectedId = id;
            baseGun = ItemStack.EMPTY;
            framedModel = null;
            failedModel = null;
            failedStack = ItemStack.EMPTY;
            reset();
        }
        ItemStack preview = stack;
        if (stack == null || stack.isEmpty() || stack.getTag() == null
            || !id.equals(ResourceLocation.tryParse(stack.getTag().getString("GunId")))) {
            if (baseGun.isEmpty()) {
                var item = ForgeRegistries.ITEMS.getValue(GUN_ITEM);
                baseGun = item == null ? ItemStack.EMPTY : new ItemStack(item);
                if (!baseGun.isEmpty()) baseGun.getOrCreateTag().putString("GunId", id.toString());
            }
            preview = baseGun;
        }
        if (preview.isEmpty()) return false;

        Object model;
        try {
            Object display = ((Optional<?>) api.display.invoke(null, preview)).orElse(null);
            model = display == null ? null : api.model.invoke(display);
            if (model == null || (model == failedModel && ItemStack.matches(preview, failedStack))) return false;
            if (model != framedModel) {
                modelSpan = estimateSpan(api, id, model);
                framedModel = model;
            }
            api.markGui.invoke(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return false;
        }

        float scale = Math.min((w - 12) / modelSpan, (h - 10) / 1.55f) * zoom;
        try {
            draw(gui, preview, x, y, w, h, scale, shiftX);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            failedModel = model;
            failedStack = preview.copy();
            LOGGER.debug("Cannot render TaCZ gun preview for {}", id, failure);
            return false;
        }
    }

    private void draw(GuiGraphics gui, ItemStack stack, int x, int y, int w, int h, float scale, float shiftX) {
        var client = Minecraft.getInstance();
        gui.flush();
        gui.enableScissor(x, y, x + w, y + h);
        PoseStack view = RenderSystem.getModelViewStack();
        view.pushPose();
        try {
            view.mulPoseMatrix(gui.pose().last().pose());
            float depth = Math.min(4000, Math.max(w, h) * 1.4f + 80);
            view.translate(x + w * .5f + shiftX, y + h * .5f, depth);
            view.last().pose().scale(scale, -scale, scale);
            view.mulPose(Axis.XP.rotationDegrees(pitch));
            view.mulPose(Axis.YP.rotationDegrees(yaw));
            RenderSystem.applyModelViewMatrix();
            Lighting.setupForFlatItems();

            var buffers = client.renderBuffers().bufferSource();
            // In TaCZ, GUI selects the flat slot texture and FIXED selects the full gun geometry.
            client.getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, LightTexture.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY, new PoseStack(), buffers, client.level, 0);
            buffers.endBatch();
        } finally {
            Lighting.setupFor3DItems();
            view.popPose();
            RenderSystem.applyModelViewMatrix();
            gui.disableScissor();
        }
    }

    private static float estimateSpan(TaczApi api, ResourceLocation id, Object model) throws ReflectiveOperationException {
        Vec2 bounds = (Vec2) api.modelSize.invoke(model);
        Object index = ((Optional<?>) api.index.invoke(null, id)).orElse(null);
        boolean pistol = index != null && "pistol".equals(api.gunType.invoke(index));
        if (bounds == null || !Float.isFinite(bounds.x) || bounds.x <= 0) return pistol ? 1.25f : 3.2f;
        return pistol ? Math.max(.82f, bounds.x * .56f) : Math.max(1.7f, bounds.x * 1.31f);
    }

    private record TaczApi(Method display, Method model, Method modelSize, Method markGui, Method index, Method gunType) {
        private static final TaczApi INSTANCE = load();

        private static TaczApi load() {
            try {
                Class<?> api = Class.forName("com.tacz.guns.api.TimelessAPI");
                Class<?> display = Class.forName("com.tacz.guns.client.resource.GunDisplayInstance");
                Class<?> model = Class.forName("com.tacz.guns.client.model.BedrockGunModel");
                Class<?> renderDistance = Class.forName("com.tacz.guns.util.RenderDistance");
                Class<?> index = Class.forName("com.tacz.guns.client.resource.index.ClientGunIndex");
                return new TaczApi(api.getMethod("getGunDisplay", ItemStack.class), display.getMethod("getGunModel"),
                    model.getMethod("getSize"), renderDistance.getMethod("markGuiRenderTimestamp"),
                    api.getMethod("getClientGunIndex", ResourceLocation.class), index.getMethod("getType"));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                return null;
            }
        }
    }
}
