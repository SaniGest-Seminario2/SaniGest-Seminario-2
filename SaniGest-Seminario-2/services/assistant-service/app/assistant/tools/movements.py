"""Tools about income and expenses."""

from typing import Literal

from app.assistant.tools.arguments import ComparablePeriod
from app.assistant.tools.base import ROWS, Context, Link, Result
from app.assistant.tools.formatting import (
    MOVEMENT_TYPE_LABELS,
    compare_amounts,
    labelled_period,
    request_period,
    without_empty,
)
from app.grpc.generated import movement_pb2


class MovementArgs(ComparablePeriod):
    tipo: Literal["todos", "ingresos", "egresos"] = "todos"


def _category(code):
    """None in an internal transfer."""
    return movement_pb2.MovementCategory.Name(code).removeprefix("MOVEMENT_CATEGORY_") if code else None


async def list_movements(context: Context, args: MovementArgs) -> Result:
    kind = {
        "todos": movement_pb2.MOVEMENT_TYPE_UNSPECIFIED,
        "ingresos": movement_pb2.MOVEMENT_TYPE_INCOME,
        "egresos": movement_pb2.MOVEMENT_TYPE_EXPENSE,
    }[args.tipo]

    async def fetch(start, end, size):
        return await context.call(
            "list_movements", movement_pb2.ListMovementsRequest(size=size, type=kind, **request_period(start, end))
        )

    def view(summary, start, end):
        return {
            **labelled_period(start, end),
            "ingresos": summary.income,
            "egresos": summary.expense,
            "neto": summary.net,
        }

    response = await fetch(args.desde, args.hasta, ROWS)
    data = {
        "moneda": "RD$",
        "periodo": view(response.summary, args.desde, args.hasta),
        "egresos_por_categoria": [
            {"categoria": _category(category.category), "total": category.total}
            for category in response.summary.expenses_by_category
        ],
        "movimientos_encontrados": response.page.total_elements,
        "mas_recientes": [
            without_empty(
                numero=movement.number,
                fecha=movement.date,
                categoria=_category(movement.category),
                tipo=MOVEMENT_TYPE_LABELS.get(movement.type),
                importe=movement.amount,
                estado="anulado (no suma)" if movement.voided else None,
            )
            for movement in response.movements
        ],
        "nota": "Dinero que entró y salió de verdad; no son las ventas facturadas. El concepto de cada movimiento no "
        "se consulta aquí: se ve en la pantalla de ingresos y egresos. Las categorías vienen como código: "
        "nómbralas en el idioma de la respuesta.",
    }
    if args.comparar_desde and args.comparar_hasta:
        previous = (await fetch(args.comparar_desde, args.comparar_hasta, 1)).summary
        data |= {
            "comparado_con": view(previous, args.comparar_desde, args.comparar_hasta),
            "cambio_ingresos": compare_amounts(response.summary.income, previous.income),
            "cambio_egresos": compare_amounts(response.summary.expense, previous.expense),
        }
    return Result(
        data,
        [Link("Ver ingresos y egresos", f"/movements?from={args.desde}&to={args.hasta}")],
        empty=not response.movements and "comparado_con" not in data,
    )
