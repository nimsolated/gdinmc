package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import com.mojang.blaze3d.platform.Window;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.protocol.Messages.WindowRect;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import net.minecraft.Util;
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
    private static final boolean WINDOWS = Util.getPlatform() == Util.OS.WINDOWS;

    private static @Nullable EditorSession current;
    private static @Nullable EditorTexture texture;
    /** The session whose editor window Minecraft already took focus back from. */
    private static @Nullable EditorSession focusTakenBackFrom;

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
        EditorSession session = current;
        if (session != null && session.state() == EditorSession.State.CONNECTED) {
            followMinecraftsWindow(minecraft, session);
        }
    }

    /** The editor window sits exactly behind Minecraft's and follows it, also while the player plays (ADR 0005). */
    private static void followMinecraftsWindow(Minecraft minecraft, EditorSession session) {
        Window window = minecraft.getWindow();
        session.followWindow(new WindowRect(window.getX(), window.getY(), window.getWidth(), window.getHeight()));
        long editorWindow = session.editorWindow();
        if (!WINDOWS || editorWindow == 0) {
            return;
        }
        if (focusTakenBackFrom != session) {
            focusTakenBackFrom = session;
            WindowStacking.takeFocusBack(window.getWindow(), editorWindow);
        }
        if (minecraft.isWindowActive()) {
            WindowStacking.keepBehind(window.getWindow(), editorWindow);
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
