"""Implementation of ``sanigest.document.v1.DocumentService`` (``libraries/document-contract``).

``ServiceAuthenticationInterceptor`` already checked who calls. The log has the template, the size and the duration,
never the data.
"""

import logging
import time

import grpc

from app.documents.data import InvalidData
from app.grpc.generated import document_pb2 as pb
from app.grpc.generated import document_pb2_grpc
from app.rendering.render import Format, Job, Template, TooManyPages
from app.rendering.worker import Renderer, RenderTimeout

log = logging.getLogger(__name__)

_CHUNK_BYTES = 64 * 1024
_LANGUAGES = {"es-DO": "es", "en-US": "en"}


def _name(enum, value: int, prefix: str) -> str:
    """``INVOICE``; a number for a value this version does not know."""
    return enum.Name(value).removeprefix(prefix) if value in enum.values() else str(value)


class DocumentServicer(document_pb2_grpc.DocumentServiceServicer):
    def __init__(self, max_data_bytes: int, renderer: Renderer):
        self._max_data_bytes = max_data_bytes
        self._renderer = renderer

    async def RenderDocument(self, request, context):
        started = time.monotonic()
        data = request.data_json.encode()
        size = len(data)
        if size > self._max_data_bytes:
            megabytes = self._max_data_bytes // (1024 * 1024)
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT,
                                f"El documento supera el máximo de {megabytes} MB de datos")
        template = _name(pb.DocumentTemplate, request.template, "DOCUMENT_TEMPLATE_")
        output = _name(pb.DocumentFormat, request.format, "DOCUMENT_FORMAT_")
        try:
            if template not in Template or output not in Format or request.language not in _LANGUAGES:
                raise InvalidData("unknown template, format or language")
            file = await self._renderer.render(
                Job(Template(template), Format(output), _LANGUAGES[request.language], data))
        except TooManyPages as e:
            await context.abort(grpc.StatusCode.INVALID_ARGUMENT,
                                f"El documento supera el máximo de {e.maximum} páginas")
        except RenderTimeout:
            log.warning("Out of time: company=%s, template=%s, format=%s, data=%s B", request.company_id, template,
                        output, size)
            await context.abort(grpc.StatusCode.DEADLINE_EXCEEDED, "El documento tardó demasiado")
        except InvalidData as e:
            log.error("Data that the template does not expect: company=%s, template=%s, format=%s: %s",
                      request.company_id, template, output, e)
            await context.abort(grpc.StatusCode.INTERNAL, "Error interno del servidor")
        except Exception:
            log.exception("Could not render: company=%s, template=%s, format=%s", request.company_id, template, output)
            await context.abort(grpc.StatusCode.INTERNAL, "Error interno del servidor")
        elapsed = int((time.monotonic() - started) * 1000)
        log.info("Rendered: company=%s, template=%s, format=%s, data=%s B, file=%s B, durationMs=%s",
                 request.company_id, template, output, size, len(file.content), elapsed)
        yield pb.RenderDocumentResponse(info=pb.DocumentInfo(
            file_name=file.name, content_type=file.content_type, size=len(file.content)))
        for start in range(0, len(file.content), _CHUNK_BYTES):
            yield pb.RenderDocumentResponse(chunk=file.content[start:start + _CHUNK_BYTES])
