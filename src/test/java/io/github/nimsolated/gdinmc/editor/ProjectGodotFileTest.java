package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

class ProjectGodotFileTest {

    private static final String BRIDGE = ProjectGodotFile.BRIDGE_PLUGIN;

    @Test
    void theRenderingMethodIsReadFromItsSectionAndIsForwardPlusWhenUnset() {
        assertEquals("gl_compatibility", ProjectGodotFile.renderingMethod(
                "[rendering]\r\n\r\nrenderer/rendering_method=\"gl_compatibility\"\r\nrenderer/rendering_method.mobile=\"mobile\"\r\n"));
        assertEquals("forward_plus", ProjectGodotFile.renderingMethod("[application]\n\nrenderer/rendering_method=\"mobile\"\n"));
    }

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
    void theBridgesAutoloadAndItsEmptySectionGo() {
        String before = "[application]\r\n\r\nconfig/name=\"Game\"\r\n\r\n";
        String after = "[editor_plugins]\r\n\r\nenabled=PackedStringArray(\"" + BRIDGE + "\")\r\n";
        String autoload = "[autoload]\r\n\r\nGDinMCGame=\"*res://addons/gdinmc_bridge/game/gdinmc_game.gd\"\r\n\r\n";
        assertEquals(before + after, ProjectGodotFile.withoutBridgeAutoload(before + autoload + after));
    }

    @Test
    void aLastAutoloadSectionGoesAndTheFileStillEndsInANewline() {
        assertEquals("config_version=5\n", ProjectGodotFile.withoutBridgeAutoload(
                "config_version=5\n\n[autoload]\n\nGDinMCGame=\"*res://addons/gdinmc_bridge/game/gdinmc_game.gd\"\n"));
        assertEquals("config_version=5\n", ProjectGodotFile.withoutBridgeAutoload(
                "config_version=5\n[autoload]\nGDinMCGame=\"*res://addons/gdinmc_bridge/game/gdinmc_game.gd\"\n"));
    }

    @Test
    void otherAutoloadsStay() {
        assertEquals("[autoload]\n\nScore=\"*res://score.gd\"\n\n[x]\n", ProjectGodotFile.withoutBridgeAutoload(
                "[autoload]\n\nScore=\"*res://score.gd\"\nGDinMCGame=\"*res://addons/gdinmc_bridge/game/gdinmc_game.gd\"\n\n[x]\n"));
    }

    @Test
    void aFileWithoutTheBridgesAutoloadIsLeftAsItIs() {
        String text = "[autoload]\n\nScore=\"*res://score.gd\"\n";
        assertSame(text, ProjectGodotFile.withoutBridgeAutoload(text));
        String none = "config_version=5\n";
        assertSame(none, ProjectGodotFile.withoutBridgeAutoload(none));
    }

    @Test
    void theNameComesFromTheApplicationSection() {
        assertEquals("Nimmy \"at\" Home", ProjectGodotFile.name("[x]\nconfig/name=\"No\"\n[application]\nconfig/name=\"Nimmy \\\"at\\\" Home\"\n"));
        assertNull(ProjectGodotFile.name("config_version=5\n"));
    }
}
