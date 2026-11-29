package com.isekai.combat.plugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.List;

/** 1차 목표 아이템: 견습 직검, 전직서, 치유 물약, 수문장의 핵, 철골렘 심장 파편 (07번 W-01, IT-01~04) */
public final class Items {

    public static final String SWORD = "W-01", SCROLL = "IT-01", POTION = "IT-04", CORE = "IT-02", SHARD = "IT-03";
    private static NamespacedKey idKey;

    private Items() {}

    public static void init(Plugin plugin) {
        idKey = new NamespacedKey(plugin, "item_id");
    }

    private static ItemStack make(Material mat, String id, String model, String name, NamedTextColor color, List<String> lore) {
        ItemStack s = new ItemStack(mat, 1);
        ItemMeta m = s.getItemMeta();
        m.displayName(Component.text(name, color).decoration(TextDecoration.ITALIC, false));
        m.lore(lore.stream().map(l -> (Component) Component.text(l, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)).toList());
        m.setItemModel(new NamespacedKey("isekaicombat", model));
        m.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, id);
        m.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        s.setItemMeta(m);
        return s;
    }

    public static ItemStack sword() {
        ItemStack s = make(Material.IRON_SWORD, SWORD, "apprentice_sword", "견습 직검", NamedTextColor.WHITE,
                List.of("오래 쓴 연습용 아밍 소드", "전체 1.05블록 · 칼날 0.80블록 · 1.2kg", "R: 발도 / 납도"));
        ItemMeta m = s.getItemMeta();
        m.setUnbreakable(true);
        s.setItemMeta(m);
        return s;
    }

    public static ItemStack scroll() {
        return make(Material.PAPER, SCROLL, "class_change_scroll", "견습검사 전직서", NamedTextColor.GOLD,
                List.of("검 문양 밀랍 봉인이 찍힌 낡은 두루마리", "우클릭: 견습검사로 전직"));
    }

    public static ItemStack potion(int count) {
        ItemStack s = make(Material.POTION, POTION, "healing_potion", "치유 물약", NamedTextColor.RED,
                List.of("거친 유리병에 담긴 짙은 붉은 약", "퀵 아이템 칸에서 4로 사용"));
        s.setAmount(Math.max(1, count));
        ItemMeta m = s.getItemMeta();
        m.setMaxStackSize(16);
        s.setItemMeta(m);
        return s;
    }

    public static ItemStack core() {
        return make(Material.HEART_OF_THE_SEA, CORE, "golem_core", "수문장의 핵", NamedTextColor.GOLD,
                List.of("주황빛이 새어 나오는 금속 구", "경기장 안에서 우클릭: 녹슨 수문장 소환"));
    }

    public static ItemStack shard() {
        return make(Material.IRON_NUGGET, SHARD, "golem_heart_shard", "철골렘 심장 파편", NamedTextColor.GRAY,
                List.of("식어서 검게 굳은 쇳덩이. 안쪽에 희미한 주황빛"));
    }

    public static String id(ItemStack s) {
        if (s == null || s.getType() == Material.AIR || !s.hasItemMeta()) return null;
        return s.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
    }

    public static boolean isSword(ItemStack s) { return SWORD.equals(id(s)); }
    public static boolean isConsumable(ItemStack s) { return POTION.equals(id(s)); }
}
