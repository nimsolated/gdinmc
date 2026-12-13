package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/** Holds the client's one Editor Process and opens the Editor Screen on it when the open key is pressed. */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class EditorSessions {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean TEST_RUN = Boolean.getBoolean("gdinmc.screenshots");

    private static @Nullable EditorSession current;
    private static @Nullable EditorTexture texture;

    private EditorSessions() {
    }

    public static @Nullable EditorSession current() {
        return current;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        while (KeyMappings.OPEN_EDITOR.consumeClick()) {
            if (minecraft.screen == null && minecraft.level != null) {
                openEditor(minecraft);
            }
        }
    }

    static void openEditor(Minecraft minecraft) {
        if (current == null || current.state() == EditorSession.State.ENDED) {
            current = startSession(minecraft);
            if (current == null) {
                return;
            }
        }
        minecraft.setScreen(new EditorScreen(current, texture(minecraft)));
    }

    private static @Nullable EditorSession startSession(Minecraft minecraft) {
        Path godot;
        Path project;
        try {
            godot = Path.of(ClientConfig.GODOT_EXECUTABLE.get());
            project = Path.of(ClientConfig.PROJECT_PATH.get());
        } catch (InvalidPathException e) {
            godot = null;
            project = null;
        }
        if (godot == null || project == null || !Files.isRegularFile(godot) || !Files.isRegularFile(project.resolve("project.godot"))) {
            minecraft.gui.getChat().addMessage(Component.translatable("gdinmc.message.not_configured"));
            return null;
        }
        try {
            return EditorSession.start(godot, project, minecraft.gameDirectory.toPath().resolve("gdinmc").resolve("godot.log"), TEST_RUN);
        } catch (IOException e) {
            LOGGER.error("Godot could not start", e);
            minecraft.gui.getChat().addMessage(Component.translatable("gdinmc.message.start_failed", e.getMessage()));
            return null;
        }
    }

    private static EditorTexture texture(Minecraft minecraft) {
        if (texture == null) {
            texture = new EditorTexture();
            minecraft.getTextureManager().register(EditorTexture.ID, texture);
        }
        return texture;
    }
}
