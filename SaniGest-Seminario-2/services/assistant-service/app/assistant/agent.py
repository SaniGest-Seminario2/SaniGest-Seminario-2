"""Model -> tools -> model loop with the Claude API.

The model decides what to query; the code decides what it can query. Each requested tool is checked against the
allowed ones even if the model makes up a name, and the service builds the links and the suggestions.
"""

import asyncio
import json
import logging
import re
from collections.abc import Sequence
from dataclasses import dataclass, field
from datetime import date
from decimal import Decimal
from typing import Any, Literal

import anthropic
from pydantic import Field, ValidationError

from app.assistant.guards import figures
from app.assistant.texts import catalog
from app.assistant.texts.catalog import Suggestion
from app.assistant.texts.english import translate
from app.assistant.texts.prompt import system_prompt
from app.assistant.tools.base import Args, Context, Link, Tool
from app.assistant.tools.registry import TOOLS, allowed_tools
from app.clients.backends import (
    BackendDenied,
    BackendInvalid,
    BackendNotFound,
    Backends,
    BackendUnavailable,
    Caller,
)
from app.config.settings import Settings
from app.security.access import Access

log = logging.getLogger(__name__)

ANSWERED, NO_PERMISSION, NO_DATA = "ANSWERED", "NO_PERMISSION", "NO_DATA"
NOT_SUPPORTED, OFF_TOPIC = "NOT_SUPPORTED", "OFF_TOPIC"
MAX_LINKS = 3

_FALLBACK_BETA = "server-side-fallback-2026-07-01"
_REPORT = "informar_sin_respuesta"
_REASONS = {"sin_permiso": NO_PERMISSION, "sin_datos": NO_DATA, "no_disponible": NOT_SUPPORTED, "ajeno": OFF_TOPIC}
_DECLINED = "No puedo ayudarte con esa pregunta. Prueba con otra sobre tu negocio."
_EXPLAINED = {
    NO_PERMISSION: "Tu rol o el plan de tu empresa no incluye esa información. Consúltalo con un administrador.",
    NO_DATA: "No encontré datos para responder esa pregunta.",
    NOT_SUPPORTED: "Todavía no puedo consultar esa información.",
    OFF_TOPIC: _DECLINED,
}
_UNSUPPORTED = ("No puedo darte esa cifra: no la encontré en los datos que puedo consultar para ti. Puede que tu rol "
                "no la incluya. Prueba a preguntarlo de otra forma o revísalo en su pantalla.")
_UNREADABLE = "No pude preparar bien la respuesta. Prueba a preguntarlo de otra forma."
_RETRY_FIGURES = ("Estos importes de tu respuesta no están en los datos: {}. Escribe la respuesta otra vez, sin "
                  "mencionar este aviso. Copia los importes tal cual de los resultados, sin sumar filas. Si necesitas "
                  "otro dato, consulta su herramienta; si ninguna lo da, llama a informar_sin_respuesta.")
_RETRY_TEXT = "Escribiste una llamada en lugar de hacerla. Haz la llamada, o responde al usuario con un texto claro."


class ModelUnavailable(Exception):
    """Not configured, or the AI provider did not answer."""


class ReportArgs(Args):
    motivo: Literal["sin_permiso", "sin_datos", "no_disponible", "ajeno"]
    tema: Literal[catalog.TOPIC_IDS] | None = Field(default=None, description="Tema negado, si aplica")


@dataclass(frozen=True)
class Turn:
    role: Literal["user", "assistant"]
    text: str


@dataclass
class Answer:
    text: str
    outcome: str = ANSWERED
    links: list[Link] = field(default_factory=list)
    suggestions: list[Suggestion] = field(default_factory=list)


@dataclass
class _State:
    context: Context
    tools: dict[str, Tool]
    calls: int = 0
    outcome: str = ANSWERED
    topic: str | None = None
    links: list[Link] = field(default_factory=list)
    figures: set[Decimal] = field(default_factory=set)  # amounts the answer may state
    asked: set[Decimal] = field(default_factory=set)  # the ones the user wrote: valid if something was queried
    consulted: bool = False


def _definition(name: str, description: str, args: type[Args]) -> dict[str, Any]:
    schema = args.model_json_schema()
    schema.pop("title", None)
    return {"name": name, "description": description, "input_schema": schema}


def _definitions(tools: Sequence[Tool]) -> list[dict[str, Any]]:
    return [*(_definition(tool.name, tool.description, tool.args) for tool in tools),
            _definition(_REPORT, "Indica por qué no se puede responder la pregunta, o una parte de ella.", ReportArgs)]


