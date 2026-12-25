package me.ogali.xenithlibrary.conditions.domain;

import me.ogali.xenithlibrary.conditions.impl.PlayerLevelCondition;
import me.ogali.xenithlibrary.files.EntryStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class ConditionRegistryTest {

    @TempDir
    Path dir;

    private Path file() {
        return dir.resolve("conditions.yml");
    }

    @BeforeEach
    void start() throws IOException {
        ConditionRegistry.load(new EntryStore(file(), Logger.getLogger("Xenith")));
    }

    @AfterEach
    void stop() {
        ConditionRegistry.close();
        ConditionRegistry.reset();
    }

    private void restart() throws IOException {
        stop();
        start();
    }

    private static Map<String, Map<String, Object>> snapshot() {
        Map<String, Map<String, Object>> all = new HashMap<>();
        ConditionRegistry.allInstances().forEach((id, condition) -> all.put(id, condition.serialize()));
        return all;
    }

    @Test
    void everyBuiltInTypeSurvivesRestarts() throws IOException {
        ConditionRegistry.allTypes().keySet().forEach(key -> ConditionRegistry.register(
                ConditionRegistry.parse(key.toLowerCase(), Map.of("type", key, "evaluator", "NOT_EQUAL"))));
        Map<String, Map<String, Object>> before = snapshot();
        assertEquals(18, before.size());

        restart();
        restart();
        assertEquals(before, snapshot());
    }

    @Test
    void handIsKeptForEveryToolCondition() throws IOException {
        for (String key : ConditionRegistry.allTypes().keySet()) {
            if (!key.startsWith("TOOL_")) continue;
            AbstractCondition condition = ConditionRegistry.parse(key, Map.of("type", key));
            assertEquals("MAIN_HAND", condition.serialize().get("hand"));
            condition.applyEdit("hand", "OFF_HAND");
            ConditionRegistry.register(condition);
        }
        restart();
        assertEquals(6, snapshot().size());
        snapshot().values().forEach(data -> assertEquals("OFF_HAND", data.get("hand")));
    }

    @Test
    void readsConditionsSavedByOlderVersions() throws IOException {
        stop();
        Files.writeString(file(), """
                named:
                  type: TOOL_NAME
                  id: named
                  name: '&aPick'
                  hand: !!me.ogali.xenithlibrary.conditions.domain.HandSlot 'OFF_HAND'
                lored:
                  type: TOOL_LORE
                  id: lored
                  lore: x
                  hand: null
                """);
        start();
        assertEquals("OFF_HAND", snapshot().get("named").get("hand"));
        assertEquals("MAIN_HAND", snapshot().get("lored").get("hand"));
    }

    @Test
    void thirdPartyConditionLoadsWhenItsTypeIsRegistered() throws IOException {
        ConditionType type = new ConditionType("RANK", PlayerLevelCondition::fromConfig);
        ConditionRegistry.registerType(type, "MyPlugin");
        ConditionRegistry.register(ConditionRegistry.parse("vip",
                Map.of("type", ConditionRegistry.keyOf(type), "level", 9, "evaluator", "GREATER_THAN")));
        Map<String, Map<String, Object>> before = snapshot();

        restart();
        restart(); // once without the plugin
        assertTrue(snapshot().isEmpty());
        ConditionRegistry.registerType(new ConditionType("RANK", PlayerLevelCondition::fromConfig), "MyPlugin");
        assertEquals(before, snapshot());
    }
}
