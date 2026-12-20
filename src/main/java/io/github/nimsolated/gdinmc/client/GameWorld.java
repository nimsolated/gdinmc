package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.BlockCells;
import io.github.nimsolated.gdinmc.game.EntityStates;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.Placement;
import io.github.nimsolated.gdinmc.game.Queries;
import io.github.nimsolated.gdinmc.game.StringTable;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import org.jetbrains.annotations.Nullable;

/**
 * One running game's reading of the world (ADR 0007). Each client tick it answers the block, biome and light queries the game asked
 * since the last one and hands its saved-data queries to {@link ServerValues} and its actions to {@link ServerWrites}, sends in ENTITIES what changed of the entities the
 * client tracks, each near when it touches the regions the game's blocks were last read for, then sends the world's values in WORLD,
 * which closes the tick. A text goes out in STRINGS before the first message that names it. One for each live game, in that game's
 * placement. Main thread only.
 */
final class GameWorld implements Queries.Reader {

    private static final long TICKS_PER_DAY = 24000;

    private final GameLink.Game game;
    private final Placement placement;
    private final StringTable strings = new StringTable();
    /** The game's blocks, whose regions tell which entities are near. */
    private final BlockCells cells;
    private final EntityStates entities;
    private final GameEntities reader = new GameEntities(strings);
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
    /** The level the queries read, held only while the tick answers them. */
    private @Nullable ClientLevel level;
    /** Reused every tick, so a tick allocates nothing once they have grown. A send copies them. */
    private ByteBuffer answers = ByteBuffer.allocate(256);
    private ByteBuffer worldMessage = ByteBuffer.allocate(0);
    private ByteBuffer entityMessages = ByteBuffer.allocate(256);

    GameWorld(GameLink.Game game, Placement placement, BlockCells cells) {
        this.game = game;
        this.placement = placement;
        this.cells = cells;
        entities = new EntityStates(placement);
    }

    void tick(ClientLevel level) {
        // Held back while the game reads too slowly, as at a breakpoint. Nothing is lost: the queries wait, the next scan compares
        // with what was last sent, and the next WORLD comes.
        if (game.backlogged()) {
            return;
        }
        this.level = level;
        answers = game.queries().answer(this, placement, answers.clear());
        this.level = null;
        ServerWrites.collect(game);
        int dimension = strings.index(level.dimension(), GameWorld::keyText);
        entityMessages = entities.scan(reader.start(level), cells, entityMessages.clear());
        // Before the entities, the answers and WORLD, which name the new texts.
        if (strings.hasUnsent()) {
            game.send(strings.takeUnsent());
        }
        if (entityMessages.position() > 0) {
            game.send(entityMessages.flip());
        }
        if (answers.position() > 0) {
            game.send(answers.flip());
        }
        long dayTime = level.getDayTime();
        Minecraft minecraft = Minecraft.getInstance();
        int flags = (ServerValues.on() ? GameMessages.WORLD_SERVER_VALUES : 0) | ServerWrites.flags();
        worldMessage = GameMessages.encodeWorld(worldMessage, (int) level.getGameTime(), flags, (int) Math.floorMod(dayTime, TICKS_PER_DAY),
                (int) Math.floorDiv(dayTime, TICKS_PER_DAY), level.getRainLevel(1), level.getThunderLevel(1), dimension,
                minecraft.options.getSoundSourceVolume(SoundSource.MASTER),
                brightness(level, minecraft.gameRenderer.getMainCamera().getBlockPosition()));
        game.send(worldMessage);
    }

    @Override
    public int read(int kind, int x, int y, int z, int[] values) {
        // The client has no chunk there, also above and below the world.
        LevelChunk chunk = level.getChunkSource().getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z), false);
        if (chunk == null || level.isOutsideBuildHeight(y)) {
            return 0;
        }
        pos.set(x, y, z);
        switch (kind) {
            case GameMessages.QUERY_BLOCK -> {
                BlockState state = chunk.getBlockState(pos);
                values[0] = strings.index(state.getBlock(), GameWorld::blockText);
                int count = 1;
                for (Property<?> property : state.getProperties()) {
                    if (count == values.length) {
                        break;
                    }
                    values[count++] = strings.index(property.getName());
                    values[count++] = strings.index(state.getValue(property), GameWorld::valueText);
                }
                return count;
            }
            case GameMessages.QUERY_BIOME -> {
                values[0] = strings.index(level.getBiome(pos), Holder::getRegisteredName);
                return 1;
            }
            default -> {
                values[0] = level.getBrightness(LightLayer.BLOCK, pos);
                values[1] = level.getBrightness(LightLayer.SKY, pos);
                return 2;
            }
        }
    }

    @Override
    public boolean savedData(int request, int entity) {
        return ServerValues.askSavedData(game, request, entity);
    }

    /**
     * Minecraft's light in the block {@code at}, from 0 to 1: the brighter of its block light and its sky light, which night and
     * weather dim, each on the curve Minecraft's lightmap gives a light level.
     */
    private static float brightness(ClientLevel level, BlockPos at) {
        DimensionType type = level.dimensionType();
        float block = LightTexture.getBrightness(type, level.getBrightness(LightLayer.BLOCK, at));
        float sky = LightTexture.getBrightness(type, level.getBrightness(LightLayer.SKY, at)) * level.getSkyDarken(1);
        return Math.max(block, sky);
    }

    private static String keyText(ResourceKey<?> key) {
        return key.location().toString();
    }

    private static String blockText(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }

    /** What the value's property names it: Minecraft's enum, integer and boolean properties all name a value this way. */
    private static String valueText(Comparable<?> value) {
        return value instanceof StringRepresentable named ? named.getSerializedName() : value.toString();
    }
}
