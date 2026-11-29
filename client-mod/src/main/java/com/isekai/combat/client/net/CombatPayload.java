package com.isekai.combat.client.net;

import com.isekai.combat.shared.protocol.CombatChannelConstants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Raw-byte CustomPacketPayload on "isekai:combat_v1" matching Paper Messenger framing 1:1.
 */
public record CombatPayload(byte[] data) implements CustomPacketPayload {

    public static final ResourceLocation CHANNEL_RL = ResourceLocation.parse(CombatChannelConstants.CHANNEL_ID);
    public static final Type<CombatPayload> TYPE = new Type<>(CHANNEL_RL);
    public static final StreamCodec<FriendlyByteBuf, CombatPayload> CODEC = StreamCodec.of(
            (buf, payload) -> buf.writeBytes(payload.data()),
            buf -> {
                byte[] bytes = new byte[buf.readableBytes()];
                buf.readBytes(bytes);
                return new CombatPayload(bytes);
            }
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
