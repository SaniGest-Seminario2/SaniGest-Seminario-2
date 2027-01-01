"""Health of the service (equivalent to the Spring services' ``/actuator/health``)."""

from fastapi import APIRouter, Request, Response, status

router = APIRouter(prefix="/health")


@router.get("/liveness")
async def liveness():
    return {"status": "UP"}


# Readiness = PostgreSQL. Kafka does not count: without a broker the events wait and are consumed later.
@router.get("/readiness")
async def readiness(request: Request, response: Response):
    state = request.app.state
    try:
        async with state.pool.connection(timeout=state.settings.readiness_timeout) as connection:
            await connection.execute("SELECT 1")
    except Exception:
        response.status_code = status.HTTP_503_SERVICE_UNAVAILABLE
        return {"status": "DOWN"}
    return {"status": "UP", "consumer": "UP" if state.consumer.running else "DOWN"}
