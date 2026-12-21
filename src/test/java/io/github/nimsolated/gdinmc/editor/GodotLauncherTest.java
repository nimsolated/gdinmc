package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GodotLauncherTest {

    private static final Path GODOT = Path.of("godot");
    private static final Path PROJECT = Path.of("project");
    private static final List<String> EDITOR = List.of("godot", "-e", "--path", "project", "--single-window");

    @Test
    void godotRunsOnX11OnLinux() {
        assertEquals(List.of("godot", "-e", "--path", "project", "--single-window", "--display-driver", "x11"),
                GodotLauncher.command(GODOT, PROJECT, "Linux"));
    }

    @Test
    void theEditorAndItsGamesGetBothPortsAndTheToken() {
        Map<String, String> environment = new HashMap<>();
        GodotLauncher.putConnection(environment, 4000, 4001, "abc", false, false);
        assertEquals(Map.of("GDINMC_PORT", "4000", "GDINMC_GAME_PORT", "4001", "GDINMC_TOKEN", "abc"), environment);
    }

    @Test
    void gamesThatShareWithD3D12AreToldTheDriver() {
        Map<String, String> environment = new HashMap<>();
        GodotLauncher.putConnection(environment, 4000, 4001, "abc", true, true);
        assertEquals("d3d12", environment.get("GDINMC_SHARE_DRIVER"));
        assertEquals("1", environment.get("GDINMC_TEST"));
    }

    @Test
    void theEditorDrawsWithD3D12UnlessItDrawsOnCompatibility() {
        assertEquals(List.of("--rendering-driver", "d3d12"), GodotLauncher.editorDriver(true, "forward_plus"));
        assertEquals(List.of("--rendering-driver", "d3d12"), GodotLauncher.editorDriver(true, "mobile"));
        assertEquals(List.of(), GodotLauncher.editorDriver(true, "gl_compatibility"));
        assertEquals(List.of(), GodotLauncher.editorDriver(false, "forward_plus"));
    }

    @Test
    void godotChoosesItsOwnDriverElsewhere() {
        assertEquals(EDITOR, GodotLauncher.command(GODOT, PROJECT, "Windows 11"));
        assertEquals(EDITOR, GodotLauncher.command(GODOT, PROJECT, "Mac OS X"));
    }
}
