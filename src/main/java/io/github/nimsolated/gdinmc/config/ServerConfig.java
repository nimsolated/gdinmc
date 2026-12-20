package io.github.nimsolated.gdinmc.config;

import io.github.nimsolated.gdinmc.watch.PictureSize;
import io.github.nimsolated.gdinmc.watch.WatchLimits;
import io.github.nimsolated.gdinmc.writing.PathRules;
import java.util.List;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Watching's numbers and what a player's game may read from the server, set by the server owner in {@code config/gdinmc-server.toml};
 * a copy in a world's {@code serverconfig} folder wins for that world. NeoForge reloads the file when it changes, and the relays read
 * it every tick.
 */
public final class ServerConfig {

    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.DoubleValue WATCH_RANGE;
    public static final ModConfigSpec.IntValue MAX_PICTURE_WIDTH;
    public static final ModConfigSpec.IntValue MAX_PICTURE_HEIGHT;
    public static final ModConfigSpec.IntValue MAX_PICTURE_KILOBYTES;
    public static final ModConfigSpec.IntValue TICKS_BETWEEN_PICTURES;
    public static final ModConfigSpec.BooleanValue SERVER_VALUES;
    public static final ModConfigSpec.BooleanValue READ_OTHER_PLAYERS;
    public static final ModConfigSpec.BooleanValue GAME_WRITES;
    public static final ModConfigSpec.IntValue WRITE_PERMISSION_LEVEL;
    public static final ModConfigSpec.BooleanValue WRITE_OTHER_PLAYERS;
    public static final ModConfigSpec.IntValue COMMAND_PERMISSION_LEVEL;
    public static final ModConfigSpec.EnumValue<PathRules.Mode> CLIENT_PATHS;
    public static final ModConfigSpec.IntValue SERVER_PATH_LEVEL;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> SERVER_PATHS;

    static {
        WatchLimits floor = WatchLimits.FLOOR;
        WatchLimits ceiling = WatchLimits.CEILING;
        WatchLimits standard = WatchLimits.DEFAULT;
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        WATCH_RANGE = builder.comment("How near, in blocks, a player must be to see a watched Editor Monitor.")
                .defineInRange("watchRange", standard.range(), floor.range(), ceiling.range());
        MAX_PICTURE_WIDTH = builder.comment("The widest picture of an editor that Viewers get, in pixels.")
                .defineInRange("maxPictureWidth", standard.maxSize().width(), floor.maxSize().width(), ceiling.maxSize().width());
        MAX_PICTURE_HEIGHT = builder.comment("The tallest picture of an editor that Viewers get, in pixels.")
                .defineInRange("maxPictureHeight", standard.maxSize().height(), floor.maxSize().height(), ceiling.maxSize().height());
        MAX_PICTURE_KILOBYTES = builder.comment("The largest picture of an editor that Viewers get, in kilobytes.",
                        "A small limit with a large size lowers the picture's quality, and below about 16 a 640x360 picture may not fit at all.")
                .defineInRange("maxPictureKilobytes", standard.maxBytes() / 1024, floor.maxBytes() / 1024, ceiling.maxBytes() / 1024);
        TICKS_BETWEEN_PICTURES = builder.comment("The fewest ticks between two pictures of one editor. 4 is five pictures a second.")
                .defineInRange("ticksBetweenPictures", standard.ticksBetweenPictures(), floor.ticksBetweenPictures(),
                        ceiling.ticksBetweenPictures());
        SERVER_VALUES = builder.comment("Whether the server sends a player's game what only the server knows: effects, every attribute,",
                        "a mob's target and saved data, about the player and the entities near them. An entity's saved data holds",
                        "what it carries, such as a chest minecart's items. Off, a game reads only what the player's client knows.")
                .define("serverValues", true);
        READ_OTHER_PLAYERS = builder.comment("Whether a player's game may read other players' hunger, saturation, XP, selected slot,",
                        "inventory, effects and saved data. Needs serverValues. A player's saved data holds their ender chest, where",
                        "they stand, their spawn point and more, so with this on every player's game can read those of the players",
                        "near them.")
                .define("readOtherPlayers", false);
        // [P] Both names.
        GAME_WRITES = builder.comment("Whether a player's game may change Minecraft: the time, the weather and more. Off, no game",
                        "changes anything, also the host's in singleplayer and on LAN.")
                .define("gameWrites", true);
        WRITE_PERMISSION_LEVEL = builder.comment("The permission level a player needs before their game may change Minecraft. 2 is what",
                        "/time, /tp and /setblock need. The host of a singleplayer or LAN world needs none.")
                .defineInRange("writePermissionLevel", 2, 0, 4);
        // [P]
        WRITE_OTHER_PLAYERS = builder.comment("Whether a player's game may change other players: move them, name them, set them on fire",
                        "and more. Off, a game changes only its own player and other entities, also an operator's game. The host of a",
                        "singleplayer or LAN world may always.")
                .define("writeOtherPlayers", false);
        // [P]
        COMMAND_PERMISSION_LEVEL = builder.comment("The permission level a player needs before their game may run commands. A command",
                        "then runs at the player's own level, never more. The host of a singleplayer or LAN world needs none, and their",
                        "game's commands run at level 4.")
                .defineInRange("commandPermissionLevel", 2, 0, 4);
        // [P] Both names.
        CLIENT_PATHS = builder.comment("What a player's game may do with any value on the player's own client: NONE, READ to read",
                        "values, or READ_WRITE to change them too, such as the camera, which can be a cheat. The host of a singleplayer",
                        "or LAN world may always change them.")
                .defineEnum("clientPaths", PathRules.Mode.READ);
        // [P] Both names.
        SERVER_PATH_LEVEL = builder.comment("The permission level a player needs before their game may use values on the server",
                        "through paths, and then only the members on serverPaths. The host of a singleplayer or LAN world needs none and",
                        "no list.")
                .defineInRange("serverPathLevel", 4, 0, 4);
        SERVER_PATHS = builder.comment("The only fields and methods a player's game may use in a path on the server, each as the",
                        "binary name of the class that declares it, '#' and its name, such as",
                        "\"net.minecraft.world.level.Level#getGameRules\". A method runs on the server thread with the server's rights,",
                        "so list only what you trust any game of such a player to call.")
                .defineListAllowEmpty("serverPaths", List.of(), () -> "net.minecraft.world.level.Level#getGameRules",
                        entry -> entry instanceof String text && text.indexOf('#') > 0);
        SPEC = builder.build();
    }

    private ServerConfig() {
    }

    /** Only while a server runs: NeoForge loads the server config as the server starts. */
    public static WatchLimits limits() {
        return new WatchLimits(WATCH_RANGE.get(), new PictureSize(MAX_PICTURE_WIDTH.get(), MAX_PICTURE_HEIGHT.get()),
                MAX_PICTURE_KILOBYTES.get() * 1024, TICKS_BETWEEN_PICTURES.get());
    }
}
