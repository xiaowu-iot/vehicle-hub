package io.github.xiaowuiot.vehicle.platform.archive;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface AttachmentFileRepository extends JpaRepository<AttachmentFile, Long>, JpaSpecificationExecutor<AttachmentFile> {

    @Modifying
    @Query("delete from AttachmentFile r where r.occurredAt < :before")
    int deleteBefore(@Param("before") Instant before);

    List<AttachmentFile> findByAlarmKeyOrderByOccurredAtAsc(String alarmKey);

    /** 到期清理用：按 ID 翻页取发生时间早于 before 的记录 */
    List<AttachmentFile> findByOccurredAtBeforeAndIdGreaterThanOrderByIdAsc(Instant before, long afterId, Limit limit);
}
