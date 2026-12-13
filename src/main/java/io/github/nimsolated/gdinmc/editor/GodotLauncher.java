package io.github.nimsolated.gdinmc.editor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Starts the Editor Process. The mod never stops it: the player closes Godot, so no unsaved work is lost. */
public final class GodotLauncher {

    private GodotLauncher() {
    }

    /**
     * The editor ignores --position and --resolution and restores its own saved window, so the window is placed later by the
     * Bridge. --single-window keeps dialogs inside the editor's picture without changing the player's editor settings.
     */
    static List<String> command(Path godotExecutable, Path project) {
        return List.of(godotExecutable.toString(), "-e", "--path", project.toString(), "--single-window");
    }

    static Process launch(Path godotExecutable, Path project, int port, String token, Path logFile, boolean testRun) throws IOException {
        Files.createDirectories(logFile.getParent());
        ProcessBuilder builder = new ProcessBuilder(command(godotExecutable, project))
                .directory(project.toFile())
                .redirectErrorStream(true)
                .redirectOutput(logFile.toFile());
        builder.environment().put("GDINMC_PORT", Integer.toString(port));
        builder.environment().put("GDINMC_TOKEN", token);
        if (testRun) {
            builder.environment().put("GDINMC_TEST", "1");
        }
        return builder.start();
    }
}
