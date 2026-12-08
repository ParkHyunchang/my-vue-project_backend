package com.hyunchang.webapp.repository;

import com.hyunchang.webapp.entity.InvestmentProposal;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;

public interface InvestmentProposalRepository extends JpaRepository<InvestmentProposal, Long> {
    List<InvestmentProposal> findTop20ByOwnerIdAndMarketOrderByIdDesc(
            String ownerId, String market);

    Optional<InvestmentProposal> findByIdAndOwnerIdAndMarket(
            Long id, String ownerId, String market);

    boolean existsByOwnerIdAndMarketAndStatus(String ownerId, String market, String status);

    Optional<InvestmentProposal> findFirstByOwnerIdAndMarketAndStatus(
            String ownerId, String market, String status);
}
