package io.github.nimsolated.gdinmc.editor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Godot's own project list, the one its Project Manager shows. */
public final class GodotProjects {

    private static final String PROJECT_FILE = "project.godot";

    /** {@code found} is false when the folder or its project.godot is gone; {@code name} is then the folder's name. */
    public record Project(Path path, String name, boolean found) {
    }

    private GodotProjects() {
    }

    /**
     * A self-contained Godot, with {@code _sc_} or {@code ._sc_} next to it as Steam's has, keeps the list in its own folder. Any other
     * keeps it in the user's application data folder.
     */
    public static Path listFile(Path godotExecutable, Path appData) {
        Path folder = godotExecutable.toAbsolutePath().getParent();
        if (Files.exists(folder.resolve("_sc_")) || Files.exists(folder.resolve("._sc_"))) {
            return folder.resolve("editor_data").resolve("projects.cfg");
        }
        return appData.resolve("Godot").resolve("projects.cfg");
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
