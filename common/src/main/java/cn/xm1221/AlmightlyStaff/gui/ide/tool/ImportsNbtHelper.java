package cn.xm1221.AlmightlyStaff.gui.ide.tool;

import cn.xm1221.AlmightlyStaff.network.StaffPages;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 咩革（MieHex:Revolution）刻印集 {@code ImportsIota} 纯 NBT 工具层（不碰注册表，可安全单测与客户端 tag-only 运行）。
 *
 * <p>NBT 结构与 {@code cn.xm1221.MieHexRevolution.api.casting.iota.ImportsIota} 保持完全一致：
 * <pre>{@code
 * {
 *   "hexcasting:type": "miehex_revolution:imports",
 *   "hexcasting:data": {
 *     "entries": [
 *       { "pattern": <PatternIota NBT>, "value": <Any Iota NBT> },
 *       ...
 *     ]
 *   }
 * }
 * }</pre>
 */
public final class ImportsNbtHelper {
    public static final String MOD_ID = "miehex_revolution";
    public static final String TYPE_IMPORTS = "miehex_revolution:imports";
    public static final String TYPE_PATTERN = "hexcasting:pattern";
    public static final String TYPE_LIST = "hexcasting:list";
    public static final String KEY_TYPE = "hexcasting:type";
    public static final String KEY_DATA = "hexcasting:data";
    public static final String KEY_ENTRIES = "entries";
    public static final String KEY_PATTERN = "pattern";
    public static final String KEY_VALUE = "value";
    public static final String KEY_START_DIR = "start_dir";
    public static final String KEY_ANGLES = "angles";
    public static final int MAX_IMPORTS = 1024;

    public record BindingEntry(CompoundTag patternTag, CompoundTag valueTag) {
        public BindingEntry {
            patternTag = patternTag == null ? new CompoundTag() : patternTag.copy();
            valueTag = valueTag == null ? new CompoundTag() : valueTag.copy();
        }
    }

    private ImportsNbtHelper() {
    }

    public static boolean isImportsTag(@Nullable CompoundTag tag) {
        return tag != null && TYPE_IMPORTS.equals(tag.getString(KEY_TYPE));
    }

    public static CompoundTag createEmptyImportsTag() {
        CompoundTag root = new CompoundTag();
        root.putString(KEY_TYPE, TYPE_IMPORTS);
        CompoundTag data = new CompoundTag();
        data.put(KEY_ENTRIES, new ListTag());
        root.put(KEY_DATA, data);
        return root;
    }

    public static int bindingCount(@Nullable CompoundTag importsTag) {
        if (!isImportsTag(importsTag)) return 0;
        CompoundTag data = importsTag.getCompound(KEY_DATA);
        return Math.min(MAX_IMPORTS, data.getList(KEY_ENTRIES, Tag.TAG_COMPOUND).size());
    }

    public static List<BindingEntry> readBindings(@Nullable CompoundTag importsTag) {
        List<BindingEntry> out = new ArrayList<>();
        if (!isImportsTag(importsTag)) return out;
        CompoundTag data = importsTag.getCompound(KEY_DATA);
        ListTag entries = data.getList(KEY_ENTRIES, Tag.TAG_COMPOUND);
        int count = Math.min(entries.size(), MAX_IMPORTS);
        for (int i = 0; i < count; i++) {
            CompoundTag e = entries.getCompound(i);
            CompoundTag pat = e.getCompound(KEY_PATTERN);
            CompoundTag val = e.getCompound(KEY_VALUE);
            if (TYPE_PATTERN.equals(pat.getString(KEY_TYPE)) && !val.isEmpty()) {
                out.add(new BindingEntry(pat.copy(), val.copy()));
            }
        }
        return out;
    }

    public static CompoundTag buildImportsTag(List<BindingEntry> bindings) {
        CompoundTag root = new CompoundTag();
        root.putString(KEY_TYPE, TYPE_IMPORTS);
        CompoundTag data = new CompoundTag();
        ListTag entries = new ListTag();
        if (bindings != null) {
            int limit = Math.min(bindings.size(), MAX_IMPORTS);
            for (int i = 0; i < limit; i++) {
                BindingEntry b = bindings.get(i);
                if (b == null) continue;
                CompoundTag e = new CompoundTag();
                e.put(KEY_PATTERN, b.patternTag().copy());
                e.put(KEY_VALUE, b.valueTag().copy());
                entries.add(e);
            }
        }
        data.put(KEY_ENTRIES, entries);
        root.put(KEY_DATA, data);
        return root;
    }

