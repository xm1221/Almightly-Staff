package cn.xm1221.AlmightlyStaff.gui.ide.tool;

import at.petrak.hexcasting.api.casting.eval.ResolvedPattern;
import at.petrak.hexcasting.api.casting.iota.Iota;
import at.petrak.hexcasting.api.casting.iota.IotaType;
import at.petrak.hexcasting.api.casting.iota.PatternIota;
import at.petrak.hexcasting.api.casting.math.HexCoord;
import at.petrak.hexcasting.api.casting.math.HexPattern;
import at.petrak.hexcasting.client.gui.GuiSpellcasting;
import at.petrak.hexcasting.common.lib.HexSounds;
import at.petrak.hexcasting.common.lib.hex.HexIotaTypes;
import cn.xm1221.AlmightlyStaff.gui.ide.core.Bounds;
import cn.xm1221.AlmightlyStaff.gui.ide.core.ContextMenuOverlay;
import cn.xm1221.AlmightlyStaff.gui.ide.core.IdeComponent;
import cn.xm1221.AlmightlyStaff.gui.ide.core.IdeScissor;
import cn.xm1221.AlmightlyStaff.gui.ide.core.IdeTheme;
import cn.xm1221.AlmightlyStaff.gui.ide.model.IdeSession;
import cn.xm1221.AlmightlyStaff.gui.ide.model.SpellDocument;
import cn.xm1221.AlmightlyStaff.network.StaffPages;
import cn.xm1221.AlmightlyStaff.spell.PatternRef;
import cn.xm1221.AlmightlyStaff.spell.StaffHex;
import cn.xm1221.MieLib.client.SpellcastingGuiAccess;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec2;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 刻印集面板：扫描万法之杖中的全部刻印集，支持在面板内置小型咒术网格中直接绘制键图案并绑定值。
 */
public final class ImportsManagerPanel implements IdeComponent {
    public interface Callbacks {
        void onInsertTagsAtCursor(List<CompoundTag> tags, String source);

        List<CompoundTag> getSelectedIotas();

        List<CompoundTag> getClipboardIotas();

        void onOpenSpellPage(int pageIndex);

        void openContextMenu(int mx, int my, List<ContextMenuOverlay.MenuItem> items);

        void onDocumentMutated(SpellDocument doc, String source);
    }

    private record ImportsTarget(
        int pageIndex,
        int slotIndex,
        boolean standalonePage,
        String pageName,
        boolean sealed,
        CompoundTag tag,
        int bindingCount
    ) {
        String key() {
            return pageIndex + ":" + slotIndex;
        }
    }

    private record BtnRect(String id, Bounds bounds, String label, Component tooltip, boolean primary, boolean enabled) {
    }

    private static final int STACKED_BREAKPOINT = 260;
    private static final int SUBHEADER_H = 18;
    private static final int TARGET_ROW_H = 17;
    private static final int BINDING_ROW_H = 24;
    private static final int GRID_SIZE = 74;
    private static final int DRAFT_CARD_H = GRID_SIZE + 8;
    private static final long DOUBLE_CLICK_MS = 320L;

    private final IdeSession session;
    private final Callbacks callbacks;

    private Bounds bounds = Bounds.EMPTY;
    private final List<ImportsTarget> targets = new ArrayList<>();
    private String selectedTargetKey = "";
    private int targetScroll = 0;
    private int bindingScroll = 0;

    private long lastTargetClickMs = 0L;
    private String lastTargetClickKey = "";

    @Nullable
    private CompoundTag pendingCopyToNewImportsPage = null;
    private boolean awaitingNewImportsPageFocus = false;

    private boolean draftOpen = false;
    private int editingBindingIndex = -1;
    @Nullable
    private CompoundTag draftPatternTag = null;
    @Nullable
    private CompoundTag draftValueTag = null;

    @Nullable
    private GuiSpellcasting inlineGrid;
    private final List<ResolvedPattern> inlineGridPatterns = new ArrayList<>();
    private float inlineHexSize = 13.0f;
    private boolean gridMouseHeld = false;

    public ImportsManagerPanel(IdeSession session, Callbacks callbacks) {
        this.session = session;
        this.callbacks = callbacks;
    }

    public void focusTarget(int pageIndex, int slotIndex) {
        selectedTargetKey = pageIndex + ":" + slotIndex;
        bindingScroll = 0;
        cancelDraft();
    }

    public boolean hasUnfinishedStroke() {
        return draftOpen && inlineGrid != null && SpellcastingGuiAccess.of(inlineGrid).isStrokeActive();
    }

    public boolean cancelUnfinishedStroke() {
        if (!hasUnfinishedStroke()) return false;
        SpellcastingGuiAccess.of(inlineGrid).cancelStroke();
        gridMouseHeld = false;
        return true;
    }

    public void dispose() {
        gridMouseHeld = false;
        stopSound();
    }

    private static void stopSound() {
        try {
            Minecraft.getInstance().getSoundManager().stop(HexSounds.CASTING_AMBIANCE.getLocation(), null);
        } catch (Exception ignored) {
        }
    }

    private void ensureInlineGrid(Bounds gridBox) {
        if (inlineGrid == null) {
            Minecraft mc = Minecraft.getInstance();
            var win = mc.getWindow();
            inlineGrid = new GuiSpellcasting(InteractionHand.MAIN_HAND, inlineGridPatterns, List.of(), null, 0);
            inlineGrid.init(mc, win.getGuiScaledWidth(), win.getGuiScaledHeight());
            stopSound();
            SpellcastingGuiAccess ia = SpellcastingGuiAccess.of(inlineGrid);
            ia.setSendPatternPackets(false);
            ia.setKeepOpenOnStackClear(true);
            ia.setHexSizeOverride(inlineHexSize);
            ia.setOnDrawPattern(pat -> {
                draftPatternTag = IotaType.serialize(new PatternIota(pat));
                if (inlineGrid != null) {
                    SpellcastingGuiAccess.of(inlineGrid).clearPatterns();
                }
            });
        }
        SpellcastingGuiAccess.of(inlineGrid).setViewport(
            inlineHexSize,
            new Vec2(gridBox.x() + gridBox.w() / 2.0f, gridBox.y() + gridBox.h() / 2.0f)
        );
    }

