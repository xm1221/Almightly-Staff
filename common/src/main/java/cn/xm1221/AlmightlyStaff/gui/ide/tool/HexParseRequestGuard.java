package cn.xm1221.AlmightlyStaff.gui.ide.tool;

import cn.xm1221.AlmightlyStaff.gui.ide.model.SpellDocument;
import org.jetbrains.annotations.Nullable;

/**
 * 异步 HexParse 请求屏障：绑定请求发出的 requestId、syncEpoch、SpellDocument 实例与页号，
 * 防止页面重排、删除、切换或全量同步期间在途回包写回并覆盖新页面。
 */
public final class HexParseRequestGuard {
    public enum ApplyOutcome {
        ACCEPT,
        STALE_CURRENT,
        IGNORE
    }

    private int latestRequestId = 0;
    @Nullable
    private SpellDocument pendingDoc;
    private int pendingPageIndex = -1;
    private long pendingSyncEpoch = -1;
    private boolean pendingApply = false;

    public int latestRequestId() {
        return latestRequestId;
    }

    public int beginParseToCode(SpellDocument doc, long syncEpoch) {
        int req = ++latestRequestId;
        this.pendingDoc = doc;
        this.pendingPageIndex = doc.pageIndex();
        this.pendingSyncEpoch = syncEpoch;
        this.pendingApply = false;
        return req;
    }

    public int beginParseToIotas(SpellDocument doc, long syncEpoch) {
        int req = ++latestRequestId;
        this.pendingDoc = doc;
        this.pendingPageIndex = doc.pageIndex();
        this.pendingSyncEpoch = syncEpoch;
        this.pendingApply = true;
        return req;
    }

    public void invalidate() {
        latestRequestId++;
        clearPending();
    }

    public void clearPending() {
        pendingDoc = null;
        pendingPageIndex = -1;
        pendingSyncEpoch = -1;
        pendingApply = false;
    }

    public boolean consumeParseToCode(@Nullable SpellDocument currentBoundDoc, int requestId, int pageIndex, long currentSyncEpoch) {
        boolean ok = currentBoundDoc != null
            && !pendingApply
            && currentBoundDoc == pendingDoc
            && pageIndex == pendingPageIndex
            && pageIndex == currentBoundDoc.pageIndex()
            && requestId == latestRequestId
            && currentSyncEpoch == pendingSyncEpoch;
        if (ok) {
            clearPending();
        }
        return ok;
    }

    public ApplyOutcome consumeParseToIotas(@Nullable SpellDocument currentBoundDoc, int requestId, int pageIndex, long currentSyncEpoch) {
        boolean ok = currentBoundDoc != null
            && pendingApply
            && currentBoundDoc == pendingDoc
            && pageIndex == pendingPageIndex
            && pageIndex == currentBoundDoc.pageIndex()
            && requestId == latestRequestId
            && currentSyncEpoch == pendingSyncEpoch;
        if (ok) {
            clearPending();
            return ApplyOutcome.ACCEPT;
        }
        if (pendingApply && requestId == latestRequestId) {
            clearPending();
            return ApplyOutcome.STALE_CURRENT;
        }
        return ApplyOutcome.IGNORE;
    }
}
