package com.isekai.combat.server;

import com.isekai.combat.server.platform.ModItem;

/**
 * 1차 목표 아이템: 견습 직검, 전직서, 치유 물약, 수문장의 핵, 철골렘 심장 파편 (07번 W-01, IT-01~04).
 * 아이템 자체(이름·설명·모델·겹치기)는 fabric 패키지 ModItems 에 정식 등록한다. 여기서는 기획서 코드로 구분만 한다.
 */
public final class Items {

    public static final String SWORD = ModItem.SWORD.code, SCROLL = ModItem.SCROLL.code, POTION = ModItem.POTION.code,
            CORE = ModItem.CORE.code, SHARD = ModItem.SHARD.code;

    private Items() {}

    public static boolean isSword(String code) { return SWORD.equals(code); }

    public static boolean isConsumable(String code) { return POTION.equals(code); }
}