    public void onServerPagesUpdated(int focusPage) {
        if (!awaitingNewImportsPageFocus || focusPage <= 0) return;
        SpellDocument doc = session.document(focusPage);
        if (doc == null || !doc.isRawSingleIota() || doc.size() != 1
            || !ImportsNbtHelper.isImportsTag(doc.iotasView().get(0))) {
            return;
        }
        awaitingNewImportsPageFocus = false;
        if (pendingCopyToNewImportsPage != null && !doc.isSealed()) {
            CompoundTag copy = pendingCopyToNewImportsPage.copy();
            pendingCopyToNewImportsPage = null;
            doc.replaceAt(0, copy, "imports");
            callbacks.onDocumentMutated(doc, "imports");
        } else {
            pendingCopyToNewImportsPage = null;
        }
        focusTarget(focusPage, 0);
    }

    private void rebuildTargets() {
        targets.clear();
        for (SpellDocument doc : session.documents()) {
            List<CompoundTag> iotas = doc.iotasView();
            boolean standalone = doc.isRawSingleIota() && iotas.size() == 1 && ImportsNbtHelper.isImportsTag(iotas.get(0));
            for (int i = 0; i < iotas.size(); i++) {
                CompoundTag tag = iotas.get(i);
                if (ImportsNbtHelper.isImportsTag(tag)) {
                    targets.add(new ImportsTarget(
                        doc.pageIndex(),
                        i,
                        standalone && i == 0,
                        doc.name(),
                        doc.isSealed(),
                        tag,
                        ImportsNbtHelper.bindingCount(tag)
                    ));
                }
            }
        }
        if (selectedTarget() == null) {
            selectedTargetKey = targets.isEmpty() ? "" : targets.get(0).key();
            bindingScroll = 0;
            cancelDraft();
        }
    }

    @Nullable
    private ImportsTarget selectedTarget() {
        if (selectedTargetKey.isEmpty()) return null;
        for (ImportsTarget t : targets) {
            if (selectedTargetKey.equals(t.key())) return t;
        }
        return null;
    }

    private void cancelDraft() {
        draftOpen = false;
        editingBindingIndex = -1;
        draftPatternTag = null;
        draftValueTag = null;
        gridMouseHeld = false;
        if (inlineGrid != null) {
            SpellcastingGuiAccess.of(inlineGrid).cancelStroke();
            SpellcastingGuiAccess.of(inlineGrid).clearPatterns();
        }
    }

    private void beginAddBinding() {
        ImportsTarget target = selectedTarget();
        if (target == null || target.sealed()) return;
        draftOpen = true;
        editingBindingIndex = -1;
        draftPatternTag = null;
        draftValueTag = null;
        List<CompoundTag> preset = callbacks.getSelectedIotas();
        if (preset == null || preset.isEmpty()) {
            preset = callbacks.getClipboardIotas();
        }
        if (preset != null && !preset.isEmpty()) {
            draftValueTag = ImportsNbtHelper.wrapAsValueTag(preset, StaffPages.emptyContent());
        }
    }

    private void beginEditBinding(int index, ImportsNbtHelper.BindingEntry entry) {
        ImportsTarget target = selectedTarget();
        if (target == null || target.sealed()) return;
        draftOpen = true;
        editingBindingIndex = index;
        draftPatternTag = entry.patternTag().copy();
        draftValueTag = entry.valueTag().copy();
    }

    private void applyImportsUpdate(ImportsTarget target, CompoundTag updatedImports) {
        SpellDocument doc = session.document(target.pageIndex());
        if (doc == null || doc.isSealed()) {
            session.toast().showError(Component.translatable("almightly_staff.gui.page_sealed").getString());
            return;
        }
        if (target.slotIndex() < 0 || target.slotIndex() >= doc.size()) return;
        if (doc.replaceAt(target.slotIndex(), updatedImports, "imports")) {
            callbacks.onDocumentMutated(doc, "imports");
        }
    }

    private void commitDraft() {
        ImportsTarget target = selectedTarget();
        if (target == null || target.sealed()) return;
        if (draftPatternTag == null || !ImportsNbtHelper.TYPE_PATTERN.equals(draftPatternTag.getString(ImportsNbtHelper.KEY_TYPE))) {
            session.toast().showError(Component.translatable("almightly_staff.ide.imports_need_key").getString());
            return;
        }
        if (draftValueTag == null || draftValueTag.isEmpty()) {
            session.toast().showError(Component.translatable("almightly_staff.ide.imports_need_value").getString());
            return;
        }
        CompoundTag updated = editingBindingIndex >= 0
            ? ImportsNbtHelper.replaceBindingAt(target.tag(), editingBindingIndex, draftPatternTag, draftValueTag)
            : ImportsNbtHelper.putBinding(target.tag(), draftPatternTag, draftValueTag);
        applyImportsUpdate(target, updated);
        cancelDraft();
    }

    private void insertImportsTagToCursor(CompoundTag importsTag) {
        callbacks.onInsertTagsAtCursor(List.of(importsTag.copy()), "imports");
        session.toast().show(Component.translatable("almightly_staff.ide.imports_inserted").getString());
    }

    private void insertEmptyAtCursor() {
        CompoundTag empty = ImportsNbtHelper.createEmptyImportsTag();
        callbacks.onInsertTagsAtCursor(List.of(empty), "imports");
        session.toast().show(Component.translatable("almightly_staff.ide.imports_inserted").getString());
    }

    private void createNewStandalonePage(@Nullable CompoundTag copyFrom) {
        pendingCopyToNewImportsPage = copyFrom == null ? null : copyFrom.copy();
        awaitingNewImportsPageFocus = true;
        session.createNewImportsPage(Component.translatable("almightly_staff.ide.imports_default_page_name").getString());
    }

    // ==================== 布局计算 ====================

    private boolean isStacked() {
        return bounds.w() < STACKED_BREAKPOINT;
    }

