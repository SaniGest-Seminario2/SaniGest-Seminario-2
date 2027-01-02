"""Whatever order Kafka delivers the events in, and however many times, the sale ends up the same."""

import asyncio
import uuid
from decimal import Decimal

from hypothesis import HealthCheck, Phase, given, settings
from hypothesis import strategies as st

from app.contracts.sale_credited import parse_credit
from app.contracts.sale_recorded import parse_sale
from app.projections.credits import apply_credit
from app.projections.sales import apply_sale
from tests.fixtures import credit, encode, sale

KEYS = ("subtotal", "discount", "itbis", "total")

cents = st.one_of(st.integers(1, 5), st.integers(1, 99_999_999))


def _amounts(net: int, itbis: int) -> dict[str, str]:
    values = (net, 0, itbis, net + itbis)
    return {key: str(Decimal(value) / 100) for key, value in zip(KEYS, values, strict=True)}


@st.composite
def events(draw) -> tuple[dict, list[dict], list[int]]:
    """A sale, its credit notes and the order of delivery: positions in ``[sale, *notes]``, some repeated."""
    sold = draw(st.lists(st.tuples(st.integers(1, 5), cents, cents), min_size=1, max_size=3))
    event = sale()
    template = event["data"]["lines"][0]
    event["data"]["lines"] = [
        {**template, "quantity": str(sold_quantity), **_amounts(net, itbis)} for sold_quantity, net, itbis in sold
    ]
    event["data"].update(_amounts(sum(sold_line[1] for sold_line in sold), sum(sold_line[2] for sold_line in sold)))

    notes = []
    left = [list(line) for line in sold]
    for _ in range(draw(st.integers(0, 3))):
        lines = []
        for number, line in enumerate(left, start=1):
            quantity = draw(st.integers(0, line[0]))
            if quantity == 0:
                continue
            # The note that takes what is left of the line takes all its amount.
            part = [amount if quantity == line[0] else draw(st.integers(0, amount)) for amount in line[1:]]
            line[:] = [line[0] - quantity, line[1] - part[0], line[2] - part[1]]
            lines.append((number, quantity, *part))
        if sum(line[2] + line[3] for line in lines) == 0:
            continue
        note = credit(event["data"]["saleId"])
        note["data"].update(
            _amounts(sum(credited_line[2] for credited_line in lines), sum(credited_line[3] for credited_line in lines))
        )
        note["data"]["lines"] = [{"saleLine": line_number, "quantity": str(credited_quantity), **_amounts(net, itbis)}
                                 for line_number, credited_quantity, net, itbis in lines]
        notes.append(note)
    positions = list(range(len(notes) + 1))
    repeated = draw(st.lists(st.sampled_from(positions), max_size=3))
    return event, notes, draw(st.permutations(positions + repeated))


async def _state(connection, sale_id: uuid.UUID) -> tuple:
    async def rows(sql: str) -> list:
        return await (await connection.execute(sql, (sale_id,))).fetchall()

    return (
        await rows("SELECT subtotal, discount, itbis, total FROM sales WHERE sale_id = %s"),
        await rows("SELECT line_no, quantity, subtotal, itbis, total FROM sale_lines WHERE sale_id = %s ORDER BY 1"),
        await rows("SELECT total, applied, sale_date FROM sale_credits WHERE sale_id = %s ORDER BY credit_note_id"),
    )


async def _check(pool, case) -> None:
    event, notes, order = case
    parsed = [parse_sale(encode(event)), *(parse_credit(encode(note)) for note in notes)]
    sale_id = parsed[0].data.sale_id

    async def deliver(connection, positions) -> tuple:
        for position in positions:
            await (apply_sale if position == 0 else apply_credit)(connection, parsed[position])
        return await _state(connection, sale_id)

    async with pool.connection() as connection:
        async with connection.transaction(force_rollback=True):
            expected = await deliver(connection, range(len(parsed)))
        async with connection.transaction(force_rollback=True):
            assert await deliver(connection, order) == expected

    sold = Decimal(event["data"]["total"]) - sum(Decimal(note["data"]["total"]) for note in notes)
    assert expected[0] == [] if sold == 0 else expected[0][0][3] == sold
    assert sum((line[4] for line in expected[1]), Decimal(0)) == sold


# Almost all the time goes in waiting for PostgreSQL, so each example checks several sales at once: 50 x 20 = 1,000.
# print_blob: a failure prints the line that repeats it. Without shrinking, which takes five minutes here: a sale is
# small already, and the failure names the one that broke.
@settings(max_examples=50, deadline=None, print_blob=True, phases=[Phase.explicit, Phase.reuse, Phase.generate],
          suppress_health_check=[HealthCheck.too_slow, HealthCheck.data_too_large, HealthCheck.large_base_example])
@given(cases=st.lists(events(), min_size=20, max_size=20))
async def test_the_order_and_the_repetitions_do_not_change_the_sale(pool, cases):
    results = await asyncio.gather(*(_check(pool, case) for case in cases), return_exceptions=True)
    for case, error in zip(cases, results, strict=True):
        if error is not None:
            error.add_note(f"Sale, credit notes and order of delivery: {case}")
            raise error
