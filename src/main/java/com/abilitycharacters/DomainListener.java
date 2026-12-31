package com.abilitycharacters;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;

/** Keeps domain walls indestructible and the domain sealed. */
public final class DomainListener implements Listener {

    private final DomainManager domains;

    public DomainListener(AbilityCharacters plugin) {
        this.domains = plugin.domains();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (domains.isProtected(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (domains.isProtected(e.getBlockPlaced())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(domains::isProtected);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(domains::isProtected);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (domains.isProtected(e.getBlock())) e.setCancelled(true); // wool is flammable
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent e) {
        if (domains.isProtected(e.getBlock())) e.setCancelled(true); // endermen, withers, ...
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (domains.isProtected(b) || domains.isProtected(b.getRelative(e.getDirection()))) {
                e.setCancelled(true);
                return;
            }
        }
        if (domains.isProtected(e.getBlock().getRelative(e.getDirection()))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (domains.isProtected(b)) {
                e.setCancelled(true);
                return;
            }
        }
    }

    /** Ender pearls and chorus fruit can't be used to get in or out. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        TeleportCause cause = e.getCause();
        if (cause != TeleportCause.ENDER_PEARL && cause != TeleportCause.CHORUS_FRUIT) return;
        if (e.getTo() == null) return;
        Player p = e.getPlayer();
        if (domains.crossesBoundary(e.getFrom(), e.getTo())) {
            e.setCancelled(true);
            p.sendActionBar(net.kyori.adventure.text.Component.text("The domain blocks your teleport.",
                    net.kyori.adventure.text.format.NamedTextColor.RED));
        }
    }
}
