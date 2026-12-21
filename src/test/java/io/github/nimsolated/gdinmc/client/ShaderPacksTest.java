package io.github.nimsolated.gdinmc.client;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class ShaderPacksTest {

    @Test
    void withoutIrisNoPackIsInUse() {
        assertFalse(ShaderPacks.inUse());
        assertFalse(ShaderPacks.drawingShadows());
    }
}
