package com.endermnkafa.mcaifriend;

import com.endermnkafa.mcaifriend.player.KayaConnection;
import com.endermnkafa.mcaifriend.player.KayaPacketListener;
import com.endermnkafa.mcaifriend.player.KayaServerPlayer;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.util.List;

@Mod(McAiFriendMod.MOD_ID)
public class McAiFriendMod {
    public static final String MOD_ID = "mcaifriend";
    private static final String DEFAULT_WS_URL = "ws://127.0.0.1:8765/ws/minecraft";
    private static final Logger LOGGER = LogUtils.getLogger();

    private MinecraftServer currentServer;
    private KayaServerPlayer kayaPlayer;

    // BUG 6 FIX: Ayri cooldown sayaclari (olaylar birbirini susturmaz)
    private long lastHitByPlayerMs = 0L;
    private long lastLowHealthMs = 0L;
    private long lastNightAlertMs = 0L;
    private long lastAutonomyMs = 0L;
    private long lastPlayerChatMs = 0L;

    private boolean nightAnnounced = false;
    private int tickCounter = 0;
    private int respawnCountdownTicks = -1;
    private int initialSpawnDelayTicks = -1;
    private int autonomyTicks = 0;
    private boolean autonomyEnabled = true;

    private final AiWebSocketClient wsClient;

    public McAiFriendMod() {
        this.wsClient = new AiWebSocketClient(DEFAULT_WS_URL, this::handleAiReply);
        MinecraftForge.EVENT_BUS.register(this);
        LOGGER.info("[McAiFriend] Mod yuklendi (v0.6.1 - Tam Bug Tarama Duzeltmesi).");
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        this.currentServer = event.getServer();
        this.wsClient.connectAsync();
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        if (this.kayaPlayer != null && this.currentServer != null) {
            try {
                // BUG 8 FIX: Kapanirken 0 canla kaydedilmesini onle
                if (!this.kayaPlayer.isAlive()) {
                    this.kayaPlayer.setHealth(this.kayaPlayer.getMaxHealth());
                    this.kayaPlayer.clearFire();
                }
                this.currentServer.getPlayerList().remove(this.kayaPlayer);
            } catch (Exception ignored) {
            }
        }
        this.wsClient.disconnect();
        this.kayaPlayer = null;
        this.currentServer = null;
        this.respawnCountdownTicks = -1;
        this.initialSpawnDelayTicks = -1;
    }

