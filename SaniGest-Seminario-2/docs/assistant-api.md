# Asistente (chat sobre los datos de la empresa)

Responde preguntas, en español o en inglés, sobre ventas, facturas, cobros, clientes, productos, ingresos y egresos y analítica, y
explica cómo usar SaniGest. **Solo lee, y solo lo que permite el rol de quien pregunta.** No calcula: las cifras las da
cada servicio y el modelo solo las redacta.

```
Frontend ─REST─▶ Gateway ─gRPC (2 JWT)─▶ Assistant Service ─HTTPS─▶ API de Claude
                                               │  (JWT de quien pregunta + credencial propia)
                                               └─gRPC─▶ Company · Customer · Catalog · Billing · Analytics
```

## Cómo se respetan los permisos

1. **Antes de preguntar al modelo:** se piden a Company Service los permisos vigentes (`CheckPermissions`, sin caché) y el
   modelo recibe únicamente las herramientas que ese rol puede usar. Una que no se le ofreció no se ejecuta aunque la pida.
2. **En cada consulta:** se reenvía el JWT de quien pregunta y el servicio de origen vuelve a exigir su permiso.
3. **Solo lectura:** la matriz de cada servicio admite al asistente únicamente en RPC `Get*`/`List*` y `CheckPermissions`, más el contador de preguntas del plan
   ([service-to-service-auth.md](service-to-service-auth.md)).

La empresa sale de la ruta y nunca del modelo. Los enlaces y las sugerencias los arma el servicio, no el modelo.

| Tema | Permiso | OWNER, ADMIN, ACCOUNTANT, VIEWER | BILLER | CASHIER | SELLER | PURCHASING_MANAGER |
|---|---|:-:|:-:|:-:|:-:|:-:|
| Resumen del día (solo sus secciones) | `COMPANY_READ` | ✓ | ✓ | ✓ | ✓ | ✓ |
| Ventas | `SALES_READ` | ✓ | ✓ | | | |
| Más vendidos, resultado del período | `REPORTS_READ` | ✓ | | | | |
| Proyección y alertas (plan Pro) | `INSIGHTS_READ` | ✓ | | | | |
| Ingresos y egresos | `FINANCE_READ` | ✓ | | | | |
| Cobros pendientes | `RECEIVABLES_READ` | ✓ | ✓ | ✓ | ✓ | |
| Facturas | `INVOICES_READ` | ✓ | ✓ | ✓ | ✓ | |
| Clientes | `CUSTOMERS_READ` | ✓ | ✓ | ✓ | ✓ | |
| Productos y existencias | `PRODUCTS_READ` | ✓ | ✓ | ✓ | ✓ | ✓ |
| Costos y márgenes | `PRODUCTS_READ` + `PRODUCTS_COST_READ` | ✓ | | | | ✓ |

La guía de uso explica a cada rol solo las tareas que puede hacer. Sin `SALES_READ`, las facturas solo se buscan por número
o por cliente: no hay listados por fecha ni totales con los que reconstruir las ventas. Sigue siendo posible consultar
facturas una a una, igual que en la pantalla de Facturación.

Compras, cuentas por pagar, proveedores y caja aún no se consultan: responde `NOT_SUPPORTED`.

## Idioma

`language` (opcional, `es-DO` o `en-US`; sin él, español) es el idioma de la interfaz de quien pregunta. Con `en-US` salen en
inglés los temas, las sugerencias, los enlaces y la respuesta, aunque se pregunte en español. Las instrucciones, las
herramientas y sus datos siguen en español y el modelo los traduce. Los textos fijos y la guía de uso en inglés están en
`app/assistant/english.py`: un texto nuevo se añade ahí o falla `test_english.py`.

## Cifras

Un importe solo se muestra si está en los datos consultados para esa pregunta o ya se había mostrado en la conversación. Si
el modelo escribe otro (inventado o mal sumado), se le pide una vez que lo corrija; si insiste, se responde que no hay datos
(`NO_DATA`). La comprobación (`figures.py`) no cubre porcentajes ni cantidades sin formato de importe.

## Privacidad

- A la API de Claude viajan la pregunta, el contexto de la conversación y los datos que responden a esa pregunta (nombres de
  clientes y montos incluidos). **No** se envían RNC, cédulas, correos, teléfonos, direcciones, referencias, notas ni el
  concepto de los movimientos. Lo que el usuario escriba en la pregunta se envía tal cual.
- SaniGest no guarda las conversaciones: viven en la memoria del navegador. El log registra solo resultado, tema y rol.
- Claude Opus 5.6 (modelo por defecto) exige que Anthropic retenga los datos 30 días.

## Rutas

Header `Authorization: Bearer <token>`; respuesta `{ success, message, data }`.

### `GET /companies/{companyId}/assistant/capabilities?language=en-US`

```json
{
  "available": true,
  "starters": [{ "label": "¿Qué debo atender hoy?", "prompt": "¿Qué debo atender hoy?", "complete": true }],
  "topics": [{ "id": "invoices", "name": "Facturas",
               "suggestions": [{ "label": "Buscar una factura", "prompt": "Busca la factura FAC-", "complete": false }] }]
}
```

`available: false` = falta `ANTHROPIC_API_KEY` (o `ASSISTANT_BASE_URL` en desarrollo). `complete: false` = al texto le falta un dato: el cliente lo deja escrito.

### `POST /companies/{companyId}/assistant/ask`

```json
{ "question": "¿y el mes pasado?",
  "history": [{ "author": "USER", "text": "¿Cuánto vendimos este mes?" }, { "author": "ASSISTANT", "text": "…" }] }
```

`question`: 1 a 1000 caracteres. `language` (opcional): ver «Idioma». `history` (opcional): hasta 10 mensajes de 4000 caracteres, del más antiguo al más reciente.

```json
{ "answer": "Tu rol no incluye las ventas de la empresa.", "outcome": "NO_PERMISSION", "links": [],
  "suggestions": [{ "label": "Buscar una factura", "prompt": "Busca la factura FAC-", "complete": false }] }
```

`answer` es texto plano. `outcome`: `ANSWERED`, `NO_PERMISSION`, `NO_DATA` (se consultó y no hay), `NOT_SUPPORTED` (del
negocio, pero aún no se consulta) u `OFF_TOPIC`. `suggestions` trae alternativas que ese rol sí puede preguntar.

| Estado | Cuándo |
|---|---|
| 400 | Forma inválida (campos desconocidos, longitudes, `history`, `language`) |
| 401 / 403 | Sin sesión / sin membresía activa en la empresa |
| 429 | Límite por usuario: 10 preguntas por minuto y 200 por día (en memoria; se reinicia con el servicio). También si la empresa agotó las del plan este mes o su suscripción venció ([subscriptions.md](subscriptions.md)); `data` dice cuál |
| 503 | Sin clave, API de Claude o Company Service no disponibles |

## Desarrollo gratis con un modelo local

[Ollama](https://ollama.com/download) ejecuta un modelo abierto en tu equipo: sin clave ni costo, y los datos no salen de él.
Los permisos funcionan igual, pero el modelo entiende y redacta peor que Claude. Desde `SaniGest-Seminario-2`:

```bash
ollama create sanigest-asistente -f infrastructure/ollama/Modelfile   # descarga 5.2 GB la primera vez
# .env: ASSISTANT_BASE_URL=http://host.docker.internal:11434
#       ASSISTANT_MODEL=sanigest-asistente
docker compose up -d --build assistant-service
```

En producción se quitan esas dos variables y se define `ANTHROPIC_API_KEY`.

Configuración: [services/assistant-service/README.md](../services/assistant-service/README.md).
