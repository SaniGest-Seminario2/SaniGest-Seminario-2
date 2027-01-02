"""Questions per month that the company's plan includes. Company Service counts them, atomically."""

import logging
from contextlib import asynccontextmanager

from app.clients.backends import Backends, Caller
from app.grpc.generated import company_pb2 as pb

log = logging.getLogger(__name__)


class QuestionQuota:
    def __init__(self, backends: Backends):
        self._backends = backends

    @asynccontextmanager
    async def consume_question(self, caller: Caller):
        """Counts the question (``BackendExhausted`` if none are left) and returns it if it could not be answered."""
        await self._backends.call("use_question", pb.UseAssistantQuestionRequest(), caller)
        try:
            yield
        except Exception:
            try:
                await self._backends.call("return_question", pb.ReturnAssistantQuestionRequest(), caller)
            except Exception as error:
                log.warning(
                    "Could not give the question back (company_id=%s): %s", caller.company_id, type(error).__name__
                )
            raise
