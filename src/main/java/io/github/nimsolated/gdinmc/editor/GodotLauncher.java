package io.github.nimsolated.gdinmc.editor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Starts the Editor Process. The mod never stops it: the player closes Godot, so no unsaved work is lost. */
public final class GodotLauncher {

    private GodotLauncher() {
    }

    /**
     * The editor ignores --position and --resolution and restores its own saved window, so the window is placed later by the
     * Bridge. --single-window keeps dialogs inside the editor's picture without changing the player's editor settings.
     */
    static List<String> command(Path godotExecutable, Path project, String osName) {
        List<String> command = new ArrayList<>(List.of(godotExecutable.toString(), "-e", "--path", project.toString(), "--single-window"));
        if (osName.startsWith("Linux")) {
            // Wayland lets no program place its window behind another's (ADR 0005), so Godot runs on X11 or XWayland.
            command.addAll(List.of("--display-driver", "x11"));
        }
        return command;
    }

    static Process launch(Path godotExecutable, Path project, int port, int gamePort, String token, Path logFile, boolean testRun,
            boolean gamesDrawWithD3D12) throws IOException {
        Files.createDirectories(logFile.getParent());
        List<String> command = command(godotExecutable, project, System.getProperty("os.name"));
        String renderer = testRun ? System.getProperty("gdinmc.testRenderer", "") : "";
        if (!renderer.isEmpty()) {
            // The test project uses Compatibility. A run can pick Forward+ or Mobile, and CI also runs Forward+ on Mesa's software Vulkan.
            command.addAll(List.of("--rendering-method", renderer));
        }
        String method = renderer.isEmpty()
                ? ProjectGodotFile.renderingMethod(Files.readString(project.resolve("project.godot"), StandardCharsets.UTF_8))
                : renderer;
        command.addAll(editorDriver(gamesDrawWithD3D12, method));
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(project.toFile())
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile());
        putConnection(builder.environment(), port, gamePort, token, testRun, gamesDrawWithD3D12);
        return builder.start();
    }

    /**
     * The editor draws with D3D12 along with its games, so it shares its pictures too, unless it draws on Compatibility, which has no
     * RenderingDevice.
     */
    static List<String> editorDriver(boolean drawWithD3D12, String renderingMethod) {
        return drawWithD3D12 && !renderingMethod.equals("gl_compatibility") ? List.of("--rendering-driver", "d3d12") : List.of();
    }

    /**
     * The Game Processes the editor starts inherit its environment, so they find the game link's port and the token here too, and
     * the Bridge reads [P] GDINMC_SHARE_DRIVER when it starts a game.
     */
    static void putConnection(Map<String, String> environment, int port, int gamePort, String token, boolean testRun,
            boolean gamesDrawWithD3D12) {
        environment.put("GDINMC_PORT", Integer.toString(port));
        environment.put("GDINMC_GAME_PORT", Integer.toString(gamePort));
        environment.put("GDINMC_TOKEN", token);
        if (testRun) {
            environment.put("GDINMC_TEST", "1");
        }
        if (gamesDrawWithD3D12) {
            environment.put("GDINMC_SHARE_DRIVER", "d3d12");
        }
    }
}
