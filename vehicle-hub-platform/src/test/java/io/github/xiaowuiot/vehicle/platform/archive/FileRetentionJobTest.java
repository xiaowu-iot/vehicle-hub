package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.platform.IntegrationTestSupport;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class FileRetentionJobTest extends IntegrationTestSupport {

    @Autowired
    FileRetentionJob job;
    @Autowired
    AttachmentFileRepository attachments;
    @Autowired
    MediaFileRepository media;
    @Autowired
    FileStore files;
    @Autowired
    PlatformProperties props;
    @Autowired
    TransactionTemplate tx;

    private Instant daysAgo(int days) {
        return clock.instant().minus(Duration.ofDays(days));
    }

    private AttachmentFile attachment(String terminal, Instant at, String key) {
        AttachmentFile f = new AttachmentFile();
        f.setTerminalId(terminal);
        f.setAlarmKey("k-" + terminal);
        f.setFileName("a.jpg");
        f.setFileKey(key);
        f.setSize(3);
        f.setOccurredAt(at);
        return attachments.save(f);
    }

    private MediaFile mediaFile(String terminal, Instant at, String key) {
        MediaFile m = new MediaFile();
        m.setTerminalId(terminal);
        m.setFileKey(key);
        m.setOccurredAt(at);
        return media.save(m);
    }

    private String put() throws IOException {
        return files.put("attachment", "a.jpg", "jpg".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void expiredFilesAndRowsAreRemovedRecentOnesKept() throws IOException {
        String t = "R" + suffix();
        String oldKey = put();
        String newKey = put();
        AttachmentFile old = attachment(t, daysAgo(400), oldKey);
        AttachmentFile recent = attachment(t, daysAgo(1), newKey);
        // 记录在、文件已经没了：记录照样清掉
        AttachmentFile orphan = attachment(t, daysAgo(400), "attachment/20250101/missing.jpg");
        MediaFile oldMedia = mediaFile(t, daysAgo(400), put());
        MediaFile recentMedia = mediaFile(t, daysAgo(1), put());

        job.purge();

        assertThat(attachments.findById(old.getId())).isEmpty();
        assertThat(attachments.findById(orphan.getId())).isEmpty();
        assertThat(files.open(oldKey)).isEmpty();
        assertThat(attachments.findById(recent.getId())).isPresent();
        assertThat(files.open(newKey)).isPresent();
        assertThat(media.findById(oldMedia.getId())).isEmpty();
        assertThat(files.open(oldMedia.getFileKey())).isEmpty();
        assertThat(media.findById(recentMedia.getId())).isPresent();
        assertThat(files.open(recentMedia.getFileKey())).isPresent();
    }

    @Test
    void zeroDaysMeansKeepForever() throws IOException {
        String t = "Z" + suffix();
        AttachmentFile old = attachment(t, daysAgo(4000), put());
        int before = props.getRetention().getAttachmentDays();
        props.getRetention().setAttachmentDays(0);
        try {
            job.purge();
        } finally {
            props.getRetention().setAttachmentDays(before);
        }
        assertThat(attachments.findById(old.getId())).isPresent();
        assertThat(files.open(old.getFileKey())).isPresent();
    }

    @Test
    void pagesThroughMoreThanOneBatch() throws IOException {
        String t = "P" + suffix();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < FileRetentionJob.BATCH + 20; i++) {
            ids.add(attachment(t, daysAgo(500), "attachment/20250101/gone-" + i + ".jpg").getId());
        }
        job.purge();
        assertThat(attachments.findAllById(ids)).isEmpty();
    }

    @Test
    void storageFailureKeepsRowsForNextRun() throws IOException {
        String t = "F" + suffix();
        AttachmentFile old = attachment(t, daysAgo(400), put());
        FileRetentionJob broken = new FileRetentionJob(attachments, media, new FailingStore(), props, tx, clock);

        broken.purge();
        assertThat(attachments.findById(old.getId())).as("存储删不掉时记录留着").isPresent();

        job.purge();
        assertThat(attachments.findById(old.getId())).isEmpty();
        assertThat(files.open(old.getFileKey())).isEmpty();
    }

    /** 对象存储连不上 */
    static final class FailingStore implements FileStore {
        @Override
        public String put(String category, String fileName, InputStream content, long size) throws IOException {
            throw new IOException("down");
        }

        @Override
        public Optional<InputStream> open(String key) throws IOException {
            throw new IOException("down");
        }

        @Override
        public Optional<Long> size(String key) throws IOException {
            throw new IOException("down");
        }

        @Override
        public boolean delete(String key) throws IOException {
            throw new IOException("down");
        }
    }
}
