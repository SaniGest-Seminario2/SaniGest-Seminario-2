"""Tool that answers with the user guide."""

from pydantic import Field

from app.assistant.texts import help_guide
from app.assistant.texts.english import help_article
from app.assistant.tools.base import Args, Context, Link, Result
from app.clients.backends import BackendDenied, BackendNotFound


class HelpArgs(Args):
    articulo: str = Field(description="id de la lista de la guía de uso")


async def usage_help(context: Context, args: HelpArgs) -> Result:
    article = help_guide.BY_ID.get(args.articulo)
    if article is None:
        raise BackendNotFound
    if not context.access.allows(article.permissions):
        raise BackendDenied
    question, screen, text = help_article(article, context.english)
    return Result({"pregunta": question, "respuesta": text},
                  [Link(f"{'Go to' if context.english else 'Ir a'} {screen}", article.path)])
