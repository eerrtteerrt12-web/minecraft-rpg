package com.isekai.combat.fabric;

import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import net.minecraft.world.World;

/**
 * 정식 등록한 개체 두 종류(예전: 바닐라 철골렘·투명 갑옷 거치대를 빌려 씀).
 * 둘 다 "자리만 차지하는 몸"이다: AI·중력·바닐라 피해가 없고, 위치·판정·모션은 서버 판정 코드(GolemBoss·DummyManager)가 정한다.
 * 클라이언트는 이 개체를 직접 그리지 않고(EmptyEntityRenderer), 서버가 보낸 상태로 우리 모델을 그린다(WorldRender).
 * 저장하지 않는다(서버를 다시 켜면 사라지고, 필요하면 다시 소환).
 */
public final class ModEntities {

    public static EntityType<PropEntity> RUSTED_WARDEN;
    public static EntityType<PropEntity> TRAINING_DUMMY;

    private ModEntities() {}

    public static final class PropEntity extends MobEntity {
        public PropEntity(EntityType<? extends MobEntity> type, World world) {
            super(type, world);
            setAiDisabled(true);
            setNoGravity(true);
            setInvulnerable(true);
            setSilent(true);
        }

        @Override public boolean isPushable() { return false; }

        @Override public boolean shouldSave() { return false; }

        @Override public boolean canImmediatelyDespawn(double distanceSquared) { return false; }
    }

    static void register() {
        // 녹슨 수문장: 키 약 3.4블록(GolemGen B-01e). 판정은 GolemDefs 피격 상자로 하고, 이 크기는 블록 충돌·선택용
        RUSTED_WARDEN = register("rusted_warden", 1.8f, 3.4f, 10);
        // 허수아비: 플레이어와 같은 리그(DummyGen)
        TRAINING_DUMMY = register("training_dummy", 0.6f, 1.9f, 8);
        FabricDefaultAttributeRegistry.register(RUSTED_WARDEN, MobEntity.createMobAttributes());
        FabricDefaultAttributeRegistry.register(TRAINING_DUMMY, MobEntity.createMobAttributes());
    }

    private static EntityType<PropEntity> register(String path, float width, float height, int trackingChunks) {
        Identifier id = Identifier.of(IsekaiCombatMod.MOD_ID, path);
        RegistryKey<EntityType<?>> key = RegistryKey.of(RegistryKeys.ENTITY_TYPE, id);
        EntityType<PropEntity> type = EntityType.Builder.<PropEntity>create(PropEntity::new, SpawnGroup.MISC)
                .dimensions(width, height)
                .maxTrackingRange(trackingChunks)
                .disableSaving()
                .disableSummon()
                .build(key);
        return Registry.register(Registries.ENTITY_TYPE, key, type);
    }
}
