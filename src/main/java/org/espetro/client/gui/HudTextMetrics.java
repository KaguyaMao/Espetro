package org.espetro.client.gui;

import net.minecraft.client.gui.Font;

/** Font widths become stale when a resource pack replaces glyphs in the same Font instance. */
public final class HudTextMetrics {
    private static int revision;

    private HudTextMetrics() {}

    public static void onResourceReload() {
        revision++;
    }

    static int revision() {
        return revision;
    }

    static final class GroupedNumber {
        private int value;
        private int measuredRevision;
        private String text;
        private int width;

        void update(int next, Font font) {
            if (text != null && next == value && measuredRevision == revision) return;
            value = next;
            measuredRevision = revision;
            text = String.format(java.util.Locale.ROOT, "%,d", value);
            width = font.width(text);
        }

        String text() { return text; }
        int width() { return width; }
    }
}
