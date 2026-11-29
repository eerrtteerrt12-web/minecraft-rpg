package com.isekai.combat.fabric;

import com.isekai.combat.server.platform.GamePlayer;
import com.isekai.combat.server.platform.GameWorld;
import com.isekai.combat.server.platform.ModItem;
import com.isekai.combat.shared.math.Vec3;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.Set;
import java.util.UUID;

/**
 * GamePlayer 의 Fabric 구현. 부활하면 마인크래프트가 플레이어 개체를 새로 만들기 때문에,
 * 개체를 붙잡아 두지 않고 매번 UUID 로 지금 개체를 찾는다(부활 뒤에도 같은 GamePlayer 를 계속 쓸 수 있음).
 */
final class FabricPlayer implements GamePlayer {

    private final FabricServer server;
    private final UUID uuid;
    private ServerPlayerEntity last;

    FabricPlayer(FabricServer server, ServerPlayerEntity player) {
        this.server = server;
        this.uuid = player.getUuid();
        this.last = player;
    }

    /** 지금 접속 중인 개체(없으면 마지막으로 본 개체) */
    ServerPlayerEntity p() {
        ServerPlayerEntity cur = server.mc.getPlayerManager().getPlayer(uuid);
        if (cur != null) last = cur;
        return last;
    }

    @Override public UUID uuid() { return uuid; }
    @Override public int entityId() { return p().getId(); }
    @Override public String name() { return p().getGameProfile().getName(); }
    @Override public GameWorld world() { return server.wrap((ServerWorld) p().getWorld()); }
    @Override public Vec3 feet() { ServerPlayerEntity e = p(); return new Vec3(e.getX(), e.getY(), e.getZ()); }
    @Override public float yaw() { return p().getYaw(); }
    @Override public float pitch() { return p().getPitch(); }

    @Override
    public Vec3 lookDir() {
        Vec3d v = p().getRotationVec(1.0f);
        return new Vec3(v.x, v.y, v.z);
    }

    @Override public boolean onGround() { return p().isOnGround(); }
    @Override public boolean dead() { return p().isDead(); }
    @Override public boolean online() { return server.mc.getPlayerManager().getPlayer(uuid) != null && !p().isDisconnected(); }
    @Override public double health() { return p().getHealth(); }
    @Override public void setHealth(double hp) { p().setHealth((float) hp); }
    @Override public int ping() { return p().networkHandler.getLatency(); }
    @Override public int foodLevel() { return p().getHungerManager().getFoodLevel(); }
    @Override public boolean privileged() { return p().hasPermissionLevel(2); }

    @Override
    public void send(byte[] data) {
        ServerPlayerEntity e = p();
        if (ServerPlayNetworking.canSend(e, Payloads.S2C.ID)) ServerPlayNetworking.send(e, new Payloads.S2C(data));
    }

    @Override
    public void message(String text, MsgColor color) {
        Formatting f = switch (color) {
            case GREEN -> Formatting.GREEN;
            case RED -> Formatting.RED;
            case GOLD -> Formatting.GOLD;
            case GRAY -> Formatting.GRAY;
            default -> Formatting.WHITE;
        };
        p().sendMessage(Text.literal(text).formatted(f), false);
    }

    @Override
    public void teleport(GameWorld world, Vec3 pos, float yaw, float pitch) {
        ServerWorld w = world instanceof FabricWorld fw ? fw.world : (ServerWorld) p().getWorld();
        p().teleport(w, pos.x(), pos.y(), pos.z(), Set.of(), yaw, pitch, true);
    }

    // ------------------------------------------------------------ 가방
    private PlayerInventory inv() { return p().getInventory(); }

    @Override public String mainHandItem() { return ModItems.code(p().getMainHandStack()); }
    @Override public int inventorySize() { return inv().size(); }
    @Override public String itemAt(int slot) { return ModItems.code(inv().getStack(slot)); }
    @Override public int countAt(int slot) { return inv().getStack(slot).getCount(); }

    @Override
    public void setCountAt(int slot, int count) {
        if (count <= 0) inv().setStack(slot, ItemStack.EMPTY);
        else inv().getStack(slot).setCount(count);
        inv().markDirty();
    }

    @Override
    public void setItem(int slot, ModItem item, int count) {
        inv().setStack(slot, ModItems.stack(item, count));
        inv().markDirty();
    }

    @Override
    public void giveItem(ModItem item, int count) {
        inv().offerOrDrop(ModItems.stack(item, count));
    }

    // ------------------------------------------------------------ 속성
    private static RegistryEntry<EntityAttribute> attr(Attr a) {
        return switch (a) {
            case MAX_HEALTH -> EntityAttributes.MAX_HEALTH;
            case MOVEMENT_SPEED -> EntityAttributes.MOVEMENT_SPEED;
            case JUMP_STRENGTH -> EntityAttributes.JUMP_STRENGTH;
        };
    }

    @Override
    public void setAttributeBonus(Attr a, String key, double value, AttrOp op) {
        EntityAttributeInstance inst = p().getAttributeInstance(attr(a));
        if (inst == null) return;
        Identifier id = Identifier.of(IsekaiCombatMod.MOD_ID, key);
        inst.removeModifier(id);
        if (value == 0) return;
        EntityAttributeModifier.Operation o = op == AttrOp.ADD ? EntityAttributeModifier.Operation.ADD_VALUE
                : EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
        EntityAttributeModifier m = new EntityAttributeModifier(id, value, o);
        // 최대 체력은 저장해야 다시 접속했을 때 체력이 20으로 잘리지 않는다. 이동·점프는 매 틱 다시 정하므로 임시
        if (a == Attr.MAX_HEALTH) inst.addPersistentModifier(m);
        else inst.addTemporaryModifier(m);
    }

    @Override
    public double attributeBase(Attr a) {
        EntityAttributeInstance inst = p().getAttributeInstance(attr(a));
        return inst == null ? 20 : inst.getBaseValue();
    }

    // ------------------------------------------------------------ 저장(데이터 첨부, 플레이어 저장 파일 안)
    @Override
    public String loadProfile() {
        return ((AttachmentTarget) p()).getAttached(IsekaiCombatMod.PROFILE);
    }

    @Override
    public void saveProfile(String json) {
        ((AttachmentTarget) p()).setAttached(IsekaiCombatMod.PROFILE, json);
    }

    @Override
    public boolean equals(Object o) { return o instanceof FabricPlayer fp && fp.uuid.equals(uuid); }

    @Override
    public int hashCode() { return uuid.hashCode(); }
}
