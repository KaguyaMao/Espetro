package org.espetro.network;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.status.ServerStatus;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Bridges SLP JSON serialization/deserialization so Espetro servers attach live match status
 * and Espetro clients recover it without breaking vanilla clients or third-party servers.
 */
public final class EspetroServerStatusRegistry {

    private static final int MAX_STATUS_JSON_LENGTH = 262_144;
    private static final Map<ServerStatus, EspetroServerStatus> BY_STATUS =
        Collections.synchronizedMap(new WeakHashMap<>());

    private EspetroServerStatusRegistry() {
    }

    public static void attach(@Nullable ServerStatus status, @Nullable EspetroServerStatus info) {
        if (status != null && info != null) {
            BY_STATUS.put(status, info);
        }
    }

    @Nullable
    public static EspetroServerStatus get(@Nullable ServerStatus status) {
        return status == null ? null : BY_STATUS.get(status);
    }

    /** Server side: encodes vanilla {@link ServerStatus} JSON and injects {@code "espetro"}. */
    @Nullable
    public static String encodeAugmentedJson(ServerStatus status, @Nullable String cachedStatus) {
        try {
            JsonElement rootElement;
            if (cachedStatus != null && !cachedStatus.isBlank()) {
                rootElement = JsonParser.parseString(cachedStatus);
            } else {
                rootElement = ServerStatus.CODEC.encodeStart(JsonOps.INSTANCE, status)
                    .result().orElse(null);
            }
            if (rootElement == null || !rootElement.isJsonObject()) {
                return null;
            }
            JsonObject root = rootElement.getAsJsonObject();
            root.add(EspetroServerStatus.JSON_KEY, EspetroServerStatus.captureServerLive().toJson());
            return root.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Client side: parses SLP JSON via vanilla codec and extracts optional {@code "espetro"} payload. */
    @SuppressWarnings("unchecked")
    public static <T> T readAndCapture(FriendlyByteBuf buf, Codec<T> codec) {
        String raw = buf.readUtf(MAX_STATUS_JSON_LENGTH);
        JsonElement element;
        try {
            element = JsonParser.parseString(raw);
        } catch (Exception e) {
            throw new DecoderException("Invalid status JSON", e);
        }
        T decoded = codec.parse(JsonOps.INSTANCE, element)
            .getOrThrow(false, msg -> {
                throw new DecoderException("Failed to decode status: " + msg);
            });
        if (decoded instanceof ServerStatus serverStatus && element.isJsonObject()) {
            JsonObject root = element.getAsJsonObject();
            if (root.has(EspetroServerStatus.JSON_KEY)) {
                EspetroServerStatus parsed = EspetroServerStatus.fromJson(
                    root.get(EspetroServerStatus.JSON_KEY), System.currentTimeMillis());
                if (parsed != null) {
                    attach(serverStatus, parsed);
                }
            }
        }
        return decoded;
    }
}
