package com.abilitycharacters;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;

import java.util.concurrent.ThreadLocalRandom;

/**
 * All damage modifiers: Flux's size trade-offs, Rime's freeze and Ice Spikes, Bolt's 11th-hit crit,
 * Gamble's dice and Jackpot, Gravity's no-fall-damage.
 */
public final class CombatListener implements Listener {

    private final AbilityCharacters plugin;

    public CombatListener(AbilityCharacters plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        AbilityManager abilities = plugin.abilities();
        CharacterManager characters = plugin.characters();
        double mult = 1.0;

        // ---- victim side
        if (e.getEntity() instanceof Player victim) {
            CharacterType victimType = characters.getCharacter(victim);

            // Gravity: Featherfall
            if (victimType == CharacterType.GRAVITY && e.getCause() == DamageCause.FALL) {
                e.setCancelled(true);
                return;
            }
            // Flux: shrunk players take more damage
            if (abilities.scaleMode(victim.getUniqueId()) == AbilityManager.ScaleMode.SHRINK) {
                mult *= abilities.cfg(CharacterType.FLUX, 1, "damage-taken-multiplier", 1.05);
            }
        }

        // ---- attacker side
        if (e instanceof EntityDamageByEntityEvent byEntity) {
            Player attacker = resolveAttacker(byEntity.getDamager());
            if (attacker != null && !attacker.equals(e.getEntity())) {
                CharacterType at = characters.getCharacter(attacker);
                boolean melee = byEntity.getDamager() instanceof Player && e.getCause() == DamageCause.ENTITY_ATTACK;

                if (at == CharacterType.FLUX && abilities.scaleMode(attacker.getUniqueId()) == AbilityManager.ScaleMode.GROW) {
                    mult *= abilities.cfg(CharacterType.FLUX, 2, "damage-dealt-multiplier", 1.075);
                }

                // Gamble: a Jackpot makes every hit stronger while it lasts.
                if (at == CharacterType.GAMBLE && abilities.isJackpot(attacker.getUniqueId())) {
                    mult *= abilities.cfg(CharacterType.GAMBLE, 2, "jackpot-damage-multiplier", 1.5);
                }

                if (e.getEntity() instanceof LivingEntity target) {
                    // Gamble: a ready dice roll boosts the next hit.
                    double diceMult = abilities.consumeDice(attacker);
                    if (diceMult != 1.0) {
                        mult *= diceMult;
                        attacker.sendActionBar(Component.text("Dice hit: " + Math.round(diceMult * 100) + "% damage", NamedTextColor.GOLD));
                    }

                    // Rime: Flash Freeze freezes the next entity hit.
                    if (abilities.consumeArmed(attacker)) {
                        abilities.freeze(target, abilities.cfg(CharacterType.RIME, 1, "freeze-duration", 1.25));
                    }

                    if (melee && at == CharacterType.RIME) {
                        double chance = abilities.passive(CharacterType.RIME, "chance", 0.125);
                        if (ThreadLocalRandom.current().nextDouble() < chance) {
                            mult *= abilities.passive(CharacterType.RIME, "damage-multiplier", 1.25);
                            Location l = target.getLocation().add(0, target.getHeight() / 2, 0);
                            target.getWorld().spawnParticle(Particle.SNOWFLAKE, l, 25, 0.3, 0.4, 0.3, 0.08);
                            target.getWorld().spawnParticle(Particle.ITEM_SNOWBALL, l, 15, 0.3, 0.4, 0.3, 0.05);
                            target.getWorld().playSound(l, Sound.BLOCK_GLASS_BREAK, 0.8f, 1.4f);
                        }
                    }

                    if (melee && at == CharacterType.BOLT) {
                        int needed = (int) abilities.passive(CharacterType.BOLT, "hits-required", 11);
                        int hits = abilities.addHit(attacker.getUniqueId());
                        if (hits >= needed) {
                            abilities.resetHits(attacker.getUniqueId());
                            mult *= plugin.getConfig().getDouble("settings.crit-multiplier", 1.5);
                            mult *= abilities.passive(CharacterType.BOLT, "damage-multiplier", 1.15);
                            Location l = target.getLocation();
                            target.getWorld().strikeLightningEffect(l); // visual only
                            target.getWorld().spawnParticle(Particle.CRIT, l.clone().add(0, target.getHeight() / 2, 0),
                                    30, 0.3, 0.4, 0.3, 0.3);
                            attacker.sendActionBar(Component.text("Overcharge!", NamedTextColor.YELLOW));
                        } else {
                            attacker.sendActionBar(Component.text("Overcharge " + hits + "/" + needed, NamedTextColor.GRAY));
                        }
                    }
                }
            }
        }

        if (mult != 1.0) {
            e.setDamage(e.getDamage() * mult);
        }
    }

    // ------------------------------------------------------------------ Jackpot immortality

    /**
     * While a Jackpot lasts the Gambler takes no damage at all. Like vanilla invulnerability, falling into
     * the void and /kill still work. It is cancelled early (so attackers don't waste a dice roll or freeze on
     * it) and again at the end in case another plugin un-cancelled the event.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJackpotShieldEarly(EntityDamageEvent e) {
        shield(e);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJackpotShieldLate(EntityDamageEvent e) {
        shield(e);
    }

    private void shield(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (!plugin.abilities().isJackpot(p.getUniqueId())) return;
        DamageCause cause = e.getCause();
        if (cause == DamageCause.VOID || cause == DamageCause.KILL) return;
        e.setCancelled(true);
    }

    private static Player resolveAttacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }

    // ------------------------------------------------------------------ frozen players can't move at all

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!plugin.abilities().isFrozen(e.getPlayer().getUniqueId())) return;
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null) return;
        if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) {
            Location pinned = from.clone();
            pinned.setYaw(to.getYaw());
            pinned.setPitch(to.getPitch());
            e.setTo(pinned); // looking around is still allowed
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        TeleportCause cause = e.getCause();
        if ((cause == TeleportCause.ENDER_PEARL || cause == TeleportCause.CHORUS_FRUIT)
                && plugin.abilities().isFrozen(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
        }
    }
}