    /** 比较两个序列化后的 PatternIota NBT 是否完全一致（区分起始方向与角度序列，匹配 ImportsIota 语义）。 */
    public static boolean patternsEqual(@Nullable CompoundTag p1, @Nullable CompoundTag p2) {
        if (p1 == null || p2 == null) return false;
        if (!TYPE_PATTERN.equals(p1.getString(KEY_TYPE)) || !TYPE_PATTERN.equals(p2.getString(KEY_TYPE))) {
            return false;
        }
        CompoundTag d1 = p1.getCompound(KEY_DATA);
        CompoundTag d2 = p2.getCompound(KEY_DATA);
        return d1.getByte(KEY_START_DIR) == d2.getByte(KEY_START_DIR)
            && Arrays.equals(d1.getByteArray(KEY_ANGLES), d2.getByteArray(KEY_ANGLES));
    }

    /** 写入或覆盖一条「图案 → 值」绑定，返回新的 ImportsIota NBT。 */
    public static CompoundTag putBinding(@Nullable CompoundTag importsTag, CompoundTag patternTag, CompoundTag valueTag) {
        List<BindingEntry> list = new ArrayList<>(readBindings(importsTag));
        BindingEntry next = new BindingEntry(patternTag, valueTag);
        for (int i = 0; i < list.size(); i++) {
            if (patternsEqual(list.get(i).patternTag(), patternTag)) {
                list.set(i, next);
                return buildImportsTag(list);
            }
        }
        if (list.size() < MAX_IMPORTS) {
            list.add(next);
        }
        return buildImportsTag(list);
    }

    /** 替换指定下标处的绑定；若新图案与其它条目重复则合并去重，维持键唯一性。 */
    public static CompoundTag replaceBindingAt(@Nullable CompoundTag importsTag, int index,
                                               CompoundTag patternTag, CompoundTag valueTag) {
        List<BindingEntry> list = new ArrayList<>(readBindings(importsTag));
        if (index < 0 || index >= list.size()) {
            return putBinding(importsTag, patternTag, valueTag);
        }
        list.set(index, new BindingEntry(patternTag, valueTag));
        for (int i = list.size() - 1; i >= 0; i--) {
            if (i != index && patternsEqual(list.get(i).patternTag(), patternTag)) {
                list.remove(i);
            }
        }
        return buildImportsTag(list);
    }

    /** 移除指定下标处的绑定。 */
    public static CompoundTag removeBinding(@Nullable CompoundTag importsTag, int index) {
        List<BindingEntry> list = new ArrayList<>(readBindings(importsTag));
        if (index >= 0 && index < list.size()) {
            list.remove(index);
        }
        return buildImportsTag(list);
    }

    /** 将序列化后的 PatternIota NBT 起始方向旋转 {@code delta} 步（每步 60°，共 6 个方向）。 */
    public static CompoundTag rotatePatternTag(CompoundTag patternTag, int delta) {
        CompoundTag copy = patternTag.copy();
        CompoundTag data = copy.getCompound(KEY_DATA).copy();
        int cur = Byte.toUnsignedInt(data.getByte(KEY_START_DIR)) % 6;
        int next = ((cur + delta) % 6 + 6) % 6;
        data.putByte(KEY_START_DIR, (byte) next);
        copy.put(KEY_DATA, data);
        return copy;
    }

    /**
     * 将一组原始 Iota 标签打包为可绑定值：单元素保持自身，0 个或多个元素打包为 ListIota。
     */
    public static CompoundTag wrapAsValueTag(List<CompoundTag> iotas, CompoundTag emptyListTemplate) {
        if (iotas != null && iotas.size() == 1 && iotas.get(0) != null) {
            return iotas.get(0).copy();
        }
        return StaffPages.listTagOf(iotas, emptyListTemplate);
    }
}
