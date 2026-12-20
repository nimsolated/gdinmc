package io.github.nimsolated.gdinmc.writing;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Object paths (ADR 0010): any value of Minecraft, read or changed by reflection, by Mojang names. A path is a root and steps, such
 * as {@code minecraft.options.fov().set(42)}. A root is a name the side gives, such as {@code minecraft} or {@code player}, or
 * {@code entity("<uuid>")}, or {@code static("<class name>")} for a class's static members. A step is {@code .field},
 * {@code .method(arguments)} or {@code [index]} on a list, array or map. An argument is a whole number, a decimal, {@code true},
 * {@code false}, {@code null}, a quoted text with JSON's escapes, or another path. A set is a path to a field, {@code =} and an
 * argument. Every member must pass {@link PathRules}. Read only, a path runs only fields and methods with no parameters that give a
 * value. One instance per side, on that side's thread. Plain Java, so the unit tests run it without the game.
 */
public final class ObjectPaths {

    /** [P] The most parsed paths kept. Past it the cache starts over. */
    static final int MAX_PARSED = 256;
    private static final String READ_ONLY = "Reading runs only fields and methods with no parameters that give a value";
    /** A value that does not fit a parameter or field. */
    private static final Object NO_FIT = new Object();
    private static final Node[] NO_ARGUMENTS = {};
    private static final ClassValue<Members> MEMBERS = new ClassValue<>() {
        @Override
        protected Members computeValue(Class<?> type) {
            return new Members(type);
        }
    };

    /** Where a path's roots come from on one side. */
    public interface Roots {
        /** The object named {@code name}, such as {@code minecraft} or {@code player}, or null when this side has none. */
        @Nullable Object named(String name);

        /** The entity with {@code id} that the path may reach, or null. */
        @Nullable Object entity(UUID id);
    }

    /** A path this side does not run, with the result code to answer and why. */
    public static final class Refused extends Exception {
        private static final long serialVersionUID = 1L;
        private final int code;

        Refused(int code, String why) {
            super(why, null, false, false);
            this.code = code;
        }

        public int code() {
            return code;
        }
    }

    private final PathRules rules;
    private final Map<String, Node> parsed = new HashMap<>();
    /** While a path runs: the only members its steps may use, each as {@code class#member}, or null for any. */
    private @Nullable Set<String> listed;

    public ObjectPaths(PathRules rules) {
        this.rules = rules;
    }

    /** The value at {@code path}. {@code writes} lets it call methods with arguments and those that give nothing. */
    public @Nullable Object get(String path, Roots roots, boolean writes) throws Refused {
        return get(path, roots, writes, null);
    }

    /**
     * {@link #get(String, Roots, boolean)}, where each step's member must be on {@code listed} as {@code class#member}, by the binary
     * name of the class that declares it, unless {@code listed} is null. Every overload of a listed method name passes.
     */
    public @Nullable Object get(String path, Roots roots, boolean writes, @Nullable Set<String> listed) throws Refused {
        this.listed = listed;
        try {
            PathNode node = (PathNode) parse(path, false);
            Object value = walk(node, node.steps().length, roots, writes);
            return value instanceof Statics statics ? statics.type().getName() : value;
        } catch (RuntimeException | LinkageError e) {
            throw new Refused(Actions.INVALID, e.toString());
        } finally {
            this.listed = null;
        }
    }

    /** Sets the field at the end of {@code assignment}, a path, {@code =} and its new value. Only with {@code writes}. */
    public void set(String assignment, Roots roots, boolean writes) throws Refused {
        set(assignment, roots, writes, null);
    }

    /** {@link #set(String, Roots, boolean)} with {@link #get(String, Roots, boolean, Set)}'s {@code listed}. */
    public void set(String assignment, Roots roots, boolean writes, @Nullable Set<String> listed) throws Refused {
        if (!writes) {
            throw new Refused(Actions.PERMISSION, READ_ONLY);
        }
        this.listed = listed;
        try {
            Assign assign = (Assign) parse(assignment, true);
            PathNode target = assign.target();
            Object owner = walk(target, target.steps().length - 1, roots, true);
            Field field = field(owner, ((FieldStep) target.steps()[target.steps().length - 1]).name());
            if (Modifier.isFinal(field.getModifiers())) {
                throw new Refused(Actions.INVALID, field + " is final");
            }
            Object value = fit(evaluate(assign.value(), roots, true), field.getType());
            if (value == NO_FIT) {
                throw new Refused(Actions.INVALID, field + " takes no such value");
            }
            open(field);
            field.set(owner instanceof Statics ? null : owner, value);
        } catch (IllegalAccessException | RuntimeException | LinkageError e) {
            throw new Refused(Actions.INVALID, e.toString());
        } finally {
            this.listed = null;
        }
    }

