# 1. Antes de empezar

## 1.1 Qué es SaniGest

SaniGest es un sistema para llevar un negocio en República Dominicana: facturar con comprobante fiscal, controlar la mercancía, saber quién te debe y a quién le debes, seguir el dinero y preparar lo que se declara a la DGII.

Todo está conectado. Al emitir una factura, SaniGest baja las existencias, anota la deuda del cliente o el dinero que entró, y la incluye en los reportes. No hay que escribirla otra vez en ningún sitio.

## 1.2 El orden correcto

Para emitir tu primera factura hacen falta datos que se cargan antes. Este es el orden, y es el mismo de este manual:

| Paso | Qué haces | Dónde | Capítulo | ¿Obligatorio para facturar? |
|---|---|---|---|---|
| 1 | Crear tu cuenta y registrar la empresa | Pantalla de inicio | 2 | **Sí** |
| 2 | Revisar la configuración | Empresa y equipo → Configuración | 3 | Recomendado |
| 3 | **Cargar los números de comprobante** (B01, B02…) | Empresa y equipo → Comprobantes | 4 | **Sí** |
| 4 | Decir cuánto dinero hay en caja y en el banco | Ingresos y egresos → Cuentas | 5 | Recomendado |
| 5 | Dar acceso a tus empleados | Empresa y equipo → Usuarios | 6 | No |
| 6 | Registrar proveedores | Proveedores | 7 | No |
| 7 | Registrar clientes | Clientes | 7 | **Sí**, al menos uno |
| 8 | Registrar productos y servicios | Productos y servicios | 7 | **Sí**, al menos uno |
| 9 | Cargar lo que ya te debían y lo que debías | Cuentas por cobrar y Cuentas por pagar | 7 | No |
| 10 | Emitir la primera factura | Facturación | 8 | — |

> **El error más común.** Si te saltas el paso 3, al emitir sale "Carga el rango B01 autorizado por la DGII en Empresa y equipo, Comprobantes, para emitir este comprobante". No es una falla: falta decirle a SaniGest qué números te autorizó la DGII. Se resuelve en el capítulo 4.

## 1.3 Cómo leer este manual

- **Empresa y equipo → Comprobantes** significa: pulsa **Empresa y equipo** en el menú de la izquierda y después la pestaña **Comprobantes**.
- **`*`** marca un campo obligatorio. En la pantalla lleva un asterisco rojo.
- La columna **Ejemplo** trae valores inventados para que veas el formato. Escribe los de tu empresa.
- Las imágenes son de una empresa de demostración, Suministros Faro Este.

## 1.4 La pantalla

![Así se ve SaniGest: el menú a la izquierda y el contenido a la derecha](img/pantalla.jpg)

Arriba a la derecha están el **Asistente**, el selector de **empresa** y **tu nombre**, donde se abre tu perfil y se cierra la sesión.

| Menú | Para qué sirve | Capítulo |
|---|---|---|
| Dashboard | Ver el resumen del negocio | 14 |
| **Vender:** Punto de venta | Vender en el mostrador, de contado o fiado | 8 |
| **Vender:** Facturación | Emitir facturas, cotizaciones y facturas recurrentes | 8 y 9 |
| **Cobrar:** Caja | Abrir tu turno, cobrar en el mostrador y cuadrar | 10 |
| **Cobrar:** Cuentas por cobrar | Lo que te deben | 10 |
| **Comprar y pagar:** Compras y gastos | Registrar lo que compras y gastas | 11 |
| **Comprar y pagar:** Cuentas por pagar | Lo que debes | 11 |
| **Catálogo:** Clientes | A quién le vendes | 7 |
| **Catálogo:** Proveedores | A quién le compras | 7 |
| **Catálogo:** Productos y servicios | Lo que vendes, su precio y sus existencias | 7 |
| **Dinero:** Ingresos y egresos | Todo el dinero que entra y sale, y tus cuentas | 5 y 12 |
| **Dinero:** Conciliación bancaria | Comparar tus registros con el banco | 12 |
| **Reportes:** Ventas | Consultar lo vendido y descargarlo | 8 |
| **Reportes:** Reportes financieros | Ganancia, efectivo, 606, 607, 608, IT-1 y cierre de mes | 13 |
| **Administración:** Empresa y equipo | Configurar la empresa, los comprobantes, el plan y los usuarios | 3, 4, 6 y 15 |

Si no ves alguno, es porque tu rol no lo incluye (capítulo 6).

## 1.5 Cosas que se repiten en todas las pantallas

- **Importes:** escribe solo números y punto, como `11800.00`. Sin comas y sin "RD$".
- **Fechas:** se muestran como día/mes/año. Si tu navegador está en inglés, el campo pide **primero el mes**: el 8 de noviembre se ve `11/08/2026`. Para no equivocarte, usa el icono del calendario y revisa también el **año**.
- **Contado y crédito:** *contado* es que se paga en el momento; *crédito*, que se paga después y queda una deuda.
- **Medio de pago y cuenta:** el medio es *cómo* se paga (efectivo, transferencia, tarjeta, cheque). La cuenta es *dónde* entra o de dónde sale el dinero (Caja general, Banco Popular…).
- **Referencia:** el número de la transferencia o del cheque. Con esos dos medios es obligatoria.
- **Borrador:** algo guardado a medias. No gasta comprobante, no mueve mercancía ni dinero y se puede cambiar.
- **Emitir o registrar:** es definitivo. Por eso SaniGest pide confirmar.

# 2. Crear la cuenta y la empresa

## 2.1 Crear tu cuenta

![Pantalla de inicio](img/inicio.jpg)

1. Abre la dirección de SaniGest en el navegador. En la instalación de prueba de tu computadora es `http://localhost:3000`.
2. Pulsa **Crear cuenta**.
3. Escribe tu correo, tu nombre, tu apellido y una contraseña de al menos 12 caracteres, dos veces.
4. Envía el formulario.
5. Abre tu correo y pulsa el enlace para verificar la cuenta. En la instalación de prueba, los correos llegan a `http://localhost:8025`.

**Resultado:** entras a SaniGest y ves "¡Bienvenido a SaniGest!".

Usa **tu** correo personal de trabajo: cada persona tiene su propia cuenta. Si olvidas la contraseña, pulsa **¿Has olvidado tu contraseña?**

## 2.2 Registrar la empresa

En la bienvenida, pulsa **Registrar mi empresa**.

![Formulario para registrar la empresa](img/empresa-nueva.jpg)

| Campo | Para qué sirve | Ejemplo |
|---|---|---|
| Nombre comercial\* | El nombre con que te conocen. Sale en el menú y en los documentos | `Ferretería La Esperanza` |
| Razón social | El nombre legal, como está en el RNC. Vacía, se usa el nombre comercial | `Ferretería La Esperanza SRL` |
| RNC o cédula\* | Identifica a la empresa ante la DGII. Sale en facturas y declaraciones | RNC de 9 dígitos o cédula de 11 |
| Tipo de empresa\* | **Persona jurídica** si es una compañía; **persona física** si trabajas a tu nombre | Persona jurídica |
| Actividad económica\* | A qué se dedica | Comercio |
| Correo de empresa\* | Recibe los avisos del plan y los pagos | `contacto@miempresa.com` |
| Provincia\* y Municipio\* | Salen en la factura. El municipio aparece al elegir la provincia | Santo Domingo, Santo Domingo Este |
| Dirección | Sale en la factura | `Av. Las Américas 200` |

Pulsa **Registrar empresa**.

> **Revisa el RNC antes de guardar.** Estos datos se consultan en **Empresa y equipo → Mi empresa**, pero hoy no se pueden editar desde ahí. Además, cada RNC tiene una sola prueba gratis.

## 2.3 Elegir cómo empezar

