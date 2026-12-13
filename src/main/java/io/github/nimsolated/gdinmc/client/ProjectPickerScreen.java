package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.editor.GodotProjects.Project;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/** Godot's own project list, to pick the project the editor opens. A project whose folder is gone shows as not found. */
final class ProjectPickerScreen extends Screen {

    private static final int LIST_TOP = 32;
    private static final int LIST_BOTTOM_MARGIN = 36;
    private static final int ROW_HEIGHT = 26;
    private static final int ROW_WIDTH = 320;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int GREY = 0xFF808080;
    private static final String ELLIPSIS = "...";

    private final List<Project> projects;
    private final Consumer<Project> onOpen;
    private final long doubleClickMillis = SystemDoubleClick.millis();
    private @Nullable ProjectList projectList;
    private @Nullable Button openButton;

    ProjectPickerScreen(List<Project> projects, Consumer<Project> onOpen) {
        super(Component.translatable("gdinmc.picker.title"));
        this.projects = projects;
        this.onOpen = onOpen;
    }

    @Override
    protected void init() {
        projectList = addRenderableWidget(new ProjectList());
        openButton = addRenderableWidget(Button.builder(Component.translatable("gdinmc.picker.open"), button -> openSelected())
                .bounds(width / 2 - 154, height - 28, 150, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose()).bounds(width / 2 + 4, height - 28, 150, 20).build());
        updateOpenButton();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 12, WHITE);
        if (projects.isEmpty()) {
            graphics.drawCenteredString(font, Component.translatable("gdinmc.picker.empty"), width / 2, height / 2, GREY);
        }
    }

    /** What clicking the project and then Open does. For the client test run. */
    void open(Path project) {
        if (projectList != null) {
            projectList.children().stream().filter(entry -> entry.project.path().equals(project)).findFirst().ifPresent(projectList::setSelected);
        }
        openSelected();
    }

    private void openSelected() {
        ProjectEntry selected = projectList == null ? null : projectList.getSelected();
        if (selected != null && selected.project.found()) {
            onOpen.accept(selected.project);
        }
    }

    private void updateOpenButton() {
        if (openButton != null) {
            ProjectEntry selected = projectList == null ? null : projectList.getSelected();
            openButton.active = selected != null && selected.project.found();
        }
    }

    private final class ProjectList extends ObjectSelectionList<ProjectEntry> {

        ProjectList() {
            super(ProjectPickerScreen.this.minecraft, ProjectPickerScreen.this.width,
                    ProjectPickerScreen.this.height - LIST_TOP - LIST_BOTTOM_MARGIN, LIST_TOP, ROW_HEIGHT);
            projects.forEach(project -> addEntry(new ProjectEntry(project)));
        }

        @Override
        public void setSelected(@Nullable ProjectEntry entry) {
            super.setSelected(entry);
            updateOpenButton();
        }

        @Override
        public int getRowWidth() {
            return ROW_WIDTH;
        }
    }

    private final class ProjectEntry extends ObjectSelectionList.Entry<ProjectEntry> {

        private final Project project;
        private long lastClick;

        ProjectEntry(Project project) {
            this.project = project;
        }

        @Override
        public void render(GuiGraphics graphics, int index, int top, int left, int rowWidth, int rowHeight, int mouseX, int mouseY,
                boolean hovering, float partialTick) {
            Component name = project.found() ? Component.literal(project.name())
                    : Component.translatable("gdinmc.picker.not_found", project.name());
            graphics.drawString(font, name, left + 3, top + 2, project.found() ? WHITE : GREY);
            graphics.drawString(font, pathThatFits(project.path().toString(), rowWidth - 6), left + 3, top + 13, GREY);
        }

        /** Projects mostly share the start of their path, so a long one keeps its end. */
        private String pathThatFits(String path, int width) {
            if (font.width(path) <= width) {
                return path;
            }
            return ELLIPSIS + font.plainSubstrByWidth(path, width - font.width(ELLIPSIS), true);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (projectList != null) {
                projectList.setSelected(this);
            }
            long now = Util.getMillis();
            if (now - lastClick < doubleClickMillis) {
                openSelected();
            }
            lastClick = now;
            return true;
        }

        @Override
        public Component getNarration() {
            return Component.translatable("narrator.select", project.name());
        }
    }
}
