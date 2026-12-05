package com.endermnkafa.mcaifriend.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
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
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Predicate;

public class KayaEntity extends PathfinderMob {
    public enum Mode {
        FOLLOW,
        STAY,
        ROAM,
        CHOP_TREE,
        MINE_STONE,
        ATTACK_HOSTILES
    }

    private Mode mode = Mode.FOLLOW;
    private int remainingBlocks = 0;

    public KayaEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setCustomName(Component.literal("Kaya"));
        this.setCustomNameVisible(true);
        this.setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.31D)
                .add(Attributes.ATTACK_DAMAGE, 5.0D)
                .add(Attributes.FOLLOW_RANGE, 48.0D);
    }

    public Mode getMode() {
        return this.mode;
    }

    public boolean isFollowingPlayer() {
        return this.mode == Mode.FOLLOW;
    }

    public void setFollowPlayer(boolean follow) {
        this.mode = follow ? Mode.FOLLOW : Mode.ROAM;
        this.remainingBlocks = 0;
    }

    public void setMode(Mode newMode) {
        this.mode = newMode;
        if (newMode == Mode.CHOP_TREE) {
            this.remainingBlocks = 6;
        } else if (newMode == Mode.MINE_STONE) {
            this.remainingBlocks = 6;
        } else {
            this.remainingBlocks = 0;
        }
        if (newMode == Mode.STAY) {
            this.getNavigation().stop();
        }
        if (newMode != Mode.ATTACK_HOSTILES) {
            this.setTarget(null);
        }
    }

    public String getModeNameTr() {
        return switch (this.mode) {
            case FOLLOW -> "takip";
            case STAY -> "bekleme";
            case ROAM -> "serbest";
            case CHOP_TREE -> "agac_kesme";
            case MINE_STONE -> "maden_kazma";
            case ATTACK_HOSTILES -> "savas";
        };
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new MeleeAttackGoal(this, 1.15D, false));
        this.goalSelector.addGoal(2, new HuntHostilesGoal(this));
        this.goalSelector.addGoal(3, new GatherBlocksGoal(this, Mode.CHOP_TREE, state -> state.is(BlockTags.LOGS)));
        this.goalSelector.addGoal(4, new GatherBlocksGoal(this, Mode.MINE_STONE, KayaEntity::isMineableStoneOrOre));
        this.goalSelector.addGoal(5, new FollowNearestPlayerGoal(this, 1.05D, 3.5F, 40.0F));
        this.goalSelector.addGoal(6, new RoamGoal(this, 0.85D));
        this.goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 12.0F));
        this.goalSelector.addGoal(8, new RandomLookAroundGoal(this));

        this.targetSelector.addGoal(1, new HurtByTargetGoal(this));
    }

    private static boolean isMineableStoneOrOre(BlockState state) {
        return state.is(Blocks.STONE)
                || state.is(Blocks.COBBLESTONE)
                || state.is(Blocks.COAL_ORE)
                || state.is(Blocks.IRON_ORE)
                || state.is(Blocks.COPPER_ORE)
                || state.is(Blocks.DEEPSLATE_IRON_ORE)
                || state.is(Blocks.DEEPSLATE_COAL_ORE);
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    private static class RoamGoal extends WaterAvoidingRandomStrollGoal {
        private final KayaEntity kaya;

        RoamGoal(KayaEntity kaya, double speed) {
            super(kaya, speed);
            this.kaya = kaya;
        }

        @Override
        public boolean canUse() {
            return kaya.getMode() == Mode.ROAM && super.canUse();
        }

        @Override
        public boolean canContinueToUse() {
            return kaya.getMode() == Mode.ROAM && super.canContinueToUse();
        }
    }

    private static class HuntHostilesGoal extends Goal {
        private final KayaEntity kaya;
        private int scanCooldown = 0;

        HuntHostilesGoal(KayaEntity kaya) {
            this.kaya = kaya;
        }

        @Override
        public boolean canUse() {
            return kaya.getMode() == Mode.ATTACK_HOSTILES;
        }

        @Override
        public boolean canContinueToUse() {
            return kaya.getMode() == Mode.ATTACK_HOSTILES;
        }

        @Override
        public void tick() {
            if (--scanCooldown > 0) return;
            scanCooldown = 15;
            if (kaya.getTarget() != null && kaya.getTarget().isAlive()) {
                return;
            }
            AABB box = kaya.getBoundingBox().inflate(24.0D);
            List<Monster> monsters = kaya.level().getEntitiesOfClass(Monster.class, box);
            monsters.sort(Comparator.comparingDouble(m -> m.distanceToSqr(kaya)));
            if (!monsters.isEmpty()) {
                kaya.setTarget(monsters.get(0));
            }
        }
    }

    private static class GatherBlocksGoal extends Goal {
        private final KayaEntity kaya;
        private final Mode activeMode;
        private final Predicate<BlockState> blockMatcher;
        private BlockPos targetPos;
        private int breakTicks = 0;
        private int searchCooldown = 0;

        GatherBlocksGoal(KayaEntity kaya, Mode activeMode, Predicate<BlockState> blockMatcher) {
            this.kaya = kaya;
            this.activeMode = activeMode;
            this.blockMatcher = blockMatcher;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            return kaya.getMode() == activeMode && kaya.remainingBlocks > 0;
        }

        @Override
        public boolean canContinueToUse() {
            return kaya.getMode() == activeMode && kaya.remainingBlocks > 0;
        }

        @Override
        public void stop() {
            this.targetPos = null;
            this.breakTicks = 0;
            kaya.getNavigation().stop();
        }

        @Override
        public void tick() {
            if (targetPos == null || !blockMatcher.test(kaya.level().getBlockState(targetPos))) {
                if (--searchCooldown > 0) return;
                searchCooldown = 15;
                targetPos = findNearestBlock(18);
                if (targetPos == null) {
                    // Yakinda uygun blok yoksa serbest moda don
                    kaya.setMode(Mode.FOLLOW);
                    return;
                }
                breakTicks = 0;
            }

            double distSq = kaya.distanceToSqr(
                    targetPos.getX() + 0.5D,
                    targetPos.getY() + 0.5D,
                    targetPos.getZ() + 0.5D
            );
            kaya.getLookControl().setLookAt(
                    targetPos.getX() + 0.5D,
                    targetPos.getY() + 0.5D,
                    targetPos.getZ() + 0.5D
            );

            if (distSq > 9.0D) { // 3 bloktan uzaksa yuru
                kaya.getNavigation().moveTo(
                        targetPos.getX() + 0.5D,
                        targetPos.getY(),
                        targetPos.getZ() + 0.5D,
                        1.05D
                );
            } else {
                kaya.getNavigation().stop();
                breakTicks++;
                if (breakTicks % 6 == 0) {
                    kaya.swing(InteractionHand.MAIN_HAND);
                }
                if (breakTicks >= 20) { // ~1 saniyede kir
                    kaya.level().destroyBlock(targetPos, true, kaya);
                    kaya.remainingBlocks--;
                    targetPos = null;
                    breakTicks = 0;
                    if (kaya.remainingBlocks <= 0) {
                        kaya.setMode(Mode.FOLLOW);
                    }
                }
            }
        }

        private BlockPos findNearestBlock(int radius) {
            BlockPos origin = kaya.blockPosition();
            BlockPos best = null;
            double bestDist = Double.MAX_VALUE;
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -3; dy <= 5; dy++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        BlockPos p = origin.offset(dx, dy, dz);
                        if (blockMatcher.test(kaya.level().getBlockState(p))) {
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
    }

    private static class FollowNearestPlayerGoal extends Goal {
        private final KayaEntity kaya;
        private final double speed;
        private final float stopDist;
        private final float maxDist;
        private Player targetPlayer;
        private int recalcTicks;

        FollowNearestPlayerGoal(KayaEntity kaya, double speed, float stopDist, float maxDist) {
            this.kaya = kaya;
            this.speed = speed;
            this.stopDist = stopDist;
            this.maxDist = maxDist;
            this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
        }

        @Override
        public boolean canUse() {
            if (kaya.getMode() != Mode.FOLLOW) return false;
            Player nearest = kaya.level().getNearestPlayer(kaya, maxDist);
            if (nearest == null || nearest.isSpectator()) return false;
            if (kaya.distanceTo(nearest) <= stopDist) return false;
            this.targetPlayer = nearest;
            return true;
        }

        @Override
        public boolean canContinueToUse() {
            return kaya.getMode() == Mode.FOLLOW
                    && targetPlayer != null
                    && targetPlayer.isAlive()
                    && !targetPlayer.isSpectator()
                    && kaya.distanceTo(targetPlayer) > stopDist
                    && kaya.distanceTo(targetPlayer) < maxDist;
        }

        @Override
        public void start() {
            this.recalcTicks = 0;
        }

        @Override
        public void stop() {
            this.targetPlayer = null;
            kaya.getNavigation().stop();
        }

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