SaniGest pregunta si quieres la prueba gratis o pagar un plan. Pulsa **Empezar prueba gratis**: son 30 días del plan Pro, con todo incluido. Los planes se explican en el capítulo 15.

## 2.4 Tu perfil

Arriba a la derecha, pulsa tu nombre y luego **Mi perfil**. Ahí cambias tu nombre, tu teléfono y tu contraseña. El correo no se puede cambiar, porque es con el que entras.

# 3. Configuración de la empresa

**Dónde:** Empresa y equipo → **Configuración**. Tiene cinco secciones.

1. Pulsa **Editar**. Antes de eso los campos están bloqueados.
2. Recorre las secciones y cambia lo que necesites. No hace falta guardar entre una y otra.
3. Pulsa **Guardar configuración**.

Solo el propietario y los administradores pueden cambiarla. El contador puede verla.

## 3.1 General

![Configuración, sección General](img/cfg-general.jpg)

| Campo | Para qué sirve | Qué poner |
|---|---|---|
| Idioma\* | Idioma del sistema | Solo hay español |
| Zona horaria | Decide qué día es "hoy" en facturas y reportes | No se cambia: Santo Domingo |
| Inicio ejercicio fiscal\* | El mes en que empieza tu año fiscal. Si no es enero, los reportes ofrecen el rango **Ejercicio fiscal** | **Enero**, si tu empresa cierra en diciembre. Si no, pregúntale a tu contador |
| Decimales\* | Cuántos decimales aceptan las **cantidades**. No afecta los precios | **Sin decimales** si vendes unidades; **2** si vendes por libra o metro |

## 3.2 Fiscal

![Configuración, sección Fiscal](img/cfg-fiscal.jpg)

| Campo | Para qué sirve | Qué poner |
|---|---|---|
| Tasa general ITBIS\* | La tasa que se propone en compras y gastos. En las ventas manda la de cada producto | **18%** |
| Modalidad de facturación\* | Decide qué serie usan tus facturas. **Tradicional:** serie B. **Electrónica:** serie E, y cada factura se envía a la DGII | **Tradicional**, hasta que la DGII te autorice como emisor electrónico |
| Comprobantes que emites | Cuáles se ofrecen al facturar: B01, B02, B14 y B15. Sin marcar ninguno, se ofrecen todos | Marca **B01** y **B02**. Agrega B14 o B15 solo si les vendes a zonas francas o al gobierno |

En **Por configurar**, SaniGest factura con la serie B, igual que en Tradicional.

> **Marcar B01 aquí no basta.** Esta casilla solo hace que aparezca en la lista al facturar. Los **números** se cargan en la pestaña **Comprobantes** (capítulo 4). Hacen falta las dos cosas.

## 3.3 Finanzas

![Configuración, sección Finanzas](img/cfg-finanzas.jpg)

| Campo | Para qué sirve | Qué poner |
|---|---|---|
| Plazo habitual de crédito\* | Los días que se suman para proponer el vencimiento al vender o comprar a crédito. Se puede cambiar en cada factura | **30 días**, o lo que acostumbres |

## 3.4 Inventario

![Configuración, sección Inventario](img/cfg-inventario.jpg)

| Campo | Para qué sirve | Qué poner |
|---|---|---|
| Avisar en el inicio cuando un producto llegue a su mínimo | Muestra en el dashboard la tarjeta **Stock bajo**, con lo que hay que reponer | Marcado |

Dos reglas no se pueden cambiar: nunca se factura más de lo que hay, y el costo de lo vendido es el **promedio** de lo que pagaste.

## 3.5 Documentos

![Configuración, sección Documentos](img/cfg-documentos.jpg)

| Campo | Para qué sirve | Ejemplo |
|---|---|---|
| Nombre en facturas | El nombre grande en la factura impresa | `Ferretería La Esperanza` |
| Pie de factura | Un mensaje al final de la factura y del correo | `Gracias por su compra` |
| Prefijo cotizaciones\* | Las letras con que empieza el número de cada cotización. No renumera las anteriores | `COT-` |
| Prefijo recibos\* | Lo mismo para los recibos de cobro | `REC-` |
| Mostrar el correo de la empresa en los documentos | Imprime el correo de la empresa en facturas y notas de crédito | Marcado |
| Enviar factura por correo al emitir | Le manda la factura al cliente, si su ficha tiene correo. Necesita el plan **Pro** | Marcado |

# 4. Comprobantes fiscales (B01, B02 y los demás)

Este capítulo es obligatorio: **sin esto no se puede emitir ninguna factura**.

## 4.1 Qué es un comprobante

Cada factura lleva un número que autoriza la DGII, el **NCF**. Por ejemplo, `B0100000001`: **B01** es el tipo y lo demás, el número.

La DGII no entrega los números uno por uno, sino por **rangos**: por ejemplo, del 1 al 50. Los pides en su Oficina Virtual y luego le dices a SaniGest cuáles te dio. Desde ahí, SaniGest pone el siguiente número en cada factura.

## 4.2 Cuáles necesitas

| A quién le vendes | Comprobante | Tradicional | Electrónico |
|---|---|---|---|
| A una empresa o persona que usa la factura para sus impuestos. Necesita RNC o cédula | Crédito fiscal | **B01** | E31 |
| A cualquier otra persona | Consumidor final | **B02** | E32 |
| A una empresa con ley de incentivo, como una zona franca. Se factura sin ITBIS | Regímenes especiales | B14 | E44 |
| Al gobierno | Gubernamental | B15 | E45 |
| Para corregir o anular una factura ya emitida | Nota de crédito | **B04** | E34 |

**La mayoría de los negocios empieza con B01, B02 y B04.** Carga también B04 desde el principio: el día que tengas que corregir una factura, lo vas a necesitar.

Con facturación electrónica se cargan las series E en lugar de las B.

## 4.3 Cargar un rango, paso a paso

**Dónde:** Empresa y equipo → **Comprobantes**.

![Pestaña Comprobantes, con los rangos cargados](img/comprobantes.jpg)

1. Busca la fila **B01 · Crédito fiscal** y pulsa **Cargar rango**.

![Cuadro para cargar el rango B01](img/d-rango.jpg)

2. Copia los números de la autorización de la DGII:

| Campo | Para qué sirve | Ejemplo |
|---|---|---|
| Desde\* | El primer número autorizado, sin la letra ni el tipo. Si te dieron `B0100000001`, escribe 1 | `1` |
| Hasta\* | El último número autorizado | `50` |
| Vence | Hasta cuándo sirven. Vacío, si la autorización no tiene vencimiento | `31/12/2027` |

3. Pulsa **Guardar rango**. **Resultado:** la fila muestra Próximo 1, Hasta 50 y Disponibles 50.
4. Repite los pasos 1 a 3 en **B02 · Consumidor final** y en **B04 · Nota de crédito**, cada una con sus propios números.

> Usa solo los números que te autorizó la DGII. Los del ejemplo sirven únicamente para probar.

## 4.4 Qué significa cada columna

| Columna | Qué dice |
|---|---|
| Próximo | El número que llevará la siguiente factura de ese tipo |
| Hasta | El último número autorizado |
| Disponibles | Cuántos te quedan. "Sin rango cargado" es que no puedes emitir ese tipo |
| Vence | La fecha límite para usarlos |

Pide otro rango a la DGII **antes** de que se acaben o se venzan: sin números, no se emite.

## 4.5 Anular números sin usar

Sirve para los números que ya no vas a emitir, por ejemplo un talonario dañado o un rango viejo.

1. En la fila del comprobante, pulsa **Anular sin usar**.
2. Escribe **Desde** y **Hasta**. Solo se puede anular desde el próximo número o hasta el último del rango.
3. Elige el **Tipo de anulación** y escribe el **Motivo**. El tipo solo se pide en la serie B.
4. Pulsa **Anular números**.

