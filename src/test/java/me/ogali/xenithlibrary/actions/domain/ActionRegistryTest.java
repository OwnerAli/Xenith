package me.ogali.xenithlibrary.actions.domain;

import me.ogali.xenithlibrary.files.EntryStore;
import me.ogali.xenithlibrary.shared.DomainConfig;
import org.bukkit.Material;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class ActionRegistryTest {

    @TempDir
    Path dir;

    static class BoostAction extends AbstractAction {
        double boost;

        @Override
        public void execute(ActionContext context) {
        }

        @Override
        public Map<String, Object> serialize() {
            Map<String, Object> data = super.serialize();
            data.put("boost", boost);
            return data;
        }

        static AbstractAction fromConfig(DomainConfig config) {
            BoostAction action = new BoostAction();
            action.boost = config.getDouble("boost", 1.0);
            action.setChance(config.getDouble("chance", 100.0));
            return action;
        }
    }

    private static ActionType boostType() {
        return new ActionType("CHANCE_BOOST", BoostAction::fromConfig, Material.PAPER);
    }

    private Path file() {
        return dir.resolve("actions.yml");
    }

    @BeforeEach
    void start() throws IOException {
        ActionRegistry.load(new EntryStore(file(), Logger.getLogger("Xenith")));
    }

    @AfterEach
    void stop() {
        ActionRegistry.close();
        ActionRegistry.reset();
    }

    private void restart() throws IOException {
        stop();
        start();
    }

    private static void create(ActionType type, String id, Map<String, Object> settings) {
        AbstractAction action = type.builder().build(new DomainConfig(settings));
        action.setId(id);
        action.setTypeKey(ActionRegistry.keyOf(type)); // what the create menu does
        ActionRegistry.register(action);
    }

    @Test
    void everyBuiltInTypeSurvivesRestarts() throws IOException {
        ActionRegistry.allTypes().values().stream()
                .filter(type -> !type.key().endsWith("_SOUND")) // sounds only exist on a running server
                .forEach(type -> create(type, type.key().toLowerCase(), Map.of("chance", 25.0)));
        Map<String, Map<String, Object>> before = snapshot();
        assertEquals(9, before.size());

        restart();
        restart();
        assertEquals(before, snapshot());
    }

    private static Map<String, Map<String, Object>> snapshot() {
        Map<String, Map<String, Object>> all = new HashMap<>();
        ActionRegistry.allInstances().forEach((id, action) -> all.put(id, action.serialize()));
        return all;
    }

    @Test
    void thirdPartyActionLoadsWhenItsTypeIsRegistered() throws IOException {
        ActionType type = boostType();
        ActionRegistry.registerType(type, "CustomDrops");
        create(type, "boost", Map.of("boost", 7.5));

        restart();
        assertFalse(ActionRegistry.isRegistered("boost"));
        assertTrue(ActionRegistry.isSaved("boost"));

        ActionRegistry.registerType(boostType(), "CustomDrops");
        assertEquals(7.5, ((BoostAction) ActionRegistry.get("boost")).boost);
        assertTrue(ActionRegistry.isTypeRegistered("THIRD_PARTY::CustomDrops::CHANCE_BOOST"));
        ActionRegistry.getType(ActionRegistry.get("boost").getTypeKey()); // the list menu needs this
    }

    @Test
    void actionSurvivesRestartsWhileItsPluginIsMissing() throws IOException {
        ActionType type = boostType();
        ActionRegistry.registerType(type, "CD");
        create(type, "boost", Map.of("boost", 7.5));

        restart();
        create(ActionRegistry.getType("BROADCAST"), "hello", Map.of("message", "hi"));
        restart();
        restart();

        ActionRegistry.registerType(boostType(), "CD");
        assertEquals(7.5, ((BoostAction) ActionRegistry.get("boost")).boost);
    }

    @Test
    void bareTypeKeySavedByOlderVersionsIsRepaired() throws IOException {
        stop();
        Files.writeString(file(), "boost:\n  type: CHANCE_BOOST\n  chance: 100.0\n  boost: 3.0\n");
        start();
        ActionRegistry.registerType(boostType(), "CD");
        assertEquals(3.0, ((BoostAction) ActionRegistry.get("boost")).boost);

        restart();
        assertTrue(Files.readString(file()).contains("THIRD_PARTY::CD::CHANCE_BOOST"));
    }

    @Test
    void entryThatFailsToLoadStaysInTheFile() throws IOException {
        stop();
        Files.writeString(file(), "bad:\n  type: THIRD_PARTY::CD::BROKEN\n  sound: NOT_A_SOUND\nodd: 5\n");
        start();
        ActionRegistry.registerType(new ActionType("BROKEN", _ -> {
            throw new IllegalArgumentException("bad settings");
        }, Material.PAPER), "CD");
        create(ActionRegistry.getType("BROADCAST"), "hello", Map.of("message", "hi"));
        restart();
        assertTrue(Files.readString(file()).contains("NOT_A_SOUND"));
        assertTrue(Files.readString(file()).contains("odd: 5"));
    }

    @Test
    void deletedActionStaysDeleted() throws IOException {
        create(ActionRegistry.getType("BROADCAST"), "hello", Map.of("message", "hi"));
        restart();
        ActionRegistry.delete("hello");
        restart();
        assertFalse(ActionRegistry.isSaved("hello"));
    }

    @Test
    void compositeKeepsItsActions() throws IOException {
        create(ActionRegistry.getType("COMPOSITE"), "all", Map.of("actions", List.of("a", "b")));
        restart();
        assertEquals(List.of("a", "b"), ActionRegistry.get("all").serialize().get("actions"));
    }
}
