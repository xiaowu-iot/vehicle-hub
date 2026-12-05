package io.github.xiaowuiot.vehicle.platform.vehicle;

import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/**
 * 车辆 CSV 导入（逐行校验、按车牌更新或新建）和 Excel / CSV 流式导出。
 */
class VehicleImportExportTest extends IntegrationTestSupport {

    @Test
    void importCsvThenExportXlsxAndCsv() throws Exception {
        String token = admin();
        String s = suffix().substring(1);
        String csv = """
                车牌号,车牌颜色,VIN,车型,所属组织,备注
                闽A%1$s,2,,重型货车,,第一行
                "闽B%1$s",1,LFV2A21K0A1234567,"大型客车,卧铺",默认组织,带逗号的车型
                ,2,,,,缺车牌
                闽C%1$s,2,,,不存在的组织,
                闽A%1$s,2,,中型货车,,重复行变成更新
                """.formatted(s);
        MvcResult result = mvc.perform(multipart("/api/v1/vehicles/import")
                        .file(new MockMultipartFile("file", "vehicles.csv", "text/csv",
                                ("﻿" + csv).getBytes(StandardCharsets.UTF_8)))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode data = json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).get("data");
        assertThat(data.get("total").asInt()).isEqualTo(5);
        assertThat(data.get("created").asInt()).isEqualTo(2);
        assertThat(data.get("updated").asInt()).isEqualTo(1);
        assertThat(data.get("failed").asInt()).isEqualTo(2);
        assertThat(data.at("/errors/0/line").asInt()).isEqualTo(4);
        assertThat(data.at("/errors/1/message").asString()).contains("不存在的组织");

        JsonNode list = call(HttpMethod.GET, "/api/v1/vehicles?keyword=" + s, token, null, 200);
        assertThat(list.at("/data/total").asInt()).isEqualTo(2);

        // xlsx 导出：流式响应走异步分派
        byte[] xlsx = download("/api/v1/vehicles/export?format=xlsx&keyword=" + s, token);
        try (ReadableWorkbook wb = new ReadableWorkbook(new ByteArrayInputStream(xlsx))) {
            List<Row> rows = wb.getFirstSheet().read();
            assertThat(rows).hasSize(3);
            assertThat(rows.getFirst().getCellText(0)).isEqualTo("车牌号");
            assertThat(rows.stream().skip(1).map(r -> r.getCellText(0)))
                    .containsExactlyInAnyOrder("闽A" + s, "闽B" + s);
            assertThat(rows.stream().skip(1).map(r -> r.getCellText(3))).contains("中型货车", "大型客车,卧铺");
        }

        String exported = new String(download("/api/v1/vehicles/export?format=csv&keyword=" + s, token),
                StandardCharsets.UTF_8);
        assertThat(exported).startsWith("﻿车牌号,车牌颜色,VIN");
        assertThat(exported).contains("\"大型客车,卧铺\"").contains("LFV2A21K0A1234567");
    }

    private byte[] download(String url, String token) throws Exception {
        MvcResult started = mvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn();
        MvcResult done = mvc.perform(asyncDispatch(started)).andReturn();
        assertThat(done.getResponse().getStatus()).isEqualTo(200);
        assertThat(done.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION)).contains("attachment");
        return done.getResponse().getContentAsByteArray();
    }
}
