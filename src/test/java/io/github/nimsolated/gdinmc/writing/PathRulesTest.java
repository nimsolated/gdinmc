package io.github.nimsolated.gdinmc.writing;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The package rule by class name and by mod, and the values that end a path. */
class PathRulesTest {

    @Test
    void javaAuthlibAndTheSessionAreDeniedByNameButNotTheirNeighbours() {
        for (String name : List.of("java.lang.Runtime", "javax.script.ScriptEngine", "jdk.internal.misc.Unsafe", "sun.misc.Unsafe",
                "com.sun.jna.Native", "com.mojang.authlib.minecraft.MinecraftSessionService", "net.minecraft.client.User",
                "net.minecraft.client.User$Type")) {
            assertTrue(PathRules.denied(name), name);
        }
        assertFalse(PathRules.denied("net.minecraft.client.UserData"));
        assertFalse(PathRules.denied("net.minecraft.client.Minecraft"));
    }

    @Test
    void aModsClassIsReachedUnlessItsPackageIsDenied() {
        PathRules everyClassAMods = new PathRules(type -> true, List.of());
        PathRules noMods = new PathRules(type -> false, List.of());
        assertTrue(everyClassAMods.reaches(PathRulesTest.class));
        assertFalse(noMods.reaches(PathRulesTest.class));
        assertFalse(everyClassAMods.reaches(String.class));
    }

    @Test
    void aValueOfARefusedClassOrItsSubclassEndsAPath() {
        PathRules rules = new PathRules(type -> true, List.of(List.class));
        assertTrue(rules.refuses(new ArrayList<>()));
        assertFalse(rules.refuses("text"));
    }
}
