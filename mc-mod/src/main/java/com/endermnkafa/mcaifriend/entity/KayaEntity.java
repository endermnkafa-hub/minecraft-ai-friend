package com.endermnkafa.mcaifriend.entity;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

public class KayaEntity extends PathfinderMob {
    public enum Mode {
        FOLLOW, STAY, ROAM, ATTACK_HOSTILES, EXECUTING_PLAN
    }

    private final SimpleContainer inventory = new SimpleContainer(27);
    private final Deque<JsonObject> stepQueue = new ArrayDeque<>();
    private Mode mode = Mode.FOLLOW;
    private BiConsumer<Boolean, String> actionResultCallback;

    // Active step state
    private JsonObject activeStep;
    private BlockPos targetBlockPos;
    private int stepCountLeft = 0;
    private int stepTicks = 0;
    private int breakTicks = 0;

    public KayaEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setCustomName(Component.literal("Kaya"));
        this.setCustomNameVisible(true);
        this.setPersistenceRequired();
        this.setCanPickUpLoot(false); // Kendi envanterimize manuel topluyoruz
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.31D)
                .add(Attributes.ATTACK_DAMAGE, 5.0D)
                .add(Attributes.FOLLOW_RANGE, 48.0D);
    }

    public void setActionResultCallback(BiConsumer<Boolean, String> cb) {
        this.actionResultCallback = cb;
    }

    public SimpleContainer getKayaInventory() {
        return this.inventory;
    }

    public Mode getMode() {
        return this.mode;
    }

    public boolean isFollowingPlayer() {
        return this.mode == Mode.FOLLOW;
    }

    public void setFollowPlayer(boolean follow) {
        clearPlan();
        this.mode = follow ? Mode.FOLLOW : Mode.ROAM;
    }

    public void setSimpleMode(Mode newMode) {
        clearPlan();
        this.mode = newMode;
        if (newMode == Mode.STAY) {
            this.getNavigation().stop();
        }
        if (newMode != Mode.ATTACK_HOSTILES) {
            this.setTarget(null);
        }
    }

    public void enqueueSteps(List<JsonObject> steps) {
        clearPlan();
        this.stepQueue.addAll(steps);
        if (!this.stepQueue.isEmpty()) {
            this.mode = Mode.EXECUTING_PLAN;
        }
    }

    private void clearPlan() {
        this.stepQueue.clear();
        this.activeStep = null;
        this.targetBlockPos = null;
        this.stepCountLeft = 0;
        this.stepTicks = 0;
        this.breakTicks = 0;
    }

    public String getModeNameTr() {
        return switch (this.mode) {
            case FOLLOW -> "takip";
            case STAY -> "bekleme";
            case ROAM -> "serbest";
            case ATTACK_HOSTILES -> "savas";
            case EXECUTING_PLAN -> "gorev_yapiyor";
        };
    }

    public Map<String, Integer> getInventorySummary() {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack st = inventory.getItem(i);
            if (!st.isEmpty()) {
                ResourceLocation key = ForgeRegistries.ITEMS.getKey(st.getItem());
                String name = key != null ? key.getPath() : st.getHoverName().getString();
                map.merge(name, st.getCount(), Integer::sum);
            }
        }
        return map;
    }

    @Override
    public void tick() {
        super.tick();
        if (!this.level().isClientSide) {
            // Oyuncuya asla hedef kilitlenme
            if (this.getTarget() instanceof Player) {
                this.setTarget(null);
            }
            if (this.tickCount % 5 == 0) {
                pickUpNearbyItems();
            }
            if (this.mode == Mode.EXECUTING_PLAN) {
                tickPlanExecution();
            }
        }
    }

    private void pickUpNearbyItems() {
        AABB box = this.getBoundingBox().inflate(2.5D, 1.5D, 2.5D);
        List<ItemEntity> items = this.level().getEntitiesOfClass(ItemEntity.class, box);
        for (ItemEntity ie : items) {
            if (!ie.isAlive() || ie.hasPickUpDelay()) continue;
            ItemStack stack = ie.getItem().copy();
            ItemStack leftover = this.inventory.addItem(stack);
            if (leftover.isEmpty()) {
                ie.discard();
            } else if (leftover.getCount() != stack.getCount()) {
                ie.setItem(leftover);
            }
        }
    }

    private void reportResult(boolean ok, String detail) {
        if (actionResultCallback != null) {
            actionResultCallback.accept(ok, detail);
        }
    }

    private void tickPlanExecution() {
        if (!(this.level() instanceof ServerLevel serverLevel)) return;

        if (activeStep == null) {
            activeStep = stepQueue.poll();
            targetBlockPos = null;
            stepTicks = 0;
            breakTicks = 0;
            if (activeStep == null) {
                this.mode = Mode.FOLLOW;
                return;
            }
            stepCountLeft = activeStep.has("count") ? Math.max(1, activeStep.get("count").getAsInt()) : 1;
        }

        stepTicks++;
        String action = activeStep.has("action") ? activeStep.get("action").getAsString() : "";

        switch (action) {
            case "follow" -> { setSimpleMode(Mode.FOLLOW); return; }
            case "stay" -> { setSimpleMode(Mode.STAY); return; }
            case "roam" -> { setSimpleMode(Mode.ROAM); return; }
            case "attack_hostiles" -> { setSimpleMode(Mode.ATTACK_HOSTILES); return; }
            case "come_here" -> {
                Player p = serverLevel.getNearestPlayer(this, 64.0D);
                if (p != null && this.distanceTo(p) > 16.0F) {
                    this.teleportTo(p.getX() + 2.0D, p.getY(), p.getZ() + 2.0D);
                }
                activeStep = null;
            }
            case "equip" -> {
                String itemQuery = getStr(activeStep, "item");
                if (!equipItemByName(itemQuery)) {
                    reportResult(false, "Envanterde '" + itemQuery + "' yok.");
                }
                activeStep = null;
            }
            case "give_player" -> {
                String itemQuery = getStr(activeStep, "item");
                ServerPlayer player = serverLevel.getPlayers(p -> true).stream().findFirst().orElse(null);
                if (player == null || !giveItemToPlayer(player, itemQuery, stepCountLeft)) {
                    reportResult(false, "Envanterde oyuncuya verilecek '" + itemQuery + "' bulunamadi.");
                }
                activeStep = null;
            }
            case "craft" -> {
                String itemQuery = getStr(activeStep, "item");
                String err = tryCraft(serverLevel, itemQuery, stepCountLeft);
                if (err != null) {
                    reportResult(false, err);
                    clearPlan();
                    this.mode = Mode.FOLLOW;
                    return;
                }
                activeStep = null;
            }
            case "use_item" -> {
                String itemQuery = getStr(activeStep, "item");
                String err = tryUseItem(serverLevel, itemQuery);
                if (err != null) {
                    reportResult(false, err);
                }
                activeStep = null;
            }
            case "place_block" -> {
                String itemQuery = getStr(activeStep, "item");
                int dx = activeStep.has("dx") ? activeStep.get("dx").getAsInt() : 1;
                int dy = activeStep.has("dy") ? activeStep.get("dy").getAsInt() : 0;
                int dz = activeStep.has("dz") ? activeStep.get("dz").getAsInt() : 0;
                String err = tryPlaceBlock(serverLevel, itemQuery, this.blockPosition().offset(dx, dy, dz));
                if (err != null) {
                    reportResult(false, err);
                }
                activeStep = null;
            }
            case "interact_block" -> {
                String target = getStr(activeStep, "target");
                tickInteractBlock(serverLevel, target);
            }
            case "smelt" -> {
                String inputItem = getStr(activeStep, "item");
                String fuelItem = getStr(activeStep, "fuel");
                tickSmeltInFurnace(serverLevel, inputItem, fuelItem);
            }
            case "gather" -> {
                String target = getStr(activeStep, "target");
                tickGatherBlock(serverLevel, target);
            }
            default -> activeStep = null;
        }
    }

    private void tickGatherBlock(ServerLevel level, String target) {
        if (stepTicks > 400) {
            reportResult(false, "'" + target + "' toplarken zaman asimi oldu.");
            activeStep = null;
            return;
        }
        if (targetBlockPos == null || !matchesBlockQuery(level.getBlockState(targetBlockPos), target)) {
            targetBlockPos = findNearestMatchingBlock(level, target, 18);
            if (targetBlockPos == null) {
                reportResult(false, "Yakinda '" + target + "' blogu bulunamadi.");
                clearPlan();
                this.mode = Mode.FOLLOW;
                return;
            }
            breakTicks = 0;
        }

        double distSq = this.distanceToSqr(targetBlockPos.getX() + 0.5D, targetBlockPos.getY() + 0.5D, targetBlockPos.getZ() + 0.5D);
        this.getLookControl().setLookAt(targetBlockPos.getX() + 0.5D, targetBlockPos.getY() + 0.5D, targetBlockPos.getZ() + 0.5D);

        if (distSq > 9.0D) {
            this.getNavigation().moveTo(targetBlockPos.getX() + 0.5D, targetBlockPos.getY(), targetBlockPos.getZ() + 0.5D, 1.05D);
        } else {
            this.getNavigation().stop();
            equipBestToolFor(level.getBlockState(targetBlockPos));
            breakTicks++;
            if (breakTicks % 6 == 0) this.swing(InteractionHand.MAIN_HAND);
            if (breakTicks >= 20) {
                level.destroyBlock(targetBlockPos, true, this);
                pickUpNearbyItems();
                stepCountLeft--;
                targetBlockPos = null;
                breakTicks = 0;
                if (stepCountLeft <= 0) {
                    activeStep = null;
                }
            }
        }
    }

    private void tickInteractBlock(ServerLevel level, String target) {
        if (stepTicks > 200) {
            reportResult(false, "'" + target + "' ile etkilesime gecilemedi.");
            activeStep = null;
            return;
        }
        if (targetBlockPos == null) {
            targetBlockPos = findNearestMatchingBlock(level, target, 16);
            if (targetBlockPos == null) {
                reportResult(false, "Yakinda '" + target + "' bulunamadi.");
                activeStep = null;
                return;
            }
        }
        double distSq = this.distanceToSqr(targetBlockPos.getX() + 0.5D, targetBlockPos.getY() + 0.5D, targetBlockPos.getZ() + 0.5D);
        if (distSq > 9.0D) {
            this.getNavigation().moveTo(targetBlockPos.getX() + 0.5D, targetBlockPos.getY(), targetBlockPos.getZ() + 0.5D, 1.05D);
        } else {
            this.getNavigation().stop();
            this.swing(InteractionHand.MAIN_HAND);
            FakePlayer fp = FakePlayerFactory.getMinecraft(level);
            fp.setPos(this.getX(), this.getY(), this.getZ());
            fp.setItemInHand(InteractionHand.MAIN_HAND, this.getMainHandItem().copy());
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(targetBlockPos), Direction.UP, targetBlockPos, false);
            level.getBlockState(targetBlockPos).use(level, fp, InteractionHand.MAIN_HAND, hit);
            activeStep = null;
        }
    }

    private void tickSmeltInFurnace(ServerLevel level, String inputItem, String fuelItem) {
        if (stepTicks > 200) {
            reportResult(false, "Firina ulasilamadi.");
            activeStep = null;
            return;
        }
        if (targetBlockPos == null) {
            targetBlockPos = findNearestMatchingBlock(level, "furnace", 16);
            if (targetBlockPos == null) {
                reportResult(false, "Yakinda firin yok.");
                activeStep = null;
                return;
            }
        }
        double distSq = this.distanceToSqr(targetBlockPos.getX() + 0.5D, targetBlockPos.getY() + 0.5D, targetBlockPos.getZ() + 0.5D);
        if (distSq > 9.0D) {
            this.getNavigation().moveTo(targetBlockPos.getX() + 0.5D, targetBlockPos.getY(), targetBlockPos.getZ() + 0.5D, 1.05D);
            return;
        }
        this.getNavigation().stop();
        BlockEntity be = level.getBlockEntity(targetBlockPos);
        if (be instanceof AbstractFurnaceBlockEntity furnace) {
            this.swing(InteractionHand.MAIN_HAND);
            // Pismis urun varsa al
            ItemStack out = furnace.getItem(2);
            if (!out.isEmpty()) {
                ItemStack rem = this.inventory.addItem(out.copy());
                furnace.setItem(2, rem);
            }
            // Girdi esyasini koy
            if (!inputItem.isEmpty()) {
                ItemStack inStack = takeFromInventory(inputItem, 8);
                if (!inStack.isEmpty() && furnace.getItem(0).isEmpty()) {
                    furnace.setItem(0, inStack);
                } else if (!inStack.isEmpty()) {
                    this.inventory.addItem(inStack);
                }
            }
            // Yakit koy
            if (!fuelItem.isEmpty()) {
                ItemStack fuelStack = takeFromInventory(fuelItem, 4);
                if (!fuelStack.isEmpty() && furnace.getItem(1).isEmpty()) {
                    furnace.setItem(1, fuelStack);
                } else if (!fuelStack.isEmpty()) {
                    this.inventory.addItem(fuelStack);
                }
            }
            furnace.setChanged();
        }
        activeStep = null;
    }

    private String tryPlaceBlock(ServerLevel level, String itemQuery, BlockPos pos) {
        if (!level.getBlockState(pos).canBeReplaced()) {
            pos = pos.above();
            if (!level.getBlockState(pos).canBeReplaced()) {
                return "Blok koyulacak yer dolu.";
            }
        }
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack st = inventory.getItem(i);
            if (!st.isEmpty() && st.getItem() instanceof BlockItem bi && matchesItemQuery(st, itemQuery)) {
                Block block = bi.getBlock();
                level.setBlockAndUpdate(pos, block.defaultBlockState());
                this.swing(InteractionHand.MAIN_HAND);
                st.shrink(1);
                if (st.isEmpty()) inventory.setItem(i, ItemStack.EMPTY);
                return null;
            }
        }
        return "Envanterde koyulacak '" + itemQuery + "' blogu yok.";
    }

    private String tryUseItem(ServerLevel level, String itemQuery) {
        if (!itemQuery.isEmpty()) {
            equipItemByName(itemQuery);
        }
        ItemStack hand = this.getMainHandItem();
        if (hand.isEmpty()) {
            return "Elinde kullanilacak esya yok.";
        }
        if (hand.isEdible() && hand.getFoodProperties(this) != null) {
            int nutrition = hand.getFoodProperties(this).getNutrition();
            this.heal(Math.max(2.0F, nutrition));
            hand.shrink(1);
            this.swing(InteractionHand.MAIN_HAND);
            return null;
        }
        FakePlayer fp = FakePlayerFactory.getMinecraft(level);
        fp.setPos(this.getX(), this.getY(), this.getZ());
        fp.setYRot(this.getYRot());
        fp.setXRot(this.getXRot());
        fp.setItemInHand(InteractionHand.MAIN_HAND, hand.copy());
        hand.use(level, fp, InteractionHand.MAIN_HAND);
        this.swing(InteractionHand.MAIN_HAND);
        return null;
    }

    private String tryCraft(ServerLevel level, String itemQuery, int times) {
        var recipes = level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING);
        for (Recipe<?> recipe : recipes) {
            ItemStack result = recipe.getResultItem(level.registryAccess());
            if (result.isEmpty() || !matchesItemQuery(result, itemQuery)) {
                continue;
            }
            int crafted = 0;
            for (int t = 0; t < times; t++) {
                if (!consumeIngredients(recipe.getIngredients())) {
                    break;
                }
                this.inventory.addItem(result.copy());
                crafted++;
            }
            if (crafted > 0) {
                this.swing(InteractionHand.MAIN_HAND);
                return null;
            }
            return "'" + itemQuery + "' craft etmek icin envanterde yeterli malzeme yok.";
        }
        return "'" + itemQuery + "' icin tarif bulunamadi.";
    }

    private boolean consumeIngredients(List<Ingredient> ingredients) {
        // Once tum malzemeler var mi kontrol et
        int[] usedPerSlot = new int[inventory.getContainerSize()];
        for (Ingredient ing : ingredients) {
            if (ing.isEmpty()) continue;
            boolean found = false;
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack st = inventory.getItem(i);
                if (!st.isEmpty() && (st.getCount() - usedPerSlot[i]) > 0 && ing.test(st)) {
                    usedPerSlot[i]++;
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        // Hepsi varsa dus
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            if (usedPerSlot[i] > 0) {
                ItemStack st = inventory.getItem(i);
                st.shrink(usedPerSlot[i]);
                if (st.isEmpty()) inventory.setItem(i, ItemStack.EMPTY);
            }
        }
        return true;
    }

    private boolean equipItemByName(String itemQuery) {
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack st = inventory.getItem(i);
            if (!st.isEmpty() && matchesItemQuery(st, itemQuery)) {
                this.setItemInHand(InteractionHand.MAIN_HAND, st);
                return true;
            }
        }
        return false;
    }

    private void equipBestToolFor(BlockState state) {
        ItemStack best = ItemStack.EMPTY;
        float bestSpeed = 1.0F;
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack st = inventory.getItem(i);
            if (!st.isEmpty()) {
                float sp = st.getDestroySpeed(state);
                if (sp > bestSpeed) {
                    bestSpeed = sp;
                    best = st;
                }
            }
        }
        if (!best.isEmpty()) {
            this.setItemInHand(InteractionHand.MAIN_HAND, best);
        }
    }

    private ItemStack takeFromInventory(String itemQuery, int maxCount) {
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack st = inventory.getItem(i);
            if (!st.isEmpty() && matchesItemQuery(st, itemQuery)) {
                int take = Math.min(maxCount, st.getCount());
                ItemStack res = st.split(take);
                if (st.isEmpty()) inventory.setItem(i, ItemStack.EMPTY);
                return res;
            }
        }
        return ItemStack.EMPTY;
    }

    private boolean giveItemToPlayer(ServerPlayer player, String itemQuery, int count) {
        ItemStack taken = takeFromInventory(itemQuery, count);
        if (taken.isEmpty()) return false;
        if (!player.getInventory().add(taken)) {
            player.drop(taken, false);
        }
        return true;
    }

    private boolean matchesItemQuery(ItemStack stack, String query) {
        if (query == null || query.isBlank()) return false;
        String q = query.toLowerCase().replace(" ", "_");
        ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
        String id = key != null ? key.toString().toLowerCase() : "";
        String path = key != null ? key.getPath().toLowerCase() : "";
        return path.equals(q) || id.equals(q) || path.contains(q);
    }

    private boolean matchesBlockQuery(BlockState state, String query) {
        if (state.isAir() || query == null || query.isBlank()) return false;
        String q = query.toLowerCase().replace(" ", "_");
        if (q.equals("logs") || q.equals("log") || q.equals("wood") || q.equals("tree") || q.equals("odun")) {
            return state.is(BlockTags.LOGS);
        }
        ResourceLocation key = ForgeRegistries.BLOCKS.getKey(state.getBlock());
        String id = key != null ? key.toString().toLowerCase() : "";
        String path = key != null ? key.getPath().toLowerCase() : "";
        return path.equals(q) || id.equals(q) || path.contains(q);
    }

    private BlockPos findNearestMatchingBlock(ServerLevel level, String query, int radius) {
        BlockPos origin = this.blockPosition();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -3; dy <= 5; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = origin.offset(dx, dy, dz);
                    if (matchesBlockQuery(level.getBlockState(p), query)) {
                        double d = p.distSqr(origin);
                        if (d < bestDist) {
                            bestDist = d;
                            best = p.immutable();
                        }
                    }
                }
            }
        }
        return best;
    }

    private static String getStr(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : "";
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new MeleeAttackGoal(this, 1.15D, false));
        this.goalSelector.addGoal(2, new HuntHostilesGoal(this));
        this.goalSelector.addGoal(3, new FollowNearestPlayerGoal(this, 1.05D, 3.5F, 40.0F));
        this.goalSelector.addGoal(4, new RoamGoal(this, 0.85D));
        this.goalSelector.addGoal(5, new LookAtPlayerGoal(this, Player.class, 12.0F));
        this.goalSelector.addGoal(6, new RandomLookAroundGoal(this));

        // Oyuncuya ASLA saldirmayan kendini savunma hedefi
        this.targetSelector.addGoal(1, new NonPlayerHurtByTargetGoal(this));
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    private static class NonPlayerHurtByTargetGoal extends HurtByTargetGoal {
        NonPlayerHurtByTargetGoal(PathfinderMob mob) {
            super(mob);
        }

        @Override
        public boolean canUse() {
            LivingEntity attacker = this.mob.getLastHurtByMob();
            if (attacker instanceof Player) {
                return false;
            }
            return super.canUse();
        }
    }

    private static class RoamGoal extends WaterAvoidingRandomStrollGoal {
        private final KayaEntity kaya;
        RoamGoal(KayaEntity kaya, double speed) { super(kaya, speed); this.kaya = kaya; }
        @Override public boolean canUse() { return kaya.getMode() == Mode.ROAM && super.canUse(); }
        @Override public boolean canContinueToUse() { return kaya.getMode() == Mode.ROAM && super.canContinueToUse(); }
    }

    private static class HuntHostilesGoal extends Goal {
        private final KayaEntity kaya;
        private int scanCooldown = 0;
        HuntHostilesGoal(KayaEntity kaya) { this.kaya = kaya; }
        @Override public boolean canUse() { return kaya.getMode() == Mode.ATTACK_HOSTILES; }
        @Override public boolean canContinueToUse() { return kaya.getMode() == Mode.ATTACK_HOSTILES; }
        @Override
        public void tick() {
            if (--scanCooldown > 0) return;
            scanCooldown = 15;
            if (kaya.getTarget() != null && kaya.getTarget().isAlive() && !(kaya.getTarget() instanceof Player)) return;
            AABB box = kaya.getBoundingBox().inflate(24.0D);
            List<Monster> monsters = kaya.level().getEntitiesOfClass(Monster.class, box);
            monsters.sort(Comparator.comparingDouble(m -> m.distanceToSqr(kaya)));
            if (!monsters.isEmpty()) {
                kaya.setTarget(monsters.get(0));
            }
        }
    }

    private static class FollowNearestPlayerGoal extends Goal {
        private final KayaEntity kaya;
        private final double speed;
        private final float stopDist;
        private final float maxDist;
        private Player targetPlayer;
        private int recalcTicks;
        FollowNearestPlayerGoal(KayaEntity kaya, double speed, float stopDist, float maxDist) {
            this.kaya = kaya; this.speed = speed; this.stopDist = stopDist; this.maxDist = maxDist;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }
        @Override
        public boolean canUse() {
            if (kaya.getMode() != Mode.FOLLOW) return false;
            Player nearest = kaya.level().getNearestPlayer(kaya, maxDist);
            if (nearest == null || nearest.isSpectator() || kaya.distanceTo(nearest) <= stopDist) return false;
            this.targetPlayer = nearest;
            return true;
        }
        @Override
        public boolean canContinueToUse() {
            return kaya.getMode() == Mode.FOLLOW && targetPlayer != null && targetPlayer.isAlive()
                    && !targetPlayer.isSpectator() && kaya.distanceTo(targetPlayer) > stopDist && kaya.distanceTo(targetPlayer) < maxDist;
        }
        @Override public void start() { this.recalcTicks = 0; }
        @Override public void stop() { this.targetPlayer = null; kaya.getNavigation().stop(); }
        @Override
        public void tick() {
            if (targetPlayer == null) return;
            kaya.getLookControl().setLookAt(targetPlayer, 10.0F, (float) kaya.getMaxHeadXRot());
            if (--recalcTicks <= 0) {
                recalcTicks = 10;
                kaya.getNavigation().moveTo(targetPlayer, speed);
            }
        }
    }
}
