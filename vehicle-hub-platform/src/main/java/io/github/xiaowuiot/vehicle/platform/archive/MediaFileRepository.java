package io.github.xiaowuiot.vehicle.platform.archive;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface MediaFileRepository extends JpaRepository<MediaFile, Long>, JpaSpecificationExecutor<MediaFile> {

    @Modifying
    @Query("delete from MediaFile r where r.occurredAt < :before")
    int deleteBefore(@Param("before") Instant before);
}
