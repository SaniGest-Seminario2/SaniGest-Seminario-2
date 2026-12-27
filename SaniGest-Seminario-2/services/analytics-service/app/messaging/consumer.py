"""Consumidor de Kafka: ventas, compras y costos de productos → proyecciones.

Entrega at-least-once: el offset se confirma solo después de aplicar el lote en la base. Si el servicio cae entre la
escritura y la confirmación, los mensajes se vuelven a leer y ``processed_events`` los descarta.

- Mensaje inválido (JSON roto, contrato desconocido): se registra y se salta. No hay nada que reintentar y bloquearía
  la partición para siempre.
- Error de base de datos: se reintenta el mismo mensaje con espera creciente, sin avanzar el offset (una caída de la
  base no debe perder eventos).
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
    """Cada documento comparte topic con sus notas. Un JSON roto lo informa después la validación."""
    try:
        body = json.loads(payload)
    except ValueError:
        return None
    return body.get("eventType") if isinstance(body, dict) else None


async def _handle_sale(conn: AsyncConnection, payload: bytes) -> bool:
    if _event_type(payload) == CREDITED:
        return await apply_credit(conn, parse_credit(payload))
    return await apply_sale(conn, parse_sale(payload))


async def _handle_purchase(conn: AsyncConnection, payload: bytes) -> bool:
    if _event_type(payload) == SUPPLIER_NOTE:
        return await apply_supplier_note(conn, parse_supplier_note(payload))
    return await apply_purchase(conn, parse_purchase(payload))


async def _handle_product_cost(conn: AsyncConnection, payload: bytes) -> bool:
    return await apply_product_cost(conn, parse_product_cost(payload))


def handlers(settings: Settings) -> dict[str, Handler]:
    return {
        settings.sales_topic: _handle_sale,
        settings.purchases_topic: _handle_purchase,
        settings.product_costs_topic: _handle_product_cost,
    }


async def process(pool: AsyncConnectionPool, handler: Handler, topic: str, payload: bytes | None) -> None:
    """Aplica un mensaje. Solo propaga errores reintentables (base de datos)."""
    if payload is None:
        log.warning("Mensaje vacío en %s: se ignora", topic)
        return
    try:
        async with pool.connection() as conn:
            applied = await handler(conn, payload)
    except ValidationError as e:
        # Sin el payload en el log: puede ser grande. El error de validación dice qué campo falló.
        log.error("Evento inválido en %s: se salta (%d errores: %s)", topic, e.error_count(), e.errors()[:3])
        return
    if not applied:
        log.debug("Evento duplicado en %s: ya aplicado", topic)


class EventConsumer:
    def __init__(self, settings: Settings, pool: AsyncConnectionPool):
        self._settings = settings
        self._pool = pool
        self._handlers = handlers(settings)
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
        # Kafka no es necesario para arrancar ni para readiness: si no está, se reintenta en segundo plano.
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
                log.exception("Consumidor detenido; reintento en %.0fs", delay)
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
                for msg in messages:
                    await self._process_with_retry(msg.topic, msg.value)
            if batch:
                await consumer.commit()

    async def _process_with_retry(self, topic: str, payload: bytes | None) -> None:
        delay = self._settings.retry_initial_backoff
        while True:
            try:
                await process(self._pool, self._handlers[topic], topic, payload)
                return
            except asyncio.CancelledError:
                raise
            except Exception:
                log.exception("No se pudo aplicar un evento de %s; reintento en %.1fs", topic, delay)
                await asyncio.sleep(delay)
                delay = min(delay * 2, self._settings.retry_max_backoff)
