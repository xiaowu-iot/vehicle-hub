package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.Jt808Version;
import io.github.xiaowuiot.protocol.jt808.MessageId;
import io.github.xiaowuiot.protocol.jt808.body.Location;
import io.github.xiaowuiot.protocol.jt808.body.LocationBatch;
import io.github.xiaowuiot.protocol.jt808.body.LocationQueryResponse;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class Jt808FramesTest {

    @Test
    void unescapeWireFrame() {
        // 纬度里带 0x7E / 0x7D 的字节，转义后再还原要一致
        byte[] raw = Frames.raw(Jt808Version.V2013, MessageId.LOCATION, 0x7E7D, Frames.location(22.543096, 114.057865, 5));
        byte[] wire = Frames.wire(raw);
        assertThat(wire.length).isGreaterThan(raw.length + 2);
        assertThat(Jt808Frames.unescape(wire)).isEqualTo(raw);
        assertThat(Jt808Frames.valid(raw)).isTrue();
        assertThat(Jt808Frames.msgId(raw)).isEqualTo(MessageId.LOCATION);
    }

    @Test
    void rewriteSerialKeepsBodyAndFixesChecksum() {
        byte[] raw = Frames.raw(Jt808Version.V2019, MessageId.LOCATION, 10, Frames.location(22.5, 114.0, 1));
        byte[] out = Jt808Frames.withSerial(raw, 0xABCD);
        assertThat(Jt808Frames.valid(out)).isTrue();
        Jt808Header h = Jt808Header.read(Unpooled.wrappedBuffer(out));
        assertThat(h.getSerialNo()).isEqualTo(0xABCD);
        assertThat(h.isV2019()).isTrue();
        assertThat(h.deviceId()).isEqualTo(Frames.PHONE);
        // 消息体一个字节都不变
        int off = Jt808Frames.bodyOffset(raw);
        assertThat(java.util.Arrays.copyOfRange(out, off, out.length - 1))
                .isEqualTo(java.util.Arrays.copyOfRange(raw, off, raw.length - 1));
    }

    @Test
    void replySerialPatchedForResponses() {
        byte[] raw = Frames.raw(Jt808Version.V2013, MessageId.LOCATION_QUERY_RESPONSE, 3,
                new LocationQueryResponse(77, Frames.location(22.5, 114.0, 2)));
        byte[] out = Jt808Frames.withReplySerial(raw, 5, 1234);
        assertThat(Jt808Frames.valid(out)).isTrue();
        assertThat(Jt808Frames.word(out, Jt808Frames.bodyOffset(out))).isEqualTo(1234);
        assertThat(Jt808Frames.word(out, 10)).isEqualTo(5);
    }

    @Test
    void reheaderBetween2013And2019() {
        byte[] raw2013 = Frames.raw(Jt808Version.V2013, MessageId.LOCATION, 1, Frames.location(22.5, 114.0, 3));
        byte[] to2019 = Jt808Frames.reheader(raw2013, Jt808Version.V2019, 99);
        assertThat(Jt808Frames.valid(to2019)).isTrue();
        assertThat(Jt808Frames.v2019(to2019)).isTrue();
        Jt808Header h = Jt808Header.read(Unpooled.wrappedBuffer(to2019));
        assertThat(h.deviceId()).isEqualTo(Frames.PHONE);
        assertThat(h.getSerialNo()).isEqualTo(99);
        // 再转回 2013：2019 的 20 位手机号放不进 12 位，要用去掉前导 0 的设备号
        byte[] back = Jt808Frames.reheader(to2019, Jt808Version.V2013, 1);
        assertThat(back).isEqualTo(raw2013);
    }

    @Test
    void blindAreaBatchesStayUnder1023Bytes() {
        List<byte[]> bodies = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            byte[] raw = Frames.raw(Jt808Version.V2013, MessageId.LOCATION, i, Frames.location(22.5, 114.0, i % 60));
            bodies.add(java.util.Arrays.copyOfRange(raw, Jt808Frames.bodyOffset(raw), raw.length - 1));
        }
        List<byte[]> batches = LocationBatches.blindArea(bodies);
        assertThat(batches).hasSizeGreaterThan(1).allSatisfy(b -> assertThat(b.length).isLessThanOrEqualTo(1023));
        int total = 0;
        for (byte[] b : batches) {
            LocationBatch decoded = LocationBatch.decode(Unpooled.wrappedBuffer(b), Jt808Header.of(Jt808Version.V2013,
                    Frames.PHONE, MessageId.LOCATION_BATCH, 1));
            assertThat(decoded.isBlindArea()).isTrue();
            total += decoded.getLocations().size();
            assertThat(LocationBatches.items(b)).hasSize(decoded.getLocations().size());
        }
        assertThat(total).isEqualTo(100);
        Location first = LocationBatch.decode(Unpooled.wrappedBuffer(batches.getFirst()),
                Jt808Header.of(Jt808Version.V2013, Frames.PHONE, MessageId.LOCATION_BATCH, 1)).getLocations().getFirst();
        assertThat(first.getLatitude()).isEqualTo(22.5);
    }
}
