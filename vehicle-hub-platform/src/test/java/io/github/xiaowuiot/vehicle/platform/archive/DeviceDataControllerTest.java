package io.github.xiaowuiot.vehicle.platform.archive;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;

import static org.assertj.core.api.Assertions.assertThat;

class DeviceDataControllerTest {

    private static boolean inline(String fileName) {
        return DeviceDataController.inlineSafe(MediaTypeFactory.getMediaType(fileName)
                .orElse(MediaType.APPLICATION_OCTET_STREAM));
    }

    @Test
    void onlyMediaIsShownInline() {
        assertThat(inline("photo.jpg")).isTrue();
        assertThat(inline("clip.mp4")).isTrue();
        assertThat(inline("voice.wav")).isTrue();
        // 附件名由终端上报：能带脚本的类型一律下载，防止在平台域名下执行
        assertThat(inline("evil.html")).isFalse();
        assertThat(inline("evil.svg")).isFalse();
        assertThat(inline("evil.xhtml")).isFalse();
        assertThat(inline("data.bin")).isFalse();
    }
}
