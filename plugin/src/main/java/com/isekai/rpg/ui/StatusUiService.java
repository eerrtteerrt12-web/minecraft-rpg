package com.isekai.rpg.ui;

import com.isekai.rpg.content.FactionService;
import com.isekai.rpg.content.QuestService;
import com.isekai.rpg.core.HumanCondition;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.core.StatType;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.defense.DefaultUnifiedDefenseService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Renders the 27-slot "상태창" Chest GUI and text/actionbar summaries
 * per docs/RPG-세부-설계.md §10.4.
 */
public final class StatusUiService {

    public static final String GUI_TITLE = "상태창";
    public static final int GUI_SIZE = 27;
    public static final NamespacedKey KEY_STAT_BUTTON = new NamespacedKey("isekai", "stat_button");

    private final ProfileService profileService;
    private final DefaultUnifiedDefenseService defenseService;
    private final FactionService factionService;
    private final QuestService questService;

    public StatusUiService(
            ProfileService profileService,
            DefaultUnifiedDefenseService defenseService,
            FactionService factionService,
            QuestService questService
    ) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.defenseService = Objects.requireNonNull(defenseService, "defenseService must not be null");
        this.factionService = Objects.requireNonNull(factionService, "factionService must not be null");
        this.questService = Objects.requireNonNull(questService, "questService must not be null");
    }

    public String renderStatusText(UUID playerId) {
        return profileService.renderStatusText(playerId);
    }

    public String renderActionBarSummary(UUID playerId, ArmorGrade grade) {
        PlayerRpgProfile p = profileService.createOrLoad(playerId);
        ArmorGrade effectiveGrade = grade != null ? grade : ArmorGrade.NONE_SHIRT;
        double effectiveDefense = p.getCurrentDefense() * effectiveGrade.amplification();
        return String.format(
                "§b방어도 %.1f/%.1f (실방어도 %.1f · %s) §7| §cHP %.1f/%.1f §7| §e포만 %.0f/20 수분 %.0f%% 피로 %.0f%%",
                p.getCurrentDefense(),
                p.maxDefense(),
                effectiveDefense,
                effectiveGrade.koreanName(),
                p.getCurrentHp(),
                p.humanMaxHp(),
                p.getCondition().getHunger(),
                p.getCondition().getHydration(),
                p.getCondition().getFatigue()
        );
    }

    public void openStatusGui(Player player) {
        if (player == null) {
            return;
        }
        Inventory inv = buildStatusInventory(player);
        player.openInventory(inv);
    }

    public Inventory buildStatusInventory(Player player) {
        UUID playerId = player.getUniqueId();
        PlayerRpgProfile p = profileService.createOrLoad(playerId);
        ArmorGrade grade = ArmorGradeResolver.resolvePlayerArmor(player);
        double bonusMult = ArmorGradeResolver.resolvePlayerBonusMultiplier(player, grade);
        double aEff = grade.amplification() * bonusMult;
        double effectiveDef = p.getCurrentDefense() * aEff;

        Inventory inv = Bukkit.createInventory(null, GUI_SIZE, Component.text(GUI_TITLE));

        // Slot 4: Player Summary
        List<Component> summaryLore = new ArrayList<>();
        summaryLore.add(Component.text("이름: " + player.getName(), NamedTextColor.WHITE));
        summaryLore.add(Component.text("레벨: Lv." + p.getLevel() + " (XP " + p.getXp() + "/" + PlayerRpgProfile.xpForNext(p.getLevel()) + ")", NamedTextColor.AQUA));
        summaryLore.add(Component.text("직업: " + p.getJobDisplayName(), NamedTextColor.GOLD));
        summaryLore.add(Component.text("자유 스탯 포인트: " + p.getAvailableStatPoints(), NamedTextColor.GREEN));
        if (!p.getExtraStats().isEmpty()) {
            for (Map.Entry<String, Double> e : p.getExtraStats().entrySet()) {
                summaryLore.add(Component.text("고유 스탯 [" + e.getKey() + "]: " + round2(e.getValue()), NamedTextColor.LIGHT_PURPLE));
            }
        }
        inv.setItem(4, makeItem(Material.NETHER_STAR, Component.text("모험가 요약", NamedTextColor.GOLD), summaryLore, null));

        // Slots 10..15: 6 Core Stats (clickable +1 / shift-click +5)
        StatType[] stats = StatType.values();
        Material[] icons = {
                Material.IRON_SWORD,
                Material.FEATHER,
                Material.LAPIS_LAZULI,
                Material.GOLDEN_APPLE,
                Material.BOW,
                Material.SHIELD
        };
        for (int i = 0; i < stats.length; i++) {
            StatType st = stats[i];
            List<Component> lore = List.of(
                    Component.text("현재 수치: " + round2(p.getEffectiveStat(st)) + " (기본 " + round2(p.getBaseStat(st)) + ")", NamedTextColor.YELLOW),
                    Component.text("좌클릭: +1 투자 | Shift+좌클릭: +5 투자", NamedTextColor.GRAY),
                    Component.text("남은 포인트: " + p.getAvailableStatPoints(), NamedTextColor.GREEN)
            );
            inv.setItem(10 + i, makeItem(icons[i], Component.text(st.koreanName() + " (" + st.name() + ")", NamedTextColor.AQUA), lore, st.name()));
        }

        // Slot 19: Unified Defense & Human HP
        List<Component> defLore = List.of(
                Component.text("통합 방어도: " + round2(p.getCurrentDefense()) + " / " + round2(p.maxDefense()), NamedTextColor.AQUA),
                Component.text("장비 등급: " + grade.koreanName() + " (×" + round2(aEff) + ")", NamedTextColor.BLUE),
                Component.text("실효 방어도: " + round2(effectiveDef), NamedTextColor.WHITE),
                Component.text("인간 HP: " + round2(p.getCurrentHp()) + " / " + round2(p.humanMaxHp()) + " (상한 40.0)", NamedTextColor.RED)
        );
        inv.setItem(19, makeItem(Material.IRON_CHESTPLATE, Component.text("방어도 & 인간 육체", NamedTextColor.BLUE), defLore, null));

        // Slot 21: Human Condition
        HumanCondition c = p.getCondition();
        List<Component> condLore = List.of(
                Component.text("포만감: " + round2(c.getHunger()) + " / 20.0", NamedTextColor.GOLD),
                Component.text("수분: " + round2(c.getHydration()) + " / 100.0", NamedTextColor.AQUA),
                Component.text("피로도: " + round2(c.getFatigue()) + " / 100.0", NamedTextColor.YELLOW),
                Component.text("포만 보너스: " + c.getWellFedSeconds() + "초", NamedTextColor.GREEN)
        );
        inv.setItem(21, makeItem(Material.BREAD, Component.text("인간 조건", NamedTextColor.GOLD), condLore, null));

        // Slot 23: Quest & Factions
        String q1 = questService.getQuestState(playerId, QuestService.QUEST_FIRST);
        int valRep = factionService.getReputation(playerId, FactionService.FACTION_VALENTIA_CROWN);
        int pioRep = factionService.getReputation(playerId, FactionService.FACTION_PIONEER_GUILD);
        List<Component> questLore = List.of(
                Component.text("첫 퀘스트(솔레이유 촌): " + q1, NamedTextColor.YELLOW),
                Component.text("발렌티아 왕국 평판: " + valRep + " (" + factionService.getTier(playerId, FactionService.FACTION_VALENTIA_CROWN).koreanName() + ")", NamedTextColor.WHITE),
                Component.text("개척자 길드 평판: " + pioRep, NamedTextColor.WHITE)
        );
        inv.setItem(23, makeItem(Material.WRITABLE_BOOK, Component.text("퀘스트 & 세력 평판", NamedTextColor.GREEN), questLore, null));

        // Slot 25: Inner Content
        List<Component> innerLore = List.of(
                Component.text("도감 등록: " + p.getCodexEntries().size() + "종", NamedTextColor.WHITE),
                Component.text("수집 세트: " + p.getCompletedCollections().size() + "개", NamedTextColor.WHITE),
                Component.text("제작 숙련 XP: " + p.getTotalMasteryXp(), NamedTextColor.YELLOW),
                Component.text("업적: " + p.getAchievements().size() + "개 | 은화: " + p.getSilver(), NamedTextColor.GOLD)
        );
        inv.setItem(25, makeItem(Material.KNOWLEDGE_BOOK, Component.text("내실 (도감·수집·제작·업적)", NamedTextColor.LIGHT_PURPLE), innerLore, null));

        return inv;
    }

    private static ItemStack makeItem(Material material, Component title, List<Component> lore, String statTag) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(title);
            meta.lore(lore);
            if (statTag != null) {
                meta.getPersistentDataContainer().set(KEY_STAT_BUTTON, PersistentDataType.STRING, statTag);
            }
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
