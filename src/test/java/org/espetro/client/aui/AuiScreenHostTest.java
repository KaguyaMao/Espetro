package org.espetro.client.aui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuiScreenHostTest {

    @Test
    void widgetTreeWorksWithoutExternalUiRuntime() {
        GuiElement root = new GuiElement(8, 8, 104, 22);
        GuiElement child = new GuiElement(4, 4, 20, 12);
        root.addChild(child);

        assertEquals(8, root.getX());
        assertEquals(22, root.getHeight());
        assertTrue(root.isVisible());

        root.updateFocusState(0, 0, 16, 16);
        assertTrue(root.hasFocus());
        assertTrue(child.hasFocus());

        root.setVisible(false);
        assertFalse(root.isVisible());
    }
}
