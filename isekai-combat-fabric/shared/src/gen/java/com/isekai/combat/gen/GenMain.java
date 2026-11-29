package com.isekai.combat.gen;

import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 에셋 생성기 진입점: gradlew :shared:genAssets
 * 결과는 mod/src/main/resources/assets/isekaicombat/ 아래(원본 하나, 서버 판정과 클라이언트 그리기가 같은 파일을 읽음).
 */
public final class GenMain {
    public static void main(String[] args) throws Exception {
        Path assets = Path.of(args[0]);
        String which = args.length > 1 ? args[1] : "all";
        if (which.equals("debug")) {
            PlayerGen.init(PlayerGen.rigGeo(), PlayerGen.swordGeo());
            PlayerGen.Pose p = new PlayerGen.Pose();
            for (double ang : new double[]{0, -45, -90}) {
                p.rot.put("right_leg", new com.isekai.combat.shared.math.Vec3(ang, 0, 0));
                var rp = PlayerGen.eval(p);
                System.out.println("leg " + ang + " foot=" + rp.locator("right_foot") + " fist=" + rp.locator("right_fist"));
            }
            return;
        }
        if (which.equals("all") || which.equals("player")) {
            JsonObject rig = PlayerGen.rigGeo();
            JsonObject sword = PlayerGen.swordGeo();
            JsonOut.write(assets.resolve("geckolib/models/entity/player_rig.geo.json"), rig);
            JsonOut.write(assets.resolve("geckolib/models/item/w01_apprentice_straight_sword.geo.json"), sword);
            PlayerGen.init(rig, sword);
            JsonOut.write(assets.resolve("player_animations/player_sword_combat.animation.json"), PlayerGen.animations());
            Files.writeString(assets.resolve("../../../../../../build-logs/motion-checkpoint-report.txt").normalize(),
                    String.join("\n", PlayerGen.report), StandardCharsets.UTF_8);
            for (String s : PlayerGen.report) System.out.println(s);
        }
        if (which.equals("all") || which.equals("golem")) {
            GolemGen.generate(assets);
            for (String s : GolemGen.report) System.out.println(s);
        }
        if (which.equals("all") || which.equals("textures")) {
            TextureGen.generate(assets);
        }
        if (which.equals("all") || which.equals("dummy")) {
            JsonOut.write(assets.resolve("geckolib/models/entity/training_dummy.geo.json"), DummyGen.geo());
        }
        System.out.println("에셋 생성 완료");
    }
}
