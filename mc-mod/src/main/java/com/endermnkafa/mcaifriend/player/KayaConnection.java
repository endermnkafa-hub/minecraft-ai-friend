package com.endermnkafa.mcaifriend.player;

import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;

import java.net.InetSocketAddress;
import java.net.SocketAddress;

/**
 * EmbeddedChannel ile baslatilan sahte yerel baglanti.
 * Forge ve Minecraft 1.20.1'in null channel / gecersiz oyuncu verisi hatasini onler.
 */
public class KayaConnection extends Connection {
    public KayaConnection() {
        super(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(this);
        this.setProtocol(ConnectionProtocol.PLAY);
    }

    @Override
    public boolean isConnected() {
        return true;
    }

    @Override
    public boolean isMemoryConnection() {
        return true;
    }

    @Override
    public SocketAddress getRemoteAddress() {
        return InetSocketAddress.createUnresolved("127.0.0.1", 0);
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
    public void tick() {
        // no-op
    }

    @Override
    public void setReadOnly() {
        // no-op
    }

    @Override
    public void handleDisconnection() {
        // no-op
    }

    @Override
    public void disconnect(Component reason) {
        // no-op
    }
}
