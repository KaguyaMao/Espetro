package org.espetro.client.gui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java persistence for onboarding tip seen-history per scope (server + player UUID).
 */
public final class InGameTipSeenStore {

    public static final String FILE_NAME = "espetro-tips-seen.json";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type MAP_TYPE = new TypeToken<Map<String, Set<String>>>() {}.getType();

    private final Path file;
    private final Map<String, Set<String>> seenByScope = new LinkedHashMap<>();

    public InGameTipSeenStore(Path file) {
        this.file = file;
    }

    public synchronized void load() {
        seenByScope.clear();
        if (file == null || Files.notExists(file)) {
            return;
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, Set<String>> parsed = GSON.fromJson(raw, MAP_TYPE);
            if (parsed != null) {
                for (Map.Entry<String, Set<String>> entry : parsed.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        seenByScope.put(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
                    }
                }
            }
        } catch (Exception ignored) {
            // Corrupted seen file falls back cleanly to empty state.
        }
    }

    public synchronized boolean hasSeen(String scope, String tipId) {
        if (scope == null || tipId == null) return false;
        Set<String> set = seenByScope.get(scope);
        return set != null && set.contains(tipId);
    }

    public synchronized boolean markSeen(String scope, String tipId) {
        if (scope == null || tipId == null || tipId.isBlank()) return false;
        boolean added = seenByScope.computeIfAbsent(scope, k -> new LinkedHashSet<>()).add(tipId);
        if (added) {
            saveQuietly();
        }
        return added;
    }

    public synchronized void resetScope(String scope) {
        if (scope == null) return;
        if (seenByScope.remove(scope) != null) {
            saveQuietly();
        }
    }

    public synchronized void clearAll() {
        seenByScope.clear();
        saveQuietly();
    }

    public synchronized void save() throws IOException {
        if (file == null) return;
        Path target = file.toAbsolutePath().normalize();
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = Files.createTempFile(parent, "espetro-tips-seen-", ".tmp");
        try {
            Files.writeString(temp, GSON.toJson(seenByScope), StandardCharsets.UTF_8);
            try {
                Files.move(temp, target,
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void saveQuietly() {
        try {
            save();
        } catch (IOException | SecurityException ignored) {
        }
    }
}
