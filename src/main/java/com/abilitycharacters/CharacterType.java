package com.abilitycharacters;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;

import java.util.Locale;

public enum CharacterType {

    VOID("void", "Void Hexagon", NamedTextColor.DARK_GRAY, Material.NETHERITE_SWORD, "The Void Hexagon",
            "Revelation", "Everything within 10 blocks glows for 5 seconds, except you.",
            "Void Domain", "Seal everyone within 10 blocks in an indestructible black sphere for 15 seconds. Everything inside except you takes 1 HP per second.",
            "Shroud", "Permanent invisibility."),

    FLUX("flux", "Flux Hexagon", NamedTextColor.LIGHT_PURPLE, Material.NETHERITE_SWORD, "The Flux Hexagon",
            "Shrink", "Shrink to 75% size, but take 5% more damage.",
            "Colossus", "Grow to 125% size, but deal 7.5% more damage.",
            "Fleetfoot", "Permanent Speed II."),

    RIME("rime", "Rime Hexagon", NamedTextColor.AQUA, Material.NETHERITE_SWORD, "The Rime Hexagon",
            "Flash Freeze", "Your next hit freezes the target in place for 1.25 seconds.",
            "Absolute Zero", "Seal everyone within 15 blocks in a black domain. Everyone inside except you gets Slowness II.",
            "Ice Spikes", "Each hit has a 12.5% chance to deal 25% more damage."),

    BOLT("bolt", "Bolt Hexagon", NamedTextColor.YELLOW, Material.NETHERITE_SWORD, "The Bolt Hexagon",
            "Thunderclap", "A lightning bolt strikes you and blasts everyone else away.",
            "Eye of the Storm", "A stationary 10-block storm strikes every second for half a heart to everyone else inside.",
            "Overcharge", "Every 11th hit is a guaranteed crit that calls lightning for 15% more damage."),

    GAMBLE("gamble", "Gamble Hexagon", NamedTextColor.GOLD, Material.NETHERITE_SWORD, "The Gamble Hexagon",
            "Gambit", "Lose 2.5 hearts, gain Strength III and Speed II for 10 seconds.",
            "Dice Roll", "Roll a die. Your next hit within 3 seconds deals 100%, 125%, 150%, 175%, 200% or 300% damage for a 1 to 6. "
                    + "Every 6 gives you another roll. Three 6s in a row is a JACKPOT: you are immortal for 11.4 seconds and every hit deals 150%.",
            null, null),

    // Suggested sixth Hexagon.
    GRAVITY("gravity", "Gravity Hexagon", NamedTextColor.BLUE, Material.NETHERITE_SWORD, "The Gravity Hexagon",
            "Singularity", "Pull every entity within 10 blocks toward you.",
            "Zero-G", "Everything within 8 blocks except you floats upward for 3 seconds, then falls.",
            "Featherfall", "You take no fall damage.");

    private final String id;
    private final String displayName;
    private final TextColor color;
    private final Material weapon;
    private final String weaponName;
    private final String ability1Name, ability1Desc, ability2Name, ability2Desc, passiveName, passiveDesc;

    CharacterType(String id, String displayName, TextColor color, Material weapon, String weaponName,
                  String a1n, String a1d, String a2n, String a2d, String pn, String pd) {
        this.id = id;
        this.displayName = displayName;
        this.color = color;
        this.weapon = weapon;
        this.weaponName = weaponName;
        this.ability1Name = a1n;
        this.ability1Desc = a1d;
        this.ability2Name = a2n;
        this.ability2Desc = a2d;
        this.passiveName = pn;
        this.passiveDesc = pd;
    }

    public String id() { return id; }
    public String displayName() { return displayName; }
    public TextColor color() { return color; }
    public Material weapon() { return weapon; }
    public String weaponName() { return weaponName; }
    public String ability1Name() { return ability1Name; }
    public String ability1Desc() { return ability1Desc; }
    public String ability2Name() { return ability2Name; }
    public String ability2Desc() { return ability2Desc; }
    public String passiveName() { return passiveName; }
    public String passiveDesc() { return passiveDesc; }

    public String abilityName(int slot) { return slot == 1 ? ability1Name : ability2Name; }

    public static CharacterType fromId(String id) {
        if (id == null) return null;
        String s = id.toLowerCase(Locale.ROOT);
        // Older saves from before the rename.
        if (s.equals("umbra")) s = "void";
        if (s.equals("tempest")) s = "bolt";
        for (CharacterType t : values()) {
            if (t.id.equals(s)) return t;
        }
        return null;
    }
}
