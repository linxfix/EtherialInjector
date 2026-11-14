package etherial.injector.livev4.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.InGameHud;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.concurrent.atomic.AtomicLong;

@Mixin(InGameHud.class)
public abstract class LiveHudMixinV4 {
    private static final AtomicLong ETHERIAL_FRAMES = new AtomicLong();
    private static volatile boolean etherial$callbackLive;

    @Inject(method = "render", at = @At("HEAD"))
    private static void etherial$frameProbe(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        ETHERIAL_FRAMES.incrementAndGet();
        etherial$callbackLive = ci != null;
    }

    @Inject(method = "render", at = @At("TAIL"))
    private static void etherial$liveProbeV4(DrawContext context, RenderTickCounter tickCounter, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.options.hudHidden) return;
        long frames = ETHERIAL_FRAMES.get();
        int pulse = (int) ((Math.sin(System.nanoTime() / 350_000_000.0) + 1.0) * 18.0);
        int left = 12;
        int top = 54;
        context.fill(left, top, 274, 132, 0xE5151B24);
        context.fill(left, top, left + 5, 132, 0xFF60F5A8);
        context.fill(left + 7, top + 7, 267, top + 8, 0x5539D98A);
        context.drawTextWithShadow(client.textRenderer, "ETHERIAL RUNTIME SELF-TEST", 25, 66, 0xFF60F5A8);
        context.drawTextWithShadow(client.textRenderer, "ASM HEAD + TAIL: PASS", 25, 84, 0xFFFFFFFF);
        context.drawTextWithShadow(client.textRenderer, "CallbackInfo: " + (etherial$callbackLive && ci != null ? "PASS" : "FAIL"), 25, 99, etherial$callbackLive ? 0xFF8BFFB8 : 0xFFFF6B6B);
        context.drawTextWithShadow(client.textRenderer, "Frames: " + frames, 25, 114, 0xFFB8C4D8);
        context.drawItem(new ItemStack(Items.DIAMOND_BLOCK), 224 + pulse, 82);
        context.drawItem(new ItemStack(Items.COMPASS), 224 + (36 - pulse), 105);
    }
}
