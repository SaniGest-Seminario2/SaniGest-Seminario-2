from datetime import date

import pytest

from app.assistant.texts.prompt import system_prompt
from tests.fakes import access


@pytest.mark.parametrize("today, lines", [
    (date(2026, 12, 24), ["este mes: desde 2026-12-01 hasta 2026-12-24",
                          "mes pasado completo: desde 2026-11-01 hasta 2026-11-30",
                          "con este mes: desde 2026-11-01 hasta 2026-11-24",
                          "esta semana: desde 2026-12-21 hasta 2026-12-24"]),
    # January crosses the year and March 31 does not exist in February.
    (date(2027, 1, 1), ["ayer: desde 2026-12-31 hasta 2026-12-31", "completo: desde 2026-12-01 hasta 2026-12-31"]),
    (date(2027, 3, 31), ["con este mes: desde 2027-02-01 hasta 2027-02-28"]),
])
def test_periods_are_given_already_computed(today, lines):
    prompt = system_prompt(access("OWNER"), today)
    assert [line for line in lines if line not in prompt] == []
