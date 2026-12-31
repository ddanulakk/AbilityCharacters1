package com.abilitycharacters;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

public final class AbilityCharacters extends JavaPlugin {

    private NamespacedKey characterKey;
    private NamespacedKey itemKey;
    private NamespacedKey rerollKey;
    private NamespacedKey rerollRecipeKey;
    private NamespacedKey scaleKey;

    private PlatformUtil platform;
    private CharacterManager characters;
    private DomainManager domains;
    private AbilityManager abilities;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        characterKey = new NamespacedKey(this, "character");
        itemKey = new NamespacedKey(this, "ability_item");
        rerollKey = new NamespacedKey(this, "reroll_token");
        rerollRecipeKey = new NamespacedKey(this, "reroll_recipe");
        scaleKey = new NamespacedKey(this, "flux_scale");

        platform = new PlatformUtil(this);
        characters = new CharacterManager(this);
        domains = new DomainManager(this);
        abilities = new AbilityManager(this);

        // If the server crashed while a domain was up, put the terrain back first.
        domains.recoverJournals();
        characters.registerRecipe();

        PluginManager pm = getServer().getPluginManager();
        pm.registerEvents(new ItemLockListener(this), this);
        pm.registerEvents(new PlayerListener(this), this);
        pm.registerEvents(new AbilityListener(this), this);
        pm.registerEvents(new CombatListener(this), this);
        pm.registerEvents(new DomainListener(this), this);

        AbilityCommand command = new AbilityCommand(this);
        PluginCommand pc = getCommand("ability");
        if (pc != null) {
            pc.setExecutor(command);
            pc.setTabCompleter(command);
        }

        characters.startTicker();
        // Covers /reload: players already online need a character and their item.
        for (Player p : Bukkit.getOnlinePlayers()) {
            characters.initPlayer(p);
        }

        getLogger().info("Enabled. Bedrock detection: " + platform.describeSupport());
    }

    @Override
    public void onDisable() {
        if (abilities != null) abilities.shutdown();
        if (domains != null) domains.shutdown();
        if (characters != null) characters.unregisterRecipe();
    }

    public NamespacedKey characterKey() { return characterKey; }
    public NamespacedKey itemKey() { return itemKey; }
    public NamespacedKey rerollKey() { return rerollKey; }
    public NamespacedKey rerollRecipeKey() { return rerollRecipeKey; }
    public NamespacedKey scaleKey() { return scaleKey; }

    public PlatformUtil platform() { return platform; }
    public CharacterManager characters() { return characters; }
    public DomainManager domains() { return domains; }
    public AbilityManager abilities() { return abilities; }
}
