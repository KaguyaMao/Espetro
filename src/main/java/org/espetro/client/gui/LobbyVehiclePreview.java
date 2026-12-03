package org.espetro.client.gui;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.espetro.vehicle.SbwVehicleSeatResolver;
import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Uses the registered SBW renderer with a client-only vehicle in its neutral pose. */
final class LobbyVehiclePreview {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int[][] FACES = {{0, 1, 3, 2}, {4, 6, 7, 5}, {0, 4, 5, 1},
        {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 5, 7, 3}};
    private static final int[] EDGES = {1, 2, 4};
    private static final int BOX_EDGE = 0xA562DED9;
    private static final int HOVER_FACE = 0x48FFD45C;
    private static final float BOX_LINE = .2f;
    private static final float BOX_LINE_HOVER = .7f;
    private static final int DAMAGE_RED = 0xE5484D;
    private static final int DAMAGE_BLUE = 0x4D8BE5;
    private static final int DAMAGE_GREEN = 0x59C46B;
    private static final int GRID_LINE = 0x33469B92;
    private static final int GRID_AXIS = 0x60469B92;
    private static final double ZOOM_STEP = 1.18;
    private static final float MIN_ZOOM = .4f;
    private static final float MAX_ZOOM = 3.5f;

    private ClientLevel level;
    private Entity entity;
    private String key;
    private JsonObject boxData;
    private List<CollisionBox> collisionBoxes = List.of();
    private Bounds bounds = Bounds.fallback(null);
    private Method markGuiRender;
    private float yaw = 35;
    private float pitch = 18;
    private float zoomScale = 1;
    private boolean modelFailed;
    private boolean dragging;
    boolean boxes;
    boolean collisions = true;

    void beginDrag() {
        dragging = true;
    }

    void endDrag() {
        dragging = false;
    }

    void rotate(double dx, double dy) {
        yaw = (float) ((yaw + dx) % 360);
        pitch = Math.max(-75, Math.min(75, pitch + (float) dy));
    }

