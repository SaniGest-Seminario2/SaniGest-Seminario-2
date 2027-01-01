"""Health of the service (equivalent to the Spring services' ``/actuator/health``). It depends on nothing else."""

from fastapi import APIRouter

router = APIRouter(prefix="/health")


@router.get("/liveness")
@router.get("/readiness")
async def liveness():
    return {"status": "UP"}
