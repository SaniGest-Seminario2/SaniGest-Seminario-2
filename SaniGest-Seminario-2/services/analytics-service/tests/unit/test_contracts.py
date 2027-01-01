from decimal import Decimal

import pytest
from pydantic import ValidationError

from app.contracts.purchase_recorded import parse_purchase
from app.contracts.sale_recorded import parse_sale
from tests.fixtures import encode, purchase, sale


def test_sale_amounts_are_decimals_not_floats():
    event = parse_sale(encode(sale()))
    assert event.data.total == Decimal("2624.00")
    assert isinstance(event.data.lines[0].quantity, Decimal)
    assert event.data.lines[1].item_type == "SERVICE"


def test_unknown_fields_are_ignored():
    payload = sale()
    payload["data"]["somethingNew"] = 1
    payload["data"]["lines"][0]["color"] = "azul"
    assert parse_sale(encode(payload)).data.company_id == 10


@pytest.mark.parametrize("mutate", [
    lambda payload: payload.update(eventVersion=2),
    lambda payload: payload.update(eventType="billing.invoice.issued"),
    lambda payload: payload["data"].update(lines=[]),
    lambda payload: payload["data"].update(companyId=0),
    lambda payload: payload["data"].update(total="no-es-un-numero"),
])
def test_invalid_sales_are_rejected(mutate):
    payload = sale()
    mutate(payload)
    with pytest.raises(ValidationError):
        parse_sale(encode(payload))


def test_expense_without_lines_and_asset_without_product():
    expense = parse_purchase(encode(purchase("EXPENSE")))
    assert expense.data.lines == []
    assert expense.data.expense_category == "ELECTRICITY"

    asset = parse_purchase(encode(purchase("ASSET")))
    assert asset.data.lines[0].product_id is None
