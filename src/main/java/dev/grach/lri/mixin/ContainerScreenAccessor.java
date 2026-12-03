package dev.grach.lri.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractContainerScreen.class)
public interface ContainerScreenAccessor {
    @Accessor("hoveredSlot")
    Slot lri$hoveredSlot();
    @Accessor("leftPos")
    int lri$leftPos();
    @Accessor("topPos")
    int lri$topPos();
    @Accessor("imageWidth")
    int lri$imageWidth();
}

