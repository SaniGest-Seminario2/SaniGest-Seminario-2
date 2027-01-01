"""Tools about the customers."""

from app.assistant.tools.arguments import Text
from app.assistant.tools.base import ROWS, Args, Context, Link, Result
from app.grpc.generated import customer_pb2


class CustomerArgs(Args):
    nombre: Text


async def find_customers(context: Context, args: CustomerArgs) -> Result:
    response = await context.call("list_customers", customer_pb2.ListCustomersRequest(size=ROWS, query=args.nombre))
    links = (
        [Link(f"Ver {customer.full_name}", f"/customers/{customer.id}") for customer in response.customers]
        if len(response.customers) == 1
        else []
    )
    return Result(
        {
            "encontrados": response.page.total_elements,
            "clientes": [
                {
                    "id": customer.id,
                    "nombre": customer.full_name,
                    "activo": customer.status == customer_pb2.CUSTOMER_STATUS_ACTIVE,
                }
                for customer in response.customers
            ],
        },
        links,
        empty=not response.customers,
    )
