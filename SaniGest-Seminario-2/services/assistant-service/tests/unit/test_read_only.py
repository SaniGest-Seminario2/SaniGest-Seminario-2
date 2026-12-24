"""El asistente no puede escribir: ni por su cliente ni por lo que cada servicio le autoriza."""

import yaml

from app.clients.backends import METHODS
from app.grpc.generated import (
    assistant_pb2,
    company_pb2,
    customer_pb2,
    invoice_pb2,
    movement_pb2,
    product_pb2,
    receivable_pb2,
    sale_pb2,
)
from tests.fakes import REPO

PROTOS = (company_pb2, customer_pb2, product_pb2, invoice_pb2, receivable_pb2, sale_pb2, movement_pb2)


def _used(channel: str) -> set[str]:
    full = {s.name: s.full_name for p in PROTOS for s in p.DESCRIPTOR.services_by_name.values()}
    return {f"{full[stub.__name__.removesuffix('Stub')]}/{method}"
            for c, stub, method in METHODS.values() if c == channel}


def _granted(service: str) -> set[str]:
    config = yaml.safe_load((REPO / "config-data" / f"{service}-service.yml").read_text(encoding="utf-8"))
    callers = config["sanigest"]["security"]["service-auth"]["callers"]
    return next(set(c["methods"]) for c in callers if c["client-id"] == "sanigest-assistant-service")


def test_only_reads():
    for _, _, method in METHODS.values():
        assert method.startswith(("Get", "List")) or method == "CheckPermissions"


def test_each_service_grants_exactly_what_is_used():
    for service in ("company", "customer", "catalog", "billing"):
        assert _granted(service) == _used(service), service


def test_the_api_has_no_write_operation():
    methods = {m.name for m in assistant_pb2.DESCRIPTOR.services_by_name["AssistantService"].methods}
    assert methods == {"GetCapabilities", "Ask"}
