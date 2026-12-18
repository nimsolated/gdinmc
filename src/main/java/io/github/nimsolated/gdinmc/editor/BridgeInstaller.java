package io.github.nimsolated.gdinmc.editor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Copies GDinMC's Bridge into a Godot project and enables it: the only change GDinMC makes to a player's project. */
public final class BridgeInstaller {

    public static final String BRIDGE_FOLDER = "gdinmc_bridge";
    private static final Logger LOGGER = LoggerFactory.getLogger(BridgeInstaller.class);

    private BridgeInstaller() {
    }

    /** Whether the project has a Bridge of any version, so the player already agreed to it once. */
    public static boolean isInstalled(Path project) {
        return Files.isRegularFile(bridgeFolder(project).resolve("plugin.cfg"));
    }

    /**
     * Makes the project's Bridge match {@code source}, the mod's own, and enables it. A file that already matches is not written, so
     * Godot sees no change.
     */
    public static void install(Path source, Path project) throws IOException {
        Path target = bridgeFolder(project);
        List<Path> sourceFiles = files(source);
        // The cleanup below deletes from the player's project, so the log keeps what the mod's copy held each time (#143).
        LOGGER.info("Bringing the Bridge in {} up to date from {} on {}, which has {} files", project, source,
                source.getFileSystem().getClass().getName(), sourceFiles.size());
        if (LOGGER.isDebugEnabled()) {
            try (Stream<Path> paths = Files.walk(source)) {
                paths.forEach(path -> LOGGER.debug("The mod's Bridge has the {} {}",
                        Files.isDirectory(path) ? "folder" : Files.isRegularFile(path) ? "file" : "entry", source.relativize(path)));
            }
        }
        Set<String> wanted = new HashSet<>();
        for (Path file : sourceFiles) {
            // The mod's copy sits in its jar, so names are joined with "/" on every system.
            String name = source.relativize(file).toString().replace('\\', '/');
            wanted.add(name);
            Path destination = target.resolve(name);
            byte[] bytes = Files.readAllBytes(file);
            if (!Files.isRegularFile(destination) || !Arrays.equals(bytes, Files.readAllBytes(destination))) {
                Files.createDirectories(destination.getParent());
                Files.write(destination, bytes);
            }
        }
        // Files an older Bridge had and this one dropped.
        for (Path file : files(target)) {
            String name = target.relativize(file).toString().replace('\\', '/');
            if (!wanted.contains(name)) {
                LOGGER.info("Removing {} from the Bridge in {}: the mod's Bridge does not have it", name, project);
                Files.delete(file);
            }
        }
        Path projectFile = project.resolve("project.godot");
        String text = Files.readString(projectFile, StandardCharsets.UTF_8);
        String enabled = ProjectGodotFile.withoutBridgeAutoload(ProjectGodotFile.withPluginEnabled(text, ProjectGodotFile.BRIDGE_PLUGIN));
        if (!enabled.equals(text)) {
            // A crash halfway through leaves the old file whole, never half a file.
            Path written = project.resolve("project.godot.gdinmc");
            Files.writeString(written, enabled, StandardCharsets.UTF_8);
            Files.move(written, projectFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
    }

    private static Path bridgeFolder(Path project) {
        return project.resolve("addons").resolve(BRIDGE_FOLDER);
    }

    private static List<Path> files(Path folder) throws IOException {
        try (Stream<Path> paths = Files.walk(folder)) {
            return paths.filter(Files::isRegularFile).toList();
        }
    }
}
