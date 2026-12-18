package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.config.ConditionalOnHubRole;
import io.github.xiaowuiot.vehicle.core.config.HubRole;
import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import io.github.xiaowuiot.vehicle.core.storage.FileStore;
import io.github.xiaowuiot.vehicle.platform.PlatformProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 每天凌晨按保留天数清理终端上传的文件：主动安全报警附件、808 多媒体。
 * <p>
 * 每批先删存储里的文件（本地目录或对象存储），删掉了（或本来就没有）再删索引记录；删失败的记录留着，第二天再试。
 * 一整批都删不掉时认为存储不可用，本次先停，不在存储故障时空转。
 */
@Slf4j
@Component
@ConditionalOnHubRole(HubRole.PLATFORM)
@RequiredArgsConstructor
public class FileRetentionJob {

    static final int BATCH = 500;

    private final AttachmentFileRepository attachments;
    private final MediaFileRepository media;
    private final FileStore files;
    private final PlatformProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;

    @Scheduled(cron = "0 50 3 * * *")
    public void purge() {
        var r = props.getRetention();
        purge("报警附件", r.getAttachmentDays(),
                (before, after) -> attachments.findByOccurredAtBeforeAndIdGreaterThanOrderByIdAsc(before, after, Limit.of(BATCH)),
                AttachmentFile::getFileKey, attachments::deleteAllByIdInBatch);
        purge("多媒体文件", r.getMediaDays(),
                (before, after) -> media.findByOccurredAtBeforeAndIdGreaterThanOrderByIdAsc(before, after, Limit.of(BATCH)),
                MediaFile::getFileKey, media::deleteAllByIdInBatch);
    }

    /** @return 删掉的记录数 */
    <T extends BaseEntity> int purge(String what, int days, BiFunction<Instant, Long, List<T>> page,
                                     Function<T, String> fileKey, Consumer<List<Long>> deleteRows) {
        if (days <= 0) {
            return 0;
        }
        Instant before = clock.instant().minus(Duration.ofDays(days));
        long cursor = 0;
        int removed = 0;
        int failed = 0;
        try {
            while (true) {
                List<T> batch = page.apply(before, cursor);
                if (batch.isEmpty()) {
                    break;
                }
                cursor = batch.getLast().getId();
                List<Long> done = new ArrayList<>(batch.size());
                for (T row : batch) {
                    if (deleteFile(fileKey.apply(row))) {
                        done.add(row.getId());
                    } else {
                        failed++;
                    }
                }
                if (done.isEmpty()) {
                    log.warn("清理{}：一批 {} 个文件都删不掉，存储可能不可用，本次先停，明天再试", what, batch.size());
                    break;
                }
                tx.executeWithoutResult(s -> deleteRows.accept(done));
                removed += done.size();
                if (batch.size() < BATCH) {
                    break;
                }
            }
        } catch (RuntimeException e) {
            log.warn("清理{}失败：{}", what, e.toString());
        }
        if (removed > 0 || failed > 0) {
            log.info("清理 {} 天前的{} {} 个{}", days, what, removed,
                    failed > 0 ? "，" + failed + " 个删除失败，明天再试" : "");
        }
        return removed;
    }

    /** 文件删掉了或本来就没有返回 true；存储出错返回 false，记录留到下次 */
    private boolean deleteFile(String key) {
        if (key == null || key.isBlank()) {
            return true;
        }
        try {
            files.delete(key);
            return true;
        } catch (IllegalArgumentException e) {
            // 键不合法：存储里不可能有这个文件，记录直接删
            return true;
        } catch (IOException | RuntimeException e) {
            log.debug("删除文件 {} 失败：{}", key, e.toString());
            return false;
        }
    }
}
