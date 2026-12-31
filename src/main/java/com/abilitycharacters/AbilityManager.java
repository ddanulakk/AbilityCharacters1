package com.abilitycharacters;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.data.BlockData;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Cooldowns plus the implementation of all eight abilities. */
public final class AbilityManager {

    public enum ScaleMode { SHRINK, GROW }

    private static final class FreezeData {
        final LivingEntity entity;
        final boolean hadAI;
        long endMs;

        FreezeData(LivingEntity entity, boolean hadAI, long endMs) {
            this.entity = entity;
            this.hadAI = hadAI;
            this.endMs = endMs;
        }
    }

    private final AbilityCharacters plugin;

    private final Map<UUID, long[]> cooldowns = new HashMap<>();
    private final Map<UUID, Long> armedFreeze = new HashMap<>();
    private final Map<UUID, ScaleMode> scaleModes = new HashMap<>();
    private final Map<UUID, BukkitTask> scaleTasks = new HashMap<>();
    private final Map<UUID, BukkitTask> storms = new HashMap<>();
    private final Map<UUID, FreezeData> frozen = new HashMap<>();
    private final Map<UUID, Integer> hitCounters = new HashMap<>();
    private BukkitTask freezeTask;
    private final Map<UUID, Dice> dice = new HashMap<>();
    private final Map<UUID, Long> jackpotEnd = new HashMap<>();
    private final Map<UUID, BukkitTask> jackpotTasks = new HashMap<>();

