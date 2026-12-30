# TODO de SaniGest

Actualizado el 29 de diciembre de 2026. Los detalles de cada tema están en `SaniGest-Seminario-2/docs/`.

## Dónde estamos

- Dev se desplegó por última vez el 25 de diciembre: le faltan más de 30 PR que ya están en `main` (punto de venta, cotizaciones, retenciones, 606/607/608, IT-1, conciliación…).
- La EC2 está **apagada** (~6 USD/mes fijos; encendida, ~0,10 USD más por hora).
- Encender o apagar: GitHub → Actions → **Power** → `start` / `stop`. Al encender tarda unos 7-10 minutos.
- Desplegar: PR a `main` → PR de `main` a `release-dev`. **Fusionar el segundo enciende la EC2.**

## Plan de ambientes

Sin UAT por ahora: somos dos, sin QA ni clientes, y tendría los mismos simuladores que dev. Dev hace de UAT.

| Etapa | Cuándo | Qué es real |
|---|---|---|
| 1. Dev actualizado | Ahora (sección 1) | La aplicación completa. Lo externo, simulado |
| 2. Dev conectado | Al terminar cada trámite de la sección 3 | Correos reales; Azul y e-CF en modo de prueba, sin dinero ni validez fiscal |
| 3. Producción, solo nosotros | Antes del primer cliente | Todo: una empresa nuestra, con pocas operaciones reales y pequeñas, y el contador al tanto (los comprobantes cuentan ante la DGII) |
| 4. Primer cliente | Cuando la 3 salga bien | Todo |

UAT: después de la etapa 4, como copia estable para revisar cada versión. Puede encenderse solo unos días antes de cada una.

Reglas de trabajo:
- Cada cambio lo prueba en dev quien no lo programó.
- Nada se fusiona en `main` con pruebas en rojo.

## 1. Actualizar y probar dev (lo siguiente)

Actualizar, en este orden:
- [ ] Fusionar el PR #235 (menú por tarea, permisos y turno de caja) con sus pruebas en verde.
- [ ] Subir la memoria de billing: llegó al 90 % de su límite (512 MB) al cargar los datos, y ahora hace más.
- [ ] Desplegar: PR de `main` a `release-dev`. Enciende la EC2.
- [ ] Cambiar la contraseña del usuario dueño: el sitio es público y la actual es fácil de adivinar.
- [ ] Decidir si se vuelven a cargar los datos demo, para que los módulos nuevos no salgan vacíos. Antes, revisar si hay algo en dev que conservar.

Probar:
- [ ] Recorrer entre los dos `SaniGest-Seminario-2/docs/manual-de-pruebas.md`, que tiene el paso a paso.
- [ ] Crear, editar y anular una factura.
- [ ] Emitir una factura electrónica con la DGII simulada: aceptada y rechazada.
- [ ] Registrar una compra, un gasto y un pago a proveedor.
- [ ] Abrir la caja, cobrar una factura y cerrar el turno.
- [ ] Invitar a un usuario y abrir la invitación desde Mailpit.
- [ ] Entrar con cada rol y revisar qué puede ver y hacer.
- [ ] Probar una suscripción con pago aprobado, rechazado y renovación fallida.
- [ ] Apagar la EC2 al terminar.
- [ ] Escribir la lista corta (unos 10 pasos) de lo que nunca puede fallar, para repasarla antes de cada versión: vender, cobrar, comprar, pagar, hacer una nota, cerrar el turno y revisar los reportes.

## 2. Mejoras del ambiente dev

- [ ] Borrar las imágenes viejas en cada despliegue: hoy se acumulan en un disco de 30 GB (`remote-deploy.sh`).
- [ ] Decidir si el apagado debe ser automático por la noche, para no pagar por olvido (recomendado).
- [ ] Decidir si dev necesita el asistente para una demo. Haría falta una clave aparte con tope de gasto. Recomendado: dejarlo apagado y usar en local el modelo gratuito.
- Se quedan simulados hasta la etapa 2: DGII, pagos con tarjeta y correos (Mailpit).

## 3. Trámites que dependen de terceros (empezar ya)

Son lo que más retrasa un entorno real. Orden: dominio, Azul y proveedor de e-CF.

