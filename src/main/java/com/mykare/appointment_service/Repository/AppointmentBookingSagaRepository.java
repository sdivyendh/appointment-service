package com.mykare.appointment_service.Repository;

import com.mykare.appointment_service.Entity.AppointmentBookingSaga;
import com.mykare.appointment_service.Enums.AppointmentBookingSagaStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AppointmentBookingSagaRepository extends JpaRepository<AppointmentBookingSaga, UUID> {

    @Query("""
            select saga.id from AppointmentBookingSaga saga
            where saga.status in :statuses and saga.nextAttemptAt <= :now
            order by saga.nextAttemptAt
            """)
    List<UUID> findDueIds(@Param("statuses") Collection<AppointmentBookingSagaStatus> statuses,
                          @Param("now") OffsetDateTime now, Pageable pageable);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update AppointmentBookingSaga saga
            set saga.status = :processing, saga.attempts = saga.attempts + 1,
                saga.processingStartedAt = :now, saga.version = saga.version + 1
            where saga.id = :id and saga.status in :claimable
            """)
    int claim(@Param("id") UUID id,
              @Param("claimable") Collection<AppointmentBookingSagaStatus> claimable,
              @Param("processing") AppointmentBookingSagaStatus processing,
              @Param("now") OffsetDateTime now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update AppointmentBookingSaga saga
            set saga.status = :retrying, saga.nextAttemptAt = :now,
                saga.lastError = :reason, saga.processingStartedAt = null,
                saga.version = saga.version + 1
            where saga.status = :processing and saga.processingStartedAt < :cutoff
            """)
    int recoverTimedOut(@Param("processing") AppointmentBookingSagaStatus processing,
                        @Param("retrying") AppointmentBookingSagaStatus retrying,
                        @Param("cutoff") OffsetDateTime cutoff,
                        @Param("now") OffsetDateTime now,
                        @Param("reason") String reason);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select saga from AppointmentBookingSaga saga where saga.id = :id")
    Optional<AppointmentBookingSaga> findByIdForUpdate(@Param("id") UUID id);
}
