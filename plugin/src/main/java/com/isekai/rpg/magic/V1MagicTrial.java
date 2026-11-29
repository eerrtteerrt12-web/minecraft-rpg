package com.isekai.rpg.magic;

import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.core.ClassTraitRules;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.trial.V1CombatGate;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** V1-only entry for release timing and item engraving on the isolated RPG profile. */
public final class V1MagicTrial implements CommandExecutor, Listener {
    private static final double TEST_MANA = 100;
    private static final double EPSILON = 1.0e-9;

    private record Spell(String id, String classId, String label, int level, double intBase,
                         double intGrowth, int injectionTicks, int cooldownTicks, double mana, double reserve,
                         double stamina, Material tool, Material projectile, double baseConductivity, double delta) {
        double intelligence(int level) {
            return intBase + (level - 1) * intGrowth;
        }

        boolean engraves() {
            return projectile == null;
        }
    }

    private static final class Session {
        private final Spell classSample;
        private final int level;
        private double mana = TEST_MANA;
        private long readyAt;
        private Cast cast;

        private Session(Spell classSample, int level) {
            this.classSample = classSample;
            this.level = level;
        }
    }

    private static final class Cast {
        private final Spell spell;
        private final int duration;
        private final ItemStack target;
        private final TrialSpellRules.Output output;
        private final boolean infiniteMana;
        private int elapsed;
        private double infused;

        private Cast(Spell spell, int duration, ItemStack target, TrialSpellRules.Output output, boolean infiniteMana) {
            this.spell = spell;
            this.duration = duration;
            this.target = target;
            this.output = output;
            this.infiniteMana = infiniteMana;
        }
    }

    private final JavaPlugin plugin;
    private final CombatEngineService combat;
    private final ProfileService profiles;
    private final Map<String, Spell> spells;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final NamespacedKey toolKey;
    private final NamespacedKey conductivityKey;
    private final NamespacedKey projectileKey;
    private final String version;
    private long tick;

    private V1MagicTrial(JavaPlugin plugin, CombatEngineService combat, ProfileService profiles, ConfigurationSection config) {
        this.plugin = plugin;
        this.combat = combat;
        this.profiles = profiles;
        this.version = Objects.requireNonNull(config.getString("version"));
        this.toolKey = new NamespacedKey(plugin, "v1_magic_tool");
        this.conductivityKey = new NamespacedKey(plugin, "v1_rune_conductivity");
        this.projectileKey = new NamespacedKey(plugin, "v1_magic_projectile");
        ConfigurationSection casting = Objects.requireNonNull(config.getConfigurationSection("casting"));
        Map<String, Spell> entries = new HashMap<>();
        for (String alias : casting.getKeys(false)) {
            ConfigurationSection spell = Objects.requireNonNull(casting.getConfigurationSection(alias));
            String skin = spell.getString("projectile-skin");
            entries.put(alias, new Spell(spell.getString("id"), spell.getString("class-id"),
                    spell.getString("label"), spell.getInt("min-level"), spell.getDouble("base-intelligence"),
                    spell.getDouble("intelligence-per-level"), spell.getInt("injection-ticks"),
                    spell.getInt("cooldown-ticks"), spell.getDouble("mana"), spell.getDouble("included-reserve"),
                    spell.getDouble("stamina"), Material.valueOf(spell.getString("tool")),
                    skin == null ? null : Material.valueOf(skin), spell.getDouble("base-conductivity"),
                    spell.getDouble("conductivity-delta")));
        }
        spells = Map.copyOf(entries);
    }

