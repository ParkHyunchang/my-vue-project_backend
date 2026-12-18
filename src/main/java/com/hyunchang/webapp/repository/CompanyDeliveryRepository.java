package com.hyunchang.webapp.repository;

import com.hyunchang.webapp.entity.CompanyDelivery;
import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface CompanyDeliveryRepository extends JpaRepository<CompanyDelivery, Long> {
    boolean existsByOwnerId(String ownerId);

    Optional<CompanyDelivery> findByTaskIdAndOwnerId(Long taskId, String ownerId);

    List<CompanyDelivery> findByOwnerIdAndStatus(String ownerId, String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
            "select d from CompanyDelivery d where d.ownerId=:owner and d.status='QUEUED' order by d.updatedAt,d.taskId")
    List<CompanyDelivery> lockQueued(@Param("owner") String owner, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from CompanyDelivery d where d.taskId=:id and d.ownerId=:owner")
    Optional<CompanyDelivery> lockOwned(@Param("id") Long id, @Param("owner") String owner);
}
