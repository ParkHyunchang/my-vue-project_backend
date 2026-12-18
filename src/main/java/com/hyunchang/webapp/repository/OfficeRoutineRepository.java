package com.hyunchang.webapp.repository;

import com.hyunchang.webapp.entity.OfficeRoutine;
import java.time.LocalDate;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface OfficeRoutineRepository extends JpaRepository<OfficeRoutine, Long> {
    List<OfficeRoutine> findByAccountIdOrderByIdDesc(Long accountId);

    @Query("select r.id from OfficeRoutine r where r.nextDue<=:today")
    List<Long> due(@Param("today") LocalDate today);

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from OfficeRoutine r where r.id=:id")
    Optional<OfficeRoutine> lock(@Param("id") Long id);
}