> **No se puede deshacer.** Si vas a cargar un rango nuevo y te sobran números del anterior, anúlalos antes. Los de la serie B salen en el reporte 608.

Esto **no** anula una factura ya emitida. Para eso está la nota de crédito (8.7).

## 4.6 Facturación electrónica

Con la modalidad **Electrónica**, cada factura se envía a la DGII, que responde si la acepta. Para usarla:

1. La DGII debe autorizarte como emisor electrónico.
2. En Configuración → Fiscal, elige **Electrónica** y guarda.
3. En Comprobantes, carga los rangos E31, E32 y E34.

| Estado | Qué significa | Qué haces |
|---|---|---|
| Pendiente de envío | Todavía no se ha enviado | Nada: se reintenta sola |
| En proceso | La DGII la recibió y no ha contestado | Esperar |
| Aceptada | Es válida | Nada |
| Aceptada con observaciones | Es válida, con un aviso | Leer el aviso |
| Rechazada | **No tiene validez** | Corregir lo que indica y pulsar **Reenviar a la DGII** |

> **Hoy es una simulación.** SaniGest todavía no está conectado con la DGII. Las facturas electrónicas dicen "sin validez fiscal". Al final de la pestaña Comprobantes está el **Ambiente de pruebas**, donde eliges qué respuesta quieres simular.

# 5. Cuentas de dinero y saldos de partida

Aquí le dices a SaniGest **dónde guarda su dinero la empresa y cuánto había al empezar**. Sin eso, no puede decirte cuánto tienes.

**Dónde:** Ingresos y egresos → botón **Cuentas**.

![Cuentas de dinero](img/d-cuentas.jpg)

| Cuenta | Qué es | ¿Ya existe? |
|---|---|---|
| Caja general | El efectivo de las ventas | Sí |
| Caja chica | Efectivo para gastos pequeños | Sí |
| Tarjetas por liquidar | Lo cobrado con tarjeta que el banco todavía no te deposita | Sí |
| Tu banco | Cada cuenta de banco de la empresa | **No: créala tú** |

**Crear la cuenta del banco:**

1. Pulsa **+ Nueva cuenta**.
2. En **Nombre**, escribe el del banco: `Banco Popular`. En **Tipo**, elige **Banco**.
3. Pulsa **Guardar cuenta**.

**Decir cuánto había en cada una:**

1. En la fila de la cuenta, pulsa **Saldo de partida**.

![Saldo de partida de una cuenta](img/d-saldo.jpg)

2. En **Saldo**, escribe lo que había al empezar ese día: `300000.00`.
3. En **Fecha**, pon el día en que empiezas a usar SaniGest. **El campo trae la fecha de hoy.**
4. Pulsa **Guardar saldo**.
5. Repite con las demás cuentas. Si una empieza vacía, guarda `0.00`.

SaniGest suma y resta solo lo que tenga fecha igual o posterior a la del saldo de partida. Si escribes una fecha tardía, lo anterior no se contará.

Una cuenta no se borra. Con **Editar** puedes desactivarla para que deje de ofrecerse.

# 6. Usuarios y roles

## 6.1 Invitar a alguien

**Dónde:** Empresa y equipo → **Usuarios**.

![Usuarios de la empresa](img/usuarios.jpg)

1. Pulsa **+ Invitar usuario**.
2. Escribe su correo y elige su **rol**.
3. Pulsa **Enviar invitación**.

La persona recibe un correo, pulsa el enlace, crea su cuenta **con ese mismo correo** y acepta. En la pestaña **Invitaciones** ves cuáles siguen pendientes y puedes reenviarlas o revocarlas con **Ver detalle**.

> No compartas tu usuario. Con una cuenta por persona queda registrado quién hizo cada cosa.

## 6.2 Qué puede hacer cada rol

| Módulo | Propietario y administrador | Facturador | Cajero | Vendedor de mostrador | Compras | Contador | Consulta |
|---|---|---|---|---|---|---|---|
| Dashboard | Sí | — | — | — | — | Sí | Sí |
| Punto de venta | Vende | Vende | — | Vende | — | — | — |
| Facturación | Emite | Emite | Mira | Emite | — | Mira | Mira |
| Caja | Sí | — | Cobra | Cobra | — | Mira turnos | — |
| Clientes | Edita | Edita | Mira | Registra | — | Mira | Mira |
| Proveedores | Edita | — | — | — | Edita | Mira | Mira |
| Productos | Edita | Mira, sin costos | Mira, sin costos | Mira, sin costos | Edita | Mira | Mira |
| Ventas | Sí | Sí | — | — | — | Sí | Sí |
| Compras y gastos | Registra | — | — | — | Compras | Gastos | Mira |
| Cuentas por cobrar | Cobra | Mira | Cobra | Cobra | — | Mira y recuerda | Mira |
| Cuentas por pagar | Paga | — | — | — | Mira | Paga | Mira |
| Ingresos y egresos | Registra | — | — | — | — | Registra | Mira |
| Reportes | Sí | — | — | — | — | Sí | Sí |

**—** significa que ese módulo no aparece en su menú.

- Solo el **propietario** paga el plan y transfiere la empresa. Hay uno solo.
- Solo el propietario y los administradores emiten **notas de crédito**, cambian la configuración, manejan usuarios y reabren un mes cerrado.
- El facturador vende pero no cobra a crédito, y el cajero cobra pero no factura. Está separado a propósito, para proteger el dinero.
- El **vendedor de mostrador** vende, fía y cobra, con su propio turno de caja. No ve costos ni las ventas de la empresa, y no hace notas de crédito. Úsalo cuando la misma persona atiende y recibe el dinero.

## 6.3 Cambiar, suspender o retirar

En **Usuarios**, pulsa **Ver detalle** en la fila de la persona:

| Botón | Qué hace |
|---|---|
| Cambiar rol | Le da otros permisos |
| Suspender | Le quita el acceso por un tiempo. Se deshace con **Reactivar** |
| Retirar acceso | La saca de la empresa. Lo que registró se conserva |

## 6.4 El contador

Invítalo con el rol **Contador**. El primero no cuenta en el límite de usuarios de tu plan. Si lleva dos o más empresas en SaniGest, al entrar ve **Mis clientes**: una lista con lo que falta por declarar en cada una.

## 6.5 Entregar la empresa a otra persona

En **Empresa y equipo → Mi empresa → Transferir propiedad**, elige al nuevo propietario, que ya debe ser usuario activo. Tú quedas como administrador y **solo esa persona puede devolvértela**.

# 7. Clientes, proveedores y productos

Puedes registrarlos uno a uno o subirlos juntos desde Excel (7.4).

## 7.1 Clientes

**Dónde:** Clientes → **+ Nuevo cliente**.

![Formulario de un cliente nuevo](img/cliente-nuevo.jpg)

| Campo | Para qué sirve | Ejemplo |
|---|---|---|
| Tipo de cliente\* | **Persona física** o **persona jurídica** (una empresa) | Persona jurídica |
| Nombre completo o razón social\* | Sale en la factura | `Constructora del Norte SRL` |
| Cédula o RNC | Obligatorio con crédito fiscal, regímenes especiales y gubernamental. Vacío, solo se le emite consumidor final | RNC de 9 dígitos o cédula de 11 |
| Teléfono y correo | Para contactarlo. Al correo van las facturas y los recordatorios. Si compra a crédito, es obligatorio uno de los dos | `809-555-0401` |
| Dirección, provincia, municipio, país | Datos de facturación | Santo Domingo |
| Comprobante habitual\* | El que se elige solo al facturarle | **Crédito fiscal** si es empresa |
| Condición de pago\* | Si compra de contado, a crédito o de las dos formas | Ambas |
| Categoría\* | Para clasificarlo: regular, frecuente, mayorista o corporativo. No cambia precios | Mayorista |
| Estado\* | Inactivo deja de salir al facturar, pero conserva su historial | Activo |
| Observaciones | Notas internas | `Recibe de 8 a 12` |

