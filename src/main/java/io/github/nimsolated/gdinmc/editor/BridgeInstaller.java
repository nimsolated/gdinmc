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
import org.jetbrains.annotations.Nullable;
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
     * Godot sees no change. A newer Bridge in the project keeps its files, because an older GDinMC would remove what it added (#144).
     *
     * @return the project's Bridge version when it is newer than the mod's and kept its files, otherwise null
     */
    public static @Nullable String install(Path source, Path project) throws IOException {
        Path target = bridgeFolder(project);
        String modVersion = version(source);
        String projectVersion = version(target);
        String newer = null;
        if (compareVersions(projectVersion, modVersion) > 0) {
            LOGGER.warn("Kept the Bridge {} in {}: this GDinMC's Bridge is the older {}", projectVersion, project, modVersion);
            newer = projectVersion;
        } else {
            copy(source, target, project, projectVersion.isEmpty() ? "none" : projectVersion, modVersion);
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
        return newer;
    }

    /** The version in a Bridge folder's plugin.cfg, or "" when it has none. */
    static String version(Path bridge) throws IOException {
        Path pluginCfg = bridge.resolve("plugin.cfg");
        if (!Files.isRegularFile(pluginCfg)) {
            return "";
        }
        for (String line : Files.readAllLines(pluginCfg, StandardCharsets.UTF_8)) {
            String stripped = line.strip();
            if (stripped.startsWith("version=")) {
                return stripped.substring("version=".length()).replace("\"", "");
            }
        }
        return "";
    }

    /** Compares dotted versions part by part as numbers, a missing or non-numeric part counting as 0, so 0.1.0.202612181030 > 0.1.0. */
    static int compareVersions(String a, String b) {
        String[] left = a.split("\\.");
        String[] right = b.split("\\.");
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            int order = Long.compare(part(left, i), part(right, i));
            if (order != 0) {
                return order;
            }
        }
        return 0;
    }

    private static long part(String[] parts, int index) {
        try {
            return index < parts.length ? Long.parseLong(parts[index]) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void copy(Path source, Path target, Path project, String fromVersion, String toVersion) throws IOException {
        List<Path> sourceFiles = files(source);
        // The cleanup below deletes from the player's project, so the log keeps what it did.
        LOGGER.info("Bringing the Bridge in {} from {} to {}, {} files", project, fromVersion, toVersion, sourceFiles.size());
        Set<String> wanted = new HashSet<>();
        for (Path file : sourceFiles) {
            // The mod's copy sits in its jar, so names are joined with "/" on every system.
            String name = source.relativize(file).toString().replace('\\', '/');
            wanted.add(name);
            Path destination = target.resolve(name);
            byte[] bytes = Files.readAllBytes(file);
            if (!Files.isRegularFile(destination) || !Arrays.equals(bytes, Files.readAllBytes(destination))) {
                Files.createDirectories(destination.getParent());
                if (isLibrary(name)) {
                    replaceLibrary(destination, bytes, project);
                } else {
                    Files.write(destination, bytes);
                }
            }
        }
        // Files an older Bridge had and this one dropped.
        for (Path file : files(target)) {
            String name = target.relativize(file).toString().replace('\\', '/');
            if (!wanted.contains(name)) {
                LOGGER.info("Removing {} from the Bridge in {}: the mod's Bridge does not have it", name, project);
                try {
                    Files.delete(file);
                } catch (IOException e) {
                    if (!isLibrary(name)) {
                        throw e;
                    }
                    LOGGER.warn("Kept {} in {}, which a running game may hold open: {}", name, project, e.toString());
                }
            }
        }
    }

    /** The Bridge's native library, which a running game holds open (ADR 0009). */
    private static boolean isLibrary(String name) {
        return name.endsWith(".dll") || name.endsWith(".so");
    }

    /**
     * Writes a library next to the old one and moves it over, so a game that has the old one loaded keeps a whole file: Linux keeps
     * the old file for it, and Windows refuses the move. A library that cannot be replaced is kept, as the old one still works, and
     * the next install tries again.
     */
    private static void replaceLibrary(Path destination, byte[] bytes, Path project) throws IOException {
        Path written = destination.resolveSibling(destination.getFileName() + ".gdinmc");
        try {
            Files.write(written, bytes);
            Files.move(written, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            LOGGER.warn("Kept the old {} in {}, which a running game may hold open: {}", destination.getFileName(), project, e.toString());
        } finally {
            Files.deleteIfExists(written);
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