    public static void register(JavaPlugin plugin, IsekaiRpgRuntime runtime) {
        if (!V1CombatGate.isV1ToolsEnabled(plugin)
                || !(runtime.combatEngineService() instanceof CombatEngineService combat)) {
            return;
        }
        var resource = Objects.requireNonNull(plugin.getResource("magic/v2_1-trial-spells.yml"));
        var catalog = YamlConfiguration.loadConfiguration(new InputStreamReader(resource, StandardCharsets.UTF_8));
        V1MagicTrial trial = new V1MagicTrial(plugin, combat, runtime.profileService(), catalog);
        var command = Objects.requireNonNull(plugin.getCommand("v1magic"));
        command.setExecutor(trial);
        command.setTabCompleter((sender, ignored, alias, args) ->
                args.length == 1 ? List.of("profile", "kit", "cast", "status", "cancel") : List.of());
        plugin.getServer().getPluginManager().registerEvents(trial, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, trial::advance, 1L, 1L);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            return false;
        }
        String denial = V1CombatGate.gateDenialReason(plugin, player);
        if (denial != null) {
            result(player, denial);
            return true;
        }
        Session session = sessions.get(player.getUniqueId());
        try {
            if (args.length == 3 && "profile".equals(args[0])) {
                Spell spell = spells.get(args[1]);
                int level = Integer.parseInt(args[2]);
                if (spell == null || level < 1 || level > 50 || (session != null && session.cast != null)) {
                    result(player, "INVALID_PROFILE_OR_BUSY");
                } else {
                    var next = new Session(spell, level);
                    sessions.put(player.getUniqueId(), next);
                    result(player, String.format(Locale.ROOT, "PROFILE %s level=%d INT=%.2f mana=%.2f",
                            spell.classId(), level, spell.intelligence(level), next.mana));
                }
                return true;
            }
            if (session == null) {
                result(player, "PROFILE_REQUIRED");
                return true;
            }
            if (args.length == 1 && "kit".equals(args[0])) {
                issueKit(player, session);
                return true;
            }
            if (args.length == 1 && "status".equals(args[0])) {
                String classId = activeClassId(player);
                result(player, String.format(Locale.ROOT, "STATUS mana=%.2f busy=%s infiniteMana=%s traitSlots=%d",
                        session.mana, session.cast != null, ClassTraitRules.hasInfiniteMana(classId),
                        ClassTraitRules.traitSlotCapacity(classId, 6)));
                return true;
            }
            if (args.length == 1 && "cancel".equals(args[0])) {
                cancel(player, session, "CANCELLED");
                return true;
            }
            if (args.length >= 2 && args.length <= 3 && "cast".equals(args[0])) {
                Spell spell = spells.get(args[1]);
                if (spell == null) {
                    result(player, "UNKNOWN_SPELL");
                } else {
                    start(player, session, spell, args.length == 3 ? Integer.parseInt(args[2]) : spell.injectionTicks());
                }
                return true;
            }
        } catch (NumberFormatException ex) {
            result(player, "INVALID_NUMBER");
            return true;
        }
        return false;
    }

    private void issueKit(Player player, Session session) {
        if (session.cast != null || !player.getInventory().getItemInMainHand().getType().isAir()
                || (session.classSample.engraves() && !player.getInventory().getItemInOffHand().getType().isAir())) {
            result(player, "KIT_REQUIRES_EMPTY_HANDS");
            return;
        }
        ItemStack item = new ItemStack(session.classSample.tool());
        item.editMeta(meta -> meta.getPersistentDataContainer()
                .set(toolKey, PersistentDataType.STRING, session.classSample.classId()));
        player.getInventory().setItemInMainHand(item);
        if (session.classSample.engraves()) {
            player.getInventory().setItemInOffHand(new ItemStack(Material.IRON_SWORD));
        }
        result(player, "KIT " + session.classSample.classId());
    }

    private void start(Player player, Session session, Spell spell, int duration) {
        if (session.cast != null || tick < session.readyAt) {
            result(player, "BUSY");
            return;
        }
        if (!session.classSample.classId().equals(spell.classId()) || session.level < spell.level()) {
            result(player, "LOCKED_CLASS_OR_LEVEL");
            return;
        }
        if (duration < 1 || duration > 200 || !hasTool(player, spell)) {
            result(player, "INVALID_DURATION_OR_TOOL");
            return;
        }
        boolean infiniteMana = ClassTraitRules.hasInfiniteMana(activeClassId(player));
        if (!infiniteMana && session.mana + EPSILON < spell.mana()) {
            result(player, "INSUFFICIENT_MANA");
            return;
        }
        TrialSpellRules.Output output = TrialSpellRules.evaluate(spell.intelligence(session.level), spell.mana(), duration);
        if (!output.allowed()) {
            result(player, String.format(Locale.ROOT,
                    "OUTPUT_LIMIT %s rate=%.2f max=%.4f minTicks=%d", spell.id(), output.requested(),
                    output.absolute(), output.minimumTicks()));
            return;
        }
        // The representative build accepts stable casts; overcharge side effects need the full magic engine.
        if (output.overload() > EPSILON) {
            result(player, "OVERCHARGE_EFFECTS_PENDING");
            return;
        }
        ItemStack target = player.getInventory().getItemInOffHand();
        if (spell.engraves() && !canEngrave(target)) {
            result(player, "INVALID_OR_ENCHANTED_TARGET");
            return;
        }
        var stats = combat.statService().snapshot(player.getUniqueId());
        var gear = combat.gearService().getOrCreate(player.getUniqueId(), stats);
        if (combat.staggerService() != null && combat.staggerService().isCriticallyStaggered(player.getUniqueId())) {
            result(player, "STAGGERED");
            return;
        }
        if (gear.stamina() + EPSILON < spell.stamina()) {
            result(player, "INSUFFICIENT_STAMINA");
            return;
        }
        gear.setStamina(gear.stamina() - spell.stamina());
        session.cast = new Cast(spell, duration, spell.engraves() ? target.clone() : null, output, infiniteMana);
        result(player, String.format(Locale.ROOT, "RESERVED %s total=%.2f included=%.2f ticks=%d rate=%.2f",
                spell.id(), spell.mana(), spell.reserve(), duration, output.requested()));
    }

    private void advance() {
        tick++;
        for (var entry : sessions.entrySet()) {
            Session session = entry.getValue();
            Cast cast = session.cast;
            if (cast == null) {
                continue;
            }
            Player player = plugin.getServer().getPlayer(entry.getKey());
            if (player == null) {
                session.cast = null;
                continue;
            }
            if (player.isDead() || V1CombatGate.gateDenialReason(plugin, player) != null || !hasTool(player, cast.spell)
                    || (combat.staggerService() != null && combat.staggerService().isCriticallyStaggered(entry.getKey()))
                    || (cast.target != null && !cast.target.equals(player.getInventory().getItemInOffHand()))) {
                cancel(player, session, "INTERRUPTED");
                continue;
            }
            double infused = TrialSpellRules.infusedMana(cast.spell.mana(), ++cast.elapsed, cast.duration);
            session.mana = ClassTraitRules.afterManaDebit(session.mana, infused - cast.infused, cast.infiniteMana);
            cast.infused = infused;
            if (cast.elapsed == cast.duration) {
                session.cast = null;
                session.readyAt = tick + cast.spell.cooldownTicks();
                if (cast.spell.engraves()) {
                    engrave(player, cast);
                } else {
                    release(player, cast);
                }
            }
        }
    }

    private void engrave(Player player, Cast cast) {
        ItemStack target = player.getInventory().getItemInOffHand();
        double original = cast.spell.baseConductivity();
        double changed = original + cast.spell.delta();
        target.editMeta(meta -> meta.getPersistentDataContainer().set(conductivityKey,
                PersistentDataType.DOUBLE, changed));
        player.getInventory().setItemInOffHand(target);
        result(player, String.format(Locale.ROOT, "ENGRAVED %s mana=%.2f ticks=%d conductivity=%.3f->%.3f",
                cast.spell.id(), cast.infused, cast.elapsed, original, changed));
    }

    private void release(Player player, Cast cast) {
        var projectile = player.launchProjectile(Snowball.class,
                player.getEyeLocation().getDirection().multiply(1.15), bolt -> {
                    bolt.setItem(new ItemStack(cast.spell.projectile()));
                    bolt.getPersistentDataContainer().set(projectileKey, PersistentDataType.STRING, cast.spell.id());
                });
        if (projectile.isValid()) {
            result(player, String.format(Locale.ROOT, "RELEASED %s mana=%.2f ticks=%d rate=%.2f max=%.4f projectile=%s",
                    cast.spell.id(), cast.infused, cast.elapsed, cast.output.requested(), cast.output.absolute(),
                    projectile.getUniqueId()));
        } else {
            result(player, "PROJECTILE_CANCELLED " + cast.spell.id());
        }
    }

    private boolean canEngrave(ItemStack target) {
        return (target.getType() == Material.IRON_SWORD || target.getType() == Material.SHIELD)
                && target.getAmount() == 1
                && !target.getItemMeta().getPersistentDataContainer().has(conductivityKey);
    }

    private String activeClassId(Player player) {
        return profiles.find(player.getUniqueId()).map(PlayerRpgProfile::getActiveClassId).orElse(null);
    }

    private boolean hasTool(Player player, Spell spell) {
        ItemStack tool = player.getInventory().getItemInMainHand();
        return tool.getType() == spell.tool() && tool.hasItemMeta() && spell.classId().equals(
                tool.getItemMeta().getPersistentDataContainer().get(toolKey, PersistentDataType.STRING));
    }

    private void cancel(Player player, Session session, String code) {
        Cast cast = session.cast;
        session.cast = null;
        if (cast != null) {
            result(player, String.format(Locale.ROOT, "%s %s spent=%.2f released=%.2f", code, cast.spell.id(),
                    cast.infused, cast.spell.mana() - cast.infused));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onTrialProjectileDamage(EntityDamageByEntityEvent event) {
        if (event.getDamager().getPersistentDataContainer().has(projectileKey)) {
            event.setCancelled(true);
        }
    }

    private void result(Player player, String outcome) {
        player.sendMessage("V1MAGIC " + outcome);
        plugin.getLogger().info("V1MAGIC " + version + " " + player.getName() + " " + outcome);
    }
}
