"""``python -m app``: arranca uvicorn en el puerto de ``PORT`` (por defecto 8091)."""

import uvicorn

from app.config.settings import get_settings

if __name__ == "__main__":
    uvicorn.run("app.main:create_app", factory=True, host="0.0.0.0", port=get_settings().port, access_log=False)