    /** Forgets the parsed paths, at the end of a Play or a server. */
    public void clear() {
        parsed.clear();
    }

    private Node parse(String text, boolean assignment) throws Refused {
        Node node = parsed.get(text);
        if (node != null && node instanceof Assign == assignment) {
            return node;
        }
        node = new Parser(text).whole(assignment);
        if (parsed.size() >= MAX_PARSED) {
            parsed.clear();
        }
        parsed.put(text, node);
        return node;
    }

    private @Nullable Object evaluate(Node node, Roots roots, boolean writes) throws Refused {
        return node instanceof Literal literal ? literal.value() : walk((PathNode) node, ((PathNode) node).steps().length, roots, writes);
    }

    /** The value of {@code path}'s root and its first {@code steps} steps. */
    private @Nullable Object walk(PathNode path, int steps, Roots roots, boolean writes) throws Refused {
        Object value = root(path, roots, writes);
        for (int i = 0; i < steps; i++) {
            Step step = path.steps()[i];
            if (value == null) {
                throw new Refused(Actions.INVALID, "Null before step %d, %s".formatted(i + 1, step));
            }
            value = switch (step) {
                case FieldStep fieldStep -> read(value, fieldStep.name());
                case CallStep callStep -> call(value, callStep, roots, writes);
                case IndexStep indexStep -> index(value, evaluate(indexStep.index(), roots, writes));
            };
            if (value != null && rules.refuses(value)) {
                throw new Refused(Actions.PERMISSION, "Step %d gives %s, which paths may not reach on this side".formatted(i + 1,
                        value.getClass().getName()));
            }
        }
        return value;
    }