Pulsa **Guardar cliente**.

> **Crea un "Cliente de contado"** para las ventas de mostrador a personas que no piden comprobante con su RNC: persona física, sin cédula, **Consumidor final** y **Contado**.

En la lista, **Ver ficha** muestra sus facturas, sus pagos y su estado de cuenta.

## 7.2 Proveedores

**Dónde:** Proveedores → **+ Nuevo proveedor**.

![Formulario de un proveedor nuevo](img/proveedor-nuevo.jpg)

| Campo | Para qué sirve | Ejemplo |
|---|---|---|
| Nombre comercial o razón social\* | Quién te vende | `Distribuidora Central SRL` |
| RNC o cédula\* | Va en el 606 | RNC de 9 dígitos o cédula de 11 |
| Persona de contacto, teléfono, correo, dirección | Para contactarlo. Con crédito, es obligatorio teléfono o correo | `Laura Méndez` |
| Tipo de suministro\* | Si te vende productos, servicios o ambos | Productos |
| Categoría principal\* | Para clasificarlo | Mercancías |
| Condición de pago\* | Cómo le pagas | Ambas |
| Plazo de crédito | Cuántos días te da. Obligatorio con **Crédito** o **Ambas** | 30 días |
| Estado del proveedor\* | Inactivo deja de ofrecerse | Activo |

Registra también a quien le pagas el alquiler, la luz, el teléfono o una reparación.

## 7.3 Productos y servicios

**Dónde:** Productos y servicios → **+ Nuevo artículo**.

![Formulario de un artículo nuevo](img/producto-nuevo.jpg)

| Campo | Para qué sirve | Ejemplo |
|---|---|---|
| Tipo de artículo\* | **Producto** se guarda y se cuenta. **Servicio** es trabajo y no lleva existencias | Producto |
| Nombre\* | Sale en la factura | `Martillo de uña 16 oz` |
| SKU | Tu código interno. Vacío, SaniGest crea uno | `MAR-016` |
| Categoría\* | Para clasificarlo | Mercancías |
| Código de barras | El de la etiqueta. Es el que lee el lector del punto de venta | `7460000001016` |
| Unidad de medida\* | Cómo se vende | Unidad |
| Descripción | Detalle interno | `Mango de fibra` |
| Costo de adquisición (RD$)\* | Lo que te cuesta, **sin ITBIS**. Sirve para calcular la ganancia. En un servicio puede ser 0 | `350` |
| Precio de venta sin ITBIS (RD$)\* | El precio **antes** del impuesto | `600` |
| ITBIS\* | **18%** casi todo; **16%** algunos alimentos; **0%** solo exportaciones; **Exento** lo que la ley libera, como los libros | Gravado — 18% |
| Controlar existencias | Lleva la cuenta de cuántos quedan y no deja vender de más | Marcado |
| Existencia inicial | Cuántos tienes hoy. Solo se escribe al crear el producto | `20` |
| Stock mínimo\* | Con cuántos quieres que te avise | `5` |
| Stock máximo y ubicación | Referencias para reponer y encontrarlo | `60`, `Pasillo 1` |
| Proveedor principal | A quién se lo compras normalmente | Distribuidora Central |
| Disponible para ventas / compras | Si se ofrece al facturar y al comprar | Marcados |

SaniGest muestra el precio final con ITBIS y tu margen antes de guardar. Pulsa **Guardar artículo**.

> **Si tu precio ya incluye el ITBIS del 18%,** divídelo entre 1.18. Ejemplo: 708.00 ÷ 1.18 = 600.00.

**Las existencias cambian solas.** Suben con las compras recibidas y las devoluciones, y bajan con las ventas. En la ficha, la pestaña **Historial** muestra cada movimiento.

**Si lo que hay no coincide con SaniGest,** corrígelo. Pueden hacerlo el propietario, el administrador y quien tenga el rol Compras.

Un solo producto:

1. Abre la ficha del producto y pulsa **Inventario**.
2. Pulsa **Ajustar existencias**.
3. Elige el **Motivo**: conteo físico, daño o vencimiento, pérdida o robo, o corrección de un error.
4. En **Existencias reales** escribe cuánto hay. Ejemplo: 10.
5. En **Explicación** escribe qué pasó. Es obligatoria, salvo en un conteo físico.
6. Pulsa **Guardar ajuste**.

Varios productos a la vez:

1. En **Productos y servicios** pulsa **Conteo físico**.
2. Escribe en **Contado** cuánto hay de cada producto. Los que dejes vacíos no cambian.
3. Revisa las diferencias en **Resumen del conteo**.
4. Pulsa **Registrar conteo**.

> **Si alguien vende o compra un producto mientras cuentas,** SaniGest no registra el conteo y marca ese producto. Cuéntalo de nuevo y vuelve a pulsar **Registrar conteo**.

## 7.4 Subir datos desde Excel

Sirve para clientes, proveedores, productos y saldos pendientes.

![Importar desde Excel](img/clientes-importar.jpg)

1. En el módulo, pulsa **Importar desde Excel**.
2. Pulsa **Descargar plantilla** y ábrela. La segunda hoja explica cada columna.
3. Llena la primera hoja desde la fila 2. No cambies los nombres de la fila 1. Admite hasta 2,000 filas.
4. Pulsa **Elegir archivo** y selecciónalo.
5. Revisa la lista: cada fila dice "Por registrar", "Ya existe" o su error. Todavía no se ha guardado nada.
6. Pulsa **Importar**.

## 7.5 Lo que ya te debían y lo que ya debías

Son las facturas pendientes de **antes** de usar SaniGest. Registra primero los clientes y proveedores.

- **Lo que te deben:** Cuentas por cobrar → **Importar saldos desde Excel**.
- **Lo que debes:** Cuentas por pagar → **Importar saldos desde Excel**.

Se pueden cobrar y pagar, pero no cuentan como ventas ni compras nuevas ni van en el 606 o el 607, porque ya las declaraste.

# 8. Facturar

## 8.1 ¿Se factura a mano o automáticamente?

Hay tres formas de crear una factura. Las tres terminan igual: **una persona la revisa y pulsa Emitir factura**.

| Forma | Cuándo usarla | Qué hace SaniGest | Dónde |
|---|---|---|---|
| Factura nueva | Una venta normal | Pone precio, ITBIS, comprobante, vencimiento y número | 8.3 |
| Desde una cotización | El cliente aceptó un precio que le ofreciste | Copia la cotización a un borrador | 9.1 |
| Recurrente | Le cobras lo mismo cada mes: alquiler, iguala, mantenimiento | Crea el borrador solo en cada fecha | 9.2 |

SaniGest no emite por su cuenta porque un comprobante emitido no se borra. Si el cliente canceló o cambió el precio, tendrías que hacer una nota de crédito.

## 8.2 Antes de la primera factura

Comprueba estas cuatro cosas:

1. En Empresa y equipo → **Comprobantes**, el tipo que vas a emitir tiene números **disponibles**.
2. El **cliente** está registrado y activo. Para crédito fiscal, tiene RNC o cédula.
3. El **producto** está registrado, activo y con existencias.
4. Si es de contado, existe la **cuenta** donde entrará el dinero.

## 8.3 Emitir una factura

**Dónde:** Facturación → **+ Nueva factura**.

![Formulario de una factura nueva](img/factura-nueva.jpg)

