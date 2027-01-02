"""Assistant in English: no fixed text left untranslated and the same guarantees as in Spanish."""

import re
from datetime import date
from pathlib import Path

import pytest

from app.assistant import agent as agent_module
from app.assistant import tools
from app.assistant.agent import NO_PERMISSION, Agent
from app.assistant.texts import catalog, english, help_guide
from app.assistant.texts.english import translate
from app.assistant.texts.prompt import system_prompt
from app.clients.backends import Caller
from app.config.settings import Settings
from tests.fakes import FakeBackends, FakeModel, access, reply, text, use

TODAY = date(2026, 12, 24)
MONTH = {"desde": "2026-12-01", "hasta": "2026-12-24"}


def fixed_texts() -> set[str]:
    suggestions = [suggestion for topic in catalog.TOPICS for suggestion in topic.suggestions]
    sources = (source.read_text(encoding="utf-8") for source in Path(tools.__file__).parent.glob("*.py"))
    links = [link for source in sources for link in re.findall(r'Link\("([^"]+)"', source)]
    return {
        *(topic.name for topic in catalog.TOPICS),
        catalog.HELP_NAME,
        *(suggestion.label for suggestion in suggestions),
        *(suggestion.text for suggestion in suggestions),
        *(article.question for article in help_guide.ARTICLES),
        *links,
        *agent_module._EXPLAINED.values(),
        agent_module._UNSUPPORTED,
        agent_module._UNREADABLE,
    }


def test_every_fixed_text_is_translated_and_none_is_left_over():
    assert set(english.TEXTS) == fixed_texts()
    assert set(english.ARTICLES) == {article.id for article in help_guide.ARTICLES}


def test_incomplete_suggestions_keep_the_space_where_the_user_types():
    for spanish, translated in english.TEXTS.items():
        assert spanish.endswith(" ") == translated.endswith(" "), spanish


def test_names_in_links_are_not_translated():
    assert translate("Ver FAC-000016", True) == "View FAC-000016"
    assert translate("Ver Colmado Ana", True) == "View Colmado Ana"
    assert translate("Ver Colmado Ana", False) == "Ver Colmado Ana"


async def ask(role, *replies, question="How much did we sell?"):
    model = FakeModel(*replies)
    answer = await Agent(Settings(), FakeBackends(role), client=model).ask(
        Caller(10, "Bearer x"), access(role), question, [], TODAY, english=True)
    return answer, model


async def test_answers_and_links_in_english():
    answer, model = await ask("OWNER", reply(use("resumen_de_ventas", **MONTH)),
                              reply(text("You sold RD$ 1,200.00 this month.")))
    assert (answer.text, answer.outcome) == ("You sold RD$ 1,200.00 this month.", "ANSWERED")
    assert [link.label for link in answer.links] == ["View sales"]
    assert "Answer only in English" in model.sent[0]["system"]


async def test_the_guide_gives_the_english_names_of_screens_and_buttons():
    answer, model = await ask("OWNER", reply(use("guia_de_uso", articulo="registrar_cobro")), reply(text("Click it.")))
    assert '"Record payment"' in model.results()[0]["respuesta"]
    assert [link.label for link in answer.links] == ["Go to Accounts receivable"]


@pytest.mark.parametrize("invented", ["You sold RD$ 15,000.00.", "You sold fifteen thousand pesos.",
                                      "You sold RD$ 15 thousand.", "You sold 15K pesos."])
async def test_an_invented_amount_is_never_shown(invented):
    answer, _ = await ask("CASHIER", reply(text(invented)))
    assert answer.outcome == "NO_DATA" and answer.text.startswith("I can’t give you that amount")


async def test_denials_and_refusals_in_english():
    call = '{"name": "informar_sin_respuesta", "arguments": {"motivo": "sin_permiso", "tema": "sales"}}'
    answer, _ = await ask("CASHIER", reply(text(call)))
    assert (answer.outcome, answer.text[:9]) == (NO_PERMISSION, "Your role")
    answer, _ = await ask("OWNER", reply(stop="refusal"))
    assert answer.text.startswith("I can’t help")


def test_only_the_language_rules_change():
    spanish, translated = (
        system_prompt(access("CASHIER"), TODAY, english_mode).splitlines() for english_mode in (False, True)
    )
    changed = [line for line in translated[:len(spanish)] if line not in spanish]
    assert len(changed) == 2 and "January 5, 2027" in changed[1]
    assert translated[-1] == "- Answer only in English."
    assert "inglés" not in "\n".join(spanish)
