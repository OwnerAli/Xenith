package me.ogali.xenithlibrary.conditions.domain;

import me.ogali.xenithlibrary.XenithLibrary;
import me.ogali.xenithlibrary.conditions.evaluator.Evaluator;
import me.ogali.xenithlibrary.conditions.impl.*;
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

public final class ConditionRegistry {
    private static final Logger LOGGER = Logger.getLogger("Xenith");
    private static final Map<String, ConditionType> types = new ConcurrentHashMap<>();
    private static final Map<String, AbstractCondition> instances = new ConcurrentHashMap<>();
    private static final Set<String> failed = ConcurrentHashMap.newKeySet();
    // Everything in conditions.yml, including entries that have no instance yet
    // because the plugin that provides their type hasn't registered it.
    private static EntryStore store;

    static {
        registerType(new ConditionType("COMPOSITE", CompositeCondition::fromConfig, Material.IRON_CHAIN));
        registerType(new ConditionType("BLOCK_TYPE", BlockTypeCondition::fromConfig, Material.GRASS_BLOCK));
        registerType(new ConditionType("BLOCK_AGE", BlockAgeCondition::fromConfig, Material.CLOCK));
        registerType(new ConditionType("WORLD", WorldCondition::fromConfig, Material.ENDER_PEARL));
        registerType(new ConditionType("TOOL_MATERIAL", ToolMaterialCondition::fromConfig, Material.IRON_PICKAXE));
        registerType(new ConditionType("TOOL_ENCHANTMENT", ToolEnchantmentCondition::fromConfig, Material.ENCHANTING_TABLE));
        registerType(new ConditionType("TOOL_ENCHANTMENT_LEVEL", ToolEnchantmentLevelCondition::fromConfig, Material.EXPERIENCE_BOTTLE));
        registerType(new ConditionType("TOOL_DURABILITY", ToolDurabilityCondition::fromConfig, Material.ANVIL));
        registerType(new ConditionType("TOOL_NAME", ToolNameCondition::fromConfig, Material.NAME_TAG));
        registerType(new ConditionType("TOOL_LORE", ToolLoreCondition::fromConfig, Material.WRITABLE_BOOK));
        registerType(new ConditionType("PLAYER_GAMEMODE", PlayerGamemodeCondition::fromConfig, Material.COMPASS));
        registerType(new ConditionType("PLAYER_HEALTH", PlayerHealthCondition::fromConfig, Material.RED_DYE));
        registerType(new ConditionType("PLAYER_LEVEL", PlayerLevelCondition::fromConfig, Material.EXPERIENCE_BOTTLE));
        registerType(new ConditionType("PLAYER_PERMISSION", PlayerPermissionCondition::fromConfig, Material.GOLDEN_APPLE));
        registerType(new ConditionType("PLAYER_IS_SNEAKING", PlayerIsSneakingCondition::fromConfig, Material.LEATHER_BOOTS));
        registerType(new ConditionType("PLAYER_IS_SPRINTING", PlayerIsSprintingCondition::fromConfig, Material.FEATHER));
        registerType(new ConditionType("LOCATION_BIOME", BiomeCondition::fromConfig, Material.SUNFLOWER));
        registerType(new ConditionType("PLACEHOLDER", PlaceholderCondition::fromConfig, Material.ITEM_FRAME));
    }

    private ConditionRegistry() {
    }

    /**
     * Registers a type from another plugin. Saved conditions of this type are loaded right away.
     */
    public static void registerType(ConditionType type, String namespace) {
        addType(TypeKeys.thirdParty(namespace, type.getKey()), type);
        loadMissing();
    }

    public static ConditionType getType(String key) {
        ConditionType type = types.get(TypeKeys.normalize(key));
        if (type == null) {
            throw new IllegalArgumentException(
                    "Unknown condition type: '" + key + "'. " +
                            "Registered types: " + types.keySet()
            );
        }
        return type;
    }

    public static boolean isTypeRegistered(String key) {
        return types.containsKey(TypeKeys.normalize(key));
    }

    /**
     * Opens conditions.yml and loads it. Called once, when Xenith enables.
     */
    public static void loadFromFile() {
        try {
            load(new EntryStore(
                    XenithLibrary.getInstance().getDataFolder().toPath().resolve("conditions.yml"), LOGGER));
        } catch (IOException e) {
            throw new UncheckedIOException("Can't read conditions.yml", e);
        }
    }

