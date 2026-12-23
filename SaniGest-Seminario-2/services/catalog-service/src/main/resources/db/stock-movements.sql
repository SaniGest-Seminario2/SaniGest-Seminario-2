-- Movimientos de existencias recibidos de Billing y Purchasing Service por Kafka (inventory.stock-movements.v1).
-- Idempotente: se ejecuta en cada arranque.

-- Inbox: un movimiento aplicado por eventId. Deduplica reentregas (el outbox del productor es at-least-once) en la
-- misma transaccion que actualiza current_stock.
CREATE TABLE IF NOT EXISTS processed_stock_movements (
    event_id      UUID PRIMARY KEY,
    company_id    BIGINT NOT NULL,
    source_type   VARCHAR(30) NOT NULL,
    source_id     UUID NOT NULL,
    direction     VARCHAR(10) NOT NULL,
    applied_lines INT NOT NULL,
    skipped_lines INT NOT NULL,
    clamped_lines INT NOT NULL,
    processed_at  TIMESTAMPTZ NOT NULL
);

-- Mensajes invalidos (permanentes): se guardan para revision y el offset avanza. Sin payload: solo coordenadas.
CREATE TABLE IF NOT EXISTS rejected_stock_messages (
    topic        VARCHAR(249) NOT NULL,
    partition_no INT NOT NULL,
    kafka_offset BIGINT NOT NULL,
    event_id     VARCHAR(100),
    reason       VARCHAR(200) NOT NULL,
    received_at  TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (topic, partition_no, kafka_offset)
);
