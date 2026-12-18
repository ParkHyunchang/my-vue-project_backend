package com.hyunchang.webapp.repository;

import com.hyunchang.webapp.entity.CompanyUsage;
import com.hyunchang.webapp.entity.User;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface CompanyUsageRepository extends JpaRepository<CompanyUsage, Long> {
    long countByOwnerIdAndUsageDate(String ownerId, LocalDate usageDate);

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.userId=:owner")
    Optional<User> lockOwner(@Param("owner") String owner);
}
