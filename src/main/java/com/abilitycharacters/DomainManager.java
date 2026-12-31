package com.abilitycharacters;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.GameMode;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Domain Expansion: a hollow, indestructible sphere built out of blocks.
 *
 * Every block the shell replaces is remembered (and journaled to disk) so the terrain is put
 * back exactly when the domain ends, on shutdown, or after a crash.
 */
public final class DomainManager {

    public enum Style { VOID, RIME }

    private record Placed(int x, int y, int z, BlockData original) {}

    private static final class Domain {
        final UUID id = UUID.randomUUID();
        final UUID owner;
        final World world;
        final double cx, cy, cz;
        final double inner, outer;
        final Style style;
        final int durationTicks;
        final int blocksPerTick;
        final int slownessAmp;
        final double damagePerSecond;
        final List<Placed> placed = new ArrayList<>();
        final Set<Long> keys = new HashSet<>();
        final Random rng = new Random();
        final Path journal;
        BukkitTask buildTask, tickTask, restoreTask;
        boolean ending;

        // ---- domain clash state
        final long createdMs = System.currentTimeMillis();
        /** The domain this one is clashing with (null when not in a clash). */
        Domain partner;
        /** Set while this domain collapses: the former clash partner that must patch its wall afterwards. */
        Domain survivor;
        /** Wall positions this domain owns but couldn't fill because the partner occupied or opened them. */
        final List<int[]> deferred = new ArrayList<>();
        int lifeTicks, clashTicks, strikes;

        Domain(UUID owner, World world, double cx, double cy, double cz, double inner, double outer,
               Style style, int durationTicks, int blocksPerTick, int slownessAmp, double damagePerSecond, Path journal) {
            this.owner = owner;
            this.world = world;
            this.cx = cx;
            this.cy = cy;
            this.cz = cz;
            this.inner = inner;
            this.outer = outer;
            this.style = style;
            this.durationTicks = durationTicks;
            this.blocksPerTick = blocksPerTick;
            this.slownessAmp = slownessAmp;
            this.damagePerSecond = damagePerSecond;
            this.journal = journal;
        }

        boolean contains(Location l) {
            if (!l.getWorld().equals(world)) return false;
            double dx = l.getX() - cx, dy = l.getY() - cy, dz = l.getZ() - cz;
            return dx * dx + dy * dy + dz * dz <= outer * outer;
        }
    }

    private final AbilityCharacters plugin;
    private final Path journalDir;
    private final Map<UUID, Domain> byOwner = new HashMap<>();
    private final List<Domain> all = new ArrayList<>();
    private final Map<UUID, Map<Long, Domain>> protectedBlocks = new HashMap<>();

    public DomainManager(AbilityCharacters plugin) {
        this.plugin = plugin;
        this.journalDir = plugin.getDataFolder().toPath().resolve("journal");
        try {
            Files.createDirectories(journalDir);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not create journal folder: " + e);
        }
    }

    // ------------------------------------------------------------------ public API

