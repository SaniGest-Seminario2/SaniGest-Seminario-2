"""Permisos vigentes del usuario (``CheckPermissions`` de Company Service). Sin caché y **fail-closed**.

Se consultan en cada pregunta: un cambio de rol o una suspensión aplica en la siguiente.
"""

from collections.abc import Iterable
from dataclasses import dataclass

from app.clients.backends import BackendDenied, Backends, Caller
from app.grpc.generated import company_pb2 as pb


@dataclass(frozen=True)
class Access:
    role: str  # solo para métricas: los permisos deciden, el rol nunca
    permissions: frozenset[str]

    def allows(self, required: Iterable[str]) -> bool:
        return set(required) <= self.permissions


class CompanyPermissionClient:
    def __init__(self, backends: Backends):
        self._backends = backends

    async def access(self, caller: Caller, permissions: Iterable[str]) -> Access:
        """Lanza ``BackendDenied`` si no es miembro activo (sin ``COMPANY_READ``, que tienen todos los roles)."""
        wanted = sorted({"COMPANY_READ", *permissions})
        response = await self._backends.call(
            "check_permissions", pb.CheckPermissionsRequest(permissions=wanted), caller)
        granted = frozenset(d.permission for d in response.decisions if d.allowed and d.permission in wanted)
        if "COMPANY_READ" not in granted:
            raise BackendDenied
        return Access(pb.CompanyRole.Name(response.role).removeprefix("COMPANY_ROLE_"), granted)
