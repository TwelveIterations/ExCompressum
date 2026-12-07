package net.blay09.mods.excompressum.block.entity;

import net.blay09.mods.balm.platform.fluid.BalmFluidTankProvider;
import net.blay09.mods.balm.platform.fluid.DefaultFluidTank;
import net.blay09.mods.balm.platform.fluid.FluidTank;
import net.blay09.mods.balm.platform.fluid.FluidVolume;
import net.blay09.mods.balm.world.ImplementedContainer;
import net.blay09.mods.balm.world.level.block.entity.BalmBlockEntityUtils;
import net.blay09.mods.excompressum.config.ExCompressumConfig;
import net.blay09.mods.excompressum.registry.ExRegistries;
import net.blay09.mods.excompressum.registry.woodencrucible.WoodenCrucibleRecipe;
import net.blay09.mods.excompressum.tag.ModItemTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

public class WoodenCrucibleBlockEntity extends BlockEntity implements BalmFluidTankProvider, ImplementedContainer {

    private static final int RAIN_FILL_INTERVAL = 20;
    private static final int MELT_INTERVAL = 20;
    private static final int RAIN_FILL_SPEED = 8;
    private static final int SYNC_INTERVAL = 10;

    private final NonNullList<ItemStack> items = NonNullList.withSize(1, ItemStack.EMPTY);

    private final DefaultFluidTank fluidTank = new DefaultFluidTank(FluidVolume.millibuckets(1999)) {
        @Override
        public long fill(int slot, Fluid fluid, long maxFill, boolean simulate) {
            long result = super.fill(slot, fluid, maxFill, simulate);
            if (getAmountAsVolume(slot).isGreaterThan(FluidVolume.BUCKET)) {
                setAmount(slot, FluidVolume.BUCKET);
            }
            return result;
        }

        @Override
        public boolean canFill(int slot, Fluid fluid) {
            return items.getFirst().isEmpty() && isValidFluid(fluid);
        }

        @Override
        public long getCapacity(int slot) {
            return FluidVolume.BUCKET.toPlatform();
        }

        @Override
        public void setChanged() {
            WoodenCrucibleBlockEntity.this.setChanged();
            isDirty = true;
        }
    };

    private boolean isValidFluid(Fluid fluid) {
        return fluid == Fluids.WATER;
    }

    private int ticksSinceSync;
    private boolean isDirty;
    private int ticksSinceRain;
    private int ticksSinceMelt;
    private @Nullable Fluid currentTargetFluid;
    private long solidVolume;

    public WoodenCrucibleBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.woodenCrucible.value(), pos, state);
    }

    public boolean addItem(ServerLevel level, ItemStack itemStack, boolean isAutomated, boolean simulate) {
        // When inserting dust, turn it into clay if we have enough liquid
        if (fluidTank.getAmountAsVolume(0).isAtLeast(FluidVolume.BUCKET) && itemStack.is(ModItemTags.DUSTS)) {
            if (!simulate) {
                items.set(0, new ItemStack(Blocks.CLAY));
                fluidTank.setFluid(0, Fluids.EMPTY, 0);
                BalmBlockEntityUtils.sync(this);
            }
            return true;
        }

        // Otherwise, try to add it as a recipe
        WoodenCrucibleRecipe recipe = ExRegistries.getWoodenCrucibleRegistry().getRecipe(level, itemStack);
        if (recipe != null) {
            if (fluidTank.isEmpty(0) || recipe.matchesFluid(fluidTank.getFluid(0))) {
                final var remainingFluidCapacity = fluidTank.getCapacityAsVolume(0).minus(fluidTank.getAmountAsVolume(0));
                long capacityLeft = remainingFluidCapacity.to(FluidVolume.Unit.MILLIBUCKETS).amount() - solidVolume;
                if ((isAutomated && capacityLeft >= recipe.getAmount()) || (!isAutomated && capacityLeft > 0)) {
                    if (!simulate) {
                        currentTargetFluid = recipe.getFluid();
                        solidVolume += Math.min(capacityLeft, recipe.getAmount());
                        BalmBlockEntityUtils.sync(this);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, WoodenCrucibleBlockEntity blockEntity) {
        blockEntity.serverTick();
    }

    public void serverTick() {
        // Fill the crucible from rain
        if (level.isRaining() && level.canSeeSkyFromBelowWater(worldPosition) && level.getBiome(worldPosition).value().hasPrecipitation()) {
            ticksSinceRain++;
            if (ticksSinceRain >= RAIN_FILL_INTERVAL) {
                fluidTank.fill(0, Fluids.WATER, FluidVolume.millibuckets(RAIN_FILL_SPEED), false);
                ticksSinceRain = 0;
            }
        }

        // Melt down content
        if (currentTargetFluid != null) {
            ticksSinceMelt++;
            if (ticksSinceMelt >= MELT_INTERVAL && fluidTank.getAmount(0) < fluidTank.getCapacity(0)) {
                long amount = Math.min(ExCompressumConfig.getActive().automation.woodenCrucibleSpeed, solidVolume);
                fluidTank.fill(0, currentTargetFluid, FluidVolume.millibuckets(amount), false);
                solidVolume = Math.max(0, solidVolume - amount);
                ticksSinceMelt = 0;
                isDirty = true;
            }
        }

        // Sync to clients
        ticksSinceSync++;
        if (ticksSinceSync >= SYNC_INTERVAL) {
            ticksSinceSync = 0;
            if (isDirty) {
                BalmBlockEntityUtils.sync(this);
                isDirty = false;
            }
        }
    }

    @Override
    public void loadAdditional(ValueInput input) {
        solidVolume = input.getIntOr("SolidVolume", 0);
        input.child("FluidTank").ifPresent(fluidTank::deserialize);
        ContainerHelper.loadAllItems(input, items);
        input.getString("TargetFluid").map(Identifier::parse).flatMap(BuiltInRegistries.FLUID::getOptional)
                .ifPresent(targetFluid -> currentTargetFluid = targetFluid);
    }

    @Override
    public void saveAdditional(ValueOutput output) {
        if (currentTargetFluid != null) {
            final var fluidId = BuiltInRegistries.FLUID.getKey(currentTargetFluid);
            output.putString("TargetFluid", Objects.toString(fluidId));
        }
        output.putLong("SolidVolume", solidVolume);
        fluidTank.serialize(output.child("FluidTank"));
        ContainerHelper.saveAllItems(output, items);
    }

    @Override
    public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        return BalmBlockEntityUtils.createUpdateTag(registries, this::saveAdditional);
    }

    @Override
    public FluidTank getFluidTank() {
        return fluidTank;
    }

    public long getSolidVolume() {
        return solidVolume;
    }

    public long getSolidCapacity() {
        return fluidTank.getCapacityAs(0, FluidVolume.Unit.MILLIBUCKETS).amount();
    }

    @Override
    public NonNullList<ItemStack> getItems() {
        return items;
    }
}
