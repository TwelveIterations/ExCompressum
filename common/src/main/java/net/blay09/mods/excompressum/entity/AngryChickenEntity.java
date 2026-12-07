package net.blay09.mods.excompressum.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.animal.chicken.ChickenSoundVariant;
import net.minecraft.world.entity.animal.chicken.ChickenSoundVariants;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.Random;

public class AngryChickenEntity extends PathfinderMob {

    private final ServerBossEvent bossInfo = (ServerBossEvent) (new ServerBossEvent(
            Mth.createInsecureUUID(random),
            getDisplayName(),
            BossEvent.BossBarColor.RED,
            BossEvent.BossBarOverlay.PROGRESS)
    ).setDarkenScreen(true);

    private final Holder<ChickenSoundVariant> soundVariant;

    public AngryChickenEntity(EntityType<? extends AngryChickenEntity> type, Level level) {
        super(type, level);
        soundVariant = ChickenSoundVariants.pickRandomSoundVariant(registryAccess(), random);
    }

    public static AttributeSupplier.Builder createEntityAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.ATTACK_DAMAGE, 2)
                .add(Attributes.ATTACK_KNOCKBACK, 1)
                .add(Attributes.KNOCKBACK_RESISTANCE, 0)
                .add(Attributes.MAX_HEALTH, 50)
                .add(Attributes.MOVEMENT_SPEED, 0.45);
    }

    @Override
    public void setCustomName(@Nullable Component name) {
        super.setCustomName(name);
        bossInfo.setName(getDisplayName());
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(1, new FloatGoal(this));
        this.goalSelector.addGoal(4, new MeleeAttackGoal(this, 1.0, true));
        this.goalSelector.addGoal(3, new LookAtPlayerGoal(this, Player.class, 8f));
        this.goalSelector.addGoal(5, new LeapAtTargetGoal(this, 0.4f));
        this.goalSelector.addGoal(7, new WaterAvoidingRandomStrollGoal(this, 1.0));
        this.targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(this, Player.class, true));
    }

    @Override
    protected void customServerAiStep(ServerLevel serverLevel) {
        super.customServerAiStep(serverLevel);
        bossInfo.setProgress(getHealth() / getMaxHealth());
    }

    private ChickenSoundVariant.ChickenSoundSet getSoundSet() {
        return soundVariant.value().adultSounds();
    }

    @Override
    protected @Nullable SoundEvent getAmbientSound() {
        return this.getSoundSet().ambientSound().map(Holder::value).orElse(null);
    }

    @Override
    protected @Nullable SoundEvent getHurtSound(DamageSource source) {
        return this.getSoundSet().hurtSound().map(Holder::value).orElse(null);
    }

    @Override
    protected @Nullable SoundEvent getDeathSound() {
        return this.getSoundSet().deathSound().map(Holder::value).orElse(null);
    }

    @Override
    protected void playStepSound(BlockPos pos, BlockState blockState) {
        this.getSoundSet().stepSound().ifPresent(sound -> this.playSound(sound.value(), 0.15F, 1.0F));
    }

    @Override
    public void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);

        if (hasCustomName()) {
            bossInfo.setName(getDisplayName());
        }
    }

    @Override
    public void startSeenByPlayer(ServerPlayer player) {
        super.startSeenByPlayer(player);
        bossInfo.addPlayer(player);
    }

    @Override
    public void stopSeenByPlayer(ServerPlayer player) {
        super.stopSeenByPlayer(player);
        bossInfo.removePlayer(player);
    }

    @Override
    protected void populateDefaultEquipmentSlots(RandomSource random, DifficultyInstance difficulty) {
    }

    @Override
    protected void tickDeath() {
        super.tickDeath();

        if (deathTime == 18) {
            LightningBolt lightningBolt = EntityTypes.LIGHTNING_BOLT.create(level(), EntitySpawnReason.EVENT);
            if (lightningBolt != null) {
                lightningBolt.setVisualOnly(true);
                lightningBolt.snapTo(Vec3.atBottomCenterOf(blockPosition()));
                level().addFreshEntity(lightningBolt);
            }

            Random random = new Random();
            for (int i = 0; i < 3; i++) {
                int offX = random.nextInt(3) - 2;
                int offZ = random.nextInt(3) - 2;
                for (int y = 0; y <= 1; y++) {
                    BlockPos pos = blockPosition().offset(offX, y, offZ);
                    BlockState state = level().getBlockState(pos);
                    if (state.isAir() || state.is(BlockTags.REPLACEABLE)) {
                        BlockState fireState = BaseFireBlock.getState(level(), pos);
                        level().setBlock(pos, fireState, 11);
                        break;
                    }
                }
            }
        }
    }

    @Override
    public void knockback(double power, double xd, double zd, DamageSource source, float damage, boolean comesFromEffect) {
        super.knockback(power * 2f, xd, zd, source, damage, comesFromEffect);
    }

    @Override
    public void tick() {
        super.tick();

        if (tickCount < 25) {
            this.refreshDimensions();
        }
    }

    public float getAngryScale() {
        float growProgress = easeInOutCubic(Math.min(1f, (tickCount - 5) / 20f));
        float maxSize = 1.15f;
        return 1f + maxSize * growProgress;
    }

    @Override
    protected int getBaseExperienceReward(ServerLevel level) {
        return 25;
    }

    private static float easeInOutCubic(float x) {
        return x < 0.5 ? 4 * x * x * x : (float) (1 - Math.pow(-2 * x + 2, 3) / 2);
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
        if (!source.isDirect()) {
            final var arrowEntity = source.getDirectEntity();
            final var attacker = source.getEntity();
            if (arrowEntity != null && !(attacker instanceof AngryChickenEntity)) {
                level.sendParticles(ParticleTypes.CLOUD, getX(), getY() + 1f, getZ(), 50, 0.25f, 0.25f, 0.25f, 0.2f);
                if (arrowEntity instanceof Arrow arrow && attacker instanceof LivingEntity) {
                    final var reflectedArrow = new Arrow(level, this, arrow.getPickupItemStackOrigin(), arrow.getWeaponItem());
                    reflectedArrow.copyPosition(arrowEntity);
                    level.addFreshEntity(reflectedArrow);
                    double dirX = attacker.getX() - arrowEntity.getX();
                    double dirY = (attacker.getY() + 1.8f) - arrowEntity.getY();
                    double dirZ = attacker.getZ() - arrowEntity.getZ();
                    reflectedArrow.shoot(dirX, dirY, dirZ, 1f, 10f);
                    arrowEntity.remove(RemovalReason.DISCARDED);
                }
            }
            return false;
        }

        return super.hurtServer(level, source, amount);
    }
}
