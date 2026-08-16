package com.mykare.appointment_service.Scheduler;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mykare.appointment_service.Config.SagaProperties;
import com.mykare.appointment_service.Enums.AppointmentBookingSagaStatus;
import com.mykare.appointment_service.Messaging.Event.AppointmentNotificationEvent;
import com.mykare.appointment_service.Messaging.Producer.AppointmentNotificationProducer;
import com.mykare.appointment_service.Repository.AppointmentBookingSagaRepository;
import com.mykare.appointment_service.Service.Implementation.AppointmentBookingSagaService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class AppointmentBookingSagaProcessor {

    private final AppointmentBookingSagaRepository sagaRepository;
    private final AppointmentBookingSagaService sagaService;
    private final AppointmentNotificationProducer producer;
    private final ObjectMapper objectMapper;
    private final SagaProperties properties;

    @Scheduled(fixedDelayString = "${app.saga.poll-interval:1000}")
    public void processDueSagas() {
        List<java.util.UUID> dueIds = sagaRepository.findDueIds(
                List.of(AppointmentBookingSagaStatus.PENDING, AppointmentBookingSagaStatus.RETRYING),
                OffsetDateTime.now(ZoneOffset.UTC), PageRequest.of(0, properties.getBatchSize()));

        dueIds.forEach(this::publish);
    }

    @Scheduled(fixedDelayString = "${app.saga.recovery-interval:60000}")
    public void recoverStalledSagas() {
        int recovered = sagaService.recoverTimedOut();
        if (recovered > 0) log.warn("Recovered {} stalled appointment booking saga(s)", recovered);
    }

    private void publish(java.util.UUID sagaId) {
        if (!sagaService.claim(sagaId)) return;

        try {
            var saga = sagaRepository.findById(sagaId)
                    .orElseThrow(() -> new IllegalStateException("Claimed saga not found"));
            AppointmentNotificationEvent event = objectMapper.readValue(
                    saga.getEventPayload(), AppointmentNotificationEvent.class);
            producer.send(event).whenComplete((ignored, failure) -> {
                if (failure == null) sagaService.complete(sagaId);
                else sagaService.fail(sagaId, failure);
            });
        } catch (Exception failure) {
            sagaService.fail(sagaId, failure);
        }
    }
}
