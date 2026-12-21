package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import com.mojang.blaze3d.platform.Window;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.editor.BridgeInstaller;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.editor.GodotProjects.Project;
import io.github.nimsolated.gdinmc.editor.GodotVersion;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import io.github.nimsolated.gdinmc.protocol.Messages;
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
import net.neoforged.neoforge.client.event.ScreenEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/** Holds the client's one Editor Process, puts the Editor Monitor out and focuses it, and switches projects. */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class EditorSessions {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean TEST_RUN = Boolean.getBoolean("gdinmc.screenshots");

    private static @Nullable EditorSession current;
    private static @Nullable EditorTexture texture;
    /** The pool the current session's editor shares its pictures through, and that session. Render thread only. */
    private static @Nullable SharedPictures<Messages.FrameShared> share;
    private static @Nullable EditorSession sharedBy;
    /** The session whose editor window Minecraft already took focus back from. */
    private static @Nullable EditorSession focusTakenBackFrom;
    /** The editor's window, then each game's, as WindowStacking keeps them behind Minecraft's. Reused every tick. */
    private static final long[] BEHIND_MINECRAFT = new long[1 + GameLink.MAX_GAMES];
    /** Whether the editor being opened shows on the Editor Monitor without Focus: the player pressed H, not G. */
    private static boolean openingToMonitor;
    /** The project to open once the current editor has quit. */
    private static @Nullable Project pendingProject;
    /** The Godot executable checked last and its version, so --version runs once per executable. */
    private static @Nullable Path checkedGodot;
    private static @Nullable GodotVersion checkedVersion;

    private EditorSessions() {
    }

    public static @Nullable EditorSession current() {
        return current;
    }

    /** Whether an editor is starting or connected. */
    static boolean running() {
        return current != null && current.state() != EditorSession.State.ENDED;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        while (KeyMappings.OPEN_EDITOR.consumeClick()) {
            if (minecraft.screen == null && minecraft.level != null) {
                openEditor(minecraft, Screen.hasShiftDown(), false);
            }
        }
        EditorSession session = current;
        if (session != null && session.state() == EditorSession.State.CONNECTED) {
            followMinecraftsWindow(minecraft, session);
        } else if (session != null && session.state() == EditorSession.State.ENDED && pendingProject != null) {
            Project project = pendingProject;
            pendingProject = null;
            Path godot = godotExecutable();
            if (godot != null) {
                startWithBridge(minecraft, godot, project);
            }
        }
    }

    /** The editor window sits exactly behind Minecraft's and follows it, also while the player plays (ADR 0005). */
    private static void followMinecraftsWindow(Minecraft minecraft, EditorSession session) {
        Window window = minecraft.getWindow();
        session.followWindow(new WindowRect(window.getX(), window.getY(), window.getWidth(), window.getHeight()));
        long editorWindow = session.editorWindow();
        if (editorWindow == 0) {
            return;
        }
        if (focusTakenBackFrom != session) {
            focusTakenBackFrom = session;
            WindowStacking.takeFocusBack(window.getWindow(), editorWindow, session.editorPid());
        }
        if (minecraft.isWindowActive()) {
            BEHIND_MINECRAFT[0] = editorWindow;
            int count = 1 + GameViewRenderer.gameWindows(BEHIND_MINECRAFT, 1);
            WindowStacking.keepBehind(window.getWindow(), BEHIND_MINECRAFT, count);
        }
    }

    /**
     * {@code G}: back into the running editor, in Focus when the Editor Monitor is out, or the project picker. With Shift: the picker,
     * to switch projects. {@code H} with no editor running: the picker, then the editor on the Editor Monitor.
     */
    static void openEditor(Minecraft minecraft, boolean pickProject, boolean toMonitor) {
        openingToMonitor = toMonitor;
        EditorSession session = current;
        if (!pickProject && session != null && session.state() != EditorSession.State.ENDED) {
            show(minecraft, session);
            return;
        }
        Path godot = godotExecutable();
        if (godot == null || !Files.isRegularFile(godot)) {
            showSetup(minecraft, godot == null ? Component.translatable("gdinmc.setup.no_godot")
                    : Component.translatable("gdinmc.setup.not_found", godot.toString()));
        } else if (godot.equals(checkedGodot)) {
            afterGodotCheck(minecraft, godot, checkedVersion);
        } else {
            // Godot answers --version in a fraction of a second, but a first start of a new download can take longer.
            long started = System.nanoTime();
            CompletableFuture.supplyAsync(() -> version(godot), Util.ioPool()).thenAcceptAsync(version -> {
                LOGGER.info("{} reported Godot version {} in {} ms", godot, version, (System.nanoTime() - started) / 1_000_000);
                checkedGodot = godot;
                checkedVersion = version;
                afterGodotCheck(minecraft, godot, version);
            }, minecraft).exceptionally(e -> {
                LOGGER.error("Could not open the project list", e);
                return null;
            });
        }
    }

    /** Focus ended. Unless its editor is quitting for the switch, the player turned the switch down, for example at Godot's save prompt. */
    static void focusClosed(EditorSession session) {
        if (session == current && session.state() != EditorSession.State.ENDED) {
            pendingProject = null;
        }
    }

    private static void afterGodotCheck(Minecraft minecraft, Path godot, @Nullable GodotVersion version) {
        if (version == null) {
            showSetup(minecraft, Component.translatable("gdinmc.setup.not_godot", godot.toString()));
        } else if (!version.isSupported()) {
            showSetup(minecraft, Component.translatable("gdinmc.setup.too_old", version.toString()));
        } else {
            minecraft.setScreen(new ProjectPickerScreen(projects(godot), project -> openProject(minecraft, godot, project)));
        }
    }

    private static void openProject(Minecraft minecraft, Path godot, Project project) {
        EditorSession session = current;
        if (session == null || session.state() == EditorSession.State.ENDED) {
            startWithBridge(minecraft, godot, project);
            return;
        }
        if (!project.path().equals(session.project())) {
            // The next project starts once this editor has quit. Focus shows Godot's save prompt meanwhile.
            pendingProject = project;
            session.requestQuit();
        }
        show(minecraft, session);
    }

    /** The only change GDinMC makes to a project, so the player agrees to it once per project. */
    private static void startWithBridge(Minecraft minecraft, Path godot, Project project) {
        if (BridgeInstaller.isInstalled(project.path())) {
            start(minecraft, godot, project.path());
            return;
        }
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) {
                start(minecraft, godot, project.path());
            } else {
                minecraft.setScreen(null);
            }
        }, Component.translatable("gdinmc.install.title", project.name()), Component.translatable("gdinmc.install.message"),
                Component.translatable("gdinmc.install.yes"), CommonComponents.GUI_CANCEL));
    }

    private static void start(Minecraft minecraft, Path godot, Path project) {
        String newerBridge;
        try {
            // Also brings an older copy up to date, so the two sides speak the same protocol.
            newerBridge = BridgeInstaller.install(bridgeSource(), project);
        } catch (IOException | RuntimeException e) {
            LOGGER.error("The GDinMC Bridge could not be added to {}", project, e);
            minecraft.setScreen(null);
            minecraft.gui.getChat().addMessage(Component.translatable("gdinmc.message.install_failed", String.valueOf(e.getMessage())));
            return;
        }
        if (newerBridge != null) {
            String modVersion = ModList.get().getModContainerById(ModIdentity.MOD_ID)
                    .map(container -> container.getModInfo().getVersion().toString()).orElse("?");
            minecraft.gui.getChat().addMessage(Component.translatable("gdinmc.message.bridge_newer", newerBridge, modVersion));
        }
        try {
            current = EditorSession.start(godot, project, minecraft.gameDirectory.toPath().resolve("gdinmc").resolve("godot.log"), TEST_RUN,
                    SharedPictures.gamesDrawWithD3D12());
        } catch (IOException e) {
            LOGGER.error("Godot could not start", e);
            minecraft.setScreen(null);
            minecraft.gui.getChat().addMessage(Component.translatable("gdinmc.message.start_failed", e.getMessage()));
            return;
        }
        show(minecraft, current);
    }

    /** The world with the Editor Monitor out when the player opened the editor with H, otherwise Focus on the monitor. */
    private static void show(Minecraft minecraft, EditorSession session) {
        if (openingToMonitor) {
            openingToMonitor = false;
            EditorMonitor.show(minecraft);
            minecraft.setScreen(null);
            return;
        }
        if (!EditorMonitor.isOut()) {
            EditorMonitor.show(minecraft);
        }
        // Focus on a monitor a game hid shows it again, as it was before the Play.
        GamePlay.showMonitor();
        minecraft.setScreen(new MonitorFocusScreen(session));
    }

    /**
     * A new editor's window takes focus while it starts, and Minecraft pauses when it loses focus with no screen open. Focus
     * keeps that pause away. With the Editor Monitor out and no screen open, the pause waits until Minecraft has taken focus back.
     */
    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening event) {
        if (event.getNewScreen() instanceof PauseScreen && !Minecraft.getInstance().isWindowActive() && running()
                && focusTakenBackFrom != current) {
            event.setCanceled(true);
        }
    }

    private static void showSetup(Minecraft minecraft, Component reason) {
        minecraft.setScreen(new ConfirmScreen(openConfig -> {
            minecraft.setScreen(null);
            if (openConfig) {
                ModList.get().getModContainerById(ModIdentity.MOD_ID).ifPresent(container -> container
                        .getCustomExtension(IConfigScreenFactory.class)
                        .ifPresent(factory -> minecraft.setScreen(factory.createScreen(container, null))));
            }
        }, Component.translatable("gdinmc.setup.title"), reason, Component.translatable("gdinmc.setup.open_config"),
                CommonComponents.GUI_CANCEL));
    }

    private static @Nullable Path godotExecutable() {
        String configured = ClientConfig.GODOT_EXECUTABLE.get();
        try {
            return configured.isBlank() ? null : Path.of(configured);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static @Nullable GodotVersion version(Path godot) {
        try {
            return GodotVersion.of(godot);
        } catch (IOException e) {
            LOGGER.warn("Could not run {} --version", godot, e);
            return null;
        }
    }

    private static List<Project> projects(Path godot) {
        Path listFile = GodotProjects.listFile(godot);
        try {
            return GodotProjects.read(listFile);
        } catch (IOException e) {
            LOGGER.warn("Could not read Godot's project list {}", listFile, e);
            return List.of();
        }
    }

    /** The mod's own copy of the Bridge, inside its jar. */
    private static Path bridgeSource() {
        return ModList.get().getModFileById(ModIdentity.MOD_ID).getFile().findResource(BridgeInstaller.BRIDGE_FOLDER);
    }

    /** The pool {@code session}'s editor shares its pictures through. A new session's frees the last one's. Render thread only. */
    static SharedPictures<Messages.FrameShared> share(EditorSession session) {
        if (sharedBy != session) {
            freeShare();
            share = SharedPictures.editor();
            sharedBy = session;
        }
        return share;
    }

    /** Frees the editor's pool, once its session ended. Render thread only. */
    static void freeShare() {
        if (share != null) {
            share.free(sharedBy);
            share = null;
            sharedBy = null;
        }
    }

    /** For the client test run: the editor's pool, or null. */
    static @Nullable SharedPictures<Messages.FrameShared> share() {
        return share;
    }

    static EditorTexture texture(Minecraft minecraft) {
        if (texture == null) {
            texture = new EditorTexture();
            minecraft.getTextureManager().register(EditorTexture.ID, texture);
        }
        return texture;
    }
}
