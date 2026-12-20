package io.github.nimsolated.gdinmc.writing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Paths on fixture classes that stand in for Minecraft's: what they reach, what they change, and every refusal. */
class ObjectPathsTest {

    private static final UUID ROSIE = new UUID(0, 7);
    /** The fixtures are this test's own classes, as a mod's own classes are another mod's, except {@link Outside}. */
    private static final PathRules RULES = new PathRules(type -> type.getName().startsWith(ObjectPathsTest.class.getName())
            && type != Outside.class, List.of(Forbidden.class));

    private final Farm farm = new Farm();
    private final ObjectPaths paths = new ObjectPaths(RULES);
    private final ObjectPaths.Roots roots = new ObjectPaths.Roots() {
        @Override
        public Object named(String name) {
            return name.equals("farm") ? farm : null;
        }

        @Override
        public Object entity(UUID id) {
            return farm.pigs.stream().filter(pig -> pig.id.equals(id)).findFirst().orElse(null);
        }
    };

    @Test
    void readingReachesPrivateFieldsMethodsWithNoParametersIndexesAndStatics() throws ObjectPaths.Refused {
        assertEquals("Hamlet", read("farm.pigs[1].name"));
        assertEquals(7.5f, read("farm.first().getHealth()"));
        assertEquals(6, read("farm.fences[2]"));
        assertEquals("Rosie", read("farm.byName[\"Rosie\"].name"));
        assertEquals(1, read("farm.byNumber[1].fences[0]"));
        assertEquals(3, read("static(\"" + Farm.class.getName() + "\").visits"));
        assertEquals("Rosie", read("entity(\"" + ROSIE + "\").name"));
        assertEquals(Farm.class.getName(), read("static(\"" + Farm.class.getName() + "\")"));
        assertNull(read("farm.byName[\"Nobody\"]"));
    }

    @Test
    void writingCallsOverloadsByTheirArgumentsWithNestedPathsAndEnums() throws ObjectPaths.Refused {
        assertEquals("Hello Ann", write("farm.greet(\"Ann\")"));
        assertEquals("Hi 3 times", write("farm.greet(3)"));
        assertEquals("Hello pig Rosie", write("farm.greet(farm.pigs[0])"));
        assertEquals(true, write("farm.setWeather(\"RAIN\")"));
        assertEquals(Weather.RAIN, farm.weather);
        assertEquals(2.25, write("farm.half(4.5)"));
        assertEquals(-12_000_000_000L, write("farm.big(-12000000000)"));
        assertEquals("a\"b\nc\u00e9", write("farm.echo(\"a\\\"b\\nc\\u00e9\")"));
        assertNull(write("farm.ring()"));
        assertEquals(1, farm.rings);
        // A parameter of any object, as a generic option's set takes, gets an int for a whole number.
        write("farm.store(42)");
        assertInstanceOf(Integer.class, farm.stored);
    }

    @Test
    void aListLetsOnlyItsMembersRunByTheClassThatDeclaresThem() throws ObjectPaths.Refused {
        String pig = Pig.class.getName() + "#";
        Set<String> listed = Set.of(Farm.class.getName() + "#pigs", pig + "name", pig + "getHealth", pig + "health");
        assertEquals("Hamlet", paths.get("farm.pigs[1].name", roots, true, listed));
        assertRefused(Actions.PERMISSION, () -> paths.get("farm.first().getHealth()", roots, true, listed));
        assertRefused(Actions.PERMISSION, () -> paths.get("farm.pigs[0].id", roots, true, listed));
        paths.set("farm.pigs[0].health = 2", roots, true, listed);
        assertEquals(2f, farm.pigs.get(0).getHealth());
        assertRefused(Actions.PERMISSION, () -> paths.set("farm.rings = 5", roots, true, listed));
        // The list holds only while its path runs.
        assertEquals(2f, read("farm.first().getHealth()"));
    }

    @Test
    void aSetChangesAFieldToItsTypeAndNeverAFinalOne() throws ObjectPaths.Refused {
        paths.set("farm.rings = 5", roots, true);
        paths.set("farm.weather = \"RAIN\"", roots, true);
        paths.set("farm.pigs[0].health = 2", roots, true);
        paths.set("static(\"" + Farm.class.getName() + "\").visits = 9", roots, true);
        assertEquals(5, farm.rings);
        assertEquals(Weather.RAIN, farm.weather);
        assertEquals(2f, farm.pigs.get(0).getHealth());
        assertEquals(9, Farm.visits);
        Farm.visits = 3;
        assertRefused(Actions.INVALID, () -> paths.set("farm.pigs[0].id = null", roots, true));
        assertRefused(Actions.INVALID, () -> paths.set("farm.rings = \"five\"", roots, true));
        assertRefused(Actions.INVALID, () -> paths.set("farm.first() = 1", roots, true));
        assertRefused(Actions.PERMISSION, () -> paths.set("farm.rings = 5", roots, false));
    }

    @Test
    void readingRunsNoMethodWithParametersOrWithoutAValue() {
        assertRefused(Actions.PERMISSION, () -> read("farm.greet(\"Ann\")"));
        assertRefused(Actions.PERMISSION, () -> read("farm.ring()"));
        assertEquals(0, farm.rings);
    }

