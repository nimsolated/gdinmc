package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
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
    void godotChoosesItsOwnDriverElsewhere() {
        assertEquals(EDITOR, GodotLauncher.command(GODOT, PROJECT, "Windows 11"));
        assertEquals(EDITOR, GodotLauncher.command(GODOT, PROJECT, "Mac OS X"));
    }
}