| Campo | Para qué sirve | Qué poner |
|---|---|---|
| Cliente\* | A quién le vendes | Escribe parte del nombre y elígelo |
| Tipo de comprobante\* | Decide si es B01, B02, etc. Sale solo según la ficha del cliente | Cámbialo solo si este caso es distinto |
| Condición de pago\* | **Contado:** ya pagó. **Crédito:** queda debiendo | Según la venta |
| Fecha de emisión\* | La fecha de la factura. No puede ser futura ni de un mes cerrado | Hoy |
| Fecha de vencimiento | Hasta cuándo puede pagar. Solo con crédito; sale sola con tu plazo habitual | Revisa el **año** |
| Medio de pago\* y Cuenta\* | Cómo pagó y dónde entró el dinero. Solo con contado | Efectivo, Caja general |
| Referencia del pago | Obligatoria con transferencia o cheque | `000515` |
| Producto o servicio\* | Qué vendes | Elígelo de la lista |
| Cantidad\* | Cuánto | `2` |
| Precio unitario | Sale del catálogo y no se cambia aquí. Para rebajarlo, usa el descuento | — |
| Descuento (%) | La rebaja de esa línea | `5` |
| ITBIS\* | Sale del producto | No lo cambies |
| Tipo de ingreso\* | Qué clase de venta es, para el 607 | **Por operaciones**, salvo un alquiler o la venta de un activo |
| Propina, selectivo u otros impuestos | Márcala solo si tu negocio los cobra, por ejemplo un restaurante. SaniGest no los calcula | Sin marcar |
| Observaciones | Un mensaje para el cliente; sale en la factura | `Garantía de un año` |

1. Llena los datos. Para otro producto, pulsa **+ Agregar artículo**.
2. Revisa el total, abajo.
3. Pulsa **Emitir factura** y confirma. Si todavía no estás seguro, pulsa **Guardar borrador**.

**Resultado:** la factura recibe su número y su comprobante. Con **Imprimir** la sacas en papel o, eligiendo **Guardar como PDF**, en un archivo.

> Si la factura es de **RD$250,000 o más**, el cliente debe tener RNC o cédula, aunque sea consumidor final.

## 8.4 Vender rápido: punto de venta

**Dónde:** Punto de venta. Lo ven el propietario, los administradores, los facturadores y los vendedores de mostrador.

Sirve para ventas de mostrador, de contado o **fiadas**. Cada venta es una factura emitida, igual que las de 8.3. Las ventas con descuento, de regímenes especiales o gubernamentales se hacen en **Facturación**.

Antes de empezar:

1. Cada producto necesita su **Código de barras** en la ficha (7.3). Sin él, se busca por SKU o por nombre.
2. Conecta el lector por USB. Tiene que enviar **Enter** después del código; casi todos lo hacen de fábrica.
3. Si vas a recibir efectivo, abre tu turno en **Caja** (10.2). El facturador no maneja turno: si quien vende también cobra, dale el rol **Vendedor de mostrador** (6.2).

Para vender:

1. Pulsa **Punto de venta** en el menú. El cursor ya está en **Código de barras, SKU o nombre**.
2. Pasa el artículo por el lector. Si pasas el mismo artículo otra vez, la cantidad sube en uno.
3. Si un artículo no tiene código, escribe parte de su nombre, pulsa **Enter** y elígelo de la lista.
4. Para cambiar cuántos son, escribe el número en **Cantidad** y pulsa **Enter**.
5. Deja **Cliente** en **Consumidor final**. Si el cliente pide crédito fiscal, búscalo por su nombre y revisa **Tipo de comprobante**.
6. Elige el **Medio de pago** y la **Cuenta**. SaniGest recuerda en ese navegador la última cuenta que usaste con cada medio. Con transferencia o cheque, escribe también la **Referencia del pago**.
7. Si paga en efectivo, escribe en **Recibido** cuánto te entregó. SaniGest muestra el **Cambio**. Si lo dejas vacío, se toma el importe exacto.
8. Pulsa **Cobrar**.
9. Entrega el cambio y pulsa **Imprimir recibo**.
10. Pulsa **Nueva venta** para atender al siguiente.

**Resultado:** la factura recibe su comprobante, bajan las existencias y el dinero entra en la cuenta que elegiste.

**Para fiar** (el cliente se lleva la mercancía y paga después):

1. Agrega los artículos, como en cualquier venta.
2. Pulsa **Fiar** en vez de **Cobrar**.
3. En **Cliente**, elige a la persona. Si es la primera vez, pulsa **Cliente nuevo** y escribe su **Nombre**. El **Teléfono** es opcional.
4. Revisa cuánto debe ya y cuánto quedará debiendo.
5. En **Pagará a más tardar el**, revisa la fecha. SaniGest propone 30 días.
6. Pulsa **Confirmar fiado**.

A **Consumidor final** no se le puede fiar, porque no se sabría a quién cobrarle.

**Cuando venga a pagar,** completo o una parte:

1. Abre **Caja** y, si no tienes un turno, ábrelo (10.2).
2. En **Buscar factura**, escribe su nombre.
3. Pulsa **Cobrar** en la factura más antigua, escribe lo que te entregó y pulsa **Confirmar cobro**.
4. Si alcanza para otra factura, repite el paso 3 con el resto.

**La impresora térmica:** instálala en Windows con el programa del fabricante. La primera vez, elige en **Ancho del papel** 80 mm o 58 mm, según tu rollo. Al imprimir, elige esa impresora en la ventana del navegador, con márgenes **Ninguno** y sin encabezados ni pies de página.

Para sacar el recibo de una venta anterior, abre la factura y pulsa **Imprimir recibo**. Ese recibo no dice cuánto se recibió ni el cambio, porque SaniGest no los guarda.

## 8.5 Qué cambia al emitir

| Si es de contado | Si es a crédito |
|---|---|
| Queda **Pagada** | Queda **Pendiente** |
| El dinero entra en la cuenta que elegiste | Aparece en **Cuentas por cobrar** |

En los dos casos bajan las existencias y la venta entra en los reportes.

## 8.6 Consultar

- **Facturación** lista todas, también los borradores. **Ver detalle** abre una.
- Un borrador se continúa con **Ver detalle → Editar**.
- **Ventas** muestra solo lo emitido, con totales por período, y se descarga con **Exportar CSV**, que se abre en Excel.

![Una factura emitida](img/factura-ficha.jpg)

## 8.7 Corregir o anular una factura: nota de crédito

Una factura emitida **no se edita ni se borra**. Se corrige con una nota de crédito, que le resta una parte o todo.

1. En Facturación, abre la factura con **Ver detalle** y pulsa **Nota de crédito**.

![Nota de crédito](img/d-nota.jpg)

2. Escribe cuánto se devuelve de cada producto. Para anularla completa, pulsa **Acreditar todo**.
3. Escribe el **Motivo**.
4. Deja marcado **La mercancía vuelve al inventario** si el producto regresó en buen estado. Quítalo si se dañó.
5. Si el cliente ya había pagado, elige el **Método** y la **Cuenta** con que le devuelves el dinero.
6. Pulsa **Emitir nota de crédito**.

> **Tienes 30 días para devolver el ITBIS.** Pasados 30 días desde la factura, la nota devuelve solo el precio, sin el impuesto. Es una regla de la DGII. También necesitas el rango **B04** cargado (o E34, si es electrónica).

# 9. Cotizaciones y facturas recurrentes

## 9.1 Cotizaciones

Una cotización es un precio que le ofreces al cliente antes de vender. No es una factura: no lleva comprobante ni mueve mercancía.

**Dónde:** Facturación → **Cotizaciones** → **+ Nueva cotización**.

![Formulario de una cotización](img/cotizacion-nueva.jpg)

1. Elige el cliente y la fecha **Válida hasta**: el último día en que respetas el precio.
2. Agrega los productos y pulsa **Guardar cotización**.
3. Ábrela y pulsa **Imprimir** para dársela al cliente.
4. Cuando acepte, ábrela y pulsa **Convertir en factura** y luego **Crear borrador**.
5. Revisa el borrador y pulsa **Emitir factura**.

