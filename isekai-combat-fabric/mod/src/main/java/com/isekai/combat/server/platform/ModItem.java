package com.isekai.combat.server.platform;

/**
 * 1차 목표 아이템(07번 W-01, IT-01~04). 이제 바닐라 아이템을 빌리지 않고 정식으로 등록한다(isekaicombat:이름).
 * code 는 기획서 ID 이고, 서버 판정 코드는 이 코드로 아이템을 구분한다.
 */
public enum ModItem {
    SWORD("W-01", "apprentice_sword"),
    SCROLL("IT-01", "class_change_scroll"),
    CORE("IT-02", "golem_core"),
    SHARD("IT-03", "golem_heart_shard"),
    POTION("IT-04", "healing_potion");

    public final String code;
    /** 등록 이름(isekaicombat:path). 아이템 모델 assets/isekaicombat/items/path.json 과 같다 */
    public final String path;

    ModItem(String code, String path) {
        this.code = code;
        this.path = path;
    }

    public static ModItem byCode(String code) {
        for (ModItem m : values()) if (m.code.equals(code)) return m;
        return null;
    }
}
