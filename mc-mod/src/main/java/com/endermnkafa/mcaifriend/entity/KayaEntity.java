package com.endermnkafa.mcaifriend.entity;

import net.minecraft.network.chat.Component;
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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import java.util.EnumSet;

public class KayaEntity extends PathfinderMob {
    private boolean followPlayer = true;

    public KayaEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        this.setCustomName(Component.literal("Kaya"));
        this.setCustomNameVisible(true);
        this.setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.30D)
                .add(Attributes.ATTACK_DAMAGE, 4.0D)
                .add(Attributes.FOLLOW_RANGE, 48.0D);
    }

    public boolean isFollowingPlayer() {
        return this.followPlayer;
    }

    public void setFollowPlayer(boolean follow) {
        this.followPlayer = follow;
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new MeleeAttackGoal(this, 1.1D, false));
        this.goalSelector.addGoal(2, new FollowNearestPlayerGoal(this, 1.05D, 3.5F, 40.0F));
        this.goalSelector.addGoal(3, new WaterAvoidingRandomStrollGoal(this, 0.85D));
        this.goalSelector.addGoal(4, new LookAtPlayerGoal(this, Player.class, 12.0F));
        this.goalSelector.addGoal(5, new RandomLookAroundGoal(this));

        this.targetSelector.addGoal(1, new HurtByTargetGoal(this));
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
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
            if (!kaya.isFollowingPlayer()) {
                return false;
            }
            Player nearest = kaya.level().getNearestPlayer(kaya, maxDist);
            if (nearest == null || nearest.isSpectator()) {
                return false;
            }
            if (kaya.distanceTo(nearest) <= stopDist) {
                return false;
            }
            this.targetPlayer = nearest;
            return true;
        }

        @Override
        public boolean canContinueToUse() {
            return kaya.isFollowingPlayer()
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
            if (targetPlayer == null) {
                return;
            }
            kaya.getLookControl().setLookAt(targetPlayer, 10.0F, (float) kaya.getMaxHeadXRot());
            if (--recalcTicks <= 0) {
                recalcTicks = 10;
                kaya.getNavigation().moveTo(targetPlayer, speed);
            }
        }
    }
}
