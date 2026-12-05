package io.github.xiaowuiot.vehicle.media.talk;

import io.github.xiaowuiot.protocol.jt1078.Jt1078Packet;
import io.github.xiaowuiot.protocol.jt1078.media.AudioCodec;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 下行编码要能被协议库（也就是终端一侧同样的算法）解回来。
 */
class TalkCodecTest {

    /** 40ms 正弦波，16 位小端。 */
    private static byte[] sine(int amplitude) {
        byte[] pcm = new byte[TalkPeer.FRAME_BYTES];
        for (int i = 0; i < pcm.length / 2; i++) {
            short v = (short) (Math.sin(i / 6.0) * amplitude);
            pcm[2 * i] = (byte) v;
            pcm[2 * i + 1] = (byte) (v >> 8);
        }
        return pcm;
    }

    private static short sample(byte[] pcm, int i) {
        return (short) ((pcm[2 * i] & 0xFF) | (pcm[2 * i + 1] << 8));
    }

    @Test
    void ulawRoundTripsThroughProtocolLibraryDecoder() {
        byte[] pcm = sine(12000);
        byte[] ulaw = TalkCodec.G711U.newEncoder().encode(pcm);
        byte[] decoded = AudioCodec.toPcm(Jt1078Packet.PT_G711U, ulaw);

        assertThat(ulaw).hasSize(320);
        for (int i = 0; i < 320; i++) {
            int expected = sample(pcm, i);
            assertThat(Math.abs(sample(decoded, i) - expected)).as("采样 %d", i)
                    .isLessThanOrEqualTo(Math.max(16, Math.abs(expected) / 12));
        }
    }

    @Test
    void ulawClipsExtremes() {
        byte[] ulaw = AudioCodec.pcmToUlaw(new short[]{Short.MAX_VALUE, Short.MIN_VALUE, 0});

        assertThat(ulaw).containsExactly(0x80, 0x00, 0xFF);
    }

    /**
     * 为什么不用协议库的 {@code AudioCodec.pcmToImaAdpcm}：它每帧从步长索引 0 起步，帧开头要几十个采样才追上信号；
     * 本模块的编码器跨帧带状态，从第二帧起开头就是准的。
     */
    @Test
    void statefulAdpcmIsMoreAccurateThanPerFrameReset() {
        TalkCodec.Encoder stateful = TalkCodec.ADPCMA.newEncoder();
        long statefulError = 0;
        long perFrameError = 0;
        for (int frame = 0; frame < 3; frame++) {
            byte[] pcm = sine(8000);
            byte[] ours = AudioCodec.toPcm(Jt1078Packet.PT_ADPCMA, stateful.encode(pcm));
            byte[] library = AudioCodec.toPcm(Jt1078Packet.PT_ADPCMA, AudioCodec.pcmToImaAdpcm(pcm));
            if (frame == 0) {
                continue;
            }
            for (int i = 0; i < 32; i++) {
                statefulError += Math.abs(sample(ours, i) - sample(pcm, i));
                perFrameError += Math.abs(sample(library, i) - sample(pcm, i));
            }
        }
        assertThat(statefulError).isLessThan(perFrameError / 2);
    }


    @Test
    void adpcmRoundTripsAcrossFrames() {
        TalkCodec.Encoder encoder = TalkCodec.ADPCMA.newEncoder();
        for (int frame = 0; frame < 3; frame++) {
            byte[] pcm = sine(8000);
            byte[] adpcm = encoder.encode(pcm);
            byte[] decoded = AudioCodec.toPcm(Jt1078Packet.PT_ADPCMA, adpcm);

            assertThat(adpcm).hasSize(4 + 160);
            assertThat(decoded).hasSize(pcm.length);
            // ADPCM 起步要几个采样追上信号，之后误差应该很小
            for (int i = 16; i < 320; i++) {
                assertThat(Math.abs(sample(decoded, i) - sample(pcm, i))).as("第 %d 帧采样 %d", frame, i)
                        .isLessThan(1200);
            }
        }
    }

    @Test
    void autoFollowsTerminalUplinkFormat() {
        assertThat(TalkCodec.AUTO.resolve("")).isEqualTo(TalkCodec.G711A);
        assertThat(TalkCodec.AUTO.resolve("G.711U")).isEqualTo(TalkCodec.G711U);
        assertThat(TalkCodec.AUTO.resolve("ADPCMA")).isEqualTo(TalkCodec.ADPCMA);
        assertThat(TalkCodec.AUTO.resolve("AAC")).isEqualTo(TalkCodec.G711A);
        assertThat(TalkCodec.G711U.resolve("G.711A")).isEqualTo(TalkCodec.G711U);
    }

    @Test
    void hisiHeaderCarriesHalfLength() {
        byte[] framed = TalkPeer.withHisiHeader(new byte[320]);

        assertThat(framed).hasSize(324).startsWith(0, 1, 160, 0);
    }
}
