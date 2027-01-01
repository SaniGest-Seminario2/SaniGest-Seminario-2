from decimal import Decimal

from app.config.settings import Settings
from app.db.pool import migrate
from app.messaging.consumer import build_handlers, process_message
from tests.fixtures import PRODUCT, credit, encode, purchase, sale, supplier_note

SETTINGS = Settings()
SALES = SETTINGS.sales_topic
PURCHASES = SETTINGS.purchases_topic


async def _send(pool, topic: str, payload: dict | bytes) -> None:
    raw = payload if isinstance(payload, bytes) else encode(payload)
    await process_message(pool, build_handlers(SETTINGS)[topic], topic, raw)


async def _one(pool, sql: str, *params):
    async with pool.connection() as connection:
        cursor = await connection.execute(sql, params)
        return await cursor.fetchone()


async def test_sale_is_projected_once_even_if_redelivered(db):
    event = sale()
    await _send(db, SALES, event)
    await _send(db, SALES, event)

    assert await _one(db, "SELECT count(*) FROM sales") == (1,)
    assert await _one(db, "SELECT count(*) FROM sale_lines") == (2,)
    row = await _one(db, "SELECT sale_count, total, cash_total, credit_total FROM daily_sales WHERE company_id = 10")
    assert row == (1, Decimal("2624.00"), Decimal("2624.00"), None)


async def test_same_sale_with_another_event_id_is_not_duplicated(db):
    first = sale()
    again = sale(first["data"]["saleId"], event_id="00000000-0000-0000-0000-000000000001")
    await _send(db, SALES, first)
    await _send(db, SALES, again)

    assert await _one(db, "SELECT count(*) FROM sales") == (1,)
    assert await _one(db, "SELECT count(*) FROM sale_lines") == (2,)


async def test_daily_summaries_group_by_day_and_product(db):
    await _send(db, SALES, sale(issue_date="2026-12-20"))
    await _send(db, SALES, sale(issue_date="2026-12-20", condition="CREDIT"))
    await _send(db, SALES, sale(issue_date="2026-12-21"))

    assert await _one(db, "SELECT sale_count, credit_total FROM daily_sales WHERE day = '2026-12-20'") == (
        2, Decimal("2624.00"))
    assert await _one(
        db, "SELECT quantity, total FROM daily_product_sales WHERE day = '2026-12-20' AND product_id = %s", PRODUCT
    ) == (Decimal("4.0000"), Decimal("4248.00"))


async def test_a_credit_note_is_subtracted_once_from_the_sale_and_its_line(db):
    event = sale()
    note = credit(event["data"]["saleId"])
    await _send(db, SALES, event)
    await _send(db, SALES, note)
    await _send(db, SALES, note)

    assert await _one(db, "SELECT sale_count, total, cash_total, itbis FROM daily_sales") == (
        1, Decimal("1562.00"), Decimal("1562.00"), Decimal("162.00"))
    assert await _one(db, "SELECT quantity, total FROM daily_product_sales WHERE product_id = %s", PRODUCT) == (
        Decimal("1.0000"), Decimal("1062.00"))


async def test_a_credit_note_may_arrive_before_its_sale(db):
    event = sale()
    await _send(db, SALES, credit(event["data"]["saleId"]))
    assert await _one(db, "SELECT count(*) FROM sales") == (0,)
    await _send(db, SALES, event)
    assert await _one(db, "SELECT total FROM sales") == (Decimal("1562.00"),)


async def test_a_fully_credited_sale_no_longer_counts(db):
    event = sale()
    await _send(db, SALES, event)
    await _send(db, SALES, credit(event["data"]["saleId"], "all"))
    await _send(db, SALES, event)

    assert await _one(db, "SELECT count(*) FROM sales") == (0,)
    assert await _one(db, "SELECT count(*) FROM sale_lines") == (0,)
    assert await _one(db, "SELECT count(*) FROM sale_credits WHERE applied") == (1,)


async def test_invalid_event_is_skipped_without_writing(db):
    await _send(db, SALES, b"{no es json")
    bad = sale()
    bad["data"]["lines"] = []
    await _send(db, SALES, bad)

    assert await _one(db, "SELECT count(*) FROM processed_events") == (0,)


async def test_purchases_expenses_and_assets(db):
    for kind in ("PURCHASE", "EXPENSE", "ASSET"):
        await _send(db, PURCHASES, purchase(kind))

    assert await _one(db, "SELECT count(*) FROM purchases") == (3,)
    assert await _one(db, "SELECT count(*) FROM purchase_lines") == (2,)
    assert await _one(db, "SELECT expense_category FROM purchases WHERE type = 'EXPENSE'") == ("ELECTRICITY",)
    assert await _one(db, "SELECT document_count, total FROM daily_purchases WHERE type = 'ASSET'") == (
        1, Decimal("1180.00"))


async def test_supplier_notes_change_the_purchase_once_and_in_any_order(db):
    event = purchase("EXPENSE")
    purchase_id = event["data"]["purchaseId"]
    note = supplier_note(purchase_id)
    await _send(db, PURCHASES, note)
    assert await _one(db, "SELECT count(*) FROM daily_purchases") == (0,)

    await _send(db, PURCHASES, event)
    await _send(db, PURCHASES, note)
    await _send(db, PURCHASES, supplier_note(purchase_id, "DEBIT"))
    await _send(db, PURCHASES, supplier_note(purchase_id))
    # On the purchase's date; the invoice is kept.
    assert await _one(db, "SELECT day::text, document_count, net, itbis, total FROM daily_purchases") == (
        "2026-12-20", 1, Decimal("900.00"), Decimal("162.00"), Decimal("1062.00"))
    assert await _one(db, "SELECT total FROM purchases") == (Decimal("1180.00"),)


async def test_migrations_are_applied_only_once(db):
    async with db.connection() as connection:
        assert await migrate(connection) == []