    @SubscribeEvent
    public void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer && !(event.getEntity() instanceof KayaServerPlayer)) {
            this.initialSpawnDelayTicks = 40;
        }
    }

    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof KayaServerPlayer kaya) {
            kaya.clearPlan();
            this.respawnCountdownTicks = 100; // 5 saniye (1 sn olum animasyonu + 4 sn bekleme)
            ServerPlayer player = getRealPlayer();
            if (player != null) {
                String killer = event.getSource().getEntity() != null
                        ? event.getSource().getEntity().getName().getString()
                        : event.getSource().getMsgId();
                JsonObject ctx = WorldStateCollector.collect(player, null);
                wsClient.sendGameEvent("kaya_died", "Az once oldun! Seni olduren: " + killer + ". 5 saniye sonra yeniden dogacaksin.", ctx);
            }
        }
    }

    @SubscribeEvent
    public void onLivingHurt(LivingHurtEvent event) {
        long now = System.currentTimeMillis();
        if (event.getEntity() instanceof KayaServerPlayer kaya && event.getSource().getEntity() instanceof ServerPlayer attacker && !(attacker instanceof KayaServerPlayer)) {
            if (kaya.isAlive() && (now - lastHitByPlayerMs) > 15_000L) {
                lastHitByPlayerMs = now;
                JsonObject ctx = WorldStateCollector.collect(attacker, kaya);
                wsClient.sendGameEvent("kaya_hit_by_player", "Oyuncu sana vurdu! Ona saldirmiyorsun, arkadasca ama dobra tepki ver.", ctx);
            }
            return;
        }
        if (event.getEntity() instanceof ServerPlayer player && !(player instanceof KayaServerPlayer)) {
            float afterHealth = player.getHealth() - event.getAmount();
            if (afterHealth > 0 && afterHealth <= 10.0F && (now - lastLowHealthMs) > 35_000L) {
                lastLowHealthMs = now;
                JsonObject ctx = WorldStateCollector.collect(player, kayaPlayer);
                wsClient.sendGameEvent("player_low_health", "Oyuncu hasar aldi, kalan can: " + Math.round(afterHealth) + "/20. Yakinda dusman varsa hemen attack_hostiles ile yardima kos!", ctx);
            }
        }
    }

    @SubscribeEvent
    public void onServerChat(ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        if (player instanceof KayaServerPlayer) return;
        String sender = player.getGameProfile().getName();
        String message = event.getRawText();
        if (message == null || message.isBlank()) return;
        JsonObject ctx = WorldStateCollector.collect(player, kayaPlayer);
        this.lastPlayerChatMs = System.currentTimeMillis();
        boolean sent = wsClient.sendPlayerChat(sender, message, ctx);
        if (!sent) {
            player.sendSystemMessage(Component.literal("[AI] Yerel AI sunucusuna bagli degil ('/ai reconnect').").withStyle(ChatFormatting.GRAY));
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || currentServer == null) return;

        // BUG 1 FIX: Kaya oluyken de (!isRemoved) tick'le ki deathTime 20'ye ulasip cesedi dunyadan silinsin!
        if (kayaPlayer != null && !kayaPlayer.isRemoved()) {
            kayaPlayer.tickAiAndPhysics();
        }

        if (initialSpawnDelayTicks > 0) {
            initialSpawnDelayTicks--;
        } else if (initialSpawnDelayTicks == 0) {
            initialSpawnDelayTicks = -1;
            ServerPlayer owner = getRealPlayer();
            if (owner != null) {
                spawnOrTeleportKaya(owner, false);
            }
        }

        if (respawnCountdownTicks > 0) {
            respawnCountdownTicks--;
        } else if (respawnCountdownTicks == 0) {
            respawnCountdownTicks = -1;
            ServerPlayer owner = getRealPlayer();
            if (owner != null) {
                respawnKaya(owner);
            }
        }

        // Otonom yasam dongusu: her ~30 saniyede bir Kaya bosta ise kendi kararini verir
        if (autonomyEnabled && kayaPlayer != null && kayaPlayer.isAlive()
                && (kayaPlayer.getMode() == KayaServerPlayer.Mode.FOLLOW || kayaPlayer.getMode() == KayaServerPlayer.Mode.ROAM)) {
            if (++autonomyTicks >= 600) {
                autonomyTicks = 0;
                long nowMs = System.currentTimeMillis();
                if ((nowMs - lastPlayerChatMs) > 25_000L && (nowMs - lastAutonomyMs) > 25_000L) {
                    ServerPlayer pAuto = getRealPlayer();
                    if (pAuto != null) {
                        lastAutonomyMs = nowMs;
                        wsClient.sendAutonomyTick(WorldStateCollector.collect(pAuto, kayaPlayer));
                    }
                }
            }
        }

        if (++tickCounter < 100) return;
        tickCounter = 0;

        ServerPlayer player = getRealPlayer();
        if (player == null) return;
        long dayTime = player.serverLevel().getDayTime() % 24000L;
        if (dayTime >= 12500L && dayTime <= 13500L && !nightAnnounced) {
            nightAnnounced = true;
            long now = System.currentTimeMillis();
            if ((now - lastNightAlertMs) > 60_000L) {
                lastNightAlertMs = now;
                JsonObject ctx = WorldStateCollector.collect(player, kayaPlayer);
                wsClient.sendGameEvent("night_approaching", "Hava kararmaya basladi, gece yaklasiyor.", ctx);
            }
        } else if (dayTime < 12000L) {
            nightAnnounced = false;
        }
    }

    @SubscribeEvent
    public void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(
            Commands.literal("ai")
                .then(Commands.literal("status").executes(ctx -> {
                    boolean ok = wsClient.isConnected();
                    ctx.getSource().sendSuccess(() -> Component.literal("[AI] Baglanti: " + (ok ? "BAGLI" : "BAGLI DEGIL")).withStyle(ok ? ChatFormatting.GREEN : ChatFormatting.RED), false);
                    return 1;
                }))
                .then(Commands.literal("reconnect").executes(ctx -> {
                    wsClient.disconnect();
                    wsClient.connectAsync();
                    ctx.getSource().sendSuccess(() -> Component.literal("[AI] Yeniden baglaniliyor...").withStyle(ChatFormatting.YELLOW), false);
                    return 1;
                }))
                .then(Commands.literal("spawn").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    if (kayaPlayer != null && !kayaPlayer.isAlive()) {
                        respawnKaya(player);
                    } else {
                        spawnOrTeleportKaya(player, true);
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("[AI] Kaya yanina geldi!").withStyle(ChatFormatting.AQUA), false);
                    return 1;
                }))
                .then(Commands.literal("auto").executes(ctx -> {
                    autonomyEnabled = !autonomyEnabled;
                    ctx.getSource().sendSuccess(() -> Component.literal("[AI] Otonom mod: " + (autonomyEnabled ? "ACIK" : "KAPALI")).withStyle(ChatFormatting.AQUA), false);
                    return 1;
                }))
                .then(Commands.literal("inv").executes(ctx -> {
                    if (kayaPlayer == null || !kayaPlayer.isAlive()) {
                        ctx.getSource().sendFailure(Component.literal("[AI] Kaya su an dunyada degil."));
                        return 0;
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("[Kaya Envanter] " + kayaPlayer.getInventorySummary()).withStyle(ChatFormatting.AQUA), false);
                    return 1;
                }))
        );
    }

    private ServerPlayer getRealPlayer() {
        if (currentServer == null) return null;
        for (ServerPlayer p : currentServer.getPlayerList().getPlayers()) {
            if (!(p instanceof KayaServerPlayer)) return p;
        }
        return null;
    }

    private void attachCallback(KayaServerPlayer kaya) {
        kaya.setActionResultCallback((ok, detail) -> {
            ServerPlayer owner = getRealPlayer();
            if (owner != null) {
                JsonObject ctx = WorldStateCollector.collect(owner, kaya);
                wsClient.sendActionResult(ok, detail, ctx);
            }
        });
    }

    private void spawnOrTeleportKaya(ServerPlayer owner, boolean forceTeleport) {
        if (currentServer == null) return;
        try {
            if (kayaPlayer != null && kayaPlayer.isAlive() && currentServer.getPlayerList().getPlayers().contains(kayaPlayer)) {
                if (forceTeleport) {
                    kayaPlayer.fallDistance = 0.0F;
                    kayaPlayer.teleportTo(owner.serverLevel(), owner.getX() + 2.0D, owner.getY(), owner.getZ() + 2.0D, owner.getYRot(), 0.0F);
                }
                return;
            }
            if (kayaPlayer != null) {
                kayaPlayer.setHealth(kayaPlayer.getMaxHealth());
                kayaPlayer.clearFire();
                try { currentServer.getPlayerList().remove(kayaPlayer); } catch (Exception ignored) {}
                kayaPlayer = null;
            }
            ServerLevel level = owner.serverLevel();
            KayaConnection conn = new KayaConnection();
            KayaServerPlayer kaya = new KayaServerPlayer(currentServer, level);
            currentServer.getPlayerList().placeNewPlayer(conn, kaya);
            kaya.connection = new KayaPacketListener(currentServer, conn, kaya);
            kaya.setHealth(kaya.getMaxHealth());
            kaya.getFoodData().setFoodLevel(20);
            kaya.fallDistance = 0.0F;
            kaya.clearFire();
            kaya.removeAllEffects();
            kaya.teleportTo(level, owner.getX() + 2.0D, owner.getY(), owner.getZ() + 2.0D, owner.getYRot(), 0.0F);
            attachCallback(kaya);
            this.kayaPlayer = kaya;
        } catch (Exception e) {
            LOGGER.error("[McAiFriend] Kaya oyuna sokulurken hata olustu:", e);
            owner.sendSystemMessage(Component.literal("[AI] Kaya dogurulurken hata: " + e.getMessage()).withStyle(ChatFormatting.RED));
        }
    }

    private void respawnKaya(ServerPlayer owner) {
        if (currentServer == null) return;
        // BUG 3 FIX: Cift respawn'i engellemek icin sayaci her zaman sifirla
        this.respawnCountdownTicks = -1;
        if (kayaPlayer != null) {
            kayaPlayer.reviveAt(owner.serverLevel(), owner.getX() + 2.0D, owner.getY(), owner.getZ() + 2.0D, owner.getYRot());
            return;
        }
        spawnOrTeleportKaya(owner, true);
    }

    private void handleAiReply(String aiName, String reply, List<JsonObject> steps) {
        MinecraftServer server = this.currentServer;
        if (server == null) return;
        server.execute(() -> {
            if (reply != null && !reply.isBlank()) {
                Component formatted = Component.literal("[" + aiName + "] ")
                        .withStyle(ChatFormatting.AQUA)
                        .append(Component.literal(reply).withStyle(ChatFormatting.WHITE));
                server.getPlayerList().broadcastSystemMessage(formatted, false);
            }
            if (steps != null && !steps.isEmpty()) {
                executeSteps(steps);
            }
        });
    }

    private void executeSteps(List<JsonObject> steps) {
        ServerPlayer owner = getRealPlayer();
        if (owner == null) return;

        boolean asksRespawn = steps.stream().anyMatch(s -> "respawn".equals(s.has("action") ? s.get("action").getAsString() : ""));
        if (asksRespawn) {
            respawnKaya(owner);
            if (steps.size() == 1) return;
        }
        // BUG 3 FIX: Olum animasyonu devam ediyorsa baska eylem geldiginde zorla canlandirma (respawn haric)
        if (kayaPlayer == null || !kayaPlayer.isAlive()) {
            return;
        }
        String summary = steps.stream().map(s -> s.has("action") ? s.get("action").getAsString() : "?").reduce((a, b) -> a + " -> " + b).orElse("");
        owner.sendSystemMessage(Component.literal("[Kaya gorev] " + summary).withStyle(ChatFormatting.DARK_GRAY));
        kayaPlayer.enqueueSteps(steps);
    }
}
