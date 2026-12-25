"""Genera el código gRPC de Python desde los ``.proto`` del monorepo (no se versiona: ``app/grpc/generated/``).

    python scripts/generate_grpc.py [--proto-root RUTA]

``--proto-root`` es la carpeta ``libraries`` del backend (por defecto, la del monorepo). Los ``.proto`` se mapean al
paquete ``app.grpc.generated`` para que los imports generados sean absolutos (``from app.grpc.generated import ...``).
"""

import argparse
import sys
from importlib import resources
from pathlib import Path

from grpc_tools import protoc

SERVICE_DIR = Path(__file__).resolve().parents[1]
PACKAGE = "app/grpc/generated"
PROTOS = {
    "analytics-contract": "analytics.proto",  # servidor (gateway -> analytics)
    "company-contract": "company.proto",  # cliente (CheckPermissions)
}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--proto-root", type=Path, default=None)
    args = parser.parse_args()
    # Por defecto, SaniGest-Seminario-2/libraries (este script vive en services/analytics-service/scripts).
    proto_root = args.proto_root or SERVICE_DIR.parents[1] / "libraries"

    out = SERVICE_DIR / PACKAGE
    out.mkdir(parents=True, exist_ok=True)
    header = '"""Código generado por scripts/generate_grpc.py. No editar."""\n'
    (out / "__init__.py").write_text(header, encoding="utf-8")
    well_known = resources.files("grpc_tools") / "_proto"

    for library, proto in PROTOS.items():
        source = proto_root / library / "src" / "main" / "proto"
        if not (source / proto).is_file():
            print(f"No se encontró {source / proto}", file=sys.stderr)
            return 1
        code = protoc.main([
            "grpc_tools.protoc",
            f"-I{PACKAGE}={source}",
            f"-I{well_known}",
            f"--python_out={SERVICE_DIR}",
            f"--pyi_out={SERVICE_DIR}",
            f"--grpc_python_out={SERVICE_DIR}",
            f"{PACKAGE}/{proto}",
        ])
        if code != 0:
            return code
    print(f"Código gRPC generado en {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
