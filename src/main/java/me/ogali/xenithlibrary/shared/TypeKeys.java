package me.ogali.xenithlibrary.shared;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Keys under which action and condition types are registered.
 * Built-in types use a bare key ("WORLD"), types from other plugins "THIRD_PARTY::PLUGIN::KEY".
 */
public final class TypeKeys {
    private static final String THIRD_PARTY = "THIRD_PARTY::";

    private TypeKeys() {
    }

    public static String normalize(String key) {
        return key.toUpperCase(Locale.ROOT);
    }

    public static String thirdParty(String namespace, String key) {
        return normalize(THIRD_PARTY + namespace + "::" + key);
    }

    /**
     * Finds the registered key that a saved type refers to. Older versions saved third-party
     * types made in the GUI under their bare key, so a bare key also matches a third-party
     * type if exactly one has it.
     *
     * @return the registered key, or null if the type isn't registered
     */
    public static String resolve(String savedKey, Set<String> registered) {
        if (savedKey == null) return null;
        String key = normalize(savedKey);
        if (registered.contains(key)) return key;
        if (key.startsWith(THIRD_PARTY)) return null;

        List<String> matches = registered.stream()
                .filter(candidate -> candidate.startsWith(THIRD_PARTY) && candidate.endsWith("::" + key))
                .toList();
        return matches.size() == 1 ? matches.getFirst() : null;
    }
}
