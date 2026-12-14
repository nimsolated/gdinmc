package io.github.nimsolated.gdinmc.server;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;

/**
 * Dev tool for {@code ./gradlew runServerCheck}: once a dedicated server with GDinMC has started, it logs a line and stops the
 * server. The task fails without that line, as when the mod loads a client-only class on the server: mod loading then fails and the
 * server still exits with code 0. Nothing happens unless the server is started with {@code -Dgdinmc.serverCheck=true}, which only
 * that task sets.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class ServerStartCheck {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean ENABLED = Boolean.getBoolean("gdinmc.serverCheck");

    private ServerStartCheck() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        if (ENABLED) {
            LOGGER.info("[server check] The dedicated server started with GDinMC; stopping it");
            event.getServer().halt(false);
        }
    }
}
