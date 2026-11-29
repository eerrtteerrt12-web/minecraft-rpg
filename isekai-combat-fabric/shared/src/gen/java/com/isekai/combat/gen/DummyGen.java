package com.isekai.combat.gen;

import com.google.gson.JsonObject;
import com.isekai.combat.shared.math.Vec3;

/**
 * D-01 훈련 허수아비: 플레이어 리그와 같은 뼈 이름·피벗(02번 6.1 사람형 피격 상자, 같은 모션 재생 가능).
 * 텍스처 d01_training_dummy.png 64x64: 왼쪽 절반 짚, 오른쪽 절반 나무.
 */
final class DummyGen {
    private DummyGen() {}

    static JsonObject geo() {
        JsonOut.Geo g = new JsonOut.Geo("geometry.isekaicombat.training_dummy", 64, 64);
        int[] straw = {0, 0, 32, 32}, straw2 = {0, 32, 32, 32}, wood = {32, 0, 32, 64}, woodS = {40, 0, 8, 64};
        JsonObject root = g.bone("root", null, Vec3.ZERO, null);
        JsonOut.Geo.cube(root, new Vec3(-1.5, 0, -1.5), new Vec3(3, 13, 3), woodS);           // 기둥
        JsonOut.Geo.cube(root, new Vec3(-5, 0, -5), new Vec3(10, 1.5, 10), wood);             // 받침
        JsonObject body = g.bone("body", "root", new Vec3(0, 12, 0), null);
        JsonOut.Geo.cube(body, new Vec3(-4.5, 11, -2.5), new Vec3(9, 13.5, 5), straw);         // 짚 몸통 + 가죽 조끼
        JsonObject head = g.bone("head", "body", new Vec3(0, 24, 0), null);
        JsonOut.Geo.cube(head, new Vec3(-4, 24, -4), new Vec3(8, 8, 8), straw2);
        JsonObject ra = g.bone("right_arm", "body", new Vec3(5, 22, 0), null);
        JsonOut.Geo.cube(ra, new Vec3(4, 10, -2), new Vec3(4, 12, 4), straw2);
        JsonOut.Geo.locator(ra, "right_fist", new Vec3(6, 11, 0));
        JsonObject la = g.bone("left_arm", "body", new Vec3(-5, 22, 0), null);
        JsonOut.Geo.cube(la, new Vec3(-8, 10, -2), new Vec3(4, 12, 4), straw2);
        JsonOut.Geo.locator(la, "left_hand", new Vec3(-6, 12, 0));
        g.bone("right_leg", "root", new Vec3(1.9, 12, 0), null);
        g.bone("left_leg", "root", new Vec3(-1.9, 12, 0), null);
        g.bone("right_item", "right_arm", new Vec3(6, 12, 0), new Vec3(90, 0, 0));
        g.bone("left_item", "left_arm", new Vec3(-6, 12, 0), new Vec3(90, 0, 0));
        return g.toJson();
    }
}
