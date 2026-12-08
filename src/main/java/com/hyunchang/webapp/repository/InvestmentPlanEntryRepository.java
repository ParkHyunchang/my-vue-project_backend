package com.hyunchang.webapp.repository;

import com.hyunchang.webapp.entity.InvestmentPlanEntry;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface InvestmentPlanEntryRepository extends JpaRepository<InvestmentPlanEntry, Long> {
    List<InvestmentPlanEntry> findByPlanIdOrderByOccurredAtAscIdAsc(Long planId);

    Optional<InvestmentPlanEntry> findByPlanIdAndReference(Long planId, String reference);
}
