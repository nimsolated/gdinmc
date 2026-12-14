package io.github.nimsolated.gdinmc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class ModMetadataTest {

    private static final Path EXPANDED_METADATA =
            Path.of("build", "generated", "sources", "modMetadata", "META-INF", "neoforge.mods.toml");

    /** The mod id is baked into resource paths and the config file name, so a rename must be deliberate. */
    @Test
    void modIdMatchesGradleProperties() {
        assertEquals("gdinmc", ModIdentity.MOD_ID);
    }

    /** A missing gradle property leaves a literal placeholder in the file, and the game then rejects the mod. */
    @Test
    void expandedMetadataHasTheModIdAndNoPlaceholders() throws IOException {
        String metadata = Files.readString(EXPANDED_METADATA);

        assertTrue(metadata.contains("modId = \"" + ModIdentity.MOD_ID + "\""));
        assertFalse(metadata.contains("${"), "unexpanded placeholder left in neoforge.mods.toml");
    }

    /** A dependency marked for the client alone would let a server load the mod without NeoForge's version check. */
    @Test
    void noDependencyIsClientOnly() throws IOException {
        String metadata = Files.readString(EXPANDED_METADATA);

        assertFalse(metadata.contains("side = \"CLIENT\""), "a dependency in neoforge.mods.toml is client-only");
        assertTrue(metadata.contains("side = \"BOTH\""));
    }
}
