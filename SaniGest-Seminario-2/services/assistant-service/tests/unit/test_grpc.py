"""Real gRPC server (free port) with simulated services and model."""

import grpc
import pytest

from app.assistant.agent import Agent
from app.clients.backends import BackendExhausted, BackendUnavailable
from app.clients.company_permissions import CompanyPermissionClient
from app.clients.question_quota import QuestionQuota
from app.config.settings import Settings
from app.grpc.generated import assistant_pb2 as pb
from app.grpc.generated import assistant_pb2_grpc
from app.grpc.server import create_server
from app.grpc.servicer import AssistantServicer
from app.security.interceptor import AuthenticationInterceptor
from app.security.tokens import TokenValidator
from tests.fakes import FakeBackends, FakeModel, reply, text
from tests.tokens import ISSUER, FakeJwks, service_token, user_token

SETTINGS = Settings(KEYCLOAK_ISSUER_URI=ISSUER, ASSISTANT_QUESTIONS_PER_MINUTE=2)


@pytest.fixture
async def start():
    opened = []

    async def _start(role, model=None):
        backends = FakeBackends(role)
        agent = Agent(SETTINGS, backends, client=model)
        server, port = create_server(AssistantServicer(SETTINGS, CompanyPermissionClient(backends),
                                                       QuestionQuota(backends), agent),
                                     AuthenticationInterceptor(TokenValidator(SETTINGS, jwks_client=FakeJwks())), 0,
                                     host="127.0.0.1")
        await server.start()
        channel = grpc.aio.insecure_channel(f"127.0.0.1:{port}")
        opened.append((channel, server))
        return assistant_pb2_grpc.AssistantServiceStub(channel), backends

    yield _start
    for channel, server in opened:
        await channel.close()
        await server.stop(0)


def auth(user=None, service=None):
    return [("authorization", f"Bearer {user or user_token()}"),
            ("x-service-authorization", f"Bearer {service or service_token()}")]


async def code_of(call) -> grpc.StatusCode:
    with pytest.raises(grpc.aio.AioRpcError) as raised:
        await call
    return raised.value.code()


async def test_capabilities_of_a_cashier(start):
    stub, _ = await start("CASHIER")
    response = await stub.GetCapabilities(pb.GetCapabilitiesRequest(company_id=10), metadata=auth())
    assert not response.available  # without ANTHROPIC_API_KEY
    assert [topic.id for topic in response.topics] == [
        "day",
        "receivables",
        "invoices",
        "customers",
        "products",
        "help",
    ]
    assert [suggestion.label for suggestion in response.starters][0] == "¿Qué debo atender hoy?"
    assert not next(
        suggestion for topic in response.topics if topic.id == "customers" for suggestion in topic.suggestions
    ).complete


async def test_capabilities_and_suggestions_in_english(start):
    stub, _ = await start("CASHIER", FakeModel(reply(stop="refusal")))
    for language, name, find in (("en-US", "Invoices", "Find invoice FAC-"), ("", "Facturas", "Busca la factura FAC-"),
                                 ("fr-FR", "Facturas", "Busca la factura FAC-")):
        response = await stub.GetCapabilities(
            pb.GetCapabilitiesRequest(company_id=10, language=language), metadata=auth()
        )
        topic = next(candidate for candidate in response.topics if candidate.id == "invoices")
        assert (topic.name, topic.suggestions[0].prompt) == (name, find)
    response = await stub.Ask(pb.AskRequest(company_id=10, question="hi", language="en-US"), metadata=auth())
    assert response.answer.startswith("I can’t help")
    assert response.suggestions[0].label == "What needs my attention today?"


async def test_ask_and_limit(start):
    stub, backends = await start("OWNER", FakeModel(reply(text("Hola"))))
    request = pb.AskRequest(company_id=10, question=" hola ")
    for _ in range(2):
        response = await stub.Ask(request, metadata=auth())
        assert (response.answer, response.outcome) == ("Hola", pb.ANSWER_OUTCOME_ANSWERED)
    assert all(request_.company_id == 10 for _, request_ in backends.requests)
    assert await code_of(stub.Ask(request, metadata=auth())) == grpc.StatusCode.RESOURCE_EXHAUSTED
    other = user_token(sub="otro-usuario")
    assert (await stub.Ask(request, metadata=auth(user=other))).answer == "Hola"


async def test_a_question_counts_against_the_plan_only_if_it_is_answered(start):
    stub, backends = await start("OWNER", FakeModel(reply(text("Hola"))))
    request = pb.AskRequest(company_id=10, question="hola")
    await stub.Ask(request, metadata=auth())
    assert backends.names().count("use_question") == 1 and "return_question" not in backends.names()

    backends.fail["use_question"] = BackendExhausted("La empresa ya usó las 30 preguntas")
    with pytest.raises(grpc.aio.AioRpcError) as raised:
        await stub.Ask(request, metadata=auth())
    assert (raised.value.code(), raised.value.details()) == (
        grpc.StatusCode.RESOURCE_EXHAUSTED, "La empresa ya usó las 30 preguntas")

    broken, backends = await start("OWNER", FakeModel(reply(text(""))))
    assert await code_of(broken.Ask(request, metadata=auth())) == grpc.StatusCode.UNAVAILABLE
    assert backends.names().count("return_question") == 1


async def test_requires_both_identities_and_membership(start):
    stub, backends = await start("OWNER", FakeModel(reply(text("Hola"))))
    request = pb.AskRequest(company_id=10, question="hola")
    assert await code_of(stub.Ask(request, metadata=auth()[:1])) == grpc.StatusCode.UNAUTHENTICATED
    assert await code_of(stub.Ask(request, metadata=auth(service=service_token(azp="otro")))) == (
        grpc.StatusCode.PERMISSION_DENIED)
    backends.permissions = frozenset()  # suspended or from another company
    assert await code_of(stub.Ask(request, metadata=auth())) == grpc.StatusCode.PERMISSION_DENIED
    backends.fail["check_permissions"] = BackendUnavailable()
    assert await code_of(stub.Ask(request, metadata=auth())) == grpc.StatusCode.UNAVAILABLE


async def test_without_a_key_it_is_unavailable(start):
    stub, _ = await start("OWNER")
    call = stub.Ask(pb.AskRequest(company_id=10, question="hola"), metadata=auth())
    assert await code_of(call) == grpc.StatusCode.UNAVAILABLE


@pytest.mark.parametrize("request_", [
    pb.AskRequest(company_id=0, question="hola"),
    pb.AskRequest(company_id=10, question="  "),
    pb.AskRequest(company_id=10, question="x" * 1001),
    pb.AskRequest(company_id=10, question="hola", history=[pb.ChatMessage(text="sin autor")]),
    pb.AskRequest(company_id=10, question="hola", history=[pb.ChatMessage(author=1, text="x")] * 11),
])
async def test_invalid_requests(start, request_):
    stub, _ = await start("OWNER", FakeModel(reply(text("Hola"))))
    assert await code_of(stub.Ask(request_, metadata=auth())) == grpc.StatusCode.INVALID_ARGUMENT
