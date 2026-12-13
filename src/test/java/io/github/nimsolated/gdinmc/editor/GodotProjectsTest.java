package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.nimsolated.gdinmc.editor.GodotProjects.Project;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GodotProjectsTest {

    @TempDir
    Path folder;

    @Test
    void aSelfContainedGodotKeepsItsListNextToIt() throws IOException {
        Path steam = Files.createDirectories(folder.resolve("Godot Engine"));
        Path appData = folder.resolve("AppData");
        Path godot = steam.resolve("godot.windows.opt.tools.64.exe");
        assertEquals(appData.resolve("Godot").resolve("projects.cfg"), GodotProjects.listFile(godot, appData));
        // Steam's Godot marks itself with ._sc_, the downloads with _sc_.
        Files.createFile(steam.resolve("._sc_"));
        assertEquals(steam.resolve("editor_data").resolve("projects.cfg"), GodotProjects.listFile(godot, appData));
    }

    @Test
    void readsTheProjectsByNameAndMarksMissingOnes() throws IOException {
        Path game = Files.createDirectories(folder.resolve("game"));
        Files.writeString(game.resolve("project.godot"), "[application]\n\nconfig/name=\"Zebra Game\"\n");
        Path unnamed = Files.createDirectories(folder.resolve("unnamed"));
        Files.writeString(unnamed.resolve("project.godot"), "config_version=5\n");
        Path gone = folder.resolve("Arcade");
        // The shape of the owner's real list: a section per project, with its favorite flag.
        Path list = folder.resolve("projects.cfg");
        Files.writeString(list, "[" + slashes(game) + "]\n\nfavorite=true\n\n[" + slashes(gone) + "]\n\nfavorite=false\n\n["
                + slashes(unnamed) + "]\n\nfavorite=false\n");

        assertEquals(List.of(new Project(gone, "Arcade", false), new Project(unnamed, "unnamed", true), new Project(game, "Zebra Game", true)),
                GodotProjects.read(list));
    }

    @Test
    void noListIsNoProjects() throws IOException {
        assertEquals(List.of(), GodotProjects.read(folder.resolve("projects.cfg")));
    }

    /** Godot writes Windows paths with forward slashes. */
    private static String slashes(Path path) {
        return path.toString().replace('\\', '/');
    }
}
