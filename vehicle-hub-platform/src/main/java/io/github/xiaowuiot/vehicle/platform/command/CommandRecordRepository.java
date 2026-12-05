package io.github.xiaowuiot.vehicle.platform.command;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface CommandRecordRepository extends JpaRepository<CommandRecord, Long>, JpaSpecificationExecutor<CommandRecord> {

    @Modifying
    @Query("delete from CommandRecord c where c.sentAt < :before")
    int deleteBefore(@Param("before") Instant before);

    /** 进程重启时还在等应答的记录：应答已经不可能回到这个进程了。 */
    @Modifying
    @Query("update CommandRecord c set c.status = 'TIMEOUT', c.error = :error "
            + "where c.status = 'PENDING' and c.sentAt < :before")
    int expirePending(@Param("before") Instant before, @Param("error") String error);
}
