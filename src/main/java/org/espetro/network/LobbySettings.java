package org.espetro.network;

import com.google.gson.JsonParser;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;

final class LobbySettings {
    private LobbySettings() {}

    static String welcome() {
        var file = FMLPaths.CONFIGDIR.get().resolve("espetro-lobby.json");
        if (Files.isRegularFile(file)) {
            try (var reader = Files.newBufferedReader(file)) {
                String welcome = JsonParser.parseReader(reader).getAsJsonObject().get("welcome").getAsString();
                if (!welcome.isBlank()) return welcome.substring(0, Math.min(welcome.length(), 128));
            } catch (IOException | RuntimeException ignored) {
                // Invalid external configuration falls back to the default title.
            }
        }
        return "STM服务器欢迎您";
    }
}
