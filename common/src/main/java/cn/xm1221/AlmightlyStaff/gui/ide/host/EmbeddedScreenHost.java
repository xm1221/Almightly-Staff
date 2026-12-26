package cn.xm1221.AlmightlyStaff.gui.ide.host;

import cn.xm1221.AlmightlyStaff.gui.ide.StaffIdeScreen;
import cn.xm1221.AlmightlyStaff.gui.ide.core.Bounds;
import cn.xm1221.AlmightlyStaff.gui.ide.core.IdeComponent;
import cn.xm1221.AlmightlyStaff.gui.ide.core.IdeScissor;
import cn.xm1221.AlmightlyStaff.gui.ide.core.IdeTheme;
import cn.xm1221.AlmightlyStaff.spell.PatternRef;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 外部 {@link Screen} 宿主容器：
 * <ul>
 *   <li>渲染时用 {@link IdeScissor} + {@code pose.translate/scale} 把外部界面限域在面板内部，
 *       并通过 {@code MixinGuiGraphics} 将子屏内部的 {@code enableScissor} 坐标同步变换到宿主视口</li>
 *   <li>通过 {@code MixinScreen} 在 {@link #isRendering()} 期间屏蔽外部界面自带的暗色背景遮罩</li>
 *   <li>通过 {@code MixinMinecraft} 拦截同步及异步回包（如问天/AGW 笔记保存返回）的 {@code setScreen}：
 *       {@code null} 仅关当前宿主，非容器屏原地替换，容器屏保存 IDE 后安全切换并在关闭后自动恢复</li>
 * </ul>
 */
public final class EmbeddedScreenHost implements IdeComponent {
    private static final int FOOTER_H = 20;

    private static int renderDepth = 0;
    private static final Deque<Transform> renderTransformStack = new ArrayDeque<>();
    private static final Deque<EmbeddedScreenHost> dispatchStack = new ArrayDeque<>();
    private static final List<WeakReference<EmbeddedScreenHost>> mountedHosts = new ArrayList<>();
    private static boolean capturing = false;
    @Nullable
    private static Screen capturedScreen = null;
    @Nullable
    private static Screen pendingRestoreIde = null;

    private Screen subScreen;
    private final Runnable onCloseHost;
    private final Consumer<PatternRef> onInsertPattern;
    private final Consumer<List<CompoundTag>> onInsertIotas;
    private final Supplier<List<CompoundTag>> exportIotasSupplier;
    private final Supplier<String> activePageTitleSupplier;
    private final Consumer<String> onNotice;
    @Nullable
    private final Consumer<Screen> onOpenPatchouliSubScreen;
    private Bounds bounds = Bounds.EMPTY;
    private int lastInitW = -1;
    private int lastInitH = -1;
    private boolean initialized = false;
    private boolean detached = false;
    private int stackDepthBeforeDispatch = -1;
    private final Deque<Screen> backStack = new ArrayDeque<>();

    public EmbeddedScreenHost(Screen initialScreen, Runnable onCloseHost, Consumer<PatternRef> onInsertPattern) {
        this(initialScreen, onCloseHost, onInsertPattern, tags -> {}, List::of, () -> "", msg -> {}, null);
    }

    public EmbeddedScreenHost(Screen initialScreen, Runnable onCloseHost,
                              Consumer<PatternRef> onInsertPattern,
                              Consumer<List<CompoundTag>> onInsertIotas,
                              Supplier<List<CompoundTag>> exportIotasSupplier,
                              Consumer<String> onNotice) {
        this(initialScreen, onCloseHost, onInsertPattern, onInsertIotas, exportIotasSupplier, () -> "", onNotice, null);
    }

    public EmbeddedScreenHost(Screen initialScreen, Runnable onCloseHost,
                              Consumer<PatternRef> onInsertPattern,
                              Consumer<List<CompoundTag>> onInsertIotas,
                              Supplier<List<CompoundTag>> exportIotasSupplier,
                              Supplier<String> activePageTitleSupplier,
                              Consumer<String> onNotice,
                              @Nullable Consumer<Screen> onOpenPatchouliSubScreen) {
        this.subScreen = initialScreen;
        this.onCloseHost = onCloseHost;
        this.onInsertPattern = onInsertPattern;
        this.onInsertIotas = onInsertIotas;
        this.exportIotasSupplier = exportIotasSupplier;
        this.activePageTitleSupplier = activePageTitleSupplier;
        this.onNotice = onNotice;
        this.onOpenPatchouliSubScreen = onOpenPatchouliSubScreen;
        mountedHosts.add(new WeakReference<>(this));
    }

    public void detach() {
        detached = true;
        pruneAndRemove(this);
    }

    private static void pruneAndRemove(@Nullable EmbeddedScreenHost target) {
        Iterator<WeakReference<EmbeddedScreenHost>> it = mountedHosts.iterator();
        while (it.hasNext()) {
            EmbeddedScreenHost h = it.next().get();
            if (h == null || h.detached || h == target) {
                it.remove();
            }
        }
    }

    public static boolean isRendering() {
        return renderDepth > 0;
    }

    public static boolean isDispatching() {
        return !dispatchStack.isEmpty();
    }

    @Nullable
    public static int[] transformScissor(int minX, int minY, int maxX, int maxY) {
        Transform tr = renderTransformStack.peek();
        if (tr == null) return null;
        int nx1 = (int) Math.floor(tr.tx() + minX * tr.scale());
        int ny1 = (int) Math.floor(tr.ty() + minY * tr.scale());
        int nx2 = (int) Math.ceil(tr.tx() + maxX * tr.scale());
        int ny2 = (int) Math.ceil(tr.ty() + maxY * tr.scale());
        return new int[]{nx1, ny1, nx2, ny2};
    }

    /** 在不改变 Minecraft.screen 的前提下捕获外部 API 打开的 Screen 实例。 */
    @Nullable
    public static Screen captureScreen(Runnable opener) {
        capturing = true;
        capturedScreen = null;
        try {
            opener.run();
            return capturedScreen;
        } finally {
            capturing = false;
            capturedScreen = null;
        }
    }

    public static boolean onInterceptSetScreen(@Nullable Screen next) {
        if (capturing) {
            capturedScreen = next;
            return true;
        }
        if (!dispatchStack.isEmpty()) {
            EmbeddedScreenHost host = dispatchStack.peek();
            if (next == null) {
                host.detach();
                host.onCloseHost.run();
                return true;
            }
            if (next instanceof AbstractContainerScreen<?>) {
                // 强依赖 AbstractContainerMenu 同步的容器界面：不强行嵌套，记录当前 IDE 后安全切换
                pendingRestoreIde = Minecraft.getInstance().screen;
                dispatchStack.clear();
                return false;
            }
            // 从非 Patchouli 宿主（如问天、AGW 笔记库）跳转到正式 Patchouli 手册时，
            // 交由 IDE 打开/聚焦独立的 Patchouli 内嵌子窗口，保留原窗口（问天搜索结果/笔记列表）不被覆盖。
            // AGW 笔记编辑器的草稿预览（PreviewBookEntryScreen）则保持在笔记窗口内原地切换。
            if (!PatchouliHostBridge.isPatchouliBook(host.subScreen)
                && PatchouliHostBridge.isPatchouliBook(next)
                && !AgwHostBridge.isNotePreviewScreen(next)
                && host.onOpenPatchouliSubScreen != null) {
                host.onOpenPatchouliSubScreen.accept(next);
                return true;
            }
            host.replaceSubScreen(next);
            return true;
        }
        // 异步回包路由（例如问天加载章节 S2C、AGW 笔记保存后返回笔记库 S2C）
        if (next != null && Minecraft.getInstance().screen instanceof StaffIdeScreen) {
            EmbeddedScreenHost target = findAsyncTargetHost(next);
            if (target != null) {
                target.replaceSubScreen(next);
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static EmbeddedScreenHost findAsyncTargetHost(Screen next) {
        boolean isTianwen = AgwHostBridge.isTianwenScreen(next);
        boolean isNote = AgwHostBridge.isNoteScreen(next);
        if (!isTianwen && !isNote) return null;
        pruneAndRemove(null);
        for (int i = mountedHosts.size() - 1; i >= 0; i--) {
            EmbeddedScreenHost h = mountedHosts.get(i).get();
            if (h == null || h.detached) continue;
            if (isTianwen && AgwHostBridge.isTianwenScreen(h.subScreen)) return h;
            if (isNote && AgwHostBridge.isNoteScreen(h.subScreen)) return h;
        }
        return null;
    }

    /** 在 ClientTickEvent 中调用：容器类界面关闭回到空屏时自动恢复 IDE。 */
    public static void tickRestoreIfNeeded(Minecraft mc) {
        if (pendingRestoreIde != null && mc.screen == null) {
            Screen restore = pendingRestoreIde;
            pendingRestoreIde = null;
            mc.setScreen(restore);
        }
    }

    public Screen subScreen() {
        return subScreen;
    }

    public void replaceSubScreen(Screen next) {
        if (next == null) return;
        Screen prev = this.subScreen;
        // 若从非 Patchouli 界面（如问天、AGW 笔记）跳进正式 Patchouli 手册，记入回退栈以便 ESC 返回原界面
        if (prev != null && prev != next && !PatchouliHostBridge.isPatchouliBook(prev)
            && PatchouliHostBridge.isPatchouliBook(next) && !AgwHostBridge.isNotePreviewScreen(next)) {
            backStack.push(prev);
        }
        // Patchouli openLexiconGui 只在 mc.screen instanceof GuiBook 时 push guiStack；
        // 在 IDE 宿主内 mc.screen 为 StaffIdeScreen，前跳导航时由宿主补回入栈，回退(pop)时不再压栈。
        int stackAfter = PatchouliHostBridge.guiStackSize(next);
        if (prev != null && prev != next && !AgwHostBridge.isNotePreviewScreen(prev)
            && !AgwHostBridge.isNotePreviewScreen(next)
            && stackDepthBeforeDispatch >= 0 && stackAfter >= stackDepthBeforeDispatch) {
            PatchouliHostBridge.pushGuiStack(prev, next);
        }
        stackDepthBeforeDispatch = -1;
        this.subScreen = next;
        this.initialized = false;
        initSubScreenIfNeeded();
    }

    private boolean hasFooterActions() {
        if (subScreen == null) return false;
        if (PatchouliHostBridge.extractVisiblePattern(subScreen) != null) return true;
        if (AgwHostBridge.extractTianwenPattern(subScreen) != null) return true;
        if (!PatchouliHostBridge.extractVisibleIotas(subScreen).isEmpty()) return true;
        if (!AgwHostBridge.extractCurrentNoteIotas(subScreen).isEmpty()) return true;
        if (AgwHostBridge.canImportIotasToNote(subScreen)) return true;
        return AgwHostBridge.isNoteLibraryScreen(subScreen);
    }

    private int activeFooterHeight() {
        return hasFooterActions() ? FOOTER_H : 0;
    }

    private Bounds bodyBounds() {
        return bounds.inset(0, 0, 0, activeFooterHeight());
    }

    private Bounds footerBounds() {
        int fh = activeFooterHeight();
        if (fh <= 0) return Bounds.EMPTY;
        return new Bounds(bounds.x(), bounds.bottom() - fh, bounds.w(), Math.min(fh, bounds.h()));
    }

    private void initSubScreenIfNeeded() {
        Bounds body = bodyBounds();
        if (subScreen == null || body.isEmpty()) return;
        int minW = AgwHostBridge.minInitWidth(subScreen);
        int minH = AgwHostBridge.minInitHeight(subScreen);
        int targetW = Math.max(minW, body.w());
        int targetH = Math.max(minH, body.h());
        if (!initialized || lastInitW != targetW || lastInitH != targetH) {
            initialized = true;
            lastInitW = targetW;
            lastInitH = targetH;
            Minecraft mc = Minecraft.getInstance();
            double prevGuiScale = mc.getWindow().getGuiScale();
            dispatchStack.push(this);
            try {
                subScreen.init(mc, targetW, targetH);
            } finally {
                if (mc.getWindow().getGuiScale() != prevGuiScale) {
                    mc.getWindow().setGuiScale(prevGuiScale);
                }
                if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                    dispatchStack.pop();
                }
            }
        }
    }

    private record Transform(float scale, float tx, float ty) {
    }

    private Transform computeTransform(Bounds body) {
        float bookScale = PatchouliHostBridge.bookScaleFactor(subScreen);
        if (PatchouliHostBridge.isPatchouliBook(subScreen)) {
            float effW = 284.0f * bookScale;
            float effH = 196.0f * bookScale;
            float scale = Math.min(1.0f, Math.min(body.w() / effW, body.h() / effH));
            float centerScreenX = (subScreen.width * bookScale) / 2.0f;
            float centerScreenY = (subScreen.height * bookScale) / 2.0f;
            float tx = (body.x() + body.w() / 2.0f) - centerScreenX * scale;
            float ty = (body.y() + body.h() / 2.0f) - centerScreenY * scale;
            return new Transform(scale, tx, ty);
        }
        float sw = Math.max(1, subScreen.width);
        float sh = Math.max(1, subScreen.height);
        float scale = Math.min(1.0f, Math.min(body.w() / sw, body.h() / sh));
        float tx = body.x() + (body.w() - sw * scale) / 2.0f;
        float ty = body.y() + (body.h() - sh * scale) / 2.0f;
        return new Transform(scale, tx, ty);
    }

    private int toLocalX(double mx, Transform tr) {
        return (int) Math.round((mx - tr.tx()) / tr.scale());
    }

    private int toLocalY(double my, Transform tr) {
        return (int) Math.round((my - tr.ty()) / tr.scale());
    }

    @Override
    public Bounds bounds() {
        return bounds;
    }

    @Override
    public void layout(Bounds bounds) {
        this.bounds = bounds;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (bounds.isEmpty() || subScreen == null) return;
        initSubScreenIfNeeded();
        Font font = Minecraft.getInstance().font;
        IdeTheme.drawNineSlice(g, bounds, IdeTheme.NineSlice.ROOT);

        Bounds body = bodyBounds();
        if (!body.isEmpty()) {
            Transform tr = computeTransform(body);
            int lmx = body.contains(mouseX, mouseY) ? toLocalX(mouseX, tr) : -10000;
            int lmy = body.contains(mouseX, mouseY) ? toLocalY(mouseY, tr) : -10000;

            try (IdeScissor.Scope sc = IdeScissor.push(g, body)) {
                PoseStack ps = g.pose();
                ps.pushPose();
                ps.translate(tr.tx(), tr.ty(), 0.0F);
                ps.scale(tr.scale(), tr.scale(), 1.0F);
                renderDepth++;
                renderTransformStack.push(tr);
                dispatchStack.push(this);
                try {
                    subScreen.render(g, lmx, lmy, partialTick);
                } finally {
                    if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                        dispatchStack.pop();
                    }
                    if (!renderTransformStack.isEmpty()) {
                        renderTransformStack.pop();
                    }
                    renderDepth = Math.max(0, renderDepth - 1);
                    ps.popPose();
                }
            }
        }

        // 底部操作条：仅在当前子界面有可用联动操作时显示，无冗余说明文字
        Bounds fb = footerBounds();
        if (!fb.isEmpty()) {
            IdeTheme.drawNineSlice(g, fb, IdeTheme.NineSlice.HEADER);
            try (IdeScissor.Scope sc = IdeScissor.push(g, fb)) {
                int rightCursor = fb.right() - 6;

                PatternRef pagePat = PatchouliHostBridge.extractVisiblePattern(subScreen);
                if (pagePat == null) {
                    pagePat = AgwHostBridge.extractTianwenPattern(subScreen);
                }
                if (pagePat != null) {
                    String btnTxt = Component.translatable("almightly_staff.ide.insert_book_pattern").getString();
                    int bw = font.width(btnTxt) + 12;
                    Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                    boolean hov = btnB.contains(mouseX, mouseY);
                    IdeTheme.drawNineSlice(g, btnB, hov ? IdeTheme.NineSlice.BTN_ACTIVE : IdeTheme.NineSlice.BTN_HOVER);
                    g.drawCenteredString(font, btnTxt, btnB.x() + bw / 2, btnB.y() + 3, IdeTheme.ACCENT_LIGHT);
                } else {
                    List<CompoundTag> bookIotas = PatchouliHostBridge.extractVisibleIotas(subScreen);
                    if (!bookIotas.isEmpty()) {
                        String btnTxt = Component.translatable("almightly_staff.ide.insert_book_iotas").getString();
                        int bw = font.width(btnTxt) + 12;
                        Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                        boolean hov = btnB.contains(mouseX, mouseY);
                        IdeTheme.drawNineSlice(g, btnB, hov ? IdeTheme.NineSlice.BTN_ACTIVE : IdeTheme.NineSlice.BTN_HOVER);
                        g.drawCenteredString(font, btnTxt, btnB.x() + bw / 2, btnB.y() + 3, IdeTheme.ACCENT_LIGHT);
                    } else {
                        List<CompoundTag> noteIotas = AgwHostBridge.extractCurrentNoteIotas(subScreen);
                        if (!noteIotas.isEmpty()) {
                            String btnTxt = Component.translatable("almightly_staff.ide.insert_note_iotas").getString();
                            int bw = font.width(btnTxt) + 12;
                            Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                            boolean hov = btnB.contains(mouseX, mouseY);
                            IdeTheme.drawNineSlice(g, btnB, hov ? IdeTheme.NineSlice.BTN_ACTIVE : IdeTheme.NineSlice.BTN_HOVER);
                            g.drawCenteredString(font, btnTxt, btnB.x() + bw / 2, btnB.y() + 3, IdeTheme.ACCENT_LIGHT);
                            rightCursor = btnB.x() - 4;
                        }
                        if (AgwHostBridge.canImportIotasToNote(subScreen)) {
                            String impTxt = Component.translatable("almightly_staff.ide.export_to_note").getString();
                            int bw = font.width(impTxt) + 12;
                            Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                            boolean hov = btnB.contains(mouseX, mouseY);
                            IdeTheme.drawNineSlice(g, btnB, hov ? IdeTheme.NineSlice.BTN_ACTIVE : IdeTheme.NineSlice.BTN_NORMAL);
                            g.drawCenteredString(font, impTxt, btnB.x() + bw / 2, btnB.y() + 3, IdeTheme.GREEN_CAST);
                        } else if (AgwHostBridge.isNoteLibraryScreen(subScreen)) {
                            String newTxt = Component.translatable("almightly_staff.ide.new_note_from_page").getString();
                            int bw = font.width(newTxt) + 12;
                            Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                            boolean hov = btnB.contains(mouseX, mouseY);
                            IdeTheme.drawNineSlice(g, btnB, hov ? IdeTheme.NineSlice.BTN_ACTIVE : IdeTheme.NineSlice.BTN_NORMAL);
                            g.drawCenteredString(font, newTxt, btnB.x() + bw / 2, btnB.y() + 3, IdeTheme.GREEN_CAST);
                        }
                    }
                }
            }
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (!bounds.contains(mx, my) || subScreen == null) return false;
        Bounds fb = footerBounds();
        if (fb.contains(mx, my) && button == 0) {
            Font font = Minecraft.getInstance().font;
            int rightCursor = fb.right() - 6;

            PatternRef pagePat = PatchouliHostBridge.extractVisiblePattern(subScreen);
            if (pagePat == null) {
                pagePat = AgwHostBridge.extractTianwenPattern(subScreen);
            }
            if (pagePat != null) {
                String btnTxt = Component.translatable("almightly_staff.ide.insert_book_pattern").getString();
                int bw = font.width(btnTxt) + 12;
                Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                if (btnB.contains(mx, my)) {
                    onInsertPattern.accept(pagePat);
                    return true;
                }
            } else {
                List<CompoundTag> bookIotas = PatchouliHostBridge.extractVisibleIotas(subScreen);
                if (!bookIotas.isEmpty()) {
                    String btnTxt = Component.translatable("almightly_staff.ide.insert_book_iotas").getString();
                    int bw = font.width(btnTxt) + 12;
                    Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                    if (btnB.contains(mx, my)) {
                        onInsertIotas.accept(bookIotas);
                        return true;
                    }
                } else {
                    List<CompoundTag> noteIotas = AgwHostBridge.extractCurrentNoteIotas(subScreen);
                    if (!noteIotas.isEmpty()) {
                        String btnTxt = Component.translatable("almightly_staff.ide.insert_note_iotas").getString();
                        int bw = font.width(btnTxt) + 12;
                        Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                        if (btnB.contains(mx, my)) {
                            onInsertIotas.accept(noteIotas);
                            return true;
                        }
                        rightCursor = btnB.x() - 4;
                    }
                    if (AgwHostBridge.canImportIotasToNote(subScreen)) {
                        String impTxt = Component.translatable("almightly_staff.ide.export_to_note").getString();
                        int bw = font.width(impTxt) + 12;
                        Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                        if (btnB.contains(mx, my)) {
                            List<CompoundTag> toExport = exportIotasSupplier.get();
                            if (toExport != null && !toExport.isEmpty() && AgwHostBridge.importIotasToNote(subScreen, toExport)) {
                                onNotice.accept(Component.translatable("almightly_staff.ide.exported_to_note", toExport.size()).getString());
                            } else {
                                onNotice.accept(Component.translatable("almightly_staff.ide.empty_spell_hint").getString());
                            }
                            return true;
                        }
                    } else if (AgwHostBridge.isNoteLibraryScreen(subScreen)) {
                        String newTxt = Component.translatable("almightly_staff.ide.new_note_from_page").getString();
                        int bw = font.width(newTxt) + 12;
                        Bounds btnB = new Bounds(rightCursor - bw, fb.y() + 3, bw, 14);
                        if (btnB.contains(mx, my)) {
                            List<CompoundTag> toExport = exportIotasSupplier.get();
                            if (toExport == null || toExport.isEmpty()) {
                                onNotice.accept(Component.translatable("almightly_staff.ide.empty_spell_hint").getString());
                            } else {
                                String title = activePageTitleSupplier.get();
                                dispatchStack.push(this);
                                boolean ok;
                                try {
                                    ok = AgwHostBridge.createNewNoteFromLibrary(subScreen, title, toExport);
                                } finally {
                                    if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                                        dispatchStack.pop();
                                    }
                                }
                                if (ok) {
                                    onNotice.accept(Component.translatable("almightly_staff.ide.created_note_from_page", toExport.size()).getString());
                                }
                            }
                            return true;
                        }
                    }
                }
            }
            return true;
        }
        Bounds body = bodyBounds();
        if (!body.contains(mx, my)) return true;
        Transform tr = computeTransform(body);
        double lmx = (mx - tr.tx()) / tr.scale();
        double lmy = (my - tr.ty()) / tr.scale();
        stackDepthBeforeDispatch = PatchouliHostBridge.guiStackSize(subScreen);
        dispatchStack.push(this);
        try {
            subScreen.mouseClicked(lmx, lmy, button);
        } finally {
            stackDepthBeforeDispatch = -1;
            if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                dispatchStack.pop();
            }
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (subScreen == null || !bodyBounds().contains(mx, my)) return false;
        Transform tr = computeTransform(bodyBounds());
        stackDepthBeforeDispatch = PatchouliHostBridge.guiStackSize(subScreen);
        dispatchStack.push(this);
        try {
            return subScreen.mouseReleased((mx - tr.tx()) / tr.scale(), (my - tr.ty()) / tr.scale(), button);
        } finally {
            stackDepthBeforeDispatch = -1;
            if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                dispatchStack.pop();
            }
        }
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (subScreen == null || !bodyBounds().contains(mx, my)) return false;
        Transform tr = computeTransform(bodyBounds());
        dispatchStack.push(this);
        try {
            return subScreen.mouseDragged((mx - tr.tx()) / tr.scale(), (my - tr.ty()) / tr.scale(),
                button, dx / tr.scale(), dy / tr.scale());
        } finally {
            if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                dispatchStack.pop();
            }
        }
    }

    @Override
    public void mouseMoved(double mx, double my) {
        if (subScreen == null || !bodyBounds().contains(mx, my)) return;
        Transform tr = computeTransform(bodyBounds());
        dispatchStack.push(this);
        try {
            subScreen.mouseMoved((mx - tr.tx()) / tr.scale(), (my - tr.ty()) / tr.scale());
        } finally {
            if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                dispatchStack.pop();
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (subScreen == null || !bodyBounds().contains(mx, my)) return false;
        Transform tr = computeTransform(bodyBounds());
        dispatchStack.push(this);
        try {
            return subScreen.mouseScrolled((mx - tr.tx()) / tr.scale(), (my - tr.ty()) / tr.scale(), delta);
        } finally {
            if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                dispatchStack.pop();
            }
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (subScreen == null) return false;
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            stackDepthBeforeDispatch = PatchouliHostBridge.guiStackSize(subScreen);
            dispatchStack.push(this);
            try {
                if (PatchouliHostBridge.isPatchouliBook(subScreen) && !AgwHostBridge.isNotePreviewScreen(subScreen)) {
                    if (!PatchouliHostBridge.tryBack(subScreen)) {
                        if (!backStack.isEmpty()) {
                            replaceSubScreen(backStack.pop());
                        } else {
                            subScreen.onClose();
                        }
                    }
                } else {
                    if (!subScreen.keyPressed(keyCode, scanCode, modifiers)) {
                        subScreen.onClose();
                    }
                }
            } finally {
                stackDepthBeforeDispatch = -1;
                if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                    dispatchStack.pop();
                }
            }
            return true;
        }
        stackDepthBeforeDispatch = PatchouliHostBridge.guiStackSize(subScreen);
        dispatchStack.push(this);
        try {
            return subScreen.keyPressed(keyCode, scanCode, modifiers);
        } finally {
            stackDepthBeforeDispatch = -1;
            if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                dispatchStack.pop();
            }
        }
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (subScreen == null) return false;
        dispatchStack.push(this);
        try {
            return subScreen.charTyped(codePoint, modifiers);
        } finally {
            if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                dispatchStack.pop();
            }
        }
    }

    @Override
    public void tick() {
        if (subScreen == null) return;
        dispatchStack.push(this);
        try {
            subScreen.tick();
        } finally {
            if (!dispatchStack.isEmpty() && dispatchStack.peek() == this) {
                dispatchStack.pop();
            }
        }
    }
}
