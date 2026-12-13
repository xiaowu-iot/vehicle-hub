package io.github.xiaowuiot.vehicle.core.storage;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileKeysTest {

    @Test
    void newKeyHasCategoryDayRandomNameAndExtension() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        String day = LocalDate.now(zone).format(DateTimeFormatter.BASIC_ISO_DATE);

        String key = FileKeys.newKey("attachment", "ALARM.JPEG", zone);

        assertThat(key).matches("attachment/" + day + "/[0-9a-f-]{36}\\.jpeg");
        assertThat(FileKeys.check(key)).isEqualTo(key);
        assertThat(FileKeys.newKey("attachment", "ALARM.JPEG", zone)).isNotEqualTo(key);
    }

    @Test
    void dropsUnsafeOrMissingExtensions() {
        assertThat(FileKeys.extension(null)).isEmpty();
        assertThat(FileKeys.extension("noext")).isEmpty();
        assertThat(FileKeys.extension("trailing.")).isEmpty();
        assertThat(FileKeys.extension("a.toolongext")).isEmpty();
        assertThat(FileKeys.extension("a.j?g")).isEmpty();
        assertThat(FileKeys.extension("a.tar.GZ")).isEqualTo(".gz");
        assertThat(FileKeys.newKey("media", "x", ZoneId.of("UTC"))).matches("media/\\d{8}/[0-9a-f-]{36}");
    }

    @Test
    void rejectsBadCategoriesAndKeys() {
        ZoneId utc = ZoneId.of("UTC");
        assertThatThrownBy(() -> FileKeys.newKey(null, "a", utc)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileKeys.newKey("Media", "a", utc)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileKeys.newKey("a/b", "a", utc)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileKeys.check(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileKeys.check("media/20260101/../x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> FileKeys.check("/media/20260101/x")).isInstanceOf(IllegalArgumentException.class);
        assertThat(FileKeys.check("media/20260101/abc-1.mp4")).isEqualTo("media/20260101/abc-1.mp4");
    }
}
