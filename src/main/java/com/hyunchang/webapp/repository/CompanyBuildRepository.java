package com.hyunchang.webapp.repository;

import com.hyunchang.webapp.entity.CompanyBuild;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface CompanyBuildRepository extends JpaRepository<CompanyBuild, Long> {
    @Modifying
    @Query("update CompanyBuild b set b.checkedAt=:at where b.taskId=:id and b.ownerId=:owner")
    void touchCheckedAt(
            @Param("id") Long id, @Param("owner") String owner, @Param("at") Instant at);

    Optional<CompanyBuild> findByTaskIdAndOwnerId(Long id, String owner);

    List<CompanyBuild> findByOwnerIdAndStatusIn(String owner, Collection<String> states);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from CompanyBuild b where b.taskId=:id and b.ownerId=:owner")
    Optional<CompanyBuild> lockOwned(@Param("id") Long id, @Param("owner") String owner);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "select b from CompanyBuild b where b.ownerId=:owner and b.status in ('QUEUED','REPAIRING') order by b.updatedAt,b.taskId")
    List<CompanyBuild> lockQueued(@Param("owner") String owner, Pageable page);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "select b from CompanyBuild b where b.ownerId=:owner and b.status in ('BUILDING','TESTING') and b.updatedAt < :cutoff")
    List<CompanyBuild> lockExpired(@Param("owner") String owner, @Param("cutoff") Instant cutoff);
}
