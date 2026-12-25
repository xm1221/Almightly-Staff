package cn.xm1221.AlmightlyStaff.spell;

import at.petrak.hexcasting.api.casting.ActionRegistryEntry;
import at.petrak.hexcasting.api.casting.iota.PatternIota;
import at.petrak.hexcasting.api.casting.math.HexDir;
import at.petrak.hexcasting.api.casting.math.HexPattern;
import at.petrak.hexcasting.client.render.PatternColors;
import at.petrak.hexcasting.client.render.PatternRenderer;
import at.petrak.hexcasting.client.render.WorldlyPatternRenderHelpers;
import at.petrak.hexcasting.xplat.IXplatAbstractions;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jetbrains.annotations.Nullable;

/**
 * Hex Casting 桥接：图案目录加载 + 图案渲染 + PatternRef 转换。
 * 本项目直接依赖 Hex Casting，因此使用直接 API（非反射）。
 */
public final class StaffHex {
    private static final ResourceLocation PER_WORLD_TAG = new ResourceLocation("hexcasting", "per_world_pattern");
    private static final String[] DIRECTION_NAMES = {
        "NORTH_EAST", "EAST", "SOUTH_EAST", "SOUTH_WEST", "WEST", "NORTH_WEST"
    };

    /** per-world（卓越法术）动作ID集合，首次 loadCatalog 时缓存。 */
    private static Set<String> perWorldActionIds;

    private StaffHex() {
    }

    public static Registry<ActionRegistryEntry> actionRegistry() {
        return IXplatAbstractions.INSTANCE.getActionRegistry();
    }

    /** 该动作是否为 per-world 卓越法术（签名按世界生成，需学习后绘制）。 */
    public static boolean isPerWorldAction(String actionId) {
        if (perWorldActionIds == null) loadCatalog();
        return perWorldActionIds != null && perWorldActionIds.contains(actionId);
    }

    /** 加载全部动作图案目录（含元图案与 per-world 占位）。 */
    public static List<PatternCatalogEntry> loadCatalog() {
        Registry<ActionRegistryEntry> registry = actionRegistry();
        List<PatternCatalogEntry> output = new ArrayList<>();
        Set<String> worldIds = new HashSet<>();
        for (ActionRegistryEntry entry : registry) {
            try {
                ResourceLocation id = registry.getKey(entry);
                if (id == null) continue;
                HexPattern proto = entry.prototype();
                String direction = proto.getStartDir().name();
                String signature = proto.anglesSignature();
                PatternRef ref = new PatternRef(id.toString(), direction, signature);
                if (registry.getHolderOrThrow(registry.getResourceKey(entry).orElseThrow())
                    .is(TagKey.create(registry.key(), PER_WORLD_TAG))) {
                    worldIds.add(id.toString());
                    // per-world：无固定签名（枚举已移除，仅作目录占位）
                    output.add(new PatternCatalogEntry(
                        new PatternRef(id.toString(), "EAST", ""),
                        Component.translatable("hexcasting.action." + id),
                        PatternCatalogEntry.Kind.PER_WORLD));
                    continue;
                }
                if (isMeta(ref)) {
                    output.add(new PatternCatalogEntry(ref, metaDisplayName(id.toString()), PatternCatalogEntry.Kind.META));
                } else {
                    output.add(new PatternCatalogEntry(ref, Component.translatable("hexcasting.action." + id)));
                }
            } catch (Exception ignored) { } // 单个条目异常跳过，不阻塞整个目录
        }
        perWorldActionIds = worldIds;
        // 补全内置元图案
        for (MetaPattern meta : META_PATTERNS) {
            boolean present = false;
            for (PatternCatalogEntry e : output) {
                if (e.pattern().actionId().equals(meta.actionId)) { present = true; break; }
            }
            if (!present) {
                PatternRef ref = new PatternRef(meta.actionId, meta.dir, meta.signature);
                output.add(new PatternCatalogEntry(ref, metaDisplayName(meta.actionId),
                    PatternCatalogEntry.Kind.META));
            }
        }
        return output;
    }

    /** 把 HexPattern 解析为 PatternRef（尽量匹配注册表动作ID）。 */
    public static PatternRef refFor(HexPattern pattern) {
        String dir = pattern.getStartDir().name();
        String sig = pattern.anglesSignature();
        for (ActionRegistryEntry entry : actionRegistry()) {
            HexPattern proto = entry.prototype();
            if (proto.getStartDir() == pattern.getStartDir()
                && proto.anglesSignature().equals(sig)) {
                ResourceLocation id = actionRegistry().getKey(entry);
                if (id != null) return new PatternRef(id.toString(), dir, sig);
            }
        }
        return new PatternRef("", dir, sig);
    }

