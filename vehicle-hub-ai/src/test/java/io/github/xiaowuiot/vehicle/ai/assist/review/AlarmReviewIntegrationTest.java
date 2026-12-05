package io.github.xiaowuiot.vehicle.ai.assist.review;

import io.github.xiaowuiot.vehicle.AiTestApplication.FakeChatClient;
import io.github.xiaowuiot.vehicle.ai.AiIntegrationTestSupport;
import io.github.xiaowuiot.vehicle.ai.model.CallPurpose;
import io.github.xiaowuiot.vehicle.ai.model.ChatMessage;
import io.github.xiaowuiot.vehicle.ai.model.ContentPart;
import io.github.xiaowuiot.vehicle.core.device.DeviceRef;
import io.github.xiaowuiot.vehicle.core.model.SafetyAlarm;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecord;
import io.github.xiaowuiot.vehicle.platform.archive.SafetyAlarmRecordRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 报警复核：图片交给看图模型、结果入库、自动标记的边界（紧急级别不自动处理）。
 */
class AlarmReviewIntegrationTest extends AiIntegrationTestSupport {

    @Autowired
    AlarmReviewService service;
    @Autowired
    SafetyAlarmRecordRepository records;
    @Autowired
    FileStore files;

    private String alarm(int level) {
        String key = "AK" + suffix() + level;
        SafetyAlarmRecord r = new SafetyAlarmRecord();
        r.setTerminalId("13800009999");
        r.setOrgId(1L);
        r.setCategory(SafetyAlarm.Category.DSM);
        r.setTypeCode(1);
        r.setTypeName("疲劳驾驶");
        r.setLevel(level);
        r.setAlarmKey(key);
        r.setAttachmentCount(1);
        r.setOccurredAt(Instant.now());
        records.save(r);
        return key;
    }

    private AlarmReview review(String key) throws Exception {
        String fileKey = files.put("attachment", "photo.jpg", new byte[]{(byte) 0xFF, (byte) 0xD8, 1, 2, 3});
        return service.review(key, "NO1", new DeviceRef("13800009999", null, null, null, null, null, 1L),
                List.of(new AlarmReviewService.FileRef("photo.jpg", fileKey, 5)));
    }

    @Test
    void highConfidenceFalseAlarmIsMarkedButEmergencyIsNot() throws Exception {
        model.script.add(r -> FakeChatClient.text("{\"verdict\":\"FALSE_ALARM\",\"confidence\":0.96,\"reason\":\"驾驶员戴墨镜\"}"));
        model.script.add(r -> FakeChatClient.text("```json\n{\"verdict\":\"FALSE_ALARM\",\"confidence\":0.99,\"reason\":\"反光\"}\n```"));

        AlarmReview level1 = review(alarm(1));
        AlarmReview level2 = review(alarm(2));

        assertThat(level1.getStatus()).isEqualTo(AlarmReview.Status.DONE);
        assertThat(level1.getVerdict()).isEqualTo(AlarmReview.Verdict.FALSE_ALARM);
        assertThat(level1.isAutoMarked()).isTrue();
        assertThat(level1.getImageCount()).isEqualTo(1);
        assertThat(level2.getVerdict()).isEqualTo(AlarmReview.Verdict.FALSE_ALARM);
        assertThat(level2.isAutoMarked()).as("二级报警视为紧急，永不自动标记").isFalse();

        // 交给模型的是看图用途，带了图片
        assertThat(model.requests.getFirst().purpose()).isEqualTo(CallPurpose.REVIEW);
        assertThat(((ChatMessage.User) model.requests.getFirst().messages().getFirst()).parts())
                .anySatisfy(p -> assertThat(p).isInstanceOf(ContentPart.Image.class));
    }

    @Test
    void unparsableOutputIsRecordedAsFailure() throws Exception {
        model.script.add(r -> FakeChatClient.text("我看不出来"));
        AlarmReview r = review(alarm(1));
        assertThat(r.getStatus()).isEqualTo(AlarmReview.Status.FAILED);
        assertThat(r.isAutoMarked()).isFalse();
    }

    @Test
    void noImagesIsSkippedWithoutCallingModel() {
        AlarmReview r = service.review(alarm(1), null, new DeviceRef("13800009999", null, null, null, null, null, 1L),
                List.of(new AlarmReviewService.FileRef("data.bin", "x/y.bin", 10)));
        assertThat(r.getStatus()).isEqualTo(AlarmReview.Status.SKIPPED);
        assertThat(model.requests).isEmpty();
    }
}
