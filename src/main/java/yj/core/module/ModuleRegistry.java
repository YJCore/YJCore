package yj.core.module;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class ModuleRegistry {
    public enum ModuleState {
        REGISTERED,
        ENABLED,
        FAILED,
        DISABLED
    }

    private final Map<String, Module> modules = new LinkedHashMap<String, Module>();
    private final Map<String, ModuleState> states = new LinkedHashMap<String, ModuleState>();
    private final Map<String, String> failures = new LinkedHashMap<String, String>();
    private Logger logger;

    public void setLogger(Logger logger) {
        this.logger = logger;
    }

    public void register(Module module) {
        String id = module.id().toLowerCase();
        modules.put(id, module);
        states.put(id, ModuleState.REGISTERED);
    }

    public Module get(String id) {
        return modules.get(id.toLowerCase());
    }

    public void enableAll() {
        for (String id : modules.keySet()) {
            enable(id);
        }
    }

    public void enable(String id) {
        String key = id.toLowerCase();
        Module module = modules.get(key);
        if (module == null) return;
        try {
            module.enable();
            states.put(key, ModuleState.ENABLED);
            failures.remove(key);
        } catch (Throwable t) {
            states.put(key, ModuleState.FAILED);
            failures.put(key, t.getClass().getSimpleName() + ": " + (t.getMessage() == null ? "unknown error" : t.getMessage()));
            if (logger != null) logger.log(Level.SEVERE, "Failed to enable module " + key, t);
        }
    }

    public void disableAll() {
        for (String id : modules.keySet()) {
            disable(id);
        }
    }

    public void disable(String id) {
        String key = id.toLowerCase();
        Module module = modules.get(key);
        if (module == null) return;
        try {
            module.disable();
            states.put(key, ModuleState.DISABLED);
        } catch (Throwable t) {
            failures.put(key, t.getClass().getSimpleName() + ": " + (t.getMessage() == null ? "unknown error" : t.getMessage()));
            if (logger != null) logger.log(Level.SEVERE, "Failed to disable module " + key, t);
        }
    }

    public Set<String> ids() {
        return Collections.unmodifiableSet(modules.keySet());
    }

    public Map<String, ModuleState> states() {
        return Collections.unmodifiableMap(states);
    }

    public Map<String, String> failures() {
        return Collections.unmodifiableMap(failures);
    }

    public boolean isEnabled(String id) {
        return states.get(id.toLowerCase()) == ModuleState.ENABLED;
    }
}
