package org.espetro.mapconfig;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Catalogs configured routes without running the active round's seeded selection. */
public final class LobbyMapCatalog {
    public record Bounds(double minX, double minZ, double maxX, double maxZ) {}
    public record Point(String name, int stage, double x, double z) {}
    public record Route(String name, String mode, String preset, List<Point> points) {}

    /** 大厅地图缩略图 Base64 缓存（16MB 上限），避免每次大厅查询重复执行 ImageIO 缩放编解码。 */
    private static final org.esradial.es.util.WeightedLruCache<String, String> PREVIEW_CACHE =
        new org.esradial.es.util.WeightedLruCache<>(16L * 1024L * 1024L);

    private LobbyMapCatalog() {}

    public static void clearPreviewCache() {
        PREVIEW_CACHE.clear();
    }

    public static String preview(ActiveMapConfig map) {
        if (map == null || map.esPoints == null || !map.esPoints.hasBackground()) return "";
        String cacheKey = map.mapFolder + "|" + map.esPoints.backgroundSha256;
        String cached = PREVIEW_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        String encoded = renderPreviewBase64(map);
        if (!encoded.isEmpty()) {
            PREVIEW_CACHE.put(cacheKey, encoded, encoded.length() * 2L);
        }
        return encoded;
    }

    private static String renderPreviewBase64(ActiveMapConfig map) {
        try (var input = javax.imageio.ImageIO.createImageInputStream(
            new java.io.ByteArrayInputStream(map.esPoints.backgroundBytes()))) {
            if (input == null) return "";
            var readers = javax.imageio.ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return "";
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int sample = Math.max(1, (Math.max(reader.getWidth(0), reader.getHeight(0)) + 319) / 320);
                var params = reader.getDefaultReadParam();
                params.setSourceSubsampling(sample, sample, 0, 0);
                var source = reader.read(0, params);
                var image = new java.awt.image.BufferedImage(source.getWidth(), source.getHeight(),
                    java.awt.image.BufferedImage.TYPE_INT_RGB);
                var graphics = image.createGraphics();
                try {
                    graphics.drawImage(source, 0, 0, null);
                } finally {
                    graphics.dispose();
                }
                var bytes = new java.io.ByteArrayOutputStream();
                if (!javax.imageio.ImageIO.write(image, "png", bytes)) return "";
                return java.util.Base64.getEncoder().encodeToString(bytes.toByteArray());
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    public static Bounds bounds(ActiveMapConfig map) {
        if (map.esPoints == null) return null;
        try {
            var json = JsonParser.parseString(map.esPoints.tacticalMapJson).getAsJsonObject();
            var box = new Bounds(json.get("topLeftX").getAsDouble(), json.get("topLeftZ").getAsDouble(),
                json.get("bottomRightX").getAsDouble(), json.get("bottomRightZ").getAsDouble());
            return box.maxX > box.minX && box.maxZ > box.minZ ? box : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static List<Route> routes(ActiveMapConfig map) {
        if (map.esPoints == null) return List.of();
        var routes = new ArrayList<Route>();
        var dir = map.templateWorldDir.resolve("Points");
        if (Files.isDirectory(dir)) {
            try (var files = Files.list(dir)) {
                for (var file : files.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .filter(p -> Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)).sorted().toList()) {
                    try {
                        var root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                        String name = file.getFileName().toString();
                        name = name.substring(0, name.length() - 5);
                        if (root.has("modes") && root.get("modes").isJsonArray()) {
                            for (var entry : root.getAsJsonArray("modes")) add(routes, name, entry.getAsString(), root);
                        } else {
                            add(routes, name, root.has("raas") ? "RAAS" : "AAS", root);
                        }
                    } catch (IOException | RuntimeException ignored) {
                        // Skip malformed presets without invalidating the other routes.
                    }
                }
            } catch (IOException ignored) {
                // Legacy capture points remain available.
            }
        }
        String mode = map.esPoints.objectiveMode.isBlank() ? "AAS" : map.esPoints.objectiveMode;
        if (routes.stream().noneMatch(route -> route.mode().equalsIgnoreCase(mode))) {
            try {
                add(routes, "默认路线", mode, JsonParser.parseString(map.esPoints.capturePointsJson).getAsJsonObject());
            } catch (RuntimeException ignored) {
                // No readable legacy route.
            }
        }
        return List.copyOf(routes);
    }

    private static void add(List<Route> routes, String name, String mode, JsonObject root) {
        if ("RAAS".equalsIgnoreCase(mode) && root.has("raas")) {
            var raas = root.getAsJsonObject("raas");
            var pool = new java.util.HashMap<String, JsonObject>();
            for (var raw : raas.getAsJsonArray("points")) {
                var point = raw.getAsJsonObject();
                pool.put(point.get("id").getAsString(), point);
            }
            var lanes = new ArrayList<Route>();
            for (var raw : raas.getAsJsonArray("lanes")) {
                var lane = raw.getAsJsonObject();
                var points = new ArrayList<Point>();
                int stage = 0;
                for (var entries : lane.getAsJsonArray("stages")) {
                    stage++;
                    for (var id : entries.getAsJsonArray()) {
                        var point = pool.get(id.getAsString());
                        if (point == null) throw new IllegalArgumentException("Unknown RAAS point");
                        points.add(point(point, stage, id.getAsString()));
                    }
                }
                if (!points.isEmpty()) lanes.add(new Route(name + " · " + lane.get("id").getAsString(),
                    "RAAS", name, List.copyOf(points)));
            }
            routes.addAll(lanes);
            return;
        }
        var points = new ArrayList<Point>();
        if (root.has("plannedPoints") && root.get("plannedPoints").isJsonArray()) {
            for (var entry : root.getAsJsonArray("plannedPoints")) {
                var point = entry.getAsJsonObject();
                points.add(point(point, point.get("batch").getAsInt(), ""));
            }
            points.sort(Comparator.comparingInt(Point::stage));
        }
        if ("AAS".equalsIgnoreCase(mode) && !points.isEmpty()) routes.add(new Route(name, "AAS", name, List.copyOf(points)));
    }

    private static Point point(JsonObject point, int stage, String fallback) {
        var a = point.getAsJsonObject("pos1");
        var b = point.getAsJsonObject("pos2");
        return new Point(point.has("name") ? point.get("name").getAsString() : fallback, stage,
            (a.get("x").getAsDouble() + b.get("x").getAsDouble()) * .5,
            (a.get("z").getAsDouble() + b.get("z").getAsDouble()) * .5);
    }
}
