package com.abilitycharacters;

import org.bukkit.Bukkit;
import org.bukkit.entity.Allay;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.Keyed;

/**
 * Makes the ability weapon soulbound: it can't be dropped, stored, traded, framed, bundled or crafted with.
 * If it ever goes missing (death, glitch) CharacterManager hands out a fresh one.
 */
public final class ItemLockListener implements Listener {

    private static final int OFFHAND_SLOT = 40;

    private final AbilityCharacters plugin;
    private final CharacterManager characters;

    public ItemLockListener(AbilityCharacters plugin) {
        this.plugin = plugin;
        this.characters = plugin.characters();
    }

    private boolean ab(ItemStack s) {
        return characters.isAbilityItem(s);
    }

    private static boolean isBundle(ItemStack s) {
        return s != null && !s.getType().isAir() && s.hasItemMeta() && s.getItemMeta() instanceof BundleMeta;
    }

    // ------------------------------------------------------------------ dropping

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (ab(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    /** Catch-all: no ability weapon may ever exist as an item entity (dispensers, death, plugins...). */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onItemSpawn(ItemSpawnEvent e) {
        if (ab(e.getEntity().getItemStack())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ inventory clicks

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;

        ItemStack cursor = e.getCursor();
        ItemStack current = e.getCurrentItem();
        ClickType click = e.getClick();

        boolean cursorAb = ab(cursor);
        boolean currentAb = ab(current);
        boolean hotbarAb = false;
        if (click == ClickType.NUMBER_KEY) {
            int button = e.getHotbarButton();
            if (button >= 0) hotbarAb = ab(p.getInventory().getItem(button));
        }
        boolean offhandAb = click == ClickType.SWAP_OFFHAND && ab(p.getInventory().getItemInOffHand());

        if (!(cursorAb || currentAb || hotbarAb || offhandAb)) return;

        Inventory clicked = e.getClickedInventory();
        boolean ownInventory = clicked != null
                && clicked.getType() == InventoryType.PLAYER
                && p.equals(clicked.getHolder());

        // Anything that touches the weapon outside the player's own inventory slots is refused.
        if (!ownInventory) {
            e.setCancelled(true);
            return;
        }

        if (click == ClickType.DROP || click == ClickType.CONTROL_DROP || click == ClickType.SWAP_OFFHAND) {
            e.setCancelled(true);
            return;
        }
        if (e.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY
                && e.getView().getTopInventory().getType() != InventoryType.CRAFTING) {
            e.setCancelled(true);
            return;
        }
        // Must be held in the main hand, so the offhand slot is off limits.
        if (e.getSlot() == OFFHAND_SLOT && (cursorAb || hotbarAb)) {
            e.setCancelled(true);
            return;
        }
        // Bundles would swallow the weapon.
        if ((cursorAb && isBundle(current)) || (currentAb && isBundle(cursor))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!ab(e.getOldCursor())) return;
        int topSize = e.getView().getTopInventory().getSize();
        for (int raw : e.getRawSlots()) {
            if (raw < topSize || e.getView().convertSlot(raw) == OFFHAND_SLOT) {
                e.setCancelled(true);
                return;
            }
        }
    }

    /** Closing an inventory with the weapon on the cursor would drop it: swallow it and re-give it instead. */
    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player p)) return;
        if (ab(p.getItemOnCursor())) {
            p.setItemOnCursor(null);
            Bukkit.getScheduler().runTask(plugin, () -> {
                CharacterType t = characters.getCharacter(p);
                if (t != null && p.isOnline()) characters.ensureItem(p, t);
            });
        }
    }

    // ------------------------------------------------------------------ placing it into the world

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        ItemStack held = e.getPlayer().getInventory().getItem(e.getHand());
        if (!ab(held)) return;
        // Item frames and allays would take the item out of the inventory.
        if (e.getRightClicked() instanceof ItemFrame || e.getRightClicked() instanceof Allay) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (ab(e.getPlayerItem()) || ab(e.getArmorStandItem())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ crafting

    /** Neither the weapon nor the reroll token may be used as a crafting ingredient (except in the reroll recipe's result). */
    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent e) {
        Recipe r = e.getRecipe();
        if (r instanceof Keyed k && k.getKey().equals(plugin.rerollRecipeKey())) return;
        for (ItemStack s : e.getInventory().getMatrix()) {
            if (ab(s) || characters.isRerollToken(s)) {
                e.getInventory().setResult(null);
                return;
            }
        }
    }
}
