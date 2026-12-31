# Context: the SaniGest-Seminario-2 folder (the .proto files live in libraries/*-contract).
FROM python:3.12-slim AS build
WORKDIR /src
COPY services/document-service/pyproject.toml ./
COPY services/document-service/app ./app
COPY services/document-service/scripts ./scripts
COPY libraries/document-contract/src/main/proto ./libraries/document-contract/src/main/proto
# grpcio-tools in a separate venv: its dependencies must not hide the service's from "pip install --prefix".
RUN python -m venv /tools && /tools/bin/pip install --no-cache-dir "grpcio-tools>=1.68,<2" \
 && /tools/bin/python scripts/generate_grpc.py --proto-root libraries \
 && pip install --no-cache-dir --prefix=/install .

FROM python:3.12-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
# Pango and HarfBuzz: WeasyPrint uses them for the text. Inter: the application's font.
RUN apt-get update \
 && apt-get install -y --no-install-recommends libpango-1.0-0 libpangoft2-1.0-0 libharfbuzz-subset0 fonts-inter \
 && rm -rf /var/lib/apt/lists/*
COPY --from=build /install /usr/local
RUN useradd --system --create-home --uid 10001 document
USER document
ENV PORT=8095
EXPOSE 8095 50061
HEALTHCHECK --interval=15s --timeout=5s --start-period=30s --retries=5 \
  CMD python -c "import os,urllib.request,sys; sys.exit(0 if urllib.request.urlopen(f'http://127.0.0.1:{os.environ[\"PORT\"]}/health/readiness', timeout=4).status == 200 else 1)"
CMD ["python", "-m", "app"]
