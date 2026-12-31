package com.abilitycharacters;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Ability triggers (offhand key / Bedrock right-click) and the reroll token. */
public final class AbilityListener implements Listener {

    private final AbilityCharacters plugin;
    private final Map<UUID, Long> lastRightClick = new HashMap<>();

    public AbilityListener(AbilityCharacters plugin) {
        this.plugin = plugin;
    }

    /**
     * The offhand key. In this event "off hand item" is the item that was in the main hand,
     * so that's the weapon we look for. The swap is always cancelled: the weapon never leaves the hand.
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        CharacterManager characters = plugin.characters();
        boolean heldWeapon = characters.isAbilityItem(e.getOffHandItem());
        boolean offhandWeapon = characters.isAbilityItem(e.getMainHandItem());
        if (!heldWeapon && !offhandWeapon) return;

        e.setCancelled(true);
        if (heldWeapon) {
            Player p = e.getPlayer();
            plugin.abilities().use(p, p.isSneaking() ? 2 : 1);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action action = e.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;

        ItemStack item = e.getItem();
        if (item == null) return;
        Player p = e.getPlayer();
        CharacterManager characters = plugin.characters();

        if (characters.isRerollToken(item)) {
            e.setUseInteractedBlock(Event.Result.DENY);
            e.setUseItemInHand(Event.Result.DENY);
            if (debounce(p)) characters.useReroll(p);
            return;
        }

        // Bedrock fallback: touch/controller players can't comfortably press "swap offhand".
        if (plugin.getConfig().getBoolean("settings.bedrock-right-click", true)
                && characters.isAbilityItem(item)
                && plugin.platform().isBedrock(p)) {
            e.setUseInteractedBlock(Event.Result.DENY);
            e.setUseItemInHand(Event.Result.DENY);
            if (debounce(p)) plugin.abilities().use(p, p.isSneaking() ? 2 : 1);
        }
    }

    /** Geyser can deliver several interact events for one tap; only act on one per 300 ms. */
    private boolean debounce(Player p) {
        long now = System.currentTimeMillis();
        Long last = lastRightClick.get(p.getUniqueId());
        if (last != null && now - last < 300) return false;
        lastRightClick.put(p.getUniqueId(), now);
        return true;
    }
}
