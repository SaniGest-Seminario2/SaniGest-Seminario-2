from decimal import Decimal

import pytest
from pydantic import ValidationError

from app.contracts.purchase_recorded import parse_purchase
from app.contracts.sale_credited import parse_credit
from app.contracts.sale_recorded import parse_sale
from app.contracts.supplier_note import parse_supplier_note
from tests.fixtures import credit, encode, purchase, sale, supplier_note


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


def test_sales_and_credits_with_the_accounting_fields_are_read():
    payload = sale()
    payload["data"].update(paymentMethod="CASH", accountId="7c9e6679-7425-40de-944b-e07fc1f90ae7", legalTip="0.00")
    payload["data"]["lines"][0].update(itbisRate="18.00", itbisExempt=False)
    assert parse_sale(encode(payload)).data.total == Decimal("2624.00")

    note = credit(payload["data"]["saleId"])
    note["data"].update(balanceReduced="0.00", refunded=note["data"]["total"], restocked=True, itbisExcluded=False)
    note["data"]["lines"][0].update(itemType="PRODUCT")
    assert parse_credit(encode(note)).data.total == Decimal(note["data"]["total"])


def test_purchases_and_notes_with_the_accounting_fields_are_read():
    payload = purchase("EXPENSE")
    payload["data"].update(itbisDeductible="100.00", itbisProportional="0.00", itbisToCost="80.00", legalTip="0.00")
    assert parse_purchase(encode(payload)).data.expense_category == "ELECTRICITY"

    note = supplier_note(payload["data"]["purchaseId"])
    note["data"].update(itbisDeductible="18.00", goodsReturned=False, assetCategory=None)
    assert parse_supplier_note(encode(note)).data.total == Decimal("118.00")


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