- [ ] Comprar un dominio propio: hace falta para enviar correos reales.
- [ ] Afiliación con Azul para cobrar suscripciones con tarjeta. Preguntar por su ambiente de pruebas.
- [ ] Elegir un proveedor de e-CF ya certificado: con software propio son 14 pasos, con proveedor muchos menos. Preguntarle por su ambiente de pruebas antes de contratar. Cada empresa cliente se certifica con su propio certificado digital.
- [ ] Preguntar a la DGII, antes de contratar al proveedor ((809) 689-3444 o informacion@dgii.gov.do): "Si nuestro software emite e-CF a través de un proveedor ya autorizado, ¿necesitamos también la autorización de Proveedor de Servicios?". Con software propio sí hace falta: certificarse antes como emisor, actividad económica de software, custodia de certificados, disponibilidad garantizada y mesa de ayuda.
- [x] Dudas fiscales: por defecto se hace lo que dicen los documentos de la DGII, sin esperar a un contable. Si una empresa y su contable piden otra cosa, se hace solo para esa empresa.
  - Tasas de ISR: 15 % (alquileres, honorarios y otras rentas) y 3 % (servicios técnicos) en los pagos desde el 1 de julio de 2026.
  - En el 606 van todos los e-CF recibidos.
  - Responder un e-CF recibido es opcional, sin plazo: se da por aceptado al reportarlo en el 606.
  - Nota de crédito de más de 30 días en el IT-1: se suma de vuelta en la casilla 9 del Anexo A y se informa en la 43.
  - La DGII no lo dice y se queda como está: las facturas de consumo fuera del 606, el ITBIS repetido al reenviar por retención, y los números de un rango vencido fuera del 608.
- [ ] Definir los precios de los planes: los actuales son provisionales.

## 4. Funciones pendientes

**Ajustes a lo ya hecho, según las reglas de la DGII (lo siguiente en código)**

Rama 1, facturas y notas de crédito:
- [x] Nota de crédito con más de 30 días desde la factura: acreditar solo el precio, sin ITBIS.
- [x] Factura impresa completa: dirección, municipio, provincia y nombre comercial del emisor, vencimiento de la secuencia, título "Electrónica", unidad de medida, y gravado separado de exento.
- [x] Permitir solo ITBIS de 18 %, 16 %, 0 % y exento.
- [x] Distinguir 0 % (exportaciones) de exento en los productos.

Rama 2, compras (base del 606):
- [x] Tipo de gasto de la DGII (los 11 del 606) en compras, gastos y activos.
- [x] Separar bienes y servicios en el monto de cada compra.
- [x] Notas de crédito y de débito de proveedores (`docs/supplier-note-api.md`).

Más parecido a una empresa real:
- [x] Las ventas y devoluciones en efectivo cuentan en el turno de caja de quien las hace.
- [x] La existencia inicial entra al costo de ventas, con el costo de la ficha.
- [x] Cada opción de Configuración hace algo; las que no hacían nada se quitaron.
- [x] Los saldos de partida se escriben en un solo sitio: Ingresos y egresos, Cuentas.
- [x] Facturas a regímenes especiales (B14/E44) y gubernamentales (B15/E45), también en el IT-1.

Con el proveedor real de e-CF (sección 6):
- [ ] Consumo menor de RD$250,000: enviar solo el resumen, con su propio QR, y guardar el XML 10 años.
- [ ] Reutilizar el e-NCF rechazado cuando la DGII indique que la secuencia no se usó. Hoy siempre se toma uno nuevo.
- [ ] Espaciar las consultas de estado y dejar de consultar tras un límite.
- [ ] Contingencia (guía de la DGII, enero de 2025). Si la DGII no responde, ya se guarda y se reintenta solo. Falta:
  - Sin internet: emitir el e-CF sin conexión, con su leyenda, y enviarlo en 72 horas como máximo.
  - Si no se puede emitir el e-CF: pasar a la serie B, 15 días como máximo, y enviar en 30 días calendario los e-CF que reemplazan esos comprobantes. La empresa necesita tener secuencias B autorizadas.
  - Avisar a la empresa antes de que venza cada plazo.
- [ ] Datos que exige el XML: tipo de ingreso, documento extranjero del comprador y cantidades con 2 decimales.
- [ ] Guía dentro de SaniGest para que cada empresa se haga emisor electrónico, con su avance:
  - Requisitos: RNC, clave de la Oficina Virtual, certificado digital de quien la representa (entidad autorizada por INDOTEL) y formulario FI-GDF-016.
  - Etapas: solicitud, pruebas (datos, simulación y comunicación), declaración jurada, certificación y solicitud de los e-NCF.
  - Ajustar las etapas a lo que resuelva el proveedor de e-CF elegido.
- [ ] Más tipos de comprobante: 33, 41, 43, 46 y 47. Recibir también otros además del 31. (44 y 45 ya se emiten, con sus B14 y B15.)

**Facturación electrónica**
- [x] Notas de crédito (B04 y E34), que también anulan una factura emitida.
- [x] Anulación de rangos sin usar.
- [x] Plazo del ITBIS en las notas de crédito: 30 días calendario, también en descuentos y anulaciones (Reglamento 293-11, arts. 8 y 28; lo de los descuentos sale del foro de la DGII).
- [x] Recibir los e-CF de los proveedores y su aprobación comercial.
- [x] Nombre y RNC del emisor en la factura impresa, y QR en el correo.

