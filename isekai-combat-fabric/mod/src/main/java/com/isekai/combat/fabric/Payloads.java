package com.isekai.combat.fabric;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/**
 * 서버 ↔ 클라이언트 메시지 두 개(c2s / s2c). 내용은 shared 의 Proto 바이트 그대로(예전 Paper PluginMessage 와 같은 형식).
 * 서버와 클라이언트가 같은 모드라서 등록은 여기 한 번(공용 초기화)만 한다.
 */
public final class Payloads {

    public record C2S(byte[] data) implements CustomPayload {
        public static final Id<C2S> ID = new Id<>(Identifier.of(IsekaiCombatMod.MOD_ID, "c2s"));
        public static final PacketCodec<RegistryByteBuf, C2S> CODEC = PacketCodec.of(
                (p, buf) -> buf.writeBytes(p.data()),
                buf -> { byte[] b = new byte[buf.readableBytes()]; buf.readBytes(b); return new C2S(b); });
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    public record S2C(byte[] data) implements CustomPayload {
        public static final Id<S2C> ID = new Id<>(Identifier.of(IsekaiCombatMod.MOD_ID, "s2c"));
        public static final PacketCodec<RegistryByteBuf, S2C> CODEC = PacketCodec.of(
                (p, buf) -> buf.writeBytes(p.data()),
                buf -> { byte[] b = new byte[buf.readableBytes()]; buf.readBytes(b); return new S2C(b); });
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    private Payloads() {}

    static void register() {
        PayloadTypeRegistry.playC2S().register(C2S.ID, C2S.CODEC);
        PayloadTypeRegistry.playS2C().register(S2C.ID, S2C.CODEC);
    }
}
