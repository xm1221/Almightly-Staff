package cn.xm1221.AlmightlyStaff.gui.ide.tool;

import cn.xm1221.AlmightlyStaff.gui.ide.model.SpellDocument;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HexParseRequestGuardTest {

    @Test
    void rejectsInFlightParseToIotasAfterReorderEpochBump() {
        HexParseRequestGuard guard = new HexParseRequestGuard();
        SpellDocument doc1 = new SpellDocument(1, "Page 1", List.of(), false);
        long syncEpoch = 0;

        // 1. 失焦时为第 1 页发起异步解析请求
        int reqId = guard.beginParseToIotas(doc1, syncEpoch);

        // 2. 拖拽释放触发 reorderPage，客户端立即递增 syncEpoch
        syncEpoch++;

        // 3. 在 onFullSync 到达前（boundDoc 仍指向 doc1），旧的 parseToIotas 回包抵达，必须作废
        assertEquals(HexParseRequestGuard.ApplyOutcome.STALE_CURRENT,
            guard.consumeParseToIotas(doc1, reqId, 1, syncEpoch));

        // 4. 重复回包也应被忽略
        assertEquals(HexParseRequestGuard.ApplyOutcome.IGNORE,
            guard.consumeParseToIotas(doc1, reqId, 1, syncEpoch));
    }

    @Test
    void rejectsInFlightParseToIotasWhenDocumentInstanceOrPageChanges() {
        HexParseRequestGuard guard = new HexParseRequestGuard();
        SpellDocument doc1 = new SpellDocument(1, "Page 1", List.of(), false);
        SpellDocument doc2 = new SpellDocument(2, "Page 2", List.of(), false);

        int reqId = guard.beginParseToIotas(doc1, 5L);

        assertEquals(HexParseRequestGuard.ApplyOutcome.STALE_CURRENT,
            guard.consumeParseToIotas(doc2, reqId, 1, 5L));

        int reqId2 = guard.beginParseToIotas(doc1, 5L);
        assertEquals(HexParseRequestGuard.ApplyOutcome.STALE_CURRENT,
            guard.consumeParseToIotas(doc1, reqId2, 2, 5L));
    }

    @Test
    void ignoresSupersededParseRequestAndAcceptsValidLatestRequest() {
        HexParseRequestGuard guard = new HexParseRequestGuard();
        SpellDocument doc1 = new SpellDocument(1, "Page 1", List.of(), false);

        int applyReq = guard.beginParseToIotas(doc1, 3L);
        int refreshReq = guard.beginParseToCode(doc1, 3L);

        // 旧的 apply 请求已被 refresh 请求覆盖
        assertEquals(HexParseRequestGuard.ApplyOutcome.IGNORE,
            guard.consumeParseToIotas(doc1, applyReq, 1, 3L));

        // 最新的 refresh 请求在同 epoch、同文档、同页号下可正常消费
        assertFalse(guard.consumeParseToCode(doc1, refreshReq, 1, 4L));
        assertTrue(guard.consumeParseToCode(doc1, refreshReq, 1, 3L));

        // 正常的 apply 请求可被接受
        int validApplyReq = guard.beginParseToIotas(doc1, 4L);
        assertEquals(HexParseRequestGuard.ApplyOutcome.ACCEPT,
            guard.consumeParseToIotas(doc1, validApplyReq, 1, 4L));
    }
}