    private Object root(PathNode path, Roots roots, boolean writes) throws Refused {
        String name = path.root();
        Node[] arguments = path.rootArguments();
        if (!name.equals("entity") && !name.equals("static")) {
            Object value = arguments.length == 0 ? roots.named(name) : null;
            if (value == null) {
                throw new Refused(arguments.length == 0 ? Actions.NOT_FOUND : Actions.INVALID, "No root " + name + " here");
            }
            return value;
        }
        if (arguments.length != 1 || !(evaluate(arguments[0], roots, writes) instanceof String text)) {
            throw new Refused(Actions.INVALID, name + " takes one text");
        }
        if (name.equals("entity")) {
            Object entity = roots.entity(UUID.fromString(text));
            if (entity == null) {
                throw new Refused(Actions.NOT_FOUND, "No entity " + text + " here");
            }
            return entity;
        }
        if (PathRules.denied(text)) {
            throw new Refused(Actions.PERMISSION, text + " is out of reach");
        }
        Class<?> type;
        try {
            type = Class.forName(text, false, ObjectPaths.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new Refused(Actions.NOT_FOUND, "No class " + text);
        }
        if (!rules.reaches(type)) {
            throw new Refused(Actions.PERMISSION, text + " is out of reach");
        }
        return new Statics(type);
    }

    private @Nullable Object read(Object owner, String name) throws Refused {
        Field field = field(owner, name);
        open(field);
        try {
            return field.get(owner instanceof Statics ? null : owner);
        } catch (IllegalAccessException e) {
            throw new Refused(Actions.PERMISSION, e.toString());
        }
    }

    private Field field(@Nullable Object owner, String name) throws Refused {
        if (owner == null) {
            throw new Refused(Actions.INVALID, "Null before ." + name);
        }
        boolean statics = owner instanceof Statics;
        Class<?> type = statics ? ((Statics) owner).type() : owner.getClass();
        Field field = (statics ? MEMBERS.get(type).staticFields : MEMBERS.get(type).fields).get(name);
        if (field == null) {
            throw new Refused(Actions.NOT_FOUND, "%s has no %sfield %s".formatted(type.getName(), statics ? "static " : "", name));
        }
        reach(field.getDeclaringClass(), name);
        return field;
    }

    private @Nullable Object call(Object owner, CallStep step, Roots roots, boolean writes) throws Refused {
        Node[] arguments = step.arguments();
        if (!writes && arguments.length > 0) {
            throw new Refused(Actions.PERMISSION, READ_ONLY);
        }
        boolean statics = owner instanceof Statics;
        Class<?> type = statics ? ((Statics) owner).type() : owner.getClass();
        Object[] values = new Object[arguments.length];
        for (int i = 0; i < arguments.length; i++) {
            values[i] = evaluate(arguments[i], roots, writes);
        }
        Method best = null;
        Object[] bestFits = null;
        int bestMisses = Integer.MAX_VALUE;
        for (Method method : MEMBERS.get(type).methods.getOrDefault(step.name(), List.of())) {
            if (method.getParameterCount() != values.length || Modifier.isStatic(method.getModifiers()) != statics) {
                continue;
            }
            Object[] fits = new Object[values.length];
            int misses = 0;
            for (int i = 0; i < values.length && misses < Integer.MAX_VALUE; i++) {
                Class<?> parameter = method.getParameterTypes()[i];
                fits[i] = fit(values[i], parameter);
                misses = fits[i] == NO_FIT ? Integer.MAX_VALUE : misses + (values[i] == null || box(parameter) == values[i].getClass() ? 0 : 1);
            }
            if (misses < bestMisses) {
                best = method;
                bestFits = fits;
                bestMisses = misses;
            }
        }
        if (best == null) {
            // Class names only: a value's own text may be what the rules keep from the game, such as a key's.
            String[] kinds = new String[values.length];
            for (int i = 0; i < values.length; i++) {
                kinds[i] = values[i] == null ? "null" : values[i].getClass().getName();
            }
            throw new Refused(Actions.NOT_FOUND, "%s has no %smethod %s that takes %s".formatted(type.getName(), statics ? "static " : "",
                    step.name(), Arrays.toString(kinds)));
        }
        reach(best.getDeclaringClass(), step.name());
        if (!writes && best.getReturnType() == void.class) {
            throw new Refused(Actions.PERMISSION, READ_ONLY);
        }
        open(best);
        try {
            return best.invoke(statics ? null : owner, bestFits);
        } catch (InvocationTargetException e) {
            throw new Refused(Actions.INVALID, best.getName() + " threw " + e.getCause());
        } catch (IllegalAccessException e) {
            throw new Refused(Actions.PERMISSION, e.toString());
        }
    }

    private static @Nullable Object index(Object owner, @Nullable Object key) throws Refused {
        if (owner instanceof Map<?, ?> map) {
            Object value = map.get(key);
            // A whole number parses as a long, and most of Minecraft's maps are keyed by ints.
            return value == null && key instanceof Long whole && whole == whole.intValue() ? map.get(whole.intValue()) : value;
        }
        boolean list = owner instanceof List<?>;
        if (!list && !owner.getClass().isArray()) {
            throw new Refused(Actions.INVALID, owner.getClass().getName() + " is not a list, array or map");
        }
        int size = list ? ((List<?>) owner).size() : Array.getLength(owner);
        if (!(key instanceof Long whole)) {
            throw new Refused(Actions.INVALID, "A list's or array's index is a whole number");
        } else if (whole < 0 || whole >= size) {
            throw new Refused(Actions.NOT_FOUND, "No index %d of %d".formatted(whole, size));
        }
        return list ? ((List<?>) owner).get(whole.intValue()) : Array.get(owner, whole.intValue());
    }

    private void reach(Class<?> declaring, String name) throws Refused {
        if (!rules.reaches(declaring)) {
            throw new Refused(Actions.PERMISSION, "%s#%s is out of reach".formatted(declaring.getName(), name));
        }
        if (listed != null && !listed.contains(declaring.getName() + "#" + name)) {
            throw new Refused(Actions.PERMISSION, "%s#%s is not on this server's serverPaths list".formatted(declaring.getName(), name));
        }
    }

    private static void open(AccessibleObject member) throws Refused {
        if (!member.trySetAccessible()) {
            throw new Refused(Actions.PERMISSION, member + " is not open to GDinMC");
        }
    }

    /** {@code value} as a {@code type}, or {@link #NO_FIT}. A whole number for a parameter of any object is an int when it fits one. */
    static @Nullable Object fit(@Nullable Object value, Class<?> type) {
        if (value == null) {
            return type.isPrimitive() ? NO_FIT : null;
        }
        Class<?> boxed = box(type);
        if (value instanceof Long whole) {
            long number = whole;
            if (boxed == Integer.class || (boxed == Object.class || boxed == Number.class) && number == (int) number) {
                return number == (int) number ? (Object) (int) number : NO_FIT;
            } else if (boxed == Short.class || boxed == Byte.class) {
                long low = boxed == Short.class ? Short.MIN_VALUE : Byte.MIN_VALUE;
                long high = boxed == Short.class ? Short.MAX_VALUE : Byte.MAX_VALUE;
                return number < low || number > high ? NO_FIT : boxed == Short.class ? (Object) (short) number : (Object) (byte) number;
            } else if (boxed == Double.class || boxed == Float.class) {
                return boxed == Double.class ? (Object) (double) number : (Object) (float) number;
            }
        } else if (value instanceof Double decimal && boxed == Float.class) {
            return decimal.floatValue();
        } else if (value instanceof String text && type.isEnum()) {
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(text)) {
                    return constant;
                }
            }
            return NO_FIT;
        } else if (value instanceof String text && boxed == Character.class) {
            return text.length() == 1 ? text.charAt(0) : NO_FIT;
        }
        return boxed.isInstance(value) ? value : NO_FIT;
    }

    private static Class<?> box(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        return type == int.class ? Integer.class : type == long.class ? Long.class : type == double.class ? Double.class
                : type == float.class ? Float.class : type == boolean.class ? Boolean.class : type == short.class ? Short.class
                : type == byte.class ? Byte.class : type == char.class ? Character.class : Void.class;
    }

    /** A class's members by name, the most derived first: what a step finds, as Java would. */
    private static final class Members {
        final Map<String, Field> fields = new HashMap<>();
        final Map<String, Field> staticFields = new HashMap<>();
        final Map<String, List<Method>> methods = new HashMap<>();

        Members(Class<?> type) {
            List<Class<?>> classes = new ArrayList<>();
            for (Class<?> each = type; each != null; each = each.getSuperclass()) {
                classes.add(each);
            }
            // Interfaces after every class, so a class's method wins over an interface's default.
            Set<Class<?>> interfaces = new LinkedHashSet<>();
            ArrayDeque<Class<?>> waiting = new ArrayDeque<>(classes);
            while (!waiting.isEmpty()) {
                for (Class<?> each : waiting.poll().getInterfaces()) {
                    if (interfaces.add(each)) {
                        waiting.add(each);
                    }
                }
            }
            classes.addAll(interfaces);
            Set<String> signatures = new HashSet<>();
            for (Class<?> each : classes) {
                try {
                    for (Field field : each.getDeclaredFields()) {
                        (Modifier.isStatic(field.getModifiers()) ? staticFields : fields).putIfAbsent(field.getName(), field);
                    }
                    for (Method method : each.getDeclaredMethods()) {
                        if (!method.isBridge() && !method.isSynthetic()
                                && signatures.add(method.getName() + Arrays.toString(method.getParameterTypes()))) {
                            methods.computeIfAbsent(method.getName(), name -> new ArrayList<>()).add(method);
                        }
                    }
                } catch (LinkageError e) {
                    // A class whose members name a class this side lacks, such as a client class on a server: its own members are left out.
                }
            }
        }
    }

    /** A class named by {@code static(...)}, whose steps reach its static members. */
    private record Statics(Class<?> type) {
    }

    private sealed interface Node permits Literal, PathNode, Assign {
    }

    private record Literal(@Nullable Object value) implements Node {
    }

    private record PathNode(String root, Node[] rootArguments, Step[] steps) implements Node {
    }

    private record Assign(PathNode target, Node value) implements Node {
    }

    private sealed interface Step permits FieldStep, CallStep, IndexStep {
    }

    private record FieldStep(String name) implements Step {
        @Override
        public String toString() {
            return "." + name;
        }
    }

    private record CallStep(String name, Node[] arguments) implements Step {
        @Override
        public String toString() {
            return "." + name + "(...)";
        }
    }

    private record IndexStep(Node index) implements Step {
        @Override
        public String toString() {
            return "[...]";
        }
    }

    /** One text's parse, which recurses into the paths in arguments, at most {@link Actions#MAX_NESTING} deep. */
    private static final class Parser {
        private final String text;
        private int at;

        Parser(String text) {
            this.text = text;
        }

        Node whole(boolean assignment) throws Refused {
            PathNode path = path(0);
            Node node = path;
            if (assignment) {
                if (path.steps().length == 0 || !(path.steps()[path.steps().length - 1] instanceof FieldStep)) {
                    throw new Refused(Actions.INVALID, "A set ends its path with a field");
                }
                expect('=');
                node = new Assign(path, argument(1));
            }
            skipSpaces();
            if (at != text.length()) {
                throw error("the end");
            }
            return node;
        }

        private PathNode path(int depth) throws Refused {
            if (depth > Actions.MAX_NESTING) {
                throw new Refused(Actions.INVALID, "A path nests deeper than " + Actions.MAX_NESTING);
            }
            skipSpaces();
            String root = name();
            Node[] rootArguments = next('(') ? arguments(depth) : NO_ARGUMENTS;
            List<Step> steps = new ArrayList<>();
            while (true) {
                if (next('.')) {
                    at++;
                    skipSpaces();
                    String name = name();
                    steps.add(next('(') ? new CallStep(name, arguments(depth)) : new FieldStep(name));
                } else if (next('[')) {
                    at++;
                    steps.add(new IndexStep(argument(depth + 1)));
                    expect(']');
                } else {
                    return new PathNode(root, rootArguments, steps.toArray(Step[]::new));
                }
            }
        }

        private Node[] arguments(int depth) throws Refused {
            expect('(');
            if (next(')')) {
                at++;
                return NO_ARGUMENTS;
            }
            List<Node> arguments = new ArrayList<>();
            arguments.add(argument(depth + 1));
            while (next(',')) {
                at++;
                arguments.add(argument(depth + 1));
            }
            expect(')');
            return arguments.toArray(Node[]::new);
        }

        private Node argument(int depth) throws Refused {
            skipSpaces();
            char first = at < text.length() ? text.charAt(at) : '\0';
            if (first == '"') {
                return new Literal(quoted());
            } else if (first == '-' || first >= '0' && first <= '9') {
                return new Literal(number());
            }
            int start = at;
            String word = name();
            switch (word) {
                case "true", "false" -> {
                    return new Literal(word.equals("true"));
                }
                case "null" -> {
                    return new Literal(null);
                }
                default -> {
                    at = start;
                    return path(depth);
                }
            }
        }

        private String name() throws Refused {
            int start = at;
            if (at < text.length() && Character.isJavaIdentifierStart(text.charAt(at))) {
                at++;
                while (at < text.length() && Character.isJavaIdentifierPart(text.charAt(at))) {
                    at++;
                }
            }
            if (at == start) {
                throw error("a name");
            }
            return text.substring(start, at);
        }

        private Object number() throws Refused {
            int start = at;
            at += text.charAt(at) == '-' ? 1 : 0;
            boolean decimal = false;
            while (at < text.length() && (Character.isDigit(text.charAt(at)) || ".eE+-".indexOf(text.charAt(at)) >= 0)) {
                decimal |= ".eE".indexOf(text.charAt(at)) >= 0;
                at++;
            }
            String number = text.substring(start, at);
            try {
                return decimal ? (Object) Double.parseDouble(number) : (Object) Long.parseLong(number);
            } catch (NumberFormatException e) {
                at = start;
                throw error("a number");
            }
        }

        private String quoted() throws Refused {
            StringBuilder quoted = new StringBuilder();
            at++;
            while (at < text.length() && text.charAt(at) != '"') {
                char each = text.charAt(at++);
                if (each != '\\') {
                    quoted.append(each);
                    continue;
                }
                char escaped = at < text.length() ? text.charAt(at++) : '\0';
                int code = "\"\\/bfnrt".indexOf(escaped);
                if (code >= 0) {
                    quoted.append("\"\\/\b\f\n\r\t".charAt(code));
                } else if (escaped == 'u' && at + 4 <= text.length()) {
                    try {
                        quoted.append((char) Integer.parseInt(text, at, at + 4, 16));
                    } catch (NumberFormatException e) {
                        throw error("4 hex digits");
                    }
                    at += 4;
                } else {
                    throw error("an escape");
                }
            }
            expect('"');
            return quoted.toString();
        }

        /** Whether the next character past spaces is {@code wanted}, which it does not take. */
        private boolean next(char wanted) {
            skipSpaces();
            return at < text.length() && text.charAt(at) == wanted;
        }

        private void expect(char wanted) throws Refused {
            if (!next(wanted)) {
                throw error("'" + wanted + "'");
            }
            at++;
        }

        private void skipSpaces() {
            while (at < text.length() && text.charAt(at) == ' ') {
                at++;
            }
        }

        private Refused error(String expected) {
            return new Refused(Actions.INVALID, "Expected %s at %d of %s".formatted(expected, at, text));
        }
    }
}
