package com.hyunchang.webapp.repository;

import com.hyunchang.webapp.entity.InvestmentPlan;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface InvestmentPlanRepository extends JpaRepository<InvestmentPlan, Long> {
    Optional<InvestmentPlan> findByOwnerIdAndMarket(String ownerId, String market);

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from InvestmentPlan p where p.ownerId=:owner and p.market=:market")
    Optional<InvestmentPlan> lockOwned(
            @Param("owner") String owner, @Param("market") String market);
}
