package yj.core.compat;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Entity;

import java.util.List;
import java.util.UUID;

public final class EntityCompat {
    private EntityCompat() {}

    public static Entity getEntity(UUID uuid) {
        if (uuid == null) return null;
        try {
            java.lang.reflect.Method m = Bukkit.class.getMethod("getEntity", UUID.class);
            Object out = m.invoke(null, uuid);
            if (out instanceof Entity) {
                return (Entity) out;
            }
        } catch (Throwable ignored) {
        }

        try {
            List<World> worlds = Bukkit.getWorlds();
            for (World world : worlds) {
                if (world == null) continue;
                for (Entity entity : world.getEntities()) {
                    if (entity != null && uuid.equals(entity.getUniqueId())) {
                        return entity;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
