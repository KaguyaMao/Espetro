package org.espetro.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jetbrains.annotations.Nullable;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Loads and caches local map showcase images ({@code EsWorld/<map>.png}, {@code EsWorld/lobby.png})
 * and faction flag images ({@code EsFactions/<flag>} or resource-pack paths) for the multiplayer browser.
 */
@OnlyIn(Dist.CLIENT)
final class MultiplayerTextureCache {

    record LoadedTexture(ResourceLocation id, int width, int height,
                         int cropX, int cropY, int cropW, int cropH) {
        LoadedTexture(ResourceLocation id, int width, int height) {
            this(id, width, height, 0, 0, width, height);
        }
    }

    private static final Map<String, LoadedTexture> MAP_CACHE = new HashMap<>();
    private static final Map<String, LoadedTexture> FLAG_CACHE = new HashMap<>();

    private MultiplayerTextureCache() {
    }

    @Nullable
    static LoadedTexture resolveMapPreview(Minecraft mc, @Nullable String mapFolder, boolean lobby) {
        if (mc == null) return null;
        String key = lobby ? "__lobby__" : (mapFolder == null ? "" : mapFolder.trim());
        if (key.isEmpty()) return null;
        if (MAP_CACHE.containsKey(key)) {
            return MAP_CACHE.get(key);
        }
        Path gameDir = mc.gameDirectory.toPath();
        Path file = lobby
            ? resolveLobbyImage(gameDir)
            : MapVotePreviewResolver.resolve(gameDir, key);
        LoadedTexture tex = file != null ? loadFromFile(mc, file, "mp_map_" + Integer.toHexString(key.hashCode())) : null;
        MAP_CACHE.put(key, tex);
        return tex;
    }

    @Nullable
    static LoadedTexture resolveFactionFlag(Minecraft mc, @Nullable String configuredPath) {
        if (mc == null || configuredPath == null || configuredPath.isBlank()) return null;
        String key = configuredPath.trim();
        if (FLAG_CACHE.containsKey(key)) {
            return FLAG_CACHE.get(key);
        }
        LoadedTexture tex = null;
        Path gameDir = mc.gameDirectory.toPath();
        Path file = resolveFlagFile(gameDir, key);
        if (file != null) {
            tex = loadFromFile(mc, file, "mp_flag_" + Integer.toHexString(key.hashCode()), true);
        }
        if (tex == null && key.contains(":")) {
            ResourceLocation rl = ResourceLocation.tryParse(key);
            if (rl != null) {
                tex = loadFromResource(mc, rl);
            }
        }
        FLAG_CACHE.put(key, tex);
        return tex;
    }

