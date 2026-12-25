package cn.xm1221.AlmightlyStaff.gui.ide.editor;

import cn.xm1221.AlmightlyStaff.gui.StaffBookData;
import cn.xm1221.AlmightlyStaff.gui.ide.core.IdeTheme;
import cn.xm1221.AlmightlyStaff.spell.PatternRef;
import cn.xm1221.AlmightlyStaff.spell.StaffHex;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/**
 * 复用的 ASCode 图案详情浮窗：展示放大图案预览、本地化名称、手册栈签名（in -> out）与手册正文介绍。
 * 图案目录与书页 Iota 视图共用同一视觉样式与数据来源（{@link StaffBookData}）。
 */
public final class PatternTooltipRenderer {
    private static final int PREVIEW_SIZE = 36;
    private static final int LINE_H = 10;
    private static final int PAD = 6;

    private PatternTooltipRenderer() {
    }

    public static void render(GuiGraphics g, Font font, PatternRef pattern,
                              Component displayName, boolean highlightPerWorld,
                              int mx, int my) {
        String id = pattern.actionId();
        boolean hasSig = !pattern.signature().isBlank();
        StaffBookData.Entry book = (!id.isEmpty() && hasSig) ? StaffBookData.get(id) : null;
        String summary = book != null ? book.args() : "";
        String desc = "";
        if (book != null && !"hexcasting:number".equals(id)) {
            desc = StaffBookData.description(id);
        }
        List<String> metaFallback = new ArrayList<>();
        if (desc.isEmpty() && hasSig && !"hexcasting:number".equals(id)) {
            metaFallback.add(Component.translatable("almightly_staff.gui.start_direction", pattern.startDirection()).getString());
            metaFallback.add(Component.translatable("almightly_staff.gui.signature", pattern.signature()).getString());
        } else if ("hexcasting:number".equals(id) && hasSig) {
            metaFallback.add(Component.translatable("almightly_staff.gui.signature", pattern.signature()).getString());
        }

        int sw = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int sh = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        int tooltipW = Math.min(220, Math.max(140, sw - 16));
        int leftInset = hasSig ? PREVIEW_SIZE + 12 : PAD;
        int maxAllowedH = Math.max(PREVIEW_SIZE + 14, sh - 12);

        List<FormattedCharSequence> nameLines;
        List<FormattedCharSequence> sumLines;
        List<FormattedCharSequence> bodyLines;
        int tooltipH;
        // 文本过长时先适度加宽，减少矮窗口或高 GUI Scale 下的裁切
        while (true) {
            int textW = Math.max(40, tooltipW - leftInset - PAD);
            nameLines = font.split(displayName, textW);
            sumLines = summary.isEmpty() ? List.of() : splitLines(font, summary, textW);
            bodyLines = !desc.isEmpty()
                ? splitLines(font, desc, textW)
                : splitLines(font, String.join("\n", metaFallback), textW);
            int totalLines = nameLines.size() + sumLines.size() + bodyLines.size();
            tooltipH = Math.max(hasSig ? PREVIEW_SIZE + 14 : 20, PAD * 2 + totalLines * LINE_H);
            if (tooltipH <= maxAllowedH || tooltipW >= sw - 16) {
                break;
            }
            tooltipW = Math.min(sw - 16, tooltipW + 60);
        }

        int visibleH = Math.min(tooltipH, maxAllowedH);
        int maxLines = Math.max(1, (visibleH - PAD * 2) / LINE_H);

        int tx = mx + 12;
        int ty = my + 12;
        if (tx + tooltipW > sw) tx = Math.max(4, mx - tooltipW - 12);
        if (ty + visibleH > sh) ty = Math.max(4, sh - visibleH - 6);

        PoseStack ps = g.pose();
        ps.pushPose();
        ps.translate(0.0F, 0.0F, 600.0F);
        try {
            IdeTheme.drawNineSlice(g, tx, ty, tooltipW, visibleH, IdeTheme.NineSlice.POPUP);
            if (hasSig) {
                StaffHex.renderPattern(pattern, ps, tx + PAD, ty + PAD, PREVIEW_SIZE);
            }
            int textX = tx + leftInset;
            int textY = ty + PAD;
            int drawn = 0;
            int titleCol = highlightPerWorld ? IdeTheme.GOLD_SEAL_TEXT : IdeTheme.TEXT_MAIN;
            drawn = drawLines(g, font, nameLines, textX, textY, titleCol, drawn, maxLines);
            textY = ty + PAD + drawn * LINE_H;
            drawn = drawLines(g, font, sumLines, textX, textY, IdeTheme.ACCENT_LIGHT, drawn, maxLines);
            textY = ty + PAD + drawn * LINE_H;
            drawLines(g, font, bodyLines, textX, textY, IdeTheme.TEXT_MUTED, drawn, maxLines);
        } finally {
            ps.popPose();
        }
    }

    private static List<FormattedCharSequence> splitLines(Font font, String text, int maxWidth) {
        if (text == null || text.isEmpty()) return List.of();
        List<FormattedCharSequence> out = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (line.isEmpty()) continue;
            out.addAll(font.split(Component.literal(line), maxWidth));
        }
        return out;
    }

    private static int drawLines(GuiGraphics g, Font font, List<FormattedCharSequence> lines,
                                 int x, int y, int color, int drawn, int maxLines) {
        int cy = y;
        for (int i = 0; i < lines.size(); i++) {
            if (drawn >= maxLines) break;
            if (drawn == maxLines - 1 && i < lines.size() - 1) {
                g.drawString(font, "...", x, cy, color, false);
                return drawn + 1;
            }
            g.drawString(font, lines.get(i), x, cy, color, false);
            cy += LINE_H;
            drawn++;
        }
        return drawn;
    }
}
