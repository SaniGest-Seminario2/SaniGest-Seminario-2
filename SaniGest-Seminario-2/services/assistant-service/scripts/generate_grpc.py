"""Genera el código gRPC de Python desde los ``.proto`` del monorepo (no se versiona: ``app/grpc/generated/``).

    python scripts/generate_grpc.py [--proto-root RUTA]

``--proto-root`` es la carpeta ``libraries`` del backend (por defecto, la del monorepo). Los ``.proto`` se copian a una
carpeta temporal con la ruta del paquete ``app.grpc.generated`` y sus imports entre sí (``import "invoice.proto"``)
ajustados a ella, para que los imports generados en Python sean absolutos.
"""

import argparse
import re
import sys
import tempfile
from importlib import resources
from pathlib import Path

from grpc_tools import protoc

SERVICE_DIR = Path(__file__).resolve().parents[1]
PACKAGE = "app/grpc/generated"
PROTOS = {
    "assistant-contract": ["assistant.proto"],  # servidor (gateway -> assistant)
    # Clientes: las consultas que usan las herramientas del asistente.
    "company-contract": ["company.proto"],
    "customer-contract": ["customer.proto"],
    "catalog-contract": ["product.proto"],
    "analytics-contract": ["analytics.proto"],
    "billing-contract": ["invoice.proto", "receivable.proto", "sale.proto", "movement.proto"],
}
_LOCAL_IMPORT = re.compile(r'^import "([a-z_]+\.proto)";', re.MULTILINE)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--proto-root", type=Path, default=None)
    args = parser.parse_args()
    # Por defecto, SaniGest-Seminario-2/libraries (este script vive en services/assistant-service/scripts).
    proto_root = args.proto_root or SERVICE_DIR.parents[1] / "libraries"

    out = SERVICE_DIR / PACKAGE
    out.mkdir(parents=True, exist_ok=True)
    header = '"""Código generado por scripts/generate_grpc.py. No editar."""\n'
    (out / "__init__.py").write_text(header, encoding="utf-8")
    well_known = resources.files("grpc_tools") / "_proto"

    with tempfile.TemporaryDirectory() as tmp:
        staged = Path(tmp) / PACKAGE
        staged.mkdir(parents=True)
        names = []
        for library, protos in PROTOS.items():
            for proto in protos:
                source = proto_root / library / "src" / "main" / "proto" / proto
                if not source.is_file():
                    print(f"No se encontró {source}", file=sys.stderr)
                    return 1
                text = _LOCAL_IMPORT.sub(rf'import "{PACKAGE}/\1";', source.read_text(encoding="utf-8"))
                (staged / proto).write_text(text, encoding="utf-8")
                names.append(f"{PACKAGE}/{proto}")
        code = protoc.main([
            "grpc_tools.protoc", f"-I{tmp}", f"-I{well_known}", f"--python_out={SERVICE_DIR}",
            f"--pyi_out={SERVICE_DIR}", f"--grpc_python_out={SERVICE_DIR}", *names,
        ])
    if code == 0:
        print(f"Código gRPC generado en {out}")
    return code


if __name__ == "__main__":
    sys.exit(main())
