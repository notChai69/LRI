package dev.grach.lri.mixin;

import dev.grach.lri.LriClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerScreen.class)
abstract class ContainerTooltipMixin {
    @Inject(method = "extractTooltip", at = @At("HEAD"), cancellable = true)
    private void lri$hideTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        if (LriClient.showingOn((AbstractContainerScreen<?>) (Object) this)) ci.cancel();
    }
}
