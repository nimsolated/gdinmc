package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.nimsolated.gdinmc.editor.GodotProjects.Project;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GodotProjectsTest {

    @TempDir
    Path folder;

    @Test
    void aSelfContainedGodotKeepsItsListNextToIt() throws IOException {
        Path steam = Files.createDirectories(folder.resolve("Godot Engine"));
        Path data = folder.resolve("AppData").resolve("Godot");
        Path godot = steam.resolve("godot.windows.opt.tools.64.exe");
        assertEquals(data.resolve("projects.cfg"), GodotProjects.listFile(godot, data));
        // Steam's Godot marks itself with ._sc_, the downloads with _sc_.
        Files.createFile(steam.resolve("._sc_"));
        assertEquals(steam.resolve("editor_data").resolve("projects.cfg"), GodotProjects.listFile(godot, data));
    }

    @Test
    void aSelfContainedMacGodotKeepsItsListBesideTheApp() throws IOException {
        Path macOs = Files.createDirectories(folder.resolve("Godot.app").resolve("Contents").resolve("MacOS"));
        Path data = folder.resolve("Library").resolve("Application Support").resolve("Godot");
        Path godot = macOs.resolve("Godot");
        assertEquals(data.resolve("projects.cfg"), GodotProjects.listFile(godot, data));
        Files.createFile(folder.resolve("_sc_"));
        assertEquals(folder.resolve("editor_data").resolve("projects.cfg"), GodotProjects.listFile(godot, data));
    }

    @Test
    void eachSystemKeepsTheEditorDataWhereGodotDoes() {
        Map<String, String> windows = Map.of("APPDATA", "C:\\Users\\me\\AppData\\Roaming");
        assertEquals(Path.of("C:\\Users\\me\\AppData\\Roaming", "Godot"), GodotProjects.editorDataFolder("Windows 11", windows::get));
        Map<String, String> mac = Map.of("HOME", "/Users/me");
        assertEquals(Path.of("/Users/me", "Library", "Application Support", "Godot"), GodotProjects.editorDataFolder("Mac OS X", mac::get));
        Map<String, String> linux = Map.of("HOME", "/home/me");
        assertEquals(Path.of("/home/me", ".local", "share", "godot"), GodotProjects.editorDataFolder("Linux", linux::get));
        Map<String, String> xdg = Map.of("HOME", "/home/me", "XDG_DATA_HOME", "/data");
        assertEquals(Path.of("/data", "godot"), GodotProjects.editorDataFolder("Linux", xdg::get));
        // Godot ignores a relative XDG_DATA_HOME.
        Map<String, String> relative = Map.of("HOME", "/home/me", "XDG_DATA_HOME", "data");
        assertEquals(Path.of("/home/me", ".local", "share", "godot"), GodotProjects.editorDataFolder("Linux", relative::get));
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
