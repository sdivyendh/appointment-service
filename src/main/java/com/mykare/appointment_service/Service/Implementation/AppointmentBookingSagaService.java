package com.mykare.appointment_service.Service.Implementation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mykare.appointment_service.Entity.Appointment;
import com.mykare.appointment_service.Entity.AppointmentBookingSaga;
import com.mykare.appointment_service.Entity.AppointmentHistory;
import com.mykare.appointment_service.Enums.*;
import com.mykare.appointment_service.Messaging.Event.AppointmentNotificationEvent;
import com.mykare.appointment_service.Repository.AppointmentBookingSagaRepository;
import com.mykare.appointment_service.Repository.AppointmentHistoryRepository;
import com.mykare.appointment_service.Repository.AppointmentRepository;
import com.mykare.appointment_service.Repository.AppointmentSlotRepository;
import com.mykare.appointment_service.Config.SagaProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AppointmentBookingSagaService {

    private final AppointmentBookingSagaRepository sagaRepository;
    private final AppointmentRepository appointmentRepository;
    private final AppointmentSlotRepository slotRepository;
    private final AppointmentHistoryRepository historyRepository;
    private final ObjectMapper objectMapper;
    private final SagaProperties properties;

    /** Must be invoked inside the appointment transaction. */
    public void start(Appointment appointment, AppointmentNotificationEvent event) {
        try {
            sagaRepository.save(AppointmentBookingSaga.builder()
                    .appointment(appointment)
                    .eventId(event.eventId())
                    .transactionId(event.transactionId())
                    .eventPayload(objectMapper.writeValueAsString(event))
                    .status(AppointmentBookingSagaStatus.PENDING)
                    .nextAttemptAt(OffsetDateTime.now(ZoneOffset.UTC))
                    .build());
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize appointment saga event", exception);
        }
    }

    @Transactional
    public boolean claim(UUID sagaId) {
        return sagaRepository.claim(sagaId,
                java.util.List.of(AppointmentBookingSagaStatus.PENDING, AppointmentBookingSagaStatus.RETRYING),
                AppointmentBookingSagaStatus.PROCESSING, OffsetDateTime.now(ZoneOffset.UTC)) == 1;
    }

    @Transactional
    public void complete(UUID sagaId) {
        AppointmentBookingSaga saga = lockedSaga(sagaId);
        if (saga.getStatus() != AppointmentBookingSagaStatus.PROCESSING) return;
        saga.setStatus(AppointmentBookingSagaStatus.COMPLETED);
        saga.setCompletedAt(OffsetDateTime.now(ZoneOffset.UTC));
        saga.setProcessingStartedAt(null);
        saga.setLastError(null);
        saga.getAppointment().setNotificationStatus(NotificationStatus.PROCESSING);
        log.info("Appointment booking saga completed. sagaId={}, appointmentId={}, attempts={}",
                sagaId, saga.getAppointment().getId(), saga.getAttempts());
    }

    @Transactional
    public void fail(UUID sagaId, Throwable failure) {
        AppointmentBookingSaga saga = lockedSaga(sagaId);
        if (saga.getStatus() != AppointmentBookingSagaStatus.PROCESSING) return;

        String error = abbreviate(rootMessage(failure), 1000);
        if (saga.getAttempts() < properties.getMaxAttempts()) {
            long multiplier = 1L << Math.min(saga.getAttempts() - 1, 10);
            saga.setStatus(AppointmentBookingSagaStatus.RETRYING);
            saga.setNextAttemptAt(OffsetDateTime.now(ZoneOffset.UTC)
                    .plus(properties.getInitialRetryDelay().multipliedBy(multiplier)));
            saga.setProcessingStartedAt(null);
            saga.setLastError(error);
            log.warn("Appointment booking saga scheduled for retry. sagaId={}, attempt={}", sagaId, saga.getAttempts());
            return;
        }

        compensate(saga, error);
    }

    @Transactional
    public int recoverTimedOut() {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return sagaRepository.recoverTimedOut(AppointmentBookingSagaStatus.PROCESSING,
                AppointmentBookingSagaStatus.RETRYING, now.minus(properties.getProcessingTimeout()), now,
                "Publishing attempt timed out and was recovered");
    }

    private void compensate(AppointmentBookingSaga saga, String error) {
        Appointment appointment = appointmentRepository.findByIdForUpdate(saga.getAppointment().getId())
                .orElseThrow(() -> new IllegalStateException("Saga appointment no longer exists"));

        if (appointment.getStatus() == AppointmentStatus.CONFIRMED) {
            appointment.setStatus(AppointmentStatus.CANCELLED);
            appointment.setCancelledAt(OffsetDateTime.now(ZoneOffset.UTC));
            appointment.setNotificationStatus(NotificationStatus.FAILED);
            appointment.getSlot().setStatus(SlotStatus.AVAILABLE);
            appointmentRepository.save(appointment);
            slotRepository.save(appointment.getSlot());
            historyRepository.save(AppointmentHistory.builder()
                    .appointment(appointment)
                    .action(AppointmentHistoryAction.SAGA_COMPENSATED)
                    .previousStatus(AppointmentStatus.CONFIRMED)
                    .newStatus(AppointmentStatus.CANCELLED)
                    .description("Booking compensated after notification dispatch failure")
                    .build());
        }

        saga.setStatus(AppointmentBookingSagaStatus.COMPENSATED);
        saga.setCompletedAt(OffsetDateTime.now(ZoneOffset.UTC));
        saga.setProcessingStartedAt(null);
        saga.setLastError(error);
        log.error("Appointment booking saga compensated. sagaId={}, appointmentId={}, attempts={}",
                saga.getId(), appointment.getId(), saga.getAttempts());
    }

    private AppointmentBookingSaga lockedSaga(UUID sagaId) {
        return sagaRepository.findByIdForUpdate(sagaId)
                .orElseThrow(() -> new IllegalArgumentException("Appointment booking saga not found: " + sagaId));
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) current = current.getCause();
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    private String abbreviate(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