| Estado | Qué significa |
|---|---|
| Vigente | Se puede convertir en factura |
| Vencida | Pasó la fecha. Edítala con otra para usarla |
| Rechazada | El cliente no aceptó. Se puede **Reabrir** |
| Facturada | Ya se convirtió. No se cambia |

El precio cotizado se respeta aunque después suba en el catálogo.

## 9.2 Facturas recurrentes

Son para lo que cobras igual cada cierto tiempo. SaniGest **crea el borrador solo** en cada fecha; tú lo revisas y lo emites.

**Dónde:** Facturación → **Recurrentes** → **+ Nueva recurrente**.

![Formulario de una factura recurrente](img/recurrente-nueva.jpg)

| Campo | Para qué sirve | Ejemplo |
|---|---|---|
| Cliente\* | A quién se le factura | Hotel Costa Azul |
| Frecuencia\* | Mensual, cada 2 meses, trimestral, semestral o anual | Mensual |
| Próxima factura\* | Cuándo se crea el primer borrador. Los siguientes salen ese mismo día | El día 1 del próximo mes |
| Fecha de fin | La última fecha posible. Vacía, no termina | — |
| Condición de pago\* y Días para pagar\* | Cómo se cobra cada factura | Crédito, 30 días |
| Tipo de ingreso\* | Para el 607. En un alquiler: **Ingresos por arrendamientos** | Por operaciones |
| Productos y observaciones | Lo que lleva cada factura | Mantenimiento mensual |

Pulsa **Guardar**. Con **Pausar** deja de crear borradores y con **Reanudar** continúa, sin recuperar las fechas que pasaron.

> **Revisa los borradores.** SaniGest no avisa cuando crea uno. El día que toque, entra en Facturación, filtra por **Borrador** y emítelos.
>
> El precio queda fijo desde que guardas. Si lo subes en el catálogo, edita también la recurrente.

# 10. Cobrar

## 10.1 Dos formas de cobrar

| Forma | Cuándo |
|---|---|
| **Caja** | El cliente paga en el mostrador. Lleva turno, cambio y cuadre del efectivo |
| **Cuentas por cobrar** | Paga por transferencia o cheque, o te retuvo impuestos |

El efectivo cuenta en tu turno aunque lo registres desde Cuentas por cobrar, siempre que tengas el turno abierto. Si no lo tienes, el cobro se registra igual, pero no entra en ningún cuadre.

Las facturas de contado no se cobran aquí: ya quedaron pagadas al emitirlas.

## 10.2 Caja

**Dónde:** Caja.

![Caja](img/caja.jpg)

**Abrir el turno**

1. Pulsa **Abrir caja**.
2. En **Efectivo**, escribe lo que hay en la gaveta para dar cambio: `2000`.
3. En **Duración**, elige las horas del turno: `8`. Pulsa **Confirmar**.

**Cobrar una factura pendiente**

1. En la fila de la factura, pulsa **Cobrar**.
2. Elige el **Método**, la **Cuenta** y el **Monto recibido**. Si en efectivo te dan de más, SaniGest calcula el cambio.
3. Si paga con dos medios, pulsa **+ Agregar medio**.
4. Pulsa **Confirmar cobro** y, si hace falta, **Imprimir recibo**.

**Cerrar el turno**

1. Cuenta el efectivo de la gaveta.
2. Pulsa **Arqueo y cierre** y escribe lo que contaste.
3. Si hay diferencia, explica por qué en **Notas del arqueo**. Es obligatorio.
4. Pulsa **Confirmar** y luego **Confirmar cierre**.

SaniGest espera: lo que había al abrir + las ventas en efectivo de quien abrió el turno + los cobros en efectivo − el cambio. En **Ver turnos** queda el historial, con las diferencias.

## 10.3 Cuentas por cobrar

**Dónde:** Cuentas por cobrar. Arriba está lo pendiente y cuánto está vencido.

![Cuentas por cobrar](img/cobrar.jpg)

1. En la fila de la factura, pulsa **Registrar cobro**.

![Registrar un cobro](img/d-cobro.jpg)

| Campo | Para qué sirve | Ejemplo |
|---|---|---|
| Monto\* | Cuánto se abona. **Saldo completo** lo llena solo. Se aceptan pagos parciales | `11800.00` |
| Fecha\* | El día en que pagó | `15/11/2026` |
| El cliente retuvo impuestos | Márcalo si te descontó ISR o ITBIS y te dio la constancia | Sin marcar |
| Método\*, Cuenta\* y Referencia | Cómo pagó y dónde entró. En efectivo no se pide referencia | Transferencia, Banco Popular, `000515` |
| Notas | Un comentario | — |

2. Pulsa **Registrar cobro**.

> **Si te retuvieron,** escribe en Monto el **total** que se salda, no lo que llegó al banco. Ejemplo: debía 26,314.00 y te retuvo 1,204.20 de ITBIS. Monto `26314.00`, ITBIS retenido `1204.20`; al banco entran 25,109.80.

## 10.4 Recordatorios (plan Pro)

- **A mano:** abre la cuenta con **Ver detalle** y pulsa **Enviar recordatorio**. Uno por día.
- **Automáticos:** en la lista, pulsa **Recordatorios automáticos**, marca los días y pulsa **Guardar**. Empiezan al día siguiente.

![Recordatorios automáticos](img/d-recordatorios.jpg)

El cliente necesita tener correo en su ficha.

## 10.5 Antigüedad

**Antigüedad por cliente** muestra cuánto te debe cada uno y desde hace cuánto: por vencer, 1–30, 31–60, 61–90 y más de 90 días. Empieza a cobrar por la derecha: mientras más vieja, más difícil de recuperar.

# 11. Compras, gastos y pagos

## 11.1 Qué tipo de operación es

| Tipo | Qué es | Ejemplo | ¿Mueve existencias? |
|---|---|---|---|
| Compra de mercancía o suministros | Lo que compras para vender | 50 martillos | Sí, al recibirlos |
| Gasto operativo | Lo que gastas para funcionar | Luz, alquiler, internet | No |
| Adquisición de activos | Lo que compras para usarlo por años | Una computadora, un vehículo | No |

## 11.2 Registrar

**Dónde:** Compras y gastos → **+ Registrar compra o gasto**. Ten a mano la factura del proveedor.

![Formulario de una compra o gasto: los datos generales y los productos](img/compra-nueva-1.jpg)

| Campo | Para qué sirve | Ejemplo |
|---|---|---|
| Tipo de operación\* | El de la tabla anterior. **Elígelo primero**, porque cambia los demás campos | Compra de mercancía |
| Proveedor\* | Quién te vendió | Distribuidora Central |
| Fecha del documento\* | La que dice la factura, no la de hoy | `03/11/2026` |
| Factura del proveedor | Su número interno | `DF-0931` |
| Tipo de comprobante\* | Qué comprobante te dieron. **Crédito fiscal** es el que permite descontar el ITBIS | Crédito fiscal |
| NCF o e-NCF\* | El número fiscal de esa factura | `B0100000501` |
| Tipo de gasto (DGII)\* | La clasificación del 606. SaniGest propone la habitual | 09 |
| Condición de pago\* | Contado o crédito. Con crédito pide el vencimiento | Crédito |
| Medio de pago\*, Cuenta\* y Referencia | De dónde salió el dinero. Solo con contado | Transferencia, Banco Popular |

**Según el tipo de operación:**

| Campo | Aparece en | Para qué sirve |
|---|---|---|
| Producto, Cantidad, Costo unitario, Descuento, ITBIS | Compra | Qué llegó y a cuánto, **sin ITBIS** |
| Recepción\* | Compra | **Recibida completamente** sube las existencias. **Pendiente** no las sube todavía |
| Almacén | Compra | Nota de dónde se guardó |
| Categoría\*, Concepto\* e Importe sin ITBIS\* | Gasto | Qué gasto es y de cuánto |
| Descripción y Categoría del activo\* | Activo | Qué compraste |
| Qué se compró\* | Gasto y activo | Bienes, servicios o ambos. Va en el 606 |

