package com.endermnkafa.mcaifriend;

import com.endermnkafa.mcaifriend.entity.KayaEntity;
import com.endermnkafa.mcaifriend.entity.ModEntities;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.ServerChatEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

import java.util.List;
import java.util.UUID;

@Mod(McAiFriendMod.MOD_ID)
public class McAiFriendMod {
    public static final String MOD_ID = "mcaifriend";
    private static final String DEFAULT_WS_URL = "ws://127.0.0.1:8765/ws/minecraft";
    private static final Logger LOGGER = LogUtils.getLogger();

    private MinecraftServer currentServer;
    private UUID kayaUuid;
    private long lastProactiveMs = 0L;
    private boolean nightAnnounced = false;
    private int tickCounter = 0;
    private int respawnCountdownTicks = -1;

    private final AiWebSocketClient wsClient;

    public McAiFriendMod() {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        ModEntities.register(modBus);
        modBus.addListener(this::onEntityAttributes);

        this.wsClient = new AiWebSocketClient(DEFAULT_WS_URL, this::handleAiReply);
        MinecraftForge.EVENT_BUS.register(this);
        LOGGER.info("[McAiFriend] Mod yuklendi (v0.4 - Atomik Primitifler + Envanter + Craft).");
    }

    private void onEntityAttributes(EntityAttributeCreationEvent event) {
        event.put(ModEntities.KAYA.get(), KayaEntity.createAttributes().build());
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
        this.kayaUuid = null;
        this.respawnCountdownTicks = -1;
    }

