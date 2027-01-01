from decimal import Decimal as D

import pytest

from app.assistant.guards.figures import extract_amounts, known_amounts, unsupported_amounts


@pytest.mark.parametrize("text, expected", [
    ("Vendieron RD$ 1,234.50.", {"1234.50"}), ("RD$1.234,50 y RD$ -5", {"1234.50", "5"}),
    ("son 15000 pesos", {"15000"}), ("total 15,000", {"15000"}), ("total 90.00", {"90"}),
    ("RD$ 15 mil", {"15000"}), ("2 millones de pesos", {"2000000"}), ("RD$ 15 thousand", {"15000"}),
    ("RD$2.5M", {"2500000"}), ("15k pesos", {"15000"}), ("2 million Dominican pesos", {"2000000"}),
    ("RD$ 300 más", {"300"}), ("$200, $300", {"200", "300"}),
    ("5 facturas el 2026-12-24, FAC-000016, 24/12/2026, -13.5 %, 18.00%, 3 unidades", set()),
])
def test_amounts_in_a_text(text, expected):
    assert extract_amounts(text) == {D(amount) for amount in expected}


def test_known_reads_values_and_help_texts_but_not_ids_or_dates():
    data = {"a": "-33476.60", "b": [{"c": 3, "id": "11111111-1111-4111-8111-111111111111", "f": "2026-12-01"}],
            "d": True, "e": None, "g": "cuesta RD$ 990.00"}
    assert set(known_amounts(data)) == {D("33476.60"), D(3), D(990)}


@pytest.mark.parametrize("text, blocked", [
    ("RD$ 214,848.50", False), ("unos RD$ 214,849", False), ("bajó RD$ -214,848.50", False), ("Hola", False),
    ("RD$ 214,848.51", True), ("RD$ 214,848.50 y RD$ 7.00", True), ("quince mil pesos", True),
    ("two hundred pesos", True), ("RD$ 215 mil", True),
])
def test_only_figures_in_the_data_are_supported(text, blocked):
    assert bool(unsupported_amounts(text, {D("214848.50")})) is blocked
