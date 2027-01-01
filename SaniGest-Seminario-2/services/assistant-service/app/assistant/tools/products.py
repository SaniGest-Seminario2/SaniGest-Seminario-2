"""Tools about the products, their stock and their cost."""

from typing import Literal

from pydantic import Field, model_validator

from app.assistant.tools.arguments import Text, Uuid
from app.assistant.tools.base import ROWS, Args, Context, Link, Result
from app.assistant.tools.formatting import STOCK_LABELS, without_empty
from app.grpc.generated import product_pb2


class ProductArgs(Args):
    buscar: Text | None = Field(default=None, description="Nombre o SKU")
    existencias: Literal["todas", "agotado", "bajo", "en_el_minimo"] = "todas"

    @model_validator(mode="after")
    def _something(self):
        if self.buscar is None and self.existencias == "todas":
            raise ValueError("indica buscar o existencias")
        return self


_STOCK_FILTER = {"todas": product_pb2.STOCK_STATUS_UNSPECIFIED, "agotado": product_pb2.STOCK_STATUS_OUT_OF_STOCK,
                 "bajo": product_pb2.STOCK_STATUS_LOW, "en_el_minimo": product_pb2.STOCK_STATUS_AT_MINIMUM}
_STOCK_URL = {"agotado": "OUT_OF_STOCK", "bajo": "LOW", "en_el_minimo": "AT_MINIMUM"}


async def list_products(context: Context, args: ProductArgs) -> Result:
    response = await context.call("list_products", product_pb2.ListProductsRequest(
        size=ROWS, query=args.buscar or "", stock_status=_STOCK_FILTER[args.existencias],
        status=product_pb2.PRODUCT_STATUS_ACTIVE))
    rows = [
        without_empty(
            id=product.id,
            nombre=product.name,
            sku=product.sku,
            precio_sin_itbis=product.price,
            existencias=product.current_stock,
            minimo=product.min_stock,
            estado_existencias=STOCK_LABELS.get(product.stock_status),
        )
        for product in response.products
    ]
    if len(response.products) == 1:
        link = Link(f"Ver {response.products[0].name}", f"/products/{response.products[0].id}")
    else:
        stock = _STOCK_URL.get(args.existencias)
        link = Link("Ver productos", f"/products?stockStatus={stock}" if stock else "/products")
    return Result(
        {"moneda": "RD$", "encontrados": response.page.total_elements, "productos": rows},
        [link] if rows else [],
        empty=not rows,
    )


class ProductDetailArgs(Args):
    producto_id: Uuid = Field(description="id que devuelve buscar_productos")


async def _product(context: Context, product_id: str):
    return await context.call("get_product", product_pb2.GetProductRequest(product_id=product_id))


async def product_price(context: Context, args: ProductDetailArgs) -> Result:
    product = await _product(context, args.producto_id)
    return Result(
        without_empty(
            moneda="RD$",
            nombre=product.name,
            precio_sin_itbis=product.price,
            tasa_itbis="Exento" if product.tax_exempt else product.tax_rate,
            precio_con_itbis=product.final_price,
            existencias=product.current_stock,
            minimo=product.min_stock,
            estado_existencias=STOCK_LABELS.get(product.stock_status),
            ubicacion=product.location,
        ),
        [Link(f"Ver {product.name}", f"/products/{product.id}")],
    )


async def product_costs(context: Context, args: ProductDetailArgs) -> Result:
    product = await _product(context, args.producto_id)
    return Result(without_empty(moneda="RD$", nombre=product.name, costo=product.cost, precio_sin_itbis=product.price,
                         beneficio_bruto_por_unidad=product.gross_profit, margen_bruto_porcentual=product.gross_margin,
                         valor_de_las_existencias_al_costo=product.stock_value),
                  [Link(f"Ver {product.name}", f"/products/{product.id}")])
