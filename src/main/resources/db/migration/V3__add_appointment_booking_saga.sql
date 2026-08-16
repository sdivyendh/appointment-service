CREATE TABLE appointment_booking_sagas
(
    id                    UUID PRIMARY KEY,
    appointment_id        UUID NOT NULL UNIQUE,
    event_id              UUID NOT NULL UNIQUE,
    transaction_id        VARCHAR(100) NOT NULL,
    event_payload         TEXT NOT NULL,
    status                VARCHAR(30) NOT NULL,
    attempts              INTEGER NOT NULL DEFAULT 0,
    next_attempt_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    last_error            VARCHAR(1000),
    processing_started_at TIMESTAMP WITH TIME ZONE,
    completed_at          TIMESTAMP WITH TIME ZONE,
    created_at            TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version               BIGINT NOT NULL DEFAULT 0,

    CONSTRAINT fk_booking_saga_appointment
        FOREIGN KEY (appointment_id) REFERENCES appointments (id),
    CONSTRAINT chk_booking_saga_attempts CHECK (attempts >= 0)
);

CREATE INDEX idx_booking_saga_due
    ON appointment_booking_sagas (status, next_attempt_at);
