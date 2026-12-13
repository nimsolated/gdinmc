package io.github.nimsolated.gdinmc.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Set in Mods, GDinMC, Config. */
public final class ClientConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.ConfigValue<String> GODOT_EXECUTABLE;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        GODOT_EXECUTABLE = builder.comment("The Godot 4.8 or newer editor executable GDinMC starts. Its project list is the one GDinMC shows.")
                .define("godotExecutable", "");
        SPEC = builder.build();
    }

    private ClientConfig() {
    }
}