    /** Returns null on success, otherwise a message explaining why the domain couldn't open. */
    public String create(Player owner, Style style, double radius, int wallThickness, int durationTicks,
                         int blocksPerTick, int slownessAmp, double damagePerSecond) {
        UUID oid = owner.getUniqueId();
        if (byOwner.containsKey(oid)) return "Your domain is already active.";

        World world = owner.getWorld();
        Location loc = owner.getLocation();
        double cx = loc.getBlockX() + 0.5;
        double cy = loc.getBlockY() + 1.0;
        double cz = loc.getBlockZ() + 0.5;
        // One block of margin so nobody standing right at the edge ends up inside the wall.
        double inner = radius + 1.0;
        double outer = inner + Math.max(1, wallThickness);

        List<Domain> inReach = new ArrayList<>();
        for (Domain other : all) {
            if (!other.world.equals(world)) continue;
            double dx = other.cx - cx, dy = other.cy - cy, dz = other.cz - cz;
            double min = other.outer + outer + 1;
            if (dx * dx + dy * dy + dz * dz < min * min) inReach.add(other);
        }

        // Opening a domain within reach of one that is brand new starts a clash. Otherwise it's refused.
        Domain clashWith = null;
        if (!inReach.isEmpty()) {
            long windowMs = (long) (plugin.getConfig().getDouble("clash.window-seconds", 1.5) * 1000);
            Domain other = inReach.get(0);
            boolean clashable = inReach.size() == 1 && !other.ending && other.partner == null
                    && System.currentTimeMillis() - other.createdMs < windowMs;
            if (!clashable) return "Too close to another domain.";
            clashWith = other;
        }

        Path journal = journalDir.resolve(UUID.randomUUID() + ".txt");
        Domain d = new Domain(oid, world, cx, cy, cz, inner, outer, style, durationTicks,
                Math.max(100, blocksPerTick), slownessAmp, damagePerSecond, journal);

        List<int[]> targets = computeShell(d);
        all.add(d);
        byOwner.put(oid, d);

        world.playSound(new Location(world, cx, cy, cz),
                style == Style.VOID ? Sound.ENTITY_WITHER_SPAWN : Sound.ENTITY_PLAYER_HURT_FREEZE, 1.2f, 0.7f);
        owner.sendActionBar(Component.text(style == Style.VOID ? "Domain Expansion: Void" : "Domain Expansion: Absolute Zero",
                style == Style.VOID ? NamedTextColor.DARK_GRAY : NamedTextColor.AQUA));

        if (clashWith != null) startClash(clashWith, d);

        startBuild(d, targets);
        startTick(d);
        return null;
    }

    // ------------------------------------------------------------------ domain clash

    /**
     * Two domains opened within reach of each other: their cavities merge into one shared space.
     * Both walls become one outer wall (the interior parts of each wall are removed), everyone in
     * either cavity is trapped, and both domains keep applying their own effects.
     */
    private void startClash(Domain older, Domain newer) {
        older.partner = newer;
        newer.partner = older;
        carve(older, newer);

        Location a = new Location(older.world, older.cx, older.cy, older.cz);
        Location b = new Location(newer.world, newer.cx, newer.cy, newer.cz);
        older.world.playSound(a, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.5f, 0.6f);
        older.world.playSound(b, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.5f, 0.6f);

        Title title = Title.title(
                Component.text("DOMAIN CLASH", NamedTextColor.RED, TextDecoration.BOLD),
                Component.text("Trapped until one owner falls or a domain is cracked", NamedTextColor.GRAY));
        for (Player p : older.world.getPlayers()) {
            Location l = p.getLocation();
            if (older.contains(l) || newer.contains(l)) p.showTitle(title);
        }
    }

    /** Opens the part of {@code d}'s wall that lies inside {@code other}'s cavity. */
    private void carve(Domain d, Domain other) {
        double r2 = other.inner * other.inner;
        Map<Long, Domain> wmap = protectedBlocks.get(d.world.getUID());
        Iterator<Placed> it = d.placed.iterator();
        while (it.hasNext()) {
            Placed pl = it.next();
            double dx = pl.x() + 0.5 - other.cx, dy = pl.y() + 0.5 - other.cy, dz = pl.z() + 0.5 - other.cz;
            if (dx * dx + dy * dy + dz * dz >= r2) continue;
            restore(d, pl);
            long key = pack(pl.x(), pl.y(), pl.z());
            d.keys.remove(key);
            if (wmap != null) wmap.remove(key);
            d.deferred.add(new int[]{pl.x(), pl.y(), pl.z()});
            it.remove();
        }
    }

    /** After a clash partner is gone, fill in the wall sections that were left open or unbuilt. */
    private void buildDeferred(Domain d) {
        if (d.ending || d.deferred.isEmpty()) return;
        List<int[]> todo = new ArrayList<>(d.deferred);
        d.deferred.clear();
        StringBuilder journal = new StringBuilder();
        for (int[] pos : todo) placeBlock(d, pos, journal);
        appendJournal(d, journal);
    }

