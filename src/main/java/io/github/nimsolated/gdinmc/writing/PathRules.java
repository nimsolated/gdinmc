package io.github.nimsolated.gdinmc.writing;

import java.util.List;
import java.util.function.Predicate;

/**
 * What an object path may reach (ADR 0010), on every side and with no option to lift it. Each step's member must be declared in
 * Minecraft's, Blaze3D's, Mojang's math or NeoForge's packages, or in another mod's own classes; never in Java's own packages, in
 * authlib or in the session class, so no path reaches the PC, reflection itself or the session token. A value of a refused class
 * ends the path too, as a {@code MinecraftServer} does on the client, where the server's objects belong to another thread. Plain Java,
 * so the unit tests run it without the game.
 */
public final class PathRules {

    /** [P] What players' games may do with paths on one side: nothing, read values, or read and change them. */
    public enum Mode {
        NONE, READ, READ_WRITE
    }

    private static final String[] ALLOWED_PACKAGES = {"net.minecraft.", "com.mojang.blaze3d.", "com.mojang.math.", "net.neoforged."};
    private static final String[] DENIED_PACKAGES = {"java.", "javax.", "jdk.", "sun.", "com.sun.", "com.mojang.authlib."};
    /** The client's session, which holds the access token. */
    private static final String SESSION_CLASS = "net.minecraft.client.User";

    private final Predicate<Class<?>> modClass;
    private final List<Class<?>> refusedValues;

    /**
     * Rules where {@code modClass} says which classes are another mod's own, and a value of any of {@code refusedValues}' classes
     * ends a path.
     */
    public PathRules(Predicate<Class<?>> modClass, List<Class<?>> refusedValues) {
        this.modClass = modClass;
        this.refusedValues = List.copyOf(refusedValues);
    }

    /** Whether a path may use a member declared in {@code declaring}. */
    public boolean reaches(Class<?> declaring) {
        String name = declaring.getName();
        return !denied(name) && (allowed(name) || modClass.test(declaring));
    }

    /** Whether the class named {@code name} is out of reach before it is even loaded, as {@code static("...")} names it. */
    public static boolean denied(String name) {
        for (String denied : DENIED_PACKAGES) {
            if (name.startsWith(denied)) {
                return true;
            }
        }
        return name.equals(SESSION_CLASS) || name.startsWith(SESSION_CLASS + "$");
    }

    /** Whether a step that gives {@code value} ends the path. */
    public boolean refuses(Object value) {
        for (Class<?> refused : refusedValues) {
            if (refused.isInstance(value)) {
                return true;
            }
        }
        return false;
    }

    private static boolean allowed(String name) {
        for (String allowed : ALLOWED_PACKAGES) {
            if (name.startsWith(allowed)) {
                return true;
            }
        }
        return false;
    }
}
