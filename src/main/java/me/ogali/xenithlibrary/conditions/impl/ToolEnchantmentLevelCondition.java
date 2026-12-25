package me.ogali.xenithlibrary.conditions.impl;

import me.ogali.xenithlibrary.conditions.domain.AbstractCondition;
import me.ogali.xenithlibrary.conditions.domain.ConditionContext;
import me.ogali.xenithlibrary.conditions.domain.HandSlot;
import me.ogali.xenithlibrary.shared.DomainConfig;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;

public class ToolEnchantmentLevelCondition extends AbstractCondition {
    private String enchantment;
    private HandSlot hand;
    private int level;

    public ToolEnchantmentLevelCondition(String enchantment, int level, HandSlot hand) {
        this.enchantment = enchantment;
        this.level = level;
        this.hand = hand;
    }

    @Override
    public boolean test(ConditionContext context) {
        Player player = context.getPlayer();
        if (player == null) return false;

        ItemStack tool = hand.getItem(player);
        int actualLevel = tool.getEnchantments().entrySet().stream()
                .filter(e -> e.getKey().getKey().getKey().equalsIgnoreCase(enchantment))
                .mapToInt(Map.Entry::getValue)
                .findFirst()
                .orElse(0);
        return evaluate(String.valueOf(actualLevel), String.valueOf(level));
    }

    @Override
    public Map<String, Object> serialize() {
        Map<String, Object> data = new LinkedHashMap<>(super.serialize());
        data.put("enchantment", enchantment);
        data.put("level", level);
        data.put("hand", hand.name());
        return data;
    }

    @Override
    public void applyEdit(String field, String value) {
        switch (field) {
            case "enchantment" -> this.enchantment = value.toLowerCase();
            case "hand" -> this.hand = HandSlot.valueOf(value.toUpperCase());
            case "level" -> this.level = Integer.parseInt(value);
            default -> super.applyEdit(field, value);
        }
    }

    public static AbstractCondition fromConfig(DomainConfig config) {
        return new ToolEnchantmentLevelCondition(
                config.getString("enchantment", "fortune"), config.getInt("level", 1),
                HandSlot.valueOf(config.getString("hand", "MAIN_HAND").toUpperCase())
        );
    }
}