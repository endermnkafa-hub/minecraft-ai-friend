package com.endermnkafa.mcaifriend;

import com.endermnkafa.mcaifriend.entity.KayaEntity;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Oyuncunun, dunyanin ve Kaya'nin anlik durumunu hafif JSON olarak toplar.
 */
public class WorldStateCollector {

    public static JsonObject collect(ServerPlayer player, KayaEntity kaya) {
        ServerLevel level = player.serverLevel();
        BlockPos pos = player.blockPosition();

        JsonObject root = new JsonObject();

        // Oyuncu durumu
        JsonObject pObj = new JsonObject();
        pObj.addProperty("name", player.getGameProfile().getName());
        pObj.addProperty("game_mode", player.gameMode.getGameModeForPlayer().getName());
        pObj.addProperty("health", Math.round(player.getHealth() * 10.0) / 10.0);
        pObj.addProperty("max_health", Math.round(player.getMaxHealth() * 10.0) / 10.0);
        pObj.addProperty("food", player.getFoodData().getFoodLevel());
        pObj.addProperty("x", pos.getX());
        pObj.addProperty("y", pos.getY());
        pObj.addProperty("z", pos.getZ());

        String biomeKey = level.getBiome(pos).unwrapKey()
                .map(k -> k.location().getPath())
                .orElse("unknown");
        pObj.addProperty("biome", biomeKey);

        ItemStack mainHand = player.getMainHandItem();
        pObj.addProperty("main_hand", mainHand.isEmpty() ? "bos" : mainHand.getHoverName().getString());

        // Envanter ozeti (en fazla 10 farkli esya)
        Map<String, Integer> invCounts = new LinkedHashMap<>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack st = player.getInventory().getItem(i);
            if (!st.isEmpty()) {
                String itemName = st.getHoverName().getString();
                invCounts.merge(itemName, st.getCount(), Integer::sum);
            }
        }
        JsonObject invObj = new JsonObject();
        int added = 0;
        for (Map.Entry<String, Integer> e : invCounts.entrySet()) {
            if (added++ >= 10) break;
            invObj.addProperty(e.getKey(), e.getValue());
        }
        pObj.add("inventory_top", invObj);
        root.add("player", pObj);

        // Dunya durumu
        JsonObject wObj = new JsonObject();
        long dayTime = level.getDayTime() % 24000L;
        String phase = dayTime < 12000L ? "gunduz" : (dayTime < 13500L ? "gun_batimi" : "gece");
        wObj.addProperty("time_phase", phase);
        wObj.addProperty("is_raining", level.isRaining());
        wObj.addProperty("dimension", level.dimension().location().getPath());
        root.add("world", wObj);

        // Yakindaki dusman moblar (20 blok)
        AABB box = player.getBoundingBox().inflate(20.0D);
        List<Monster> hostiles = level.getEntitiesOfClass(Monster.class, box);
        hostiles.sort(Comparator.comparingDouble(m -> m.distanceToSqr(player)));
        JsonArray mobsArr = new JsonArray();
        for (int i = 0; i < Math.min(hostiles.size(), 5); i++) {
            Monster m = hostiles.get(i);
            JsonObject mObj = new JsonObject();
            mObj.addProperty("type", m.getType().getDescription().getString());
            mObj.addProperty("distance", Math.round(m.distanceTo(player)));
            mobsArr.add(mObj);
        }
        root.add("nearby_hostiles", mobsArr);

        // Kaya'nin kendi durumu
        JsonObject kObj = new JsonObject();
        if (kaya != null && kaya.isAlive()) {
            kObj.addProperty("present", true);
            kObj.addProperty("health", Math.round(kaya.getHealth() * 10.0) / 10.0);
            kObj.addProperty("distance_to_player", Math.round(kaya.distanceTo(player)));
            kObj.addProperty("mode", kaya.isFollowingPlayer() ? "takip" : "serbest");
        } else {
            kObj.addProperty("present", false);
        }
        root.add("kaya", kObj);

        return root;
    }
}
