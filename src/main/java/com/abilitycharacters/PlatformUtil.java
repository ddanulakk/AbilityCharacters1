package com.abilitycharacters;

import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Optional Geyser/Floodgate/ViaVersion integration done through reflection, so the plugin
 * compiles and runs with none of them installed.
 */
public final class PlatformUtil {

    private final AbilityCharacters plugin;

    private Object floodgateApi;
    private Method floodgateIsPlayer;

    private Object viaApi;
    private Method viaPlayerVersion;

    public PlatformUtil(AbilityCharacters plugin) {
        this.plugin = plugin;
        hookFloodgate();
        hookVia();
    }

    private void hookFloodgate() {
        if (!plugin.getServer().getPluginManager().isPluginEnabled("floodgate")) return;
        try {
            Class<?> cls = Class.forName("org.geysermc.floodgate.api.FloodgateApi", true, plugin.getClass().getClassLoader());
            floodgateApi = cls.getMethod("getInstance").invoke(null);
            floodgateIsPlayer = cls.getMethod("isFloodgatePlayer", UUID.class);
        } catch (Throwable t) {
            floodgateApi = null;
            plugin.getLogger().warning("Floodgate found but its API could not be hooked: " + t);
        }
    }

    private void hookVia() {
        if (!plugin.getServer().getPluginManager().isPluginEnabled("ViaVersion")) return;
        try {
            Class<?> via = Class.forName("com.viaversion.viaversion.api.Via", true, plugin.getClass().getClassLoader());
            Class<?> apiIface = Class.forName("com.viaversion.viaversion.api.ViaAPI", true, plugin.getClass().getClassLoader());
            viaApi = via.getMethod("getAPI").invoke(null);
            viaPlayerVersion = apiIface.getMethod("getPlayerVersion", UUID.class);
        } catch (Throwable t) {
            viaApi = null;
            plugin.getLogger().warning("ViaVersion found but its API could not be hooked: " + t);
        }
    }

    public boolean isBedrock(Player player) {
        if (floodgateApi != null) {
            try {
                return (boolean) floodgateIsPlayer.invoke(floodgateApi, player.getUniqueId());
            } catch (Throwable ignored) {
                // fall through to heuristics
            }
        }
        // Floodgate-linked UUIDs have a zero most-significant half.
        if (player.getUniqueId().getMostSignificantBits() == 0L) return true;
        String prefix = plugin.getConfig().getString("settings.bedrock-username-prefix", ".");
        return prefix != null && !prefix.isEmpty() && player.getName().startsWith(prefix);
    }

    /** Client protocol number as reported by ViaVersion, or -1 if ViaVersion isn't available. */
    public int viaProtocol(Player player) {
        if (viaApi == null) return -1;
        try {
            return (int) viaPlayerVersion.invoke(viaApi, player.getUniqueId());
        } catch (Throwable t) {
            return -1;
        }
    }

    public String describeSupport() {
        return "Floodgate=" + (floodgateApi != null) + ", ViaVersion=" + (viaApi != null);
    }
}
