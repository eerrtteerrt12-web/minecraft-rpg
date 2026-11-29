package com.isekai.combat.client.net;

import com.isekai.combat.shared.protocol.Proto;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

/** Paper PluginMessage 와 바이트 단위로 호환되는 Fabric 페이로드 두 개(c2s / s2c) */
public final class ClientNet {

    public record C2S(byte[] data) implements CustomPayload {
        public static final Id<C2S> ID = new Id<>(Identifier.of("isekaicombat", "c2s"));
        public static final PacketCodec<RegistryByteBuf, C2S> CODEC = PacketCodec.of(
                (p, buf) -> buf.writeBytes(p.data()),
                buf -> { byte[] b = new byte[buf.readableBytes()]; buf.readBytes(b); return new C2S(b); });
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    public record S2C(byte[] data) implements CustomPayload {
        public static final Id<S2C> ID = new Id<>(Identifier.of("isekaicombat", "s2c"));
        public static final PacketCodec<RegistryByteBuf, S2C> CODEC = PacketCodec.of(
                (p, buf) -> buf.writeBytes(p.data()),
                buf -> { byte[] b = new byte[buf.readableBytes()]; buf.readBytes(b); return new S2C(b); });
        @Override public Id<? extends CustomPayload> getId() { return ID; }
    }

    private ClientNet() {}

    public static void register(ClientState state) {
        PayloadTypeRegistry.playC2S().register(C2S.ID, C2S.CODEC);
        PayloadTypeRegistry.playS2C().register(S2C.ID, S2C.CODEC);
        ClientPlayNetworking.registerGlobalReceiver(S2C.ID, (payload, ctx) -> {
            byte[] copy = payload.data();
            ctx.client().execute(() -> state.handle(copy, ctx.client()));
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                client.execute(() -> send(new Proto.Writer(Proto.C2S_HELLO).i(Proto.PROTOCOL_VERSION))));
    }

    public static boolean send(Proto.Writer w) {
        if (ClientPlayNetworking.canSend(C2S.ID)) {
            ClientPlayNetworking.send(new C2S(w.bytes()));
            return true;
        }
        return false;
    }

    public static void input(int kind) { send(new Proto.Writer(Proto.C2S_INPUT).b(kind)); }
    public static void input(int kind, int a, int b) { send(new Proto.Writer(Proto.C2S_INPUT).b(kind).i(a).i(b)); }
    public static void command(String cmd) { send(new Proto.Writer(Proto.C2S_COMMAND).s(cmd)); }
}
