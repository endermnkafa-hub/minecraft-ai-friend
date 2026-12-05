package com.endermnkafa.mcaifriend.player;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

public class KayaServerPlayer extends ServerPlayer {
    public enum Mode {
        FOLLOW, STAY, ROAM, ATTACK_HOSTILES, EXECUTING_PLAN
    }

    public static final String PLAYER_NAME = "Kaya";
    public static final UUID PLAYER_UUID = UUID.nameUUIDFromBytes(("OfflinePlayer:" + PLAYER_NAME).getBytes(StandardCharsets.UTF_8));

    private final Deque<JsonObject> stepQueue = new ArrayDeque<>();
    private Mode mode = Mode.FOLLOW;
    private BiConsumer<Boolean, String> actionResultCallback;

    private JsonObject activeStep;
    private BlockPos targetBlockPos;
    private LivingEntity huntTarget;
    private Vec3 roamTarget;
    private int stepCountLeft = 0;
    private int stepTicks = 0;
    private int breakTicks = 0;
    private int roamCooldown = 0;
    private int attackCooldownTicks = 0;
    private int strafeTicks = 0;
    private float strafeDir = 1.0F;
    private Vec3 lastStuckCheckPos = Vec3.ZERO;
    private int stuckCheckTicks = 0;

    public KayaServerPlayer(MinecraftServer server, ServerLevel level) {
        super(server, level, new GameProfile(PLAYER_UUID, PLAYER_NAME));
        this.setGameMode(GameType.SURVIVAL);
    }

    @Override
    public boolean isEffectiveAi() {
        return true;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (this.isDeadOrDying() || this.isRemoved()) {
            return false;
        }
        return super.hurt(source, amount);
    }

    public void reviveAt(ServerLevel targetLevel, double x, double y, double z, float yRot) {
        this.dead = false;
        this.deathTime = 0;
        this.fallDistance = 0.0F;
        this.revive();
        if (this.level() != targetLevel) {
            this.setServerLevel(targetLevel);
        }
        this.setHealth(this.getMaxHealth());
        this.getFoodData().setFoodLevel(20);
        this.setAirSupply(this.getMaxAirSupply());
        this.clearFire();
        this.removeAllEffects();
        this.setDeltaMovement(Vec3.ZERO);
        this.setPos(x, y, z);
        this.setYRot(yRot);
        this.setYHeadRot(yRot);
        this.yBodyRot = yRot;
        this.setSimpleMode(Mode.FOLLOW);
        if (targetLevel.getEntity(this.getUUID()) == null) {
            targetLevel.addRespawnedPlayer(this);
        }
    }

    public void setActionResultCallback(BiConsumer<Boolean, String> cb) {
        this.actionResultCallback = cb;
    }

