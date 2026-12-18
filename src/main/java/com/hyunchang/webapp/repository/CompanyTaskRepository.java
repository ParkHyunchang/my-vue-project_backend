package com.hyunchang.webapp.repository;

import com.hyunchang.webapp.entity.CompanyTask;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface CompanyTaskRepository extends JpaRepository<CompanyTask, Long> {
    List<CompanyTask> findByOwnerIdOrderByCreatedAtDescIdDesc(String ownerId);

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from CompanyTask t where t.id=:id and t.ownerId=:owner")
    Optional<CompanyTask> lockOwned(@Param("id") Long id, @Param("owner") String owner);
}