**Ingresos y egresos**
- [x] Incluir las ventas y compras de contado.
- [x] Saldos inicial y final por cuenta, a partir de un saldo de partida.
- [x] Catálogo de cuentas por empresa, e indicar la cuenta en cobros, pagos y operaciones de contado.
- [x] Anular un movimiento manual, adjuntar el soporte y exportar en el servidor.

**Suscripciones**
- [x] Correos de vencimiento, pago y rechazo.

**Panel de plataforma (para los dueños de SaniGest, no para las empresas)**

Reglas: no muestra ventas, clientes ni facturas de las empresas, solo consumo y estado. Si soporte necesita entrar, con permiso de la empresa, por tiempo limitado y registrado.

Rama 1, acceso y consultas:
- [x] Rol propio de la plataforma, que no se obtenga desde una empresa ni por invitación, con verificación en dos pasos.
- [x] Registro de acciones: quién de SaniGest hizo qué, cuándo y por qué.
- [x] Resumen: empresas activas, en prueba y vencidas; ingreso mensual; altas y cancelaciones; pruebas que terminan pagando.
- [x] Empresas: buscar y ver plan, estado, usuarios, consumo del mes y última actividad.
- [x] Suscripciones y pagos: cobros aprobados y rechazados, pruebas por vencer, renovaciones fallidas y cancelaciones.

Rama 2, acciones:
- [x] La cuenta de SaniGest no registra empresas, y puede dar Pro sin costo a las empresas de los dueños.
- [x] Extender la prueba, suspender y reactivar una empresa.

Después, con clientes reales:
- [ ] Planes, precios y descuentos sin tocar la configuración (primero hay que definir los precios).
- [ ] Costo del asistente por empresa, cuando se use el modelo de pago.
- [ ] Estado del sistema: correos fallidos y comprobantes rechazados por la DGII.
- [ ] Avisos a las empresas: mantenimientos y novedades.
- [ ] Equipo de SaniGest con roles separados: soporte (solo consulta), finanzas y administrador.

## 5. Módulos nuevos para las empresas (en orden recomendado)

**1. Impuestos (primero)**
- [x] Leer la documentación de e-CF de la DGII y revisar qué reportes siguen siendo obligatorios.
- [x] Conseguir las plantillas del 607 y 608.
- [x] Conseguir el instructivo del IT-1 (formulario 2020, texto de julio de 2026).
- [x] Retenciones de ITBIS e ISR: las que se hacen a proveedores y las que hacen los clientes. Tasas guardadas con su fecha de vigencia (las de ISR cambian desde julio de 2026). Sin retención de ITBIS en los servicios de la Norma 02-05 entre empresas si el proveedor emite e-CF (Norma 02-26).
- [x] 606 (compras), en los dos planes. Con el resumen mensual de lo retenido, para el IR-17. Falta validar un archivo real con la herramienta de prevalidación de la DGII.
- [x] Registrar en compras y gastos lo que el 606 dejaba en blanco: propina legal, selectivo al consumo, otros impuestos o tasas, e ITBIS proporcional o llevado al costo.
- [x] Separar también la propina, el selectivo y los otros impuestos en las notas de proveedores, y leerlos de los e-CF recibidos (hoy, del simulador). Al conectar el proveedor real: entregar el código y el monto de cada `ImpuestoAdicional` (`docs/received-invoice-api.md`).
- [x] 607 (ventas) y 608 (anulados), en los dos planes: solo para comprobantes no electrónicos; los e-CF no se reportan ahí. Falta validar archivos reales con la herramienta de prevalidación de la DGII.
- [x] Pedir el RNC o la cédula del cliente también en las facturas tradicionales desde RD$250,000: sin él no pueden ir en el 607.
- [x] Registrar en las ventas lo que el 607 dejaba en blanco o fijo: tipo de ingreso (también en las recurrentes), propina legal, selectivo y otros impuestos. Las notas de crédito los devuelven en proporción.
- [x] Borrador del IT-1, en los dos planes (`/reports/it1`). Falta contrastarlo con una declaración real.

**2. Reportes financieros y contador**
- [x] Estado de resultados y flujo de efectivo (`/reports`). Criterios por defecto en `docs/report-api.md`.
- [x] Cuentas por cobrar y por pagar por antigüedad, por cliente y por proveedor, con CSV.
- [x] Cierre de mes: nadie cambia lo ya declarado (`/reports/month-closing`, `docs/month-close.md`).
- [x] Acceso para el contador: "Mis clientes" (`/clients`) y declaraciones marcadas como presentadas (`docs/tax-filings.md`). Un contador por empresa no cuenta en el plan.

