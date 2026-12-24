"""Salud del servicio (equivalente a ``/actuator/health`` de los servicios Spring)."""

from fastapi import APIRouter, Request, Response, status

router = APIRouter(prefix="/health")


@router.get("/liveness")
async def liveness():
    return {"status": "UP"}


# Readiness = PostgreSQL. Kafka no cuenta: sin broker los eventos esperan y se consumen después.
@router.get("/readiness")
async def readiness(request: Request, response: Response):
    state = request.app.state
    try:
        async with state.pool.connection(timeout=state.settings.readiness_timeout) as conn:
            await conn.execute("SELECT 1")
    except Exception:
        response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
        return {"status": "DOWN"}
    return {"status": "UP", "consumer": "UP" if state.consumer.running else "DOWN"}
