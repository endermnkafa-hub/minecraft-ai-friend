package com.endermnkafa.mcaifriend;

import com.mojang.logging.LogUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

@Mod(McAiFriendMod.MOD_ID)
public class McAiFriendMod {
    public static final String MOD_ID = "mcaifriend";
    private static final String DEFAULT_WS_URL = "ws://127.0.0.1:8765/ws/minecraft";
    private static final Logger LOGGER = LogUtils.getLogger();

    private MinecraftServer currentServer;
    private final AiWebSocketClient wsClient;

    public McAiFriendMod() {
        this.wsClient = new AiWebSocketClient(DEFAULT_WS_URL, this::handleAiReply);
        MinecraftForge.EVENT_BUS.register(this);
        LOGGER.info("[McAiFriend] Mod yuklendi.");
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        this.currentServer = event.getServer();
        this.wsClient.connectAsync();
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        this.wsClient.disconnect();
        this.currentServer = null;
    }

    @SubscribeEvent
    public void onServerChat(ServerChatEvent event) {
        String sender = event.getPlayer().getGameProfile().getName();
        String message = event.getRawText();
        if (message == null || message.isBlank()) {
            return;
        }
        boolean sent = wsClient.sendPlayerChat(sender, message);
        if (!sent && currentServer != null) {
            event.getPlayer().sendSystemMessage(
                Component.literal("[AI] Yerel AI sunucusuna bagli degil (ai-server calisiyor mu? '/ai reconnect' deneyebilirsin).")
                    .withStyle(ChatFormatting.GRAY)
            );
        }
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
            Commands.literal("ai")
                .then(Commands.literal("status").executes(ctx -> {
                    boolean ok = wsClient.isConnected();
                    ctx.getSource().sendSuccess(
                        () -> Component.literal("[AI] Baglanti durumu: " + (ok ? "BAGLI" : "BAGLI DEGIL"))
                            .withStyle(ok ? ChatFormatting.GREEN : ChatFormatting.RED),
                        false
                    );
                    return 1;
                }))
                .then(Commands.literal("reconnect").executes(ctx -> {
                    wsClient.disconnect();
                    wsClient.connectAsync();
                    ctx.getSource().sendSuccess(
                        () -> Component.literal("[AI] Yeniden baglaniliyor...").withStyle(ChatFormatting.YELLOW),
                        false
                    );
                    return 1;
                }))
        );
    }

    private void handleAiReply(String aiName, String reply) {
        MinecraftServer server = this.currentServer;
        if (server == null) {
            return;
        }
        server.execute(() -> {
            Component formatted = Component.literal("[" + aiName + "] ")
                    .withStyle(ChatFormatting.AQUA)
                    .append(Component.literal(reply).withStyle(ChatFormatting.WHITE));
            server.getPlayerList().broadcastSystemMessage(formatted, false);
        });
    }
}
