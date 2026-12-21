package io.github.nimsolated.gdinmc.editor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/** Reads and edits a project.godot as text. Edits change only the lines they must, so the player's file stays as Godot wrote it. */
public final class ProjectGodotFile {

    public static final String BRIDGE_PLUGIN = "res://addons/gdinmc_bridge/plugin.cfg";
    private static final String BRIDGE_FOLDER = "res://addons/gdinmc_bridge/";
    private static final String PLUGINS_SECTION = "[editor_plugins]";
    private static final String AUTOLOAD_SECTION = "[autoload]";
    private static final String ENABLED = "enabled=";
    private static final String NAME = "config/name=";
    private static final String RENDERING_METHOD = "renderer/rendering_method=";

    private ProjectGodotFile() {
    }

    /** The project's name from its [application] section, or null. */
    static @Nullable String name(String text) {
        return value(text, "[application]", NAME);
    }

    /** The project's rendering method on desktop, such as forward_plus or gl_compatibility. Godot's default is forward_plus. */
    static String renderingMethod(String text) {
        String method = value(text, "[rendering]", RENDERING_METHOD);
        return method == null ? "forward_plus" : method;
    }

    private static @Nullable String value(String text, String wantedSection, String key) {
        String section = "";
        for (String line : text.split("\\R")) {
            String trimmed = line.strip();
            if (trimmed.startsWith("[")) {
                section = trimmed;
            } else if (section.equals(wantedSection) && trimmed.startsWith(key)) {
                return unquote(trimmed.substring(key.length()));
            }
        }
        return null;
    }

    /** The text with {@code plugin} enabled in [editor_plugins], or the same text when it already is. */
    public static String withPluginEnabled(String text, String plugin) {
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        String quoted = "\"" + plugin + "\"";
        List<String> lines = new ArrayList<>(Arrays.asList(text.split("\\R", -1)));
        int header = -1;
        for (int i = 0; i < lines.size(); i++) {
            String trimmed = lines.get(i).strip();
            if (trimmed.equals(PLUGINS_SECTION)) {
                header = i;
            } else if (header >= 0 && trimmed.startsWith("[")) {
                break;
            } else if (header >= 0 && trimmed.startsWith(ENABLED)) {
                if (trimmed.contains(quoted)) {
                    return text;
                }
                int close = trimmed.lastIndexOf(')');
                if (close < 0) {
                    throw new IllegalArgumentException("project.godot has an [editor_plugins] list GDinMC cannot read: " + trimmed);
                }
                boolean empty = trimmed.charAt(close - 1) == '(';
                lines.set(i, trimmed.substring(0, close) + (empty ? "" : ", ") + quoted + trimmed.substring(close));
                return String.join(newline, lines);
            }
        }
        String enabled = ENABLED + "PackedStringArray(" + quoted + ")";
        if (header >= 0) {
            lines.add(header + 1, enabled);
            return String.join(newline, lines);
        }
        String ending = text.isEmpty() || text.endsWith("\n") ? "" : newline;
        return text + ending + newline + PLUGINS_SECTION + newline + newline + enabled + newline;
    }

    /**
     * The text without autoloads from the Bridge's folder, or the same text when it has none. The Bridge adds its game autoload on
     * Play and takes it away on Stop, so one is left only when Minecraft or Godot was killed during a game. A section left empty goes.
     */
    public static String withoutBridgeAutoload(String text) {
        String newline = text.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(Arrays.asList(text.split("\\R", -1)));
        int header = lines.stream().map(String::strip).toList().indexOf(AUTOLOAD_SECTION);
        if (header < 0) {
            return text;
        }
        int end = header + 1;
        while (end < lines.size() && !lines.get(end).strip().startsWith("[")) {
            end++;
        }
        boolean removed = false;
        boolean othersLeft = false;
        for (int i = end - 1; i > header; i--) {
            String trimmed = lines.get(i).strip();
            String value = unquote(trimmed.substring(trimmed.indexOf('=') + 1));
            if (value.startsWith("*" + BRIDGE_FOLDER) || value.startsWith(BRIDGE_FOLDER)) {
                lines.remove(i);
                end--;
                removed = true;
            } else if (!trimmed.isEmpty()) {
                othersLeft = true;
            }
        }
        if (!removed) {
            return text;
        }
        if (!othersLeft) {
            lines.subList(header, end).clear();
        }
        String stripped = String.join(newline, lines);
        // A last section takes the file's final newline with it.
        return text.endsWith("\n") && !stripped.endsWith("\n") ? stripped + newline : stripped;
    }

    /** A Godot string value: quoted, with \" and \\ escaped. */
    private static String unquote(String value) {
        if (value.length() < 2 || !value.startsWith("\"") || !value.endsWith("\"")) {
            return value;
        }
        StringBuilder text = new StringBuilder();
        for (int i = 1; i < value.length() - 1; i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length() - 1) {
                c = value.charAt(++i);
            }
            text.append(c);
        }
        return text.toString();
    }
}
