# Assistant Service

Servicio en Python que responde preguntas sobre los datos de una empresa con la API de Claude, según el rol de quien
pregunta. Contrato: [assistant.proto](../../libraries/assistant-contract/src/main/proto/assistant.proto). Sin base de datos.

- **gRPC (50058):** `sanigest.assistant.v1.AssistantService` (`GetCapabilities`, `Ask`), solo para el gateway.
- **HTTP (8092):** `/health/liveness` y `/health/readiness`. Sin clave de IA sigue listo e informa `NOT_CONFIGURED`.

## Estructura

```
app/
├── assistant/
│   ├── tools.py       # herramientas de consulta: permisos que exigen y campos que ve el modelo
│   ├── catalog.py     # temas, preguntas sugeridas y alternativas al negar
│   ├── help_guide.py  # guía de uso, con los permisos de cada tarea
│   ├── prompt.py      # instrucciones del modelo
│   ├── agent.py       # ciclo modelo → herramientas → respuesta
│   └── limits.py      # preguntas por usuario
├── clients/           # RPC permitidos (backends.py), CheckPermissions y credencial de servicio
├── grpc/              # servidor y servicer; generated/ = código generado (no se versiona)
├── security/          # validación de los dos JWT
└── config/ · api/     # variables de entorno · salud
```

## Añadir una herramienta

1. El RPC en `METHODS` (`app/clients/backends.py`) y en la matriz del servicio (`config-data/<servicio>-service.yml`). Solo
   lecturas: `tests/unit/test_read_only.py` compara ambas listas.
2. La herramienta en `tools.py`, con todos los permisos que exige el servicio y sin datos personales en el resultado.
3. Su tema y sus sugerencias en `catalog.py`, con su inglés en `english.py`. `tests/unit/test_roles.py` la prueba con todos los roles.

## Desarrollo

```bash
cd services/assistant-service
python -m venv .venv && . .venv/bin/activate      # Windows: .venv\Scripts\activate
pip install -e ".[dev]"
python scripts/generate_grpc.py
ruff check . && lint-imports && pytest             # sin clave ni red: el modelo se simula
```

Para obtener respuestas reales, pon `ANTHROPIC_API_KEY` en `SaniGest-Seminario-2/.env` y ejecuta
`docker compose up -d assistant-service`.

## Variables de entorno

| Variable | Por defecto | Uso |
|---|---|---|
| `ANTHROPIC_API_KEY` | — | clave de la API de Claude; sin ella el chat aparece como no disponible |
| `ASSISTANT_BASE_URL` | — | servidor local compatible (Ollama), solo desarrollo; tiene prioridad sobre la clave |
| `ASSISTANT_MODEL` / `ASSISTANT_EFFORT` | `claude-opus-5-6` / `low` | modelo y esfuerzo |
| `ASSISTANT_MAX_TOKENS` | `16000` | tope de salida por llamada |
| `ASSISTANT_MAX_ROUNDS` / `ASSISTANT_MAX_TOOL_CALLS` | `6` / `12` | vueltas y consultas por pregunta |
| `ASSISTANT_ANSWER_TIMEOUT` / `ASSISTANT_BACKEND_TIMEOUT` | `60` / `8` | segundos por respuesta y por consulta |
| `ASSISTANT_QUESTIONS_PER_MINUTE` / `ASSISTANT_QUESTIONS_PER_DAY` | `10` / `200` | límite por usuario, en memoria |
| `ASSISTANT_SERVICE_CLIENT_ID` / `ASSISTANT_SERVICE_CLIENT_SECRET` | `sanigest-assistant-service` / — | credencial propia en Keycloak |
| `ASSISTANT_ALLOWED_CALLERS` | `sanigest-gateway-service` | llamadores admitidos |
| `COMPANY_`, `CUSTOMER_`, `CATALOG_`, `BILLING_`, `ANALYTICS_GRPC_TARGET` | `localhost:5005x` | servicios consultados |
| `ASSISTANT_BUSINESS_TIMEZONE` | `America/Santo_Domingo` | "hoy" |
| `PORT` / `ASSISTANT_GRPC_PORT` | `8092` / `50058` | puertos |
