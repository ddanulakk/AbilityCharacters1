package com.abilitycharacters;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Character assignment, the soulbound weapon, and the craftable reroll token. */
public final class CharacterManager {

    private final AbilityCharacters plugin;

    public CharacterManager(AbilityCharacters plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ character state

    public CharacterType getCharacter(Player p) {
        String id = p.getPersistentDataContainer().get(plugin.characterKey(), PersistentDataType.STRING);
        return CharacterType.fromId(id);
    }

    /** Switches a player to a character, cleaning up the old one and handing out the new weapon. */
    public void setCharacter(Player p, CharacterType type) {
        CharacterType old = getCharacter(p);
        if (old != null) {
            plugin.abilities().clearAll(p.getUniqueId());
            removePassives(p, old);
        }
        removeAbilityItems(p);
        p.getPersistentDataContainer().set(plugin.characterKey(), PersistentDataType.STRING, type.id());
        applyPassives(p, type);
        ensureItem(p, type);
    }

    public CharacterType roll(CharacterType exclude) {
        CharacterType[] all = CharacterType.values();
        boolean allowSame = plugin.getConfig().getBoolean("settings.reroll-allow-same", false);
        List<CharacterType> pool = new ArrayList<>();
        for (CharacterType t : all) {
            if (allowSame || t != exclude) pool.add(t);
        }
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    /** Called on join: first-time players get a random character, everyone gets their weapon. */
    public void initPlayer(Player p) {
        CharacterType t = getCharacter(p);
        if (t == null) {
            t = roll(null);
            setCharacter(p, t);
            p.showTitle(Title.title(
                    Component.text(t.displayName(), t.color(), TextDecoration.BOLD),
                    Component.text("Your character has been chosen at random", NamedTextColor.GRAY)));
            p.sendMessage(Component.text("Craft a reroll with a netherite ingot, an enchanted golden apple and a heavy core.", NamedTextColor.GRAY));
        } else {
            applyPassives(p, t);
            ensureItem(p, t);
        }
        p.discoverRecipe(plugin.rerollRecipeKey());
        if (plugin.platform().isBedrock(p) && plugin.getConfig().getBoolean("settings.bedrock-right-click", true)) {
            p.sendMessage(Component.text("Bedrock: right-click your weapon for ability 1 (sneak + right-click for ability 2), or use /ability 1 and /ability 2.", NamedTextColor.GRAY));
        }
    }

    // ------------------------------------------------------------------ passives

    public void applyPassives(Player p, CharacterType t) {
        if (t == CharacterType.VOID) {
            // Shroud: permanent invisibility, no particles
            if (p.getPotionEffect(PotionEffectType.INVISIBILITY) == null) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0, true, false, false));
            }
        }
        if (t == CharacterType.FLUX) {
            int amp = (int) plugin.getConfig().getDouble("characters.flux.passive.speed-amplifier", 1);
            PotionEffect cur = p.getPotionEffect(PotionEffectType.SPEED);
            if (cur == null || cur.getAmplifier() < amp) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, PotionEffect.INFINITE_DURATION, amp, true, false, false));
            }
        }
    }

    public void removePassives(Player p, CharacterType t) {
        if (t == CharacterType.VOID) {
            PotionEffect cur = p.getPotionEffect(PotionEffectType.INVISIBILITY);
            if (cur != null && cur.getDuration() == PotionEffect.INFINITE_DURATION) {
                p.removePotionEffect(PotionEffectType.INVISIBILITY);
            }
        }
        if (t == CharacterType.FLUX) {
            PotionEffect cur = p.getPotionEffect(PotionEffectType.SPEED);
            if (cur != null && cur.getDuration() == PotionEffect.INFINITE_DURATION) {
                p.removePotionEffect(PotionEffectType.SPEED);
            }
        }
    }

    // ------------------------------------------------------------------ ability item

    public ItemStack createAbilityItem(CharacterType t) {
        Material base = Material.matchMaterial(plugin.getConfig().getString("settings.weapon-material", "NETHERITE_SWORD"));
        if (base == null || !base.isItem() || base.isAir()) base = t.weapon();
        ItemStack item = new ItemStack(base);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(line(t.weaponName(), t.color()).decoration(TextDecoration.BOLD, true));

        List<Component> lore = new ArrayList<>();
        lore.add(line(t.displayName() + " • Soulbound", t.color()));
        lore.add(Component.empty());
        lore.add(line("Offhand key: " + t.ability1Name(), NamedTextColor.GOLD));
        for (String l : wrap(t.ability1Desc(), 44)) lore.add(line(l, NamedTextColor.GRAY));
        lore.add(line("Sneak + offhand key: " + t.ability2Name(), NamedTextColor.GOLD));
        for (String l : wrap(t.ability2Desc(), 44)) lore.add(line(l, NamedTextColor.GRAY));
        if (t.passiveName() != null) {
            lore.add(line("Passive: " + t.passiveName(), NamedTextColor.GREEN));
            for (String l : wrap(t.passiveDesc(), 44)) lore.add(line(l, NamedTextColor.GRAY));
        }
        meta.lore(lore);

        meta.setUnbreakable(true);
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(plugin.itemKey(), PersistentDataType.STRING, t.id());
        item.setItemMeta(meta);
        return item;
    }

    /** Tooltips don't wrap lore lines by themselves, so break long descriptions up. */
    private static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.split(" ")) {
            if (cur.length() > 0 && cur.length() + 1 + word.length() > width) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) cur.append(' ');
            cur.append(word);
        }
        if (cur.length() > 0) lines.add(cur.toString());
        return lines;
    }

    private static Component line(String text, TextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    /** Character id stored on the item, or null if it isn't an ability weapon. */
    public String abilityItemId(ItemStack s) {
        if (s == null || s.getType().isAir() || !s.hasItemMeta()) return null;
        return s.getItemMeta().getPersistentDataContainer().get(plugin.itemKey(), PersistentDataType.STRING);
    }

    public boolean isAbilityItem(ItemStack s) {
        return abilityItemId(s) != null;
    }

    public void removeAbilityItems(Player p) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isAbilityItem(contents[i])) inv.setItem(i, null);
        }
        if (isAbilityItem(p.getItemOnCursor())) p.setItemOnCursor(null);
    }

    /** Guarantees exactly one weapon of the right character exists in the inventory. */
    public void ensureItem(Player p, CharacterType t) {
        PlayerInventory inv = p.getInventory();
        boolean found = t.id().equals(abilityItemId(p.getItemOnCursor()));
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            String id = abilityItemId(contents[i]);
            if (id == null) continue;
            if (!found && id.equals(t.id())) {
                found = true;
            } else {
                inv.setItem(i, null); // stale weapon from a previous character, or a duplicate
            }
        }
        if (!found) {
            if (inv.firstEmpty() == -1) {
                p.sendActionBar(Component.text("Free an inventory slot to receive your weapon!", NamedTextColor.RED));
                return;
            }
            inv.addItem(createAbilityItem(t));
        }
    }

    // ------------------------------------------------------------------ reroll token

    public ItemStack createRerollToken() {
        ItemStack item = new ItemStack(Material.DISC_FRAGMENT_5);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(line("Ability Reroll", NamedTextColor.GOLD).decoration(TextDecoration.BOLD, true));
        meta.lore(List.of(
                line("Right-click to reroll your character.", NamedTextColor.GRAY),
                line("You can't choose which one you get.", NamedTextColor.DARK_GRAY)));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(plugin.rerollKey(), PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public boolean isRerollToken(ItemStack s) {
        if (s == null || s.getType().isAir() || !s.hasItemMeta()) return false;
        return s.getItemMeta().getPersistentDataContainer().has(plugin.rerollKey(), PersistentDataType.BYTE);
    }

    public void registerRecipe() {
        ShapelessRecipe recipe = new ShapelessRecipe(plugin.rerollRecipeKey(), createRerollToken());
        recipe.addIngredient(Material.NETHERITE_INGOT);
        recipe.addIngredient(Material.ENCHANTED_GOLDEN_APPLE);
        recipe.addIngredient(Material.HEAVY_CORE);
        Bukkit.addRecipe(recipe);
    }

    public void unregisterRecipe() {
        Bukkit.removeRecipe(plugin.rerollRecipeKey());
    }

    /** Consumes one reroll token from the main hand and assigns a new random character. */
    public void useReroll(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!isRerollToken(hand)) return;

        CharacterType old = getCharacter(p);
        CharacterType next = roll(old);

        if (hand.getAmount() <= 1) {
            p.getInventory().setItemInMainHand(null);
        } else {
            ItemStack rest = hand.clone();
            rest.setAmount(hand.getAmount() - 1);
            p.getInventory().setItemInMainHand(rest);
        }

        setCharacter(p, next);

        p.showTitle(Title.title(
                Component.text(next.displayName(), next.color(), TextDecoration.BOLD),
                Component.text("Rerolled from " + (old == null ? "nothing" : old.displayName()), NamedTextColor.GRAY)));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 40, 0.4, 0.7, 0.4, 0.3);
    }

    // ------------------------------------------------------------------ upkeep

    /** Once a second: re-give a missing weapon, remove duplicates, restore the passive effect. */
    public void startTicker() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (p.isDead()) continue;
                CharacterType t = getCharacter(p);
                if (t == null) {
                    initPlayer(p);
                    continue;
                }
                ensureItem(p, t);
                applyPassives(p, t);
            }
        }, 20L, 20L);
    }
}