    @SubscribeEvent
    public void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            spawnOrTeleportKaya(player, false);
        }
    }

    @SubscribeEvent
    public void onLivingDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof KayaEntity) {
            this.kayaUuid = null;
            this.respawnCountdownTicks = 100;
            ServerPlayer player = getPrimaryPlayer();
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
        // Oyuncu Kaya'ya vurduysa Kaya saldirmaz, sadece sohbetten tepki verir
        if (event.getEntity() instanceof KayaEntity kaya && event.getSource().getEntity() instanceof ServerPlayer player) {
            if ((now - lastProactiveMs) > 15_000L) {
                lastProactiveMs = now;
                JsonObject ctx = WorldStateCollector.collect(player, kaya);
                wsClient.sendGameEvent("kaya_hit_by_player", "Oyuncu sana vurdu! Ona saldirmiyorsun, arkadasca ama dobra tepki ver.", ctx);
            }
            return;
        }
        if (event.getEntity() instanceof ServerPlayer player) {
            float afterHealth = player.getHealth() - event.getAmount();
            if (afterHealth > 0 && afterHealth <= 8.0F && (now - lastProactiveMs) > 45_000L) {
                lastProactiveMs = now;
                KayaEntity kaya = findKaya(player.serverLevel());
                JsonObject ctx = WorldStateCollector.collect(player, kaya);
                wsClient.sendGameEvent("player_low_health", "Oyuncu agir hasar aldi, kalan can: " + Math.round(afterHealth) + "/20", ctx);
            }
        }
    }

    @SubscribeEvent
    public void onServerChat(ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        String sender = player.getGameProfile().getName();
        String message = event.getRawText();
        if (message == null || message.isBlank()) return;
        KayaEntity kaya = findKaya(player.serverLevel());
        JsonObject ctx = WorldStateCollector.collect(player, kaya);
        boolean sent = wsClient.sendPlayerChat(sender, message, ctx);
        if (!sent) {
            player.sendSystemMessage(Component.literal("[AI] Yerel AI sunucusuna bagli degil ('/ai reconnect').").withStyle(ChatFormatting.GRAY));
        }
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || currentServer == null) return;

        if (respawnCountdownTicks > 0) {
            respawnCountdownTicks--;
        } else if (respawnCountdownTicks == 0) {
            respawnCountdownTicks = -1;
            ServerPlayer player = getPrimaryPlayer();
            if (player != null) {
                spawnOrTeleportKaya(player, true);
                player.sendSystemMessage(Component.literal("[AI] Kaya yeniden dogdu!").withStyle(ChatFormatting.GRAY));
            }
        }

        if (++tickCounter < 100) return;
        tickCounter = 0;

        ServerPlayer player = getPrimaryPlayer();
        if (player == null) return;
        long dayTime = player.serverLevel().getDayTime() % 24000L;
        if (dayTime >= 12500L && dayTime <= 13500L && !nightAnnounced) {
            nightAnnounced = true;
            long now = System.currentTimeMillis();
            if ((now - lastProactiveMs) > 60_000L) {
                lastProactiveMs = now;
                KayaEntity kaya = findKaya(player.serverLevel());
                JsonObject ctx = WorldStateCollector.collect(player, kaya);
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
                    spawnOrTeleportKaya(player, true);
                    ctx.getSource().sendSuccess(() -> Component.literal("[AI] Kaya yanina geldi!").withStyle(ChatFormatting.AQUA), false);
                    return 1;
                }))
                .then(Commands.literal("inv").executes(ctx -> {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    KayaEntity kaya = findKaya(player.serverLevel());
                    if (kaya == null) {
                        ctx.getSource().sendFailure(Component.literal("[AI] Kaya dunyada degil."));
                        return 0;
                    }
                    ctx.getSource().sendSuccess(() -> Component.literal("[Kaya Envanter] " + kaya.getInventorySummary()).withStyle(ChatFormatting.AQUA), false);
                    return 1;
                }))
        );
    }

    private ServerPlayer getPrimaryPlayer() {
        if (currentServer == null) return null;
        return currentServer.getPlayerList().getPlayers().stream().findFirst().orElse(null);
    }

    private KayaEntity findKaya(ServerLevel level) {
        if (kayaUuid != null) {
            Entity e = level.getEntity(kayaUuid);
            if (e instanceof KayaEntity k && k.isAlive()) {
                attachCallback(k);
                return k;
            }
        }
        for (Entity e : level.getAllEntities()) {
            if (e instanceof KayaEntity k && k.isAlive()) {
                kayaUuid = k.getUUID();
                attachCallback(k);
                return k;
            }
        }
        return null;
    }

    private void attachCallback(KayaEntity kaya) {
        kaya.setActionResultCallback((ok, detail) -> {
            ServerPlayer player = getPrimaryPlayer();
            if (player != null) {
                JsonObject ctx = WorldStateCollector.collect(player, kaya);
                wsClient.sendActionResult(ok, detail, ctx);
            }
        });
    }

    private void spawnOrTeleportKaya(ServerPlayer player, boolean forceTeleport) {
        ServerLevel level = player.serverLevel();
        KayaEntity existing = findKaya(level);
        if (existing != null) {
            if (forceTeleport) existing.teleportTo(player.getX() + 2.0D, player.getY(), player.getZ() + 2.0D);
            return;
        }
        KayaEntity kaya = ModEntities.KAYA.get().create(level);
        if (kaya != null) {
            kaya.moveTo(player.getX() + 2.0D, player.getY(), player.getZ() + 2.0D, player.getYRot(), 0.0F);
            level.addFreshEntity(kaya);
            this.kayaUuid = kaya.getUUID();
            attachCallback(kaya);
        }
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
        ServerPlayer player = getPrimaryPlayer();
        if (player == null) return;

        // Ilk adim respawn ise hemen dogur
        if (steps.size() == 1 && "respawn".equals(steps.get(0).get("action").getAsString())) {
            respawnCountdownTicks = -1;
            spawnOrTeleportKaya(player, true);
            return;
        }

        KayaEntity kaya = findKaya(player.serverLevel());
        if (kaya == null) {
            spawnOrTeleportKaya(player, true);
            kaya = findKaya(player.serverLevel());
            if (kaya == null) return;
        }
        kaya.enqueueSteps(steps);
    }
}