    /**
     * 仅用于展示/查询手册的图案解析：保留实际绘制的起始方向与签名，按以下优先级解析 actionId：
     * 1) 非 per-world 注册动作（先精确方向+签名，再忽略起始方向按角度签名匹配）
     * 2) 服务端按当前世界 {@code ScrungledPatternsSave} 解析出的正确笔顺卓越法术映射（sig -> actionId）
     * 3) 目录中已有固定签名的条目（涵盖已学习的 per-world 卓越法术）
     * 4) SpecialHandler（簿记员之策略、数字字面量及附属扩展）
     * 5) 内置元图案（escape/open_paren/close_paren/undo）
     */
    public static PatternRef resolveForDisplay(HexPattern pattern, @Nullable Collection<PatternCatalogEntry> catalog) {
        return resolveForDisplay(pattern, catalog, null);
    }

    public static PatternRef resolveForDisplay(HexPattern pattern,
                                               @Nullable Collection<PatternCatalogEntry> catalog,
                                               @Nullable Map<String, String> resolvedPerWorldBySig) {
        String dir = pattern.getStartDir().name();
        String sig = pattern.anglesSignature();
        Registry<ActionRegistryEntry> registry = actionRegistry();
        String fallbackId = null;
        for (ActionRegistryEntry entry : registry) {
            try {
                var rkOpt = registry.getResourceKey(entry);
                if (rkOpt.isEmpty()) continue;
                var rk = rkOpt.get();
                if (registry.getHolderOrThrow(rk).is(TagKey.create(registry.key(), PER_WORLD_TAG))) continue;
                HexPattern proto = entry.prototype();
                if (!proto.anglesSignature().equals(sig)) continue;
                ResourceLocation id = registry.getKey(entry);
                if (id == null) continue;
                if (proto.getStartDir() == pattern.getStartDir()) {
                    return new PatternRef(id.toString(), dir, sig);
                }
                if (fallbackId == null) fallbackId = id.toString();
            } catch (Exception ignored) { }
        }
        if (fallbackId != null) return new PatternRef(fallbackId, dir, sig);

        if (resolvedPerWorldBySig != null) {
            String worldActionId = resolvedPerWorldBySig.get(sig);
            if (worldActionId != null && !worldActionId.isEmpty()) {
                return new PatternRef(worldActionId, dir, sig);
            }
        }

        if (catalog != null) {
            for (PatternCatalogEntry entry : catalog) {
                PatternRef ref = entry.pattern();
                if (!ref.signature().isBlank() && ref.signature().equals(sig) && !ref.actionId().isEmpty()) {
                    return new PatternRef(ref.actionId(), dir, sig);
                }
            }
        }

        try {
            var shReg = IXplatAbstractions.INSTANCE.getSpecialHandlerRegistry();
            for (var key : shReg.registryKeySet()) {
                var factory = shReg.get(key);
                if (factory == null) continue;
                try {
                    if (factory.tryMatch(pattern, null) != null) {
                        return new PatternRef(key.location().toString(), dir, sig);
                    }
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }

        if (isNumberLiteralSignature(sig)) {
            return new PatternRef("hexcasting:number", dir, sig);
        }

        for (MetaPattern meta : META_PATTERNS) {
            if (meta.signature.equals(sig)) {
                return new PatternRef(meta.actionId, dir, sig);
            }
        }
        return new PatternRef("", dir, sig);
    }

    public static boolean isNumberLiteralSignature(@Nullable String sig) {
        if (sig == null || !(sig.startsWith("aqaa") || sig.startsWith("dedd"))) return false;
        for (int i = 4; i < sig.length(); i++) {
            switch (sig.charAt(i)) {
                case 'w', 'q', 'e', 'a', 'd', 's' -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    /** 把 PatternRef 还原为 HexPattern。 */
    public static HexPattern patternFor(PatternRef ref) {
        HexDir dir = dirFor(ref.startDirection());
        return HexPattern.fromAnglesUnchecked(ref.signature(), dir);
    }

    /** 渲染图案（卷轴可读样式）。返回是否成功。 */
    public static boolean renderPattern(PatternRef ref, PoseStack ps, int x, int y, int size) {
        try {
            HexPattern pattern = patternFor(ref);
            PatternColors colors = PatternColors.READABLE_SCROLL_COLORS;
            ps.pushPose();
            try {
                ps.translate(x, y, 100.0F);
                ps.scale(size, size, 1.0F);
                PatternRenderer.renderPattern(pattern, ps, WorldlyPatternRenderHelpers.READABLE_SCROLL_SETTINGS,
                    colors, 0.0D, 512);
            } finally {
                ps.popPose();
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 内联图案文本（用于 tooltip）。 */
    public static Component inlinePatternText(PatternRef ref) {
        try {
            return PatternIota.display(patternFor(ref));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 已注册图案的本地化显示名；未知/无名称键的返回 null（调用方回退 IotaType.getDisplay）。 */
    private static final Map<String, Component> PATTERN_NAME_CACHE = new HashMap<>();

    public static Component patternDisplayName(PatternRef ref) {
        String cacheKey = (ref.actionId() == null ? "" : ref.actionId()) + "|"
            + (ref.signature() == null ? "" : ref.signature());
        Component cached = PATTERN_NAME_CACHE.get(cacheKey);
        if (cached != null) return cached;
        HexPattern pattern = patternFor(ref);
        // 1) 数字字面量图案：按形状确定性解析（与 hexmod SpecialHandlerNumberLiteral 同款算法，
        //    不依赖 env/注册表，客户端可靠）。数字不占用动作注册表 id，所以必须走形状匹配。
        try {
            Component num = numberLiteralName(pattern);
            if (num != null) {
                PATTERN_NAME_CACHE.put(cacheKey, num);
                return num;
            }
        } catch (Exception ignored) { }
        // 2) 其它 special handler（面具等，按形状匹配兜底）
        try {
            var registry = IXplatAbstractions.INSTANCE.getSpecialHandlerRegistry();
            for (var key : registry.registryKeySet()) {
                var factory = registry.get(key);
                if (factory == null) continue;
                try {
                    var handler = factory.tryMatch(pattern, null);
                    if (handler != null) {
                        Component name = handler.getName();
                        PATTERN_NAME_CACHE.put(cacheKey, name);
                        return name;
                    }
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        String id = ref.actionId();
        if (id == null || id.isEmpty()) return null;
        // 3) 元图案（escape/undo/括号）：用本项目自定义译名
        String metaKey = metaKey(id);
        if (metaKey != null && net.minecraft.locale.Language.getInstance().has(metaKey)) {
            Component name = Component.translatable(metaKey);
            PATTERN_NAME_CACHE.put(cacheKey, name);
            return name;
        }
        // 4) 普通注册动作官方 i18n 键
        String actKey = "hexcasting.action." + id;
        if (net.minecraft.locale.Language.getInstance().has(actKey)) {
            Component name = Component.translatable(actKey);
            PATTERN_NAME_CACHE.put(cacheKey, name);
            return name;
        }
        return null;
    }

    /** 数字之精思（数字字面量）图案的显示名。算法照搬 hexmod SpecialHandlerNumberLiteral：
     *  签名以 aqaa（正）或 dedd（负）开头，后续 w+1 q+5 e+10 a*2 d/2 s 跳过；返回 null 表示非数字图案。 */
    private static Component numberLiteralName(HexPattern pat) {
        String sig = pat.anglesSignature();
        if (sig == null || !(sig.startsWith("aqaa") || sig.startsWith("dedd"))) return null;
        boolean negate = sig.startsWith("dedd");
        double acc = 0.0;
        for (int i = 4; i < sig.length(); i++) {
            switch (sig.charAt(i)) {
                case 'w' -> acc += 1;
                case 'q' -> acc += 5;
                case 'e' -> acc += 10;
                case 'a' -> acc *= 2;
                case 'd' -> acc /= 2;
                case 's' -> { }
                default -> { return null; }
            }
        }
        if (negate) acc = -acc;
        String fmt = acc == Math.rint(acc) ? String.valueOf((long) acc) : String.valueOf(acc);
        return Component.translatable("hexcasting.special.hexcasting:number", fmt)
            .withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE);
    }

    private static String metaKey(String actionId) {
        return switch (actionId) {
            case "hexcasting:escape" -> "almightly_staff.meta.escape";
            case "hexcasting:open_paren" -> "almightly_staff.meta.open_paren";
            case "hexcasting:close_paren" -> "almightly_staff.meta.close_paren";
            case "hexcasting:undo" -> "almightly_staff.meta.undo";
            default -> null;
        };
    }

    private static boolean isMeta(PatternRef ref) {
        for (MetaPattern meta : META_PATTERNS) {
            if (meta.actionId.equals(ref.actionId())) return true;
        }
        return false;
    }

    private static Component metaDisplayName(String actionId) {
        return switch (actionId) {
            case "hexcasting:escape" -> Component.translatable("almightly_staff.meta.escape");
            case "hexcasting:open_paren" -> Component.translatable("almightly_staff.meta.open_paren");
            case "hexcasting:close_paren" -> Component.translatable("almightly_staff.meta.close_paren");
            case "hexcasting:undo" -> Component.translatable("almightly_staff.meta.undo");
            default -> Component.literal(actionId);
        };
    }

    private static HexDir dirFor(String name) {
        for (HexDir dir : HexDir.values()) {
            if (dir.name().equals(name.toUpperCase(Locale.ROOT))) return dir;
        }
        return HexDir.EAST;
    }

    public static String directionName(HexDir dir) {
        return DIRECTION_NAMES[dir.ordinal() % 6];
    }

    private record MetaPattern(String actionId, String dir, String signature) {
    }

    private static final MetaPattern[] META_PATTERNS = {
        new MetaPattern("hexcasting:escape", "WEST", "qqqaw"),
        new MetaPattern("hexcasting:open_paren", "WEST", "qqq"),
        new MetaPattern("hexcasting:close_paren", "EAST", "eee"),
        new MetaPattern("hexcasting:undo", "EAST", "eeedw")
    };
}
