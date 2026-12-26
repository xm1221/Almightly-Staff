package cn.xm1221.AlmightlyStaff.network;

import net.minecraft.nbt.CompoundTag;

import java.util.List;

/**
 * 客户端网络发送抽象接口（1.20.1 走 Architectury NetworkChannel，1.21.1 可接 CustomPacketPayload）。
 */
public interface StaffNetworkBridge {
    void requestFullSync();

    void sendPageOp(int op, int a, int b, boolean flag, String name);

    void sendPageWrite(int pageIndex, List<CompoundTag> iotaTags, int expectedRevision);

    default void sendPageWriteRaw(int pageIndex, CompoundTag rawIota, int expectedRevision) {
        sendPageWrite(pageIndex, rawIota == null ? List.of() : List.of(rawIota), expectedRevision);
    }

    void requestIdeParseToCode(int requestId, int pageIndex, List<CompoundTag> iotaTags);

    void requestIdeParseToIotas(int requestId, int pageIndex, String code);

    void checkGreatSpell(String actionId, int targetSlot);

    default void resolvePatternSignatures(List<String> signatures) {
    }

    void clearCastStack();
}
