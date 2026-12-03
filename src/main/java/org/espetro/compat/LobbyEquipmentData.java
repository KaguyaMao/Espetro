package org.espetro.compat;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads the optional mods' resolved asset objects on the server. */
public final class LobbyEquipmentData {
    private static final Gson JSON = new Gson();
    private static final String TACZ = "com.tacz.guns.resource.CommonAssetsManager";
    private static final String SBW = "com.atsuishio.superbwarfare.data.";
    private static final Set<String> RESOURCE_KEYS = Set.of("id", "icon", "vehicleicon", "containericon",
        "soundinfo", "enginesound", "script", "crosshair", "projectile", "attachmenttags", "thirdpersonanimation",
        "animation", "animations", "model", "models", "texture", "textures", "hudtype", "terraincompat");

    private LobbyEquipmentData() {}

    public record Gun(String id, String name, String type) {}

    public static List<Gun> guns(String search, int offset) {
        if (!ModList.get().isLoaded("tacz")) return List.of();
        try {
            Object manager = commonAssets();
            if (manager == null) return List.of();
            var entries = (Set<?>) manager.getClass().getMethod("getAllGuns").invoke(manager);
            var result = new java.util.ArrayList<Gun>();
            String find = search.toLowerCase(java.util.Locale.ROOT);
            for (var raw : entries) {
                var entry = (Map.Entry<?, ?>) raw;
                var index = entry.getValue();
                String label = gunIndexName(index);
                String id = entry.getKey().toString();
                if (label == null || label.isBlank()) label = readable(id);
                if (!id.toLowerCase(java.util.Locale.ROOT).contains(find)
                    && !label.toLowerCase(java.util.Locale.ROOT).contains(find)) continue;
                result.add(new Gun(id, label, String.valueOf(index.getClass().getMethod("getType").invoke(index))));
            }
            return result.stream().sorted(java.util.Comparator.comparing(Gun::id))
                .skip(Math.max(0, offset)).limit(48).toList();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return List.of();
        }
    }