    /**
     * Called after a Thunderclap. A Bolt user standing OUTSIDE a clash, close enough to its wall, cracks the
     * nearest clashing domain. Enough strikes cancel that domain and end the clash.
     */
    public void onThunderclap(Player striker) {
        int required = (int) plugin.getConfig().getDouble("clash.strikes-required", 4);
        double range = plugin.getConfig().getDouble("clash.strike-range", 6);
        Location loc = striker.getLocation();

        Domain target = null;
        double bestGap = Double.MAX_VALUE;
        for (Domain d : all) {
            if (d.partner == null || d.ending || !d.world.equals(loc.getWorld())) continue;
            double dist = Math.sqrt(sq(loc.getX() - d.cx) + sq(loc.getY() - d.cy) + sq(loc.getZ() - d.cz));
            if (dist < d.inner) return; // standing inside the clash doesn't count
            double gap = Math.max(0, dist - d.outer);
            if (gap <= range && gap < bestGap) {
                bestGap = gap;
                target = d;
            }
        }
        if (target == null) return;

        target.strikes++;
        double dx = loc.getX() - target.cx, dy = loc.getY() - target.cy, dz = loc.getZ() - target.cz;
        double len = Math.max(1e-6, Math.sqrt(dx * dx + dy * dy + dz * dz));
        Location hit = new Location(target.world, target.cx + dx / len * target.outer,
                target.cy + dy / len * target.outer, target.cz + dz / len * target.outer);
        target.world.spawnParticle(Particle.ELECTRIC_SPARK, hit, 80, 1.2, 1.2, 1.2, 0.5);
        target.world.playSound(hit, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 2f, 0.5f);

        if (target.strikes >= required) {
            target.world.playSound(hit, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 0.8f);
            striker.sendActionBar(Component.text("The domain shatters!", NamedTextColor.YELLOW));
            end(target);
        } else {
            String msg = "The domain cracks (" + target.strikes + "/" + required + ")";
            striker.sendActionBar(Component.text(msg, NamedTextColor.YELLOW));
            for (Player p : target.world.getPlayers()) {
                if (target.contains(p.getLocation()) || (target.partner != null && target.partner.contains(p.getLocation()))) {
                    p.sendActionBar(Component.text(msg, NamedTextColor.RED));
                }
            }
        }
    }

    private void spawnClashParticles(Domain a, Domain b) {
        Random r = a.rng;
        double b2 = b.inner * b.inner;
        int spawned = 0;
        for (int tries = 0; tries < 60 && spawned < 8; tries++) {
            // random point inside A's cavity that is also inside B's cavity
            double x = a.cx + (r.nextDouble() * 2 - 1) * a.inner;
            double y = a.cy + (r.nextDouble() * 2 - 1) * a.inner;
            double z = a.cz + (r.nextDouble() * 2 - 1) * a.inner;
            if (sq(x - a.cx) + sq(y - a.cy) + sq(z - a.cz) > a.inner * a.inner) continue;
            if (sq(x - b.cx) + sq(y - b.cy) + sq(z - b.cz) > b2) continue;
            a.world.spawnParticle(Particle.ELECTRIC_SPARK, x, y, z, 2, 0.2, 0.2, 0.2, 0.1);
            spawned++;
        }
    }

    private static double sq(double v) {
        return v * v;
    }

    public void endAllOf(UUID owner) {
        Domain d = byOwner.get(owner);
        if (d != null) end(d);
    }

    public boolean isProtected(Block b) {
        Map<Long, Domain> m = protectedBlocks.get(b.getWorld().getUID());
        return m != null && m.containsKey(pack(b.getX(), b.getY(), b.getZ()));
    }

    /** True if moving between these two points would enter or leave a domain. */
    public boolean crossesBoundary(Location from, Location to) {
        for (Domain d : all) {
            if (d.ending) continue;
            Domain p = d.partner;
            if (p != null && p.createdMs < d.createdMs) continue; // a clash is judged once, as one big space
            boolean a = d.contains(from) || (p != null && p.contains(from));
            boolean b = d.contains(to) || (p != null && p.contains(to));
            if (a != b) return true;
        }
        return false;
    }

