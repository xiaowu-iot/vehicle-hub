package io.github.xiaowuiot.vehicle.media.talk;

/**
 * IMA ADPCM 编码（1078 的 ADPCMA），帧格式和协议库的解码一致：
 * <pre>上一个采样值 16 位小端 | 步长索引 1B | 保留 1B | 每字节两个采样（低 4 位在前）</pre>
 * 每帧头部带上编码器在这一帧开始时的状态，终端丢一帧也能从下一帧接着解。不是线程安全的，一个对讲连接一个实例。
 */
final class ImaAdpcmEncoder {

    private static final int[] STEP = {
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97,
            107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
            876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871,
            5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623,
            27086, 29794, 32767};
    private static final int[] INDEX = {-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8};

    private int predictor;
    private int index;

    /** 16 位小端 PCM（采样数为偶数）→ 一帧 ADPCM。 */
    byte[] encode(byte[] pcmLe) {
        int samples = pcmLe.length / 2;
        byte[] out = new byte[4 + (samples + 1) / 2];
        out[0] = (byte) predictor;
        out[1] = (byte) (predictor >> 8);
        out[2] = (byte) index;
        for (int i = 0; i < samples; i++) {
            int nibble = encodeSample((short) ((pcmLe[2 * i] & 0xFF) | (pcmLe[2 * i + 1] << 8)));
            out[4 + i / 2] |= (byte) ((i & 1) == 0 ? nibble : nibble << 4);
        }
        return out;
    }

    private int encodeSample(int sample) {
        int step = STEP[index];
        int diff = sample - predictor;
        int nibble = 0;
        if (diff < 0) {
            nibble = 8;
            diff = -diff;
        }
        for (int bit = 4, s = step; bit > 0; bit >>= 1, s >>= 1) {
            if (diff >= s) {
                nibble |= bit;
                diff -= s;
            }
        }
        // 预测值必须和解码端一样算（用量化后的差值），否则误差会越积越大
        int delta = step >> 3;
        if ((nibble & 4) != 0) {
            delta += step;
        }
        if ((nibble & 2) != 0) {
            delta += step >> 1;
        }
        if ((nibble & 1) != 0) {
            delta += step >> 2;
        }
        predictor = Math.clamp(predictor + ((nibble & 8) != 0 ? -delta : delta), Short.MIN_VALUE, Short.MAX_VALUE);
        index = Math.clamp(index + INDEX[nibble], 0, STEP.length - 1);
        return nibble;
    }
}
