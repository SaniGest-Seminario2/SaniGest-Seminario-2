"""Implementation of ``sanigest.assistant.v1.AssistantService`` (``libraries/assistant-contract``).

``AuthenticationInterceptor`` already did the authentication (both JWTs). Each RPC first checks the current permissions
in Company Service. Neither the question nor the answer is ever logged.
"""

import logging
from collections.abc import Iterable
from contextlib import asynccontextmanager
from datetime import datetime
from zoneinfo import ZoneInfo

import grpc
import jwt

from app.assistant.agent import Agent, ModelUnavailable, Turn
from app.assistant.guards.limits import LimitExceeded, QuestionLimiter
from app.assistant.texts import catalog
from app.assistant.texts.english import translate
from app.clients.backends import (
    BackendDenied,
    BackendExhausted,
    BackendUnauthenticated,
    BackendUnavailable,
    Caller,
)
from app.clients.company_permissions import CompanyPermissionClient
from app.clients.question_quota import QuestionQuota
from app.config.settings import Settings
from app.grpc.generated import assistant_pb2 as pb
from app.grpc.generated import assistant_pb2_grpc
from app.security.tokens import extract_bearer_token

log = logging.getLogger(__name__)

MAX_QUESTION = 1000
MAX_HISTORY = 10
MAX_HISTORY_TEXT = 4000
_ROLES = {pb.CHAT_AUTHOR_USER: "user", pb.CHAT_AUTHOR_ASSISTANT: "assistant"}


def _suggestions(items: Iterable[catalog.Suggestion], english: bool) -> list[pb.Suggestion]:
    return [
        pb.Suggestion(
            label=translate(suggestion.label, english),
            prompt=translate(suggestion.text, english),
            complete=suggestion.complete,
        )
        for suggestion in items
    ]


def _english(request) -> bool:
    """Interface language of whoever asks. Not given, or one without a translation: Spanish."""
    return request.language == "en-US"


class AssistantServicer(assistant_pb2_grpc.AssistantServiceServicer):
    def __init__(self, settings: Settings, permissions: CompanyPermissionClient, quota: QuestionQuota,
                 agent: Agent):
        self._permissions = permissions
        self._quota = quota
        self._agent = agent
        self._limiter = QuestionLimiter(settings.questions_per_minute, settings.questions_per_day)
        self._timezone = ZoneInfo(settings.business_timezone)

    @staticmethod
    async def _caller(company_id: int, context) -> Caller:
        if company_id <= 0:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, "company_id: mustBePositive")
        metadata = dict(context.invocation_metadata() or ())
        return Caller(company_id, metadata["authorization"], metadata.get("x-correlation-id"))

    @staticmethod
    @asynccontextmanager
    async def _errors(context):
        try:
            yield
        except BackendDenied:
            await context.abort(grpc.StatusCode.PERMISSION_DENIED, "No access to this company")
        except BackendUnauthenticated:
            await context.abort(grpc.StatusCode.UNAUTHENTICATED, "Authentication required")
        except (LimitExceeded, BackendExhausted) as error:
            await context.abort(grpc.StatusCode.RESOURCE_EXHAUSTED, str(error))
        except ModelUnavailable as error:
            log.warning("The assistant could not answer: %s", error)
            await context.abort(grpc.StatusCode.UNAVAILABLE, "The assistant is not available")
        except BackendUnavailable:
            log.warning("Could not verify the permissions with Company Service")
            await context.abort(grpc.StatusCode.UNAVAILABLE, "The companies service is not available")

    async def GetCapabilities(self, request, context):
        caller = await self._caller(request.company_id, context)
        async with self._errors(context):
            access = await self._permissions.resolve_access(caller, catalog.PERMISSIONS)
        english = _english(request)
        return pb.CapabilitiesResponse(
            available=self._agent.available,
            starters=_suggestions(catalog.starter_suggestions(access), english),
            topics=[
                pb.Topic(
                    id=topic.id,
                    name=translate(topic.name, english),
                    suggestions=_suggestions(topic.suggestions, english),
                )
                for topic in catalog.allowed_topics(access)
            ],
        )

    async def Ask(self, request, context):
        caller = await self._caller(request.company_id, context)
        question = request.question.strip()
        if not 1 <= len(question) <= MAX_QUESTION:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT,
                                f"question: charactersBetween(min=1|max={MAX_QUESTION})")
        valid = all(
            message.author in _ROLES and message.text.strip() and len(message.text) <= MAX_HISTORY_TEXT
            for message in request.history
        )
        if len(request.history) > MAX_HISTORY or not valid:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT, "history: invalidConversation")
        history = [Turn(_ROLES[message.author], message.text) for message in request.history]
        async with self._errors(context):
            access = await self._permissions.resolve_access(caller, catalog.PERMISSIONS)
            self._limiter.check_limits(self._subject(caller))
            if not self._agent.available:
                raise ModelUnavailable("no ANTHROPIC_API_KEY or ASSISTANT_BASE_URL")
            async with self._quota.consume_question(caller):
                answer = await self._agent.ask(caller, access, question, history, datetime.now(self._timezone).date(),
                                               _english(request))
        return pb.AskResponse(
            answer=answer.text, outcome=pb.AnswerOutcome.Value(f"ANSWER_OUTCOME_{answer.outcome}"),
            links=[pb.AnswerLink(label=link.label, path=link.path) for link in answer.links],
            suggestions=_suggestions(answer.suggestions, _english(request)),
        )

    @staticmethod
    def _subject(caller: Caller) -> str:
        # Without verifying the signature: the interceptor already validated this same token.
        return jwt.decode(extract_bearer_token(caller.authorization), options={"verify_signature": False})["sub"]
