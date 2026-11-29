package com.isekai.combat.client;

import com.isekai.combat.client.config.ClientConfig;
import com.isekai.combat.client.hud.Hud;
import com.isekai.combat.client.input.InputController;
import com.isekai.combat.client.input.Keys;
import com.isekai.combat.client.net.ClientNet;
import com.isekai.combat.client.net.ClientState;
import com.isekai.combat.client.render.WorldRender;
import com.isekai.combat.client.test.AutoDemo;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.motion.MotionTrack;
import net.fabricmc.api.ClientModInitializer;
import com.isekai.combat.fabric.ModEntities;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.render.entity.EmptyEntityRenderer;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.bernie.geckolib.cache.GeckoLibResources;

/**
 * Fabric 1.21.8 클라이언트 진입점(공용 진입점 IsekaiCombatMod 다음에 실행): 입력·카메라·HUD v5·상태창·훈련장 메뉴·리그 그리기·골렘/허수아비 모델·예고·효과.
 */
public final class IsekaiCombatClientMod implements ClientModInitializer {

    public static final String MOD_ID = "isekaicombat";
    public static final Logger LOG = LoggerFactory.getLogger(MOD_ID);
    private static ClientState state;
    private static boolean checkedGeo;

    @Override
    public void onInitializeClient() {
        state = new ClientState();
        // 골렘·허수아비 개체는 바닐라식으로 그리지 않는다: 서버가 보낸 상태로 WorldRender 가 우리 모델을 그림
        EntityRendererRegistry.register(ModEntities.RUSTED_WARDEN, EmptyEntityRenderer::new);
        EntityRendererRegistry.register(ModEntities.TRAINING_DUMMY, EmptyEntityRenderer::new);
        ClientConfig.load();
        Keys.register();
        ClientNet.register(state);
        InputController.register(state);
        WorldRender.register(state);
        Hud.register(state);
        // 서버와 같은 모션·모델 파일을 미리 읽어 둠(판독 오류는 시작할 때 드러나게)
        MotionTrack.Assets a = MotionTrack.assets();
        LOG.info("이세계 전투: 플레이어 모션 {}개, 칼날 {}블록, 골렘 모션 {}개", a.tracks.size(), a.bladeLengthBlocks(), GolemDefs.anims().clips().size());
        ClientTickEvents.END_CLIENT_TICK.register(c -> {
            if (!checkedGeo && c.world != null) {
                checkedGeo = true;
                // GeckoLib 이 같은 geo.json 을 읽었는지 확인(형식 검증)
                var baked = GeckoLibResources.getBakedModels();
                for (String id : new String[]{"entity/hamlet_iron_golem", "item/w01_apprentice_straight_sword", "entity/player_rig", "entity/training_dummy"}) {
                    LOG.info("GeckoLib 모델 {}: {}", id, baked.containsKey(Identifier.of(MOD_ID, id)) ? "로드됨" : "없음");
                }
            }
        });
        AutoDemo.registerIfEnabled(state);
    }

    public static ClientState state() { return state; }

    public static void touch() {}
}
