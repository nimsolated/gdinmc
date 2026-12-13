package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

class ProjectGodotFileTest {

    private static final String BRIDGE = ProjectGodotFile.BRIDGE_PLUGIN;

    @Test
    void theBridgeJoinsAListOfOtherPlugins() {
        String text = "[application]\n\nconfig/name=\"Game\"\n\n[editor_plugins]\n\nenabled=PackedStringArray(\"res://addons/gdUnit4/plugin.cfg\")\n";
        assertEquals("[application]\n\nconfig/name=\"Game\"\n\n[editor_plugins]\n\n"
                + "enabled=PackedStringArray(\"res://addons/gdUnit4/plugin.cfg\", \"" + BRIDGE + "\")\n",
                ProjectGodotFile.withPluginEnabled(text, BRIDGE));
    }

    @Test
    void anEmptyListGetsTheBridgeAlone() {
        assertEquals("[editor_plugins]\n\nenabled=PackedStringArray(\"" + BRIDGE + "\")\n",
                ProjectGodotFile.withPluginEnabled("[editor_plugins]\n\nenabled=PackedStringArray()\n", BRIDGE));
    }

    @Test
    void aListWithTheBridgeIsLeftAsItIs() {
        String text = "[editor_plugins]\r\n\r\nenabled=PackedStringArray(\"" + BRIDGE + "\")\r\n";
        assertSame(text, ProjectGodotFile.withPluginEnabled(text, BRIDGE));
    }

    @Test
    void aSectionWithoutAListGetsOneAndTheNextSectionStays() {
        assertEquals("[editor_plugins]\nenabled=PackedStringArray(\"" + BRIDGE + "\")\n\n[rendering]\n\nx=1\n",
                ProjectGodotFile.withPluginEnabled("[editor_plugins]\n\n[rendering]\n\nx=1\n", BRIDGE));
    }

    @Test
    void aFileWithoutTheSectionGetsItAtTheEndInItsOwnLineEndings() {
        assertEquals("config_version=5\r\n\r\n[editor_plugins]\r\n\r\nenabled=PackedStringArray(\"" + BRIDGE + "\")\r\n",
                ProjectGodotFile.withPluginEnabled("config_version=5\r\n", BRIDGE));
    }

    @Test
    void anotherSectionsEnabledKeyIsNotTheList() {
        assertEquals("[other]\nenabled=true\n\n[editor_plugins]\n\nenabled=PackedStringArray(\"" + BRIDGE + "\")\n",
                ProjectGodotFile.withPluginEnabled("[other]\nenabled=true\n", BRIDGE));
    }

    @Test
    void theNameComesFromTheApplicationSection() {
        assertEquals("Nimmy \"at\" Home", ProjectGodotFile.name("[x]\nconfig/name=\"No\"\n[application]\nconfig/name=\"Nimmy \\\"at\\\" Home\"\n"));
        assertNull(ProjectGodotFile.name("config_version=5\n"));
    }
}
