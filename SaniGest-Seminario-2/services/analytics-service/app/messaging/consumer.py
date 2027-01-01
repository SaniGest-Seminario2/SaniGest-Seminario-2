"""Kafka consumer: sales, purchases and product costs → projections.

At-least-once delivery: the offset is committed only after applying the batch to the database. If the service dies
between the write and the commit, the messages are read again and ``processed_events`` discards them.

- Invalid message (broken JSON, unknown contract): it is logged and skipped. There is nothing to retry and it would
  block the partition forever.
- Database error: the same message is retried with a growing wait, without advancing the offset (a database outage
  must not lose events).
"""

import asyncio
import json
import logging
from collections.abc import Awaitable, Callable

from aiokafka import AIOKafkaConsumer
from psycopg import AsyncConnection
from psycopg_pool import AsyncConnectionPool
from pydantic import ValidationError

from app.config.settings import Settings
from app.contracts.product_cost import parse_product_cost
from app.contracts.purchase_recorded import parse_purchase
from app.contracts.sale_credited import EVENT_TYPE as CREDITED
from app.contracts.sale_credited import parse_credit
from app.contracts.sale_recorded import parse_sale
from app.contracts.supplier_note import EVENT_TYPE as SUPPLIER_NOTE
from app.contracts.supplier_note import parse_supplier_note
from app.projections.credits import apply_credit
from app.projections.product_costs import apply_product_cost
from app.projections.purchases import apply_purchase
from app.projections.sales import apply_sale
from app.projections.supplier_notes import apply_supplier_note

log = logging.getLogger(__name__)

Handler = Callable[[AsyncConnection, bytes], Awaitable[bool]]


def _event_type(payload: bytes) -> str | None:
    """Each document shares a topic with its notes. Validation reports broken JSON later."""
    try:
        body = json.loads(payload)
    except ValueError:
        return None
    return body.get("eventType") if isinstance(body, dict) else None


async def _handle_sale(connection: AsyncConnection, payload: bytes) -> bool:
    if _event_type(payload) == CREDITED:
        return await apply_credit(connection, parse_credit(payload))
    return await apply_sale(connection, parse_sale(payload))


async def _handle_purchase(connection: AsyncConnection, payload: bytes) -> bool:
    if _event_type(payload) == SUPPLIER_NOTE:
        return await apply_supplier_note(connection, parse_supplier_note(payload))
    return await apply_purchase(connection, parse_purchase(payload))


async def _handle_product_cost(connection: AsyncConnection, payload: bytes) -> bool:
    return await apply_product_cost(connection, parse_product_cost(payload))


def build_handlers(settings: Settings) -> dict[str, Handler]:
    return {
        settings.sales_topic: _handle_sale,
        settings.purchases_topic: _handle_purchase,
        settings.product_costs_topic: _handle_product_cost,
    }


async def process_message(pool: AsyncConnectionPool, handler: Handler, topic: str, payload: bytes | None) -> None:
    """Applies a message. It only propagates retryable errors (database)."""
    if payload is None:
        log.warning("Empty message on %s: ignored", topic)
        return
    try:
        async with pool.connection() as connection:
            applied = await handler(connection, payload)
    except ValidationError as error:
        # Without the payload in the log: it may be large. The validation error says which field failed.
        log.error("Invalid event on %s: skipped (%d errors: %s)", topic, error.error_count(), error.errors()[:3])
        return
    if not applied:
        log.debug("Duplicate event on %s: already applied", topic)


class EventConsumer:
    def __init__(self, settings: Settings, pool: AsyncConnectionPool):
        self._settings = settings
        self._pool = pool
        self._handlers = build_handlers(settings)
        self._task: asyncio.Task | None = None
        self.running = False

    def start(self) -> None:
        self._task = asyncio.create_task(self._run(), name="analytics-consumer")

    async def stop(self) -> None:
        if self._task:
            self._task.cancel()
            try:
                await self._task
            except asyncio.CancelledError:
                pass

    async def _run(self) -> None:
        # Kafka is not needed to start or for readiness: if it is not there, it is retried in the background.
        delay = 1.0
        while True:
            consumer = AIOKafkaConsumer(
                *self._handlers,
                bootstrap_servers=self._settings.kafka_bootstrap_servers,
                group_id=self._settings.kafka_group_id,
                enable_auto_commit=False,
                auto_offset_reset="earliest",
            )
            try:
                await consumer.start()
                self.running = True
                delay = 1.0
                log.info("Consumiendo %s", ", ".join(self._handlers))
                await self._consume(consumer)
            except asyncio.CancelledError:
                raise
            except Exception:
                log.exception("Consumer stopped; retrying in %.0fs", delay)
            finally:
                self.running = False
                await consumer.stop()
            await asyncio.sleep(delay)
            delay = min(delay * 2, self._settings.kafka_reconnect_max_backoff)

    async def _consume(self, consumer: AIOKafkaConsumer) -> None:
        while True:
            batch = await consumer.getmany(timeout_ms=self._settings.kafka_poll_timeout_ms,
                                           max_records=self._settings.kafka_max_records)
            for _tp, messages in batch.items():
                for message in messages:
                    await self._process_with_retry(message.topic, message.value)
            if batch:
                await consumer.commit()

    async def _process_with_retry(self, topic: str, payload: bytes | None) -> None:
        delay = self._settings.retry_initial_backoff
        while True:
            try:
                await process_message(self._pool, self._handlers[topic], topic, payload)
                return
            except asyncio.CancelledError:
                raise
            except Exception:
                log.exception("Could not apply an event from %s; retrying in %.1fs", topic, delay)
                await asyncio.sleep(delay)
                delay = min(delay * 2, self._settings.retry_max_backoff)
