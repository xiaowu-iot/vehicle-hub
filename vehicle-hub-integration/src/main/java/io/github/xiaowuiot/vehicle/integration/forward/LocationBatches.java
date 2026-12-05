package io.github.xiaowuiot.vehicle.integration.forward;

import io.github.xiaowuiot.protocol.jt808.Jt808Header;
import io.github.xiaowuiot.protocol.jt808.body.LocationBatch;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 0x0704 定位数据批量上传的消息体，按字节拼拆，不经过位置解析（附加信息原样保留）。
 * <pre>数据项个数 WORD | 位置数据类型 BYTE（1 盲区补报）| [位置数据体长度 WORD + 0x0200 消息体] × N</pre>
 */
final class LocationBatches {

    private LocationBatches() {
    }

    /** 拼成若干条盲区补报，每条消息体不超过 1023 字节（不分包，兼容性最好）。 */
    static List<byte[]> blindArea(List<byte[]> locations) {
        List<byte[]> bodies = new ArrayList<>();
        ByteArrayOutputStream items = new ByteArrayOutputStream();
        int count = 0;
        for (byte[] loc : locations) {
            if (3 + 2 + loc.length > Jt808Header.MAX_BODY_LENGTH) {
                // 单个位置就超长（附加信息异常多），没法放进 0x0704，丢掉
                continue;
            }
            if (count > 0 && 3 + items.size() + 2 + loc.length > Jt808Header.MAX_BODY_LENGTH) {
                bodies.add(body(count, items.toByteArray()));
                items.reset();
                count = 0;
            }
            items.write(loc.length >> 8);
            items.write(loc.length);
            items.writeBytes(loc);
            count++;
        }
        if (count > 0) {
            bodies.add(body(count, items.toByteArray()));
        }
        return bodies;
    }

    /** 拆出 0x0704 里的每个位置消息体。 */
    static List<byte[]> items(byte[] body) {
        int count = (body[0] & 0xFF) << 8 | body[1] & 0xFF;
        List<byte[]> list = new ArrayList<>(count);
        int i = 3;
        for (int n = 0; n < count && i + 2 <= body.length; n++) {
            int len = (body[i] & 0xFF) << 8 | body[i + 1] & 0xFF;
            i += 2;
            if (i + len > body.length) {
                break;
            }
            byte[] item = new byte[len];
            System.arraycopy(body, i, item, 0, len);
            list.add(item);
            i += len;
        }
        return list;
    }

    private static byte[] body(int count, byte[] items) {
        byte[] b = new byte[3 + items.length];
        b[0] = (byte) (count >> 8);
        b[1] = (byte) count;
        b[2] = (byte) LocationBatch.TYPE_BLIND_AREA;
        System.arraycopy(items, 0, b, 3, items.length);
        return b;
    }
}