def _plain(text: str) -> str:
    """The panel shows plain text: it removes the Markdown bold and headings the model may add anyway."""
    return re.sub(r"^#{1,6} +", "", re.sub(r"\*\*(.+?)\*\*", r"\1", text), flags=re.MULTILINE).strip()


_TOOL_NAME = re.compile(rf"\b(?:{'|'.join([*(tool.name for tool in TOOLS), _REPORT])})\b")


_TOOL_SENTENCE = re.compile(rf"[^.\n]*{_TOOL_NAME.pattern}[^.\n]*\.?")


def _is_call(text: str) -> bool:
    """A small model sometimes writes the tool call instead of making it."""
    return bool(re.match(r"(?:```\w*\s*)?\[?\s*\{", text))


def _after_fallback(content: Sequence[Any]) -> tuple[list[Any], list[Any]]:
    """What to return to the API and which blocks to run. Only the text is left of what came before a model fallback."""
    last = max((index for index, block in enumerate(content) if block.type == "fallback"), default=-1)
    return [*(block for block in content[:last + 1] if block.type in ("text", "fallback")), *content[last + 1:]], [
        block for block in content[last + 1:] if block.type == "tool_use"]


class Agent:
    def __init__(self, settings: Settings, backends: Backends, client: anthropic.AsyncAnthropic | None = None):
        self._settings = settings
        self._backends = backends
        self._client = client
        if client is None and settings.base_url:
            # The real key is never sent to a server that is not Claude's.
            self._client = anthropic.AsyncAnthropic(api_key="local", base_url=settings.base_url)
        elif client is None and settings.anthropic_api_key:
            self._client = anthropic.AsyncAnthropic(api_key=settings.anthropic_api_key)

    @property
    def available(self) -> bool:
        return self._client is not None

    async def ask(self, caller: Caller, access: Access, question: str, history: Sequence[Turn], today: date,
                  english: bool = False) -> Answer:
        if self._client is None:
            raise ModelUnavailable("no ANTHROPIC_API_KEY or ASSISTANT_BASE_URL")
        tools = allowed_tools(access)
        state = _State(Context(self._backends, caller, access, today, english), {tool.name: tool for tool in tools})
        try:
            async with asyncio.timeout(self._settings.answer_timeout):
                text = await self._loop(state, _definitions(tools), system_prompt(access, today, english),
                                        question, history)
        except TimeoutError:
            raise ModelUnavailable("tiempo agotado") from None
        except (anthropic.AuthenticationError, anthropic.PermissionDeniedError, anthropic.NotFoundError) as error:
            log.error("Invalid AI provider configuration: %s (check ANTHROPIC_API_KEY and ASSISTANT_MODEL)",
                      type(error).__name__)
            raise ModelUnavailable(type(error).__name__) from None
        except anthropic.APIStatusError as error:
            log.warning("The AI provider answered %s (request_id=%s)", error.status_code, error.request_id)
            raise ModelUnavailable(type(error).__name__) from None
        except anthropic.APIConnectionError as error:
            raise ModelUnavailable(type(error).__name__) from None

        # Without the question's text: it is enough to know what is asked and cannot be answered, and with which role.
        log.info("Pregunta atendida: outcome=%s, topic=%s, role=%s, tools=%s", state.outcome, state.topic or "-",
                 access.role, state.calls)
        suggestions = [] if state.outcome == ANSWERED else catalog.alternative_suggestions(access, state.topic)
        links = [Link(translate(link.label, english), link.path) for link in state.links[:MAX_LINKS]]
        return Answer(text, state.outcome, links, suggestions)

    async def _loop(self, state: _State, tools: list[dict], system: str, question: str, history: Sequence[Turn]) -> str:
        messages: list[dict[str, Any]] = [{"role": past_turn.role, "content": past_turn.text} for past_turn in history]
        while messages and messages[0]["role"] == "assistant":
            messages.pop(0)
        messages.append({"role": "user", "content": question})
        state.asked = figures.extract_amounts(question)
        for turn in history:
            if turn.role == "assistant":
                state.figures |= figures.extract_amounts(turn.text)
        retried = False

        for round_ in range(self._settings.max_rounds):
            last = round_ == self._settings.max_rounds - 1
            response = await self._create(tools, system, messages, final=last)
            if response.stop_reason == "refusal":
                state.outcome, state.topic = OFF_TOPIC, None
                return translate(_DECLINED, state.context.english)
            content, calls = _after_fallback(response.content)
            if response.stop_reason != "tool_use" or not calls:
                raw = _plain("\n".join(block.text for block in content if block.type == "text"))
                if not raw:
                    raise ModelUnavailable(f"empty response ({response.stop_reason})")
                # «Puedes usar detalle_de_cuenta_por_cobrar»: that sentence is no use to the user.
                text = raw if _is_call(raw) else _TOOL_SENTENCE.sub("", raw).strip()
                problem = self._problem(state, text)
                if problem is None:
                    return text
                reason, retry, shown = problem
                if retried or last or state.outcome != ANSWERED:
                    log.warning("Respuesta descartada: %s", reason)
                    if state.outcome == ANSWERED:
                        state.outcome = NO_DATA
                        return translate(shown, state.context.english)
                    return translate(_EXPLAINED[state.outcome], state.context.english)
                retried = True
                messages += [{"role": "assistant", "content": content},
                             {"role": "user", "content": retry}]
                continue
            messages.append({"role": "assistant", "content": content})
            results = await asyncio.gather(*(self._run(state, call) for call in calls))
            messages.append({"role": "user", "content": list(results)})
        raise ModelUnavailable("demasiadas vueltas")

    @staticmethod
    def _problem(state: _State, text: str) -> tuple[str, str, str] | None:
        """If a text cannot be shown: reason for the log (without quoting it), the notice to the model and the reply."""
        if not text or _is_call(text):
            reason = re.search(rf'{_REPORT}.*?"motivo"\s*:\s*"(\w+)"', text, re.DOTALL)
            if reason and reason[1] in _REASONS:
                state.outcome = _REASONS[reason[1]]
                topic = re.search(r'"tema"\s*:\s*"(\w+)"', text)
                state.topic = topic[1] if topic and topic[1] in catalog.TOPIC_IDS else None
            return "contiene texto técnico", _RETRY_TEXT, _UNREADABLE
        valid = state.figures | (state.asked | {Decimal(0)} if state.consulted else set())
        if wrong := figures.unsupported_amounts(text, valid):
            return ("contiene importes que ninguna herramienta devolvió", _RETRY_FIGURES.format("; ".join(wrong)),
                    _UNSUPPORTED)
        return None

    async def _create(self, tools: list[dict], system: str, messages: list[dict], final: bool):
        if self._settings.base_url:
            # Ollama does not support tool_choice, caching or model fallback: the last round goes without tools.
            return await self._client.beta.messages.create(
                model=self._settings.model, max_tokens=self._settings.max_tokens, system=system,
                tools=[] if final else tools, messages=messages, thinking={"type": "disabled"})
        extra: dict[str, Any] = {}
        # If the model's safeguards reject a question by mistake, another model handles it in the same call.
        if not self._settings.model.startswith("claude-haiku"):  # Haiku does not support it
            extra = {"betas": [_FALLBACK_BETA], "fallbacks": "default"}
        if final:
            extra["tool_choice"] = {"type": "none"}  # last round: answer with what was already queried
        return await self._client.beta.messages.create(
            model=self._settings.model, max_tokens=self._settings.max_tokens, system=system, tools=tools,
            messages=messages, output_config={"effort": self._settings.effort}, cache_control={"type": "ephemeral"},
            **extra)

    async def _run(self, state: _State, call) -> dict[str, Any]:
        data, failed = await self._execute(state, call.name, call.input)
        return {"type": "tool_result", "tool_use_id": call.id, "is_error": failed,
                "content": json.dumps(data, ensure_ascii=False, default=str)}

    async def _execute(self, state: _State, name: str, raw: Any) -> tuple[dict[str, Any], bool]:
        try:
            if name == _REPORT:
                report = ReportArgs.model_validate(raw)
                state.outcome, state.topic = _REASONS[report.motivo], report.tema
                return {"registrado": True}, False
            tool = state.tools.get(name)
            if tool is None:
                return {"error": "Herramienta no disponible para este usuario"}, True
            state.calls += 1
            if state.calls > self._settings.max_tool_calls:
                return {"error": "Demasiadas consultas: responde con lo que ya tienes"}, True
            result = await tool.run(state.context, tool.args.model_validate(raw))
        except ValidationError as error:
            return {
                "error": "; ".join(
                    f"{'.'.join(map(str, problem['loc']))}: {problem['msg']}" for problem in error.errors()
                )
            }, True
        except BackendDenied:
            # The permissions changed halfway through the question, or the service is stricter than the catalog.
            state.outcome, state.topic = NO_PERMISSION, state.tools[name].topic
            return {"error": "Sin permiso para ver esta información"}, True
        except BackendNotFound:
            return {"error": "No existe"}, True
        except BackendInvalid as error:
            return {"error": str(error)}, True
        except BackendUnavailable:
            return {"error": "Ese dato no está disponible ahora; no es un problema de permisos"}, True
        state.consulted |= tool.topic != "help"
        state.figures.update(figures.known_amounts(result.data))
        state.links.extend(link for link in result.links if link not in state.links)
        return ({"sin_resultados": True} if result.empty else {}) | result.data, False
