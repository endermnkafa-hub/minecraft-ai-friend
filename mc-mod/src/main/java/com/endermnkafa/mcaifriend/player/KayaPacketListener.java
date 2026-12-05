package com.endermnkafa.mcaifriend.player;

import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/**
 * Keep-alive zaman asimina takilmadan KayaServerPlayer'in gercek oyuncu tick'ini calistirir.
 */
public class KayaPacketListener extends ServerGamePacketListenerImpl {
    public KayaPacketListener(MinecraftServer server, Connection connection, ServerPlayer player) {
        super(server, connection, player);
    }

    @Override
    public void tick() {
        if (this.player instanceof KayaServerPlayer kaya) {
            kaya.tickAiAndPhysics();
        }
    }

    @Override
    public void send(Packet<?> packet) {
        // no-op
    }

    @Override
    public void send(Packet<?> packet, PacketSendListener listener) {
        // no-op
    }

    @Override
    public void disconnect(Component reason) {
        // no-op
    }
}