    public AbilityManager(AbilityCharacters plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ config helpers

    public double cfg(CharacterType t, int slot, String key, double def) {
        return plugin.getConfig().getDouble("characters." + t.id() + ".ability" + slot + "." + key, def);
    }

    public double passive(CharacterType t, String key, double def) {
        return plugin.getConfig().getDouble("characters." + t.id() + ".passive." + key, def);
    }

    // ------------------------------------------------------------------ entry point

    /** slot 1 = offhand key, slot 2 = sneak + offhand key. */
    public void use(Player p, int slot) {
        CharacterType t = plugin.characters().getCharacter(p);
        if (t == null || (slot != 1 && slot != 2)) return;

        long now = System.currentTimeMillis();
        long[] cd = cooldowns.computeIfAbsent(p.getUniqueId(), k -> new long[2]);
        long remaining = cd[slot - 1] - now;
        if (remaining > 0) {
            p.sendActionBar(Component.text(t.abilityName(slot) + " is on cooldown: "
                    + String.format("%.1f", remaining / 1000.0) + "s", NamedTextColor.RED));
            return;
        }

        boolean ok = switch (t) {
            case VOID -> slot == 1 ? glow(p, t) : domain(p, t, DomainManager.Style.VOID);
            case FLUX -> slot == 1 ? scale(p, t, 1, ScaleMode.SHRINK) : scale(p, t, 2, ScaleMode.GROW);
            case RIME -> slot == 1 ? armFreeze(p, t) : domain(p, t, DomainManager.Style.RIME);
            case BOLT -> slot == 1 ? thunderclap(p, t) : storm(p, t);
            case GAMBLE -> slot == 1 ? gambit(p, t) : diceRoll(p, t);
            case GRAVITY -> slot == 1 ? singularity(p, t) : zeroG(p, t);
        };

        if (ok) {
            cd[slot - 1] = now + (long) (cfg(t, slot, "cooldown", 20) * 1000);
        }
    }

    // ------------------------------------------------------------------ Umbra

    private boolean glow(Player p, CharacterType t) {
        double radius = cfg(t, 1, "radius", 10);
        int ticks = (int) (cfg(t, 1, "duration", 10) * 20);
        Location loc = p.getLocation();
        World world = p.getWorld();

        for (Entity e : world.getNearbyEntities(loc, radius, radius, radius)) {
            if (e.equals(p)) continue; // Revelation never lights up the user
            if (e.getLocation().distanceSquared(loc) > radius * radius) continue;
            if (e instanceof Player other && other.getGameMode() == GameMode.SPECTATOR) continue;
            if (e instanceof LivingEntity le) {
                le.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, ticks, 0, false, false, false));
            } else if (!e.isGlowing()) {
                e.setGlowing(true);
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (e.isValid()) e.setGlowing(false);
                }, ticks);
            }
        }
        world.playSound(loc, Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.5f);
        world.spawnParticle(Particle.END_ROD, loc.clone().add(0, 1, 0), 60, 0.6, 0.8, 0.6, 0.15);
        return true;
    }

    private boolean domain(Player p, CharacterType t, DomainManager.Style style) {
        boolean rime = style == DomainManager.Style.RIME;
        String error = plugin.domains().create(p, style,
                cfg(t, 2, "radius", rime ? 15 : 10),
                (int) cfg(t, 2, "wall-thickness", 2),
                (int) (cfg(t, 2, "duration", rime ? 20 : 15) * 20),
                (int) cfg(t, 2, "blocks-per-tick", 1200),
                rime ? (int) cfg(t, 2, "slowness-amplifier", 1) : -1,   // Rime slows, Void doesn't
                rime ? 0.0 : cfg(t, 2, "damage-per-second", 1.0));      // Void hurts, Rime doesn't
        if (error != null) {
            p.sendActionBar(Component.text(error, NamedTextColor.RED));
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ Flux

    private boolean scale(Player p, CharacterType t, int slot, ScaleMode mode) {
        AttributeInstance inst = p.getAttribute(Attribute.SCALE);
        if (inst == null) return false;
        UUID id = p.getUniqueId();

        clearScale(id); // switching between shrink and grow replaces the old one

        double factor = cfg(t, slot, "scale", mode == ScaleMode.SHRINK ? 0.75 : 1.25);
        inst.addTransientModifier(new AttributeModifier(plugin.scaleKey(), factor - 1.0,
                AttributeModifier.Operation.ADD_SCALAR));
        scaleModes.put(id, mode);

        int ticks = (int) (cfg(t, slot, "duration", 20) * 20);
        scaleTasks.put(id, Bukkit.getScheduler().runTaskLater(plugin, () -> clearScale(id), ticks));

        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_EVOKER_CAST_SPELL, 1f, mode == ScaleMode.SHRINK ? 1.6f : 0.6f);
        p.getWorld().spawnParticle(Particle.WITCH, p.getLocation().add(0, 1, 0), 40, 0.4, 0.7, 0.4, 0.1);
        return true;
    }

    public void clearScale(UUID id) {
        BukkitTask task = scaleTasks.remove(id);
        if (task != null) task.cancel();
        scaleModes.remove(id);
        Player p = Bukkit.getPlayer(id);
        if (p == null) return;
        AttributeInstance inst = p.getAttribute(Attribute.SCALE);
        if (inst == null) return;
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) {
            if (plugin.scaleKey().equals(m.getKey())) inst.removeModifier(m);
        }
    }

    public ScaleMode scaleMode(UUID id) {
        return scaleModes.get(id);
    }

    // ------------------------------------------------------------------ Rime

    private boolean armFreeze(Player p, CharacterType t) {
        long timeout = (long) (cfg(t, 1, "armed-timeout", 10) * 1000);
        armedFreeze.put(p.getUniqueId(), System.currentTimeMillis() + timeout);
        p.sendActionBar(Component.text("Frostbrand charged: your next hit freezes its target.", NamedTextColor.AQUA));
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_GLASS_BREAK, 1f, 1.8f);
        p.getWorld().spawnParticle(Particle.SNOWFLAKE, p.getLocation().add(0, 1, 0), 40, 0.4, 0.7, 0.4, 0.05);
        return true;
    }

    /** True (once) if the player has a charged freeze waiting. */
    public boolean consumeArmed(Player p) {
        Long end = armedFreeze.remove(p.getUniqueId());
        return end != null && end > System.currentTimeMillis();
    }

    public void freeze(LivingEntity target, double seconds) {
        long end = System.currentTimeMillis() + (long) (seconds * 1000);
        FreezeData existing = frozen.get(target.getUniqueId());
        if (existing != null) {
            existing.endMs = Math.max(existing.endMs, end);
        } else {
            boolean hadAI = true;
            if (!(target instanceof Player)) {
                hadAI = target.hasAI();
                target.setAI(false);
            }
            frozen.put(target.getUniqueId(), new FreezeData(target, hadAI, end));
        }
        target.getWorld().playSound(target.getLocation(), Sound.BLOCK_GLASS_BREAK, 1f, 0.8f);
        ensureFreezeTask();
    }

    public boolean isFrozen(UUID id) {
        FreezeData d = frozen.get(id);
        return d != null && d.endMs > System.currentTimeMillis();
    }

    private void ensureFreezeTask() {
        if (freezeTask != null) return;
        freezeTask = new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                tick++;
                long now = System.currentTimeMillis();
                BlockData ice = Material.ICE.createBlockData();
                Iterator<Map.Entry<UUID, FreezeData>> it = frozen.entrySet().iterator();
                while (it.hasNext()) {
                    FreezeData d = it.next().getValue();
                    if (!d.entity.isValid() || now >= d.endMs) {
                        releaseFreeze(d);
                        it.remove();
                        continue;
                    }
                    d.entity.setVelocity(new Vector(0, 0, 0));
                    if (tick % 4 == 0) {
                        Location l = d.entity.getLocation().add(0, d.entity.getHeight() / 2, 0);
                        d.entity.getWorld().spawnParticle(Particle.BLOCK, l, 12, 0.3, d.entity.getHeight() / 2, 0.3, 0.0, ice);
                        d.entity.getWorld().spawnParticle(Particle.SNOWFLAKE, l, 6, 0.3, d.entity.getHeight() / 2, 0.3, 0.02);
                    }
                }
                if (frozen.isEmpty()) {
                    cancel();
                    freezeTask = null;
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void releaseFreeze(FreezeData d) {
        if (!(d.entity instanceof Player) && d.hadAI && d.entity.isValid()) d.entity.setAI(true);
    }

    // ------------------------------------------------------------------ Tempest

    private boolean thunderclap(Player p, CharacterType t) {
        double radius = cfg(t, 1, "radius", 8);
        double strength = cfg(t, 1, "strength", 1.8);
        Location loc = p.getLocation();
        World world = p.getWorld();

        world.strikeLightningEffect(loc); // visual + sound only: no damage, no fire

        for (Entity e : world.getNearbyEntities(loc, radius, radius, radius)) {
            if (e.equals(p) || !(e instanceof LivingEntity)) continue;
            if (e instanceof Player other && other.getGameMode() == GameMode.SPECTATOR) continue;
            if (e.getLocation().distanceSquared(loc) > radius * radius) continue;
            Vector dir = e.getLocation().toVector().subtract(loc.toVector());
            dir.setY(0);
            if (dir.lengthSquared() < 1.0E-4) {
                dir = new Vector(ThreadLocalRandom.current().nextDouble() - 0.5, 0, ThreadLocalRandom.current().nextDouble() - 0.5);
                if (dir.lengthSquared() < 1.0E-4) dir = new Vector(1, 0, 0);
            }
            dir.normalize().multiply(strength).setY(0.55);
            e.setVelocity(dir);
        }
        world.spawnParticle(Particle.ELECTRIC_SPARK, loc.clone().add(0, 1, 0), 80, 0.5, 0.8, 0.5, 0.4);

        // From outside a domain clash, close to its wall, this cracks the domain.
        plugin.domains().onThunderclap(p);
        return true;
    }

    private boolean storm(Player p, CharacterType t) {
        UUID id = p.getUniqueId();
        BukkitTask old = storms.remove(id);
        if (old != null) old.cancel();

        double radius = cfg(t, 2, "radius", 10);
        int seconds = (int) cfg(t, 2, "duration", 15);
        double damage = cfg(t, 2, "damage-per-second", 1.0);
        int decorative = (int) cfg(t, 2, "decorative-strikes", 2);
        Location center = p.getLocation().clone();
        World world = center.getWorld();

        storms.put(id, new BukkitRunnable() {
            int elapsed = 0;

            @Override
            public void run() {
                Player owner = Bukkit.getPlayer(id);
                if (elapsed >= seconds || owner == null || owner.isDead() || !owner.isOnline()) {
                    cancel();
                    storms.remove(id);
                    return;
                }
                elapsed++;
                ThreadLocalRandom rnd = ThreadLocalRandom.current();

                // the storm's footprint
                for (int i = 0; i < 40; i++) {
                    double a = i * (Math.PI * 2 / 40);
                    world.spawnParticle(Particle.CLOUD, center.getX() + Math.cos(a) * radius, center.getY() + 0.3,
                            center.getZ() + Math.sin(a) * radius, 1, 0, 0, 0, 0);
                }

                // one strike on every enemy inside, half a heart each
                for (LivingEntity le : world.getNearbyLivingEntities(center, radius)) {
                    if (le.getUniqueId().equals(id) || le instanceof ArmorStand || le.isDead()) continue;
                    if (le instanceof Player other && other.getGameMode() == GameMode.SPECTATOR) continue;
                    if (le.getLocation().distanceSquared(center) > radius * radius) continue;
                    world.strikeLightningEffect(le.getLocation());
                    DamageSource src = DamageSource.builder(DamageType.LIGHTNING_BOLT).withCausingEntity(owner).build();
                    le.damage(damage, src);
                }

                // a couple of extra bolts on empty ground so the storm looks alive
                for (int i = 0; i < decorative; i++) {
                    double a = rnd.nextDouble() * Math.PI * 2;
                    double r = Math.sqrt(rnd.nextDouble()) * radius;
                    world.strikeLightningEffect(center.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r));
                }
            }
        }.runTaskTimer(plugin, 0L, 20L));

        return true;
    }

    // ------------------------------------------------------------------ Gamble

    /**
     * Costs health directly with setHealth, so there is no damage event and no hurt animation.
     * Refuses if it would kill you.
     */
    private boolean gambit(Player p, CharacterType t) {
        double cost = cfg(t, 1, "health-cost", 5.0);
        double hp = p.getHealth();
        if (hp <= cost) {
            p.sendActionBar(Component.text("Not enough health for Gambit.", NamedTextColor.RED));
            return false;
        }
        p.setHealth(hp - cost);

        int ticks = (int) (cfg(t, 1, "duration", 10) * 20);
        p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, ticks,
                (int) cfg(t, 1, "strength-amplifier", 2), false, true, true));
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks,
                (int) cfg(t, 1, "speed-amplifier", 1), false, true, true));

        p.sendActionBar(Component.text("Gambit: -" + (cost / 2) + " hearts, Strength III + Speed II", NamedTextColor.GOLD));
        Location body = p.getLocation().add(0, 1, 0);
        p.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, body.clone().add(0, 0.8, 0), 6, 0.3, 0.2, 0.3, 0);
        p.getWorld().spawnParticle(Particle.CRIT, body, 30, 0.4, 0.7, 0.4, 0.3);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 0.7f);
        return true;
    }

    private record Dice(double multiplier, long expiresAt) {}

    private static final NamedTextColor[] DICE_COLORS = {
            NamedTextColor.RED, NamedTextColor.GOLD, NamedTextColor.YELLOW,
            NamedTextColor.GREEN, NamedTextColor.AQUA, NamedTextColor.LIGHT_PURPLE};

    /**
     * Rolls 1 to 6. A 6 earns another roll right away; three 6s in a row is a JACKPOT.
     * The next hit within the window uses the best number rolled in the chain, so a bonus roll can
     * never make it worse. Feedback is title, action bar and particles only.
     */
    private boolean diceRoll(Player p, CharacterType t) {
        java.util.List<Double> table = plugin.getConfig().getDoubleList("characters.gamble.ability2.multipliers");
        if (table.size() != 6) table = java.util.List.of(1.0, 1.25, 1.5, 1.75, 2.0, 3.0);

        int sixesForJackpot = Math.max(1, (int) cfg(t, 2, "jackpot-sixes", 3));
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        StringBuilder chain = new StringBuilder();
        int best = 0;
        int streak = 0;
        int rolls = 0;
        boolean jackpot = false;
        while (true) {
            int roll = rnd.nextInt(1, 7);
            rolls++;
            if (chain.length() > 0) chain.append(", ");
            chain.append(roll);
            best = Math.max(best, roll);
            if (roll != 6) break;                 // anything but a 6 ends the chain
            streak++;
            if (streak >= sixesForJackpot) {      // 6, 6, 6: Jackpot
                jackpot = true;
                break;
            }
        }

        double mult = table.get(best - 1);
        long windowMs = (long) (cfg(t, 2, "duration", 3) * 1000);
        UUID id = p.getUniqueId();
        Dice entry = new Dice(mult, System.currentTimeMillis() + windowMs);
        dice.put(id, entry);

        int pct = (int) Math.round(mult * 100);
        NamedTextColor color = DICE_COLORS[best - 1];
        Location body = p.getLocation().add(0, 1, 0);

        if (jackpot) {
            startJackpot(p, t);
        } else {
            p.showTitle(Title.title(
                    Component.text(String.valueOf(best), color, TextDecoration.BOLD),
                    Component.text("Rolls: " + chain + "  |  next hit deals " + pct + "%", NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1400), Duration.ofMillis(300))));
            p.sendActionBar(Component.text("Dice Roll: " + chain + " (" + pct + "%)", color));
        }

        p.getWorld().spawnParticle(Particle.CRIT, body, best * 8, 0.5, 0.8, 0.5, 0.2);
        if (best == 1) p.getWorld().spawnParticle(Particle.LARGE_SMOKE, body, 20, 0.4, 0.6, 0.4, 0.02);
        if (best == 6) p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, body, 40, 0.4, 0.7, 0.4, 0.3);
        if (rolls > 1) p.getWorld().spawnParticle(Particle.END_ROD, body, 25 * (rolls - 1), 0.5, 0.8, 0.5, 0.1); // bonus rolls
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 0.6f + best * 0.15f);

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (dice.get(id) == entry) { // never used
                dice.remove(id);
                Player pl = Bukkit.getPlayer(id);
                if (pl != null && !isJackpot(id)) pl.sendActionBar(Component.text("Your roll fizzled out.", NamedTextColor.GRAY));
            }
        }, windowMs / 50);
        return true;
    }

    /** Returns the multiplier of a ready dice roll (and uses it up), or 1.0. */
    public double consumeDice(Player p) {
        Dice d = dice.remove(p.getUniqueId());
        return d != null && d.expiresAt() > System.currentTimeMillis() ? d.multiplier() : 1.0;
    }

    // ------------------------------------------------------------------ Jackpot

    /** Three 6s in a row: immortal and every hit deals extra damage for a short time. */
    private void startJackpot(Player p, CharacterType t) {
        UUID id = p.getUniqueId();
        endJackpot(id, false);

        double seconds = cfg(t, 2, "jackpot-duration", 11.4);
        double dmg = cfg(t, 2, "jackpot-damage-multiplier", 1.5);
        long endMs = System.currentTimeMillis() + (long) (seconds * 1000);
        jackpotEnd.put(id, endMs);

        p.showTitle(Title.title(
                Component.text("JACKPOT!", NamedTextColor.GOLD, TextDecoration.BOLD),
                Component.text("Immortal for " + seconds + "s  |  every hit deals " + Math.round(dmg * 100) + "%", NamedTextColor.YELLOW),
                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(2200), Duration.ofMillis(500))));
        p.getWorld().playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.5f, 1f);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.5f, 1.4f);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 120, 0.6, 1.0, 0.6, 0.5);

        Particle.DustOptions gold = new Particle.DustOptions(Color.fromRGB(255, 200, 0), 1.4f);
        jackpotTasks.put(id, new BukkitRunnable() {
            int steps = 0;

            @Override
            public void run() {
                Player pl = Bukkit.getPlayer(id);
                long left = endMs - System.currentTimeMillis();
                if (pl == null || !pl.isOnline() || left <= 0) {
                    cancel();
                    endJackpot(id, true);
                    return;
                }
                steps++;
                Location l = pl.getLocation().add(0, 1, 0);
                pl.getWorld().spawnParticle(Particle.DUST, l, 8, 0.45, 0.8, 0.45, 0, gold);
                if (steps % 3 == 0) pl.getWorld().spawnParticle(Particle.END_ROD, l, 2, 0.4, 0.8, 0.4, 0.02);
                if (steps % 4 == 0) {
                    pl.sendActionBar(Component.text("JACKPOT  " + String.format("%.1f", left / 1000.0) + "s",
                            NamedTextColor.GOLD, TextDecoration.BOLD));
                }
            }
        }.runTaskTimer(plugin, 0L, 5L));
    }

    public void endJackpot(UUID id, boolean notify) {
        jackpotEnd.remove(id);
        BukkitTask task = jackpotTasks.remove(id);
        if (task != null) task.cancel();
        if (notify) {
            Player pl = Bukkit.getPlayer(id);
            if (pl != null) pl.sendActionBar(Component.text("The jackpot is over.", NamedTextColor.GRAY));
        }
    }

    public boolean isJackpot(UUID id) {
        Long end = jackpotEnd.get(id);
        return end != null && end > System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ Gravity

    private boolean singularity(Player p, CharacterType t) {
        double radius = cfg(t, 1, "radius", 10);
        double strength = cfg(t, 1, "strength", 1.5);
        Location loc = p.getLocation();
        World world = p.getWorld();

        for (Entity e : world.getNearbyEntities(loc, radius, radius, radius)) {
            if (e.equals(p) || !(e instanceof LivingEntity) || e instanceof ArmorStand) continue;
            if (e instanceof Player other && other.getGameMode() == GameMode.SPECTATOR) continue;
            Vector toUser = loc.toVector().subtract(e.getLocation().toVector());
            double dist = toUser.length();
            if (dist > radius || dist < 0.5) continue;
            // Slow down near the user so targets land beside you instead of flying past.
            toUser.normalize().multiply(Math.min(strength, 0.3 + dist * 0.2)).setY(0.25);
            e.setVelocity(toUser);
        }
        for (int i = 0; i < 48; i++) {
            double a = i * (Math.PI * 2 / 48);
            world.spawnParticle(Particle.REVERSE_PORTAL, loc.getX() + Math.cos(a) * radius * 0.7, loc.getY() + 1,
                    loc.getZ() + Math.sin(a) * radius * 0.7, 2, 0.1, 0.3, 0.1, 0.05);
        }
        world.playSound(loc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.5f);
        return true;
    }

    private boolean zeroG(Player p, CharacterType t) {
        double radius = cfg(t, 2, "radius", 8);
        int ticks = (int) (cfg(t, 2, "duration", 3) * 20);
        Location loc = p.getLocation();
        World world = p.getWorld();

        for (LivingEntity le : world.getNearbyLivingEntities(loc, radius)) {
            if (le.equals(p) || le instanceof ArmorStand) continue;
            if (le instanceof Player other && other.getGameMode() == GameMode.SPECTATOR) continue;
            if (le.getLocation().distanceSquared(loc) > radius * radius) continue;
            le.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, ticks, 0, false, true, true));
            world.spawnParticle(Particle.CLOUD, le.getLocation().add(0, 0.2, 0), 12, 0.3, 0.1, 0.3, 0.02);
        }
        world.playSound(loc, Sound.BLOCK_BEACON_POWER_SELECT, 1.2f, 0.6f);
        return true;
    }

    // ------------------------------------------------------------------ hit counter (Bolt passive)

    public int addHit(UUID id) {
        return hitCounters.merge(id, 1, Integer::sum);
    }

    public void resetHits(UUID id) {
        hitCounters.remove(id);
    }

    // ------------------------------------------------------------------ cleanup

    /** Ends anything timed that belongs to this player (scale, storm, domain, charged freeze). */
    public void clearTemporary(UUID id) {
        clearScale(id);
        armedFreeze.remove(id);
        BukkitTask s = storms.remove(id);
        if (s != null) s.cancel();
        plugin.domains().endAllOf(id);
        endJackpot(id, false);
    }

    /** Full reset: temporary state, cooldowns, counters. Used on reroll and quit. */
    public void clearAll(UUID id) {
        clearTemporary(id);
        cooldowns.remove(id);
        hitCounters.remove(id);
        dice.remove(id);
        FreezeData d = frozen.remove(id);
        if (d != null) releaseFreeze(d);
    }

    public void shutdown() {
        for (UUID id : new ArrayList<>(scaleTasks.keySet())) clearScale(id);
        for (BukkitTask t : storms.values()) t.cancel();
        storms.clear();
        for (BukkitTask t : jackpotTasks.values()) t.cancel();
        jackpotTasks.clear();
        jackpotEnd.clear();
        if (freezeTask != null) freezeTask.cancel();
        for (FreezeData d : frozen.values()) releaseFreeze(d);
        frozen.clear();
    }
}
