package cn.xm1221.AlmightlyStaff.mixin;

import cn.xm1221.AlmightlyStaff.gui.ide.host.EmbeddedScreenHost;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 嵌入渲染外部 {@code Screen} 时将子屏内部的 {@code enableScissor} 局部坐标同步变换到宿主视口，
 * 避免问天、AGW 笔记等带裁剪滚动区的界面在浮动/停靠缩放下被错误裁切。
 * 目标为 MC 原版 GuiGraphics，1.20.1 严禁写 remap = false。
 */
@Mixin(GuiGraphics.class)
public abstract class MixinGuiGraphics {
    @Unique
    private static boolean almightly$transformingScissor = false;

    @Inject(method = "enableScissor", at = @At("HEAD"), cancellable = true)
    private void almightly$transformEmbeddedScissor(int minX, int minY, int maxX, int maxY, CallbackInfo ci) {
        if (almightly$transformingScissor || !EmbeddedScreenHost.isRendering()) {
            return;
        }
        int[] mapped = EmbeddedScreenHost.transformScissor(minX, minY, maxX, maxY);
        if (mapped == null) {
            return;
        }
        almightly$transformingScissor = true;
        try {
            ((GuiGraphics) (Object) this).enableScissor(mapped[0], mapped[1], mapped[2], mapped[3]);
        } finally {
            almightly$transformingScissor = false;
        }
        ci.cancel();
    }
}
