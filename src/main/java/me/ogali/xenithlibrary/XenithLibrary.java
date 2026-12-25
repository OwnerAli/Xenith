package me.ogali.xenithlibrary;

import co.aikar.commands.MessageType;
import co.aikar.commands.PaperCommandManager;
import lombok.Getter;
import me.ogali.xenithlibrary.actions.domain.ActionRegistry;
import me.ogali.xenithlibrary.commands.ActionCommands;
import me.ogali.xenithlibrary.commands.ConditionCommands;
import me.ogali.xenithlibrary.conditions.domain.ConditionRegistry;
import me.ogali.xenithlibrary.utilities.Chat;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Random;

@Getter
public final class XenithLibrary extends JavaPlugin {

    @Getter
    private static XenithLibrary instance;
    private Random random;

    private boolean papiEnabled;

    public static boolean isPapiEnabled() {
        return instance.papiEnabled;
    }

    @Override
    public void onEnable() {
        instance = this;
        random = new Random();
        papiEnabled = checkPapi();
        loadPluginData();
        registerCommands();
    }

    @Override
    public void onDisable() {
        // Each of these waits until its file is written.
        try {
            ConditionRegistry.close();
        } finally {
            ActionRegistry.close();
        }
    }

    private void loadPluginData() {
        ActionRegistry.loadFromFile();
        ConditionRegistry.loadFromFile();

        // Plugins may register their types a little after startup.
        Bukkit.getScheduler().runTaskLater(this, () -> {
            ActionRegistry.reportUnloaded();
            ConditionRegistry.reportUnloaded();
        }, 200L);
    }

    private void registerCommands() {
        PaperCommandManager cm = new PaperCommandManager(this);
        cm.setFormat(MessageType.SYNTAX, ChatColor.RED, ChatColor.RED);

        // Action command
        cm.registerCommand(new ActionCommands());
        cm.getCommandCompletions().registerCompletion("actions", _ ->
                ActionRegistry.allInstances().keySet().stream().toList());

        // Condition command
        cm.registerCommand(new ConditionCommands());
        cm.getCommandCompletions().registerCompletion("conditions", _ ->
                ConditionRegistry.allInstances().keySet().stream().toList());
    }

    private boolean checkPapi() {
        boolean found = Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null;
        if (!found) {
            Chat.log("PlaceholderAPI not found — placeholder conditions will be unavailable.");
        }
        return found;
    }
}