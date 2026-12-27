# Manual de pruebas

Crea una empresa desde cero, configúrala entera y prueba todo SaniGest con ella, paso a paso. La empresa trabaja dos meses: el **mes anterior**, con
comprobantes tradicionales, para tener un mes completo que conciliar, declarar y cerrar; y el **mes actual**, con factura electrónica.

Cada paso dice qué hacer y, en **Resultado**, qué debe verse. Las cifras salen de haber hecho este mismo recorrido contra el sistema: escribe los
datos tal cual y deben dar igual. Si algo no coincide, anota el paso y lo que apareció.

| Etapa | Qué se prueba | Tiempo |
|---|---|---|
| [1](#1-cuenta-y-empresa) | Registro, correo y prueba gratis | 10 min |
| [2](#2-configuración) | Configuración, comprobantes y cuentas de dinero | 15 min |
| [3](#3-equipo) | Invitaciones y roles | 15 min |
| [4](#4-catálogos-y-saldos-iniciales) | Clientes, proveedores, artículos, Excel y saldos iniciales, con todos sus campos | 40 min |
| [5](#5-el-mes-anterior) | Compras, ventas, cobros, pagos y retenciones | 30 min |
| [6](#6-banco-reportes-y-cierre-del-mes-anterior) | Conciliación, reportes, declaraciones y cierre | 20 min |
| [7](#7-el-mes-actual-con-factura-electrónica) | e-CF, caja, nota de crédito, recepciones y devoluciones | 40 min |
| [8](#8-comprobar-el-mes-actual) | Reportes y saldos del mes | 10 min |
| [9](#9-lo-demás) | Importes opcionales, cotizaciones, recurrentes, recordatorios, facturas recibidas, dashboard, asistente y contador de varias empresas | 55 min |
| [10](#10-lo-que-debe-rechazar) | Reglas y errores | 15 min |
| [11](#11-permisos-por-rol) | Qué puede hacer cada rol | 15 min |
| [12](#12-suscripción-y-panel-de-plataforma) | Pagos, planes, suspensión y panel de SaniGest | 20 min |

Haz las etapas 1 a 8 en orden, porque cada una usa los datos de la anterior. De la 9 en adelante, el orden da igual.

## Antes de empezar

1. Backend, desde `SaniGest-Seminario-2`: `docker compose up -d --build`.
2. Web, desde `sanigest-frontend-seminario`: `npm run dev`.
3. Tras borrar los volúmenes, la empresa de ejemplo del anexo tarda 10-15 minutos en llenarse. No hace falta esperarla para empezar.

| Dirección | Para qué |
|---|---|
| http://localhost:3000 | SaniGest |
| http://localhost:8025 | Mailpit: aquí llegan **todos** los correos, sea cual sea el destinatario |

**Lo que no es real en este ambiente:** nada se envía a la DGII, y las facturas electrónicas dicen "sin validez fiscal" para que nadie las use
como válidas; el pago de la suscripción no cobra; los correos no salen a internet; los RNC y cédulas son inventados. Todo lo demás sigue las reglas
que tendrá una empresa real.

**Campos opcionales:** este manual llena **todos** los campos de cada formulario. Los opcionales llevan "(op.)": si los dejas vacíos, el paso funciona
igual y las cifras no cambian, salvo en la [etapa 9.1](#91-los-importes-opcionales), que prueba justo los que sí suman o restan.

**Fechas:** "día 8 anterior" es el día 8 del mes pasado. "Hoy" es la fecha en que haces la prueba.

## 1. Cuenta y empresa

1. **Crear cuenta**: `Rosa Mejía`, correo `rosa.mejia@esperanza.local`, contraseña de 12 caracteres o más. **Resultado:** pide verificar el correo.
2. En Mailpit, abre el correo y pulsa el enlace. **Resultado:** entras a la bienvenida.
3. **Registrar mi empresa**:

   | Campo | Valor |
   |---|---|
   | Nombre comercial | Ferretería La Esperanza |
   | Razón social (op.) | Ferretería La Esperanza SRL |
   | RNC o cédula | `199009012` |
   | Tipo de empresa | Persona jurídica |
   | Actividad económica | Comercio |
   | Correo de empresa | contacto@esperanza.local |
   | Provincia / Municipio | Santo Domingo / Santo Domingo Este |
   | Dirección (op.) | Av. Las Américas 200 |

   **Resultado:** "Elige cómo empezar", con 30 días de prueba del plan Pro.
4. **Empezar prueba gratis**. Si prefieres pagar ya, elige Pro con la **Visa terminada en 4242**: el recorrido es el mismo.
5. Menú de tu nombre → **Mi perfil**: agrega un teléfono y prueba **Cambiar contraseña**.

> Cada RNC tiene una sola prueba gratis. Para repetir el manual con otra empresa: `199009045` o `199009053`.

## 2. Configuración

### 2.1 Preferencias

**Empresa y equipo → Configuración → Editar**. Recorre las cinco secciones y pulsa **Guardar configuración** al final.

| Sección | Campo | Valor | Dónde se nota |
|---|---|---|---|
| General | Decimales | Sin decimales | Las cantidades no aceptan 1.5 |
| | Inicio ejercicio fiscal | Julio | Reportes financieros ofrece el rango **Ejercicio fiscal** |
| Fiscal | Tasa general ITBIS | 18% | Tasa propuesta en compras y gastos |
| | Modalidad de facturación | **Tradicional** (se cambia en la etapa 7) | Serie B o E al emitir |
| | Comprobantes que emites | B01, B02 y B14 | Son los que ofrece una factura nueva. B15 queda fuera para probarlo en 9.1 |
| Finanzas | Plazo habitual de crédito | 30 días | Vencimiento propuesto |
| Inventario | Avisar en el inicio cuando un producto llegue a su mínimo | Marcado | "Stock bajo" en el dashboard |
| Documentos | Nombre en facturas y pie | Ferretería La Esperanza; "Gracias por su compra. Cambios en 7 días." | Factura impresa y correo |
| | Prefijo cotizaciones | `COT-FE-` | Número de las cotizaciones |
| | Prefijo recibos | `REC-FE-` | Número de los cobros |
| | Mostrar el correo de la empresa en los documentos | Marcado | Factura y nota de crédito impresas |
| | Enviar factura por correo al emitir | Marcado | El cliente recibe la factura |

**Resultado:** al volver a entrar, todo sigue igual. Cambia algo e intenta salir sin guardar: pregunta "¿Descartar los cambios?".

### 2.2 Comprobantes

En **Comprobantes**, **Cargar rango**, con vencimiento el 31 de diciembre del año que viene: **B02** y **B04**, del 1 al 50; **E31**, **E32**, **E34**,
**E44** y **E45**, del 1 al 100. **Deja B01 sin cargar** para probar el paso 5.3. Si ya lo cargaste, sáltate ese paso.

### 2.3 Cuentas de dinero

**Ingresos y egresos → Cuentas**. Agrega `Banco Popular` con **+ Nueva cuenta**, tipo banco. Con **Saldo de partida**, fecha **día 1 anterior**:

| Banco Popular | Caja general | Caja chica | Tarjetas por liquidar |
|---|---|---|---|
| 300,000.00 | 10,000.00 | 5,000.00 | 0.00 |

## 3. Equipo

1. **Empresa y equipo → Usuarios → + Invitar usuario**, uno por rol:

   | Correo | Rol |
   |---|---|
   | `mario.pena@esperanza.local` | Facturador |
   | `julia.santos@esperanza.local` | Cajero |
   | `pablo.reyes@esperanza.local` | Encargado de compras |
   | `elena.cruz@esperanza.local` | Contador |
   | `ines.mora@esperanza.local` | Consulta |
2. En una ventana de incógnito, abre la invitación en Mailpit, sigue el enlace, **Crear cuenta** con ese correo, verifícalo y **Aceptar**.
   **Resultado:** entra directo a Ferretería La Esperanza y solo ve lo de su rol. Repite con los demás.
3. En **Invitaciones**, invita a `prueba@esperanza.local`; luego **Ver detalle → Reenviar** y **Revocar invitación**. **Resultado:** el enlace del
   correo deja de servir.
4. En **Usuarios**, abre a Inés: **Suspender**. **Resultado:** ya no entra a la empresa. **Reactivar** se lo devuelve.

Puedes hacer todo lo que sigue como Rosa, o cada paso con quien le toca: Mario factura, Julia cobra en caja, Pablo compra, y Elena paga, concilia y
declara. Las notas de crédito solo las emite Rosa o un administrador.

## 4. Catálogos y saldos iniciales

### 4.1 Proveedores

**Proveedores → + Nuevo proveedor**. Llena los dos primeros a mano:

| Campo | Proveedor 1 | Proveedor 2 |
|---|---|---|
| Nombre comercial o razón social | Distribuidora Ferretera Central SRL | Julia Paredes |
| RNC o cédula | `199009037` | `99900009061` |
| Persona de contacto (op.) | Laura Méndez | Julia Paredes |
| Teléfono (op.) | 809-555-0301 | 809-555-0302 |
| Correo electrónico (op.) | ventas@ferreteracentral.local | julia@paredes.local |
| Dirección (op.) | Av. Luperón 45, Santo Domingo | Av. Las Américas 198 |
| Tipo de suministro | Productos | Servicios |
| Categoría principal | Mercancías | Otros |
| Condición de pago | Ambas | Ambas |
| Plazo de crédito | 30 días | 30 días |
| Estado del proveedor | Activo | Activo |
| Observaciones (op.) | Entrega los martes | Dueña del local |

Con crédito, el teléfono o el correo pasan a ser obligatorios: prueba a dejar los dos vacíos.

Los otros tres, con **Importar desde Excel → Descargar plantilla**, llenando todas las columnas:

| Nombre | RNC o cédula | Contacto | Teléfono | Correo | Dirección | Suministro | Categoría | Condición | Plazo | Estado | Observaciones |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Energía del Este SRL | 199009118 | Ana Soto | 809-555-0303 | servicio@energia.local | Av. Sabana Larga 1 | Servicios | Otros | Contado | (vacío) | Activo | Contrato 4471 |
| TeleCaribe SRL | 199009134 | Iván Mota | 809-555-0304 | empresas@telecaribe.local | Av. Lope de Vega 30 | Servicios | Otros | Ambas | 30 días | Activo | Línea y fibra |
| Luis Peralta | 99900009087 | Luis Peralta | 829-555-0305 | luis@peralta.local | Calle 8 núm. 12 | Productos y servicios | Mantenimiento | Ambas | 30 días | Activo | Herrero |

Agrega una cuarta fila sin RNC. **Resultado:** antes de guardar marca esa fila con error; bórrala e importa.

### 4.2 Clientes

**Clientes → + Nuevo cliente**:

| Campo | Cliente 1 | Cliente 2 | Cliente 3 | Cliente 4 |
|---|---|---|---|---|
| Tipo de cliente | Persona jurídica | Persona jurídica | Persona física | Persona física |
| Razón social / Nombre completo | Constructora del Norte SRL | Hotel Costa Azul SRL | Ramón Castillo | Cliente de contado |
| RNC / Cédula o RNC | `199009029` | `199009126` | `99900009079` | (vacío) |
| Teléfono principal (op.) | 809-555-0401 | 809-555-0403 | 829-555-0405 | (vacío) |
| Correo electrónico (op.) | pagos@delnorte.local | cuentas@costaazul.local | ramon@castillo.local | (vacío) |
| Teléfono alternativo (op.) | 829-555-0402 | 829-555-0404 | 849-555-0406 | (vacío) |
| Dirección (op.) | Av. Hermanas Mirabal 45 | Autopista Las Américas km 30 | Av. Venezuela 60 | (vacío) |
| Provincia y municipio (op.) | Santo Domingo / Santo Domingo Norte | Santo Domingo / Boca Chica | Santo Domingo / Santo Domingo Este | (vacío) |
| País | República Dominicana | República Dominicana | República Dominicana | República Dominicana |
| Comprobante habitual | Crédito fiscal | Crédito fiscal | Crédito fiscal | Consumidor final |
| Condición de pago | Ambas | Ambas | Ambas | Contado |
| Categoría | Mayorista | Corporativo | Frecuente | Regular |
| Estado | Activo | Activo | Activo | Activo |
| Observaciones (op.) | Recibe de 8 a 12 | Pedir orden de compra | Llamar antes de entregar | Ventas de mostrador |

Con **Importar desde Excel**, tres más para cubrir las demás opciones (llena también teléfono, correo, dirección y observaciones con lo que quieras):

| Nombre | Tipo | RNC | Comprobante | País | Estado |
|---|---|---|---|---|---|
| Zona Franca Las Palmas SRL | Persona jurídica | 199009169 | Regímenes especiales | República Dominicana | Activo |
| Ayuntamiento de Prueba | Persona jurídica | 199009142 | Gubernamental | República Dominicana | Activo |
| Caribbean Builders Inc | Persona jurídica | (vacío) | Consumidor final | Estados Unidos | Inactivo |

**Resultado:** la zona franca y el ayuntamiento exigen RNC. El de Estados Unidos admite teléfono con `+1`, provincia `Florida` y ciudad `Miami`; por estar
inactivo, no se le puede facturar.

### 4.3 Artículos

**Productos y servicios → + Nuevo artículo**:

| Campo | Artículo 1 | Artículo 2 | Artículo 3 |
|---|---|---|---|
| Tipo de artículo | Producto | Producto | Servicio |
| Nombre | Martillo de uña 16 oz | Cemento gris 42.5 kg | Instalación a domicilio |
| SKU (op.) | MAR-016 | CEM-425 | SRV-INS |
| Categoría | Mercancías | Mercancías | Mantenimiento |
| Código de barras (op.) | 7460000001016 | 7460000001425 | — |
| Unidad de medida | Unidad | Paquete | Servicio |
| Descripción (op.) | Mango de fibra de vidrio | Saco para uso general | Incluye transporte en la ciudad |
| Costo (RD$) | 350 | 380 | 0 |
| Precio sin ITBIS (RD$) | 600 | 520 | 1,500 |
| ITBIS | Gravado — 18% | Gravado — 18% | Gravado — 18% |
| Controlar existencias | Marcado | Marcado | — |
| Existencia inicial | 20 | 100 | — |
| Stock mínimo | 5 | 30 | — |
| Stock máximo (op.) | 60 | 300 | — |
| Ubicación (op.) | Pasillo 1, tramo B | Patio | — |
| Proveedor principal (op.) | Distribuidora Ferretera Central SRL | Distribuidora Ferretera Central SRL | (vacío) |
| Estado | Activo | Activo | Activo |
| Disponible para ventas / compras | Sí / Sí | Sí / Sí | Sí / No |

**Resultado:** el precio final del martillo es 708.00 y su ficha muestra la existencia inicial en el historial. Si dejas el SKU vacío, se genera solo; si
lo repites, lo rechaza.

Con **Importar desde Excel**, todas las columnas:

| Nombre | SKU | Tipo | Categoría | Precio | Costo | ITBIS | Unidad | Inicial | Mín. | Máx. | Ubicación | Código de barras | Descripción | Estado |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Taladro eléctrico 1/2 | TAL-012 | Producto | Mercancías | 4200 | 2800 | 18% | Unidad | 6 | 2 | 15 | Vitrina | 7460000001012 | 650 W, con maletín | Activo |
| Manual de construcción | LIB-001 | Producto | Otros | 500 | 300 | Exento | Unidad | 10 | 2 | 20 | Vitrina | 7460000001002 | Segunda edición | Activo |
| Café molido 1 lb | CAF-001 | Producto | Alimentos y bebidas | 395 | 240 | 16% | Libra | 12 | 5 | 40 | Pasillo 3 | 7460000001001 | Tostado oscuro | Activo |

### 4.4 Lo que ya se debía

**Importar desde Excel** en Cuentas por cobrar y en Cuentas por pagar:

| Módulo | Quién (o su RNC) | Número | Fecha | Vence | Saldo | ITBIS incluido |
|---|---|---|---|---|---|---|
| Por cobrar | Constructora del Norte SRL | FV-0101 | Hace dos meses | Día 15 anterior | 11,800.00 | 1,800.00 |
| Por cobrar | Hotel Costa Azul SRL | FV-0098 | Hace dos meses | Día 1 anterior | 8,260.00 | 1,260.00 |
| Por pagar | Distribuidora Ferretera Central SRL | DF-0450 | Hace dos meses | Día 20 anterior | 23,600.00 | 3,600.00 |

Llena las dos columnas de identificación, el documento y el nombre. En la de por pagar, **Tipo**: Compra.

**Resultado:** aparecen vencidas y no cuentan como ventas ni compras. Impórtalas otra vez: dice que ya existen.

## 5. El mes anterior

Todas las fechas son del mes pasado. **Opcionales** son los campos que puedes dejar vacíos o con lo que ya proponen.

1. **Día 2, aporte de la dueña.** Ingresos y egresos → **+ Nuevo movimiento**: ingreso, **Aportación de socios**, concepto `Aporte para capital de trabajo`,
   transferencia a Banco Popular, referencia `000502`, `50,000.00`.
   **Opcionales:** persona o entidad `Rosa Mejía`; observaciones `Aprobado por los socios`.
2. **Día 3, compra de mercancía.** Compras y gastos → **+ Registrar compra o gasto**: Distribuidora Ferretera Central, crédito fiscal, NCF `B0100000501`, a
   crédito a 30 días, **Recibida completamente**, `50` cementos a 380 y `10` martillos a 350. **Resultado:** RD$26,550.00. Quedan 150 cementos y 30
   martillos.
   **Opcionales:** factura del proveedor `DF-0931`; almacén `Almacén principal`; tipo de gasto `09 · Compras y gastos del costo de venta`, el propuesto;
   observaciones `Pedido telefónico`.
3. **Día 8, factura sin rango.** Facturación → **+ Nueva factura**: Constructora del Norte, a crédito a 30 días, `40` cementos y `1` instalación. **Emitir
   factura**. **Resultado:** pide cargar el rango B01. Usa **Guardar borrador**, carga B01 del 1 al 50 en Comprobantes, vuelve al borrador y emítelo.
   **Resultado:** NCF `B0100000001`, subtotal 22,300.00, ITBIS 4,014.00, total **RD$26,314.00**. Llega el correo a pagos@delnorte.local.
   **Opcionales:** tipo de ingreso `Por operaciones (no financieros)`, el propuesto; observaciones `Entregar en la obra de Villa Mella`, que salen impresas.
4. **Día 5, alquiler con retenciones.** Gasto operativo a Julia Paredes, NCF `B0100000031`, categoría **Alquiler**, concepto `Alquiler del local`, `20,000`
   + 18 %, a crédito a 30 días. Luego, en Cuentas por pagar, págalo el mismo día 5: monto `23,600`, transferencia desde Banco Popular, referencia
   `000505`, y marca **Retener impuestos al proveedor**: ISR **Alquileres** sobre 20,000 e ITBIS **Persona física o informal** sobre 3,600.
   **Resultado:** retiene 3,000.00 de ISR y 3,600.00 de ITBIS; Julia recibe **17,000.00** y el saldo queda en 0.
   **Opcionales:** factura del proveedor `REC-11`; qué se compró `Servicios`; tipo de gasto `03 · Arrendamientos`; uso del ITBIS `Se adelanta
   completo`; observaciones en el gasto y notas en el pago.
5. **Día 10, venta de contado.** Cliente de contado, efectivo a Caja general: `4` martillos y `1` manual. **Resultado:** NCF `B0200000001`, ITBIS 432.00 (el
   manual es exento), total **RD$3,332.00**.
   **Opcionales:** referencia del pago `CAJA-1`; en efectivo no es obligatoria.
6. **Día 12, electricidad.** Gasto operativo a Energía del Este, NCF `B0100000777`, categoría **Electricidad**, concepto `Electricidad del mes`, `4,000` con
   ITBIS 0 %, de contado por transferencia desde Banco Popular, referencia `000512`.
   **Opcionales:** factura del proveedor `EE-55210`; tipo de gasto `02 · Trabajos, suministros y servicios`; observaciones `Medidor 88123`.
7. **Día 15, cobro del saldo inicial.** Cuentas por cobrar → FV-0101 → **Registrar cobro**: 11,800.00, transferencia a Banco Popular, referencia `000515`.
   **Resultado:** recibo `REC-FE-000001`.
   **Opcionales:** notas `Avisó por teléfono`.
8. **Día 18, venta con tarjeta.** Ramón Castillo, crédito fiscal, de contado con tarjeta a **Tarjetas por liquidar**, `2` taladros. **Resultado:**
   **RD$9,912.00**.
   **Opcionales:** referencia `4421`, los últimos dígitos de la tarjeta; observaciones `Garantía de un año`.
9. **Día 20, el banco liquida la tarjeta.** Dos movimientos: egreso de **Comisiones bancarias** desde Tarjetas por liquidar, `247.80`; y transferencia
   interna de Tarjetas por liquidar a Banco Popular, `9,664.20`; referencia `000520` en ambos. **Resultado:** Tarjetas por liquidar queda en 0.
   **Opcionales:** persona o entidad `Banco Popular` (solo en el egreso) y observaciones.
10. **Día 22, pago al proveedor.** Cuentas por pagar → DF-0450: 23,600.00, transferencia desde Banco Popular, referencia `000522`.
    **Opcionales:** notas `Salda la deuda anterior`.
11. **Día 25, depósito.** Transferencia interna de Caja general a Banco Popular, `5,000`, referencia `000525`.
    **Opcionales:** observaciones `Depositó Julia Santos`.
12. **Día 28, cobro con retención.** Factura de Constructora del Norte → **Registrar cobro**: monto `26,314.00`, transferencia a Banco Popular, referencia
    `000528`, marca **El cliente retuvo impuestos** e ITBIS retenido `1,204.20`. **Resultado:** saldo 0; al banco entran **25,109.80**.
    **Opcionales:** ISR retenido `0.00`; notas `Constancia 2231`.

**Existencias al terminar:** 26 martillos, 110 cementos, 4 taladros y 9 manuales.

## 6. Banco, reportes y cierre del mes anterior

### 6.1 Conciliar el banco

1. **Ingresos y egresos → Conciliación bancaria**, cuenta Banco Popular, el mes anterior. **Importar estado de cuenta → Descargar plantilla** y escribe:

   | Fecha | Descripción | Referencia | Débito | Crédito |
   |---|---|---|---|---|
   | Día 2 | CR APORTE ROSA MEJIA | 000502 | | 50000.00 |
   | Día 5 | DB TRANSFERENCIA JULIA PAREDES | 000505 | 17000.00 | |
   | Día 12 | DB ENERGIA DEL ESTE | 000512 | 4000.00 | |
   | Día 15 | CR CONSTRUCTORA DEL NORTE | 000515 | | 11800.00 |
   | Día 20 | CR LIQUIDACION TARJETAS | 000520 | | 9664.20 |
   | Día 22 | DB DISTRIBUIDORA FERRETERA | 000522 | 23600.00 | |
   | Día 25 | CR DEPOSITO EN EFECTIVO | 000525 | | 5000.00 |
   | Día 28 | CR CONSTRUCTORA DEL NORTE | 000528 | | 25109.80 |
   | Día 28 | DB IMPUESTO 0.15% LEY 288-04 | | 66.90 | |

   **Resultado:** 9 líneas, 8 con coincidencia propuesta y diferencia de **−66.90**. Importa el archivo otra vez: no agrega ninguna.
2. **Conciliar 8 coincidencias**. **Resultado:** queda solo el impuesto.
3. En esa línea, **Buscar movimiento → Registrar movimiento**: egreso de **Comisiones bancarias**, concepto `Impuesto 0.15 %`, referencia `000529`. **Resultado:**
   la línea se concilia con el movimiento nuevo: 0 por conciliar y diferencia **0.00**.
4. Usa **Deshacer** en una línea y concíliala otra vez.

### 6.2 Reportes

**Reportes financieros**, mes anterior:

| Reporte | Resultado |
|---|---|
| Estado de resultados | Ventas netas 33,600.00 · costo 22,500.00 · utilidad bruta 11,100.00 · gastos operativos 24,000.00 · comisiones 314.70 · utilidad **−13,214.70**. El costo incluye los taladros y el manual, que ya tenías: sale de su ficha |
| Flujo de efectivo | Operación 5,239.10 · aporte 50,000.00 · variación **55,239.10** · de 315,000.00 a **370,239.10** |
| 606 | 3 registros · facturado sin ITBIS 46,500.00 · ITBIS 7,650.00 · retenido: ITBIS 3,600.00 e ISR 3,000.00 |
| 607 | 2 facturas · facturado 30,700.00 · ITBIS 5,526.00 · ITBIS retenido 1,204.20. La de consumo va en el resumen |
| 608 | Vacío |
| IT-1 | ITBIS cobrado 5,958.00 · deducible 7,650.00 · nuevo saldo a favor **2,896.20** · retenido a proveedores 3,600.00 |

En el 606, pulsa **Marcar como presentado** con la fecha de hoy. **Resultado:** "Presentado el…" y tu nombre. **Quitar la marca** lo devuelve a pendiente y el
**Historial** guarda los dos cambios. Déjalo marcado. No envía nada a la DGII.

Usa **Descargar TXT** en el 606 y el 607. En el IT-1, pulsa **Guardar borrador**: el mes siguiente usará ese saldo a favor.

En el estado de resultados pulsa **Ejercicio fiscal**. **Resultado:** el rango va del 1 de julio a hoy.

**Cuentas:** Banco Popular **356,907.10** · Caja general **8,332.00** · Caja chica 5,000.00 · Tarjetas 0.00.

### 6.3 Cerrar el mes

1. **Cierre de mes → Cerrar mes**. **Resultado:** "Libros cerrados hasta el…".
2. Registra un gasto con fecha del mes anterior. **Resultado:** "El mes está cerrado".
3. **Reabrir mes** con un motivo y ciérralo de nuevo. **Resultado:** el historial guarda quién, cuándo y por qué.

## 7. El mes actual, con factura electrónica

Todo con fecha de **hoy**.

### 7.1 Pasar a electrónica

1. **Comprobantes**: en B01, **Anular sin usar**, del `41` al `50`, tipo 02, motivo `Cambio a facturación electrónica`.
2. **Configuración → Fiscal**: modalidad **Electrónica**. **Resultado:** las facturas nuevas salen con e-NCF.
3. **Caja y cobros → Abrir caja**: efectivo `2,000`, 8 horas. Ábrela con la misma persona que hará las facturas de 7.2: las ventas en efectivo cuentan en
   el turno de quien las emite.

### 7.2 Las respuestas de la DGII

Antes de cada factura, elige la respuesta en **Comprobantes → Ambiente de pruebas de facturación electrónica**.

| # | Respuesta | Factura | Resultado |
|---|---|---|---|
| 1 | Acepta | Constructora del Norte, a crédito a 30 días: `10` cementos y `2` martillos | `E310000000001`, **RD$7,552.00**. En segundos, **Aceptada**, con QR |
| 2 | Acepta con observaciones | Cliente de contado, efectivo a Caja general: `1` taladro | `E320000000001`, RD$4,956.00. Aceptada, con el motivo |
| 3 | Rechaza | Ramón Castillo, crédito fiscal, a crédito: `1` martillo | `E310000000002`, RD$708.00. **Rechazada**, con el motivo |
| 4 | Acepta | En la rechazada: **Corregir cliente** (cambia el teléfono) y **Reenviar a la DGII** | Aceptada con `E310000000003`; sigue siendo la misma factura |
| 5 | Queda en proceso | Cliente de contado, efectivo a Caja general: `2` martillos | RD$1,416.00, **En proceso**. Cambia a **Acepta**: se acepta sola |

Prueba también **Imprimir**. El correo al cliente sale cuando la DGII acepta, no antes.

### 7.3 Caja

1. Mira el turno. **Resultado:** en **Ventas de contado en efectivo** están las facturas 2 y 5: 4,956.00 y 1,416.00.
2. **Cobrar** la factura 1 con dos medios: `4,000` en efectivo a Caja general y `2,000` por transferencia a Banco Popular, referencia `000601`.
   **Resultado:** nuevo saldo **1,552.00**. **Imprimir recibo**. **Opcionales:** observaciones `Abono de la obra` y referencia del efectivo.
3. **Cobrar** la de Ramón Castillo con `1,000` en efectivo. **Resultado:** cambio de **292.00** y factura pagada.
4. **Extender turno** una hora.
5. **Arqueo y cierre**: `13,072`. **Resultado:** esperaba 13,080.00, faltan 8.00 y exige una nota. Escribe `13,080`: diferencia 0.
   **Opcionales:** notas del arqueo `Sin novedad`. Ciérralo e **Imprimir cierre**.

Los 13,080.00 son el efectivo inicial (2,000.00), las dos ventas (6,372.00) y lo cobrado menos el cambio (4,708.00). Sin turno abierto, una venta en
efectivo entra a Caja general, pero no a un turno.

### 7.4 Nota de crédito

En la factura 1, **Nota de crédito**: `1` martillo, motivo `Mercancía defectuosa`, con devolución al inventario. **Resultado:** `E340000000001` por
**RD$708.00** y la deuda baja a **844.00**.

### 7.5 Compras del mes

1. **Pedido por partes.** Distribuidora Ferretera Central, NCF `E310000000901`, a crédito a 30 días, **Pendiente de recepción**, `10` taladros a 2,800.
   **Resultado:** RD$33,040.00 y las existencias no cambian. En **Recepciones**, recibe `6` y después `4`: pasa por **Recibida parcialmente** y termina
   completa.
   **Opcionales:** factura del proveedor `DF-0960`; observaciones de la compra y de cada recepción, como `Una caja llegó golpeada`.
2. **Devolución al proveedor.** En esa compra, **Notas del proveedor**: crédito, NCF `E340000000051`, bienes `2,800`, ITBIS `504`, y `1` taladro
   devuelto. **Resultado:** la deuda baja a **29,736.00**.
3. **Activo.** **Adquisición de activos** al mismo proveedor, NCF `B0100000502`, mobiliario, `Estantería metálica` por `15,000` + 18 %, de contado por
   transferencia desde Banco Popular, referencia `000602`. **Resultado:** RD$17,700.00.
   **Opcionales:** factura del proveedor `DF-0961`; qué se compró `Bienes`; tipo de gasto `10 · Adquisiciones de activos`; observaciones.

### 7.6 Otros movimientos

1. Egreso de **Otros egresos** desde Caja chica, en efectivo, `Botellones de agua`, `500`. **Opcionales:** persona o entidad `Agua Clara`, referencia `R-18`
   y observaciones. En su detalle, adjunta un PDF o una foto y descárgalo.
2. Otro egreso igual de `900`; en su detalle, **Anular movimiento** con un motivo. **Resultado:** sigue en la lista como anulado y no resta del saldo.
3. **Pago de impuestos** a la DGII por lo retenido el mes anterior: `6,600`, transferencia desde Banco Popular, referencia `000603`.

## 8. Comprobar el mes actual

Desde el día 1 hasta hoy:

| Dónde | Resultado |
|---|---|
| Existencias | 22 martillos · 100 cementos · 12 taladros · 9 manuales |
| Estado de resultados | Ventas netas 11,800.00 · costo 8,000.00 · utilidad bruta 3,800.00 · otros egresos 500.00 · utilidad **3,300.00** |
| Flujo de efectivo | Operación 5,980.00 · inversión −17,700.00 · variación **−11,720.00** · saldo final **358,519.10** |
| 606 | 3 registros, uno de ellos la nota · facturado 40,200.00 · ITBIS 7,236.00 |
| 607 | Sin filas: los 5 comprobantes son electrónicos y la DGII ya los tiene |
| 608 | B01 del 41 al 50, 10 comprobantes |
| IT-1 | Cobrado 2,124.00 · deducible 7,236.00 · saldo anterior 2,896.20, puesto solo · nuevo saldo a favor **8,008.20** |
| Cuentas | Banco Popular **334,607.10** · Caja general **19,412.00** · Caja chica **4,500.00** |

El pago de impuestos sale en el flujo de efectivo, pero no en el estado de resultados.

## 9. Lo demás

Estos pasos agregan datos: desde aquí, las cifras de la etapa 8 cambian.

### 9.1 Los importes opcionales

Son los campos que casi ninguna operación usa, pero que cambian el total. Todo con fecha de hoy y la DGII en **Acepta**.

1. **Factura con descuento, propina y otros impuestos.** Constructora del Norte, crédito fiscal, de contado por transferencia a Banco Popular, referencia
   `000701`: `5` cementos con **Descuento** `5` % y `2` cafés. **Tipo de ingreso**: `Otros ingresos`. Marca **La factura cobra propina legal, selectivo u
   otros impuestos**: selectivo `50`, otros `20`, propina `326`. Observaciones: `Entregar por la puerta de atrás`.
   **Resultado:** subtotal 3,390.00 · descuento 130.00 · ITBIS 571.00 (18 % y 16 %) · total **RD$4,227.00**.
2. **Teléfono, con impuestos e ITBIS repartido.** Gasto operativo a TeleCaribe, factura del proveedor `TC-88120`, NCF `E310000000333`, **Internet y
   telefonía**, concepto `Internet y teléfonos`, `3,000` + 18 %, de contado por transferencia, referencia `000702`. Marca **La factura trae propina legal,
   selectivo u otros impuestos**: selectivo `300`, otros `60`. **Uso del ITBIS**: `Se reparte`, `140` al costo y `200` sujeto a proporcionalidad.
   **Resultado:** **RD$3,900.00**. El 606 separa cada importe y el IT-1 calcula cuánto de los 200 se deduce.
3. **Bienes y servicios con retención al contado.** Gasto operativo a Luis Peralta, factura del proveedor `015`, NCF `B0100000045`, **Mantenimiento**, concepto
   `Reparación del portón, con materiales`, `6,000` + 18 %. **Qué se compró**: `Bienes y servicios`, con `4,000` de servicios. **Tipo de gasto**: `04 ·
   Gastos de activos fijos`. De contado con **cheque** desde Banco Popular, referencia `000703`. **Retener impuestos al proveedor**: ISR **Servicios técnicos** sobre
   4,000 e ITBIS **Persona física o informal** sobre 1,080. **Resultado:** total 7,080.00; retiene 120.00 y 1,080.00; salen del banco **5,880.00**.
4. **Compra con descuento.** Distribuidora Ferretera Central, factura del proveedor `DF-0977`, NCF `B0100000503`, a crédito, `20` martillos a 350 con
   **Descuento** `5` %, recibida completamente. **Resultado:** descuento 350.00 · total **RD$7,847.00**.
5. **Nota de débito del proveedor.** En esa compra, **Notas del proveedor**: débito, NCF `B0300000012`, motivo `Diferencia de precio`, bienes `500`, ITBIS
   `90`. **Resultado:** la deuda sube a **8,437.00**.
6. **Gasto menor.** Gasto operativo, tipo de comprobante **Gastos menores**, NCF `B1300000001`, **Otros**, concepto `Bombillos`, `300` sin ITBIS, de contado en
   efectivo desde Caja chica.
7. **Nota de crédito con dinero devuelto.** En la factura 5 de la [etapa 7.2](#72-las-respuestas-de-la-dgii), la de 2 martillos: acredita `1`, motivo
   `El cliente cambió de idea`, con devolución al inventario. Como estaba pagada, pide cómo devolver el dinero: efectivo desde Caja general, referencia
   (op.) `DEV-1`. **Resultado:** devuelve **RD$708.00** y aparece como egreso en Ingresos y egresos. Con un turno abierto,
   también se descuenta de él.
8. **Régimen especial.** Factura a Zona Franca Las Palmas, de contado por transferencia a Banco Popular, referencia `000704`: `10` cementos. **Resultado:**
   el tipo **Regímenes especiales** se elige solo y las líneas quedan en 0 %. `E440000000001`, **RD$5,200.00** sin ITBIS. En el IT-1 está en la casilla 6 del
   Anexo A y en la 5 del formulario.
9. **Gubernamental.** Factura a Ayuntamiento de Prueba, a crédito a 30 días: `1` instalación. **Resultado:** el tipo **Gubernamental** no se ofrece. Guárdala como
   borrador, marca B15 en Configuración → Fiscal, vuelve al borrador y elígelo: `E450000000001`, **RD$1,770.00**.
10. **Nota del proveedor con sus impuestos.** En el gasto 2 (TeleCaribe), **Notas del proveedor**: crédito, NCF `E340000000077`, motivo `Días sin servicio`,
    servicios `1,000`, ITBIS `180`. Marca **La nota trae propina legal, selectivo u otros impuestos**: selectivo `301`, otros `20`. **Resultado:** dice que
    solo quedan RD$300.00 de selectivo. Con selectivo `100`: total **RD$1,300.00**, que el proveedor devuelve por transferencia a Banco Popular, referencia
    `000705`. En el 606 la nota sale con selectivo 100 y otros 20.

### 9.2 Cotizaciones, avisos y consulta

1. **Cotización.** Facturación → Cotizaciones → **+ Nueva cotización**: Constructora del Norte, válida por 15 días, `20` cementos con descuento de `5` %
   (op.) y `1` instalación; observaciones (op.) `Entrega en 3 días`. **Resultado:** `COT-FE-000001`, RD$13,428.40. **Convertir en factura**: crea un
   borrador con esos precios. Crea otra y usa **Marcar como rechazada** y **Reabrir**.
2. **Recurrente.** Facturación → Recurrentes → **+ Nueva recurrente**: Hotel Costa Azul, mensual, próxima factura hoy, fecha de fin (op.) dentro de un
   año, a crédito con `30` días para pagar, tipo de ingreso `Por operaciones`, `1` instalación con descuento (op.) `0`, observaciones (op.) `Mantenimiento
   mensual`. **Resultado:** en un minuto aparece el borrador en Facturación. Prueba **Pausar** y **Reanudar**.

3. **Recordatorios.** Cuentas por cobrar → FV-0098 → **Enviar recordatorio**. Marca **Incluir todo lo que tiene vencido** (op.). **Resultado:** correo a
   cuentas@costaazul.local; hoy no deja
   enviar otro. En **Recordatorios automáticos** elige los días: empiezan mañana.
4. **Antigüedad.** Cuentas por cobrar y por pagar → **Antigüedad por cliente** y **por proveedor**. Hotel Costa Azul sale vencido.
5. **Factura electrónica recibida.** Compras y gastos → Facturas recibidas → **Recibir factura de prueba**, de Distribuidora Ferretera Central.
   **Aprobar** y **Registrar compra**: el formulario llega lleno y falta elegir el producto de cada línea. Recibe otra y usa **Rechazar** con un motivo.
   Prueba también con **Qué factura** (op.):
   - `Restaurante, con propina legal`, de una empresa no registrada: propina 510.00, total **RD$6,528.00**.
   - `Internet y teléfono, con selectivo y CDT`, de TeleCaribe: selectivo 735.00, otros 147.00, total **RD$9,555.00**. En **Registrar compra** elige
     **Gasto operativo**: los impuestos ya vienen escritos y el total coincide.
6. **Ventas.** Filtra el mes, abre una venta y usa **Exportar CSV**. Haz lo mismo en Ingresos y egresos.
7. **Dashboard.** Mes anterior: 3 ventas por RD$39,558.00 y compras por RD$54,150.00. Mira también existencias bajas, por cobrar, alertas y
   proyección; con tan poca historia, estas dos pueden no tener qué mostrar.
8. **Asistente.** Pregunta "¿Quién me debe más?" y "¿Qué productos se venden más?". Si no está encendido, lo dice.

### 9.3 El contador de varias empresas

Necesita que la empresa del [anexo](#anexo-una-empresa-con-cuatro-meses-de-datos) ya esté llena.

1. Con Rosa, invita a `contador@sanigest.local` como **Contador**. Es la contadora de Suministros Faro Este (contraseña `SaniGestDemo2026`).
2. Entra con ella y acepta la invitación desde **Mis empresas**. Cierra sesión y vuelve a entrar. **Resultado:** empieza en **Mis clientes**, con las dos
   empresas y el mes anterior.
3. Mira las filas. **Resultado:** en La Esperanza, el mes cerrado, el 606 presentado y el IT-1 con "A pagar RD$3,600.00" y "Saldo a favor RD$2,896.20". En Faro
   Este, los cuatro pendientes o vencidos, según el día. Con el mes de antes, los cuatro presentados.
4. **Marcar como presentado** el 607 de La Esperanza. **Resultado:** cambia sin salir de la lista. Rosa lo ve en Reportes financieros → 607.
5. **Ver 608** de Faro Este. **Resultado:** abre ese reporte de esa empresa y ese mes. En el menú de su nombre, **Mis clientes** vuelve a la lista.
6. Con Rosa, quítale el acceso en **Usuarios**. **Resultado:** la empresa desaparece; con una sola, ya no hay **Mis clientes**.

## 10. Lo que debe rechazar

| # | Qué intentar | Resultado |
|---|---|---|
| 1 | Vender `1000` martillos | "Existencias insuficientes", con las disponibles |
| 2 | Emitir una factura con fecha de mañana | "No puede ser posterior a hoy" |
| 3 | Registrar otra compra al mismo proveedor con el NCF `B0100000501` | "Ya está registrado con este proveedor en CMP-000001" |
| 4 | Cobrar más que el saldo desde Cuentas por cobrar | No lo permite |
| 5 | Acreditar 5 martillos en la factura 1 de la etapa 7 | Solo queda 1 por acreditar |
| 6 | Editar una factura emitida | No hay botón: se corrige con nota de crédito |
| 7 | Registrar un cliente con RNC `123456789` | RNC inválido |
| 8 | Registrar otro cliente con RNC `199009029` | Avisa que ya existe |
| 9 | Anular un movimiento manual ya conciliado | Pide deshacer la conciliación primero |
| 10 | Cargar en B01 un rango que incluya del 41 al 50 | Dice que están anulados |
| 11 | Editar la misma cotización en dos ventanas | La segunda avisa que cambió y no la pisa |
| 12 | Pulsar varias veces **Emitir factura** | Se emite una sola |

## 11. Permisos por rol

Entra con cada persona de la etapa 3 y compara:

| Módulo | Propietario y administrador | Facturador | Cajero | Compras | Contador | Consulta |
|---|:-:|:-:|:-:|:-:|:-:|:-:|
| Dashboard | ✓ | | | | ✓ | ✓ |
| Facturación | Emite | Emite | Mira | | Mira | Mira |
| Caja y cobros | ✓ | | ✓ | | Solo turnos | |
| Clientes | Edita | Edita | Mira | | Mira | Mira |
| Proveedores | Edita | | | Edita | Mira | Mira |
| Productos y servicios | Edita | Mira, sin costos | Mira, sin costos | Edita | Mira | Mira |
| Ventas | ✓ | ✓ | | | ✓ | ✓ |
| Compras y gastos | Registra | | | Registra compras | Registra gastos | Mira |
| Cuentas por cobrar | Cobra | Mira | Cobra | | Mira y envía recordatorios | Mira |
| Cuentas por pagar | Paga | | | Mira | Paga | Mira |
| Ingresos y egresos | Registra | | | | Registra | Mira |
| Reportes financieros | ✓ | | | | ✓ | ✓ |

- Con Julia (cajera), escribe a mano http://localhost:3000/reports/income-statement. **Resultado:** "Sin acceso".
- Con Elena (contadora), en Cierre de mes. **Resultado:** puede cerrar, pero no reabrir.
- Con Mario (facturador), abre una factura. **Resultado:** no tiene **Nota de crédito**.
- Con Rosa, cambia el rol de Mario a Administrador. **Resultado:** al recargar, ve todos los módulos, pero no puede pagar el plan.

## 12. Suscripción y panel de plataforma

### 12.1 Pagar

**Empresa y equipo → Suscripción**. Si empezaste con la prueba gratis:

| Tarjeta | Resultado |
|---|---|
| Visa terminada en 0002 | Rechazada por fondos insuficientes; nada cambia |
| Visa terminada en 4242 | Aprobada, plan activo y correo a contacto@esperanza.local |

Con el plan activo, prueba **Cancelar renovación**, **Reactivar renovación** y **Cambiar a Básico al renovar**. Si pagaste al registrarte, prueba la tarjeta
rechazada con otra empresa. Los vencimientos y la renovación fallida se ven en minutos siguiendo [subscriptions.md](subscriptions.md#probar-en-local).

### 12.2 Panel de SaniGest

1. Entra con `plataforma@sanigest.local` (contraseña `SaniGestDemo2026`). La primera vez pide configurar la verificación en dos pasos con una app como
   Google Authenticator.
2. **Empresas**: abre Ferretería La Esperanza. **Resultado:** plan, consumo y pagos, sin ver sus facturas ni clientes.
3. **Suspender empresa** con un motivo. **Resultado:** Rosa ve el aviso y solo puede consultar; con **Contactar a SaniGest** escribe un mensaje, que llega a
   Mailpit. **Reactivar empresa** lo devuelve todo.
4. **Registro de accesos**. **Resultado:** cada ficha abierta y cada cambio, con quién y cuándo.

### 12.3 Al final: entregar la empresa

En **Empresa y equipo → Mi empresa**, **Transferir propiedad** a Mario. **Resultado:** él pasa a ser el propietario y Rosa pierde el control del plan. Déjalo
para el final: solo Mario puede devolvértela.

## Anexo: una empresa con cuatro meses de datos

Para ver los módulos llenos sin escribir nada, entra con uno de estos usuarios de **Suministros Faro Este**. Contraseña de todos: `SaniGestDemo2026`.

| Correo | Nombre | Rol |
|---|---|---|
| `demo@sanigest.local` | Ramón Santana | Propietario |
| `admin@sanigest.local` | Andrea Polanco | Administrador |
| `facturador@sanigest.local` | Félix Marte | Facturador |
| `cajero@sanigest.local` | Carla Rosario | Cajero |
| `compras@sanigest.local` | Pedro Encarnación | Encargado de compras |
| `contador@sanigest.local` | Luisa Beltré | Contador |
| `lector@sanigest.local` | Víctor Abreu | Consulta |
| `plataforma@sanigest.local` | Paula Medina | Dueña de SaniGest, sin empresa |

| # | Menú | Qué hacer | Resultado |
|---|---|---|---|
| 1.1 | Dashboard | Cambia el período a un mes terminado | Ventas, compras, ticket promedio, más vendidos y gráfico con datos |
| 1.2 | Dashboard | Mira la proyección y las alertas | Aparecen porque la empresa tiene el plan Pro |
| 1.3 | Facturación | Busca `Duarte` y abre una factura | Número, NCF, cliente con RNC, líneas, ITBIS y total |
| 1.4 | Facturación | **Imprimir** | Vista de impresión solo con la factura, sin menús |
| 1.5 | Ventas | Filtra el mes anterior | Los indicadores cambian con el filtro |
| 1.6 | Clientes | Abre **Comercial Duarte SRL** | Ficha con sus facturas y lo que debe |
| 1.7 | Proveedores | Abre **Distribuidora Sol SRL** | Datos, condiciones y saldo |
| 1.8 | Productos y servicios | Abre **Resma de papel carta** | Existencias, costo, margen e historial de entradas y salidas |
| 1.9 | Compras y gastos | Filtra por gasto operativo | Alquiler, electricidad, teléfono y seguridad de cada mes |
| 1.10 | Cuentas por cobrar | Filtra las vencidas y abre **Antigüedad por cliente** | **Constructora Peravia SRL** es la que más debe |
| 1.11 | Cuentas por pagar | Abre **Antigüedad por proveedor** | Lo pendiente, separado por días de vencido |
| 1.12 | Ingresos y egresos | Elige un mes terminado y abre **Cuentas** | Saldo de Banco Popular, Caja general, Caja chica y Tarjetas por liquidar |
| 1.13 | Caja y cobros | **Ver turnos** | Al menos un turno cerrado de Carla Rosario, sin diferencia |
| 1.14 | Reportes financieros | Recorre todas las pestañas con un mes terminado | Estado de resultados, flujo de efectivo, cierre de mes, 606, 607, 608 e IT-1 con datos |
| 1.15 | Botón del asistente | Pregunta "¿Quién me debe más?" | Responde con datos de la empresa. Si el asistente no está encendido, lo dice |

## Volver a empezar

Para repetir el manual basta con registrar otra empresa con otro RNC. `docker compose down -v` y `docker compose up -d` borran **todas** las bases locales y
crean los datos de ejemplo de nuevo. Ver [docker.md](docker.md#rehacer-los-datos).
