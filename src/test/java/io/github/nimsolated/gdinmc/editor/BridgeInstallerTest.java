package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BridgeInstallerTest {

    private static final String PROJECT_FILE = "config_version=5\n\n[application]\n\nconfig/name=\"Game\"\n";

    @TempDir
    Path folder;

    @Test
    void installsTheBridgeAndEnablesIt() throws IOException {
        Path source = bridge("plugin.cfg", "[plugin]\n", "bridge.gd", "extends EditorPlugin\n");
        Path project = project();
        assertFalse(BridgeInstaller.isInstalled(project));

        BridgeInstaller.install(source, project);

        assertTrue(BridgeInstaller.isInstalled(project));
        assertEquals("extends EditorPlugin\n", Files.readString(project.resolve("addons/gdinmc_bridge/bridge.gd")));
        assertEquals(PROJECT_FILE + "\n[editor_plugins]\n\nenabled=PackedStringArray(\"" + ProjectGodotFile.BRIDGE_PLUGIN + "\")\n",
                Files.readString(project.resolve("project.godot")));
        assertFalse(Files.exists(project.resolve("project.godot.gdinmc")));
    }

    @Test
    void aLaterInstallReplacesOnlyWhatChangedAndRemovesWhatTheModDropped() throws IOException {
        Path project = project();
        BridgeInstaller.install(bridge("plugin.cfg", "[plugin]\n", "old.gd", "old\n"), project);
        Path pluginCfg = project.resolve("addons/gdinmc_bridge/plugin.cfg");
        FileTime untouched = FileTime.fromMillis(1_000_000);
        Files.setLastModifiedTime(pluginCfg, untouched);
        Files.setLastModifiedTime(project.resolve("project.godot"), untouched);

        Path newer = Files.createDirectories(folder.resolve("newer"));
        Files.writeString(newer.resolve("plugin.cfg"), "[plugin]\n");
        Files.createDirectories(newer.resolve("sub"));
        Files.writeString(newer.resolve("sub/new.gd"), "new\n");
        BridgeInstaller.install(newer, project);

        assertEquals(untouched, Files.getLastModifiedTime(pluginCfg), "an unchanged file is not written");
        assertEquals(untouched, Files.getLastModifiedTime(project.resolve("project.godot")), "an enabled Bridge leaves project.godot alone");
        assertEquals("new\n", Files.readString(project.resolve("addons/gdinmc_bridge/sub/new.gd")));
        assertFalse(Files.exists(project.resolve("addons/gdinmc_bridge/old.gd")));
    }

    @Test
    void aLibraryThatCannotBeReplacedIsKeptAndTheInstallGoesOn() throws IOException {
        Path project = project();
        // A folder in the library's place refuses the move, as Windows refuses to replace a DLL a running game has loaded.
        Path held = Files.createDirectories(project.resolve("addons/gdinmc_bridge/native/gdinmc_share.dll"));
        Files.writeString(held.resolve("inside"), "held\n");

        BridgeInstaller.install(bridge("plugin.cfg", "[plugin]\n", "native/gdinmc_share.dll", "new library\n", "bridge.gd", "bridge\n"),
                project);

        assertTrue(Files.isDirectory(held));
        assertFalse(Files.exists(project.resolve("addons/gdinmc_bridge/native/gdinmc_share.dll.gdinmc")));
        assertEquals("bridge\n", Files.readString(project.resolve("addons/gdinmc_bridge/bridge.gd")));
        assertTrue(Files.readString(project.resolve("project.godot")).contains(ProjectGodotFile.BRIDGE_PLUGIN));
    }

    @Test
    void aLibraryIsReplacedWhole() throws IOException {
        Path project = project();
        BridgeInstaller.install(bridge("plugin.cfg", "[plugin]\n", "native/gdinmc_share.so", "old library\n"), project);
        BridgeInstaller.install(bridgeIn("newer", "plugin.cfg", "[plugin]\n", "native/gdinmc_share.so", "new library\n"), project);

        assertEquals("new library\n", Files.readString(project.resolve("addons/gdinmc_bridge/native/gdinmc_share.so")));
    }

    @Test
    void aGameAutoloadLeftByAKilledGameIsRemoved() throws IOException {
        Path project = project();
        String enabled = "[editor_plugins]\n\nenabled=PackedStringArray(\"" + ProjectGodotFile.BRIDGE_PLUGIN + "\")\n";
        Files.writeString(project.resolve("project.godot"), PROJECT_FILE
                + "\n[autoload]\n\nGDinMCGame=\"*res://addons/gdinmc_bridge/game/gdinmc_game.gd\"\n\n" + enabled);

        BridgeInstaller.install(bridge("plugin.cfg", "[plugin]\n"), project);

        assertEquals(PROJECT_FILE + "\n" + enabled, Files.readString(project.resolve("project.godot")));
    }

    @Test
    void anOlderModKeepsTheFilesOfANewerBridge() throws IOException {
        Path project = project();
        assertNull(BridgeInstaller.install(bridgeIn("newer", "plugin.cfg", "[plugin]\nversion=\"0.1.0.202612181030\"\n",
                "game/game.gd", "game\n"), project));

        String kept = BridgeInstaller.install(bridgeIn("older", "plugin.cfg", "[plugin]\nversion=\"0.1.0.202612140900\"\n"), project);

        assertEquals("0.1.0.202612181030", kept);
        assertEquals("game\n", Files.readString(project.resolve("addons/gdinmc_bridge/game/game.gd")));
        assertTrue(Files.readString(project.resolve("addons/gdinmc_bridge/plugin.cfg")).contains("202612181030"));
    }

    @Test
    void versionsCompareByNumberPartByPart() {
        assertTrue(BridgeInstaller.compareVersions("0.1.0.202612181030", "0.1.0") > 0);
        assertTrue(BridgeInstaller.compareVersions("0.1.0.202612140900", "0.1.0.202612181030") < 0);
        assertTrue(BridgeInstaller.compareVersions("0.1.10", "0.1.9") > 0);
        assertEquals(0, BridgeInstaller.compareVersions("0.1.0", "0.1.0.0"));
        assertTrue(BridgeInstaller.compareVersions("", "0.1.0") < 0, "a Bridge with no version is older than any");
    }

    private Path bridge(String... namesAndTexts) throws IOException {
        return bridgeIn("mod", namesAndTexts);
    }

    private Path bridgeIn(String modFolder, String... namesAndTexts) throws IOException {
        Path source = Files.createDirectories(folder.resolve(modFolder).resolve(BridgeInstaller.BRIDGE_FOLDER));
        for (int i = 0; i < namesAndTexts.length; i += 2) {
            Path file = source.resolve(namesAndTexts[i]);
            Files.createDirectories(file.getParent());
            Files.writeString(file, namesAndTexts[i + 1]);
        }
        return source;
    }

    private Path project() throws IOException {
        Path project = Files.createDirectories(folder.resolve("project"));
        Files.writeString(project.resolve("project.godot"), PROJECT_FILE);
        return project;
    }
}