    /** The resolved gun pack supplies either a translation key or a literal name. */
    public static String gunName(String key) {
        ResourceLocation id = ResourceLocation.tryParse(key);
        if (id == null || !ModList.get().isLoaded("tacz")) return null;
        try {
            Object manager = commonAssets();
            if (manager == null) return null;
            Object index = manager.getClass().getMethod("getGunIndex", ResourceLocation.class).invoke(manager, id);
            return index == null ? null : gunIndexName(index);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static String gunIndexName(Object index) throws ReflectiveOperationException {
        Object pojo = index.getClass().getMethod("getPojo").invoke(index);
        return (String) pojo.getClass().getMethod("getName").invoke(pojo);
    }

    public static JsonObject gun(String key) {
        if (!ModList.get().isLoaded("tacz")) return null;
        ResourceLocation id = ResourceLocation.tryParse(key);
        if (id == null) return null;
        try {
            Object manager = commonAssets();
            if (manager == null) return null;
            Object index = manager.getClass().getMethod("getGunIndex", ResourceLocation.class).invoke(manager, id);
            if (index == null) return null;
            Object body = index.getClass().getMethod("getGunData").invoke(index);
            return sanitize(JSON.toJsonTree(body)).getAsJsonObject();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    public static JsonObject vehicle(String id) {
        if (!ModList.get().isLoaded("superbwarfare") || ResourceLocation.tryParse(id) == null) return null;
        try {
            var bridge = Class.forName(SBW + "vehicle.VehicleData");
            Object data = bridge.getMethod("getDefault", String.class).invoke(null, id);
            if (data.getClass().getField("isDefaultData").getBoolean(data)) return null;
            var companion = data.getClass().getField("Companion").get(null);
            var serializer = companion.getClass().getMethod("serializer").invoke(companion);
            var loader = Class.forName(SBW + "DataLoader");
            var codec = loader.getMethod("getJSON").invoke(loader.getField("INSTANCE").get(null));
            var strategy = Class.forName("kotlinx.serialization.SerializationStrategy");
            String text = (String) codec.getClass().getMethod("encodeToString", strategy, Object.class)
                .invoke(codec, serializer, data);
            var view = vehicleView(JsonParser.parseString(text).getAsJsonObject());
            attachDamageRates(view, id);
            return view;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    /**
     * SBW drops {@code DamageRate} while deserialising the OBB list, so the lobby reads the raw data
     * file as well and re-attaches the values by index (it is what the authoring files document).
     */
    private static void attachDamageRates(JsonObject view, String id) {
        var boxes = view.getAsJsonArray("OBB");
        if (boxes == null || boxes.isEmpty()) return;
        var source = rawVehicle(id);
        if (source == null || !source.has("OBB") || !source.get("OBB").isJsonArray()) return;
        var raw = source.getAsJsonArray("OBB");
        var rates = new com.google.gson.JsonArray();
        for (int i = 0; i < boxes.size(); i++) {
            JsonObject entry = i < raw.size() && raw.get(i).isJsonObject() ? raw.get(i).getAsJsonObject() : null;
            if (entry != null && entry.has("DamageRate") && entry.get("DamageRate").isJsonPrimitive()) {
                rates.add(entry.get("DamageRate").getAsDouble());
            } else {
                rates.add(com.google.gson.JsonNull.INSTANCE);
            }
        }
        view.add("_damageRates", rates);
    }

    private static JsonObject rawVehicle(String id) {
        var location = ResourceLocation.tryParse(id);
        if (location == null) return null;
        var server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) return null;
        String path = location.getPath();
        for (String folder : new String[] {"sbw/vehicles/", "sbw/vehicles/multicrew/", "sbw/vehicles/single_crew/",
            "sbw/vehicles/unchanged/", "sbw/vehicles/helicopter/"}) {
            var resource = server.getResourceManager().getResource(
                ResourceLocation.fromNamespaceAndPath(location.getNamespace(), folder + path + ".json"));
            if (resource.isEmpty()) continue;
            try (var in = resource.get().open()) {
                var text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                return JsonParser.parseString(text).getAsJsonObject();
            } catch (Exception | LinkageError ignored) {
                return null;
            }
        }
        return null;
    }

    public static JsonObject vehicleView(JsonObject raw) {
        var view = sanitize(raw).getAsJsonObject();
        if (raw.has("VehicleIcon") && raw.get("VehicleIcon").isJsonPrimitive()) {            view.addProperty("_previewIcon", raw.get("VehicleIcon").getAsString());
        }
        if (raw.has("Weapons") && raw.get("Weapons").isJsonObject()) {
            view.add("_weaponNames", weaponNames(raw.getAsJsonObject("Weapons")));
        }
        return view;
    }

    /**
     * Keeps the translation keys that {@link #sanitize} would flatten: weapon and ammunition names are
     * translation keys in the vehicle data, so the lobby needs them verbatim to localise the labels.
     */
    private static JsonObject weaponNames(JsonObject weapons) {
        var names = new JsonObject();
        for (var entry : weapons.entrySet()) {
            if (!entry.getValue().isJsonObject()) continue;
            var definition = entry.getValue().getAsJsonObject();
            var block = new JsonObject();
            if (definition.has("Name") && definition.get("Name").isJsonPrimitive()) {
                block.addProperty("name", definition.get("Name").getAsString());
            }
            if (definition.has("AmmoType") && definition.get("AmmoType").isJsonArray()) {
                var list = new com.google.gson.JsonArray();
                for (var ammo : definition.getAsJsonArray("AmmoType")) {
                    String name = null;
                    if (ammo.isJsonObject() && ammo.getAsJsonObject().has("Override")
                        && ammo.getAsJsonObject().get("Override").isJsonObject()) {
                        var override = ammo.getAsJsonObject().getAsJsonObject("Override");
                        if (override.has("Name") && override.get("Name").isJsonPrimitive()) {
                            name = override.get("Name").getAsString();
                        }
                    }
                    list.add(name == null ? com.google.gson.JsonNull.INSTANCE
                        : new com.google.gson.JsonPrimitive(name));
                }
                block.add("ammo", list);
            }
            names.add(entry.getKey(), block);
        }
        return names;
    }

    private static Object commonAssets() throws ReflectiveOperationException {
        return Class.forName(TACZ).getMethod("getInstance").invoke(null);
    }

    private static JsonElement sanitize(JsonElement value) {
        if (value.isJsonObject()) {
            var object = new JsonObject();
            value.getAsJsonObject().entrySet().forEach(entry -> {
                if (!RESOURCE_KEYS.contains(entry.getKey().toLowerCase(java.util.Locale.ROOT))) {
                    object.add(entry.getKey(), sanitize(entry.getValue()));
                }
            });
            return object;
        }
        if (value.isJsonArray()) {
            var array = new com.google.gson.JsonArray();
            value.getAsJsonArray().forEach(entry -> array.add(sanitize(entry)));
            return array;
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return new com.google.gson.JsonPrimitive(readable(value.getAsString()));
        }
        return value;
    }

    private static String readable(String value) {
        return value.replaceAll("[a-z0-9_.-]+:([a-z0-9_./-]+)", "$1").replace('_', ' ');
    }
}
