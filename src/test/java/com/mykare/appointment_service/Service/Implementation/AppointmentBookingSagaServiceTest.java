package com.mykare.appointment_service.Service.Implementation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mykare.appointment_service.Config.SagaProperties;
import com.mykare.appointment_service.Entity.*;
import com.mykare.appointment_service.Enums.*;
import com.mykare.appointment_service.Repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AppointmentBookingSagaServiceTest {

    private final AppointmentBookingSagaRepository sagaRepository = mock(AppointmentBookingSagaRepository.class);
    private final AppointmentRepository appointmentRepository = mock(AppointmentRepository.class);
    private final AppointmentSlotRepository slotRepository = mock(AppointmentSlotRepository.class);
    private final AppointmentHistoryRepository historyRepository = mock(AppointmentHistoryRepository.class);
    private final SagaProperties properties = new SagaProperties();
    private AppointmentBookingSagaService service;

    @BeforeEach
    void setUp() {
        properties.setMaxAttempts(3);
        properties.setInitialRetryDelay(Duration.ofSeconds(5));
        service = new AppointmentBookingSagaService(sagaRepository, appointmentRepository,
                slotRepository, historyRepository, new ObjectMapper().findAndRegisterModules(), properties);
    }

    @Test
    void schedulesRetryBeforeAttemptLimit() {
        AppointmentBookingSaga saga = sagaWithAppointment(1);
        when(sagaRepository.findByIdForUpdate(saga.getId())).thenReturn(Optional.of(saga));

        service.fail(saga.getId(), new RuntimeException("Kafka unavailable"));

        assertThat(saga.getStatus()).isEqualTo(AppointmentBookingSagaStatus.RETRYING);
        assertThat(saga.getLastError()).isEqualTo("Kafka unavailable");
        assertThat(saga.getNextAttemptAt()).isAfter(OffsetDateTime.now().plusSeconds(3));
        verifyNoInteractions(appointmentRepository, slotRepository, historyRepository);
    }

    @Test
    void compensatesAppointmentAndReleasesSlotAtAttemptLimit() {
        AppointmentBookingSaga saga = sagaWithAppointment(3);
        Appointment appointment = saga.getAppointment();
        when(sagaRepository.findByIdForUpdate(saga.getId())).thenReturn(Optional.of(saga));
        when(appointmentRepository.findByIdForUpdate(appointment.getId())).thenReturn(Optional.of(appointment));

        service.fail(saga.getId(), new RuntimeException("Kafka unavailable"));

        assertThat(saga.getStatus()).isEqualTo(AppointmentBookingSagaStatus.COMPENSATED);
        assertThat(appointment.getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
        assertThat(appointment.getNotificationStatus()).isEqualTo(NotificationStatus.FAILED);
        assertThat(appointment.getSlot().getStatus()).isEqualTo(SlotStatus.AVAILABLE);
        verify(appointmentRepository).save(appointment);
        verify(slotRepository).save(appointment.getSlot());
        verify(historyRepository).save(any(AppointmentHistory.class));
    }

    private AppointmentBookingSaga sagaWithAppointment(int attempts) {
        AppointmentSlot slot = AppointmentSlot.builder().id(UUID.randomUUID()).status(SlotStatus.BOOKED).build();
        Appointment appointment = Appointment.builder().id(UUID.randomUUID()).slot(slot)
                .status(AppointmentStatus.CONFIRMED).notificationStatus(NotificationStatus.PENDING).build();
        return AppointmentBookingSaga.builder().id(UUID.randomUUID()).appointment(appointment)
                .status(AppointmentBookingSagaStatus.PROCESSING).attempts(attempts).build();
    }
}
