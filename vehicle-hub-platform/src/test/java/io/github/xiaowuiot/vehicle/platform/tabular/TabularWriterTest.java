package io.github.xiaowuiot.vehicle.platform.tabular;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TabularWriterTest {

    @Test
    void formulaLikeTextIsNeutralized() {
        assertThat(TabularWriter.Csv.escape("=HYPERLINK(\"http://x\")")).isEqualTo("\"'=HYPERLINK(\"\"http://x\"\")\"");
        assertThat(TabularWriter.Csv.escape("+1")).isEqualTo("'+1");
        assertThat(TabularWriter.Csv.escape("-1+2")).isEqualTo("'-1+2");
        assertThat(TabularWriter.Csv.escape("@SUM(A1)")).isEqualTo("'@SUM(A1)");
        // 制表符、回车开头：表格软件会先去掉空白再按公式解析
        assertThat(TabularWriter.Csv.escape("\t=1+1")).isEqualTo("'\t=1+1");
        assertThat(TabularWriter.Csv.escape("\r=1+1")).isEqualTo("\"'\r=1+1\"");
        assertThat(TabularWriter.Csv.escape("浙A12345")).isEqualTo("浙A12345");
    }

    @Test
    void numbersAreWrittenAsIs() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TabularWriter w = TabularWriter.open(TabularFormat.CSV, out, ZoneId.of("Asia/Shanghai"))) {
            w.header(List.of("经度", "海拔", "说明"));
            w.row(Arrays.asList(-73.5, -12, "-危险"));
        }
        String csv = out.toString(StandardCharsets.UTF_8);
        // 负数是数据不是公式，不能被加上单引号；文本照样防护
        assertThat(csv).contains("-73.5,-12,'-危险");
    }
}
