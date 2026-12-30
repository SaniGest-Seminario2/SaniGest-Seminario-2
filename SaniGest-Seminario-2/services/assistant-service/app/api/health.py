"""Health of the service (equivalent to the Spring services' ``/actuator/health``)."""

from fastapi import APIRouter, Request

router = APIRouter(prefix="/health")


@router.get("/liveness")
async def liveness():
    return {"status": "UP"}


# The AI provider does not count: without a key or internet the service still says what each user can ask.
@router.get("/readiness")
async def readiness(request: Request):
    return {"status": "UP", "model": "UP" if request.app.state.agent.available else "NOT_CONFIGURED"}
