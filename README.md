# AbilityCharacters

Purpur / Paper 1.21.11 plugin (Java 21). Every player is randomly given one of six Hexagons and a
soulbound weapon. Works alongside GeyserMC/Floodgate and ViaVersion, and runs on exaroton.

## Build

You need JDK 21 and Maven:

    mvn package

The jar is `target/AbilityCharacters-1.0.0.jar`.

No local setup? Push this folder to a GitHub repo. The included workflow
(`.github/workflows/build.yml`) builds the jar and attaches it to the run as an artifact.

## Install on exaroton

1. Set the server software to **Purpur** and the version to **1.21.11** (Java 21).
2. Open **Files > plugins**, upload `AbilityCharacters-1.0.0.jar`, and restart.
3. Optional: Geyser + Floodgate (Bedrock players) and ViaVersion/ViaBackwards (older or newer Java clients).
   They are soft dependencies; the plugin works with or without them.
4. Edit `plugins/AbilityCharacters/config.yml` for cooldowns/durations. Restart, or `/ability reload`.

## How it plays

- First join: you get a random character. You can't pick one.
- Reroll: craft (shapeless) **netherite ingot + enchanted golden apple + heavy core**, then right-click the
  "Ability Reroll" item. It never gives you the character you already have.
- Your weapon is soulbound: can't be dropped, stored, framed, bundled, crafted with or lost on death.
- Hold it. **Offhand key (F)** = ability 1, **Sneak + offhand key** = ability 2.
- Bedrock (Geyser): right-click the weapon (sneak + right-click for ability 2), or `/ability 1`, `/ability 2`.

| Hexagon | Ability 1 (offhand key) | Ability 2 (sneak + offhand key) | Passive |
|---|---|---|---|
| Void | Revelation: everything within 10 blocks glows 5 s, not you (10 s cd) | Void Domain: black sphere, 10 blocks, traps everyone, 1 HP/s to all inside except you, 15 s (50 s cd) | Shroud: permanent invisibility |
| Flux | Shrink: 75% size, +5% damage taken | Colossus: 125% size, +7.5% damage dealt | Fleetfoot: permanent Speed II |
| Rime | Flash Freeze: next hit freezes target 1.25 s | Absolute Zero: black domain, Slowness II for everyone but you | Ice Spikes: 12.5% chance for +25% damage |
| Bolt | Thunderclap: bolt on you, everyone else knocked away | Eye of the Storm: 10-block storm, half a heart per second | Overcharge: every 11th hit is a crit + lightning, +15% |
| Gamble | Gambit: lose 2.5 hearts, Strength III + Speed II 10 s (25 s cd) | Dice Roll: next hit within 3 s deals 100/125/150/175/200/300% for a 1-6; a 6 gives another roll; three 6s in a row = Jackpot (65 s cd) | none |
| Gravity | Singularity: pulls everything within 10 blocks to you | Zero-G: everything within 8 blocks floats for 3 s | Featherfall: no fall damage |

## Jackpot (Gamble Hexagon)

- Dice Roll: every 6 gives you another roll straight away. The next hit uses the best number of the chain.
- Three 6s in a row (1 in 216 per cast) is a **Jackpot**: you are **immortal for 11.4 seconds** and **every hit deals 150%**.
- Immortal means no damage at all, like vanilla invulnerability: void and `/kill` still work.
- All of it is configurable under `characters.gamble.ability2` in `config.yml`.
- The Gamble Hexagon has no passive.

## Domain clash

- If a domain is opened within reach of another domain that is **less than 1.5 seconds old**, the two clash.
  (Within reach = the same distance rule as before. Against an older domain the cast is still refused.)
- The two cavities merge into one shared space with a single outer wall. Everyone in either domain is trapped,
  including both owners.
- Both domains keep applying their own effects to everyone in them (Void: 1 HP/s to everyone except its owner,
  Rime: Slowness II to everyone except its owner). Their countdowns are frozen.
- The clash ends when one of the two owners dies (the surviving domain carries on alone and patches its wall),
  or when a **Bolt** user's Thunderclap is used from **outside**, within 6 blocks of the wall, **4 times** on the
  same domain. That domain is cancelled. Thunderclap does nothing to a domain that isn't in a clash.
- Tunable in `config.yml` under `clash:`.

## Commands

- `/ability 1|2` use an ability, `/ability info`
- Admin (`abilitycharacters.admin`): `/ability set <player> <character>`, `/ability givereroll [player]`, `/ability reload`

## Notes

- Domains replace blocks temporarily. Every replaced block is remembered and journaled to
  `plugins/AbilityCharacters/journal/`, so terrain is restored when the domain ends, on shutdown, and after a crash.
  Containers/signs inside the wall are left alone (and protected) so their contents are never lost.
- Clients older than 1.20.5 (via ViaVersion) don't render the Flux size change; the hitbox change is still real.