    private List<BtnRect> computeToolbarButtons(Font font, boolean hasSel) {
        List<BtnRect> out = new ArrayList<>(3);
        if (bounds.isEmpty()) return out;

        String[] ids = {"new_page", "insert_empty", "insert"};
        String[] labels = {
            Component.translatable("almightly_staff.ide.imports_new_page_short").getString(),
            Component.translatable("almightly_staff.ide.imports_insert_empty_short").getString(),
            Component.translatable("almightly_staff.ide.imports_insert_short").getString()
        };
        Component[] tips = {
            Component.translatable("almightly_staff.ide.imports_new_page"),
            Component.translatable("almightly_staff.ide.imports_insert_empty"),
            Component.translatable("almightly_staff.ide.imports_insert")
        };
        boolean[] primaries = {false, false, true};
        boolean[] enableds = {true, true, hasSel};

        int padX = 4;
        int gapX = 3;
        int gapY = 2;
        int btnH = 15;
        int maxRight = bounds.right() - padX;
        int x = bounds.x() + padX;
        int y = bounds.y() + 3;

        for (int i = 0; i < ids.length; i++) {
            int w = Math.min(Math.max(24, font.width(labels[i]) + 8), Math.max(24, bounds.w() - padX * 2));
            if (x > bounds.x() + padX && x + w > maxRight) {
                x = bounds.x() + padX;
                y += btnH + gapY;
            }
            out.add(new BtnRect(ids[i], new Bounds(x, y, w, btnH), labels[i], tips[i], primaries[i], enableds[i]));
            x += w + gapX;
        }
        return out;
    }

    private int toolbarHeight(Font font) {
        List<BtnRect> btns = computeToolbarButtons(font, selectedTarget() != null);
        if (btns.isEmpty()) return 20;
        int bottom = btns.get(btns.size() - 1).bounds().bottom();
        return Math.min(bounds.h(), Math.max(20, (bottom - bounds.y()) + 3));
    }

    private Bounds toolbarBounds(Font font) {
        return new Bounds(bounds.x(), bounds.y(), bounds.w(), toolbarHeight(font));
    }

    private Bounds bodyBounds(Font font) {
        return bounds.inset(0, toolbarHeight(font), 0, 0);
    }

    private Bounds listPaneBounds(Font font) {
        Bounds body = bodyBounds(font);
        if (body.isEmpty()) return Bounds.EMPTY;
        if (isStacked()) {
            int maxH = Math.max(SUBHEADER_H + TARGET_ROW_H + 4, body.h() * 28 / 100);
            int listH = Mth.clamp(maxH, SUBHEADER_H + TARGET_ROW_H + 4, Math.min(72, Math.max(SUBHEADER_H + TARGET_ROW_H + 4, body.h() / 2)));
            return new Bounds(body.x(), body.y(), body.w(), Math.min(listH, body.h()));
        }
        int leftW = Mth.clamp(body.w() * 34 / 100, 96, 152);
        return new Bounds(body.x(), body.y(), Math.max(0, leftW), body.h());
    }

    private Bounds detailPaneBounds(Font font) {
        Bounds body = bodyBounds(font);
        Bounds lp = listPaneBounds(font);
        if (body.isEmpty()) return Bounds.EMPTY;
        if (isStacked()) {
            return new Bounds(body.x(), lp.bottom(), body.w(), Math.max(0, body.bottom() - lp.bottom()));
        }
        return new Bounds(lp.right(), body.y(), Math.max(0, body.right() - lp.right()), body.h());
    }

    private Bounds detailHeaderBounds(Font font) {
        Bounds dp = detailPaneBounds(font);
        return new Bounds(dp.x(), dp.y(), dp.w(), Math.min(SUBHEADER_H, dp.h()));
    }

    private Bounds draftCardBounds(Font font) {
        if (!draftOpen) return Bounds.EMPTY;
        Bounds dp = detailPaneBounds(font);
        int availH = Math.max(0, dp.h() - SUBHEADER_H - 4);
        if (availH < 52) return Bounds.EMPTY;
        return new Bounds(dp.x() + 2, dp.y() + SUBHEADER_H + 2, Math.max(0, dp.w() - 4), Math.min(DRAFT_CARD_H, availH));
    }

    private Bounds draftGridBounds(Bounds dc) {
        if (dc.isEmpty()) return Bounds.EMPTY;
        int sz = Math.min(GRID_SIZE, Math.max(40, Math.min(dc.h() - 8, dc.w() / 2 - 4)));
        return new Bounds(dc.x() + 4, dc.y() + (dc.h() - sz) / 2, sz, sz);
    }

    private Bounds draftValueSlotBounds(Bounds dc, Bounds gridB) {
        int rx = gridB.right() + 5;
        int rw = Math.max(24, dc.right() - 4 - rx);
        int rh = Math.max(18, gridB.h() - 20);
        return new Bounds(rx, gridB.y(), rw, rh);
    }

    private Bounds draftSaveBtnBounds(Font font, Bounds dc, Bounds gridB) {
        int rx = gridB.right() + 5;
        int by = gridB.bottom() - 15;
        int rw = Math.max(24, dc.right() - 4 - rx);
        int w = Math.min(Math.max(28, font.width(Component.translatable("almightly_staff.gui.confirm").getString()) + 10), (rw - 3) / 2);
        return new Bounds(rx, by, w, 15);
    }

    private Bounds draftCancelBtnBounds(Font font, Bounds dc, Bounds gridB, Bounds saveB) {
        int rx = saveB.right() + 3;
        int avail = Math.max(20, dc.right() - 4 - rx);
        int w = Math.min(Math.max(28, font.width(Component.translatable("almightly_staff.gui.cancel").getString()) + 10), avail);
        return new Bounds(rx, saveB.y(), w, 15);
    }

    private Bounds bindingListBounds(Font font) {
        Bounds dp = detailPaneBounds(font);
        Bounds dc = draftCardBounds(font);
        int top = SUBHEADER_H + (dc.isEmpty() ? 2 : dc.h() + 4);
        return dp.inset(2, top, IdeTheme.SCROLLBAR_WIDTH + 2, 2);
    }

    @Override
    public Bounds bounds() {
        return bounds;
    }

    @Override
    public void layout(Bounds bounds) {
        this.bounds = bounds;
    }

    // ==================== 渲染 ====================

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (bounds.isEmpty()) return;
        rebuildTargets();
        Font font = Minecraft.getInstance().font;
        IdeTheme.drawNineSlice(g, bounds, IdeTheme.NineSlice.ROOT);

        ImportsTarget selected = selectedTarget();
        boolean hasSel = selected != null;

        // 1. 顶部工具栏
        Bounds tb = toolbarBounds(font);
        IdeTheme.drawNineSlice(g, tb, IdeTheme.NineSlice.PANEL);
        List<BtnRect> tbBtns = computeToolbarButtons(font, hasSel);
        try (IdeScissor.Scope sc = IdeScissor.push(g, tb)) {
            for (BtnRect b : tbBtns) {
                drawBtn(g, font, b.bounds(), b.label(), b.primary(), b.enabled(), mouseX, mouseY);
            }
        }

