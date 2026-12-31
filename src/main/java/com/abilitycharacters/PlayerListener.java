package com.abilitycharacters;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

public final class PlayerListener implements Listener {

    private final AbilityCharacters plugin;

    public PlayerListener(AbilityCharacters plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // One tick later so the inventory and Geyser/Floodgate session are fully set up.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) plugin.characters().initPlayer(p);
        }, 2L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        // Domains, storms and size changes end when their owner leaves. Cooldowns are kept on purpose.
        plugin.abilities().clearTemporary(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        // The weapon never drops; a fresh one is given on respawn.
        e.getDrops().removeIf(plugin.characters()::isAbilityItem);
        plugin.abilities().clearTemporary(e.getEntity().getUniqueId());
        plugin.abilities().resetHits(e.getEntity().getUniqueId());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            CharacterType t = plugin.characters().getCharacter(p);
            if (t != null && p.isOnline()) {
                plugin.characters().applyPassives(p, t);
                plugin.characters().ensureItem(p, t);
            }
        }, 1L);
    }
}
