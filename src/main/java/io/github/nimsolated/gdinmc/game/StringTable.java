package io.github.nimsolated.gdinmc.game;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * One game's table of the identifiers the mod sends it, such as registry ids and block state names: each text gets an index once,
 * goes to the game once in STRINGS, and the other messages carry the index. Index 0 is the empty text, which the game knows without
 * being sent it. Client thread only.
 */
public final class StringTable {

    private final List<String> texts = new ArrayList<>(List.of(""));
    private final Map<String, Integer> byText = new HashMap<>(Map.of("", 0));
    /** Minecraft's objects by identity, so a key met again builds no text. */
    private final Map<Object, Integer> byKey = new IdentityHashMap<>();
    private int sent = 1;

    /** The index of {@code text}, which gets the next one when it is new. */
    public int index(String text) {
        Integer index = byText.get(text);
        if (index == null) {
            index = texts.size();
            texts.add(text);
            byText.put(text, index);
        }
        return index;
    }

    /** The index of the text {@code key} stands for. {@code text} builds that text only the first time this table meets the key. */
    public <K> int index(K key, Function<? super K, String> text) {
        Integer index = byKey.get(key);
        if (index == null) {
            index = index(text.apply(key));
            byKey.put(key, index);
        }
        return index;
    }

    /** Whether texts got an index since the last {@link #takeUnsent}. */
    public boolean hasUnsent() {
        return sent < texts.size();
    }

    /** The STRINGS messages of the texts that got an index since the last call, back to back, which counts them as sent. */
    public ByteBuffer takeUnsent() {
        ByteBuffer message = GameMessages.encodeStrings(texts, sent);
        sent = texts.size();
        return message;
    }
}
