package io.github.xiaowuiot.vehicle.integration.jt809;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

public interface Jt809EventRepository extends JpaRepository<Jt809Event, Long> {

    Optional<Jt809Event> findFirstByRoleAndLinkIdAndKindAndRefIdOrderByIdDesc(Jt809Event.Role role, Long linkId,
                                                                              Jt809EventKind kind, Long refId);

    @Query("select e from Jt809Event e where (:role is null or e.role = :role) and (:linkId is null or e.linkId = :linkId) "
            + "and (:kind is null or e.kind = :kind) and (:status is null or e.status = :status) order by e.id desc")
    Page<Jt809Event> search(Jt809Event.Role role, Long linkId, Jt809EventKind kind, Jt809Event.Status status,
                            Pageable pageable);

    /** 过了应答时限还没处理的（查岗、督办）标记为 EXPIRED。 */
    @Transactional
    @Modifying
    @Query("update Jt809Event e set e.status = :expired, e.updatedAt = :now, e.version = e.version + 1 "
            + "where e.status = :pending and e.deadlineAt is not null and e.deadlineAt < :now")
    int expire(Instant now, Jt809Event.Status pending, Jt809Event.Status expired);
}
