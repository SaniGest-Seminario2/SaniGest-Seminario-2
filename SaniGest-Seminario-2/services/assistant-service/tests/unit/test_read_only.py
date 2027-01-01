"""The assistant cannot write, neither through its client nor through what each service authorizes it
to do.

Only exception: counting the questions the plan includes.
"""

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
    full = {
        service.name: service.full_name for proto in PROTOS for service in proto.DESCRIPTOR.services_by_name.values()
    }
    return {f"{full[stub.__name__.removesuffix('Stub')]}/{method}"
            for method_channel, stub, method in METHODS.values() if method_channel == channel}


def _granted(service: str) -> set[str]:
    config = yaml.safe_load((REPO / "config-data" / f"{service}-service.yml").read_text(encoding="utf-8"))
    callers = config["sanigest"]["security"]["service-auth"]["callers"]
    return next(set(caller["methods"]) for caller in callers if caller["client-id"] == "sanigest-assistant-service")


def test_only_reads():
    writes = {method for _, _, method in METHODS.values()
              if not method.startswith(("Get", "List")) and method != "CheckPermissions"}
    assert writes == {"UseAssistantQuestion", "ReturnAssistantQuestion"}


def test_the_model_cannot_touch_the_question_counter():
    sources = list((REPO / "services/assistant-service/app/assistant/tools").glob("*.py"))
    assert sources
    for source in sources:
        content = source.read_text(encoding="utf-8")
        assert "use_question" not in content and "return_question" not in content, source.name


def test_each_service_grants_exactly_what_is_used():
    for service in ("company", "customer", "catalog", "billing"):
        assert _granted(service) == _used(service), service


def test_the_api_has_no_write_operation():
    methods = {method.name for method in assistant_pb2.DESCRIPTOR.services_by_name["AssistantService"].methods}
    assert methods == {"GetCapabilities", "Ask"}
