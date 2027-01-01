"""What every tool receives, returns and declares."""

from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from datetime import date
from typing import Any

from pydantic import BaseModel, ConfigDict

from app.clients.backends import Backends, Caller
from app.security.access import Access

ROWS = 10


@dataclass(frozen=True)
class Link:
    label: str
    path: str


@dataclass
class Result:
    data: dict[str, Any]
    links: list[Link] = field(default_factory=list)
    empty: bool = False


@dataclass(frozen=True)
class Context:
    backends: Backends
    caller: Caller
    access: Access
    today: date
    english: bool = False

    async def call(self, name: str, request):
        return await self.backends.call(name, request, self.caller)


class Args(BaseModel):
    model_config = ConfigDict(extra="forbid")


@dataclass(frozen=True)
class Tool:
    name: str
    topic: str
    permissions: frozenset[str]
    description: str
    args: type[Args]
    run: Callable[[Context, Any], Awaitable[Result]]