**3. Vender y cobrar mejor**
- [x] Cotizaciones que se convierten en factura (`SaniGest-Seminario-2/docs/quote-api.md`). Queda enviarlas por correo.
- [x] Facturas recurrentes: igualas, alquileres y mensualidades (`SaniGest-Seminario-2/docs/recurring-invoice-api.md`). Crean borradores. Queda avisar de los borradores nuevos y no crearlos con la suscripción vencida.
- [x] Importar desde Excel clientes, productos y proveedores.
- [x] Importar desde Excel los saldos pendientes (cuentas por cobrar y por pagar).
- [x] Recordatorios de cobro por correo, enviados a mano desde la cuenta (plan Pro, `SaniGest-Seminario-2/docs/collection-reminder-email.md`).
- [x] Recordatorios de cobro automáticos: la empresa elige los días, antes y después del vencimiento.
- [ ] Recordatorios de cobro por WhatsApp, y poder excluir a un cliente de los automáticos.
- [x] Conciliación bancaria: importar el estado de cuenta desde Excel y cruzarlo con cobros y pagos (plan Pro, `SaniGest-Seminario-2/docs/bank-reconciliation.md`).
- [ ] Probar la conciliación con estados de cuenta reales (Popular, Banreservas, BHD…): confirmar que se reconocen sus columnas.

**4. Según el tipo de cliente**
- [x] Punto de venta rápido, con código de barras y recibo térmico (`sanigest-frontend-seminario/src/features/pos/README.md`). Queda probarlo con una impresora y un lector reales.
- [x] Ajustes de existencias y conteo físico (`SaniGest-Seminario-2/docs/product-api.md`). Queda regenerar el PDF del manual de usuario.
- [ ] Inventario avanzado: varios almacenes, lotes y vencimientos.
- [ ] Órdenes de compra y aviso de reposición.
- [ ] Varias sucursales, con resultados por cada una (propuesto para Pro).

**5. Más adelante**
- [ ] Contabilidad completa: asientos automáticos, balance general y depreciación de activos.
- [ ] Nómina: TSS, ISR, vacaciones y regalía. Esperar a que varios clientes la pidan.

## 6. Conectar lo real y preparar producción

Las tres integraciones se prueban primero en dev (etapa 2); hoy el e-CF solo tiene simulador.

- [ ] Crear el ambiente de producción y la rama `release-prod` (nombre propuesto). `release-uat`, después del primer cliente.
- [ ] Correos reales con Amazon SES: modo de envío real en notification-service y SMTP configurable en Keycloak.
- [ ] Integrar la pasarela de Azul, primero en su ambiente de pruebas.
- [ ] Integrar el proveedor real de e-CF, primero en el ambiente de pruebas de la DGII.
- [ ] Decidir qué pasa con las empresas con la prueba vencida al activar los pagos reales: quedarían en solo lectura.
- [ ] Poner en `SUPPORT_EMAIL` el correo real que recibirá los mensajes de "Contactar a SaniGest" (en local y dev llegan a Mailpit).
- [ ] Asistente con Claude de pago y tope de gasto.
- [ ] Copias de seguridad de las bases de datos: hoy no hay ninguna. Probar también a restaurarlas. Obligatorio antes del primer cliente. Recomendado: pasar PostgreSQL a Amazon RDS, que las hace solo; hoy los datos viven en el disco de la EC2.
- [ ] Una forma rápida y probada de volver a la versión anterior.
- [ ] Endurecer producción: perfil `prod` de Spring, TLS entre servicios y revisión de los avisos de CodeQL.
- [ ] Volver a exigir las aprobaciones en `main` cuando regrese el equipo (hoy se usa el bypass de administrador).

**Infraestructura, según crezca el uso**

Se mantienen los contenedores: pasar todo a Lambda obligaría a rediseñar Kafka, gRPC y las tareas programadas.

- [ ] Cuando haya carga o haga falta alta disponibilidad: pasar los contenedores de la única EC2 a ECS Fargate. Requiere tener antes PostgreSQL en RDS y decidir dónde van Kafka y Keycloak.
- [ ] Evaluar Lambda solo para tareas sueltas, si llegan a cargar los servicios: generar PDF, procesar archivos subidos y recibir avisos de pago (webhooks).

## 7. Otros países (a futuro)

La prioridad es República Dominicana. No construir soporte multipaís hasta elegir el segundo país.

- Desde ya: mantener las reglas fiscales dominicanas nuevas en un solo lugar y guardar las tasas como datos.
- [ ] Al elegir el segundo país: agregar el país a cada empresa y separar por país impuestos, numeración, factura electrónica, reportes, documento de identidad, moneda y zona horaria.
