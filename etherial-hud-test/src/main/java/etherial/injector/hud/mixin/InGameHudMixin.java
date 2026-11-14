package etherial.injector.hud.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InGameHud.class)
public abstract class InGameHudMixin {
    @Inject(method = "render", at = @At("TAIL"))
    private void etherial$renderOverlay(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null || client.options.hudHidden) return;

        int x = 12;
        int y = 12;
        context.fill(x, y, x + 166, y + 40, 0xD9111530);
        context.fill(x, y, x + 4, y + 40, 0xFF00E5FF);
        context.drawTextWithShadow(client.textRenderer, "ETHERIAL", x + 12, y + 8, 0xFF00E5FF);
        context.drawTextWithShadow(client.textRenderer, "MIXIN ACTIVE  |  HUD TEST", x + 12, y + 23, 0xFFFFFFFF);
    }
}