![El mismo formulario, más abajo: recepción, impuestos, retenciones y total](img/compra-nueva-2.jpg)

**Campos fiscales.** Casi siempre se dejan como vienen:

| Campo | Para qué sirve |
|---|---|
| Propina legal, selectivo u otros impuestos | Márcalo si la factura los trae, como la de un restaurante o la del teléfono |
| Uso del ITBIS\* | **Se adelanta completo:** lo descuentas del que cobras. **Va completo al costo:** no lo puedes descontar. **Sujeto a proporcionalidad:** vendes con y sin ITBIS. **Se reparte:** una parte de cada uno. Ante la duda, pregúntale a tu contador |
| Retener impuestos al proveedor | Ver 11.4 |

Pulsa **Registrar operación** y confirma.

> **Si las existencias no subieron,** la compra quedó en "Pendiente de recepción", que es como viene el campo. Ábrela, entra en **Recepciones** y pulsa **Registrar recepción**. También sirve cuando el pedido llega por partes.

## 11.3 Pagar

**Dónde:** Cuentas por pagar → en la fila, **Registrar pago**.

![Registrar un pago a un proveedor](img/d-pago.jpg)

Escribe el **Monto**, la **Fecha**, el **Método**, la **Cuenta** de donde sale el dinero y la **Referencia**. Pulsa **Registrar pago**. **Antigüedad por proveedor** te dice a quién pagarle primero.

## 11.4 Retener impuestos

En algunos pagos la ley manda descontar una parte y entregarla a la DGII. Es común al pagar alquileres y servicios a **personas físicas**.

1. Al registrar el pago, marca **Retener impuestos al proveedor**.
2. Elige al menos una:

| Retención | Opción | Tasa vigente en SaniGest |
|---|---|---|
| ISR, sobre el servicio sin ITBIS | Alquileres, Honorarios u Otras rentas | 15% |
| | Servicios técnicos | 3% |
| ITBIS, sobre el ITBIS facturado | Persona física o informal | 100% |
| | Servicios profesionales o alquiler de equipos | 30% |
| | Seguridad y vigilancia | 100% |

3. Revisa el resumen, que dice cuánto recibe el proveedor, y pulsa **Registrar pago**.

**Ejemplo:** alquiler de 20,000.00 + 3,600.00 de ITBIS a una persona física. Retienes 3,000.00 de ISR y 3,600.00 de ITBIS; al dueño le pagas 17,000.00. Los otros 6,600.00 se los debes a la DGII. Cuando los pagues, regístralo como egreso con la categoría **Pago de impuestos** (12.2).

> SaniGest calcula, pero no decide si toca retener. Confírmalo con tu contador.

## 11.5 Notas del proveedor

Si devuelves mercancía o te corrigen un precio, el proveedor te da una nota:

1. Abre la compra con **Ver detalle**, pestaña **Notas del proveedor**, y pulsa **Registrar nota del proveedor**.
2. Elige **Nota de crédito** (baja lo que debes) o **Nota de débito** (lo sube).
3. Escribe su NCF, la fecha, los importes sin ITBIS, el motivo y, si devolviste productos, la cantidad. El ITBIS se calcula con la **Tasa de ITBIS**; si la nota trae otro, elige **Otro monto** y escríbelo.
4. Pulsa **Registrar nota**.

## 11.6 Facturas electrónicas que recibes

En Compras y gastos → **Facturas recibidas** aparecen las que te envían los proveedores. Ábrela con **Ver detalle**:

| Botón | Qué hace |
|---|---|
| Aprobar / Rechazar | Le responde al proveedor. Es opcional |
| Registrar compra | Abre el formulario de compra ya lleno |

Hoy también es una simulación: **Recibir factura de prueba** crea una de ejemplo.

# 12. Ingresos y egresos, y banco

## 12.1 Qué se ve

**Ingresos y egresos** muestra todo el dinero que entró y salió de verdad. Los cobros, pagos, ventas y compras de contado **llegan solos**: no los registres otra vez.

![Ingresos y egresos](img/movimientos.jpg)

## 12.2 Registrar un movimiento a mano

Es solo para el dinero que no viene de una factura, una compra, un cobro ni un pago. Pulsa **+ Nuevo movimiento**.

![Nuevo movimiento](img/d-movimiento.jpg)

| Tipo | Para qué | Ejemplos |
|---|---|---|
| Ingreso | Entra dinero | Aporte de un socio, préstamo, intereses |
| Egreso | Sale dinero | Comisión bancaria, pago de impuestos, retiro de un socio |
| Transferencia interna | Pasa de una cuenta tuya a otra. No es ganancia ni gasto | Llevar efectivo de la caja al banco |

Llena la fecha, la categoría, el concepto, el medio, la cuenta y el importe. Pulsa **Registrar movimiento**. Con **Ver detalle** puedes adjuntar el recibo (**Adjuntar soporte**) o **Anular** uno que registraste mal.

**Ventas con tarjeta.** El banco deposita días después y cobra una comisión. Si vendiste 9,912.00 y depositó 9,664.20, registra dos movimientos desde **Tarjetas por liquidar**: un egreso de 247.80 (**Comisiones bancarias**) y una transferencia interna de 9,664.20 hacia el banco.

## 12.3 Conciliación bancaria (plan Pro)

Conciliar es comparar lo que dice el banco con lo que registraste, para encontrar lo que falta. Hazlo una vez al mes.

1. En el menú, pulsa **Conciliación bancaria**. Elige la cuenta y el mes.
2. Pulsa **Importar estado de cuenta** y sube el Excel del banco o la plantilla llena.
3. Vuelve a la conciliación. Cada línea del banco sale con una coincidencia propuesta o sin coincidencia.
4. Pulsa **Conciliar … coincidencias** para aceptar las propuestas.
5. En las que queden, pulsa **Buscar movimiento**. Si no existe, como una comisión, pulsa **Registrar movimiento**.
6. Termina cuando la **Diferencia** es **0.00**.

# 13. Reportes, impuestos y cierre de mes

**Dónde:** Reportes financieros. Cada reporte es una pestaña.

## 13.1 Estado de resultados: ¿estoy ganando?

![Estado de resultados](img/rep-resultados.jpg)

Es lo vendido, menos lo que costó, menos los gastos. Usa la fecha de la factura, se haya cobrado o no, y no incluye ITBIS. Comprar un activo no cuenta como gasto.

## 13.2 Flujo de efectivo: ¿tengo dinero?

Es el dinero que de verdad entró y salió. **Puedes ganar y no tener efectivo** si vendiste mucho a crédito. Por eso hay que mirar los dos.

## 13.3 Las declaraciones a la DGII

| Reporte | Qué declara | Fecha límite | En SaniGest |
|---|---|---|---|
| 606 | Lo que compraste y gastaste con comprobante | Día 15 del mes siguiente | **Descargar TXT** |
| 607 | Lo que vendiste con serie B. Lo electrónico no va | Día 15 | **Descargar TXT** |
| 608 | Los números de serie B que anulaste sin usar | Día 15 | **Descargar TXT** |
| IT-1 | El ITBIS del mes: lo cobrado menos lo que puedes descontar | Día 20 | Copias los valores |

![Reporte 606](img/rep-606.jpg)

**Cada mes:**

1. Elige el mes en **606**, **607** y **608**. Revisa los comprobantes y corrige los que tengan aviso.
2. Pulsa **Descargar TXT** en cada uno y súbelo en la Oficina Virtual de la DGII. No abras ni guardes ese archivo con Excel, porque puede dañarse.
3. En **IT-1**, completa **Otros datos de la declaración** si aplican, como aduanas o lo que retuvieron las tarjetas. Pulsa **Guardar borrador**.
4. Copia las casillas en el IT-1 de la Oficina Virtual: primero el Anexo A y después el formulario.
5. En cada pestaña, pulsa **Marcar como presentado**.

