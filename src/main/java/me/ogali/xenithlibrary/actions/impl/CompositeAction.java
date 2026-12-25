package me.ogali.xenithlibrary.actions.impl;

import me.ogali.xenithlibrary.actions.domain.AbstractAction;
import me.ogali.xenithlibrary.actions.domain.ActionContext;
import me.ogali.xenithlibrary.actions.domain.ActionRegistry;
import me.ogali.xenithlibrary.shared.DomainConfig;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class CompositeAction extends AbstractAction {
    private final List<String> actionIds;

    public CompositeAction(List<String> actionIds) {
        this.actionIds = new ArrayList<>(actionIds);
    }

    public static AbstractAction fromConfig(DomainConfig config) {
        List<String> ids = config.getStringList("actions");
        CompositeAction action = new CompositeAction(ids);
        action.setChance(config.getDouble("chance", 100.0));
        return action;
    }

    @Override
    public void execute(ActionContext context) {
        if (!rolledSuccessfully()) return;
        List<AbstractAction> resolved = actionIds.stream()
                .map(ActionRegistry::get)
                .toList();
        resolved.forEach(action -> action.execute(context));
    }

    @Override
    public Map<String, Object> serialize() {
        Map<String, Object> data = new LinkedHashMap<>(super.serialize());
        data.put("actions", actionIds);
        return data;
    }

    @Override
    public void applyEdit(String field, String value) {
        switch (field) {
            case "actions" -> this.actionIds.add(value);
            default -> super.applyEdit(field, value);
        }
    }
}