        // 2. 刻印集列表
        Bounds lp = listPaneBounds(font);
        if (!lp.isEmpty()) {
            IdeTheme.drawNineSlice(g, lp, IdeTheme.NineSlice.PANEL);
            Bounds lhb = new Bounds(lp.x(), lp.y(), lp.w(), Math.min(SUBHEADER_H, lp.h()));
            IdeTheme.drawNineSlice(g, lhb, IdeTheme.NineSlice.HEADER);
            try (IdeScissor.Scope sc = IdeScissor.push(g, lhb)) {
                IdeTheme.drawClippedString(g, font,
                    Component.translatable("almightly_staff.ide.imports_list_header", targets.size()),
                    lhb.x() + 5, lhb.y() + 5, Math.max(10, lhb.w() - 10), IdeTheme.TEXT_MUTED);
            }

            Bounds listB = lp.inset(2, SUBHEADER_H + 2, IdeTheme.SCROLLBAR_WIDTH + 2, 2);
            if (!listB.isEmpty()) {
                int visible = Math.max(1, listB.h() / TARGET_ROW_H);
                targetScroll = Mth.clamp(targetScroll, 0, Math.max(0, targets.size() - visible));
                try (IdeScissor.Scope sc = IdeScissor.push(g, listB)) {
                    if (targets.isEmpty()) {
                        IdeTheme.drawClippedString(g, font, Component.translatable("almightly_staff.ide.imports_none"),
                            listB.x() + 4, listB.y() + 4, Math.max(10, listB.w() - 8), IdeTheme.TEXT_MUTED);
                    } else {
                        for (int vi = 0; vi < visible; vi++) {
                            int idx = vi + targetScroll;
                            if (idx >= targets.size()) break;
                            ImportsTarget t = targets.get(idx);
                            int ry = listB.y() + vi * TARGET_ROW_H;
                            boolean sel = selected != null && selected.key().equals(t.key());
                            boolean hov = mouseX >= listB.x() && mouseX < listB.right() && mouseY >= ry && mouseY < ry + TARGET_ROW_H;
                            if (sel) {
                                g.fill(listB.x(), ry, listB.right(), ry + TARGET_ROW_H - 1, IdeTheme.BG_ACTIVE);
                            } else if (hov) {
                                g.fill(listB.x(), ry, listB.right(), ry + TARGET_ROW_H - 1, IdeTheme.BG_HOVER);
                            }
                            int ix = listB.x() + 3;
                            if (t.sealed()) {
                                IdeTheme.drawIcon(g, IdeTheme.Icon.PADLOCK, ix, ry + 4, IdeTheme.GOLD_SEAL);
                            } else if (t.standalonePage()) {
                                IdeTheme.drawIcon(g, IdeTheme.Icon.SIGILS, ix, ry + 4, IdeTheme.ACCENT_LIGHT);
                            } else {
                                IdeTheme.drawIcon(g, IdeTheme.Icon.CATALOG_LIST, ix, ry + 4, IdeTheme.TEXT_MUTED);
                            }
                            ix += 10;
                            String lbl = formatTargetLabel(t);
                            int col = t.sealed() ? IdeTheme.GOLD_SEAL_TEXT : (sel ? IdeTheme.TEXT_MAIN : IdeTheme.TEXT_MUTED);
                            g.drawString(font, IdeTheme.trimText(font, lbl, Math.max(10, listB.right() - ix - 2)),
                                ix, ry + 4, col, false);
                        }
                    }
                }
                IdeTheme.drawScrollbar(g, lp.right() - IdeTheme.SCROLLBAR_WIDTH, listB.y(), listB.h(),
                    targets.size(), visible, targetScroll);
            }
        }

        // 3. 绑定详情面板
        Bounds dp = detailPaneBounds(font);
        if (dp.isEmpty()) return;
        int divT = Math.min(2, IdeTheme.borderThickness());
        if (divT > 0) {
            if (isStacked()) {
                g.fill(dp.x(), dp.y(), dp.right(), dp.y() + divT, IdeTheme.BORDER);
            } else {
                g.fill(dp.x(), dp.y(), dp.x() + divT, dp.bottom(), IdeTheme.BORDER);
            }
        }

        Bounds dhb = detailHeaderBounds(font);
        IdeTheme.drawNineSlice(g, dhb, IdeTheme.NineSlice.HEADER);
        try (IdeScissor.Scope sc = IdeScissor.push(g, dhb)) {
            if (selected != null) {
                String addTxt = Component.translatable("almightly_staff.ide.imports_add_binding_short").getString();
                int addW = font.width(addTxt) + 8;
                int btnX = dhb.right() - addW - 3;
                if (!selected.sealed()) {
                    drawBtn(g, font, new Bounds(btnX, dhb.y() + 2, addW, 14), addTxt, !draftOpen, true, mouseX, mouseY);
                }
                String title = formatTargetLabel(selected);
                int maxW = Math.max(10, (selected.sealed() ? dhb.right() - 5 : btnX - 5) - (dhb.x() + 5));
                g.drawString(font, IdeTheme.trimText(font, title, maxW), dhb.x() + 5, dhb.y() + 5,
                    selected.sealed() ? IdeTheme.GOLD_SEAL_TEXT : IdeTheme.TEXT_MAIN, false);
            }
        }

        if (selected == null) return;

        // 内置小型绘制网格 + 值选择卡片
        Bounds dc = draftCardBounds(font);
        if (!dc.isEmpty() && !selected.sealed()) {
            renderDraftCard(g, font, dc, mouseX, mouseY, partialTick);
        }

        // 绑定列表：仅展示图案图形 → 绑定值
        List<ImportsNbtHelper.BindingEntry> bindings = ImportsNbtHelper.readBindings(selected.tag());
        Bounds blb = bindingListBounds(font);
        if (blb.isEmpty()) return;
        int visible = Math.max(1, blb.h() / BINDING_ROW_H);
        bindingScroll = Mth.clamp(bindingScroll, 0, Math.max(0, bindings.size() - visible));

