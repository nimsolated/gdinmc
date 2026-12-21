package io.github.nimsolated.gdinmc.client;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Whether Iris draws the world with a shader pack, asked through Iris's API by reflection, as GDinMC does not depend on Iris. A pack
 * draws the world in passes of its own that cover what GDinMC draws into it (#159).
 */
final class ShaderPacks {

    private static final Logger LOGGER = LoggerFactory.getLogger(ShaderPacks.class);
    private static final String API = "net.irisshaders.iris.api.v0.IrisApi";
    /** {@code isShaderPackInUse} and {@code isRenderingShadowPass} bound to Iris's API, or null without Iris. */
    private static final @Nullable MethodHandle IN_USE;
    private static final @Nullable MethodHandle SHADOW_PASS;

    static {
        MethodHandle inUse = null;
        MethodHandle shadowPass = null;
        try {
            Class<?> api = Class.forName(API);
            Object instance = api.getMethod("getInstance").invoke(null);
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            inUse = lookup.findVirtual(api, "isShaderPackInUse", MethodType.methodType(boolean.class)).bindTo(instance);
            shadowPass = lookup.findVirtual(api, "isRenderingShadowPass", MethodType.methodType(boolean.class)).bindTo(instance);
        } catch (ClassNotFoundException e) {
            // No Iris, so no pack.
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOGGER.warn("Iris is here, but GDinMC cannot ask it whether a shader pack is on, so it draws as without one", e);
            inUse = null;
            shadowPass = null;
        }
        IN_USE = inUse;
        SHADOW_PASS = shadowPass;
    }

    private ShaderPacks() {
    }

    /** Whether a shader pack draws the world now. */
    static boolean inUse() {
        return ask(IN_USE);
    }

    /** Whether Iris draws its shadow map now, from the sun's side, where a game has nothing to draw. */
    static boolean drawingShadows() {
        return ask(SHADOW_PASS);
    }

    private static boolean ask(@Nullable MethodHandle question) {
        if (question == null) {
            return false;
        }
        try {
            return (boolean) question.invokeExact();
        } catch (Error e) {
            throw e;
        } catch (Throwable e) {
            // Iris's API declares no exceptions, so this is a bug in Iris: draw as without a pack.
            return false;
        }
    }
}
