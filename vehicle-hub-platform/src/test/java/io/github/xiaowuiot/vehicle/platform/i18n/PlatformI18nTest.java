package io.github.xiaowuiot.vehicle.platform.i18n;

import io.github.xiaowuiot.vehicle.core.i18n.Messages;
import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import io.github.xiaowuiot.vehicle.platform.alarm.AlarmCatalog;
import io.github.xiaowuiot.vehicle.platform.alarm.HandleStatus;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 平台模块的多语言：业务异常、错误码默认文案、校验错误、导出表头、导入表头（中英文都认）、枚举显示名。
 * 请求按 Accept-Language 取语言，没带时为平台默认语言（中文）。
 */
class PlatformI18nTest extends IntegrationTestSupport {

    @Test
    void bizExceptionFollowsAcceptLanguage() throws Exception {
        String token = admin();
        assertThat(message(get("/api/v1/vehicles/987654321"), token, "en", 404)).isEqualTo("Vehicle not found");
        assertThat(message(get("/api/v1/vehicles/987654321"), token, "zh-CN", 404)).isEqualTo("车辆不存在");
    }

    @Test
    void errorCodeDefaultMessageIsLocalized() throws Exception {
        MvcResult en = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")
                .content(json.writeValueAsString(Map.of("username", "nobody" + suffix(), "password", "Wrong12345"))))
                .andReturn();
        assertThat(en.getResponse().getStatus()).isEqualTo(401);
        assertThat(text(en)).contains("Incorrect username or password");
        MvcResult zh = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("username", "nobody" + suffix(), "password", "Wrong12345"))))
                .andReturn();
        assertThat(text(zh)).contains("用户名或密码错误");
    }

    @Test
    void validationMessageFollowsAcceptLanguage() throws Exception {
        String token = admin();
        String body = json.writeValueAsString(Map.of("code", "Bad Code!", "name", "x"));
        MvcResult en = mvc.perform(post("/api/v1/roles").contentType(MediaType.APPLICATION_JSON).content(body)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")).andReturn();
        assertThat(en.getResponse().getStatus()).isEqualTo(400);
        assertThat(text(en)).contains("Only lowercase letters, digits, _ and - are allowed").doesNotContain("只能包含");
        MvcResult zh = mvc.perform(post("/api/v1/roles").contentType(MediaType.APPLICATION_JSON).content(body)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn();
        assertThat(text(zh)).contains("只能包含小写字母、数字和 _-");
    }

    @Test
    void exportHeadersAndImportHeadersInBothLanguages() throws Exception {
        String token = admin();
        String s = suffix();
        // 英文表头导入
        String csv = "Plate No.,Plate Color,Vehicle Type,Remark\nEN" + s + ",2,Heavy truck,english headers\n";
        MvcResult imported = mvc.perform(multipart("/api/v1/vehicles/import")
                .file(new MockMultipartFile("file", "v.csv", "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")).andReturn();
        JsonNode data = json.readTree(text(imported)).get("data");
        assertThat(data.get("created").asInt()).as(text(imported)).isEqualTo(1);
        // 缺必填列时错误信息也是英文，且显示的是英文列名
        String missing = "Plate Color,Vehicle Type\n2,x\n";
        MvcResult failed = mvc.perform(multipart("/api/v1/vehicles/import")
                .file(new MockMultipartFile("file", "v.csv", "text/csv", missing.getBytes(StandardCharsets.UTF_8)))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en")).andReturn();
        assertThat(json.readTree(text(failed)).at("/data/errors/0/message").asString()).isEqualTo("Plate No. is required");

        // 导出：英文表头；中文（默认）表头；两者导回都能识别
        String en = download("/api/v1/vehicles/export?format=csv&keyword=EN" + s, token, "en");
        assertThat(en).startsWith("﻿Plate No.,Plate Color,VIN,Vehicle Type").contains("EN" + s);
        String zh = download("/api/v1/vehicles/export?format=csv&keyword=EN" + s, token, null);
        assertThat(zh).startsWith("﻿车牌号,车牌颜色,VIN,车型");
        MvcResult back = mvc.perform(multipart("/api/v1/vehicles/import")
                .file(new MockMultipartFile("file", "v.csv", "text/csv", zh.getBytes(StandardCharsets.UTF_8)))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)).andReturn();
        assertThat(json.readTree(text(back)).at("/data/updated").asInt()).isEqualTo(1);
    }

    @Test
    void enumLabelsAndCatalogNames() {
        assertThat(AlarmCatalog.PLATFORM_OVERSPEED.name()).isEqualTo("超速");
        assertThat(HandleStatus.FALSE_ALARM.label()).isEqualTo("误报");
        assertThat(AlarmCatalog.levelName(AlarmCatalog.SERIOUS)).isEqualTo("严重");
        org.springframework.context.i18n.LocaleContextHolder.setLocale(java.util.Locale.ENGLISH);
        try {
            assertThat(AlarmCatalog.PLATFORM_OVERSPEED.name()).isEqualTo("Overspeed");
            assertThat(AlarmCatalog.terminalBit(5).name()).isEqualTo("GNSS antenna disconnected or cut");
            assertThat(AlarmCatalog.terminalBit(0).name()).isEqualTo("Emergency alarm");
            assertThat(HandleStatus.FALSE_ALARM.label()).isEqualTo("False alarm");
            assertThat(AlarmCatalog.levelName(AlarmCatalog.SERIOUS)).isEqualTo("Serious");
            assertThat(Messages.get("platform.notify.defaultTitle")).startsWith("[{levelName}]");
        } finally {
            org.springframework.context.i18n.LocaleContextHolder.resetLocaleContext();
        }
    }

    private String message(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req,
                           String token, String lang, int status) throws Exception {
        req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        if (lang != null) {
            req.header(HttpHeaders.ACCEPT_LANGUAGE, lang);
        }
        MvcResult r = mvc.perform(req).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(status);
        return json.readTree(text(r)).get("message").asString();
    }

    private String download(String url, String token, String lang) throws Exception {
        var req = get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        if (lang != null) {
            req.header(HttpHeaders.ACCEPT_LANGUAGE, lang);
        }
        MvcResult started = mvc.perform(req).andReturn();
        MvcResult done = mvc.perform(asyncDispatch(started)).andReturn();
        assertThat(done.getResponse().getStatus()).isEqualTo(200);
        return new String(done.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
    }

    private static String text(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