Si un mes no tiene registros, no hay archivo: se declara en cero en la Oficina Virtual.

> **SaniGest no envía nada a la DGII** ni comprueba que lo hayas enviado. Marcar como presentado es una nota tuya. Los archivos y el IT-1 aún no se han validado con la DGII: antes del primer envío, revísalos con tu contador y con su herramienta de prevalidación.

## 13.4 Cierre de mes

Cerrar un mes impide registrar o cambiar cosas con fecha de ese mes. Así, lo que declaraste no se mueve.

![Cierre de mes](img/rep-cierre.jpg)

1. Concilia el banco y presenta las declaraciones.
2. En **Cierre de mes**, pulsa **Cerrar mes**, elige el mes y confirma.
3. Si faltó algo, un propietario o administrador pulsa **Reabrir mes** y escribe el motivo. Queda en el historial.

Cerrar un mes cierra también los anteriores.

# 14. Dashboard y asistente

## 14.1 Dashboard

![Dashboard](img/dashboard.jpg)

| Tarjeta | Qué te dice |
|---|---|
| Cuentas por cobrar | Quién te debe y con cuántos días de atraso |
| Stock bajo | Qué hay que reponer |
| Alertas (Pro) | Caídas de ventas y clientes habituales que dejaron de comprar |
| Proyección de ventas del mes (Pro) | Cuánto venderías al cierre, a este ritmo |
| Ventas y gastos por mes | Los últimos 6 meses |
| Análisis por período | Ventas, promedio por factura y productos más vendidos entre dos fechas |

Las ventas de aquí llevan ITBIS y las del estado de resultados, no. Por eso las cifras no son iguales.

## 14.2 Asistente

Arriba, pulsa **Asistente** y pregunta con tus palabras: "¿Quién me debe más?", "¿Qué productos se venden más?". Solo consulta: no registra ni cambia nada, y responde según tu rol. Compras, proveedores, cuentas por pagar y caja todavía no los puede consultar. Si no está activado en tu instalación, lo dice.

# 15. Plan y suscripción

**Dónde:** Empresa y equipo → **Suscripción**.

![Suscripción](img/suscripcion.jpg)

| | Básico | Pro |
|---|---|---|
| Usuarios, sin contar un contador | 3 | 15 |
| Facturas emitidas al mes | 300 | 2,000 |
| Preguntas al asistente al mes | 30 | 500 |
| Facturación, caja, inventario, compras, cobros, pagos y reportes de la DGII | Sí | Sí |
| Proyección y alertas | — | Sí |
| Factura por correo y recordatorios de cobro | — | Sí |
| Conciliación bancaria | — | Sí |

El precio es el que muestra la pantalla.

- **Pasar a Pro** es inmediato y cobra solo la diferencia. **Bajar a Básico** se aplica en la próxima renovación.
- **Si se vence,** tienes 5 días de gracia. Después la empresa queda en solo lectura: consultas y descargas, pero no registras. No se borra nada.
- **Al llegar al límite de facturas,** no puedes emitir más ese mes, pero sí guardar borradores.
- Hoy los pagos son de prueba: no se cobra de verdad.

# 16. Rutina recomendada

| Cuándo | Qué hacer | Quién |
|---|---|---|
| Al abrir | Abrir la caja contando el efectivo | Cajero o vendedor de mostrador |
| Durante el día | Emitir las facturas en el momento de la venta y registrar los cobros | Facturador y cajero |
| Al llegar mercancía | Registrar la compra o su recepción | Compras |
| Al cerrar | Arqueo y cierre de caja | Cajero o vendedor de mostrador |
| Cada semana | Revisar lo vencido por cobrar, lo que toca pagar y el stock bajo | Administrador |
| Cada mes, en la fecha | Revisar y emitir los borradores recurrentes | Facturador |
| Del 1 al 10 | Conciliar el banco y registrar los gastos que falten | Contador |
| Antes del 15 | Enviar 606, 607 y 608 | Contador |
| Antes del 20 | Presentar y pagar el IT-1, y cerrar el mes | Contador |
| Cada mes | Mirar cuántos comprobantes quedan y cuándo vencen | Administrador |

# 17. Problemas frecuentes

| Qué pasa | Por qué | Cómo se resuelve |
|---|---|---|
| "Carga el rango B01 autorizado por la DGII…" | No cargaste los números de ese comprobante | Pulsa **Guardar borrador**, carga el rango (4.3), vuelve al borrador y emite |
| Dice que la secuencia se agotó o venció | Se acabaron los números o pasó su fecha | Pide otro rango a la DGII y cárgalo |
| No me deja elegir **Crédito fiscal** | El cliente no tiene RNC ni cédula | Agrégalo en su ficha |
| No aparece **Gubernamental** o **Regímenes especiales** | No está marcado en Configuración → Fiscal | Márcalo y guarda (3.2). Carga también su rango |
| "Existencias insuficientes" | Quieres vender más de lo que hay | Revisa si falta registrar la recepción de una compra |
| No encuentro al cliente o el producto | Está inactivo o el producto no está disponible para ventas | Edita su ficha |
| "El mes está cerrado" | La fecha es de un mes cerrado | Corrige la fecha o pide reabrir el mes |
| "No puede ser posterior a hoy" | La fecha de emisión es futura | Pon hoy. Revisa si el campo pide primero el mes |
| El vencimiento salió con otro año | Se escribió a mano y no se revisó | Corrígelo antes de emitir. Después ya no se puede |
| No puedo cambiar el precio en la factura | El precio sale del catálogo | Usa el descuento o cambia el precio en el producto |
| El saldo de una cuenta no cuadra | Falta el saldo de partida o tiene una fecha tardía | Revísalo en Cuentas (capítulo 5) |
| El cliente no recibió la factura | No tiene correo, la opción está apagada o tu plan es Básico | Revisa su ficha, Configuración → Documentos y tu plan |
| Emití una factura equivocada | Una factura emitida no se edita | Nota de crédito y factura nueva (8.7) |
| No veo un módulo o un botón | Tu rol no lo permite | Pídeselo al propietario (capítulo 6) |

# 18. Lo que SaniGest todavía no hace

Para que no lo busques:

- Enviar facturas electrónicas de verdad a la DGII, ni cobrar los planes con tarjeta real.
- Emitir facturas solo, sin que una persona las confirme.
- Avisar cuando se crea un borrador recurrente.
- Enviar cotizaciones por correo.
- Editar los datos de la empresa después de registrarla.
- Nómina, contabilidad completa, varios almacenes o sucursales.

# 19. Glosario

| Palabra | Qué significa |
|---|---|
| Activo | Algo que compras para usarlo, no para venderlo |
| Arqueo | Contar el efectivo de la caja y compararlo con lo esperado |
| Conciliar | Comparar el banco con tus registros |
| DGII | Dirección General de Impuestos Internos |
| e-CF / e-NCF | Factura electrónica y su número. Empieza por E |
| Exento | Que no paga ITBIS por ley |
| ISR | Impuesto sobre la renta: se paga por lo que se gana |
| ITBIS | Impuesto que se suma a las ventas. Lo cobras y lo entregas a la DGII |
| NCF | Número de comprobante fiscal. Empieza por B |
| Nota de crédito | Documento que resta a una factura emitida |
| Oficina Virtual | La página de la DGII donde se piden comprobantes y se declara |
| Retención | Parte del pago que se descuenta para entregarla a la DGII |
| RNC | Registro Nacional del Contribuyente: el número fiscal de la empresa |
| Saldo | Lo que falta por pagar o lo que hay en una cuenta |
