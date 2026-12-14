package org.espetro.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Reuses FancyMenu's external slideshow images ({@code config/fancymenu/slideshows/.../images/*.png})
 * as a smooth crossfading full-screen background for Espetro's multiplayer browser, with zero
 * compile-time dependency on FancyMenu.
 */
@OnlyIn(Dist.CLIENT)
final class MultiplayerSlideshowBackdrop {

    private static final long SLIDE_HOLD_MS = 8_000L;
    private static final long FADE_MS = 1_200L;

    private record SlideTexture(ResourceLocation id, int width, int height) {}

    private static boolean scanned;
    private static final List<Path> slideFiles = new ArrayList<>();
    private static final List<SlideTexture> loadedSlides = new ArrayList<>();
    private static long anchorMs = System.currentTimeMillis();

    private MultiplayerSlideshowBackdrop() {
    }

    static void ensureLoaded(Minecraft mc) {
        if (scanned || mc == null) return;
        scanned = true;
        Path root = mc.gameDirectory.toPath().resolve("config/fancymenu/slideshows");
        if (!Files.isDirectory(root)) return;

        List<Path> candidateDirs = new ArrayList<>();
        for (String preferred : List.of("cool_slideshow", "myslideshow")) {
            Path dir = root.resolve(preferred).resolve("images");
            if (Files.isDirectory(dir)) candidateDirs.add(dir);
        }
        try (Stream<Path> children = Files.list(root)) {
            children.filter(Files::isDirectory)
                .map(p -> p.resolve("images"))
                .filter(Files::isDirectory)
                .filter(d -> !candidateDirs.contains(d))
                .sorted()
                .forEach(candidateDirs::add);
        } catch (Exception ignored) {
        }

        for (Path imgDir : candidateDirs) {
            try (Stream<Path> files = Files.list(imgDir)) {
                List<Path> pngs = files
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                        return n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg");
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
                if (!pngs.isEmpty()) {
                    slideFiles.addAll(pngs);
                    break;
                }
            } catch (Exception ignored) {
            }
        }

        // Load up to 8 slideshow textures lazily once; keeps VRAM bounded while retaining full motion.
        int limit = Math.min(8, slideFiles.size());
        for (int i = 0; i < limit; i++) {
            Path file = slideFiles.get(i);
            try (InputStream in = Files.newInputStream(file)) {
                NativeImage image = NativeImage.read(in);
                int w = image.getWidth();
                int h = image.getHeight();
                DynamicTexture tex = new DynamicTexture(image);
                ResourceLocation loc = ResourceLocation.fromNamespaceAndPath(
                    "espetro", "dynamic/mp_slideshow_" + i);
                mc.getTextureManager().register(loc, tex);
                loadedSlides.add(new SlideTexture(loc, Math.max(1, w), Math.max(1, h)));
            } catch (Exception ignored) {
            }
        }
        anchorMs = System.currentTimeMillis();
    }

    static void render(GuiGraphics graphics, Minecraft mc, int screenW, int screenH) {
        ensureLoaded(mc);
        boolean light = UiTheme.mode() == UiTheme.Mode.LIGHT;
        if (loadedSlides.isEmpty()) {
            int top = light ? 0xFFCFD6CE : 0xFF0E1311;
            int bottom = light ? 0xFFD9E0E4 : 0xFF141B20;
            graphics.fillGradient(0, 0, screenW, screenH, top, bottom);
            return;
        }

        long elapsed = Math.max(0L, System.currentTimeMillis() - anchorMs);
        int count = loadedSlides.size();
        int index = (int) ((elapsed / SLIDE_HOLD_MS) % count);
        long within = elapsed % SLIDE_HOLD_MS;

        SlideTexture current = loadedSlides.get(index);
        drawCover(graphics, current, screenW, screenH, 1.0f);

        if (count > 1 && within >= SLIDE_HOLD_MS - FADE_MS) {
            float alpha = Math.max(0f, Math.min(1f, (within - (SLIDE_HOLD_MS - FADE_MS)) / (float) FADE_MS));
            SlideTexture next = loadedSlides.get((index + 1) % count);
            drawCover(graphics, next, screenW, screenH, alpha);
        }

        // Subtle atmospheric veil so frosted panels pop cleanly on both dark and light themes
        graphics.fill(0, 0, screenW, screenH, light ? 0x44EEF0E8 : 0x660A0E0C);
    }

    private static void drawCover(GuiGraphics graphics, SlideTexture tex, int targetW, int targetH, float alpha) {
        if (alpha <= 0.005f) return;
        float scale = Math.max(targetW / (float) tex.width(), targetH / (float) tex.height());
        int drawW = Math.max(targetW, Math.round(tex.width() * scale));
        int drawH = Math.max(targetH, Math.round(tex.height() * scale));
        int x = (targetW - drawW) / 2;
        int y = (targetH - drawH) / 2;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, alpha);
        graphics.blit(tex.id(), x, y, drawW, drawH, 0f, 0f, tex.width(), tex.height(), tex.width(), tex.height());
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
    }
}
