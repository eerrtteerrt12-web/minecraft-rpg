package com.isekai.combat.fabric;

import com.isekai.combat.server.platform.ModItem;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 1차 목표 아이템 5개를 정식 등록(예전: 바닐라 철검·종이·물약·바다의 심장·철 조각에 이름과 모델만 바꿔 씀).
 * 이름은 lang 파일(item.isekaicombat.*), 모델은 assets/isekaicombat/items/*.json.
 */
public final class ModItems {

    private static final Map<ModItem, Item> ITEMS = new EnumMap<>(ModItem.class);

    private ModItems() {}

    /** 우리 아이템. 우클릭(전직서·수문장의 핵)은 서버 판정 코드로 넘긴다 */
    public static final class IsekaiItem extends Item {
        public final ModItem kind;

        IsekaiItem(ModItem kind, Settings settings) {
            super(settings);
            this.kind = kind;
        }

        @Override
        public ActionResult use(World world, PlayerEntity user, Hand hand) {
            if (hand != Hand.MAIN_HAND) return ActionResult.PASS;
            boolean usable = kind == ModItem.SCROLL || kind == ModItem.CORE;
            if (world.isClient()) return usable ? ActionResult.SUCCESS : ActionResult.PASS;
            if (user instanceof ServerPlayerEntity sp && IsekaiCombatMod.useItem(sp, kind)) return ActionResult.SUCCESS;
            return ActionResult.PASS;
        }
    }

    static void register() {
        add(ModItem.SWORD, 1, "오래 쓴 연습용 아밍 소드", "전체 1.05블록 · 칼날 0.80블록 · 1.2kg", "R: 발도 / 납도");
        add(ModItem.SCROLL, 16, "검 문양 밀랍 봉인이 찍힌 낡은 두루마리", "우클릭: 견습검사로 전직");
        add(ModItem.POTION, 16, "거친 유리병에 담긴 짙은 붉은 약", "퀵 아이템 칸에서 4로 사용");
        add(ModItem.CORE, 16, "주황빛이 새어 나오는 금속 구", "경기장 안에서 우클릭: 녹슨 수문장 소환");
        add(ModItem.SHARD, 64, "식어서 검게 굳은 쇳덩이. 안쪽에 희미한 주황빛");
    }

    private static void add(ModItem kind, int maxCount, String... lore) {
        Identifier id = Identifier.of(IsekaiCombatMod.MOD_ID, kind.path);
        RegistryKey<Item> key = RegistryKey.of(RegistryKeys.ITEM, id);
        List<Text> lines = new ArrayList<>();
        for (String l : lore) lines.add(Text.literal(l).setStyle(Style.EMPTY.withColor(Formatting.GRAY).withItalic(false)));
        Item.Settings settings = new Item.Settings().registryKey(key).maxCount(maxCount)
                .component(DataComponentTypes.LORE, new LoreComponent(lines));
        ITEMS.put(kind, Registry.register(Registries.ITEM, key, new IsekaiItem(kind, settings)));
    }

    public static Item item(ModItem kind) { return ITEMS.get(kind); }

    public static ItemStack stack(ModItem kind, int count) { return new ItemStack(ITEMS.get(kind), Math.max(1, count)); }

    /** 우리 아이템이면 코드, 다른 아이템이면 "", 빈 칸이면 null (GamePlayer.itemAt 규칙) */
    static String code(ItemStack s) {
        if (s == null || s.isEmpty()) return null;
        if (s.getItem() instanceof IsekaiItem it) return it.kind.code;
        return "";
    }
}
