package io.github.nimsolated.gdinmc.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Set in Mods, GDinMC, Config. */
public final class ClientConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.ConfigValue<String> GODOT_EXECUTABLE;
    public static final ModConfigSpec.ConfigValue<String> PROJECT_PATH;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        GODOT_EXECUTABLE = builder.comment("The Godot 4.8 or newer editor executable GDinMC starts.").define("godotExecutable", "");
        PROJECT_PATH = builder.comment("The Godot project folder the editor opens: the folder with project.godot in it.")
                .define("projectPath", "");
        SPEC = builder.build();
    }

    private ClientConfig() {
    }
}
