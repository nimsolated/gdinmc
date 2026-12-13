package io.github.nimsolated.gdinmc.editor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.UnaryOperator;

/** Godot's own project list, the one its Project Manager shows. */
public final class GodotProjects {

    private static final String PROJECT_FILE = "project.godot";

    /** {@code found} is false when the folder or its project.godot is gone; {@code name} is then the folder's name. */
    public record Project(Path path, String name, boolean found) {
    }

    private GodotProjects() {
    }

    /** Where this system's Godot keeps its project list. */
    public static Path listFile(Path godotExecutable) {
        return listFile(godotExecutable, editorDataFolder(System.getProperty("os.name"), System::getenv));
    }

    /**
     * A self-contained Godot, with {@code _sc_} or {@code ._sc_} next to it as Steam's has, keeps the list in its own folder. Any other
     * keeps it in {@code editorDataFolder}. As Godot's own EditorPaths decides.
     */
    public static Path listFile(Path godotExecutable, Path editorDataFolder) {
        Path folder = godotExecutable.toAbsolutePath().getParent();
        boolean selfContained = hasSelfContainedFile(folder);
        // On macOS Godot looks beside its .app too, because the bundle is read-only, and keeps its data there.
        if (folder.endsWith(Path.of("Contents", "MacOS"))) {
            folder = folder.getParent().getParent().getParent();
            selfContained |= hasSelfContainedFile(folder);
        }
        return (selfContained ? folder.resolve("editor_data") : editorDataFolder).resolve("projects.cfg");
    }

    /** The folder a Godot that is not self-contained keeps its editor data in, as Godot's own OS classes find it. */
    public static Path editorDataFolder(String osName, UnaryOperator<String> environment) {
        String home = environment.apply("HOME") != null ? environment.apply("HOME") : System.getProperty("user.home");
        if (osName.startsWith("Windows")) {
            String appData = environment.apply("APPDATA");
            return Path.of(appData != null ? appData : System.getProperty("user.home"), "Godot");
        }
        if (osName.startsWith("Mac")) {
            return Path.of(home, "Library", "Application Support", "Godot");
        }
        // Godot ignores a relative XDG_DATA_HOME, as the XDG Base Directory specification asks.
        String dataHome = environment.apply("XDG_DATA_HOME");
        return (dataHome != null && dataHome.startsWith("/") ? Path.of(dataHome) : Path.of(home, ".local", "share")).resolve("godot");
    }

    private static boolean hasSelfContainedFile(Path folder) {
        return Files.exists(folder.resolve("_sc_")) || Files.exists(folder.resolve("._sc_"));
    }

    /** The projects in the list, by name. A missing list is an empty one. */
    public static List<Project> read(Path listFile) throws IOException {
        List<Project> projects = new ArrayList<>();
        if (!Files.isRegularFile(listFile)) {
            return projects;
        }
        // Godot writes one [section] per project, named by its folder.
        for (String line : Files.readAllLines(listFile, StandardCharsets.UTF_8)) {
            String trimmed = line.strip();
            if (trimmed.length() > 2 && trimmed.startsWith("[") && trimmed.endsWith("]")) {
                try {
                    projects.add(project(Path.of(trimmed.substring(1, trimmed.length() - 1))));
                } catch (InvalidPathException e) {
                    // Not a folder this system can name, so not a project the player can open here.
                }
            }
        }
        projects.sort(Comparator.comparing(Project::name, String.CASE_INSENSITIVE_ORDER));
        return projects;
    }

    private static Project project(Path folder) {
        Path projectFile = folder.resolve(PROJECT_FILE);
        String folderName = folder.getFileName() == null ? folder.toString() : folder.getFileName().toString();
        if (!Files.isRegularFile(projectFile)) {
            return new Project(folder, folderName, false);
        }
        try {
            String name = ProjectGodotFile.name(Files.readString(projectFile, StandardCharsets.UTF_8));
            return new Project(folder, name == null || name.isBlank() ? folderName : name, true);
        } catch (IOException e) {
            return new Project(folder, folderName, true);
        }
    }
}
