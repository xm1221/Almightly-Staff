package cn.xm1221.AlmightlyStaff.gui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StaffBookDataTest {

    @Test
    void canonicalizesVectorAxisConstants() {
        assertEquals("hexcasting:const/vec/x", StaffBookData.canonicalOpId("hexcasting:const/vec/px"));
        assertEquals("hexcasting:const/vec/x", StaffBookData.canonicalOpId("hexcasting:const/vec/nx"));
        assertEquals("hexcasting:const/vec/y", StaffBookData.canonicalOpId("hexcasting:const/vec/py"));
        assertEquals("hexcasting:const/vec/z", StaffBookData.canonicalOpId("hexcasting:const/vec/nz"));
        assertEquals("hexcasting:get_caster", StaffBookData.canonicalOpId("hexcasting:get_caster"));
        assertEquals("", StaffBookData.canonicalOpId(""));
    }

    @Test
    void cleansPatchouliMacrosWhileKeepingParagraphs() {
        String raw = "First $(thing)sentence/$ here.$(br2)$(li)Item_one^_two$(br)continues.$(p)Last.";
        assertEquals("First sentence here.\n- Item_one two continues.\nLast.", StaffBookData.clean(raw));
        assertEquals("", StaffBookData.clean(""));
        assertEquals("", StaffBookData.clean(null));
    }

    @Test
    void formatsStackArgs() {
        assertEquals("entity -> vector", new StaffBookData.Entry("k", "entity", "vector").args());
        assertEquals("-> number", new StaffBookData.Entry("k", "", "number").args());
        assertEquals("iota ->", new StaffBookData.Entry("k", "iota", "").args());
        assertEquals("", new StaffBookData.Entry("k", "", "").args());
    }
}
