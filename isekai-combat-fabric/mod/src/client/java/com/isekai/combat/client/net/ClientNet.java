package com.isekai.combat.client.net;

import com.isekai.combat.fabric.Payloads;
import com.isekai.combat.shared.protocol.Proto;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** 서버와 주고받는 메시지(c2s / s2c). 메시지 종류 등록은 공용 쪽 Payloads 가 한 번 한다 */
public final class ClientNet {

    private ClientNet() {}

    public static void register(ClientState state) {
        ClientPlayNetworking.registerGlobalReceiver(Payloads.S2C.ID, (payload, ctx) -> {
            byte[] copy = payload.data();
            ctx.client().execute(() -> state.handle(copy, ctx.client()));
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                client.execute(() -> send(new Proto.Writer(Proto.C2S_HELLO).i(Proto.PROTOCOL_VERSION))));
    }

    public static boolean send(Proto.Writer w) {
        if (ClientPlayNetworking.canSend(Payloads.C2S.ID)) {
            ClientPlayNetworking.send(new Payloads.C2S(w.bytes()));
            return true;
        }
        return false;
    }

    public static void input(int kind) { send(new Proto.Writer(Proto.C2S_INPUT).b(kind)); }
    public static void input(int kind, int a, int b) { send(new Proto.Writer(Proto.C2S_INPUT).b(kind).i(a).i(b)); }
    public static void command(String cmd) { send(new Proto.Writer(Proto.C2S_COMMAND).s(cmd)); }
}