    @Test
    void noStepOutsideThePackageRuleRuns() {
        assertRefused(Actions.PERMISSION, () -> write("farm.outside.touch()"));
        assertFalse(farm.outside.touched);
        assertRefused(Actions.PERMISSION, () -> write("farm.pigs[0].name.length()"));
        assertRefused(Actions.PERMISSION, () -> write("farm.getClass()"));
        assertRefused(Actions.PERMISSION, () -> write("static(\"java.lang.Runtime\").getRuntime()"));
        assertRefused(Actions.PERMISSION, () -> write("static(\"net.minecraft.client.User\")"));
        assertRefused(Actions.PERMISSION, () -> write("static(\"org.junit.jupiter.api.Test\")"));
        assertRefused(Actions.PERMISSION, () -> write("farm.forbidden"));
        assertRefused(Actions.PERMISSION, () -> write("farm.forbiddenLater().toString()"));
    }

    @Test
    void whatIsNotThereIsNotFound() {
        assertRefused(Actions.NOT_FOUND, () -> read("farm.goats"));
        assertRefused(Actions.NOT_FOUND, () -> write("farm.greet(1, 2)"));
        assertRefused(Actions.NOT_FOUND, () -> read("barn.doors"));
        assertRefused(Actions.NOT_FOUND, () -> read("farm.pigs[2]"));
        assertRefused(Actions.NOT_FOUND, () -> read("entity(\"" + new UUID(0, 8) + "\")"));
        assertRefused(Actions.NOT_FOUND, () -> read("static(\"net.minecraft.NoSuchClass\")"));
    }

    @Test
    void textThatIsNoPathAThrownExceptionAndANullStepAreInvalid() {
        assertRefused(Actions.INVALID, () -> read("farm."));
        assertRefused(Actions.INVALID, () -> read("farm.pigs[0"));
        assertRefused(Actions.INVALID, () -> read("farm.rings extra"));
        assertRefused(Actions.INVALID, () -> read("entity(\"not a uuid\")"));
        assertRefused(Actions.INVALID, () -> read("farm(1)"));
        assertRefused(Actions.INVALID, () -> read("farm.pigs[\"one\"]"));
        assertRefused(Actions.INVALID, () -> read("farm.empty.name"));
        assertRefused(Actions.INVALID, () -> write("farm.greet(" + "farm.echo(".repeat(Actions.MAX_NESTING + 1) + "\"x\"" + ")".repeat(
                Actions.MAX_NESTING + 2)));
        ObjectPaths.Refused thrown = assertThrows(ObjectPaths.Refused.class, () -> write("farm.explode()"));
        assertEquals(Actions.INVALID, thrown.code());
        assertTrue(thrown.getMessage().contains("Boom"), thrown.getMessage());
    }

    @Test
    void aTextParsedForAReadIsNeverTakenForASetNorTheOtherWayAndAFullCacheStartsOver() throws ObjectPaths.Refused {
        assertEquals(0, read("farm.rings"));
        assertRefused(Actions.INVALID, () -> paths.set("farm.rings", roots, true));
        paths.set("farm.rings = 4", roots, true);
        assertRefused(Actions.INVALID, () -> read("farm.rings = 4"));
        for (int i = 0; i <= ObjectPaths.MAX_PARSED; i++) {
            assertEquals((long) i, write("farm.big(" + i + ")"));
        }
        assertEquals(4, read("farm.rings"));
    }

    private Object read(String path) throws ObjectPaths.Refused {
        return paths.get(path, roots, false);
    }

    private Object write(String path) throws ObjectPaths.Refused {
        return paths.get(path, roots, true);
    }

    private static void assertRefused(int code, PathRun run) {
        ObjectPaths.Refused refused = assertThrows(ObjectPaths.Refused.class, run::run);
        assertEquals(code, refused.code(), refused.getMessage());
    }

    private interface PathRun {
        void run() throws ObjectPaths.Refused;
    }

    enum Weather {
        CLEAR, RAIN
    }

    static final class Pig {
        private final String name;
        private float health;
        final UUID id;
        final int[] fences = {1, 2, 3};

        Pig(String name, float health, UUID id) {
            this.name = name;
            this.health = health;
            this.id = id;
        }

        float getHealth() {
            return health;
        }
    }

    static final class Farm {
        private static int visits = 3;
        private final List<Pig> pigs = new ArrayList<>(List.of(new Pig("Rosie", 7.5f, ROSIE), new Pig("Hamlet", 10, new UUID(0, 9))));
        private final Map<String, Pig> byName = new LinkedHashMap<>();
        private final Map<Integer, Pig> byNumber = new LinkedHashMap<>();
        private final int[] fences = {4, 5, 6};
        private final Outside outside = new Outside();
        private final Forbidden forbidden = new Forbidden();
        private Pig empty;
        private Weather weather = Weather.CLEAR;
        private int rings;
        private Object stored;

        Farm() {
            byName.put("Rosie", pigs.get(0));
            byNumber.put(1, pigs.get(1));
        }

        Pig first() {
            return pigs.get(0);
        }

        String greet(String name) {
            return "Hello " + name;
        }

        String greet(int times) {
            return "Hi " + times + " times";
        }

        String greet(Pig pig) {
            return "Hello pig " + pig.name;
        }

        boolean setWeather(Weather weather) {
            this.weather = weather;
            return true;
        }

        double half(double value) {
            return value / 2;
        }

        long big(long value) {
            return value;
        }

        String echo(String text) {
            return text;
        }

        void ring() {
            rings++;
        }

        void store(Object value) {
            stored = value;
        }

        Object forbiddenLater() {
            return forbidden;
        }

        void explode() {
            throw new IllegalStateException("Boom");
        }
    }

    /** A class out of the rules' reach, as a library's is. */
    static final class Outside {
        boolean touched;

        void touch() {
            touched = true;
        }
    }

    /** A class whose objects end a path, as a MinecraftServer does on the client. */
    static final class Forbidden {
    }
}