        try (IdeScissor.Scope sc = IdeScissor.push(g, blb)) {
            if (!bindings.isEmpty()) {
                for (int vi = 0; vi < visible; vi++) {
                    int idx = vi + bindingScroll;
                    if (idx >= bindings.size()) break;
                    ImportsNbtHelper.BindingEntry entry = bindings.get(idx);
                    int ry = blb.y() + vi * BINDING_ROW_H;
                    boolean hov = mouseX >= blb.x() && mouseX < blb.right() && mouseY >= ry && mouseY < ry + BINDING_ROW_H;
                    boolean editing = draftOpen && editingBindingIndex == idx;
                    if (editing) {
                        g.fill(blb.x(), ry, blb.right(), ry + BINDING_ROW_H - 1, IdeTheme.BG_ACTIVE);
                    } else if (hov) {
                        g.fill(blb.x(), ry, blb.right(), ry + BINDING_ROW_H - 1, IdeTheme.BG_HOVER);
                    } else {
                        g.fill(blb.x(), ry, blb.right(), ry + BINDING_ROW_H - 1,
                            (idx % 2 == 0) ? IdeTheme.BG_ROW_EVEN : IdeTheme.BG_ROW_ODD);
                    }

                    int actionAreaW = selected.sealed() ? 4 : 30;
                    int contentRight = Math.max(blb.x() + 44, blb.right() - actionAreaW);

                    PatternRef rawPat = rawPatternRefFromTag(entry.patternTag());
                    if (rawPat != null) {
                        StaffHex.renderPattern(rawPat, g.pose(), blb.x() + 3, ry + 3, 18);
                    }

                    int arrowX = blb.x() + 24;
                    g.drawString(font, "→", arrowX, ry + 8, IdeTheme.TEXT_MUTED, false);

                    int valX = arrowX + 9;
                    int valCol = IotaType.getColor(entry.valueTag()) | 0xFF000000;
                    g.fill(valX, ry + 5, valX + 2, ry + BINDING_ROW_H - 5, valCol);
                    String valStr = IotaType.getDisplay(entry.valueTag()).getString();
                    if (contentRight - valX - 6 > 8) {
                        g.drawString(font, IdeTheme.trimText(font, valStr, contentRight - valX - 6),
                            valX + 5, ry + 8, IdeTheme.TEXT_MAIN, false);
                    }

                    if (!selected.sealed()) {
                        int bx = contentRight + 1;
                        drawSmallBtn(g, font, bx, ry + 5, 13, 14, "✎", editing, mouseX, mouseY);
                        drawSmallBtn(g, font, bx + 14, ry + 5, 13, 14, "×", false, mouseX, mouseY);
                    }
                }
            }
        }
        IdeTheme.drawScrollbar(g, dp.right() - IdeTheme.SCROLLBAR_WIDTH, blb.y(), blb.h(),
            bindings.size(), visible, bindingScroll);
    }

    private void renderDraftCard(GuiGraphics g, Font font, Bounds dc, int mouseX, int mouseY, float partialTick) {
        IdeTheme.drawNineSlice(g, dc, IdeTheme.NineSlice.PANEL);
        IdeTheme.drawBorder(g, dc, IdeTheme.ACCENT);

        Bounds gridB = draftGridBounds(dc);
        Bounds valB = draftValueSlotBounds(dc, gridB);
        Bounds saveB = draftSaveBtnBounds(font, dc, gridB);
        Bounds cancelB = draftCancelBtnBounds(font, dc, gridB, saveB);

        // 1. 左侧内嵌咒术网格画板
        ensureInlineGrid(gridB);
        try (IdeScissor.Scope sc = IdeScissor.push(g, gridB)) {
            g.fill(gridB.x(), gridB.y(), gridB.right(), gridB.bottom(), IdeTheme.BG_CANVAS);
            renderInlineGridDots(g, gridB);
            boolean strokeActive = inlineGrid != null && SpellcastingGuiAccess.of(inlineGrid).isStrokeActive();
            if (!strokeActive && draftPatternTag != null) {
                PatternRef rawPat = rawPatternRefFromTag(draftPatternTag);
                if (rawPat != null) {
                    int pad = Math.max(6, gridB.w() / 6);
                    StaffHex.renderPattern(rawPat, g.pose(), gridB.x() + pad, gridB.y() + pad, gridB.w() - pad * 2);
                }
            }
            if (inlineGrid != null) {
                inlineGrid.render(g, mouseX, mouseY, partialTick);
            }
        }
        boolean gridHov = gridB.contains(mouseX, mouseY) || gridMouseHeld;
        IdeTheme.drawBorder(g, gridB, gridHov ? IdeTheme.ACCENT_LIGHT : IdeTheme.BORDER);
        driveInlineGridDrag();

        // 2. 右上：值选择框（点击弹出选区 / 剪贴板 / 书页列表）
        IdeTheme.drawNineSlice(g, valB, IdeTheme.NineSlice.INPUT);
        if (valB.contains(mouseX, mouseY)) {
            IdeTheme.drawBorder(g, valB, IdeTheme.ACCENT);
        }
        try (IdeScissor.Scope sc = IdeScissor.push(g, valB.inset(3))) {
            Bounds inner = valB.inset(3);
            if (draftValueTag != null && !draftValueTag.isEmpty()) {
                int col = IotaType.getColor(draftValueTag) | 0xFF000000;
                g.fill(inner.x(), inner.y() + 1, inner.x() + 2, inner.bottom() - 1, col);
                Component disp = IotaType.getDisplay(draftValueTag);
                List<FormattedCharSequence> lines = font.split(disp, Math.max(12, inner.w() - 5));
                int y = inner.y() + 1;
                for (FormattedCharSequence line : lines) {
                    if (y + font.lineHeight > inner.bottom()) break;
                    g.drawString(font, line, inner.x() + 5, y, IdeTheme.TEXT_MAIN, false);
                    y += font.lineHeight + 1;
                }
            } else {
                IdeTheme.drawClippedString(g, font, Component.translatable("almightly_staff.ide.imports_pick_value"),
                    inner.x() + 1, inner.y() + Math.max(1, (inner.h() - font.lineHeight) / 2),
                    Math.max(8, inner.w() - 2), IdeTheme.TEXT_MUTED);
            }
        }

        // 3. 右下：确定 / 取消
        drawBtn(g, font, saveB, Component.translatable("almightly_staff.gui.confirm").getString(),
            true, draftPatternTag != null && draftValueTag != null, mouseX, mouseY);
        drawBtn(g, font, cancelB, Component.translatable("almightly_staff.gui.cancel").getString(),
            false, true, mouseX, mouseY);
    }

    private void renderInlineGridDots(GuiGraphics g, Bounds cb) {
        if (inlineGrid == null) return;
        HexCoord c0 = inlineGrid.pxToCoord(new Vec2(cb.x(), cb.y()));
        HexCoord c1 = inlineGrid.pxToCoord(new Vec2(cb.right(), cb.bottom()));
        int q0 = Math.min(c0.getQ(), c1.getQ()), q1 = Math.max(c0.getQ(), c1.getQ());
        int r0 = Math.min(c0.getR(), c1.getR()), r1 = Math.max(c0.getR(), c1.getR());
        for (int q = q0 - 1; q <= q1 + 1; q++) {
            for (int r = r0 - 1; r <= r1 + 1; r++) {
                Vec2 px = inlineGrid.coordToPx(new HexCoord(q, r));
                if (px.x >= cb.x() + 2 && px.x < cb.right() - 2 && px.y >= cb.y() + 2 && px.y < cb.bottom() - 2) {
                    int x = Math.round(px.x);
                    int y = Math.round(px.y);
                    g.fill(x, y, x + 2, y + 2, 0x44AAAAAA);
                }
            }
        }
    }

    private void driveInlineGridDrag() {
        if (!gridMouseHeld || inlineGrid == null) return;
        Minecraft mc = Minecraft.getInstance();
        var mh = mc.mouseHandler;
        var win = mc.getWindow();
        double x = mh.xpos() * win.getGuiScaledWidth() / win.getScreenWidth();
        double y = mh.ypos() * win.getGuiScaledHeight() / win.getScreenHeight();
        inlineGrid.mouseDragged(x, y, 0, 0, 0);
    }

    @Override
    public void renderOverlay(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (!bounds.contains(mouseX, mouseY)) return;
        Font font = Minecraft.getInstance().font;
        ImportsTarget selected = selectedTarget();

        for (BtnRect b : computeToolbarButtons(font, selected != null)) {
            if (b.bounds().contains(mouseX, mouseY)) {
                g.renderTooltip(font, b.tooltip(), mouseX, mouseY);
                return;
            }
        }

        if (selected == null) return;
        Bounds blb = bindingListBounds(font);
        if (!blb.contains(mouseX, mouseY)) return;

        List<ImportsNbtHelper.BindingEntry> bindings = ImportsNbtHelper.readBindings(selected.tag());
        int idx = bindingScroll + (mouseY - blb.y()) / BINDING_ROW_H;
        if (idx < 0 || idx >= bindings.size()) return;

        ImportsNbtHelper.BindingEntry entry = bindings.get(idx);
        int actionAreaW = selected.sealed() ? 4 : 30;
        int contentRight = Math.max(blb.x() + 44, blb.right() - actionAreaW);
        if (mouseX >= contentRight) return;

        if (mouseX < blb.x() + 25) {
            PatternRef rawPat = rawPatternRefFromTag(entry.patternTag());
            if (rawPat != null) {
                renderGlyphOnlyPopup(g, rawPat, mouseX, mouseY);
            }
        } else {
            g.renderComponentTooltip(font, buildValueTooltip(entry.valueTag()), mouseX, mouseY);
        }
    }

    private static void renderGlyphOnlyPopup(GuiGraphics g, PatternRef pat, int mx, int my) {
        int sw = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int sh = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        int box = 52;
        int tx = mx + 10;
        int ty = my + 10;
        if (tx + box > sw) tx = Math.max(4, mx - box - 10);
        if (ty + box > sh) ty = Math.max(4, sh - box - 6);
        PoseStack ps = g.pose();
        ps.pushPose();
        ps.translate(0.0F, 0.0F, 600.0F);
        try {
            IdeTheme.drawNineSlice(g, tx, ty, box, box, IdeTheme.NineSlice.POPUP);
            StaffHex.renderPattern(pat, ps, tx + 6, ty + 6, box - 12);
        } finally {
            ps.popPose();
        }
    }

    private List<Component> buildValueTooltip(CompoundTag valueTag) {
        List<Component> lines = new ArrayList<>();
        lines.add(IotaType.getDisplay(valueTag));
        if (ImportsNbtHelper.TYPE_LIST.equals(valueTag.getString(ImportsNbtHelper.KEY_TYPE))) {
            ListTag elems = valueTag.getList(ImportsNbtHelper.KEY_DATA, Tag.TAG_COMPOUND);
            int shown = Math.min(elems.size(), 6);
            for (int i = 0; i < shown; i++) {
                lines.add(Component.literal("  • ").append(IotaType.getDisplay(elems.getCompound(i))));
            }
            if (elems.size() > shown) {
                lines.add(Component.literal("  …(+" + (elems.size() - shown) + ")"));
            }
        }
        return lines;
    }

    // ==================== 交互 ====================

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (!bounds.contains(mx, my)) return false;
        rebuildTargets();
        Font font = Minecraft.getInstance().font;
        ImportsTarget selected = selectedTarget();

        // 1. 顶部工具栏
        Bounds tb = toolbarBounds(font);
        if (tb.contains(mx, my) && button == 0) {
            for (BtnRect b : computeToolbarButtons(font, selected != null)) {
                if (b.enabled() && b.bounds().contains(mx, my)) {
                    switch (b.id()) {
                        case "new_page" -> createNewStandalonePage(null);
                        case "insert_empty" -> insertEmptyAtCursor();
                        case "insert" -> { if (selected != null) insertImportsTagToCursor(selected.tag()); }
                    }
                    return true;
                }
            }
            return true;
        }

        // 2. 刻印集列表
        Bounds lp = listPaneBounds(font);
        if (lp.contains(mx, my)) {
            Bounds listB = lp.inset(2, SUBHEADER_H + 2, IdeTheme.SCROLLBAR_WIDTH + 2, 2);
            if (listB.contains(mx, my)) {
                int idx = targetScroll + (int) ((my - listB.y()) / TARGET_ROW_H);
                if (idx >= 0 && idx < targets.size()) {
                    ImportsTarget clicked = targets.get(idx);
                    selectedTargetKey = clicked.key();
                    bindingScroll = 0;
                    cancelDraft();
                    if (button == 0) {
                        long now = System.currentTimeMillis();
                        if (clicked.key().equals(lastTargetClickKey) && now - lastTargetClickMs <= DOUBLE_CLICK_MS) {
                            insertImportsTagToCursor(clicked.tag());
                            lastTargetClickKey = "";
                        } else {
                            lastTargetClickKey = clicked.key();
                            lastTargetClickMs = now;
                        }
                    } else if (button == 1) {
                        openTargetContextMenu((int) mx, (int) my, clicked);
                    }
                }
            }
            return true;
        }

        if (selected == null) return true;

        // 3. 详情区头栏：[+ 绑定]
        Bounds dhb = detailHeaderBounds(font);
        if (dhb.contains(mx, my) && button == 0 && !selected.sealed()) {
            String addTxt = Component.translatable("almightly_staff.ide.imports_add_binding_short").getString();
            int addW = font.width(addTxt) + 8;
            int btnX = dhb.right() - addW - 3;
            if (mx >= btnX && mx < btnX + addW && my >= dhb.y() + 2 && my < dhb.y() + 16) {
                if (draftOpen && editingBindingIndex < 0) {
                    cancelDraft();
                } else {
                    beginAddBinding();
                }
            }
            return true;
        }

        // 4. 添加/编辑绑定卡片
        Bounds dc = draftCardBounds(font);
        if (!dc.isEmpty() && !selected.sealed() && dc.contains(mx, my)) {
            Bounds gridB = draftGridBounds(dc);
            if (gridB.contains(mx, my)) {
                ensureInlineGrid(gridB);
                if (button == 0 && inlineGrid != null) {
                    gridMouseHeld = true;
                    inlineGrid.mouseClicked(mx, my, button);
                } else if (button == 1) {
                    draftPatternTag = null;
                    if (inlineGrid != null) {
                        SpellcastingGuiAccess.of(inlineGrid).cancelStroke();
                        SpellcastingGuiAccess.of(inlineGrid).clearPatterns();
                    }
                }
                return true;
            }
            if (button == 0) {
                Bounds valB = draftValueSlotBounds(dc, gridB);
                if (valB.contains(mx, my)) {
                    openValuePickerMenu((int) mx, (int) my, val -> draftValueTag = val);
                    return true;
                }
                Bounds saveB = draftSaveBtnBounds(font, dc, gridB);
                if (saveB.contains(mx, my) && draftPatternTag != null && draftValueTag != null) {
                    commitDraft();
                    return true;
                }
                Bounds cancelB = draftCancelBtnBounds(font, dc, gridB, saveB);
                if (cancelB.contains(mx, my)) {
                    cancelDraft();
                    return true;
                }
            }
            return true;
        }

        // 5. 绑定列表
        Bounds blb = bindingListBounds(font);
        if (blb.contains(mx, my)) {
            List<ImportsNbtHelper.BindingEntry> bindings = ImportsNbtHelper.readBindings(selected.tag());
            int idx = bindingScroll + (int) ((my - blb.y()) / BINDING_ROW_H);
            if (idx >= 0 && idx < bindings.size()) {
                ImportsNbtHelper.BindingEntry entry = bindings.get(idx);
                int actionAreaW = selected.sealed() ? 4 : 30;
                int contentRight = Math.max(blb.x() + 44, blb.right() - actionAreaW);
                if (button == 0 && !selected.sealed() && mx >= contentRight) {
                    int bx = contentRight + 1;
                    if (mx >= bx && mx < bx + 13) {
                        beginEditBinding(idx, entry);
                        return true;
                    }
                    if (mx >= bx + 14 && mx < bx + 27) {
                        applyImportsUpdate(selected, ImportsNbtHelper.removeBinding(selected.tag(), idx));
                        if (draftOpen && editingBindingIndex == idx) cancelDraft();
                        return true;
                    }
                } else if (button == 1) {
                    openBindingContextMenu((int) mx, (int) my, selected, idx, entry);
                    return true;
                }
            }
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == 0 && gridMouseHeld && inlineGrid != null) {
            inlineGrid.mouseDragged(mx, my, button, dx, dy);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == 0 && gridMouseHeld) {
            gridMouseHeld = false;
            if (inlineGrid != null) {
                inlineGrid.mouseReleased(mx, my, button);
            }
            return true;
        }
        return false;
    }

    @Override
    public void mouseMoved(double mx, double my) {
        if (draftOpen && inlineGrid != null) {
            Bounds dc = draftCardBounds(Minecraft.getInstance().font);
            if (!dc.isEmpty() && draftGridBounds(dc).contains(mx, my)) {
                inlineGrid.mouseMoved(mx, my);
            }
        }
    }

    private void openValuePickerMenu(int mx, int my, Consumer<CompoundTag> onPicked) {
        List<ContextMenuOverlay.MenuItem> items = new ArrayList<>();
        List<CompoundTag> sel = callbacks.getSelectedIotas();
        if (sel != null && !sel.isEmpty()) {
            List<CompoundTag> capturedSel = sel;
            items.add(new ContextMenuOverlay.MenuItem(
                Component.translatable("almightly_staff.ide.imports_src_selection"),
                true,
                () -> onPicked.accept(ImportsNbtHelper.wrapAsValueTag(capturedSel, StaffPages.emptyContent()))
            ));
        }
        List<CompoundTag> clip = callbacks.getClipboardIotas();
        if (clip != null && !clip.isEmpty()) {
            List<CompoundTag> capturedClip = clip;
            items.add(new ContextMenuOverlay.MenuItem(
                Component.translatable("almightly_staff.ide.imports_src_clipboard"),
                true,
                () -> onPicked.accept(ImportsNbtHelper.wrapAsValueTag(capturedClip, StaffPages.emptyContent()))
            ));
        }
        for (SpellDocument doc : session.documents()) {
            String lbl = doc.name().isEmpty()
                ? Component.translatable("almightly_staff.gui.page_label", doc.pageIndex()).getString()
                : "#" + doc.pageIndex() + " " + doc.name();
            SpellDocument captured = doc;
            items.add(new ContextMenuOverlay.MenuItem(Component.literal(lbl), true, () -> {
                CompoundTag val = captured.isRawSingleIota() && captured.size() == 1
                    ? captured.iotasView().get(0).copy()
                    : StaffPages.listTagOf(captured.iotasView(), StaffPages.emptyContent());
                onPicked.accept(val);
            }));
        }
        if (items.isEmpty()) {
            session.toast().showError(Component.translatable("almightly_staff.gui.no_page").getString());
            return;
        }
        callbacks.openContextMenu(mx, my, items);
    }

    private void openTargetContextMenu(int mx, int my, ImportsTarget target) {
        List<ContextMenuOverlay.MenuItem> items = List.of(
            new ContextMenuOverlay.MenuItem(Component.translatable("almightly_staff.ide.imports_insert"),
                true, () -> insertImportsTagToCursor(target.tag())),
            new ContextMenuOverlay.MenuItem(Component.translatable("almightly_staff.ide.imports_copy_clip"),
                true, () -> {
                    session.setClipboard(List.of(target.tag().copy()));
                    session.toast().show(Component.translatable("almightly_staff.ide.copied_clipboard").getString());
                }),
            new ContextMenuOverlay.MenuItem(Component.translatable("almightly_staff.ide.imports_save_as_page"),
                true, () -> createNewStandalonePage(target.tag())),
            new ContextMenuOverlay.MenuItem(Component.translatable("almightly_staff.ide.imports_jump_page"),
                true, () -> callbacks.onOpenSpellPage(target.pageIndex()))
        );
        callbacks.openContextMenu(mx, my, items);
    }

    private void openBindingContextMenu(int mx, int my, ImportsTarget target, int idx, ImportsNbtHelper.BindingEntry entry) {
        boolean editable = !target.sealed();
        List<ContextMenuOverlay.MenuItem> items = List.of(
            new ContextMenuOverlay.MenuItem(Component.translatable("almightly_staff.ide.imports_edit_binding"),
                editable, () -> beginEditBinding(idx, entry)),
            new ContextMenuOverlay.MenuItem(Component.translatable("almightly_staff.ide.imports_replace_value"),
                editable, () -> openValuePickerMenu(mx, my, val ->
                    applyImportsUpdate(target, ImportsNbtHelper.replaceBindingAt(target.tag(), idx, entry.patternTag(), val)))),
            new ContextMenuOverlay.MenuItem(Component.translatable("almightly_staff.ide.imports_copy_value"),
                true, () -> {
                    session.setClipboard(List.of(entry.valueTag().copy()));
                    session.toast().show(Component.translatable("almightly_staff.ide.copied_clipboard").getString());
                }),
            new ContextMenuOverlay.MenuItem(Component.translatable("almightly_staff.ide.imports_insert_value"),
                true, () -> callbacks.onInsertTagsAtCursor(List.of(entry.valueTag().copy()), "imports")),
            new ContextMenuOverlay.MenuItem(Component.translatable("almightly_staff.gui.remove"),
                editable, () -> {
                    applyImportsUpdate(target, ImportsNbtHelper.removeBinding(target.tag(), idx));
                    if (draftOpen && editingBindingIndex == idx) cancelDraft();
                })
        );
        callbacks.openContextMenu(mx, my, items);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double delta) {
        if (!bounds.contains(mx, my)) return false;
        Font font = Minecraft.getInstance().font;
        Bounds dc = draftCardBounds(font);
        if (!dc.isEmpty() && draftGridBounds(dc).contains(mx, my)) {
            inlineHexSize = Mth.clamp(inlineHexSize + (float) Math.signum(delta) * 1.5f, 8.0f, 24.0f);
            if (inlineGrid != null) {
                Bounds gb = draftGridBounds(dc);
                SpellcastingGuiAccess.of(inlineGrid).setViewport(
                    inlineHexSize,
                    new Vec2(gb.x() + gb.w() / 2.0f, gb.y() + gb.h() / 2.0f)
                );
            }
            return true;
        }
        int step = -(int) Math.signum(delta);
        Bounds lp = listPaneBounds(font);
        if (lp.contains(mx, my)) {
            int visible = Math.max(1, (lp.h() - SUBHEADER_H - 4) / TARGET_ROW_H);
            targetScroll = Mth.clamp(targetScroll + step, 0, Math.max(0, targets.size() - visible));
            return true;
        }
        ImportsTarget selected = selectedTarget();
        Bounds blb = bindingListBounds(font);
        if (selected != null && blb.contains(mx, my)) {
            int total = ImportsNbtHelper.bindingCount(selected.tag());
            int visible = Math.max(1, blb.h() / BINDING_ROW_H);
            bindingScroll = Mth.clamp(bindingScroll + step, 0, Math.max(0, total - visible));
            return true;
        }
        return false;
    }

    // ==================== 辅助方法 ====================

    private String formatTargetLabel(ImportsTarget t) {
        String base = t.pageName().isEmpty()
            ? Component.translatable("almightly_staff.gui.page_label", t.pageIndex()).getString()
            : "#" + t.pageIndex() + " " + t.pageName();
        if (t.standalonePage()) {
            return base + " (" + t.bindingCount() + ")";
        }
        return base + " · #" + (t.slotIndex() + 1) + " (" + t.bindingCount() + ")";
    }

    @Nullable
    private static PatternRef rawPatternRefFromTag(@Nullable CompoundTag patTag) {
        if (patTag == null || IotaType.getTypeFromTag(patTag) != HexIotaTypes.PATTERN) return null;
        try {
            Iota iota = IotaType.deserialize(patTag, null);
            if (iota instanceof PatternIota pi) {
                HexPattern p = pi.getPattern();
                return new PatternRef("", p.getStartDir().name(), p.anglesSignature());
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static void drawBtn(GuiGraphics g, Font font, Bounds b,
                                String txt, boolean primary, boolean enabled, int mx, int my) {
        boolean hov = enabled && b.contains(mx, my);
        IdeTheme.NineSlice st = !enabled ? IdeTheme.NineSlice.BTN_DISABLED
            : (primary ? IdeTheme.NineSlice.BTN_ACTIVE
            : (hov ? IdeTheme.NineSlice.BTN_HOVER : IdeTheme.NineSlice.BTN_NORMAL));
        IdeTheme.drawNineSlice(g, b, st);
        g.drawCenteredString(font, txt, b.x() + b.w() / 2, b.y() + Math.max(2, (b.h() - font.lineHeight) / 2),
            enabled ? IdeTheme.TEXT_MAIN : IdeTheme.TEXT_DISABLED);
    }

    private static void drawSmallBtn(GuiGraphics g, Font font, int x, int y, int w, int h,
                                     String txt, boolean active, int mx, int my) {
        boolean hov = mx >= x && mx < x + w && my >= y && my < y + h;
        IdeTheme.NineSlice st = active ? IdeTheme.NineSlice.BTN_ACTIVE
            : (hov ? IdeTheme.NineSlice.BTN_HOVER : IdeTheme.NineSlice.BTN_NORMAL);
        IdeTheme.drawNineSlice(g, x, y, w, h, st);
        g.drawCenteredString(font, txt, x + w / 2, y + 3, IdeTheme.TEXT_MAIN);
    }
}
