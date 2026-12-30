"""What the user can do in the company, as Company Service answered it."""

from collections.abc import Iterable
from dataclasses import dataclass


@dataclass(frozen=True)
class Access:
    role: str  # for metrics only: the permissions decide, the role never does
    permissions: frozenset[str]

    def allows(self, required: Iterable[str]) -> bool:
        return set(required) <= self.permissions
