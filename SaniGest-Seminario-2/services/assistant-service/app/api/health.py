"""Salud del servicio (equivalente a ``/actuator/health`` de los servicios Spring)."""

from fastapi import APIRouter, Request

router = APIRouter(prefix="/health")


@router.get("/liveness")
async def liveness():
    return {"status": "UP"}


# El proveedor de IA no cuenta: sin clave o sin internet el servicio sigue diciendo qué puede preguntar cada usuario.
@router.get("/readiness")
async def readiness(request: Request):
    return {"status": "UP", "model": "UP" if request.app.state.agent.available else "NOT_CONFIGURED"}
