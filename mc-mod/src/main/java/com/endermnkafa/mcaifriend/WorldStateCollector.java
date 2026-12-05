package com.endermnkafa.mcaifriend;

import com.endermnkafa.mcaifriend.player.KayaServerPlayer;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class WorldStateCollector {

    public static JsonObject collect(ServerPlayer player, KayaServerPlayer kaya) {
        ServerLevel level = player.serverLevel();
        BlockPos pos = player.blockPosition();

        JsonObject root = new JsonObject();

        JsonObject pObj = new JsonObject();
        pObj.addProperty("name", player.getGameProfile().getName());
        pObj.addProperty("game_mode", player.gameMode.getGameModeForPlayer().getName());
        pObj.addProperty("health", Math.round(player.getHealth() * 10.0) / 10.0);
        pObj.addProperty("max_health", Math.round(player.getMaxHealth() * 10.0) / 10.0);
        pObj.addProperty("food", player.getFoodData().getFoodLevel());
        pObj.addProperty("biome", level.getBiome(pos).unwrapKey().map(k -> k.location().getPath()).orElse("unknown"));
        root.add("player", pObj);

        JsonObject wObj = new JsonObject();
        long dayTime = level.getDayTime() % 24000L;
        String phase = dayTime < 12000L ? "gunduz" : (dayTime < 13500L ? "gun_batimi" : "gece");
        wObj.addProperty("time_phase", phase);
        wObj.addProperty("is_raining", level.isRaining());
        int nearestTree = findNearestTreeDistance(level, pos, 24);
        wObj.addProperty("nearest_tree_dist", nearestTree);
        JsonArray usefulArr = new JsonArray();
        for (String b : findNearbyUsefulBlocks(level, pos, 14)) { usefulArr.add(b); }
        wObj.add("nearby_useful_blocks", usefulArr);
        root.add("world", wObj);

        AABB box = player.getBoundingBox().inflate(22.0D);
        List<Monster> hostiles = level.getEntitiesOfClass(Monster.class, box, m -> m.isAlive());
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

        List<Animal> animals = level.getEntitiesOfClass(Animal.class, box, a -> a.isAlive());
        animals.sort(Comparator.comparingDouble(a -> a.distanceToSqr(player)));
        JsonArray animArr = new JsonArray();
        for (int i = 0; i < Math.min(animals.size(), 5); i++) {
            Animal a = animals.get(i);
            JsonObject aObj = new JsonObject();
            ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(a.getType());
            aObj.addProperty("type", key != null ? key.getPath() : a.getType().getDescription().getString());
            aObj.addProperty("distance", Math.round(a.distanceTo(player)));
            animArr.add(aObj);
        }
        root.add("nearby_animals", animArr);

        JsonObject kObj = new JsonObject();
        if (kaya != null && kaya.isAlive()) {
            kObj.addProperty("present", true);
            kObj.addProperty("health", Math.round(kaya.getHealth() * 10.0) / 10.0);
            kObj.addProperty("food", kaya.getFoodData().getFoodLevel());
            kObj.addProperty("distance_to_player", Math.round(kaya.distanceTo(player)));
            kObj.addProperty("mode", kaya.getModeNameTr());

            ItemStack hand = kaya.getMainHandItem();
            if (hand.isEmpty()) {
                kObj.addProperty("main_hand", "");
            } else {
                ResourceLocation key = ForgeRegistries.ITEMS.getKey(hand.getItem());
                kObj.addProperty("main_hand", key != null ? key.getPath() : hand.getHoverName().getString());
            }

            JsonObject invObj = new JsonObject();
            for (Map.Entry<String, Integer> e : kaya.getInventorySummary().entrySet()) {
                invObj.addProperty(e.getKey(), e.getValue());
            }
            kObj.add("inventory", invObj);
        } else {
            kObj.addProperty("present", false);
        }
        root.add("kaya", kObj);

        return root;
    }

    private static Set<String> findNearbyUsefulBlocks(ServerLevel level, BlockPos origin, int radius) {
        Set<String> found = new LinkedHashSet<>();
        for (int dx = -radius; dx <= radius; dx += 2) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz += 2) {
                    BlockPos p = origin.offset(dx, dy, dz);
                    ResourceLocation key = ForgeRegistries.BLOCKS.getKey(level.getBlockState(p).getBlock());
                    if (key == null) continue;
                    String path = key.getPath();
                    if (path.contains("furnace") || path.equals("crafting_table") || path.contains("chest")
                            || path.endsWith("_ore")) {
                        found.add(path);
                        if (found.size() >= 6) return found;
                    }
                }
            }
        }
        return found;
    }

    private static int findNearestTreeDistance(ServerLevel level, BlockPos origin, int radius) {
        int bestSq = Integer.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx += 2) {
            for (int dy = -2; dy <= 3; dy += 2) {
                for (int dz = -radius; dz <= radius; dz += 2) {
                    BlockPos p = origin.offset(dx, dy, dz);
                    if (level.getBlockState(p).is(BlockTags.LOGS)) {
                        int dSq = dx * dx + dz * dz;
                        if (dSq < bestSq) bestSq = dSq;
                    }
                }
            }
        }
        return bestSq == Integer.MAX_VALUE ? -1 : (int) Math.round(Math.sqrt(bestSq));
    }
}
