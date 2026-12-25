package me.ogali.xenithlibrary.actions.domain;

import me.ogali.xenithlibrary.XenithLibrary;
import me.ogali.xenithlibrary.actions.impl.*;
import me.ogali.xenithlibrary.files.EntryStore;
import me.ogali.xenithlibrary.shared.DomainConfig;
import me.ogali.xenithlibrary.shared.TypeKeys;
import org.bukkit.Material;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ActionRegistry {
    private static final Logger LOGGER = Logger.getLogger("Xenith");
    private static final Map<String, ActionType> types = new ConcurrentHashMap<>();
    private static final Map<String, AbstractAction> instances = new ConcurrentHashMap<>();
    private static final Set<String> failed = ConcurrentHashMap.newKeySet();
    // Everything in actions.yml, including entries that have no instance yet
    // because the plugin that provides their type hasn't registered it.
    private static EntryStore store;

    static {
        registerType(new ActionType("COMPOSITE", CompositeAction::fromConfig, Material.COPPER_CHAIN));
        registerType(new ActionType("CANCEL_EVENT", CancelEventAction::fromConfig, Material.BARRIER));
        registerType(new ActionType("UNCANCEL_EVENT", UnCancelEventAction::fromConfig, Material.LIME_STAINED_GLASS));
        registerType(new ActionType("BROADCAST", BroadcastAction::fromConfig, Material.PAPER));
        registerType(new ActionType("CONSOLE_COMMAND", ConsoleCommandAction::fromConfig, Material.COMMAND_BLOCK));
        registerType(new ActionType("PLAYER_COMMAND", PlayerCommandAction::fromConfig, Material.COMMAND_BLOCK_MINECART));
        registerType(new ActionType("PLAYER_MESSAGE", PlayerMessageAction::fromConfig, Material.WRITABLE_BOOK));
        registerType(new ActionType("PLAYER_SOUND", PlayerSoundAction::fromConfig, Material.NOTE_BLOCK));
        registerType(new ActionType("GLOBAL_SOUND", GlobalSoundAction::fromConfig, Material.JUKEBOX));
        registerType(new ActionType("PLAYER_ACTION_BAR", PlayerActionBarAction::fromConfig, Material.NAME_TAG));
        registerType(new ActionType("PLAYER_TITLE", PlayerTitleAction::fromConfig, Material.BOOK));
    }

    private ActionRegistry() {
    }

    /**
     * Registers a type from another plugin. Saved actions of this type are loaded right away.
     */
    public static void registerType(ActionType type, String namespace) {
        addType(TypeKeys.thirdParty(namespace, type.key()), type);
        loadMissing();
    }

    public static ActionType getType(String key) {
        ActionType type = types.get(TypeKeys.normalize(key));
        if (type == null) {
            throw new IllegalArgumentException(
                    "Unknown action type: '" + key + "'. " +
                            "Registered types: " + types.keySet()
            );
        }
        return type;
    }

    public static boolean isTypeRegistered(String key) {
        return types.containsKey(TypeKeys.normalize(key));
    }

    /**
     * Opens actions.yml and loads it. Called once, when Xenith enables.
     */
    public static void loadFromFile() {
        try {
            load(new EntryStore(
                    XenithLibrary.getInstance().getDataFolder().toPath().resolve("actions.yml"), LOGGER));
        } catch (IOException e) {
            throw new UncheckedIOException("Can't read actions.yml", e);
        }
    }

    static void load(EntryStore opened) {
        store = opened;
        loadMissing();
    }

    /**
     * Loads saved actions whose type has been registered since. {@link #registerType} already
     * does this, so calling it is only useful to retry entries that failed.
     */
    public static void loadThirdParty() {
        loadMissing();
    }

    /**
     * Creates the instances that are saved but not loaded yet. An entry whose type isn't
     * registered, or that fails to load, stays in the file as it is.
     */
    private static void loadMissing() {
        if (store == null) return;
        store.all().forEach((id, value) -> {
            if (instances.containsKey(id)) return;
            try {
                Map<String, Object> config = configOf(value);
                String typeKey = TypeKeys.resolve((String) config.get("type"), types.keySet());
                if (typeKey == null) return;

                instances.put(id, build(id, typeKey, config));
                failed.remove(id);
            } catch (Exception | LinkageError e) {
                if (!failed.add(id)) return; // already logged
                LOGGER.log(Level.WARNING, "Failed to load action '" + id + "'. It stays in actions.yml.", e);
            }
        });
    }

    /**
     * Logs the saved actions that no plugin has provided a type for.
     */
    public static void reportUnloaded() {
        if (store == null) return;
        store.all().keySet().stream()
                .filter(id -> !instances.containsKey(id) && !failed.contains(id))
                .forEach(id -> LOGGER.warning("The action '" + id + "' in actions.yml isn't loaded, because no "
                        + "installed plugin provides its type. It is kept in the file."));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> configOf(Object value) {
        if (value instanceof Map<?, ?> map) return (Map<String, Object>) map;
        throw new IllegalArgumentException("Expected settings, found: " + value);
    }

    /**
     * Queues every changed action to be saved. {@link #register} already saves single
     * actions, so this only matters after changing one through its setters.
     */
    public static void saveAll() {
        instances.forEach((id, action) -> {
            try {
                requireStore().put(id, action.serialize());
            } catch (RuntimeException e) {
                LOGGER.log(Level.SEVERE, "Failed to save action '" + id + "'. Its last saved state is kept.", e);
            }
        });
    }

    /**
     * Saves everything and waits until it is on disk. Called when Xenith disables.
     */
    public static void close() {
        if (store == null) return;
        try {
            saveAll();
        } finally {
            store.close();
        }
    }

    /**
     * Adds or replaces an action and saves it in the background.
     */
    public static void register(AbstractAction action) {
        if (action.getId() == null) throw new IllegalArgumentException("The action has no id");
        String typeKey = TypeKeys.resolve(action.getTypeKey(), types.keySet());
        if (typeKey != null) action.setTypeKey(typeKey);

        requireStore().put(action.getId(), action.serialize());
        instances.put(action.getId(), action);
    }

    private static EntryStore requireStore() {
        if (store == null) throw new IllegalStateException("Xenith hasn't loaded its actions yet");
        return store;
    }

    /**
     * Whether an id is taken, either by a loaded action or by a saved one that couldn't be loaded.
     */
    public static boolean isSaved(String id) {
        return isRegistered(id) || (store != null && store.contains(id));
    }

    public static boolean isRegistered(String id) {
        return id != null && instances.containsKey(id);
    }

    public static void delete(String id) {
        instances.remove(id);
        failed.remove(id);
        requireStore().remove(id);
    }

    public static AbstractAction get(String id) {
        if (id.contains("THIRD_PARTY::")) return null;
        AbstractAction action = instances.get(id);
        if (action == null) {
            throw new IllegalArgumentException(
                    "No action with id '" + id + "'. " +
                            "Registered: " + instances.keySet()
            );
        }
        return action;
    }

    public static Map<String, AbstractAction> allInstances() {
        return Collections.unmodifiableMap(instances);
    }

    public static Map<String, ActionType> allTypes() {
        return Collections.unmodifiableMap(types);
    }

    /**
     * Returns the key a type is registered under, which for third-party types includes the namespace.
     */
    public static String keyOf(ActionType type) {
        return types.entrySet().stream()
                .filter(entry -> entry.getValue() == type)
                .map(Map.Entry::getKey)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Type isn't registered: " + type.key()));
    }

    static void reset() {
        types.keySet().removeIf(key -> key.startsWith("THIRD_PARTY::"));
        instances.clear();
        failed.clear();
        store = null;
    }

    private static AbstractAction build(String id, String typeKey, Map<String, Object> config) {
        AbstractAction action = types.get(typeKey).builder().build(new DomainConfig(config));
        action.setId(id);
        action.setTypeKey(typeKey);
        return action;
    }

    private static void registerType(ActionType type) {
        addType(TypeKeys.normalize(type.key()), type);
    }

    private static void addType(String key, ActionType type) {
        if (types.putIfAbsent(key, type) != null) {
            throw new IllegalStateException("Action type already registered: " + key);
        }
    }
}