    void zoom(double wheelDelta) {
        if (!Double.isFinite(wheelDelta)) return;
        double adjusted = zoomScale * Math.pow(ZOOM_STEP, wheelDelta);
        zoomScale = (float) Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, adjusted));
    }

    boolean selectVehicle(String id) {
        if (Objects.equals(key, id)) return false;
        key = id;
        yaw = 35;
        pitch = 18;
        zoomScale = 1;
        return true;
    }

    float scaleToFit(int width, int height) {
        return Math.min(width * .9f, height * .82f) / bounds.diameter * zoomScale;
    }

    void render(GuiGraphics gui, Font font, String id, JsonObject data,
                int x, int y, int w, int h, int mx, int my, float shiftX) {
        if (w < 30 || h < 30) return;
        var client = Minecraft.getInstance();
        boolean changedVehicle = selectVehicle(id);
        if (level != client.level || changedVehicle) {
            level = client.level;
            entity = createVehicle(id);
            markGuiRender = findGuiRenderHook(entity);
            modelFailed = false;
            boxData = null;
        }
        if (boxData != data) {
            boxData = data;
            collisionBoxes = readBoxes(data, entity);
            bounds = Bounds.of(collisionBoxes, entity);
        }

        float scale = scaleToFit(w, h);
        float depth = Math.max(w, h) + 40;
        float feather = (float) (1 / client.getWindow().getGuiScale());
        var modelPose = new PoseStack();
        modelPose.translate(x + w * .5f + shiftX, y + h * .46f, depth);
        // Reflect world Y into screen space while keeping the lighting normals unit length.
        modelPose.last().pose().scale(scale, -scale, scale);
        modelPose.last().normal().scale(1, -1, 1);
        modelPose.mulPose(Axis.XP.rotationDegrees(pitch));
        modelPose.mulPose(Axis.YP.rotationDegrees(yaw));
        modelPose.translate(-bounds.cx, -bounds.cy, -bounds.cz);
        var projection = new Matrix4f(modelPose.last().pose());

        gui.enableScissor(x, y, x + w, y + h);
        try {
            drawGrid(gui, projection, feather);
            if (entity != null && !modelFailed) renderModel(gui, client, modelPose);
            boolean pick = !dragging && mx >= x && mx < x + w && my >= y && my < y + h;
            CollisionBox hovered = boxes ? drawBoxes(gui, projection, feather, mx, my, pick) : null;
            gui.pose().pushPose();
            try {
                gui.pose().translate(0, 0, depth * 2);
                if (entity == null || modelFailed) {
                    gui.drawCenteredString(font, "模型不可用", x + w / 2, y + 8, UiTheme.TEXT_SECOND);
                }
                if (boxes && collisionBoxes.isEmpty()) {
                    gui.drawString(font, "无碰撞框数据", x + 6, y + h - 24, UiTheme.TEXT_SECOND, false);
                }
                String hint = "拖动旋转 · 滚轮缩放 " + Math.round(zoomScale * 100) + "%";
                gui.drawString(font, font.plainSubstrByWidth(hint, w - 12), x + 6, y + h - 13,
                    UiTheme.TEXT_SECOND, false);
                if (hovered != null) drawTooltip(gui, font, hovered, x, y, w, h);
            } finally {
                gui.pose().popPose();
            }
        } finally {
            gui.disableScissor();
        }
    }

    private Entity createVehicle(String id) {
        if (level == null || id == null) return null;
        var location = ResourceLocation.tryParse(id);
        if (location == null) return null;
        try {
            var type = BuiltInRegistries.ENTITY_TYPE.getOptional(location).orElse(null);
            var vehicle = type == null ? null : type.create(level);
            return SbwVehicleSeatResolver.isSupportedVehicle(vehicle) ? vehicle : null;
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.debug("Cannot create lobby vehicle preview for {}", id, failure);
            return null;
        }
    }

    private static Method findGuiRenderHook(Entity vehicle) {
        if (vehicle == null) return null;
        try {
            return Class.forName("com.atsuishio.superbwarfare.tools.RenderDistanceHelper", false,
                vehicle.getClass().getClassLoader()).getMethod("markGuiRenderTimestamp");
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }

    private void renderModel(GuiGraphics gui, Minecraft client, PoseStack pose) {
        if (markGuiRender != null) {
            try {
                markGuiRender.invoke(null);
            } catch (ReflectiveOperationException | LinkageError ignored) {
                markGuiRender = null;
            }
        }
        pose.last().pose().mulLocal(gui.pose().last().pose());
        pose.last().normal().mulLocal(gui.pose().last().normal());
        Lighting.setupForEntityInInventory();
        try {
            var renderer = client.getEntityRenderDispatcher().getRenderer(entity);
            renderer.render(entity, 0, 1, pose, gui.bufferSource(), LightTexture.FULL_BRIGHT);
            gui.flush();
        } catch (RuntimeException | LinkageError failure) {
            modelFailed = true;
            LOGGER.debug("Cannot render lobby vehicle preview for {}", key, failure);
        } finally {
            Lighting.setupFor3DItems();
        }
    }

    private void drawGrid(GuiGraphics gui, Matrix4f projection, float feather) {
        var out = gui.bufferSource().getBuffer(RenderType.guiOverlay());
        var pose = gui.pose().last().pose();
        float span = bounds.diameter * .58f;
        for (int i = -5; i <= 5; i++) {
            float step = span * i / 5;
            int color = i == 0 ? GRID_AXIS : GRID_LINE;
            var a = projection.transformPosition(bounds.cx - span, bounds.floor, bounds.cz + step, new Vector3f());
            var b = projection.transformPosition(bounds.cx + span, bounds.floor, bounds.cz + step, new Vector3f());
            segment(out, pose, a, b, .55f, feather, color);
            a = projection.transformPosition(bounds.cx + step, bounds.floor, bounds.cz - span, a);
            b = projection.transformPosition(bounds.cx + step, bounds.floor, bounds.cz + span, b);
            segment(out, pose, a, b, .55f, feather, color);
        }
        gui.flush();
    }

    private CollisionBox drawBoxes(GuiGraphics gui, Matrix4f projection, float feather, int mx, int my, boolean pick) {
        if (collisionBoxes.isEmpty()) return null;
        var projected = new ArrayList<ProjectedBox>(collisionBoxes.size());
        ProjectedBox hovered = null;
        float depth = Float.NEGATIVE_INFINITY;
        for (var box : collisionBoxes) {
            if (!collisions && "Collision".equals(box.part)) continue;
            var corners = new Vector3f[8];
            for (int i = 0; i < corners.length; i++) {
                corners[i] = projection.transformPosition(box.corners[i], new Vector3f());
            }
            var candidate = new ProjectedBox(box, corners);
            projected.add(candidate);
            if (!pick) continue;
            for (int[] face : FACES) {
                var a = corners[face[0]];
                var b = corners[face[1]];
                var c = corners[face[2]];
                if (winding(a, b, c) >= 0) continue;
                var d = corners[face[3]];
                float z = Math.max(hit(a, b, c, mx, my), hit(a, c, d, mx, my));
                if (z > depth) {
                    hovered = candidate;
                    depth = z;
                }
            }
        }
        if (projected.isEmpty()) return null;

        var out = gui.bufferSource().getBuffer(RenderType.guiOverlay());
        var pose = gui.pose().last().pose();
        for (var box : projected) {
            if (box == hovered) continue;
            int edge = damageColor(box.box.damageRate);
            paintBox(out, pose, box.corners, (edge & 0x00FFFFFF) | 0x14000000, edge, BOX_LINE, feather);
        }
        if (hovered != null) {
            paintBox(out, pose, hovered.corners, HOVER_FACE, UiTheme.WORLD_WARNING, BOX_LINE_HOVER, feather);
        }
        gui.flush();
        return hovered == null ? null : hovered.box;
    }

    /**
     * Maps the OBB damage rate onto a red → blue → green ramp: 0 is the most fragile section, 1 neutral,
     * 2 the best protected. Boxes without the field keep the neutral teal outline.
     */
    private static int damageColor(double rate) {
        if (!Double.isFinite(rate)) return BOX_EDGE;
        double t = Math.max(0, Math.min(2, rate));
        int rgb = t <= 1 ? mix(DAMAGE_RED, DAMAGE_BLUE, t) : mix(DAMAGE_BLUE, DAMAGE_GREEN, t - 1);
        return 0xA5000000 | rgb;
    }

    private static int mix(int from, int to, double t) {
        double u = Math.max(0, Math.min(1, t));
        int r = (int) Math.round(((from >>> 16) & 255) + (((to >>> 16) & 255) - ((from >>> 16) & 255)) * u);
        int g = (int) Math.round(((from >>> 8) & 255) + (((to >>> 8) & 255) - ((from >>> 8) & 255)) * u);
        int b = (int) Math.round((from & 255) + ((to & 255) - (from & 255)) * u);
        return r << 16 | g << 8 | b;
    }

    private static void paintBox(VertexConsumer out, Matrix4f pose, Vector3f[] corners,
                                 int faceColor, int edgeColor, float width, float feather) {
        for (int[] face : FACES) {
            if (winding(corners[face[0]], corners[face[1]], corners[face[2]]) < 0) {
                for (int i : face) vertex(out, pose, corners[i].x, corners[i].y, faceColor);
            }
        }
        for (int i = 0; i < corners.length; i++) {
            for (int edge : EDGES) {
                if ((i & edge) == 0) segment(out, pose, corners[i], corners[i | edge], width, feather, edgeColor);
            }
        }
    }

    private static void drawTooltip(GuiGraphics gui, Font font, CollisionBox box, int x, int y, int w, int h) {
        String title = String.format(Locale.ROOT, "OBB %02d · %s", box.index, partLabel(box.part));
        var lines = new ArrayList<>(List.of(title, "中心  " + coords(box.center), "半尺寸  " + coords(box.halfSize),
            "变换  " + box.transform, "旋转  " + box.rotation));
        if (box.angles.lengthSquared() > 0) lines.add("附加角度  " + coords(box.angles));
        if (Double.isFinite(box.damageRate)) {
            lines.add(String.format(Locale.ROOT, "伤害倍率  %.2f", box.damageRate));
        }
        int lineHeight = font.lineHeight + 2;
        int count = Math.min(lines.size(), Math.max(0, (h - 26) / lineHeight));
        if (count == 0) return;
        int panelWidth = Math.min(w - 10, lines.stream().limit(count).mapToInt(font::width).max().orElse(0) + 12);
        int panelHeight = count * lineHeight + 9;
        int panelX = x + w - panelWidth - 5;
        int panelY = y + h - panelHeight - 18;
        gui.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, 0xF111191A);
        gui.renderOutline(panelX, panelY, panelWidth, panelHeight, 0x9CD8AD52);
        for (int i = 0; i < count; i++) {
            gui.drawString(font, font.plainSubstrByWidth(lines.get(i), panelWidth - 12), panelX + 6,
                panelY + 5 + lineHeight * i, i == 0 ? UiTheme.WORLD_WARNING : UiTheme.WORLD_TEXT, false);
        }
    }

    private static List<CollisionBox> readBoxes(JsonObject data, Entity entity) {
        if (data == null || !data.has("OBB") || !data.get("OBB").isJsonArray()) return List.of();
        var values = data.getAsJsonArray("OBB");
        // SBW does not model DamageRate, so the server attaches the raw values by index.
        var rates = data.has("_damageRates") && data.get("_damageRates").isJsonArray()
            ? data.getAsJsonArray("_damageRates") : null;
        var boxes = new ArrayList<CollisionBox>();
        var transforms = new HashMap<String, Matrix4d>();
        var rotations = new HashMap<String, Quaterniond>();
        for (int i = 0; i < values.size(); i++) {
            if (!values.get(i).isJsonObject()) continue;
            var value = values.get(i).getAsJsonObject();
            var half = vector(value, "Size");
            if (half == null || half.x <= 0 || half.y <= 0 || half.z <= 0) continue;
            var center = Objects.requireNonNullElseGet(vector(value, "Position"), Vector3d::new);
            var angles = Objects.requireNonNullElseGet(vector(value, "CustomRotate"), Vector3d::new);
            String transformKey = field(value, "Transform", "Default");
            String rotationKey = field(value, "Rotation", "Default");
            var origin = new Vector3d(center);
            var rotation = new Quaterniond();
            if (entity != null) {
                var transform = transforms.computeIfAbsent(transformKey,
                    key -> readTransform(entity, "getTransformFromString", key, new Matrix4d()));
                var base = rotations.computeIfAbsent(rotationKey,
                    key -> readTransform(entity, "getRotationFromString", key, new Quaterniond()));
                if (transform.isFinite()) transform.transformPosition(origin).sub(entity.getX(), entity.getY(), entity.getZ());
                if (base.isFinite()) rotation.set(base);
            }
            rotation.rotateY(Math.toRadians(angles.y)).rotateX(Math.toRadians(angles.x)).rotateZ(Math.toRadians(angles.z));
            var corners = new Vector3f[8];
            for (int j = 0; j < corners.length; j++) {
                var p = new Vector3d((j & 4) == 0 ? -half.x : half.x,
                    (j & 2) == 0 ? -half.y : half.y, (j & 1) == 0 ? -half.z : half.z);
                rotation.transform(p).add(origin);
                corners[j] = new Vector3f((float) p.x, (float) p.y, (float) p.z);
                if (!corners[j].isFinite()) {
                    corners = null;
                    break;
                }
            }
            if (corners == null) continue;
            double damageRate = number(value, "DamageRate");
            if (!Double.isFinite(damageRate) && rates != null && rates.size() > i && rates.get(i).isJsonPrimitive()) {
                damageRate = rates.get(i).getAsDouble();
            }
            boxes.add(new CollisionBox(i, field(value, "Part", "Body"), transformKey, rotationKey,
                center, half, angles, corners, damageRate));
        }
        return boxes;
    }

    private static double number(JsonObject value, String key) {
        if (!value.has(key) || !value.get(key).isJsonPrimitive()) return Double.NaN;
        try {
            return value.get(key).getAsDouble();
        } catch (NumberFormatException | UnsupportedOperationException ignored) {
            return Double.NaN;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T readTransform(Entity entity, String method, String key, T fallback) {
        try {
            Object value = entity.getClass().getMethod(method, String.class).invoke(entity, key);
            if (fallback.getClass().isInstance(value)) return (T) value;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            // Keep the local geometry available on older SBW builds.
        }
        return fallback;
    }

    private static Vector3d vector(JsonObject value, String key) {
        if (!value.has(key) || !value.get(key).isJsonArray()) return null;
        var list = value.getAsJsonArray(key);
        if (list.size() != 3) return null;
        try {
            var vector = new Vector3d(list.get(0).getAsDouble(), list.get(1).getAsDouble(), list.get(2).getAsDouble());
            return vector.isFinite() ? vector : null;
        } catch (IllegalStateException | NumberFormatException | UnsupportedOperationException ignored) {
            return null;
        }
    }

    private static String partLabel(String part) {
        return switch (part) {
            case "Body" -> "车体";
            case "Turret" -> "炮塔";
            case "WheelLeft" -> "左侧行走部";
            case "WheelRight" -> "右侧行走部";
            case "MainEngine" -> "主发动机";
            case "SubEngine" -> "辅助发动机";
            case "Interactive" -> "交互区";
            case "Collision" -> "碰撞区";
            case "Empty" -> "空部件";
            default -> part;
        };
    }

    private static String coords(Vector3d point) {
        return String.format(Locale.ROOT, "%.4f / %.4f / %.4f", point.x, point.y, point.z);
    }

    private static String field(JsonObject data, String key, String fallback) {
        return data.has(key) && data.get(key).isJsonPrimitive() ? data.get(key).getAsString() : fallback;
    }

    private static float winding(Vector3f a, Vector3f b, Vector3f c) {
        return (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x);
    }

    private static float hit(Vector3f a, Vector3f b, Vector3f c, int x, int y) {
        float denominator = winding(a, b, c);
        if (Math.abs(denominator) < .001f) return Float.NEGATIVE_INFINITY;
        float u = ((b.y - c.y) * (x - c.x) + (c.x - b.x) * (y - c.y)) / denominator;
        float v = ((c.y - a.y) * (x - c.x) + (a.x - c.x) * (y - c.y)) / denominator;
        return u >= 0 && v >= 0 && u + v <= 1 ? a.z * u + b.z * v + c.z * (1 - u - v) : Float.NEGATIVE_INFINITY;
    }

    private static void segment(VertexConsumer out, Matrix4f pose, Vector3f a, Vector3f b,
                                float width, float feather, int color) {
        float dx = b.x - a.x;
        float dy = b.y - a.y;
        float length = (float) Math.hypot(dx, dy);
        if (!(length > .01f)) return;
        float nx = -dy / length;
        float ny = dx / length;
        float inner = Math.max(0, (width - feather) / 2);
        float outer = (width + feather) / 2;
        int transparent = color & 0xFFFFFF;
        strip(out, pose, a, b, nx, ny, outer, inner, transparent, color);
        if (inner > 0) strip(out, pose, a, b, nx, ny, inner, -inner, color, color);
        strip(out, pose, a, b, nx, ny, -inner, -outer, color, transparent);
    }

    private static void strip(VertexConsumer out, Matrix4f pose, Vector3f a, Vector3f b, float nx, float ny,
                              float top, float bottom, int topColor, int bottomColor) {
        vertex(out, pose, a.x + nx * top, a.y + ny * top, topColor);
        vertex(out, pose, b.x + nx * top, b.y + ny * top, topColor);
        vertex(out, pose, b.x + nx * bottom, b.y + ny * bottom, bottomColor);
        vertex(out, pose, a.x + nx * bottom, a.y + ny * bottom, bottomColor);
    }

    private static void vertex(VertexConsumer out, Matrix4f pose, float x, float y, int color) {
        out.vertex(pose, x, y, 0).color((color >>> 16) & 255, (color >>> 8) & 255,
            color & 255, color >>> 24).endVertex();
    }

    private record CollisionBox(int index, String part, String transform, String rotation,
                                Vector3d center, Vector3d halfSize, Vector3d angles, Vector3f[] corners,
                                double damageRate) {}

    private record ProjectedBox(CollisionBox box, Vector3f[] corners) {}

    private record Bounds(float cx, float cy, float cz, float floor, float diameter) {
        static Bounds of(List<CollisionBox> boxes, Entity entity) {
            if (boxes.isEmpty()) return fallback(entity);
            var min = new Vector3f(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY);
            var max = new Vector3f(Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY);
            for (var box : boxes) {
                for (var point : box.corners) {
                    min.min(point);
                    max.max(point);
                }
            }
            var center = new Vector3f(min).lerp(max, .5f);
            float diameter = Math.max(1, max.distance(min) * 1.1f);
            return new Bounds(center.x, center.y, center.z, min.y - .06f, diameter);
        }

        static Bounds fallback(Entity entity) {
            float height = entity == null ? 2 : entity.getBbHeight();
            float width = entity == null ? 4 : entity.getBbWidth();
            return new Bounds(0, height * .5f, 0, 0, Math.max(2.5f, (float) Math.hypot(width * 1.6f, height)));
        }
    }
}
