package etherial.injector.live.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
public abstract class LiveHudMixin {
    @Inject(method = "render", at = @At("TAIL"))
    private void etherial$liveProbe(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.options.hudHidden) return;
        context.fill(12, 64, 244, 110, 0xE51A2028);
        context.fill(12, 64, 17, 110, 0xFF60F5A8);
        context.drawTextWithShadow(client.textRenderer, "LIVE MIXIN INJECTED", 25, 75, 0xFF60F5A8);
        context.drawTextWithShadow(client.textRenderer, "Applied to running Minecraft", 25, 91, 0xFFFFFFFF);
    }
}
