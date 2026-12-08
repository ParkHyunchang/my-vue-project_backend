package com.hyunchang.webapp.repository;

import com.hyunchang.webapp.entity.InvestmentPlanSnapshot;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface InvestmentPlanSnapshotRepository
        extends JpaRepository<InvestmentPlanSnapshot, Long> {
    List<InvestmentPlanSnapshot> findByPlanIdOrderByQueriedAtAscIdAsc(Long planId);
}