    /** Restores everything immediately. Used on plugin disable. */
    public void shutdown() {
        for (Domain d : new ArrayList<>(all)) {
            if (d.buildTask != null) d.buildTask.cancel();
            if (d.tickTask != null) d.tickTask.cancel();
            if (d.restoreTask != null) d.restoreTask.cancel();
            for (int i = d.placed.size() - 1; i >= 0; i--) restore(d, d.placed.get(i));
            deleteJournal(d);
        }
        all.clear();
        byOwner.clear();
        protectedBlocks.clear();
    }

    /** After a crash the journals still exist: put the original blocks back. */
    public void recoverJournals() {
        if (!Files.isDirectory(journalDir)) return;
        try (Stream<Path> files = Files.list(journalDir)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".txt")).toList()) {
                boolean complete = true;
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = lines.size() - 1; i >= 0; i--) {
                    String[] parts = lines.get(i).split(";", 5);
                    if (parts.length < 5) continue;
                    try {
                        World w = Bukkit.getWorld(UUID.fromString(parts[0]));
                        if (w == null) {
                            complete = false;
                            continue;
                        }
                        BlockData data = Bukkit.createBlockData(parts[4]);
                        w.getBlockAt(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]))
                                .setBlockData(data, false);
                    } catch (IllegalArgumentException ex) {
                        // unreadable line, skip it
                    }
                }
                if (complete) Files.deleteIfExists(file);
                plugin.getLogger().info("Recovered domain journal " + file.getFileName() + " (" + lines.size() + " blocks).");
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Could not read domain journals: " + e);
        }
    }

    // ------------------------------------------------------------------ building

    private List<int[]> computeShell(Domain d) {
        List<int[]> targets = new ArrayList<>();
        int r = (int) Math.ceil(d.outer) + 1;
        int bx = (int) Math.floor(d.cx), by = (int) Math.floor(d.cy), bz = (int) Math.floor(d.cz);
        double in2 = d.inner * d.inner, out2 = d.outer * d.outer;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    int x = bx + dx, y = by + dy, z = bz + dz;
                    if (y < d.world.getMinHeight() || y >= d.world.getMaxHeight()) continue;
                    double ex = x + 0.5 - d.cx, ey = y + 0.5 - d.cy, ez = z + 0.5 - d.cz;
                    double d2 = ex * ex + ey * ey + ez * ez;
                    if (d2 >= in2 && d2 < out2) targets.add(new int[]{x, y, z});
                }
            }
        }
        targets.sort(Comparator.comparingInt(a -> a[1])); // dome rises from the bottom
        return targets;
    }

    private void startBuild(Domain d, List<int[]> targets) {
        d.buildTask = new BukkitRunnable() {
            int idx = 0;

            @Override
            public void run() {
                int end = Math.min(idx + d.blocksPerTick, targets.size());
                StringBuilder journal = new StringBuilder();
                for (; idx < end; idx++) placeBlock(d, targets.get(idx), journal);
                appendJournal(d, journal);
                if (idx >= targets.size()) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void placeBlock(Domain d, int[] pos, StringBuilder journal) {
        Map<Long, Domain> wmap = protectedBlocks.computeIfAbsent(d.world.getUID(), k -> new HashMap<>());
        long key = pack(pos[0], pos[1], pos[2]);

        // During a clash the partner's cavity stays open; we build those wall parts only if the partner goes away.
        Domain p = d.partner;
        if (p != null) {
            double dx = pos[0] + 0.5 - p.cx, dy = pos[1] + 0.5 - p.cy, dz = pos[2] + 0.5 - p.cz;
            if (dx * dx + dy * dy + dz * dz < p.inner * p.inner) {
                d.deferred.add(pos);
                return;
            }
        }
        Domain holder = wmap.get(key);
        if (holder != null) {
            // The partner's wall (or a collapsing former partner's wall) already stands here.
            if (holder == d.partner || holder.ending) d.deferred.add(pos);
            return;
        }

        Block b = d.world.getBlockAt(pos[0], pos[1], pos[2]);
        // Never overwrite containers, signs, etc. (their contents would be lost). They stay, protected.
        if (b.getState(false) instanceof TileState) {
            wmap.put(key, d);
            d.keys.add(key);
            return;
        }

        double t = (pos[1] + 0.5 - (d.cy - d.outer)) / (2 * d.outer);
        Material m = pick(d.style, Math.max(0, Math.min(1, t)), d.rng);

        BlockData original = b.getBlockData();
        d.placed.add(new Placed(pos[0], pos[1], pos[2], original));
        journal.append(d.world.getUID()).append(';').append(pos[0]).append(';').append(pos[1]).append(';')
                .append(pos[2]).append(';').append(original.getAsString()).append('\n');

        b.setBlockData(m.createBlockData(), false);
        wmap.put(key, d);
        d.keys.add(key);
    }

    /** Smooth gradient from the first palette entry at the bottom to the last at the top, with noise. */
    private static Material pick(Style style, double t, Random rng) {
        // Both domains are black: concrete at the bottom fading to wool at the top.
        Material[] palette = new Material[]{Material.BLACK_CONCRETE, Material.BLACK_WOOL};
        double pos = t * (palette.length - 1) + (rng.nextDouble() - 0.5) * 0.9;
        int idx = (int) Math.round(Math.max(0, Math.min(palette.length - 1, pos)));
        return palette[idx];
    }

    // ------------------------------------------------------------------ running

    private void startTick(Domain d) {
        d.tickTask = new BukkitRunnable() {
            int steps = 0;

            @Override
            public void run() {
                steps++;
                Player owner = Bukkit.getPlayer(d.owner);
                if (owner == null || owner.isDead()) { // the owner fell: this domain (and any clash) ends
                    end(d);
                    return;
                }

                Domain partner = d.partner;
                if (partner == null) {
                    d.lifeTicks += 5;
                    if (d.lifeTicks >= d.durationTicks) {
                        end(d);
                        return;
                    }
                } else {
                    // The countdown is frozen during a clash. Optional hard cap from the config.
                    d.clashTicks += 5;
                    double cap = plugin.getConfig().getDouble("clash.max-duration", 0);
                    if (cap > 0 && d.clashTicks >= cap * 20) {
                        end(d);
                        end(partner);
                        return;
                    }
                }

                spawnParticles(d);
                if (partner != null && d.createdMs <= partner.createdMs) spawnClashParticles(d, partner);
                if (steps % 4 == 0) { // once a second
                    if (d.slownessAmp >= 0) applySlowness(d, owner);
                    if (d.damagePerSecond > 0) applyDamage(d, owner);
                }
            }
        }.runTaskTimer(plugin, 5L, 5L);
    }

    private void spawnParticles(Domain d) {
        Random r = d.rng;
        Particle.DustOptions dust = new Particle.DustOptions(Color.BLACK, 2.0f);
        double surface = d.inner - 0.6;
        for (int i = 0; i < 30; i++) {
            // random direction on the inner wall
            double x = r.nextGaussian(), y = r.nextGaussian(), z = r.nextGaussian();
            double len = Math.sqrt(x * x + y * y + z * z);
            if (len < 1e-6) continue;
            Location l = new Location(d.world, d.cx + x / len * surface, d.cy + y / len * surface, d.cz + z / len * surface);
            d.world.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, dust);
        }
        for (int i = 0; i < 6; i++) {
            // loose particles drifting inside the dome
            double x = r.nextGaussian(), y = r.nextGaussian(), z = r.nextGaussian();
            double len = Math.sqrt(x * x + y * y + z * z);
            if (len < 1e-6) continue;
            double rad = Math.cbrt(r.nextDouble()) * d.inner * 0.9;
            Location l = new Location(d.world, d.cx + x / len * rad, d.cy + y / len * rad, d.cz + z / len * rad);
            d.world.spawnParticle(d.style == Style.VOID ? Particle.LARGE_SMOKE : Particle.SNOWFLAKE, l, 1, 0.2, 0.2, 0.2, 0.01);
        }
    }

    private void applySlowness(Domain d, Player owner) {
        double r2 = d.inner * d.inner;
        Location c = new Location(d.world, d.cx, d.cy, d.cz);
        for (LivingEntity le : d.world.getNearbyLivingEntities(c, d.inner)) {
            if (le.getUniqueId().equals(owner.getUniqueId())) continue;
            if (le instanceof Player p && p.getGameMode() == GameMode.SPECTATOR) continue;
            if (le.getLocation().distanceSquared(c) > r2) continue;
            le.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, d.slownessAmp, true, false, true));
        }
    }

    /** Everything inside except the owner takes damage once per second. */
    private void applyDamage(Domain d, Player owner) {
        double r2 = d.inner * d.inner;
        Location c = new Location(d.world, d.cx, d.cy, d.cz);
        DamageSource src = DamageSource.builder(DamageType.MAGIC).withCausingEntity(owner).build();
        for (LivingEntity le : d.world.getNearbyLivingEntities(c, d.inner)) {
            if (le.getUniqueId().equals(owner.getUniqueId()) || le instanceof ArmorStand || le.isDead()) continue;
            if (le instanceof Player p && p.getGameMode() == GameMode.SPECTATOR) continue;
            if (le.getLocation().distanceSquared(c) > r2) continue;
            // In a clash two domains can hit the same target; let each tick land despite hurt-immunity.
            if (d.partner != null) le.setNoDamageTicks(0);
            le.damage(d.damagePerSecond, src);
        }
    }

    // ------------------------------------------------------------------ ending

    private void end(Domain d) {
        if (d.ending) return;
        d.ending = true;
        if (d.buildTask != null) d.buildTask.cancel();
        if (d.tickTask != null) d.tickTask.cancel();
        byOwner.remove(d.owner, d);

        // Clash over: the partner carries on alone and patches its wall once this one has collapsed.
        Domain other = d.partner;
        if (other != null) {
            d.partner = null;
            other.partner = null;
            d.survivor = other;
            Player op = Bukkit.getPlayer(other.owner);
            if (op != null) op.sendActionBar(Component.text("The domain clash is over.", NamedTextColor.GRAY));
        }

        Location c = new Location(d.world, d.cx, d.cy, d.cz);
        d.world.playSound(c, Sound.BLOCK_BEACON_DEACTIVATE, 1.5f, 0.6f);
        Player owner = Bukkit.getPlayer(d.owner);
        if (owner != null) owner.sendActionBar(Component.text("Your domain collapses.", NamedTextColor.GRAY));

        d.restoreTask = new BukkitRunnable() {
            int idx = d.placed.size();

            @Override
            public void run() {
                int stop = Math.max(0, idx - d.blocksPerTick * 2);
                for (; idx > stop; ) {
                    idx--;
                    restore(d, d.placed.get(idx));
                }
                if (idx <= 0) {
                    cancel();
                    release(d);
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void restore(Domain d, Placed p) {
        d.world.getBlockAt(p.x(), p.y(), p.z()).setBlockData(p.original(), false);
    }

    private void release(Domain d) {
        Map<Long, Domain> wmap = protectedBlocks.get(d.world.getUID());
        if (wmap != null) {
            for (long k : d.keys) wmap.remove(k);
            if (wmap.isEmpty()) protectedBlocks.remove(d.world.getUID());
        }
        all.remove(d);
        deleteJournal(d);
        if (d.survivor != null) {
            buildDeferred(d.survivor);
            d.survivor = null;
        }
    }

    // ------------------------------------------------------------------ journal + helpers

    private void appendJournal(Domain d, StringBuilder lines) {
        if (lines.length() == 0) return;
        try {
            Files.writeString(d.journal, lines, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not write domain journal: " + e);
        }
    }

    private void deleteJournal(Domain d) {
        try {
            Files.deleteIfExists(d.journal);
        } catch (IOException ignored) {
            // best effort
        }
    }

    private static long pack(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (long) ((y + 2048) & 0xFFF);
    }
}
