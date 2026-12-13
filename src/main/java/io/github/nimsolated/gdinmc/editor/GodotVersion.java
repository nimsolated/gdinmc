package io.github.nimsolated.gdinmc.editor;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jetbrains.annotations.Nullable;

/** A Godot release, read from what {@code godot --version} prints, such as "4.8.stable.official.6b1d9928d". */
public record GodotVersion(int major, int minor) {

    public static final GodotVersion OLDEST_SUPPORTED = new GodotVersion(4, 8);
    private static final Pattern VERSION = Pattern.compile("^(\\d{1,4})\\.(\\d{1,4})", Pattern.MULTILINE);
    private static final long TIMEOUT_SECONDS = 15;

    public static @Nullable GodotVersion parse(String output) {
        Matcher matcher = VERSION.matcher(output);
        return matcher.find() ? new GodotVersion(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2))) : null;
    }

    /** Runs the executable with --version. Null when it prints no version in time, so it is no Godot editor GDinMC can use. */
    public static @Nullable GodotVersion of(Path executable) throws IOException {
        Process process = new ProcessBuilder(executable.toString(), "--version").redirectErrorStream(true).start();
        // Read before waiting: Godot flushes its output as it exits, and on Windows a flush waits until the pipe is read.
        // Run by the delay's own thread, so a busy shared pool cannot hold it back.
        CompletableFuture.delayedExecutor(TIMEOUT_SECONDS, TimeUnit.SECONDS, Runnable::run).execute(process::destroy);
        try (InputStream output = process.getInputStream()) {
            return parse(new String(output.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    public boolean isSupported() {
        return major > OLDEST_SUPPORTED.major || (major == OLDEST_SUPPORTED.major && minor >= OLDEST_SUPPORTED.minor);
    }

    @Override
    public String toString() {
        return major + "." + minor;
    }
}
