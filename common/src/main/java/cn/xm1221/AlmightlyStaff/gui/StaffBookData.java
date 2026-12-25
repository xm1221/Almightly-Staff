package cn.xm1221.AlmightlyStaff.gui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 读取 Hex Casting 及附属的 Patchouli 手册 JSON（参考 hexcessible 的 BookEntries），
 * 建立 op_id → {描述翻译键, 输入, 输出} 映射，用于图案目录与 ASCode Iota 悬停详情。
 * 直接从资源管理器读书 JSON，比猜测 `hexcasting.page.<章节>.<动作>` 翻译键可靠得多
 * （有的动作页面不在固定章节下，猜键会漏）。
 */
public final class StaffBookData {
    private static final Map<String, Entry> ENTRIES = new HashMap<>();
    private static final Pattern VECTOR_AXIS_CONST = Pattern.compile("^hexcasting:const/vec/[pn]([xyz])$");
    private static final Pattern PARAGRAPH_MACROS = Pattern.compile("\\$\\((?:br2|p)\\)");
    private static final Pattern LIST_ITEM_MACRO = Pattern.compile("\\$\\(li\\)");
    private static final Pattern LINE_BREAK_MACRO = Pattern.compile("\\$\\(br\\)");
    private static final Pattern OTHER_MACROS = Pattern.compile("\\$\\([^)]*\\)|/\\$");
    private static final Pattern UNDERSCORE_SPACE = Pattern.compile("[\\s^]_");
    private static final Pattern MULTI_SPACE = Pattern.compile(" {2,}");
    @Nullable
    private static String loadedLang = null;

    public record Entry(String descKey, String input, String output) {
        /** 栈变化摘要：in -> out（照 hexcessible 的 getArgs）。 */
        public String args() {
            String in = input == null ? "" : input.strip();
            String out = output == null ? "" : output.strip();
            if (in.isEmpty() && out.isEmpty()) return "";
            return (in + " -> " + out).strip();
        }
    }

    private StaffBookData() { }

    /** 惰性加载：当前语言 + en_us 兜底；语言切换时自动重新扫描。 */
    public static void loadIfNeeded() {
        try {
            String lang = Minecraft.getInstance().getLanguageManager().getSelected();
            if (lang.equals(loadedLang)) return;
            loadedLang = lang;
            ENTRIES.clear();
            var rm = Minecraft.getInstance().getResourceManager();
            scan(rm, lang);
            if (!"en_us".equals(lang)) scan(rm, "en_us");
        } catch (Exception ignored) { }
    }

    private static void scan(net.minecraft.server.packs.resources.ResourceManager rm, String lang) {
        // 扫【所有 mod】的 patchouli 书（hexcasting / hexal / hexical / ...），
        // 同时收录 hexcasting:pattern 与 hexcasting:manual_pattern（覆盖 mask/number/const/vec 等）；
        // descKey 是翻译键，显示时才解析语言，所以跨书去重取第一个即可。
        String marker = "/" + lang + "/entries/";
        for (Map.Entry<ResourceLocation, net.minecraft.server.packs.resources.Resource> e :
            rm.listResources("patchouli_books", p -> {
                String path = p.getPath();
                return path.endsWith(".json") && path.contains(marker);
            }).entrySet()) {
            try (var in = e.getValue().open()) {
                JsonObject root = JsonParser.parseReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                JsonArray pages = root.getAsJsonArray("pages");
                if (pages == null) continue;
                for (JsonElement pe : pages) {
                    if (!(pe instanceof JsonObject po)) continue;
                    String type = getStr(po, "type");
                    if (!"hexcasting:pattern".equals(type) && !"hexcasting:manual_pattern".equals(type)) continue;
                    String opId = getStr(po, "op_id");
                    if (opId.isEmpty() || ENTRIES.containsKey(opId)) continue;
                    ENTRIES.put(opId, new Entry(getStr(po, "text"),
                        getStr(po, "input"), getStr(po, "output")));
                }
            } catch (Exception ignored) { }
        }
    }

    private static String getStr(JsonObject o, String key) {
        try { return o.has(key) ? o.get(key).getAsString() : ""; } catch (Exception e) { return ""; }
    }

    /** 将运行时注册 ID 映射到手册条目 ID（如 const/vec/px -> const/vec/x）。 */
    public static String canonicalOpId(String opId) {
        if (opId == null || opId.isEmpty()) return "";
        var m = VECTOR_AXIS_CONST.matcher(opId);
        if (m.matches()) {
            return "hexcasting:const/vec/" + m.group(1);
        }
        return opId;
    }

    @Nullable
    public static Entry get(String opId) {
        if (opId == null || opId.isEmpty()) return null;
        loadIfNeeded();
        Entry direct = ENTRIES.get(opId);
        if (direct != null) return direct;
        String canonical = canonicalOpId(opId);
        return canonical.equals(opId) ? null : ENTRIES.get(canonical);
    }

    /** 解析并清理指定 op_id 对应的手册描述文本；无条目或为空返回 ""。 */
    public static String description(String opId) {
        Entry entry = get(opId);
        if (entry == null || entry.descKey().isEmpty()) return "";
        Language lang = Language.getInstance();
        String raw = lang.has(entry.descKey()) ? lang.getOrDefault(entry.descKey(), "") : "";
        return clean(raw);
    }

    /** 清理 Patchouli 格式码（保留段落/列表换行语义，剥离 $(...) 宏与下划线转义）。 */
    public static String clean(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = PARAGRAPH_MACROS.matcher(raw).replaceAll("\n");
        s = LIST_ITEM_MACRO.matcher(s).replaceAll("\n- ");
        s = LINE_BREAK_MACRO.matcher(s).replaceAll(" ");
        s = OTHER_MACROS.matcher(s).replaceAll("");
        s = UNDERSCORE_SPACE.matcher(s).replaceAll(" ");
        StringBuilder out = new StringBuilder();
        for (String line : s.split("\n")) {
            String trimmed = MULTI_SPACE.matcher(line.trim()).replaceAll(" ");
            if (trimmed.isEmpty()) continue;
            if (out.length() > 0) out.append('\n');
            out.append(trimmed);
        }
        return out.toString();
    }
}