    static void load(EntryStore opened) {
        store = opened;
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

                instances.put(id, parse(id, config));
                failed.remove(id);
            } catch (Exception | LinkageError e) {
                if (!failed.add(id)) return; // already logged
                LOGGER.log(Level.WARNING, "Failed to load condition '" + id + "'. It stays in conditions.yml.", e);
            }
        });
    }

    /**
     * Logs the saved conditions that no plugin has provided a type for.
     */
    public static void reportUnloaded() {
        if (store == null) return;
        store.all().keySet().stream()
                .filter(id -> !instances.containsKey(id) && !failed.contains(id))
                .forEach(id -> LOGGER.warning("The condition '" + id + "' in conditions.yml isn't loaded, because no "
                        + "installed plugin provides its type. It is kept in the file."));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> configOf(Object value) {
        if (value instanceof Map<?, ?> map) return (Map<String, Object>) map;
        throw new IllegalArgumentException("Expected settings, found: " + value);
    }

    /**
     * Queues every changed condition to be saved. {@link #register} already saves single
     * conditions, so this only matters after changing one through its setters.
     */
    public static void saveAll() {
        instances.forEach((id, condition) -> {
            try {
                requireStore().put(id, condition.serialize());
            } catch (RuntimeException e) {
                LOGGER.log(Level.SEVERE, "Failed to save condition '" + id + "'. Its last saved state is kept.", e);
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
     * Adds or replaces a condition and saves it in the background.
     */
    public static void register(AbstractCondition condition) {
        if (condition.getId() == null) throw new IllegalArgumentException("The condition has no id");
        String typeKey = TypeKeys.resolve(condition.getTypeKey(), types.keySet());
        if (typeKey != null) condition.setTypeKey(typeKey);

        requireStore().put(condition.getId(), condition.serialize());
        instances.put(condition.getId(), condition);
    }

    private static EntryStore requireStore() {
        if (store == null) throw new IllegalStateException("Xenith hasn't loaded its conditions yet");
        return store;
    }

    /**
     * Whether an id is taken, either by a loaded condition or by a saved one that couldn't be loaded.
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

    public static AbstractCondition get(String id) {
        if (id.contains("THIRD_PARTY::")) return null;
        AbstractCondition condition = instances.get(id);
        if (condition == null) {
            throw new IllegalArgumentException(
                    "No condition with id '" + id + "'. Registered: " + instances.keySet()
            );
        }
        return condition;
    }

    /**
     * Parses a single condition config map into an AbstractCondition.
     * Used internally when loading and by external plugins
     * that want to build conditions programmatically.
     */
    public static AbstractCondition parse(String id, Map<String, Object> config) {
        DomainConfig domainConfig = new DomainConfig(config);

        String savedKey = domainConfig.getString("type");
        String typeKey = TypeKeys.resolve(savedKey, types.keySet());
        if (typeKey == null) throw new IllegalArgumentException("Unknown condition type: '" + savedKey + "'");
        ConditionType type = getType(typeKey);

        AbstractCondition condition = type.getBuilder().build(domainConfig);
        condition.setId(id);
        condition.setTypeKey(typeKey);

        String evaluatorKey = domainConfig.getUppercaseString("evaluator");
        if (evaluatorKey != null && !evaluatorKey.isBlank()) {
            condition.setEvaluator(Evaluator.valueOf(evaluatorKey));
        }

        return condition;
    }

    public static Map<String, AbstractCondition> allInstances() {
        return Collections.unmodifiableMap(instances);
    }

    public static Map<String, ConditionType> allTypes() {
        return Collections.unmodifiableMap(types);
    }

    /**
     * Returns the key a type is registered under, which for third-party types includes the namespace.
     */
    public static String keyOf(ConditionType type) {
        return types.entrySet().stream()
                .filter(entry -> entry.getValue() == type)
                .map(Map.Entry::getKey)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Type isn't registered: " + type.getKey()));
    }

    static void reset() {
        types.keySet().removeIf(key -> key.startsWith("THIRD_PARTY::"));
        instances.clear();
        failed.clear();
        store = null;
    }

    private static void registerType(ConditionType type) {
        addType(TypeKeys.normalize(type.getKey()), type);
    }

    private static void addType(String key, ConditionType type) {
        if (types.putIfAbsent(key, type) != null) {
            throw new IllegalStateException("Condition type already registered: " + key);
        }
    }
}
