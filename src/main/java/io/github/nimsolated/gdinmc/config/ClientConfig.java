package io.github.nimsolated.gdinmc.config;

import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
import io.github.nimsolated.gdinmc.watch.WatchRules;
import java.util.List;
import net.neoforged.neoforge.common.ModConfigSpec;

/** Set in Mods, GDinMC, Config. */
public final class ClientConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.ConfigValue<String> GODOT_EXECUTABLE;
    public static final ModConfigSpec.DoubleValue MONITOR_WIDTH;
    public static final ModConfigSpec.DoubleValue MONITOR_DISTANCE;
    public static final ModConfigSpec.BooleanValue SHOW_OTHER_MONITORS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> ALLOWED_VIEWERS;
    public static final ModConfigSpec.BooleanValue ALLOW_TEAM_VIEWERS;
    public static final ModConfigSpec.BooleanValue SHARE_PICTURES;
    public static final ModConfigSpec.BooleanValue DRAW_GAMES_WITH_D3D12;
    public static final ModConfigSpec.BooleanValue GAME_WRITES;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        GODOT_EXECUTABLE = builder.comment("The Godot 4.8 or newer editor executable GDinMC starts. Its project list is the one GDinMC shows.")
                .define("godotExecutable", "");
        MONITOR_WIDTH = builder.comment("The Editor Monitor's width in blocks. Its height follows the editor's picture.")
                .defineInRange("monitorWidth", MonitorPlacement.DEFAULT_WIDTH, MonitorPlacement.MIN_WIDTH,
                        MonitorPlacement.MAX_WIDTH);
        MONITOR_DISTANCE = builder.comment("How far the Editor Monitor floats from your eyes, in blocks.")
                .defineInRange("monitorDistance", MonitorPlacement.DEFAULT_DISTANCE, MonitorPlacement.MIN_DISTANCE,
                        MonitorPlacement.MAX_DISTANCE);
        SHOW_OTHER_MONITORS = builder.comment("Whether you see other players' Editor Monitors. Off, the server sends you none of them.")
                .define("showOtherMonitors", true);
        // A new entry starts blank, and the screen keeps Done off until it is a valid name.
        ALLOWED_VIEWERS = builder.comment("The players who may see your Editor Monitor while Watching is on. Empty lets everyone near you, "
                        + "unless you let your team watch.")
                .defineList(List.of("allowedViewers"), List::of, () -> "", WatchRules::isPlayerName,
                        ModConfigSpec.Range.of(0, WatchRules.MAX_ALLOWED_VIEWERS));
        ALLOW_TEAM_VIEWERS = builder.comment("Whether the players on your scoreboard team may see your Editor Monitor while Watching is "
                        + "on, beside the players listed. A server with an older GDinMC knows no teams, so there only the players listed "
                        + "may.")
                .define("allowTeamViewers", false);
        // [P] A switch for a driver whose shared pictures glitch in a way the proof cannot see.
        SHARE_PICTURES = builder.comment("Whether a running game shares its pictures with Minecraft on the GPU when it can. Off, every "
                + "picture comes over the game's connection, which is slower.")
                .define("sharePictures", true);
        // [P]
        DRAW_GAMES_WITH_D3D12 = builder.comment("Whether your games draw with D3D12 on Windows when they share their pictures, as D3D12 is "
                + "the one driver whose pictures Minecraft can share there. Off, a game draws with its project's driver, and its pictures "
                + "come over its connection unless that is D3D12.")
                .define("drawGamesWithD3D12", true);
        // [P]
        GAME_WRITES = builder.comment("Whether your games may change Minecraft: the time, the weather and more, where the server lets "
                + "them, and use any value of your own client. Off, nothing a game asks for changes anything, and games read only what "
                + "GDinMC sends them.")
                .define("allowGameWrites", true);
        SPEC = builder.build();
    }

    private ClientConfig() {
    }
}
