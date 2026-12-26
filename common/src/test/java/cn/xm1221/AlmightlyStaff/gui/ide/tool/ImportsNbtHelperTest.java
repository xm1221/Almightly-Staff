package cn.xm1221.AlmightlyStaff.gui.ide.tool;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 刻印集纯 NBT 工具层（{@link ImportsNbtHelper}）单测：校验创建、增删改、旋转区分、去重与值打包。
 */
class ImportsNbtHelperTest {

    private static CompoundTag patternTag(byte startDir, byte... angles) {
        CompoundTag data = new CompoundTag();
        data.putByte("start_dir", startDir);
        data.putByteArray("angles", angles);
        CompoundTag tag = new CompoundTag();
        tag.putString("hexcasting:type", "hexcasting:pattern");
        tag.put("hexcasting:data", data);
        return tag;
    }

    private static CompoundTag doubleTag(double val) {
        CompoundTag tag = new CompoundTag();
        tag.putString("hexcasting:type", "hexcasting:double");
        tag.putDouble("hexcasting:data", val);
        return tag;
    }

    private static CompoundTag emptyListTemplate() {
        CompoundTag tag = new CompoundTag();
        tag.putString("hexcasting:type", "hexcasting:list");
        tag.put("hexcasting:data", new ListTag());
        return tag;
    }

    @Test
    void createPutUpdateRotateAndRemoveBindings() {
        CompoundTag empty = ImportsNbtHelper.createEmptyImportsTag();
        assertTrue(ImportsNbtHelper.isImportsTag(empty));
        assertEquals(0, ImportsNbtHelper.bindingCount(empty));

        CompoundTag keyEast = patternTag((byte) 1, (byte) 0, (byte) 4);
        CompoundTag keyWest = patternTag((byte) 4, (byte) 0, (byte) 4);
        assertFalse(ImportsNbtHelper.patternsEqual(keyEast, keyWest));

        CompoundTag s1 = ImportsNbtHelper.putBinding(empty, keyEast, doubleTag(1.0));
        CompoundTag s2 = ImportsNbtHelper.putBinding(s1, keyWest, doubleTag(2.0));
        assertEquals(2, ImportsNbtHelper.bindingCount(s2));

        // 相同起始方向+笔顺覆盖原值
        CompoundTag s3 = ImportsNbtHelper.putBinding(s2, keyEast, doubleTag(42.0));
        assertEquals(2, ImportsNbtHelper.bindingCount(s3));
        assertEquals(42.0, ImportsNbtHelper.readBindings(s3).get(0).valueTag().getDouble("hexcasting:data"));

        // 旋转起始方向（+3 步：EAST(1) -> WEST(4)）后替换第 0 项，应与第 1 项去重合并
        CompoundTag rotated = ImportsNbtHelper.rotatePatternTag(keyEast, 3);
        assertTrue(ImportsNbtHelper.patternsEqual(rotated, keyWest));
        CompoundTag s4 = ImportsNbtHelper.replaceBindingAt(s3, 0, rotated, doubleTag(99.0));
        assertEquals(1, ImportsNbtHelper.bindingCount(s4));
        assertEquals(99.0, ImportsNbtHelper.readBindings(s4).get(0).valueTag().getDouble("hexcasting:data"));

        // 删除后变空
        CompoundTag s5 = ImportsNbtHelper.removeBinding(s4, 0);
        assertEquals(0, ImportsNbtHelper.bindingCount(s5));
    }

    @Test
    void wrapAsValueTagHandlesSingleAndMultiple() {
        CompoundTag single = ImportsNbtHelper.wrapAsValueTag(List.of(doubleTag(7.0)), emptyListTemplate());
        assertEquals("hexcasting:double", single.getString("hexcasting:type"));

        CompoundTag multi = ImportsNbtHelper.wrapAsValueTag(List.of(doubleTag(1.0), doubleTag(2.0)), emptyListTemplate());
        assertEquals("hexcasting:list", multi.getString("hexcasting:type"));
        assertEquals(2, multi.getList("hexcasting:data", 10).size());
    }
}
