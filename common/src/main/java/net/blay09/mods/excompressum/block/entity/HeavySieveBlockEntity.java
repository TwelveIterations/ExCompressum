package net.blay09.mods.excompressum.block.entity;

import net.blay09.mods.balm.world.ContainerUtils;
import net.blay09.mods.balm.world.level.block.entity.BalmBlockEntityUtils;
import net.blay09.mods.excompressum.ExCompressum;
import net.blay09.mods.excompressum.api.sievemesh.SieveMeshRegistryEntry;
import net.blay09.mods.excompressum.config.ExCompressumConfig;
import net.blay09.mods.excompressum.loot.LootTableUtils;
import net.blay09.mods.excompressum.registry.ExNihilo;
import net.blay09.mods.excompressum.registry.ExRegistries;
import net.blay09.mods.excompressum.registry.heavysieve.HeavySieveRegistry;
import net.blay09.mods.excompressum.registry.sievemesh.SieveMeshRegistry;
import net.blay09.mods.excompressum.utils.StupidUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.level.storage.loot.LootContext;

import org.jspecify.annotations.Nullable;

import java.util.Collection;

public class HeavySieveBlockEntity extends BlockEntity {

    private static final float PROCESSING_INTERVAL = 0.075f;
    private static final int UPDATE_INTERVAL = 5;
    private static final int PARTICLE_TICKS = 20;
    private static final float EFFICIENCY_BOOST = 0.25f;

    private ItemStack meshStack = ItemStack.EMPTY;
    private ItemStack currentStack = ItemStack.EMPTY;

    private float progress;
    private int clicksSinceSecond;

    private boolean isDirty;
    private int ticksSinceSync;
    private int ticksSinceSecond;

    private int particleTicks;
    private int particleCount;

    public HeavySieveBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.heavySieve.value(), pos, state);
    }

    public boolean addSiftable(ServerLevel level, Player player, ItemStack itemStack) {
        if (!currentStack.isEmpty() || meshStack.isEmpty() || !ExRegistries.getHeavySieveRegistry()
                .isSiftable(level, getBlockState(), itemStack, getSieveMesh())) {
            return false;
        }
        currentStack = player.getAbilities().instabuild ? ContainerUtils.copyStackWithSize(itemStack, 1) : itemStack.split(1);
        progress = 0f;
        BalmBlockEntityUtils.sync(this);
        return true;
    }

    public static void clientTick(Level level, BlockPos pos, BlockState state, HeavySieveBlockEntity blockEntity) {
        blockEntity.clientTick();
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, HeavySieveBlockEntity blockEntity) {
        blockEntity.serverTick();
    }

    public void clientTick() {
        if (particleTicks > 0) {
            particleTicks--;
            if (particleTicks <= 0) {
                particleCount = 0;
            }

            if (!currentStack.isEmpty()) {
                final BlockState state = StupidUtils.getStateFromItemStack(currentStack);
                if (!state.isAir()) {
                    ExCompressum.proxy.get().spawnHeavySieveParticles(level, worldPosition, state, particleCount);
                }
            }
        }
    }

    public void serverTick() {
        ticksSinceSync++;
        if (ticksSinceSync >= UPDATE_INTERVAL) {
            ticksSinceSync = 0;

            if (isDirty) {
                BalmBlockEntityUtils.sync(this);
                isDirty = false;
            }
        }
        ticksSinceSecond++;
        if (ticksSinceSecond >= 20) {
            clicksSinceSecond = 0;
            ticksSinceSecond = 0;
        }
    }

    public boolean processContents(Player player) {
        if (currentStack.isEmpty() || meshStack.isEmpty()) {
            return false;
        }

        if (player.getAbilities().instabuild) {
            progress = 1f;
        } else {
            clicksSinceSecond++;
            if (clicksSinceSecond <= ExCompressumConfig.getActive().automation.heavySieveClicksPerSecond) {
                int efficiency = ExNihilo.getInstance().getMeshEfficiency(meshStack);
                progress = Math.min(1f, progress + PROCESSING_INTERVAL * (1f + efficiency * EFFICIENCY_BOOST));
            }
        }

        if (progress >= 1f) {
            particleCount = 0;

            if (!level.isClientSide()) {
                SieveMeshRegistryEntry sieveMesh = getSieveMesh();
                if (sieveMesh != null) {
                    LootContext lootContext = LootTableUtils.buildLootContext(((ServerLevel) level), currentStack);
                    Collection<ItemStack> rewards = HeavySieveRegistry.rollSieveRewards(level, lootContext, getBlockState(), sieveMesh, currentStack);
                    for (ItemStack itemStack : rewards) {
                        level.addFreshEntity(new ItemEntity(level,
                                worldPosition.getX() + 0.5,
                                worldPosition.getY() + 1.5,
                                worldPosition.getZ() + 0.5,
                                itemStack));
                    }
                } else {
                    level.addFreshEntity(new ItemEntity(level,
                            worldPosition.getX() + 0.5,
                            worldPosition.getY() + 1.5,
                            worldPosition.getZ() + 0.5,
                            currentStack));
                }
                currentStack = ItemStack.EMPTY;
                if (ExNihilo.getInstance().doMeshesHaveDurability() && sieveMesh != null) {
                    if (!sieveMesh.isHeavy()) {
                        level.playSound(null, worldPosition, SoundEvents.ITEM_BREAK.value(), SoundSource.BLOCKS, 0.5f, 2.5f);
                        meshStack = ItemStack.EMPTY;
                    } else {
                        meshStack.hurtAndBreak(1, (ServerLevel) level, (ServerPlayer) player, it -> {
                            level.playSound(null, worldPosition, SoundEvents.ITEM_BREAK.value(), SoundSource.BLOCKS, 0.5f, 2.5f);
                            meshStack = ItemStack.EMPTY;
                        });
                    }
                }
                progress = 0f;
                BalmBlockEntityUtils.sync(this);
            }
        }

        setChanged();

        particleTicks = PARTICLE_TICKS;
        particleCount++;
        isDirty = true;
        return true;

    }

    @Override
    public void loadAdditional(ValueInput input) {
        currentStack = input.read("Content", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY);
        meshStack = input.read("Mesh", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY);
        progress = input.getFloatOr("Progress", 0);
        particleTicks = input.getIntOr("ParticleTicks", 0);
        particleCount = input.getIntOr("ParticleCount", 0);
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        output.store("Content", ItemStack.OPTIONAL_CODEC, currentStack);
        output.store("Mesh", ItemStack.OPTIONAL_CODEC, meshStack);
        output.putFloat("Progress", progress);
        output.putInt("ParticleTicks", particleTicks);
        output.putInt("ParticleCount", particleCount);
    }

    @Override
    public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        return BalmBlockEntityUtils.createUpdateTag(registries, this::saveAdditional);
    }

    public ItemStack getCurrentStack() {
        return currentStack;
    }

    public ItemStack getMeshStack() {
        return meshStack;
    }

    public float getProgress() {
        return progress;
    }

    @Nullable
    public SieveMeshRegistryEntry getSieveMesh() {
        if (!meshStack.isEmpty()) {
            return SieveMeshRegistry.getEntry(meshStack);
        }
        return null;
    }

    public void setMeshStack(ItemStack meshStack) {
        this.meshStack = meshStack;
        setChanged();
        BalmBlockEntityUtils.sync(this);
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        super.preRemoveSideEffects(pos, state);
        if (level != null && !getMeshStack().isEmpty()) {
            level.addFreshEntity(new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, getMeshStack()));
        }
    }
}