    public Mode getMode() {
        return this.mode;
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

    public void setSimpleMode(Mode newMode) {
        clearPlan();
        this.mode = newMode;
    }

    public void enqueueSteps(List<JsonObject> steps) {
        clearPlan();
        this.stepQueue.addAll(steps);
        if (!this.stepQueue.isEmpty()) {
            this.mode = Mode.EXECUTING_PLAN;
        }
    }

    public void clearPlan() {
        this.stepQueue.clear();
        this.activeStep = null;
        this.targetBlockPos = null;
        this.huntTarget = null;
        this.stepCountLeft = 0;
        this.stepTicks = 0;
        this.breakTicks = 0;
    }

    public Map<String, Integer> getInventorySummary() {
        Map<String, Integer> map = new LinkedHashMap<>();
        Inventory inv = this.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()) {
                ResourceLocation key = ForgeRegistries.ITEMS.getKey(st.getItem());
                String name = key != null ? key.getPath() : st.getHoverName().getString();
                map.merge(name, st.getCount(), Integer::sum);
            }
        }
        return map;
    }

    public void tickAiAndPhysics() {
        if (this.isRemoved()) return;

        if (!this.isAlive()) {
            this.xxa = 0.0F;
            this.zza = 0.0F;
            this.setJumping(false);
            this.doTick();
            return;
        }

        if (attackCooldownTicks > 0) attackCooldownTicks--;
        if (this.getHealth() <= 8.0F && this.tickCount % 20 == 0) {
            tryEatAnyFood();
        }
        // BUG 6 FIX: Yakina atilan esyalari (kilic, zirh, yemek) 2.8 bloktan topla + zirhsa otomatik giy
        if (this.tickCount % 8 == 0) {
            collectNearbyDrops(2.8D, false);
        }

        this.xxa = 0.0F;
        this.zza = 0.0F;
        this.setJumping(false);

        // BUG 8 FIX: Kendini savunma icgudusu - bir canavar vurduysa bos durma, karsilik ver!
        LivingEntity attacker = this.getLastHurtByMob();
        if (attacker instanceof Monster m && m.isAlive() && !m.isRemoved()
                && this.distanceTo(m) <= 8.0F && this.mode != Mode.ATTACK_HOSTILES) {
            equipBestWeapon();
            lookAndWalkToward(m.getX(), m.getY(), m.getZ(), 2.2F);
            if (this.distanceTo(m) <= 3.5F && attackCooldownTicks <= 0 && m.invulnerableTime <= 2) {
                this.swing(InteractionHand.MAIN_HAND);
                this.attack(m);
                attackCooldownTicks = 12;
            }
            this.doTick();
            return;
        }

        switch (this.mode) {
            case FOLLOW -> tickFollowOwner();
            case ROAM -> tickRoam();
            case ATTACK_HOSTILES -> tickAttackHostiles();
            case EXECUTING_PLAN -> tickPlanExecution();
            case STAY -> { /* yerinde bekle */ }
        }

        this.doTick();
    }

    /**
     * BUG 1 & 6 FIX: Kirilan blok veya avlanan hayvandan dusen esyalari aninda envantere alir.
     */
    private void collectNearbyDrops(double radius, boolean ignorePickupDelay) {
        AABB box = this.getBoundingBox().inflate(radius, 2.0D, radius);
        List<ItemEntity> items = this.level().getEntitiesOfClass(ItemEntity.class, box);
        for (ItemEntity ie : items) {
            if (!ie.isAlive() || ie.isRemoved()) continue;
            if (!ignorePickupDelay && ie.hasPickUpDelay()) continue;
            ItemStack st = ie.getItem().copy();
            if (st.getItem() instanceof ArmorItem armor) {
                EquipmentSlot slot = armor.getEquipmentSlot();
                if (this.getItemBySlot(slot).isEmpty()) {
                    this.setItemSlot(slot, st.split(1));
                }
            }
            if (st.isEmpty() || this.getInventory().add(st)) {
                ie.discard();
            } else {
                ie.setItem(st);
            }
        }
    }

    private ServerPlayer findRealPlayer() {
        for (ServerPlayer p : this.server.getPlayerList().getPlayers()) {
            if (!(p instanceof KayaServerPlayer) && p.isAlive() && p.level() == this.level()) {
                return p;
            }
        }
        return null;
    }

    private void lookAndWalkToward(double tx, double ty, double tz, float stopDist) {
        double dx = tx - this.getX();
        double dy = ty - this.getY();
        double dz = tz - this.getZ();
        double horizDistSq = dx * dx + dz * dz;

        float yaw = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        float pitch = (float) (-(Mth.atan2(dy, Math.sqrt(horizDistSq)) * (180.0D / Math.PI)));
        this.setYRot(yaw);
        this.setYHeadRot(yaw);
        this.yBodyRot = yaw;
        this.setXRot(Mth.clamp(pitch, -60.0F, 60.0F));

        if (horizDistSq > (double) (stopDist * stopDist)) {
            this.zza = 0.98F;
            if (strafeTicks > 0) {
                strafeTicks--;
                this.xxa = 0.75F * strafeDir;
            }
            if (++stuckCheckTicks >= 20) {
                stuckCheckTicks = 0;
                if (this.position().distanceToSqr(lastStuckCheckPos) < 0.12D) {
                    strafeTicks = 18;
                    strafeDir = -strafeDir;
                    if (this.onGround()) this.jumpFromGround();
                }
                lastStuckCheckPos = this.position();
            }
            if (this.isInWater()) {
                this.setJumping(true);
            } else if (this.onGround() && shouldJumpAhead(dx, dz)) {
                this.jumpFromGround();
            }
        }
    }

    private boolean shouldJumpAhead(double dx, double dz) {
        if (this.horizontalCollision) return true;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.01D) return false;
        BlockPos front = BlockPos.containing(this.getX() + (dx / len) * 0.85D, this.getY(), this.getZ() + (dz / len) * 0.85D);
        BlockState frontState = this.level().getBlockState(front);
        BlockState aboveState = this.level().getBlockState(front.above());
        return !frontState.isAir() && frontState.blocksMotion() && (!aboveState.blocksMotion());
    }

    private void tickFollowOwner() {
        ServerPlayer owner = findRealPlayer();
        if (owner == null) return;
        double dist = this.distanceTo(owner);
        if (dist > 32.0D) {
            this.fallDistance = 0.0F;
            this.teleportTo(owner.serverLevel(), owner.getX() + 2.0D, owner.getY(), owner.getZ() + 2.0D, owner.getYRot(), 0.0F);
            return;
        }
        lookAndWalkToward(owner.getX(), owner.getY(), owner.getZ(), 3.2F);
    }

    private void tickRoam() {
        if (roamTarget == null || this.distanceToSqr(roamTarget) < 4.0D || --roamCooldown <= 0) {
            roamCooldown = 100;
            double ox = (this.random.nextDouble() - 0.5D) * 16.0D;
            double oz = (this.random.nextDouble() - 0.5D) * 16.0D;
            roamTarget = new Vec3(this.getX() + ox, this.getY(), this.getZ() + oz);
        }
        lookAndWalkToward(roamTarget.x, roamTarget.y, roamTarget.z, 1.5F);
    }

    private void tickAttackHostiles() {
        AABB box = this.getBoundingBox().inflate(24.0D);
        List<Monster> monsters = this.level().getEntitiesOfClass(Monster.class, box, m -> m.isAlive() && !m.isRemoved());
        monsters.sort(Comparator.comparingDouble(m -> m.distanceToSqr(this)));
        if (monsters.isEmpty()) {
            this.mode = Mode.FOLLOW;
            return;
        }
        Monster target = monsters.get(0);
        equipBestWeapon();
        lookAndWalkToward(target.getX(), target.getY(), target.getZ(), 2.2F);
        if (this.distanceTo(target) <= 3.5F && attackCooldownTicks <= 0 && target.invulnerableTime <= 2) {
            this.swing(InteractionHand.MAIN_HAND);
            this.attack(target);
            attackCooldownTicks = 12;
        }
    }

    private void reportResult(boolean ok, String detail) {
        if (actionResultCallback != null) {
            actionResultCallback.accept(ok, detail);
        }
    }

    private void tickPlanExecution() {
        ServerLevel serverLevel = this.serverLevel();
        if (activeStep == null) {
            activeStep = stepQueue.poll();
            targetBlockPos = null;
            huntTarget = null;
            stepTicks = 0;
            breakTicks = 0;
            if (activeStep == null) {
                this.mode = Mode.FOLLOW;
                return;
            }
            stepCountLeft = activeStep.has("count") ? Math.max(1, activeStep.get("count").getAsInt()) : 1;
        }

        stepTicks++;
        String action = getStr(activeStep, "action");

        switch (action) {
            case "follow" -> setSimpleMode(Mode.FOLLOW);
            case "stay" -> setSimpleMode(Mode.STAY);
            case "roam" -> setSimpleMode(Mode.ROAM);
            case "attack_hostiles" -> setSimpleMode(Mode.ATTACK_HOSTILES);
            case "come_here" -> {
                ServerPlayer owner = findRealPlayer();
                if (owner != null && this.distanceTo(owner) > 12.0F) {
                    this.fallDistance = 0.0F;
                    this.teleportTo(owner.serverLevel(), owner.getX() + 2.0D, owner.getY(), owner.getZ() + 2.0D, owner.getYRot(), 0.0F);
                }
                activeStep = null;
            }
            case "equip" -> {
                String q = getStr(activeStep, "item");
                if (!equipItemByName(q)) reportResult(false, "Envanterde '" + q + "' yok.");
                activeStep = null;
            }
            case "give_player" -> tickGivePlayer(getStr(activeStep, "item"));
            case "craft" -> {
                collectNearbyDrops(3.5D, true);
                String q = getStr(activeStep, "item");
                String err = tryCraft(serverLevel, q, stepCountLeft);
                if (err != null) {
                    reportResult(false, err);
                    clearPlan();
                    this.mode = Mode.FOLLOW;
                    return;
                }
                activeStep = null;
            }
            case "use_item" -> {
                String q = getStr(activeStep, "item");
                String err = tryUseItem(serverLevel, q);
                if (err != null) reportResult(false, err);
                activeStep = null;
            }
            case "place_block" -> {
                String q = getStr(activeStep, "item");
                int dx = activeStep.has("dx") ? activeStep.get("dx").getAsInt() : 1;
                int dy = activeStep.has("dy") ? activeStep.get("dy").getAsInt() : 0;
                int dz = activeStep.has("dz") ? activeStep.get("dz").getAsInt() : 0;
                String err = tryPlaceBlock(serverLevel, q, this.blockPosition().offset(dx, dy, dz));
                if (err != null) reportResult(false, err);
                activeStep = null;
            }
            case "interact_block" -> tickInteractBlock(serverLevel, getStr(activeStep, "target"));
            case "smelt" -> tickSmeltInFurnace(serverLevel, getStr(activeStep, "item"), getStr(activeStep, "fuel"));
            case "gather" -> tickGatherBlock(serverLevel, getStr(activeStep, "target"));
            case "hunt" -> tickHuntEntity(serverLevel, getStr(activeStep, "target"));
            default -> activeStep = null;
        }
    }

    // BUG 7 FIX: Oyuncuya esya vermeden once yanina yurur
    private void tickGivePlayer(String itemQuery) {
        ServerPlayer owner = findRealPlayer();
        if (owner == null) {
            activeStep = null;
            return;
        }
        if (this.distanceTo(owner) > 4.5F && stepTicks < 140) {
            lookAndWalkToward(owner.getX(), owner.getY(), owner.getZ(), 3.0F);
            return;
        }
        collectNearbyDrops(3.5D, true);
        if (!giveItemToPlayer(owner, itemQuery, stepCountLeft)) {
            reportResult(false, "Envanterde oyuncuya verilecek '" + itemQuery + "' yok.");
        }
        activeStep = null;
    }

    private void tickGatherBlock(ServerLevel level, String target) {
        if (stepTicks > 240) {
            reportResult(false, "'" + target + "' toplarken ulasilamadi.");
            clearPlan();
            this.mode = Mode.FOLLOW;
            return;
        }
        if (targetBlockPos == null || !matchesBlockQuery(level, targetBlockPos, level.getBlockState(targetBlockPos), target)) {
            targetBlockPos = findNearestMatchingBlock(level, target, 28);
            if (targetBlockPos == null) {
                reportResult(false, "Yakinda '" + target + "' blogu bulunamadi.");
                clearPlan();
                this.mode = Mode.FOLLOW;
                return;
            }
            breakTicks = 0;
        }

        double distSq = this.distanceToSqr(targetBlockPos.getX() + 0.5D, targetBlockPos.getY() + 0.5D, targetBlockPos.getZ() + 0.5D);
        lookAndWalkToward(targetBlockPos.getX() + 0.5D, targetBlockPos.getY(), targetBlockPos.getZ() + 0.5D, 2.8F);

        if (distSq <= 16.0D) {
            this.zza = 0.0F;
            equipBestToolFor(level.getBlockState(targetBlockPos));
            breakTicks++;
            if (breakTicks % 6 == 0) this.swing(InteractionHand.MAIN_HAND);
            if (breakTicks >= 20) {
                level.destroyBlock(targetBlockPos, true, this);
                // BUG 1 FIX: Dusen blogu aninda envantere topla ki sonraki craft adimi bos kalmasin!
                collectNearbyDrops(4.5D, true);
                stepCountLeft--;
                targetBlockPos = null;
                breakTicks = 0;
                stepTicks = 0;
                if (stepCountLeft <= 0) activeStep = null;
            }
        }
    }

    private void tickHuntEntity(ServerLevel level, String targetQuery) {
        if (stepTicks > 300) {
            reportResult(false, "'" + targetQuery + "' avlanirken zaman asimi oldu.");
            clearPlan();
            this.mode = Mode.FOLLOW;
            return;
        }
        if (huntTarget == null || !huntTarget.isAlive() || huntTarget.isRemoved()) {
            huntTarget = findNearestMatchingEntity(level, targetQuery, 28);
            if (huntTarget == null) {
                reportResult(false, "Yakinda '" + targetQuery + "' bulunamadi.");
                clearPlan();
                this.mode = Mode.FOLLOW;
                return;
            }
        }
        equipBestWeapon();
        lookAndWalkToward(huntTarget.getX(), huntTarget.getY(), huntTarget.getZ(), 2.1F);
        if (this.distanceTo(huntTarget) <= 3.5F && attackCooldownTicks <= 0 && huntTarget.invulnerableTime <= 2) {
            this.swing(InteractionHand.MAIN_HAND);
            this.attack(huntTarget);
            attackCooldownTicks = 12;
            if (!huntTarget.isAlive()) {
                // BUG 1 FIX: Hayvandan dusen yun/eti aninda topla!
                collectNearbyDrops(4.5D, true);
                stepCountLeft--;
                huntTarget = null;
                stepTicks = 0;
                if (stepCountLeft <= 0) {
                    activeStep = null;
                }
            }
        }
    }

    private void tickInteractBlock(ServerLevel level, String target) {
        if (stepTicks > 160) {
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
        lookAndWalkToward(targetBlockPos.getX() + 0.5D, targetBlockPos.getY(), targetBlockPos.getZ() + 0.5D, 2.8F);
        if (distSq <= 16.0D) {
            this.zza = 0.0F;
            this.swing(InteractionHand.MAIN_HAND);
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(targetBlockPos), Direction.UP, targetBlockPos, false);
            level.getBlockState(targetBlockPos).use(level, this, InteractionHand.MAIN_HAND, hit);
            activeStep = null;
        }
    }

    private void tickSmeltInFurnace(ServerLevel level, String inputItem, String fuelItem) {
        if (stepTicks > 160) {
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
        lookAndWalkToward(targetBlockPos.getX() + 0.5D, targetBlockPos.getY(), targetBlockPos.getZ() + 0.5D, 2.8F);
        if (distSq > 16.0D) return;

        this.zza = 0.0F;
        BlockEntity be = level.getBlockEntity(targetBlockPos);
        if (be instanceof AbstractFurnaceBlockEntity furnace) {
            this.swing(InteractionHand.MAIN_HAND);
            ItemStack out = furnace.getItem(2);
            if (!out.isEmpty() && this.getInventory().add(out.copy())) {
                furnace.setItem(2, ItemStack.EMPTY);
            }
            if (!inputItem.isEmpty()) {
                ItemStack inStack = takeFromInventory(inputItem, 8);
                if (!inStack.isEmpty() && furnace.getItem(0).isEmpty()) {
                    furnace.setItem(0, inStack);
                } else if (!inStack.isEmpty()) {
                    this.getInventory().add(inStack);
                }
            }
            if (!fuelItem.isEmpty()) {
                ItemStack fuelStack = takeFromInventory(fuelItem, 4);
                if (!fuelStack.isEmpty() && furnace.getItem(1).isEmpty()) {
                    furnace.setItem(1, fuelStack);
                } else if (!fuelStack.isEmpty()) {
                    this.getInventory().add(fuelStack);
                }
            }
            furnace.setChanged();
        }
        activeStep = null;
    }

    private String tryPlaceBlock(ServerLevel level, String itemQuery, BlockPos pos) {
        // BUG 7 FIX: Kendi kafasinin/ayaginin icine blok koyup bogulmasini onle
        if (pos.equals(this.blockPosition()) || pos.equals(this.blockPosition().above())) {
            pos = pos.relative(this.getDirection());
        }
        if (!level.getBlockState(pos).canBeReplaced()) {
            pos = pos.above();
            if (!level.getBlockState(pos).canBeReplaced()) return "Blok koyulacak yer dolu.";
        }
        Inventory inv = this.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.getItem() instanceof BlockItem bi && matchesItemQuery(st, itemQuery)) {
                Block block = bi.getBlock();
                level.setBlockAndUpdate(pos, block.defaultBlockState());
                this.swing(InteractionHand.MAIN_HAND);
                st.shrink(1);
                if (st.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
                return null;
            }
        }
        return "Envanterde koyulacak '" + itemQuery + "' blogu yok.";
    }

    private String tryUseItem(ServerLevel level, String itemQuery) {
        if (!itemQuery.isEmpty()) equipItemByName(itemQuery);
        ItemStack hand = this.getMainHandItem();
        if (hand.isEmpty()) return "Elinde kullanilacak esya yok.";
        if (hand.isEdible() && hand.getFoodProperties(this) != null) {
            int nut = hand.getFoodProperties(this).getNutrition();
            this.getFoodData().eat(nut, hand.getFoodProperties(this).getSaturationModifier());
            this.heal(Math.max(2.0F, nut));
            hand.shrink(1);
            this.swing(InteractionHand.MAIN_HAND);
            return null;
        }
        hand.use(level, this, InteractionHand.MAIN_HAND);
        this.swing(InteractionHand.MAIN_HAND);
        return null;
    }

    /**
     * BUG 2 & 4 FIX: Tum eslesen tarifleri dener (ornegin oak_planks istense bile acacia_log varsa acacia_planks uretir)
     * ve uretilen alet/silahi otomatik eline alir!
     */
    private String tryCraft(ServerLevel level, String itemQuery, int times) {
        String normQ = mapTurkishItemAlias(itemQuery);
        boolean wantsAnyPlanks = normQ.contains("planks");
        var recipes = level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING);
        boolean foundAnyMatchingRecipe = false;

        for (Recipe<?> recipe : recipes) {
            ItemStack result = recipe.getResultItem(level.registryAccess());
            if (result.isEmpty()) continue;
            ResourceLocation resKey = ForgeRegistries.ITEMS.getKey(result.getItem());
            String resPath = resKey != null ? resKey.getPath().toLowerCase() : "";

            boolean matches = wantsAnyPlanks ? resPath.endsWith("_planks") : matchesItemQuery(result, itemQuery);
            if (!matches) continue;

            foundAnyMatchingRecipe = true;
            int crafted = 0;
            for (int t = 0; t < times; t++) {
                if (!consumeIngredients(recipe.getIngredients())) break;
                this.getInventory().add(result.copy());
                crafted++;
            }
            if (crafted > 0) {
                this.swing(InteractionHand.MAIN_HAND);
                if (resPath.contains("sword") || resPath.contains("pickaxe") || resPath.contains("axe")) {
                    equipItemByName(resPath);
                }
                return null;
            }
        }
        if (foundAnyMatchingRecipe) {
            return "'" + itemQuery + "' craft etmek icin envanterde yeterli malzeme yok.";
        }
        return "'" + itemQuery + "' icin tarif bulunamadi.";
    }

    private boolean consumeIngredients(List<Ingredient> ingredients) {
        Inventory inv = this.getInventory();
        int[] usedPerSlot = new int[inv.getContainerSize()];
        for (Ingredient ing : ingredients) {
            if (ing.isEmpty()) continue;
            boolean found = false;
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack st = inv.getItem(i);
                if (!st.isEmpty() && (st.getCount() - usedPerSlot[i]) > 0 && ing.test(st)) {
                    usedPerSlot[i]++;
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (usedPerSlot[i] > 0) {
                ItemStack st = inv.getItem(i);
                st.shrink(usedPerSlot[i]);
                if (st.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
            }
        }
        return true;
    }

    private boolean equipItemByName(String itemQuery) {
        Inventory inv = this.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && matchesItemQuery(st, itemQuery)) {
                if (i < 9) {
                    inv.selected = i;
                } else {
                    ItemStack prev = inv.getItem(inv.selected);
                    inv.setItem(inv.selected, st);
                    inv.setItem(i, prev);
                }
                return true;
            }
        }
        return false;
    }

    private void equipBestWeapon() {
        Inventory inv = this.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            ResourceLocation key = ForgeRegistries.ITEMS.getKey(st.getItem());
            if (key != null && (key.getPath().contains("sword") || key.getPath().contains("axe"))) {
                equipItemByName(key.getPath());
                return;
            }
        }
    }

    private void equipBestToolFor(BlockState state) {
        Inventory inv = this.getInventory();
        int bestIdx = -1;
        float bestSpeed = 1.0F;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()) {
                float sp = st.getDestroySpeed(state);
                if (sp > bestSpeed) {
                    bestSpeed = sp;
                    bestIdx = i;
                }
            }
        }
        if (bestIdx != -1) {
            if (bestIdx < 9) {
                inv.selected = bestIdx;
            } else {
                ItemStack prev = inv.getItem(inv.selected);
                inv.setItem(inv.selected, inv.getItem(bestIdx));
                inv.setItem(bestIdx, prev);
            }
        }
    }

    private ItemStack takeFromInventory(String itemQuery, int maxCount) {
        Inventory inv = this.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && matchesItemQuery(st, itemQuery)) {
                int take = Math.min(maxCount, st.getCount());
                ItemStack res = st.split(take);
                if (st.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
                return res;
            }
        }
        return ItemStack.EMPTY;
    }

    private boolean giveItemToPlayer(ServerPlayer player, String itemQuery, int count) {
        ItemStack taken = takeFromInventory(itemQuery, count);
        if (taken.isEmpty()) return false;
        if (!player.getInventory().add(taken)) player.drop(taken, false);
        return true;
    }

    // BUG 3 FIX: Turkce esya adlarini da destekler (yun -> wool, kilic -> sword, tahta -> planks vb.)
    private static String mapTurkishItemAlias(String query) {
        String q = normalizeTr(query);
        if (q.equals("yun")) return "wool";
        if (q.equals("odun") || q.equals("agac")) return "log";
        if (q.equals("tahta")) return "planks";
        if (q.equals("cubuk")) return "stick";
        if (q.equals("tahta_kazma")) return "wooden_pickaxe";
        if (q.equals("tas_kazma")) return "stone_pickaxe";
        if (q.equals("tahta_kilic")) return "wooden_sword";
        if (q.equals("tas_kilic")) return "stone_sword";
        if (q.equals("kazma")) return "pickaxe";
        if (q.equals("kilic")) return "sword";
        if (q.equals("balta")) return "axe";
        if (q.equals("mesale")) return "torch";
        if (q.equals("firin")) return "furnace";
        if (q.equals("sandik")) return "chest";
        if (q.equals("calisma_masasi")) return "crafting_table";
        if (q.equals("komur")) return "coal";
        if (q.equals("demir")) return "iron";
        if (q.equals("elmas")) return "diamond";
        if (q.equals("tas")) return "cobblestone";
        return q;
    }

    private boolean matchesItemQuery(ItemStack stack, String query) {
        if (query == null || query.isBlank()) return false;
        String q = mapTurkishItemAlias(query);
        ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
        String id = key != null ? key.toString().toLowerCase() : "";
        String path = key != null ? key.getPath().toLowerCase() : "";
        return path.equals(q) || id.equals(q) || path.contains(q);
    }

    private boolean matchesBlockQuery(ServerLevel level, BlockPos pos, BlockState state, String query) {
        if (state.isAir() || query == null || query.isBlank()) return false;
        // BUG 5 FIX: Kirilamaz bloklari (bedrock vb.) asla hedef alma
        if (state.getDestroySpeed(level, pos) < 0.0F) return false;
        String q = normalizeTr(query);
        if (q.equals("logs") || q.equals("log") || q.equals("wood") || q.equals("tree")
                || q.equals("odun") || q.equals("agac") || q.endsWith("_log") || q.contains("log")) {
            return state.is(BlockTags.LOGS);
        }
        if (q.equals("tas")) q = "stone";
        if (q.equals("firin")) q = "furnace";
        if (q.equals("sandik")) q = "chest";
        if (q.equals("calisma_masasi")) q = "crafting_table";
        ResourceLocation key = ForgeRegistries.BLOCKS.getKey(state.getBlock());
        String id = key != null ? key.toString().toLowerCase() : "";
        String path = key != null ? key.getPath().toLowerCase() : "";
        return path.equals(q) || id.equals(q) || path.contains(q);
    }

    private LivingEntity findNearestMatchingEntity(ServerLevel level, String query, int radius) {
        String q = normalizeTr(query);
        AABB box = this.getBoundingBox().inflate(radius);
        List<LivingEntity> candidates = level.getEntitiesOfClass(LivingEntity.class, box, e ->
                e != this && !(e instanceof Player) && e.isAlive() && !e.isRemoved() && matchesEntityQuery(e, q));
        candidates.sort(Comparator.comparingDouble(e -> e.distanceToSqr(this)));
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private boolean matchesEntityQuery(LivingEntity e, String q) {
        ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(e.getType());
        String path = key != null ? key.getPath().toLowerCase() : "";
        if (q.contains("koyun") || q.contains("sheep") || q.contains("yun")) return path.contains("sheep");
        if (q.contains("inek") || q.contains("cow")) return path.contains("cow");
        if (q.contains("domuz") || q.contains("pig")) return path.contains("pig");
        if (q.contains("tavuk") || q.contains("chicken")) return path.contains("chicken");
        if (q.contains("zombi") || q.contains("zombie")) return path.contains("zombie");
        if (q.contains("iskelet") || q.contains("skeleton")) return path.contains("skeleton");
        if (q.contains("orumcek") || q.contains("spider")) return path.contains("spider");
        if (q.contains("creeper")) return path.contains("creeper");
        return path.equals(q) || path.contains(q);
    }

    private static String normalizeTr(String s) {
        if (s == null) return "";
        return s.toLowerCase().replace(" ", "_")
                .replace("ğ", "g").replace("ü", "u").replace("ş", "s")
                .replace("ı", "i").replace("ö", "o").replace("ç", "c");
    }

    private BlockPos findNearestMatchingBlock(ServerLevel level, String query, int radius) {
        BlockPos origin = this.blockPosition();
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -2; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = origin.offset(dx, dy, dz);
                    if (matchesBlockQuery(level, p, level.getBlockState(p), query)) {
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

    private void tryEatAnyFood() {
        Inventory inv = this.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.isEdible() && st.getFoodProperties(this) != null) {
                int nut = st.getFoodProperties(this).getNutrition();
                this.getFoodData().eat(nut, st.getFoodProperties(this).getSaturationModifier());
                this.heal(Math.max(2.0F, nut));
                st.shrink(1);
                if (st.isEmpty()) inv.setItem(i, ItemStack.EMPTY);
                this.swing(InteractionHand.MAIN_HAND);
                return;
            }
        }
    }

    private static String getStr(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : "";
    }
}
