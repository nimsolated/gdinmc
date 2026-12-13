package io.github.nimsolated.gdinmc.config;

import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Set in Mods, GDinMC, Config. */
public final class ClientConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.ConfigValue<String> GODOT_EXECUTABLE;
    public static final ModConfigSpec.DoubleValue MONITOR_WIDTH;
    public static final ModConfigSpec.DoubleValue MONITOR_DISTANCE;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        GODOT_EXECUTABLE = builder.comment("The Godot 4.8 or newer editor executable GDinMC starts. Its project list is the one GDinMC shows.")
                .define("godotExecutable", "");
        MONITOR_WIDTH = builder.comment("The Editor Monitor's width in blocks. Its height follows the editor's picture.")
                .defineInRange("monitorWidth", MonitorPlacement.DEFAULT_WIDTH, 0.5, 8.0);
        // Closer than a block, the panel would sit inside the player in third person.
        MONITOR_DISTANCE = builder.comment("How far the Editor Monitor floats from your eyes, in blocks.")
                .defineInRange("monitorDistance", MonitorPlacement.DEFAULT_DISTANCE, 1.0, 8.0);
        SPEC = builder.build();
    }

    private ClientConfig() {
    }
}