    /**
     * Resolves a faction {@code flag_image} under {@code <gameDir>/EsFactions/flags/}
     * (also accepting {@code flags/<name>}, missing {@code .png} suffix, or direct {@code EsFactions/<name>}).
     */
    @Nullable
    static Path resolveFlagFile(Path gameDir, @Nullable String rawFlag) {
        if (gameDir == null || rawFlag == null || rawFlag.isBlank() || rawFlag.contains(":")) {
            return null;
        }
        String normalized = rawFlag.trim().replace('\\', '/');
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        if (normalized.isEmpty()) return null;

        Path root = gameDir.resolve("EsFactions").toAbsolutePath().normalize();
        Path flagsDir = root.resolve("flags").normalize();

        List<String> nameVariants = normalized.toLowerCase(java.util.Locale.ROOT).endsWith(".png")
            ? List.of(normalized)
            : List.of(normalized, normalized + ".png");

        // 1. Primary: <gameDir>/EsFactions/flags/<flag_image>
        for (String variant : nameVariants) {
            String stripped = variant.toLowerCase(java.util.Locale.ROOT).startsWith("flags/")
                ? variant.substring("flags/".length()) : variant;
            Path candidate = flagsDir.resolve(stripped).normalize();
            if (candidate.startsWith(flagsDir) && Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
                return candidate;
            }
        }

        // 2. Secondary: <gameDir>/EsFactions/<flag_image>
        for (String variant : nameVariants) {
            Path candidate = root.resolve(variant).normalize();
            if (candidate.startsWith(root) && Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
                return candidate;
            }
        }

        // 3. Case-insensitive filename match inside <gameDir>/EsFactions/flags/
        if (Files.isDirectory(flagsDir)) {
            String baseName = normalized.contains("/")
                ? normalized.substring(normalized.lastIndexOf('/') + 1) : normalized;
            String baseWithPng = baseName.toLowerCase(java.util.Locale.ROOT).endsWith(".png")
                ? baseName : baseName + ".png";
            try (var stream = Files.list(flagsDir)) {
                for (Path p : stream.toList()) {
                    if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue;
                    String fn = p.getFileName().toString();
                    if (fn.equalsIgnoreCase(baseName) || fn.equalsIgnoreCase(baseWithPng)) {
                        return p;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    @Nullable
    private static Path resolveLobbyImage(Path gameDir) {
        for (String rootName : List.of("EsWorld", "Esworld")) {
            Path root = gameDir.resolve(rootName).toAbsolutePath().normalize();
            for (String fileName : List.of("lobby.png", "hub.png")) {
                Path candidate = root.resolve(fileName).normalize();
                if (candidate.startsWith(root) && Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    @Nullable
    private static LoadedTexture loadFromFile(Minecraft mc, Path file, String dynamicName) {
        return loadFromFile(mc, file, dynamicName, false);
    }

    @Nullable
    private static LoadedTexture loadFromFile(Minecraft mc, Path file, String dynamicName, boolean trimTransparent) {
        try (InputStream in = Files.newInputStream(file)) {
            NativeImage image = NativeImage.read(in);
            int w = Math.max(1, image.getWidth());
            int h = Math.max(1, image.getHeight());
            int cropX = 0, cropY = 0, cropW = w, cropH = h;
            if (trimTransparent) {
                int minX = w, minY = h, maxX = -1, maxY = -1;
                for (int py = 0; py < h; py++) {
                    for (int px = 0; px < w; px++) {
                        int alpha = (image.getPixelRGBA(px, py) >>> 24) & 0xFF;
                        if (alpha > 10) {
                            if (px < minX) minX = px;
                            if (py < minY) minY = py;
                            if (px > maxX) maxX = px;
                            if (py > maxY) maxY = py;
                        }
                    }
                }
                if (maxX >= minX && maxY >= minY) {
                    cropX = minX;
                    cropY = minY;
                    cropW = maxX - minX + 1;
                    cropH = maxY - minY + 1;
                }
            }
            DynamicTexture texture = new DynamicTexture(image);
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath("espetro", "dynamic/" + dynamicName);
            mc.getTextureManager().register(loc, texture);
            return new LoadedTexture(loc, w, h, cropX, cropY, cropW, cropH);
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private static LoadedTexture loadFromResource(Minecraft mc, ResourceLocation loc) {
        try {
            Optional<Resource> res = mc.getResourceManager().getResource(loc);
            if (res.isEmpty()) return null;
            try (InputStream in = res.get().open()) {
                NativeImage img = NativeImage.read(in);
                int w = Math.max(1, img.getWidth());
                int h = Math.max(1, img.getHeight());
                img.close();
                return new LoadedTexture(loc, w, h);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    /** Draws texture centered and cropped to completely fill {@code (x, y, w, h)} without distortion. */
    static void drawCover(GuiGraphics graphics, LoadedTexture tex, int x, int y, int w, int h) {
        if (tex == null || w <= 0 || h <= 0) return;
        float scale = Math.max(w / (float) tex.width(), h / (float) tex.height());
        float visW = w / scale;
        float visH = h / scale;
        float u0 = (tex.width() - visW) * 0.5f;
        float v0 = (tex.height() - visH) * 0.5f;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        graphics.blit(tex.id(), x, y, w, h, u0, v0, Math.round(visW), Math.round(visH), tex.width(), tex.height());
    }

    /** Draws trimmed opaque flag flush to bottom-left or bottom-right corner without any border or padding. */
    static void drawCornerFlag(GuiGraphics graphics, LoadedTexture tex,
                               int anchorX, int anchorBottomY, int maxW, int maxH, boolean alignRight) {
        if (tex == null || maxW <= 0 || maxH <= 0) return;
        float scale = Math.min(maxW / (float) tex.cropW(), maxH / (float) tex.cropH());
        int drawW = Math.max(1, Math.round(tex.cropW() * scale));
        int drawH = Math.max(1, Math.round(tex.cropH() * scale));
        int dx = alignRight ? (anchorX - drawW) : anchorX;
        int dy = anchorBottomY - drawH;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        graphics.blit(tex.id(), dx, dy, drawW, drawH,
            (float) tex.cropX(), (float) tex.cropY(), tex.cropW(), tex.cropH(), tex.width(), tex.height());
    }
}
