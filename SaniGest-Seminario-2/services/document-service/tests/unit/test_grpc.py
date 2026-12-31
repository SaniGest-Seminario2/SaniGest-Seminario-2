"""Real gRPC server (free port) with the real processes that render."""

import asyncio
import json
import time

import grpc
import pytest

from app.grpc.generated import document_pb2 as pb
from app.grpc.generated import document_pb2_grpc
from app.grpc.server import create_server
from app.grpc.servicer import DocumentServicer
from app.rendering.render import Format, Job, Template
from app.rendering.worker import Renderer, RenderTimeout
from app.security.interceptor import ServiceAuthenticationInterceptor
from app.security.tokens import ServiceTokenValidator
from tests.samples import INVOICE, changed, long_report
from tests.tokens import SETTINGS, FakeJwks, service_token, user_token


@pytest.fixture
async def rpc():
    server, port = create_server(DocumentServicer(SETTINGS.max_data_bytes, Renderer(20, 20, 2)),
                                 ServiceAuthenticationInterceptor(ServiceTokenValidator(SETTINGS, FakeJwks())), 0,
                                 host="127.0.0.1")
    await server.start()
    async with grpc.aio.insecure_channel(f"127.0.0.1:{port}") as channel:
        yield document_pb2_grpc.DocumentServiceStub(channel)
    await server.stop(0)


def request(data=INVOICE, **values):
    return pb.RenderDocumentRequest(**{
        "company_id": 10, "template": pb.DOCUMENT_TEMPLATE_INVOICE, "language": "es-DO",
        "format": pb.DOCUMENT_FORMAT_PDF, "data_json": json.dumps(data), **values})


async def call(stub, message, token=None):
    metadata = [("x-service-authorization", f"Bearer {token or service_token()}")]
    parts = [part async for part in stub.RenderDocument(message, metadata=metadata)]
    assert [part.WhichOneof("part") for part in parts] == ["info"] + ["chunk"] * (len(parts) - 1)
    return parts[0].info, b"".join(part.chunk for part in parts[1:])


async def failure(stub, message, token=None) -> grpc.aio.AioRpcError:
    with pytest.raises(grpc.aio.AioRpcError) as e:
        await call(stub, message, token)
    return e.value


async def test_sends_the_file_in_parts(rpc):
    info, content = await call(rpc, request())
    assert (info.file_name, info.content_type) == ("Factura FAC-000021.pdf", "application/pdf")
    assert info.size == len(content)
    assert content.startswith(b"%PDF-") and content.rstrip().endswith(b"%%EOF")

    info, content = await call(rpc, request(long_report(5000), template=pb.DOCUMENT_TEMPLATE_REPORT_TABLE,
                                            format=pb.DOCUMENT_FORMAT_XLSX))
    assert info.size == len(content) > 64 * 1024


@pytest.mark.parametrize("token, code", [
    (user_token(), grpc.StatusCode.UNAUTHENTICATED),
    (service_token(azp="sanigest-user-service"), grpc.StatusCode.PERMISSION_DENIED),
])
async def test_only_known_services_can_call(rpc, token, code):
    assert (await failure(rpc, request(), token)).code() == code


async def test_without_a_credential_nobody_gets_in(rpc):
    with pytest.raises(grpc.aio.AioRpcError) as e:
        async for _ in rpc.RenderDocument(request()):
            pass
    assert e.value.code() == grpc.StatusCode.UNAUTHENTICATED


async def test_limits_have_a_message_for_the_user(rpc):
    error = await failure(rpc, request(changed(INVOICE, notes="x" * (5 * 1024 * 1024))))
    assert (error.code(), error.details()) == (
        grpc.StatusCode.INVALID_ARGUMENT, "El documento supera el máximo de 5 MB de datos")
    error = await failure(rpc, request(long_report(650), template=pb.DOCUMENT_TEMPLATE_REPORT_TABLE))
    assert (error.code(), error.details()) == (
        grpc.StatusCode.INVALID_ARGUMENT, "El documento supera el máximo de 20 páginas")


@pytest.mark.parametrize("values", [
    {"data_json": "{"}, {"data_json": "{}"}, {"language": "fr-FR"}, {"template": pb.DOCUMENT_TEMPLATE_UNSPECIFIED},
    {"format": 99},
])
async def test_a_mistake_of_the_caller_is_internal_and_goes_to_the_log(rpc, values, caplog):
    error = await failure(rpc, request(**values))
    assert (error.code(), error.details()) == (grpc.StatusCode.INTERNAL, "Error interno del servidor")
    assert "Data that the template does not expect" in caplog.text


def job(rows: int) -> Job:
    return Job(Template.REPORT_TABLE, Format.PDF, "es", json.dumps(long_report(rows)).encode())


async def test_a_slow_document_is_stopped_and_the_next_one_works():
    renderer = Renderer(200, 2, 1)
    started = time.monotonic()
    with pytest.raises(RenderTimeout):
        await renderer.render(job(6000))
    assert time.monotonic() - started < 6
    assert (await renderer.render(job(1))).content.startswith(b"%PDF-")


async def test_the_turn_is_given_back_when_the_caller_leaves():
    renderer = Renderer(200, 20, 1)
    abandoned = asyncio.create_task(renderer.render(job(6000)))
    await asyncio.sleep(1)
    abandoned.cancel()
    started = time.monotonic()
    assert (await renderer.render(job(1))).content.startswith(b"%PDF-")
    assert time.monotonic() - started < 10


async def test_waiting_for_a_turn_counts_as_time():
    renderer = Renderer(200, 2, 1)
    results = await asyncio.gather(renderer.render(job(6000)), renderer.render(job(6000)), return_exceptions=True)
    assert [type(result) for result in results] == [RenderTimeout, RenderTimeout]
