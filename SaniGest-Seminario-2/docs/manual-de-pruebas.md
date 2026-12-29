# Manual de pruebas

Crea una empresa desde cero, configúrala entera y prueba todo SaniGest con ella, paso a paso. La empresa trabaja dos meses: **noviembre de 2026**, con
comprobantes tradicionales, para tener un mes completo que conciliar, declarar y cerrar; y **diciembre de 2026**, con factura electrónica.

| Etapa | Qué se prueba | Tiempo |
|---|---|---|
| [1](#1-cuenta-y-empresa) | Registro, correo y prueba gratis | 10 min |
| [2](#2-configuración) | Configuración, comprobantes y cuentas de dinero | 20 min |
| [3](#3-equipo) | Invitaciones y roles | 15 min |
| [4](#4-catálogos-y-saldos-iniciales) | Clientes, proveedores, artículos, Excel y saldos iniciales, con todos sus campos | 40 min |
| [5](#5-el-mes-anterior) | Compras, ventas, cobros, pagos y retenciones | 40 min |
| [6](#6-banco-reportes-y-cierre-del-mes-anterior) | Conciliación, reportes, declaraciones y cierre | 25 min |
| [7](#7-el-mes-actual-con-factura-electrónica) | e-CF, caja, nota de crédito, recepciones y devoluciones | 45 min |
| [8](#8-comprobar-el-mes-actual) | Reportes y saldos del mes | 10 min |
| [9](#9-lo-demás) | Importes opcionales, cotizaciones, recurrentes, recordatorios, facturas recibidas, dashboard, asistente y contador de varias empresas | 60 min |
| [10](#10-lo-que-debe-rechazar) | Reglas y errores | 15 min |
| [11](#11-permisos-por-rol) | Qué puede hacer cada rol | 15 min |
| [12](#12-suscripción-y-panel-de-plataforma) | Pagos, planes, suspensión y panel de SaniGest | 20 min |

Haz las etapas 1 a 8 en orden, porque cada una usa los datos de la anterior. De la 9 en adelante, el orden da igual.

## Antes de empezar

1. Abre Docker Desktop y espera a que diga que está en marcha.
2. Abre una terminal en la carpeta `SaniGest-Seminario-2` y ejecuta `docker compose up -d --build`. Espera a que termine: la primera vez tarda bastante.
3. Abre otra terminal en la carpeta `sanigest-frontend-seminario` y ejecuta `npm run dev`. No la cierres mientras haces la prueba.
4. Abre http://localhost:3000. Si sale la pantalla de inicio de SaniGest, ya puedes empezar.

La primera vez, o después de borrar los datos, la empresa de ejemplo del anexo tarda de 10 a 15 minutos en llenarse. No hace falta esperarla para empezar.

Usarás dos direcciones:

| Dirección | Para qué |
|---|---|
| http://localhost:3000 | SaniGest |
| http://localhost:8025 | Mailpit: aquí llegan **todos** los correos, sea cual sea el destinatario |

**Lo que no es real en este ambiente:** nada se envía a la DGII, y las facturas electrónicas dicen "sin validez fiscal" para que nadie las use como
válidas; el pago de la suscripción no cobra; los correos no salen a internet; los RNC y cédulas son inventados. Todo lo demás sigue las reglas que tendrá
una empresa real.

### Cómo leer los pasos

- **Dónde** dice cómo llegar a la pantalla. El menú está a la izquierda. La flecha → significa "y después pulsa". Por ejemplo, **Empresa y equipo →
  Comprobantes** es: pulsa **Empresa y equipo** en el menú y, en la página que se abre, pulsa la pestaña **Comprobantes**.
- **Las tablas** son los formularios. A la izquierda está el nombre del campo, igual que en la pantalla; a la derecha, lo que tienes que poner.
- **Lo que va en `letra de máquina`** se escribe tal cual. Lo que va sin ella se elige en una lista o ya viene puesto.
- **`*`** es un campo **obligatorio**: si lo dejas vacío, SaniGest no guarda. En la pantalla lleva el mismo asterisco rojo.
- **(op.)** es un campo opcional: puedes dejarlo vacío. El manual los llena casi todos para probarlos.
- **(según el caso)** es obligatorio o no según lo que pongas en otro campo. Debajo de la tabla se explica cuándo.
- **Sin marca** es una casilla, o una lista que ya trae un valor: nunca queda vacía.
- **(vacío)** es: no escribas nada. **—** es: ese campo no aparece en ese caso.
- **Un campo que está en la pantalla y no en la tabla** se deja como viene.
- **Resultado** es lo que debes ver al terminar el paso. Si ves otra cosa, detente y anota el número del paso y lo que salió.

### Campos que se vuelven obligatorios

Algunos campos solo son obligatorios si eliges cierta opción en otro. En unos sale el asterisco al elegirla; en otros, el aviso sale al guardar:

| Dónde | Si eliges | Es obligatorio |
|---|---|---|
| Cliente | Condición de pago **Crédito** o **Ambas** | Un **teléfono principal** o un **correo electrónico**. Con uno de los dos basta |
| Cliente | Comprobante **Crédito fiscal**, **Regímenes especiales** o **Gubernamental** | El **RNC** o la **cédula** |
| Proveedor | Condición de pago **Crédito** o **Ambas** | El **plazo de crédito**, y un **teléfono** o un **correo electrónico** |
| Artículo | **Controlar existencias** marcado | El **stock mínimo** |
| Factura, compra o gasto | Condición de pago **Contado** | El **medio de pago** y la **cuenta** |
| Factura, compra o gasto | Condición de pago **Crédito** | La **fecha de vencimiento** |
| Compra o gasto | Cualquier tipo de comprobante, menos **Otro / No aplica** | El **NCF o e-NCF** |
| Todo cobro, pago o movimiento, menos la transferencia interna | Medio **Transferencia** o **Cheque** | La **referencia**. Con **Efectivo** o **Tarjeta** es opcional |
| Pago a un proveedor | **Retener impuestos al proveedor** marcado | Al menos una retención: la de ISR o la de ITBIS |
| Cobro a un cliente | **El cliente retuvo impuestos** marcado | Al menos un importe mayor que 0: ISR o ITBIS |
| Cierre de caja | Un efectivo distinto del esperado | Las **notas del arqueo** |

### Qué fechas escribir

**Este manual está escrito para probarse en diciembre de 2026.** Las fechas ya vienen puestas: cópialas tal cual.

- Se escriben así: día/mes/año. `01/11/2026` es el **1 de noviembre de 2026**.
- **Si tu navegador está en inglés**, el campo muestra `mm/dd/yyyy` y pide primero el mes. El 1 de noviembre se escribe entonces `11/01/2026`. Para no
  equivocarte, pulsa el icono del calendario del campo y elige el día.
- Casi todos los formularios se abren con la fecha de hoy. **En las etapas 2 y 5 hay que cambiarla.**
- **"Hoy"** es el día en que haces la prueba. Se usa de la etapa 7 en adelante.

**Si lo pruebas en otro mes,** cambia los meses así y deja los días igual:

| El manual dice | Es | Si pruebas en enero de 2027 | Si pruebas en febrero de 2027 |
|---|---|---|---|
| Octubre de 2026 | Hace dos meses | Noviembre de 2026 | Diciembre de 2026 |
| **Noviembre de 2026** | **El mes pasado, completo** | **Diciembre de 2026** | **Enero de 2027** |
| Diciembre de 2026 | El mes en que estás | Enero de 2027 | Febrero de 2027 |

Por ejemplo, donde dice `01/11/2026`, en enero escribes `01/12/2026`. Empieza y termina las etapas 1 a 8 dentro del mismo mes.
Tres archivos de Excel también llevan fechas: [aquí](#cómo-importar-desde-excel) dice cuáles tienes que cambiar.

### Cosas que se repiten en todas las pantallas

- **Elegir un cliente, proveedor o artículo:** pulsa el campo, escribe parte del nombre y pulsa el que aparece en la lista.
- **Importes:** escribe solo números y punto, como `11800.00`. No escribas comas ni "RD$".
- **Medio de pago y cuenta:** el medio es cómo se paga (efectivo, transferencia, tarjeta, cheque); la cuenta es de dónde sale o a dónde entra el dinero.
- **Encontrar algo ya guardado:** entra al módulo, búscalo en la lista y pulsa **Ver detalle** en su fila. En Clientes, Proveedores y Productos el botón se
  llama **Ver ficha**.
- **Confirmar:** al emitir una factura o registrar una compra sale un cuadro que pregunta si estás seguro, porque después no se puede editar. Pulsa en ese
  cuadro el botón con el mismo nombre.

**Factura nueva, siempre igual** (etapas 5, 7 y 9):

1. En el menú, pulsa **Facturación** y luego **+ Nueva factura**.
2. Elige el cliente. El tipo de comprobante cambia solo según su ficha.
3. Escribe la **Fecha de emisión** antes que la condición de pago, aunque en la pantalla esté después. Así el vencimiento se calcula bien.
4. Elige la **Condición de pago**. Con **Contado** aparecen el medio de pago y la cuenta; con **Crédito** se llena la fecha de vencimiento.
5. En **Artículo 1**, elige el producto y escribe la cantidad. El precio y el ITBIS salen solos. Para otro artículo, pulsa **+ Agregar artículo**.
6. Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez.

**Compra o gasto nuevo, siempre igual** (etapas 5, 7 y 9):

1. En el menú, pulsa **Compras y gastos** y luego **+ Registrar compra o gasto**.
2. Elige primero el **Tipo de operación**, porque cambia los campos que siguen.
3. Llena los campos de arriba abajo, según la tabla del paso.
4. Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez.

## 1. Cuenta y empresa

### 1.1 Crear la cuenta

1. Abre http://localhost:3000 en el navegador. **Resultado:** la pantalla de inicio de SaniGest.
2. Pulsa **Crear cuenta** y llena el formulario "Crea tu cuenta":

   | Campo | Valor |
   |---|---|
   | Correo electrónico\* | `rosa.mejia@esperanza.local` |
   | Contraseña\* | `Esperanza2026*` |
   | Confirmar contraseña\* | `Esperanza2026*` |
   | Nombre\* | `Rosa` |
   | Apellido\* | `Mejía` |

   Los cinco son obligatorios y pueden salir en otro orden. La contraseña debe tener al menos 12 caracteres.
3. Envía el formulario con su botón. **Resultado:** dice que revises tu correo para verificarlo.
4. Abre otra pestaña del navegador y entra en http://localhost:8025. Es Mailpit, el buzón de pruebas donde llegan todos los correos.
5. Pulsa el primer correo de la lista, el dirigido a rosa.mejia@esperanza.local, y pulsa el enlace que trae para verificar la cuenta.

**Resultado:** entras a SaniGest y dice "¡Bienvenido a SaniGest!".

### 1.2 Registrar la empresa

En la pantalla de bienvenida, pulsa **Registrar mi empresa** y llena:

| Campo | Valor |
|---|---|
| Nombre comercial\* | `Ferretería La Esperanza` |
| Razón social (op.) | `Ferretería La Esperanza SRL` |
| RNC o cédula\* | `199009012` |
| Tipo de empresa\* | Persona jurídica |
| Actividad económica\* | Comercio |
| Correo de empresa\* | `contacto@esperanza.local` |
| Provincia\* | Santo Domingo |
| Municipio\* | Santo Domingo Este (aparece después de elegir la provincia) |
| Dirección (op.) | `Av. Las Américas 200` |

Pulsa **Registrar empresa**. **Resultado:** "Elige cómo empezar", con 30 días de prueba del plan Pro, que incluye todo.

> Cada RNC tiene una sola prueba gratis. Para repetir el manual con otra empresa: `199009045` o `199009053`.

### 1.3 Empezar

1. En "Elige cómo empezar", pulsa **Empezar prueba gratis**. **Resultado:** entras a SaniGest y ves el menú a la izquierda.
2. Arriba a la derecha, pulsa tu nombre y luego **Mi perfil**.
3. En **Teléfono** (op.) escribe `809-555-0100` y pulsa **Guardar cambios**.
4. En la misma página, pulsa **Cambiar contraseña** y llena:

   | Campo | Valor |
   |---|---|
   | Contraseña actual\* | `Esperanza2026*` |
   | Nueva contraseña\* | `Esperanza2027*` |
   | Confirmar contraseña\* | `Esperanza2027*` |

5. Pulsa **Guardar**. **Resultado:** desde ahora Rosa entra con `Esperanza2027*`.

## 2. Configuración

### 2.1 Preferencias

**Dónde:** en el menú, pulsa **Empresa y equipo** y luego la pestaña **Configuración**. Arriba hay cinco secciones: General, Fiscal, Finanzas, Inventario y
Documentos.

1. Pulsa **Editar**. Hasta entonces los campos no se pueden cambiar.
2. Pasa por cada sección y pon estos valores. No hace falta guardar entre una y otra:

   | Sección | Campo | Valor | Para qué sirve |
   |---|---|---|---|
   | General | Inicio ejercicio fiscal\* | Julio | Los reportes ofrecen el rango **Ejercicio fiscal** |
   | | Decimales\* | Sin decimales | Las cantidades no aceptan 1.5 |
   | Fiscal | Tasa general ITBIS\* | 18% | Es la tasa propuesta en compras y gastos |
   | | Modalidad de facturación\* | **Tradicional** (se cambia en la etapa 7) | Comprobantes de serie B o E al emitir |
   | | Comprobantes que emites | Marca B01, B02 y B14. **Deja B15 sin marcar** para probarlo en 9.1 | Son los que ofrece una factura nueva |
   | Finanzas | Plazo habitual de crédito\* | 30 días | Vencimiento propuesto al vender o comprar a crédito |
   | Inventario | Avisar en el inicio cuando un producto llegue a su mínimo | Marcado | "Stock bajo" en el dashboard |
   | Documentos | Nombre en facturas (op.) | `Ferretería La Esperanza` | Encabezado de la factura impresa |
   | | Pie de factura (op.) | `Gracias por su compra. Cambios en 7 días.` | Pie de la factura impresa y del correo |
   | | Prefijo cotizaciones\* | `COT-FE-` | Número de las cotizaciones |
   | | Prefijo recibos\* | `REC-FE-` | Número de los cobros |
   | | Mostrar el correo de la empresa en los documentos | Marcado | Factura y nota de crédito impresas |
   | | Enviar factura por correo al emitir | Marcado | El cliente recibe la factura |

3. Pulsa **Guardar configuración**. **Resultado:** "Configuración guardada".
4. Comprueba que se guardó: en el menú pulsa **Clientes** y vuelve a Empresa y equipo → Configuración. **Resultado:** los valores siguen ahí.
5. Comprueba que avisa si sales sin guardar: pulsa **Editar**, cambia el **Pie de factura** a `Prueba` y, sin guardar, pulsa **Clientes** en el menú.
   **Resultado:** pregunta "¿Descartar los cambios?". Pulsa **Descartar cambios**: el pie queda como estaba.

### 2.2 Comprobantes

Cada factura necesita un número autorizado por la DGII (NCF). La DGII los entrega por rangos, por ejemplo del 1 al 50, y aquí se escribe cuáles tienes.

**Dónde:** en el menú, pulsa **Empresa y equipo** y luego la pestaña **Comprobantes**. Hay una fila por tipo de comprobante.

1. En la fila **B02 · Consumidor final**, pulsa **Cargar rango** y llena:

   | Campo | Valor |
   |---|---|
   | Desde\* | `1` |
   | Hasta\* | `50` |
   | Vence (op.) | `31/12/2027` |

2. Pulsa **Guardar rango**. **Resultado:** la fila muestra Próximo 1, Hasta 50 y Disponibles 50.
3. Repite los pasos 1 y 2 en estas filas. En **Vence** pon siempre `31/12/2027`:

   | Fila | Desde\* | Hasta\* |
   |---|---|---|
   | B04 · Nota de crédito | 1 | 50 |
   | E31 · Crédito fiscal electrónico | 1 | 100 |
   | E32 · Consumo electrónico | 1 | 100 |
   | E34 · Nota de crédito electrónica | 1 | 100 |
   | E44 · Regímenes especiales electrónico | 1 | 100 |
   | E45 · Gubernamental electrónico | 1 | 100 |

**Deja B01 sin cargar**: el paso 5.3 prueba qué pasa cuando falta. Si ya lo cargaste, no hay problema; en el 5.3 la factura saldrá a la primera.

### 2.3 Cuentas de dinero

Aquí le dices a SaniGest **dónde guarda su dinero la empresa y cuánto tenía al empezar**.

Una **cuenta de dinero** es cada lugar donde hay dinero:

| Cuenta | Qué es | ¿Ya existe? |
|---|---|---|
| Caja general | El efectivo de las ventas | Sí |
| Caja chica | El efectivo para gastos pequeños | Sí |
| Tarjetas por liquidar | Lo cobrado con tarjeta que el banco aún no te deposita | Sí |
| Banco Popular | La cuenta de la empresa en el banco | **No: la creas tú** |

El **saldo de partida** es cuánto dinero había en la cuenta el día en que empiezas a usar SaniGest. En esta prueba, ese día es el **1 de noviembre de
2026**.

> **Ejemplo.** El 1 de noviembre hay RD$300,000.00 en el banco. El 2 de noviembre entran 50,000.00. SaniGest suma y dice que hay 350,000.00. Si no le dices
> los 300,000.00 del principio, no puede saber cuánto hay.

#### Paso A. Abrir la pantalla

1. En el menú de la izquierda, pulsa **Ingresos y egresos**.
2. Pulsa el botón **Cuentas**.

**Resultado:** se abre un cuadro con el título "Cuentas de dinero" y tres cuentas. Cada una dice "Saldo: Sin datos" y tiene dos botones: **Saldo de
partida** y **Editar**.

#### Paso B. Crear la cuenta del banco

1. Debajo de la lista, pulsa **+ Nueva cuenta**.
2. Llena los dos campos:

   | Campo | Qué pones |
   |---|---|
   | Nombre\* | `Banco Popular` |
   | Tipo | **Banco** |

3. Pulsa **Guardar cuenta**.

**Resultado:** vuelves a la lista, que ahora tiene cuatro cuentas. Banco Popular dice "Saldo: Sin datos": falta decirle cuánto tiene.

#### Paso C. Decir cuánto hay en el banco

1. Busca **Banco Popular** en la lista y pulsa el botón **Saldo de partida** que tiene al lado.
2. Llena los dos campos:

   | Campo | Qué pones | Por qué |
   |---|---|---|
   | Saldo (RD$)\* | `300000.00` | Es lo que había en el banco. La cifra es inventada para la prueba |
   | Fecha\* | `01/11/2026` | Es el día en que la empresa empieza. **El campo trae la fecha de hoy: bórrala y pon esta** |

3. Pulsa **Guardar saldo**.

**Resultado:** vuelves a la lista y Banco Popular dice "Saldo: RD$ 300,000.00".

#### Paso D. Repetir con las otras tres cuentas

Haz lo mismo del paso C con cada una: pulsa su botón **Saldo de partida**, llena los dos campos y pulsa **Guardar saldo**.

| Cuenta | Saldo (RD$)\* | Fecha\* |
|---|---|---|
| Caja general | `10000.00` | `01/11/2026` |
| Caja chica | `5000.00` | `01/11/2026` |
| Tarjetas por liquidar | `0.00` | `01/11/2026` |

Tarjetas por liquidar empieza en cero, pero guárdalo igual. Si no, seguirá diciendo "Sin datos".

#### Paso E. Comprobar

La lista debe quedar así:

| Cuenta | Debe decir |
|---|---|
| Banco Popular | Saldo: RD$ 300,000.00 |
| Caja general | Saldo: RD$ 10,000.00 |
| Caja chica | Saldo: RD$ 5,000.00 |
| Tarjetas por liquidar | Saldo: RD$ 0.00 |

Si es así, cierra el cuadro con la **×**.

**Si te equivocaste** en un saldo o en una fecha, pulsa otra vez **Saldo de partida** en esa cuenta, corrige y guarda. La lista no muestra la fecha: si no
recuerdas cuál pusiste, ábrela así y mírala. Con la fecha de hoy, lo que registres en noviembre no se sumará.

## 3. Equipo

### 3.1 Invitar

Vas a dar acceso a cinco empleados. Cada uno tendrá un **rol**, que decide qué puede ver y hacer.

1. En el menú, pulsa **Empresa y equipo** y luego la pestaña **Usuarios**.
2. Pulsa **+ Invitar usuario**.
3. En **Correo electrónico** escribe `mario.pena@esperanza.local` y en **Rol asignado** elige **Facturador**.
4. Pulsa **Enviar invitación**.
5. Repite los pasos 2 a 4 con las otras cuatro personas:

| Persona | Correo electrónico\* | Rol asignado\* |
|---|---|---|
| Mario Peña (ya hecho) | `mario.pena@esperanza.local` | Facturador |
| Julia Santos | `julia.santos@esperanza.local` | Cajero |
| Pablo Reyes | `pablo.reyes@esperanza.local` | Encargado de compras |
| Elena Cruz | `elena.cruz@esperanza.local` | Contador |
| Inés Mora | `ines.mora@esperanza.local` | Consulta |

**Resultado:** en la pestaña **Invitaciones** aparecen las cinco, pendientes.

### 3.2 Aceptar una invitación

Ahora haces de empleado. Usa una **ventana de incógnito** para no cerrar la sesión de Rosa: en Chrome y Edge se abre con Ctrl + Mayús + N.

1. En la ventana normal, abre Mailpit (http://localhost:8025) y pulsa el correo de invitación dirigido a `mario.pena@esperanza.local`.
2. Haz clic derecho en **Aceptar invitación** y copia la dirección del enlace.
3. Pégala en la barra de direcciones de la ventana de incógnito y pulsa Intro. **Resultado:** "Te invitaron a una empresa".
4. Pulsa **Crear cuenta** y llena el formulario: correo `mario.pena@esperanza.local` (tiene que ser el mismo de la invitación), nombre `Mario`, apellido
   `Peña` y contraseña `Esperanza2026*`, dos veces. Envíalo.
5. Vuelve a Mailpit: llegó otro correo para Mario, el de verificar la cuenta. Copia su enlace y pégalo también en la ventana de incógnito.
6. Marca **Acepto incorporarme a esta empresa** y pulsa **Aceptar invitación**. **Resultado:** "¡Te uniste al equipo!".
7. Pulsa **Ir a la empresa**. **Resultado:** Mario ve en el menú solo lo que permite su rol.
8. Arriba a la derecha, pulsa su nombre y luego **Cerrar sesión**.
9. Repite los pasos 1 a 8 con Julia, Pablo, Elena e Inés. Usa el correo y el nombre de la tabla de 3.1 y la misma contraseña, `Esperanza2026*`.

### 3.3 Reenviar y revocar

Con Rosa, en la ventana normal:

1. En Empresa y equipo → Usuarios, pulsa **+ Invitar usuario**. Escribe `prueba@esperanza.local`, elige el rol **Consulta** y pulsa **Enviar invitación**.
2. Pulsa la pestaña **Invitaciones** y, en la fila de `prueba@esperanza.local`, **Ver detalle**.
3. Pulsa **Reenviar** y, en el cuadro que sale, **Reenviar** otra vez. **Resultado:** en Mailpit hay dos correos para esa dirección.
4. Pulsa otra vez **Ver detalle** en esa fila, luego **Revocar invitación**, y otra vez en el cuadro que sale. **Resultado:** la invitación sale como
   revocada.
5. Abre el enlace del último de esos correos en la ventana de incógnito. **Resultado:** ya no permite unirse a la empresa.

### 3.4 Suspender y reactivar

1. En Empresa y equipo → Usuarios, busca a Inés Mora y pulsa **Ver detalle** en su fila.
2. Pulsa **Suspender** y, en el cuadro que sale, **Suspender** otra vez.
3. En la ventana de incógnito, entra con `ines.mora@esperanza.local` y `Esperanza2026*`. **Resultado:** no puede entrar a la empresa.
4. Con Rosa, pulsa otra vez **Ver detalle** en la fila de Inés, luego **Reactivar**, y otra vez **Reactivar** en el cuadro que sale.
5. En la ventana de incógnito, recarga la página con F5. **Resultado:** Inés vuelve a entrar.

**De aquí en adelante, haz todo con Rosa**, salvo que el paso diga otra cosa.

## 4. Catálogos y saldos iniciales

### Cómo importar desde Excel

Parte de los datos se carga con un archivo de Excel en vez de escribirlos uno a uno. **Los archivos ya están hechos: no tienes que crear ninguno.**
Están en la carpeta del proyecto `SaniGest-Seminario-2\docs\manual-excel`:

| Archivo | Se usa en | Qué trae |
|---|---|---|
| [`1-proveedores-con-error.xlsx`](manual-excel/1-proveedores-con-error.xlsx) | 4.1 | Tres proveedores y una fila mala a propósito |
| [`2-proveedores.xlsx`](manual-excel/2-proveedores.xlsx) | 4.1 | Los tres proveedores, sin la fila mala |
| [`3-clientes.xlsx`](manual-excel/3-clientes.xlsx) | 4.2 | Tres clientes |
| [`4-articulos.xlsx`](manual-excel/4-articulos.xlsx) | 4.3 | Tres productos |
| [`5-saldos-por-cobrar.xlsx`](manual-excel/5-saldos-por-cobrar.xlsx) | 4.4 | Dos facturas que te deben |
| [`6-saldos-por-pagar.xlsx`](manual-excel/6-saldos-por-pagar.xlsx) | 4.4 | Una factura que debes |
| [`7-estado-de-cuenta.xlsx`](manual-excel/7-estado-de-cuenta.xlsx) | 6.1 | Las nueve líneas del banco |

**Para subir uno,** siempre es igual:

1. En el módulo, pulsa el botón de importar que indica el paso.
2. Pulsa **Elegir archivo**, ve a la carpeta `manual-excel` y elige el archivo que dice el paso. **Resultado:** muestra "Revisa antes de importar", con cada
   fila marcada como "Por registrar", "Ya existe" o con su error. Todavía no ha guardado nada.
3. Pulsa el botón **Importar** (dice también cuántos). **Resultado:** "Se registraron…".

**Las tablas de Excel de este manual** muestran lo que ya trae cada archivo, para que lo compares con la pantalla. No hay que escribirlo. En Excel los nombres
de las columnas están arriba; aquí están a la izquierda, porque no caben a lo ancho. Cada columna "Fila 2", "Fila 3"… es una fila del archivo.

En Excel hay menos campos obligatorios que en la pantalla: si una columna opcional va vacía, SaniGest pone el valor habitual, por ejemplo **Activo** en
**Estado**.

**Si pruebas en un mes que no es diciembre de 2026,** abre estos tres archivos, cambia los meses como dice [Qué fechas escribir](#qué-fechas-escribir),
guarda y ciérralos: `5-saldos-por-cobrar.xlsx`, `6-saldos-por-pagar.xlsx` y `7-estado-de-cuenta.xlsx`. Escribe siempre día/mes/año. Los demás no llevan
fechas.

Al abrirlos, Excel puede mostrar un triángulo verde en la esquina de algunas celdas. Es normal: no cambies nada.

**Para hacer tu propio archivo,** pulsa **Descargar plantilla** en la misma pantalla. Se llena en la primera hoja, desde la fila 2; la segunda,
**Instrucciones**, explica cada columna. No cambies los nombres de la fila 1.

### 4.1 Proveedores

**A. Dos a mano.** En el menú, pulsa **Proveedores** y luego **+ Nuevo proveedor**. Llena el formulario con la columna "Proveedor 1" y pulsa **Guardar
proveedor**. Después pulsa otra vez **+ Nuevo proveedor** y haz lo mismo con "Proveedor 2":

| Campo | Proveedor 1 | Proveedor 2 |
|---|---|---|
| Nombre comercial o razón social\* | `Distribuidora Ferretera Central SRL` | `Julia Paredes` |
| RNC o cédula\* | `199009037` | `99900009061` |
| Persona de contacto (op.) | `Laura Méndez` | `Julia Paredes` |
| Teléfono (según el caso) | `809-555-0301` | `809-555-0302` |
| Correo electrónico (según el caso) | `ventas@ferreteracentral.local` | `julia@paredes.local` |
| Dirección (op.) | `Av. Luperón 45, Santo Domingo` | `Av. Las Américas 198` |
| Tipo de suministro\* | Productos | Servicios |
| Categoría principal\* | Mercancías | Otros |
| Condición de pago\* | Ambas | Ambas |
| Plazo de crédito\* | 30 días | 30 días |
| Estado del proveedor\* | Activo | Activo |
| Observaciones (op.) | `Entrega los martes` | `Dueña del local` |

**Teléfono y correo:** los dos proveedores venden a crédito (condición **Ambas**), así que es obligatorio al menos uno de los dos. Con condición
**Contado**, los dos serían opcionales y el plazo de crédito no se podría llenar.

**Comprobación con el proveedor 2:** antes de guardarlo, deja vacíos el teléfono y el correo y pulsa **Guardar proveedor**. **Resultado:** no lo guarda, y
debajo del teléfono dice "Con crédito, indica un teléfono o un correo". Escríbelos y vuelve a guardar.

**B. Tres con Excel.** Primero subes un archivo con un error, para ver cómo avisa, y después el bueno:

1. En Proveedores, pulsa **Importar desde Excel** y luego **Elegir archivo**. Elige `1-proveedores-con-error.xlsx`. **Resultado:** tres filas dicen "Por
   registrar" y la fila 5, `Proveedor sin RNC`, sale con error, porque el RNC es obligatorio. **No pulses Importar.**
2. Pulsa **Elegir otro archivo** y elige `2-proveedores.xlsx`. **Resultado:** tres filas "Por registrar" y ningún error.
3. Pulsa **Importar**. **Resultado:** en Proveedores hay cinco.

Lo que trae `2-proveedores.xlsx`:

| Columna de la plantilla | Fila 2 | Fila 3 | Fila 4 |
|---|---|---|---|
| Nombre o razón social\* | Energía del Este SRL | TeleCaribe SRL | Luis Peralta |
| RNC o cédula\* | 199009118 | 199009134 | 99900009087 |
| Persona de contacto (op.) | Ana Soto | Iván Mota | Luis Peralta |
| Teléfono (según el caso) | 809-555-0303 | 809-555-0304 | 829-555-0305 |
| Correo electrónico (según el caso) | servicio@energia.local | empresas@telecaribe.local | luis@peralta.local |
| Dirección (op.) | Av. Sabana Larga 1 | Av. Lope de Vega 30 | Calle 8 núm. 12 |
| Tipo de suministro (op.) | Servicios | Servicios | Productos y servicios |
| Categoría (op.) | Otros | Otros | Mantenimiento |
| Condición de pago (op.) | Contado | Ambas | Ambas |
| Plazo de crédito (según el caso) | (vacío) | 30 días | 30 días |
| Estado (op.) | Activo | Activo | Activo |
| Observaciones (op.) | Contrato 4471 | Línea y fibra | Herrero |

El **plazo de crédito** es obligatorio con **Crédito** o **Ambas**, y va vacío con **Contado**. Por eso Energía del Este no lo lleva. Con **Crédito** o
**Ambas** también hace falta un teléfono o un correo.

### 4.2 Clientes

**A. Cuatro a mano.** En el menú, pulsa **Clientes** y luego **+ Nuevo cliente**. Llena el formulario con la columna "Cliente 1" y pulsa **Guardar
cliente**. Repite con los otros tres:

| Campo | Cliente 1 | Cliente 2 | Cliente 3 | Cliente 4 |
|---|---|---|---|---|
| Tipo de cliente\* | Persona jurídica | Persona jurídica | Persona física | Persona física |
| Razón social / Nombre completo\* | `Constructora del Norte SRL` | `Hotel Costa Azul SRL` | `Ramón Castillo` | `Cliente de contado` |
| RNC / Cédula o RNC (según el caso) | `199009029` | `199009126` | `99900009079` | (vacío) |
| Teléfono principal (según el caso) | `809-555-0401` | `809-555-0403` | `829-555-0405` | (vacío) |
| Correo electrónico (según el caso) | `pagos@delnorte.local` | `cuentas@costaazul.local` | `ramon@castillo.local` | (vacío) |
| Teléfono alternativo (op.) | `829-555-0402` | `829-555-0404` | `849-555-0406` | (vacío) |
| Dirección (op.) | `Av. Hermanas Mirabal 45` | `Autopista Las Américas km 30` | `Av. Venezuela 60` | (vacío) |
| Provincia (op.) | Santo Domingo | Santo Domingo | Santo Domingo | (vacío) |
| Municipio (op.) | Santo Domingo Norte | Boca Chica | Santo Domingo Este | (vacío) |
| País\* | República Dominicana | República Dominicana | República Dominicana | República Dominicana |
| Comprobante habitual\* | Crédito fiscal | Crédito fiscal | Crédito fiscal | Consumidor final |
| Condición de pago\* | Ambas | Ambas | Ambas | Contado |
| Categoría\* | Mayorista | Corporativo | Frecuente | Regular |
| Estado\* | Activo | Activo | Activo | Activo |
| Observaciones (op.) | `Recibe de 8 a 12` | `Pedir orden de compra` | `Llamar antes de entregar` | `Ventas de mostrador` |

**Cuáles son obligatorios en cada cliente:**

| Campo | Clientes 1, 2 y 3 | Cliente 4 |
|---|---|---|
| RNC / Cédula o RNC | **Obligatorio**, porque su comprobante es **Crédito fiscal** | Opcional, porque es **Consumidor final** |
| Teléfono principal y correo electrónico | **Obligatorio al menos uno de los dos**, porque compran a crédito (condición **Ambas**) | Opcionales, porque solo compra de **Contado** |

Escribe los dos, teléfono y correo: el correo hace falta más adelante, para recibir las facturas y los recordatorios. "Cliente de contado" es para las
ventas de mostrador a quien no pide comprobante con su RNC.

**Comprobación con el cliente 1:** antes de guardarlo, deja vacíos el teléfono principal y el correo y pulsa **Guardar cliente**. **Resultado:** no lo
guarda, y debajo del teléfono dice "Con crédito, indica un teléfono o un correo". Escríbelos y vuelve a guardar.

**B. Tres con Excel.** En Clientes, pulsa **Importar desde Excel**, luego **Elegir archivo**, elige `3-clientes.xlsx` y pulsa **Importar**. Trae esto:

| Columna de la plantilla | Fila 2 | Fila 3 | Fila 4 |
|---|---|---|---|
| Nombre o razón social\* | Zona Franca Las Palmas SRL | Ayuntamiento de Prueba | Caribbean Builders Inc |
| Tipo de cliente (op.) | Persona jurídica | Persona jurídica | Persona jurídica |
| Cédula o RNC (según el caso) | 199009169 | 199009142 | (vacío) |
| Teléfono principal (según el caso) | 809-555-0407 | 809-555-0408 | +1 305-555-0110 |
| Correo electrónico (según el caso) | compras@laspalmas.local | pagos@ayuntamiento.local | orders@caribbean.local |
| Teléfono alternativo (op.) | 829-555-0407 | 829-555-0408 | +1 305-555-0111 |
| Dirección (op.) | Parque industrial, nave 4 | Calle Duarte 1 | 100 Bay Street |
| Provincia (op.) | Santo Domingo | Santo Domingo | Florida |
| Municipio (op.) | Santo Domingo Oeste | Santo Domingo Norte | Miami |
| País (op.) | República Dominicana | República Dominicana | Estados Unidos |
| Comprobante habitual (op.) | Regímenes especiales | Gubernamental | Consumidor final |
| Condición de pago (op.) | Ambas | Ambas | Contado |
| Categoría (op.) | Corporativo | Corporativo | Regular |
| Estado (op.) | Activo | Activo | Inactivo |
| Observaciones (op.) | Entregar con carta de régimen especial | Pedir orden de compra firmada | Cliente del exterior |

Las reglas son las mismas que a mano. Caribbean Builders va sin RNC porque es **Consumidor final**, y de **Contado**.

**Resultado:** en Clientes hay siete. Caribbean Builders está inactivo: al hacer una factura, no aparece en la lista de clientes.

### 4.3 Artículos

**A. Tres a mano.** En el menú, pulsa **Productos y servicios** y luego **+ Nuevo artículo**. Llena el formulario con la columna "Artículo 1" y pulsa
**Guardar artículo**. Repite con los otros dos. Los campos con — no aparecen, porque es un servicio. El costo es obligatorio, pero puede ser `0`:

| Campo | Artículo 1 | Artículo 2 | Artículo 3 |
|---|---|---|---|
| Tipo de artículo\* | Producto | Producto | Servicio |
| Nombre\* | `Martillo de uña 16 oz` | `Cemento gris 42.5 kg` | `Instalación a domicilio` |
| SKU (op.) | `MAR-016` | `CEM-425` | `SRV-INS` |
| Categoría\* | Mercancías | Mercancías | Mantenimiento |
| Código de barras (op.) | `7460000001016` | `7460000001425` | — |
| Unidad de medida\* | Unidad | Paquete | Servicio |
| Descripción (op.) | `Mango de fibra de vidrio` | `Saco para uso general` | `Incluye transporte en la ciudad` |
| Costo de adquisición o estimado (RD$)\* | `350` | `380` | `0` |
| Precio de venta sin ITBIS (RD$)\* | `600` | `520` | `1500` |
| ITBIS\* | Gravado — 18% | Gravado — 18% | Gravado — 18% |
| Controlar existencias | Marcado | Marcado | — |
| Existencia inicial (op.) | `20` | `100` | — |
| Stock mínimo\* | `5` | `30` | — |
| Stock máximo (op.) | `60` | `300` | — |
| Ubicación (op.) | `Pasillo 1, tramo B` | `Patio` | — |
| Proveedor principal (op.) | Distribuidora Ferretera Central SRL | Distribuidora Ferretera Central SRL | (vacío) |
| Estado\* | Activo | Activo | Activo |
| Disponible para ventas | Marcado | Marcado | Marcado |
| Disponible para compras | Marcado | Marcado | Sin marcar |

**Resultado:** en la fila del martillo, pulsa **Ver ficha**. El precio con ITBIS es 708.00, y la pestaña **Historial** muestra la entrada inicial de 20.

**B. Tres con Excel.** En Productos y servicios, pulsa **Importar desde Excel**, luego **Elegir archivo**, elige `4-articulos.xlsx` y pulsa **Importar**. Trae
esto:

| Columna de la plantilla | Fila 2 | Fila 3 | Fila 4 |
|---|---|---|---|
| Nombre\* | Taladro eléctrico 1/2 | Manual de construcción | Café molido 1 lb |
| Código (SKU) (op.) | TAL-012 | LIB-001 | CAF-001 |
| Tipo (op.) | Producto | Producto | Producto |
| Categoría (op.) | Mercancías | Otros | Alimentos y bebidas |
| Precio sin ITBIS\* | 4200 | 500 | 395 |
| Costo sin ITBIS (op.) | 2800 | 300 | 240 |
| ITBIS (op.) | 18% | Exento | 16% |
| Unidad (op.) | Unidad | Unidad | Libra |
| Existencia inicial (op.) | 6 | 10 | 12 |
| Stock mínimo (op.) | 2 | 2 | 5 |
| Stock máximo (op.) | 15 | 20 | 40 |
| Ubicación (op.) | Vitrina | Vitrina | Pasillo 3 |
| Código de barras (op.) | 7460000001012 | 7460000001002 | 7460000001001 |
| Descripción (op.) | 650 W, con maletín | Segunda edición | Tostado oscuro |
| Estado (op.) | Activo | Activo | Activo |

**Resultado:** en Productos y servicios hay seis artículos.

### 4.4 Lo que ya se debía

Son las facturas que estaban pendientes antes de usar SaniGest: lo que te deben los clientes y lo que debes a los proveedores.

**A. Lo que te deben.** En el menú, pulsa **Cuentas por cobrar** y luego **Importar saldos desde Excel**. Pulsa **Elegir archivo**, elige
`5-saldos-por-cobrar.xlsx` y pulsa **Importar**. Trae esto:

| Columna de la plantilla | Fila 2 | Fila 3 |
|---|---|---|
| Cédula o RNC del cliente (según el caso) | 199009029 | 199009126 |
| Cliente (según el caso) | Constructora del Norte SRL | Hotel Costa Azul SRL |
| Número de factura\* | FV-0101 | FV-0098 |
| Fecha de la factura\* | 10/10/2026 | 10/10/2026 |
| Fecha de vencimiento (op.) | 15/11/2026 | 01/11/2026 |
| Saldo pendiente\* | 11800.00 | 8260.00 |
| ITBIS incluido en el saldo (op.) | 1800.00 | 1260.00 |

La cédula o RNC y el nombre sirven para encontrar al cliente: es obligatorio al menos uno de los dos.

**Resultado:** en Cuentas por cobrar hay dos facturas, FV-0101 y FV-0098.

**B. Lo que debes.** En el menú, pulsa **Cuentas por pagar** y luego **Importar saldos desde Excel**. Pulsa **Elegir archivo**, elige
`6-saldos-por-pagar.xlsx` y pulsa **Importar**. Trae esto:

| Columna de la plantilla | Fila 2 |
|---|---|
| Cédula o RNC del proveedor (según el caso) | 199009037 |
| Proveedor (según el caso) | Distribuidora Ferretera Central SRL |
| Tipo (op.) | Compra |
| Número de factura\* | DF-0450 |
| Fecha de la factura\* | 10/10/2026 |
| Fecha de vencimiento (op.) | 20/11/2026 |
| Saldo pendiente\* | 23600.00 |
| ITBIS incluido en el saldo (op.) | 3600.00 |

Igual que antes, es obligatorio al menos uno: la cédula o RNC, o el nombre del proveedor.

**Resultado:** en Cuentas por pagar está DF-0450. Estas facturas no cuentan como ventas ni compras de este mes.

**Comprobación:** en Cuentas por cobrar, sube otra vez `5-saldos-por-cobrar.xlsx`. **Resultado:** las dos filas dicen "Ya existe" y no hay botón para
importar: no se duplican.

## 5. El mes anterior

Todas las fechas son de **noviembre de 2026**: **cambia la fecha en cada formulario, porque viene con la de hoy**. Escríbela antes de elegir la condición
de pago: así, al elegir **Crédito**, el vencimiento sale a 30 días de esa fecha.

Los pasos no van en orden de fecha; hazlos en el orden del manual.

### 5.1 Aporte de la dueña (2 de noviembre)

**Dónde:** en el menú, pulsa **Ingresos y egresos** y luego **+ Nuevo movimiento**.

| Campo | Valor |
|---|---|
| Tipo | Ingreso |
| Fecha\* | `02/11/2026` |
| Categoría\* | Aportación de socios |
| Concepto\* | `Aporte para capital de trabajo` |
| Medio de pago | Transferencia bancaria |
| Cuenta de destino\* | Banco Popular |
| Persona o entidad (op.) | `Rosa Mejía` |
| Referencia bancaria\* | `000502` |
| Importe (RD$)\* | `50000.00` |
| Observaciones (op.) | `Aprobado por los socios` |

Pulsa **Registrar movimiento**. **Resultado:** aparece en la lista como ingreso de RD$50,000.00.

### 5.2 Compra de mercancía a crédito (3 de noviembre)

**Dónde:** en el menú, pulsa **Compras y gastos** y luego **+ Registrar compra o gasto**.

| Campo | Valor |
|---|---|
| Tipo de operación\* | Compra de mercancía o suministros |
| Proveedor\* | Distribuidora Ferretera Central SRL |
| Fecha del documento\* | `03/11/2026` |
| Factura del proveedor (op.) | `DF-0931` |
| Tipo de comprobante\* | Crédito fiscal |
| NCF o e-NCF\* | `B0100000501` |
| Tipo de gasto (DGII)\* | 09 · Compras y gastos del costo de venta (sale solo) |
| Condición de pago\* | Crédito |
| Vencimiento\* | `03/12/2026`. Sale solo, a 30 días |

En **Productos adquiridos** llena el artículo 1. Pulsa **+ Agregar artículo** para tener el 2:

| Artículo | Producto\* | Cantidad\* | Costo unitario (RD$)\* | ITBIS\* |
|---|---|---|---|---|
| 1 | Cemento gris 42.5 kg | `50` | `380` | 18% |
| 2 | Martillo de uña 16 oz | `10` | `350` | 18% |

| Campo | Valor |
|---|---|
| Recepción\* | **Recibida completamente**. Viene en "Pendiente de recepción": cámbiala, o las existencias no subirán |
| Almacén (op.) | `Almacén principal` |
| Observaciones (op.) | `Pedido telefónico` |

Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez.

**Resultado:** total **RD$26,550.00**. En Productos y servicios quedan 150 cementos y 30 martillos.

### 5.3 Factura a crédito, sin rango cargado (8 de noviembre)

**Dónde:** en el menú, pulsa **Facturación** y luego **+ Nueva factura**.

| Campo | Valor |
|---|---|
| Cliente\* | Constructora del Norte SRL |
| Tipo de comprobante\* | Crédito fiscal (se elige solo, por la ficha del cliente) |
| Fecha de emisión\* | `08/11/2026` |
| Condición de pago\* | Crédito |
| Fecha de vencimiento\* | `08/12/2026`. Sale sola, a 30 días |
| Artículo 1: Producto o servicio\* | Cemento gris 42.5 kg |
| Artículo 1: Cantidad\* | `40` |
| Artículo 2: Producto o servicio\* | Instalación a domicilio |
| Artículo 2: Cantidad\* | `1` |
| Tipo de ingreso\* | Por operaciones (no financieros) (sale solo) |
| Observaciones (op.) | `Entregar en la obra de Villa Mella` |

1. Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez. **Resultado:** no se emite: pide cargar el rango B01, porque no hay
   números.
2. Pulsa **Guardar borrador** para no perder lo escrito.
3. Ve a Empresa y equipo → Comprobantes. En **B01 · Crédito fiscal**, pulsa **Cargar rango**. Pon **Desde** `1`, **Hasta** `50`, **Vence** `31/12/2027`, y
   pulsa **Guardar rango**.
4. En el menú, pulsa **Facturación**. En la fila del borrador de Constructora del Norte, pulsa **Ver detalle** y luego **Editar**.
5. Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez. **Resultado:** NCF `B0100000001`, subtotal 22,300.00, ITBIS 4,014.00,
   total **RD$26,314.00**. En Mailpit hay un correo para pagos@delnorte.local.

### 5.4 Alquiler con retenciones (5 de noviembre)

Cuando se paga alquiler a una persona, la ley manda descontarle impuestos y pagarlos a la DGII. Eso es **retener**. Son dos partes: registrar el gasto y
pagarlo.

**A. Registrar el gasto.** En el menú, pulsa **Compras y gastos** y luego **+ Registrar compra o gasto**:

| Campo | Valor |
|---|---|
| Tipo de operación\* | Gasto operativo |
| Proveedor\* | Julia Paredes |
| Fecha del documento\* | `05/11/2026` |
| Factura del proveedor (op.) | `REC-11` |
| Tipo de comprobante\* | Crédito fiscal |
| NCF o e-NCF\* | `B0100000031` |
| Tipo de gasto (DGII)\* | 03 · Arrendamientos. No lo toques: cambia solo al elegir la categoría, más abajo |
| Condición de pago\* | Crédito |
| Vencimiento\* | `05/12/2026`. Sale solo, a 30 días |
| Categoría\* | Alquiler |
| Concepto\* | `Alquiler del local` |
| Importe sin ITBIS (RD$)\* | `20000` |
| ITBIS\* | 18% |
| Qué se compró\* | Servicios |
| Uso del ITBIS\* | Se adelanta completo |
| Observaciones (op.) | `Alquiler de noviembre` |

Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez.

**Resultado:** RD$23,600.00 por pagar.

**B. Pagarlo.** En el menú, pulsa **Cuentas por pagar**. En la fila de Julia Paredes, pulsa **Registrar pago**:

| Campo | Valor |
|---|---|
| Monto\* | `23600` (o pulsa **Saldo completo**) |
| Fecha\* | `05/11/2026` |
| Retener impuestos al proveedor | Marcado. Aparecen los cuatro campos siguientes |
| Retención de ISR (según el caso) | Alquileres |
| Servicios sin ITBIS\* | `20000` (sale solo) |
| Retención de ITBIS (según el caso) | Persona física o informal |
| ITBIS facturado\* | `3600` (sale solo) |
| Método\* | Transferencia |
| Cuenta\* | Banco Popular |
| Referencia\* | `000505` |
| Notas (op.) | `Pago del alquiler de noviembre` |

Al marcar la retención es obligatorio elegir al menos una, la de ISR o la de ITBIS. Aquí van las dos.

Antes de confirmar, mira el resumen: ISR retenido 3,000.00, ITBIS retenido 3,600.00 y "El proveedor recibe" 17,000.00. Pulsa **Registrar pago**.

**Resultado:** para Julia salen del banco **17,000.00** y la deuda queda en 0. Los otros 6,600.00 se le deben a la DGII; se pagan en la etapa 7.

### 5.5 Venta de contado (10 de noviembre)

**Dónde:** en el menú, pulsa **Facturación** y luego **+ Nueva factura**.

| Campo | Valor |
|---|---|
| Cliente\* | Cliente de contado |
| Tipo de comprobante\* | Consumidor final (el único que permite, porque no tiene RNC) |
| Fecha de emisión\* | `10/11/2026` |
| Condición de pago\* | Contado |
| Medio de pago\* | Efectivo |
| Cuenta\* | Caja general |
| Referencia del pago (op.) | `CAJA-1` |
| Artículo 1: Producto o servicio\* | Martillo de uña 16 oz |
| Artículo 1: Cantidad\* | `4` |
| Artículo 2: Producto o servicio\* | Manual de construcción |
| Artículo 2: Cantidad\* | `1` |

Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez. **Resultado:** NCF `B0200000001`, ITBIS 432.00 (el manual es exento), total
**RD$3,332.00**.

### 5.6 Electricidad (12 de noviembre)

**Dónde:** en el menú, pulsa **Compras y gastos** y luego **+ Registrar compra o gasto**.

| Campo | Valor |
|---|---|
| Tipo de operación\* | Gasto operativo |
| Proveedor\* | Energía del Este SRL |
| Fecha del documento\* | `12/11/2026` |
| Factura del proveedor (op.) | `EE-55210` |
| Tipo de comprobante\* | Crédito fiscal |
| NCF o e-NCF\* | `B0100000777` |
| Tipo de gasto (DGII)\* | 02 · Trabajos, suministros y servicios (sale solo) |
| Condición de pago\* | Contado |
| Medio de pago\* | Transferencia |
| Cuenta\* | Banco Popular |
| Referencia del pago\* | `000512` |
| Categoría\* | Electricidad |
| Concepto\* | `Electricidad del mes` |
| Importe sin ITBIS (RD$)\* | `4000` |
| ITBIS\* | **Sin ITBIS** (viene en 18%) |
| Observaciones (op.) | `Medidor 88123` |

Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez.

**Resultado:** RD$4,000.00, pagado.

### 5.7 Cobrar una factura vieja (15 de noviembre)

**Dónde:** en el menú, pulsa **Cuentas por cobrar**. En la fila de `FV-0101`, **Registrar cobro**.

| Campo | Valor |
|---|---|
| Monto\* | `11800.00` |
| Fecha\* | `15/11/2026` |
| Método\* | Transferencia |
| Cuenta\* | Banco Popular |
| Referencia\* | `000515` |
| Notas (op.) | `Avisó por teléfono` |

Pulsa **Registrar cobro**. **Resultado:** recibo `REC-FE-000001` y saldo 0. En la lista ya no sale, salvo que marques **Incluir pagadas**.

### 5.8 Venta con tarjeta (18 de noviembre)

**Dónde:** en el menú, pulsa **Facturación** y luego **+ Nueva factura**.

| Campo | Valor |
|---|---|
| Cliente\* | Ramón Castillo |
| Tipo de comprobante\* | Crédito fiscal |
| Fecha de emisión\* | `18/11/2026` |
| Condición de pago\* | Contado |
| Medio de pago\* | Tarjeta |
| Cuenta\* | Tarjetas por liquidar |
| Referencia del pago (op.) | `4421`, los últimos dígitos de la tarjeta |
| Artículo 1: Producto o servicio\* | Taladro eléctrico 1/2 |
| Artículo 1: Cantidad\* | `2` |
| Observaciones (op.) | `Garantía de un año` |

Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez.

**Resultado:** total **RD$9,912.00**, que queda en Tarjetas por liquidar: el banco aún no lo ha depositado.

### 5.9 El banco deposita lo de la tarjeta (20 de noviembre)

El banco se queda con una comisión de 247.80 y deposita el resto, 9,664.20. Son **dos movimientos**. En el menú, pulsa **Ingresos y egresos** y luego **+
Nuevo movimiento**; llena el primero, pulsa **Registrar movimiento** y repite con el segundo:

| Campo | Movimiento 1: la comisión | Movimiento 2: el depósito |
|---|---|---|
| Tipo | Egreso | Transferencia interna |
| Fecha\* | `20/11/2026` | `20/11/2026` |
| Categoría\* | Comisiones bancarias | — |
| Concepto\* | `Comisión por ventas con tarjeta` | `Liquidación de tarjetas` |
| Medio de pago | Transferencia bancaria | — |
| Cuenta de origen\* | Tarjetas por liquidar | Tarjetas por liquidar |
| Cuenta de destino\* | — | Banco Popular |
| Persona o entidad (op.) | `Banco Popular` | — |
| Referencia bancaria (según el caso) | `000520` | `000520` |
| Importe (RD$)\* | `247.80` | `9664.20` |

La **referencia** es obligatoria en el movimiento 1, porque el medio es una transferencia bancaria. En el 2, una transferencia interna, es opcional.

**Resultado:** pulsa **Cuentas**. Tarjetas por liquidar está en 0.00: ya no queda nada por depositar.

### 5.10 Pagar una deuda vieja (22 de noviembre)

**Dónde:** en el menú, pulsa **Cuentas por pagar**. En la fila de `DF-0450`, **Registrar pago**.

| Campo | Valor |
|---|---|
| Monto\* | `23600.00` |
| Fecha\* | `22/11/2026` |
| Retener impuestos al proveedor | Sin marcar |
| Método\* | Transferencia |
| Cuenta\* | Banco Popular |
| Referencia\* | `000522` |
| Notas (op.) | `Salda la deuda anterior` |

Pulsa **Registrar pago**. **Resultado:** la deuda queda en 0 y desaparece de la lista.

### 5.11 Llevar efectivo al banco (25 de noviembre)

**Dónde:** en el menú, pulsa **Ingresos y egresos** y luego **+ Nuevo movimiento**.

| Campo | Valor |
|---|---|
| Tipo | Transferencia interna |
| Fecha\* | `25/11/2026` |
| Concepto\* | `Depósito de efectivo` |
| Cuenta de origen\* | Caja general |
| Cuenta de destino\* | Banco Popular |
| Referencia bancaria (op.) | `000525` (la usa la conciliación de la etapa 6) |
| Importe (RD$)\* | `5000` |
| Observaciones (op.) | `Depositó Julia Santos` |

Pulsa **Registrar movimiento**. **Resultado:** el dinero cambia de cuenta, pero no cuenta como ingreso ni como egreso.

### 5.12 El cliente paga y te retiene (28 de noviembre)

Constructora del Norte paga la factura de 5.3, pero le descuenta 1,204.20 de ITBIS que entregará a la DGII a tu nombre.

**Dónde:** en el menú, pulsa **Cuentas por cobrar**. En la fila de Constructora del Norte con saldo de 26,314.00, **Registrar cobro**.

| Campo | Valor |
|---|---|
| Monto\* | `26314.00`: el total, no lo que entra al banco |
| Fecha\* | `28/11/2026` |
| El cliente retuvo impuestos | Marcado. Aparecen los dos campos siguientes |
| ISR retenido (según el caso) | `0.00` |
| ITBIS retenido (según el caso) | `1204.20` |
| Método\* | Transferencia |
| Cuenta\* | Banco Popular |
| Referencia\* | `000528` |
| Notas (op.) | `Constancia 2231` |

De los dos importes retenidos, es obligatorio que al menos uno sea mayor que 0.

Antes de confirmar debe decir "Dinero que entra: RD$ 25,109.80". Pulsa **Registrar cobro**. **Resultado:** saldo 0; al banco entran **25,109.80**.

### 5.13 Comprueba antes de seguir

**Las existencias.** En el menú, pulsa **Productos y servicios** y mira la columna **Stock actual**:

| Artículo | Stock actual |
|---|---|
| Martillo de uña 16 oz | 26 |
| Cemento gris 42.5 kg | 110 |
| Taladro eléctrico 1/2 | 4 |
| Manual de construcción | 9 |

**El dinero.** En el menú, pulsa **Ingresos y egresos** y luego **Cuentas**:

| Cuenta | Saldo |
|---|---|
| Banco Popular | RD$ 356,974.00 |
| Caja general | RD$ 8,332.00 |
| Caja chica | RD$ 5,000.00 |
| Tarjetas por liquidar | RD$ 0.00 |

**Si algo no da,** no sigas. Entra en Ingresos y egresos, pon **Desde** `01/11/2026` y **Hasta** `30/11/2026`, y compara cada movimiento con los pasos 5.1
a 5.12. Lo que más falla es una fecha que se quedó en la de hoy, o una cuenta equivocada.

## 6. Banco, reportes y cierre del mes anterior

### 6.1 Conciliar el banco

**Conciliar** es comparar lo que dice el banco con lo que registraste tú, línea por línea, para encontrar lo que falta. El banco te da un **estado de
cuenta**: la lista de lo que entró y salió. Para la prueba ya está hecho: es el archivo `7-estado-de-cuenta.xlsx`.

**A. Elegir la cuenta y el mes**

1. En el menú, pulsa **Ingresos y egresos** y luego **Conciliación bancaria**.
2. En **Cuenta** elige **Banco Popular**. En **Desde** pon `01/11/2026` y en **Hasta**, `30/11/2026`: la página abre en el mes actual.
3. Mira lo que trae `7-estado-de-cuenta.xlsx`. **Débito** es lo que salió del banco y **Crédito**, lo que entró; cada línea lleva uno de los dos:

   | Fecha\* | Descripción\* | Referencia (op.) | Débito (según el caso) | Crédito (según el caso) |
   |---|---|---|---|---|
   | 02/11/2026 | CR APORTE ROSA MEJIA | 000502 | | 50000.00 |
   | 05/11/2026 | DB TRANSFERENCIA JULIA PAREDES | 000505 | 17000.00 | |
   | 12/11/2026 | DB ENERGIA DEL ESTE | 000512 | 4000.00 | |
   | 15/11/2026 | CR CONSTRUCTORA DEL NORTE | 000515 | | 11800.00 |
   | 20/11/2026 | CR LIQUIDACION TARJETAS | 000520 | | 9664.20 |
   | 22/11/2026 | DB DISTRIBUIDORA FERRETERA | 000522 | 23600.00 | |
   | 25/11/2026 | CR DEPOSITO EN EFECTIVO | 000525 | | 5000.00 |
   | 28/11/2026 | CR CONSTRUCTORA DEL NORTE | 000528 | | 25109.80 |
   | 28/11/2026 | DB IMPUESTO 0.15% LEY 288-04 | | 66.90 | |

**B. Subirlo**

1. Pulsa **Importar estado de cuenta** y luego **Elegir archivo**. Elige `7-estado-de-cuenta.xlsx` y pulsa el botón **Importar**.
2. Vuelve a Ingresos y egresos → Conciliación bancaria. Pon otra vez **Banco Popular** y las fechas `01/11/2026` y `30/11/2026`.

**Resultado:** 9 líneas. Ocho dicen "Coincidencia propuesta", porque SaniGest encontró su movimiento. La del impuesto dice "Sin coincidencia". La
**Diferencia** es **−66.90**.

**C. Conciliar**

1. Arriba, pulsa **Conciliar 8 coincidencias**. **Resultado:** queda una sola línea, la del impuesto. El banco lo cobró y tú no lo habías registrado.
2. En esa línea, pulsa **Buscar movimiento**. Se abre "Elegir movimientos". Como no existe, pulsa **Registrar movimiento**.
3. El formulario llega lleno. Cambia solo estos dos campos y no toques el importe, `66.90`:

   | Campo | Valor |
   |---|---|
   | Concepto\* | `Impuesto 0.15 %` |
   | Referencia bancaria\* | `000529` |

4. Pulsa **Registrar movimiento**. **Resultado:** 0 líneas por conciliar y diferencia **0.00**.

**D. Probar a deshacer**

1. En **Estado**, elige **Conciliadas**. En la línea del 02/11/2026, pulsa **Deshacer**.
2. En **Estado**, elige **Por conciliar**. En esa misma línea, pulsa **Conciliar**. **Resultado:** queda como estaba, con diferencia 0.00.
3. Repite el paso 1 de la parte B, con el mismo archivo. **Resultado:** las nueve líneas dicen "Ya existe" y no se agrega ninguna.

### 6.2 Reportes

**Qué son el 606, el 607, el 608 y el IT-1.** Son declaraciones que la empresa presenta cada mes a la DGII, la oficina de impuestos. Los tres primeros son
listas de comprobantes; el IT-1 es la declaración del ITBIS:

| Reporte | Qué declara | Para qué sirve | Ejemplo |
|---|---|---|---|
| **606** | Lo que la empresa **compró y gastó** con comprobante fiscal | Respalda sus gastos y el ITBIS que pagó y puede descontar | Compras 10 taladros a un proveedor |
| **607** | Lo que la empresa **vendió** | Informa sus ventas y el ITBIS que cobró | Le vendes a una constructora con crédito fiscal |
| **608** | Los números de comprobante que **anuló** | Explica por qué esos números no aparecen como ventas | Se dañó un talonario y esos números no se usarán |
| **IT-1** | El **ITBIS del mes**: el cobrado menos el que se puede descontar | Dice cuánto hay que pagar, o el saldo a favor que pasa al mes siguiente | Cobraste 18,000 y puedes descontar 10,000: pagas 8,000 |

- La DGII puede comparar lo que declaras con lo que declaran tus clientes y proveedores: tu venta en el 607 es la compra de tu cliente en su 606.
- **Con factura electrónica**, tus ventas no van en el 607, porque la DGII ya las tiene. Las compras sí van en el 606, y todo cuenta en el IT-1.
- Las facturas de consumo de menos de RD$250,000 no van una por una en el 607: se escriben como totales en la Oficina Virtual.
- Una factura ya emitida no se anula en el 608: se corrige con una nota de crédito, que va en el 607 si no es electrónica.

**A. Comparar las cifras**

1. En el menú, pulsa **Reportes financieros**. Cada reporte es una pestaña.
2. En **Estado de resultados** y en **Flujo de efectivo**, pulsa **Mes anterior**, arriba.
3. En **606**, **607**, **608** e **IT-1**, elige **noviembre de 2026** en **Mes**.
4. Compara cada pestaña con esta tabla:

| Pestaña | Resultado |
|---|---|
| Estado de resultados | Ventas netas 33,600.00 · costo 22,500.00 · utilidad bruta 11,100.00 · gastos operativos 24,000.00 · comisiones 314.70 · utilidad **−13,214.70**. El costo incluye los taladros y el manual, que ya tenías: sale de su ficha |
| Flujo de efectivo | Operación 5,239.10 · aporte 50,000.00 · variación **55,239.10** · de 315,000.00 a **370,239.10** |
| 606 | 3 registros · facturado sin ITBIS 46,500.00 · ITBIS 7,650.00 · retenido: ITBIS 3,600.00 e ISR 3,000.00 |
| 607 | 2 facturas · facturado 30,700.00 · ITBIS 5,526.00 · ITBIS retenido 1,204.20. La de consumo va en el resumen |
| 608 | Vacío |
| IT-1 | ITBIS cobrado 5,958.00 · deducible 7,650.00 · nuevo saldo a favor **2,896.20** · retenido a proveedores 3,600.00 |

La utilidad sale negativa y es correcto: en la prueba se vende poco y se paga un mes completo de alquiler.

**B. Probar los botones**

1. En la pestaña **606**, con **noviembre de 2026**, pulsa **Marcar como presentado**. Deja la fecha de hoy y pulsa **Guardar**. **Resultado:** "Presentado
   el…" y tu nombre. SaniGest solo lo anota: no envía nada a la DGII.
2. Pulsa **Quitar la marca** y, en el cuadro que sale, **Quitar la marca** otra vez. **Resultado:** vuelve a salir sin presentar, y **Historial** guarda
   los dos cambios.
3. Repite el paso 1 para **dejarlo presentado**: la etapa 9.3 lo comprueba.
4. Pulsa **Descargar TXT** en la pestaña **606** y después en la **607**. **Resultado:** dos archivos de texto. Por qué no son de Excel:
   [6.4](#64-archivos-que-se-descargan).
5. En la pestaña **IT-1**, con **noviembre de 2026**, pulsa **Guardar borrador**. **Resultado:** en diciembre, SaniGest pondrá automáticamente ese saldo a
   favor de 2,896.20.
6. En **Estado de resultados**, pulsa **Ejercicio fiscal**. **Resultado:** el período va del 01/07/2026 a hoy, porque en 2.1 elegiste julio como inicio.

**C. Comprobar el dinero.** En Ingresos y egresos → **Cuentas**:

| Cuenta | Saldo |
|---|---|
| Banco Popular | **356,907.10**. Bajó 66.90 por el impuesto que registraste al conciliar |
| Caja general | **8,332.00** |
| Caja chica | 5,000.00 |
| Tarjetas por liquidar | 0.00 |

### 6.3 Cerrar el mes

**Cerrar** un mes impide registrar o cambiar cosas con fecha de ese mes, para que lo que declaraste no se mueva.

1. En el menú, pulsa **Reportes financieros** y luego la pestaña **Cierre de mes**.
2. Pulsa **Cerrar mes**. En **Mes**, elige **noviembre de 2026** y pulsa el botón **Cerrar noviembre de 2026**. **Resultado:** "Libros cerrados hasta el
   30/11/2026".
3. Comprueba que ya no deja registrar. En Ingresos y egresos → **+ Nuevo movimiento**, llena:

   | Campo | Valor |
   |---|---|
   | Tipo | Egreso |
   | Fecha\* | `15/11/2026` |
   | Categoría\* | Otros egresos |
   | Concepto\* | `Prueba de mes cerrado` |
   | Medio de pago | Efectivo |
   | Cuenta de origen\* | Caja chica |
   | Importe (RD$)\* | `100` |

   Pulsa **Registrar movimiento**. **Resultado:** lo rechaza porque el mes está cerrado. Cierra el cuadro sin guardar.
4. Vuelve a Reportes financieros → **Cierre de mes** y pulsa **Reabrir mes**. En **Mes** elige **noviembre de 2026**, en **Motivo** escribe `Prueba de
   reapertura` y pulsa **Reabrir noviembre de 2026**. **Resultado:** noviembre vuelve a admitir cambios.
5. Ciérralo de nuevo, como en el paso 2, y **déjalo cerrado**. **Resultado:** el historial de abajo muestra quién lo cerró y lo reabrió, cuándo y por qué.

### 6.4 Archivos que se descargan

Cada pantalla descarga el formato que hace falta para lo que sigue. Es normal que no todos sean de Excel:

| Qué descargas | Formato | Para qué |
|---|---|---|
| 606, 607 y 608 (**Descargar TXT**) | TXT | Enviarlo a la DGII por la Oficina Virtual |
| Ventas, ingresos y egresos, estado de resultados, flujo de efectivo, antigüedad de cuentas por cobrar y por pagar (**Exportar CSV**) | CSV | Abrirlo en Excel. Las listas admiten hasta 5,000 filas; si hay más, SaniGest lo avisa |
| Plantillas de **Importar desde Excel** y del estado de cuenta | XLSX | Llenarla en Excel y subirla |
| Facturas, notas de crédito, cotizaciones, compras, recibos y cierres de caja (**Imprimir**) | Papel o PDF | Para un PDF, elige **Guardar como PDF** en la ventana de impresión del navegador |

**El TXT de la DGII**

- Es el formato que pide la DGII. Se llama `DGII_F_606_<RNC>_<AAAAMM>.TXT`, con 607 o 608 según el reporte.
- Al abrirlo, la primera línea lleva el formato, el RNC, el mes y la cantidad de registros; debajo va un comprobante por línea, con los datos separados por
  `|`. Está hecho para el sistema de la DGII: para revisar los datos, usa la pantalla del reporte.
- No le cambies el nombre ni lo edites o guardes con Excel: puede dañar el formato y la DGII lo rechazaría. Si hay un error, corrígelo en SaniGest y
  descárgalo otra vez.
- **Descargar TXT** no aparece si el mes no tiene registros listos, si a la empresa le falta el RNC o si tu rol no puede exportar reportes. Un mes sin
  operaciones no lleva archivo: se declara en cero en la Oficina Virtual.
- El 606, el 607 y el 608 se envían a más tardar el día 15 del mes siguiente. Después de enviarlos, usa **Marcar como presentado**.
- Todavía no se ha comprobado con la herramienta de prevalidación de la DGII. Antes del primer envío real, pásalo por ella.

**El IT-1 no descarga un archivo.** SaniGest prepara el borrador y tú copias los valores en el formulario de la Oficina Virtual, a más tardar el día 20.

**Prueba:** abre el TXT del 606 con el Bloc de notas. **Resultado:** la primera línea empieza por `606|`, termina en `|3` y debajo hay 3 líneas. En el 608
de noviembre, que está vacío, no aparece el botón.

## 7. El mes actual, con factura electrónica

Todo con fecha de **hoy**, el día de diciembre en que haces la prueba. Es la que ya traen los formularios: no la cambies.

### 7.1 Pasar a electrónica

**A. Anular los números que no usarás.** Cargaste los comprobantes B01 del 1 al 50. Como la empresa pasa a factura electrónica, los últimos 10 sobran:

1. En el menú, pulsa **Empresa y equipo** y luego la pestaña **Comprobantes**.
2. En la fila **B01 · Crédito fiscal**, pulsa **Anular sin usar** y llena:

   | Campo | Valor |
   |---|---|
   | Desde\* | `41` |
   | Hasta\* | `50` |
   | Tipo de anulación\* | 02 · Errores de impresión (factura preimpresa) |
   | Motivo\* | `Cambio a facturación electrónica` |

3. Pulsa **Anular números**. **Resultado:** más abajo, en "Números anulados", sale B01, 41 a 50. Irán en el 608 de diciembre.

**B. Cambiar a electrónica**

1. En la misma página, pulsa la pestaña **Configuración** y luego **Editar**.
2. Pulsa la sección **Fiscal**. En **Modalidad de facturación**, elige **Electrónica**.
3. Pulsa **Guardar configuración**. **Resultado:** desde ahora los números de las facturas empiezan por E, no por B.

**C. Abrir la caja.** Un **turno de caja** es el tiempo en que un cajero cobra. Empieza contando el efectivo de la gaveta y termina contándolo otra vez:

1. En el menú, pulsa **Caja y cobros** y luego **Abrir caja**.
2. Llena:

   | Campo | Valor |
   |---|---|
   | Efectivo (RD$)\* | `2000` |
   | Duración (horas)\* | `8` |

3. Pulsa **Confirmar**. **Resultado:** "Caja abierta".

Haz las etapas 7.1 a 7.3 **con Rosa y dentro de esas 8 horas**: las ventas en efectivo cuentan en el turno de quien las emite.

### 7.2 Las respuestas de la DGII

Una factura electrónica se envía a la DGII, que contesta si la acepta. Aquí no se envía de verdad: **tú eliges qué contesta** y miras cómo reacciona
SaniGest. Son cinco casos.

**Cómo elegir la respuesta** (lo harás antes de cada caso):

1. En el menú, pulsa **Empresa y equipo** y luego la pestaña **Comprobantes**.
2. Baja hasta el final, a **Ambiente de pruebas de facturación electrónica**.
3. En **Al recibir una factura, la DGII**, elige la respuesta que dice el caso. Se guarda sola: no hay botón.

#### Caso 1. La DGII la acepta

Elige la respuesta **Acepta**. Luego, Facturación → **+ Nueva factura**:

| Campo | Valor |
|---|---|
| Cliente\* | Constructora del Norte SRL |
| Tipo de comprobante\* | Crédito fiscal (sale solo) |
| Fecha de emisión\* | Hoy (la que trae) |
| Condición de pago\* | Crédito |
| Fecha de vencimiento\* | 30 días después de hoy (sale sola) |
| Artículo 1: Producto o servicio\* | Cemento gris 42.5 kg |
| Artículo 1: Cantidad\* | `10` |
| Artículo 2: Producto o servicio\* | Martillo de uña 16 oz |
| Artículo 2: Cantidad\* | `2` |

Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez. Quédate en la página unos segundos: el estado cambia solo.

**Resultado:** número `E310000000001`, total **RD$7,552.00**, estado **Aceptada** y un código QR.

Pulsa **Imprimir**. **Resultado:** la vista previa muestra solo la factura, sin el menú. Ciérrala con **Cancelar**. En Mailpit hay un correo con esta
factura: sale cuando la DGII acepta, no antes.

#### Caso 2. La acepta, pero con observaciones

Elige la respuesta **Acepta con observaciones**. Luego, Facturación → **+ Nueva factura**:

| Campo | Valor |
|---|---|
| Cliente\* | Cliente de contado |
| Tipo de comprobante\* | Consumidor final (sale solo) |
| Fecha de emisión\* | Hoy (la que trae) |
| Condición de pago\* | Contado |
| Medio de pago\* | Efectivo |
| Cuenta\* | Caja general |
| Referencia del pago (op.) | (vacío) |
| Artículo 1: Producto o servicio\* | Taladro eléctrico 1/2 |
| Artículo 1: Cantidad\* | `1` |

Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez.

**Resultado:** número `E320000000001`, total RD$4,956.00, estado **Aceptada con observaciones**, y dice cuáles.

#### Caso 3. La rechaza

Elige la respuesta **Rechaza**. Luego, Facturación → **+ Nueva factura**:

| Campo | Valor |
|---|---|
| Cliente\* | Ramón Castillo |
| Tipo de comprobante\* | Crédito fiscal (sale solo) |
| Fecha de emisión\* | Hoy (la que trae) |
| Condición de pago\* | Crédito |
| Fecha de vencimiento\* | 30 días después de hoy (sale sola) |
| Artículo 1: Producto o servicio\* | Martillo de uña 16 oz |
| Artículo 1: Cantidad\* | `1` |

Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez.

**Resultado:** número `E310000000002`, total RD$708.00, estado **Rechazada**, y dice por qué.

#### Caso 4. Corregir la rechazada y reenviarla

No es una factura nueva: se arregla la del caso 3.

1. Elige la respuesta **Acepta**.
2. En Facturación, busca la factura de Ramón Castillo de RD$708.00 y pulsa **Ver detalle**.
3. Pulsa **Corregir cliente**. Se abre su ficha: en **Teléfono principal**, cambia `829-555-0405` por `829-555-0499` y guarda.
4. Vuelve a esa factura (Facturación → **Ver detalle**), pulsa **Reenviar a la DGII** y, en el cuadro que sale, **Reenviar**.

**Resultado:** a los pocos segundos queda **Aceptada**, con el número nuevo `E310000000003`. Sigue siendo la misma factura: no hay una duplicada.

#### Caso 5. La DGII tarda en contestar

Elige la respuesta **Queda en proceso**. Luego, Facturación → **+ Nueva factura**:

| Campo | Valor |
|---|---|
| Cliente\* | Cliente de contado |
| Tipo de comprobante\* | Consumidor final (sale solo) |
| Fecha de emisión\* | Hoy (la que trae) |
| Condición de pago\* | Contado |
| Medio de pago\* | Efectivo |
| Cuenta\* | Caja general |
| Referencia del pago (op.) | (vacío) |
| Artículo 1: Producto o servicio\* | Martillo de uña 16 oz |
| Artículo 1: Cantidad\* | `2` |

1. Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez. **Resultado:** total RD$1,416.00, estado **En proceso**.
2. Cambia la respuesta a **Acepta** y vuelve a la factura (Facturación → **Ver detalle**). **Resultado:** al rato queda **Aceptada** sola, sin pulsar nada.

**Deja la respuesta en Acepta** para todo lo que sigue.

### 7.3 Caja

**A. Mirar el turno**

1. En el menú, pulsa **Caja y cobros** y luego **Ver turnos**. **Resultado:** la lista de turnos, con el tuyo abierto.
2. Abre el tuyo con el botón de su fila. **Resultado:** en **Ventas de contado en efectivo** están las facturas de los casos 2 y 5: 4,956.00 y 1,416.00.
3. Pulsa **Ir a caja** para volver.

**B. Cobrar con dos medios de pago.** Constructora del Norte paga una parte en efectivo y otra por transferencia:

1. En la lista de facturas pendientes, busca la de Constructora del Norte con saldo de 7,552.00 y pulsa **Cobrar**.
2. Llena el primer medio de pago:

   | Campo | Valor |
   |---|---|
   | Método\* | Efectivo |
   | Cuenta\* | Caja general |
   | Monto recibido (RD$)\* | `4000` |

3. Pulsa **+ Agregar medio** y llena el segundo:

   | Campo | Valor |
   |---|---|
   | Método\* | Transferencia |
   | Cuenta\* | Banco Popular |
   | Monto recibido (RD$)\* | `2000` |
   | Referencia\* | `000601` |

4. En **Observaciones** (op.) escribe `Abono de la obra` y pulsa **Confirmar cobro**. **Resultado:** sale el recibo de caja y el nuevo saldo es
   **1,552.00**.
5. En el recibo, pulsa **Imprimir recibo**. **Resultado:** la vista previa muestra solo el recibo. Ciérrala con **Cancelar**.

**C. Cobrar y dar cambio.** Ramón Castillo debe 708.00 y paga con un billete de 1,000 de prueba:

1. En la fila de Ramón Castillo, pulsa **Cobrar**.
2. Método **Efectivo**, cuenta **Caja general**, monto recibido `1000`. Pulsa **Confirmar cobro**.

**Resultado:** cambio de **292.00**. La factura queda pagada y desaparece de las pendientes.

**D. Cerrar el turno.** El **arqueo** es contar el efectivo y compararlo con lo que SaniGest espera. Primero lo haces mal a propósito:

1. Pulsa **Arqueo y cierre**.
2. En **Efectivo (RD$)** escribe `13072`. **Resultado:** la diferencia es −8.00, porque esperaba 13,080.00, y **Notas del arqueo** pasa a ser obligatoria.
3. Cambia el efectivo a `13080`. **Resultado:** diferencia 0.00.
4. En **Notas del arqueo** (op.) escribe `Sin novedad`. Pulsa **Confirmar** y luego **Confirmar cierre**. **Resultado:** sale el "Cierre de caja".
5. Pulsa **Imprimir cierre** y cierra la vista previa con **Cancelar**.

De dónde salen los 13,080.00:

| Concepto | Importe |
|---|---|
| Efectivo al abrir | 2,000.00 |
| Ventas en efectivo de los casos 2 y 5 (4,956.00 + 1,416.00) | 6,372.00 |
| Cobros en efectivo menos el cambio (4,000.00 + 1,000.00 − 292.00) | 4,708.00 |
| **Total** | **13,080.00** |

**E. Extender un turno** (op.). Hazlo después de la etapa 8, cuando tengas una hora. El botón solo aparece cuando faltan 15 minutos o menos:

1. Pulsa **Abrir caja**, con efectivo `0` y duración `1`, y **Confirmar**.
2. Vuelve a Caja y cobros a los 45 minutos. **Resultado:** un aviso dice que el turno está por vencer.
3. En el aviso, pulsa **Extender turno**. En **Horas adicionales** escribe `1` y pulsa **Extender**. **Resultado:** el turno vence una hora más tarde.
4. Pulsa **Arqueo y cierre**, escribe el efectivo que SaniGest espera (`0` si no hubo ventas), pulsa **Confirmar** y **Confirmar cierre**.

### 7.4 Nota de crédito

Constructora del Norte devuelve un martillo de la factura del caso 1. Una factura emitida no se borra ni se edita: se corrige con una **nota de crédito**,
que le resta.

1. En Facturación, busca la factura de Constructora del Norte de RD$7,552.00 y pulsa **Ver detalle**.
2. Pulsa **Nota de crédito** y llena. En cada producto se escribe cuántos se devuelven:

   | Campo | Valor |
   |---|---|
   | Cemento gris 42.5 kg (según el caso) | (vacío), porque no devolvió ninguno |
   | Martillo de uña 16 oz (según el caso) | `1` |
   | Motivo\* | `Mercancía defectuosa` |
   | La mercancía vuelve al inventario | Marcado |

   Es obligatorio escribir la cantidad de al menos un producto.
3. Pulsa **Emitir nota de crédito**.

**Resultado:** nota `E340000000001` por **RD$708.00**. La deuda del cliente baja de 1,552.00 a **844.00** y hay un martillo más en existencias.

### 7.5 Compras del mes

#### 1. Un pedido que llega en dos entregas

Compras y gastos → **+ Registrar compra o gasto**:

| Campo | Valor |
|---|---|
| Tipo de operación\* | Compra de mercancía o suministros |
| Proveedor\* | Distribuidora Ferretera Central SRL |
| Fecha del documento\* | Hoy (la que trae) |
| Factura del proveedor (op.) | `DF-0960` |
| Tipo de comprobante\* | Crédito fiscal |
| NCF o e-NCF\* | `E310000000901` |
| Tipo de gasto (DGII)\* | 09 · Compras y gastos del costo de venta (sale solo) |
| Condición de pago\* | Crédito |
| Vencimiento\* | 30 días después de hoy (sale solo) |
| Artículo 1: Producto\* | Taladro eléctrico 1/2 |
| Artículo 1: Cantidad\* | `10` |
| Artículo 1: Costo unitario (RD$)\* | `2800` |
| Artículo 1: ITBIS\* | 18% |
| Recepción\* | **Pendiente de recepción** (la que trae) |
| Almacén (op.) | `Almacén principal` |
| Observaciones (op.) | `Llega en dos entregas` |

Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez. **Resultado:** total RD$33,040.00. Las existencias no cambian,
porque todavía no ha llegado nada.

**Llega la primera entrega, 6 taladros:**

1. En la lista de Compras y gastos, busca esa compra y pulsa **Ver detalle**. Pulsa la pestaña **Recepciones** y luego **Registrar recepción**.
2. Deja la **Fecha de recepción** en la de hoy. En **Cantidad recibida de Taladro eléctrico 1/2** escribe `6`. En **Observaciones** (op.), `Una caja llegó
   golpeada`.
3. Pulsa **Registrar recepción**. **Resultado:** la compra dice **Recibida parcialmente** y hay 6 taladros más.

**Llega la segunda, los otros 4:**

1. Pulsa otra vez **Registrar recepción** y escribe `4`.
2. En **Observaciones** (op.) escribe `Completa el pedido` y pulsa **Registrar recepción**. **Resultado:** **Recibida completamente**.

#### 2. Devolverle un taladro al proveedor

Uno salió defectuoso. El proveedor te da una nota de crédito y aquí la registras:

1. En el detalle de esa misma compra, pulsa la pestaña **Notas del proveedor** y luego **Registrar nota del proveedor**.
2. Llena:

   | Campo | Valor |
   |---|---|
   | Tipo de nota\* | Nota de crédito |
   | NCF o e-NCF de la nota\* | `E340000000051` |
   | Fecha de la nota\* | Hoy (la que trae) |
   | Bienes sin ITBIS (RD$) (según el caso) | `2800` |
   | Servicios sin ITBIS (RD$) (según el caso) | `0` |
   | ITBIS (RD$) (op.) | `504` |
   | La nota trae propina legal, selectivo u otros impuestos | Sin marcar |
   | Motivo\* | `Un taladro defectuoso` |
   | Mercancía devuelta al proveedor: Taladro eléctrico 1/2 (op.) | `1` |

   Entre bienes y servicios, es obligatorio que al menos uno sea mayor que 0.
3. Pulsa **Registrar nota**. **Resultado:** lo que le debes por esa compra baja a **29,736.00** y hay un taladro menos.

#### 3. Comprar un activo

Un **activo** es algo que la empresa compra para usarlo, no para venderlo. Compras y gastos → **+ Registrar compra o gasto**:

| Campo | Valor |
|---|---|
| Tipo de operación\* | Adquisición de activos |
| Proveedor\* | Distribuidora Ferretera Central SRL |
| Fecha del documento\* | Hoy (la que trae) |
| Factura del proveedor (op.) | `DF-0961` |
| Tipo de comprobante\* | Crédito fiscal |
| NCF o e-NCF\* | `B0100000502` |
| Tipo de gasto (DGII)\* | 10 · Adquisiciones de activos (sale solo) |
| Condición de pago\* | Contado |
| Medio de pago\* | Transferencia |
| Cuenta\* | Banco Popular |
| Referencia del pago\* | `000602` |
| Artículo 1: Descripción del activo\* | `Estantería metálica` |
| Artículo 1: Cantidad\* | `1` |
| Artículo 1: Costo unitario (RD$)\* | `15000` |
| Artículo 1: ITBIS\* | 18% |
| Categoría del activo\* | Mobiliario |
| Qué se compró\* | Bienes |
| Retener impuestos al proveedor | Sin marcar |
| Observaciones (op.) | `Para el almacén` |

Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez.

**Resultado:** total RD$17,700.00, pagado.

### 7.6 Otros movimientos

Son salidas de dinero que no vienen de una factura. Haz las tres, una por una, con Ingresos y egresos → **+ Nuevo movimiento** y el botón **Registrar
movimiento** al final:

| Campo | Movimiento 1 | Movimiento 2 | Movimiento 3 |
|---|---|---|---|
| Tipo | Egreso | Egreso | Egreso |
| Fecha\* | Hoy (la que trae) | Hoy (la que trae) | Hoy (la que trae) |
| Categoría\* | Otros egresos | Otros egresos | Pago de impuestos |
| Concepto\* | `Botellones de agua` | `Botellones de agua` | `Retenciones del mes anterior` |
| Medio de pago | Efectivo | Efectivo | Transferencia bancaria |
| Cuenta de origen\* | Caja chica | Caja chica | Banco Popular |
| Persona o entidad (op.) | `Agua Clara` | `Agua Clara` | `DGII` |
| Referencia bancaria (según el caso) | `R-18` | (vacío) | `000603` |
| Importe (RD$)\* | `500` | `900` | `6600` |
| Observaciones (op.) | `Dos botellones` | `Registrado por error` | `ISR 3000 e ITBIS 3600` |

La **referencia** solo es obligatoria en el movimiento 3, porque es una transferencia bancaria. En los otros dos, en efectivo, es opcional.

El movimiento 3 le paga a la DGII lo que le retuviste a Julia Paredes en el paso 5.4: 3,000.00 de ISR y 3,600.00 de ITBIS.

**Adjuntar el recibo al movimiento 1:**

1. En la lista, en la fila de RD$500.00, pulsa **Ver detalle** y luego **Adjuntar soporte**.
2. Elige un PDF o una foto que tengas en la computadora, de hasta 5 MB.
3. Pulsa **Descargar**. **Resultado:** baja el mismo archivo.

**Anular el movimiento 2, que fue un error:**

1. En la fila de RD$900.00, pulsa **Ver detalle** y luego **Anular**.
2. En **Motivo** escribe `Registrado dos veces` y pulsa **Anular movimiento**. **Resultado:** sigue en la lista como "Anulado", pero ya no resta del saldo.

## 8. Comprobar el mes actual

Compara diciembre con estas cifras. Hazlo antes de empezar la etapa 9, porque agrega más datos.

**Las existencias.** Productos y servicios, columna **Stock actual**:

| Artículo | Stock actual |
|---|---|
| Martillo de uña 16 oz | 22 |
| Cemento gris 42.5 kg | 100 |
| Taladro eléctrico 1/2 | 12 |
| Manual de construcción | 9 |

**El dinero.** Ingresos y egresos → **Cuentas**:

| Cuenta | Saldo |
|---|---|
| Banco Popular | **334,607.10** |
| Caja general | **19,412.00** |
| Caja chica | **4,500.00** |
| Tarjetas por liquidar | 0.00 |

**Los reportes.** Reportes financieros. En las pestañas **Estado de resultados** y **Flujo de efectivo**, pulsa **Este mes**. En **606**, **607**, **608**
e **IT-1**, elige **diciembre de 2026** en **Mes**:

| Pestaña | Resultado |
|---|---|
| Estado de resultados | Ventas netas 11,800.00 · costo 8,000.00 · utilidad bruta 3,800.00 · otros egresos 500.00 · utilidad **3,300.00** |
| Flujo de efectivo | Operación 5,980.00 · inversión −17,700.00 · variación **−11,720.00** · saldo final **358,519.10** |
| 606 | 3 registros, uno de ellos la nota · facturado 40,200.00 · ITBIS 7,236.00 |
| 607 | Sin filas: los 5 comprobantes son electrónicos y la DGII ya los tiene |
| 608 | B01 del 41 al 50, 10 comprobantes |
| IT-1 | Cobrado 2,124.00 · deducible 7,236.00 · saldo anterior 2,896.20, puesto solo · nuevo saldo a favor **8,008.20** |

El pago de impuestos sale en el flujo de efectivo, porque salió dinero, pero no en el estado de resultados: es una deuda que ya existía, no un gasto nuevo.

## 9. Lo demás

Estos pasos agregan datos: desde aquí, las cifras de la etapa 8 cambian.

### 9.1 Los importes opcionales

Son los campos que casi ninguna operación usa, pero que cambian el total. En todas, la fecha es la de hoy, la que ya trae el formulario.

**Antes de empezar:** en Empresa y equipo → Comprobantes, al final, **Al recibir una factura, la DGII** debe estar en **Acepta**.

#### 1. Factura con descuento, propina y otros impuestos

Facturación → **+ Nueva factura**:

| Campo | Valor |
|---|---|
| Cliente\* | Constructora del Norte SRL |
| Tipo de comprobante\* | Crédito fiscal (sale solo) |
| Condición de pago\* | Contado |
| Medio de pago\* | Transferencia |
| Cuenta\* | Banco Popular |
| Referencia del pago\* | `000701` |
| Artículo 1: Producto o servicio\* | Cemento gris 42.5 kg |
| Artículo 1: Cantidad\* | `5` |
| Artículo 1: Descuento (%) (op.) | `5` |
| Artículo 2: Producto o servicio\* | Café molido 1 lb |
| Artículo 2: Cantidad\* | `2` |
| Tipo de ingreso\* | Otros ingresos |
| La factura cobra propina legal, selectivo u otros impuestos | Marcado. Aparecen los tres campos siguientes |
| Impuesto selectivo (RD$) (op.) | `50` |
| Otros impuestos o tasas (RD$) (op.) | `20` |
| Propina legal (RD$) (op.) | `326` |
| Observaciones (op.) | `Entregar por la puerta de atrás` |

Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez.

**Resultado:** subtotal 3,390.00 · descuento 130.00 · ITBIS 571.00 (el cemento paga 18 % y el café, 16 %) · total **RD$4,227.00**.

#### 2. Factura de teléfono, con impuestos e ITBIS repartido

Compras y gastos → **+ Registrar compra o gasto**:

| Campo | Valor |
|---|---|
| Tipo de operación\* | Gasto operativo |
| Proveedor\* | TeleCaribe SRL |
| Factura del proveedor (op.) | `TC-88120` |
| Tipo de comprobante\* | Crédito fiscal |
| NCF o e-NCF\* | `E310000000333` |
| Tipo de gasto (DGII)\* | 02 · Trabajos, suministros y servicios (sale solo) |
| Condición de pago\* | Contado |
| Medio de pago\* | Transferencia |
| Cuenta\* | Banco Popular |
| Referencia del pago\* | `000702` |
| Categoría\* | Internet y telefonía |
| Concepto\* | `Internet y teléfonos` |
| Importe sin ITBIS (RD$)\* | `3000` |
| ITBIS\* | 18% |
| Qué se compró\* | Servicios |
| La factura trae propina legal, selectivo u otros impuestos | Marcado. Aparecen los tres campos siguientes |
| Impuesto selectivo (RD$) (op.) | `300` |
| Otros impuestos o tasas (RD$) (op.) | `60` |
| Propina legal (RD$) (op.) | `0` |
| Uso del ITBIS\* | Se reparte. Aparecen los dos campos siguientes |
| ITBIS llevado al costo (RD$) (op.) | `140` |
| ITBIS sujeto a proporcionalidad (RD$) (op.) | `200` |
| Retener impuestos al proveedor | Sin marcar |

Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez.

**Resultado:** total **RD$3,900.00**. El 606 de diciembre muestra cada importe en su columna, y el IT-1 calcula cuánto de los 200 se puede descontar.

#### 3. Reparación con materiales, y retención al pagar

Luis Peralta repara un portón: cobra 4,000 por el trabajo y 2,000 por los materiales. Por ser persona física, se le retienen impuestos. Compras y gastos →
**+ Registrar compra o gasto**:

| Campo | Valor |
|---|---|
| Tipo de operación\* | Gasto operativo |
| Proveedor\* | Luis Peralta |
| Factura del proveedor (op.) | `015` |
| Tipo de comprobante\* | Crédito fiscal |
| NCF o e-NCF\* | `B0100000045` |
| Tipo de gasto (DGII)\* | 04 · Gastos de activos fijos |
| Condición de pago\* | Contado |
| Medio de pago\* | Cheque |
| Cuenta\* | Banco Popular |
| Referencia del pago\* | `000703` |
| Categoría\* | Mantenimiento |
| Concepto\* | `Reparación del portón, con materiales` |
| Importe sin ITBIS (RD$)\* | `6000` |
| ITBIS\* | 18% |
| Qué se compró\* | Bienes y servicios. Aparece el campo siguiente |
| Parte de servicios sin ITBIS (RD$)\* | `4000` |
| Retener impuestos al proveedor | Marcado. Aparecen los cuatro campos siguientes |
| Retención de ISR (según el caso) | Servicios técnicos |
| Servicios sin ITBIS\* | `4000` |
| Retención de ITBIS (según el caso) | Persona física o informal |
| ITBIS facturado\* | `1080` |

Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez.

Con la retención marcada, es obligatorio elegir al menos una de las dos, ISR o ITBIS.

**Resultado:** total 7,080.00. Retiene 120.00 de ISR y 1,080.00 de ITBIS; del banco salen **5,880.00**.

#### 4. Compra con descuento

Compras y gastos → **+ Registrar compra o gasto**:

| Campo | Valor |
|---|---|
| Tipo de operación\* | Compra de mercancía o suministros |
| Proveedor\* | Distribuidora Ferretera Central SRL |
| Factura del proveedor (op.) | `DF-0977` |
| Tipo de comprobante\* | Crédito fiscal |
| NCF o e-NCF\* | `B0100000503` |
| Tipo de gasto (DGII)\* | 09 · Compras y gastos del costo de venta (sale solo) |
| Condición de pago\* | Crédito |
| Vencimiento\* | 30 días después de hoy (sale solo) |
| Artículo 1: Producto\* | Martillo de uña 16 oz |
| Artículo 1: Cantidad\* | `20` |
| Artículo 1: Costo unitario (RD$)\* | `350` |
| Artículo 1: Descuento (%) (op.) | `5` |
| Artículo 1: ITBIS\* | 18% |
| Recepción\* | Recibida completamente |

Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez.

**Resultado:** descuento 350.00 · total **RD$7,847.00**.

#### 5. El proveedor te cobra una diferencia

Una **nota de débito** es lo contrario de una de crédito: suma a lo que debes. En Compras y gastos, busca la compra anterior (NCF `B0100000503`), pulsa
**Ver detalle** → pestaña **Notas del proveedor** → **Registrar nota del proveedor**:

| Campo | Valor |
|---|---|
| Tipo de nota\* | Nota de débito |
| NCF o e-NCF de la nota\* | `B0300000012` |
| Fecha de la nota\* | Hoy (la que trae) |
| Bienes sin ITBIS (RD$) (según el caso) | `500` |
| Servicios sin ITBIS (RD$) (según el caso) | `0` |
| ITBIS (RD$) (op.) | `90` |
| Motivo\* | `Diferencia de precio` |

Entre bienes y servicios, es obligatorio que al menos uno sea mayor que 0.

Pulsa **Registrar nota**. **Resultado:** lo que debes por esa compra sube a **8,437.00**.

#### 6. Gasto menor

Es una compra pequeña que documenta la propia empresa, por ejemplo en un colmado. Compras y gastos → **+ Registrar compra o gasto**:

| Campo | Valor |
|---|---|
| Tipo de operación\* | Gasto operativo |
| Proveedor\* | Energía del Este SRL |
| Factura del proveedor (op.) | (vacío) |
| Tipo de comprobante\* | **Gastos menores** |
| NCF o e-NCF\* | `B1300000001` |
| Tipo de gasto (DGII)\* | 02 · Trabajos, suministros y servicios (sale solo) |
| Condición de pago\* | Contado |
| Medio de pago\* | Efectivo |
| Cuenta\* | Caja chica |
| Referencia del pago (op.) | (vacío) |
| Categoría\* | Otros |
| Concepto\* | `Bombillos` |
| Importe sin ITBIS (RD$)\* | `300` |
| ITBIS\* | Sin ITBIS |
| Qué se compró\* | Bienes |

Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez.

**Resultado:** RD$300.00, pagado, que salen de Caja chica.

#### 7. Nota de crédito con dinero devuelto

El cliente del caso 5 devuelve uno de los dos martillos y ya había pagado, así que hay que devolverle dinero:

1. En Facturación, busca la factura de Cliente de contado de RD$1,416.00, la del caso 5 de la [etapa 7.2](#72-las-respuestas-de-la-dgii), y pulsa **Ver
   detalle**.
2. Pulsa **Nota de crédito** y llena:

   | Campo | Valor |
   |---|---|
   | Martillo de uña 16 oz (según el caso) | `1` |
   | Motivo\* | `El cliente cambió de idea` |
   | La mercancía vuelve al inventario | Marcado |
   | Método\* | Efectivo |
   | Cuenta\* | Caja general |
   | Referencia (op.) | `DEV-1` |

   Es obligatorio escribir la cantidad devuelta. Los tres últimos aparecen, en "Devolución del dinero", al escribir la cantidad.
3. Pulsa **Emitir nota de crédito**. **Resultado:** devuelve **RD$708.00**, que aparecen como egreso en Ingresos y egresos. Con un turno de caja abierto,
   también se descuentan de él.

#### 8. Cliente de régimen especial

Algunas empresas, como las de zona franca, compran sin ITBIS. Facturación → **+ Nueva factura**:

| Campo | Valor |
|---|---|
| Cliente\* | Zona Franca Las Palmas SRL |
| Tipo de comprobante\* | Regímenes especiales (sale solo) |
| Condición de pago\* | Contado |
| Medio de pago\* | Transferencia |
| Cuenta\* | Banco Popular |
| Referencia del pago\* | `000704` |
| Artículo 1: Producto o servicio\* | Cemento gris 42.5 kg |
| Artículo 1: Cantidad\* | `10` |
| Artículo 1: ITBIS\* | 0 % (sale solo) |

Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez.

**Resultado:** número `E440000000001`, total **RD$5,200.00**, sin ITBIS. En el IT-1 de diciembre está en la casilla 6 del Anexo A y en la 5 del formulario.

#### 9. Cliente del gobierno

En el paso 2.1 dejaste el comprobante B15 sin marcar. Aquí ves qué pasa:

1. Facturación → **+ Nueva factura**:

   | Campo | Valor |
   |---|---|
   | Cliente\* | Ayuntamiento de Prueba |
   | Condición de pago\* | Crédito |
   | Fecha de vencimiento\* | 30 días después de hoy (sale sola) |
   | Artículo 1: Producto o servicio\* | Instalación a domicilio |
   | Artículo 1: Cantidad\* | `1` |

2. Abre la lista **Tipo de comprobante**. **Resultado:** no ofrece **Gubernamental**. Deja el que esté y pulsa **Guardar borrador**.
3. Ve a Empresa y equipo → Configuración → **Editar** → sección **Fiscal**. En **Comprobantes que emites**, marca **B15** y pulsa **Guardar
   configuración**.
4. En Facturación, busca el borrador de Ayuntamiento de Prueba y pulsa **Ver detalle → Editar**.
5. En **Tipo de comprobante**, elige **Gubernamental**. Pulsa **Emitir factura** y, en el cuadro que sale, **Emitir factura** otra vez. **Resultado:**
   número `E450000000001`, total **RD$1,770.00**.

#### 10. Nota de crédito del proveedor, con sus impuestos

TeleCaribe te devuelve dinero por días sin servicio. Primero escribes un importe demasiado alto, a propósito:

1. En Compras y gastos, busca el gasto de TeleCaribe de RD$3,900.00 y pulsa **Ver detalle**.
2. Pulsa la pestaña **Notas del proveedor** y luego **Registrar nota del proveedor**. Llena:

   | Campo | Valor |
   |---|---|
   | Tipo de nota\* | Nota de crédito |
   | NCF o e-NCF de la nota\* | `E340000000077` |
   | Fecha de la nota\* | Hoy (la que trae) |
   | Bienes sin ITBIS (RD$) (según el caso) | `0` |
   | Servicios sin ITBIS (RD$) (según el caso) | `1000` |
   | ITBIS (RD$) (op.) | `180` |
   | La nota trae propina legal, selectivo u otros impuestos | Marcado |
   | Impuesto selectivo (RD$) (op.) | `301` |
   | Otros impuestos o tasas (RD$) (op.) | `20` |
   | Propina legal (RD$) (op.) | `0` |
   | Motivo\* | `Días sin servicio` |
   | Método\* | Transferencia |
   | Cuenta\* | Banco Popular |
   | Referencia\* | `000705` |

   Entre bienes y servicios, es obligatorio que al menos uno sea mayor que 0.
3. Pulsa **Registrar nota**. **Resultado:** no la registra: dice que solo quedan RD$300.00 de selectivo, que es lo que traía la factura.
4. Cambia **Impuesto selectivo** a `100` y pulsa **Registrar nota**. **Resultado:** total **RD$1,300.00**, que entran al banco. En el 606 de diciembre, la
   nota sale con selectivo 100 y otros 20.

### 9.2 Cotizaciones, avisos y consulta

#### 1. Cotización

Es un precio que le ofreces al cliente antes de vender. No es una factura:

1. En el menú, pulsa **Facturación**, luego **Cotizaciones** y luego **+ Nueva cotización**. Llena:

   | Campo | Valor |
   |---|---|
   | Cliente\* | Constructora del Norte SRL |
   | Válida hasta\* | 15 días después de hoy. Si hoy es 28/12/2026, `12/01/2027` |
   | Artículo 1: Producto o servicio\* | Cemento gris 42.5 kg |
   | Artículo 1: Cantidad\* | `20` |
   | Artículo 1: Descuento (%) (op.) | `5` |
   | Artículo 2: Producto o servicio\* | Instalación a domicilio |
   | Artículo 2: Cantidad\* | `1` |
   | Observaciones (op.) | `Entrega en 3 días` |

2. Pulsa **Guardar cotización**. **Resultado:** `COT-FE-000001`, total RD$13,428.40.
3. Pulsa **Convertir en factura** y luego **Crear borrador**. **Resultado:** se abre un borrador de factura con esos precios. No hace falta emitirlo: sal
   con **Cancelar**.
4. Crea otra cotización: cliente **Ramón Castillo**, la misma fecha en **Válida hasta**, y `1` Taladro eléctrico 1/2. Pulsa **Guardar cotización**.
5. En esa segunda, pulsa **Marcar como rechazada**. **Resultado:** queda rechazada y ya no se puede convertir.
6. Pulsa **Reabrir**. **Resultado:** vuelve a estar disponible. Déjala así: la usa la etapa 10.

#### 2. Factura recurrente

Crea sola un borrador cada mes, para lo que cobras siempre igual:

1. En el menú, pulsa **Facturación**, luego **Recurrentes** y luego **+ Nueva recurrente**. Llena:

   | Campo | Valor |
   |---|---|
   | Cliente\* | Hotel Costa Azul SRL |
   | Frecuencia\* | Mensual |
   | Próxima factura\* | Hoy (el día en que haces la prueba) |
   | Fecha de fin (op.) | Un año después de hoy. Si hoy es 28/12/2026, `28/12/2027` |
   | Condición de pago\* | Crédito |
   | Días para pagar\* | 30 días |
   | Tipo de ingreso\* | Por operaciones (no financieros) |
   | Artículo 1: Producto o servicio\* | Instalación a domicilio |
   | Artículo 1: Cantidad\* | `1` |
   | Artículo 1: Descuento (%) (op.) | `0` |
   | Observaciones (op.) | `Mantenimiento mensual` |

2. Pulsa **Guardar**. Espera un minuto y entra en **Facturación**. **Resultado:** hay un borrador nuevo para Hotel Costa Azul.
3. Vuelve a Facturación → **Recurrentes**, abre la de Hotel Costa Azul con **Ver detalle** y pulsa **Pausar**. **Resultado:** ya no creará más borradores.
4. Pulsa **Reanudar**. **Resultado:** vuelve a estar activa.

#### 3. Recordatorios de pago

**Uno a mano:**

1. En el menú, pulsa **Cuentas por cobrar**. En la fila de `FV-0098`, de Hotel Costa Azul, pulsa **Ver detalle**.
2. Pulsa **Enviar recordatorio**. Marca **Incluir todo lo que tiene vencido** (op.) y pulsa **Enviar**.

**Resultado:** en Mailpit hay un correo para cuentas@costaazul.local. El botón **Enviar recordatorio** queda apagado hasta mañana, para no molestar dos
veces al cliente el mismo día.

**Automáticos:**

1. En la lista de Cuentas por cobrar, pulsa **Recordatorios automáticos**.
2. Marca **El día que vence** y **7 días después**, y pulsa **Guardar**. **Resultado:** desde mañana, SaniGest los envía solo en esos días.

#### 4. Antigüedad de las deudas

Muestra cuánto tiempo lleva vencida cada deuda:

1. En **Cuentas por cobrar**, pulsa **Antigüedad por cliente**. **Resultado:** Hotel Costa Azul sale con un saldo vencido de 8,260.00.
2. En **Cuentas por pagar**, pulsa **Antigüedad por proveedor**. **Resultado:** lo que le debes a Distribuidora Ferretera Central, separado por días.

#### 5. Facturas electrónicas que recibes

Un proveedor también te envía facturas electrónicas. Aquí simulas que llegan:

**A. Aprobar una y registrarla**

1. En el menú, pulsa **Compras y gastos**, luego **Facturas recibidas** y luego **Recibir factura de prueba**.
2. En **La emite**, elige **Distribuidora Ferretera Central SRL**. En **Qué factura**, elige **Material de oficina**. Pulsa **Recibir factura**.
3. En la lista, pulsa **Ver detalle** en la que acaba de llegar. Pulsa **Aprobar** y, en el cuadro que sale, **Aprobar** otra vez. **Resultado:** queda
   **Aprobada**.
4. Pulsa **Registrar compra**. **Resultado:** el formulario llega lleno con los datos de la factura.
5. En **Tipo de operación**, elige **Gasto operativo**, porque el material de oficina no se vende. En **Categoría** elige **Otros** y, si **Concepto** está
   vacío, escribe `Material de oficina`.
6. Si pide medio de pago, elige **Transferencia**, cuenta **Banco Popular** y referencia `000706`. Pulsa **Registrar operación** y, en el cuadro que sale,
   **Registrar operación** otra vez.

**B. Rechazar una**

1. Pulsa otra vez **Recibir factura de prueba**, con los mismos datos, y ábrela con **Ver detalle**.
2. Pulsa **Rechazar**. En **Motivo** escribe `No recibimos la mercancía` y pulsa **Rechazar**. **Resultado:** queda **Rechazada**.

**C. Ver las que traen otros impuestos**

1. Pulsa **Recibir factura de prueba**. En **La emite**, deja **Una empresa que no está registrada**; en **Qué factura**, elige **Restaurante, con propina
   legal**. Pulsa **Recibir factura** y ábrela. **Resultado:** propina 510.00, total **RD$6,528.00**.
2. Repite con **TeleCaribe SRL** e **Internet y teléfono, con selectivo y CDT**. **Resultado:** selectivo 735.00, otros 147.00, total **RD$9,555.00**.
3. En esta última, pulsa **Registrar compra** y, en **Tipo de operación**, elige **Gasto operativo**. **Resultado:** los impuestos ya vienen escritos y el
   total es el mismo de la factura. Sal con **Cancelar**, sin registrarla.

#### 6. Consultar las ventas y descargarlas

1. En el menú, pulsa **Ventas**. En la lista del período, elige **Mes anterior**. **Resultado:** las tres ventas de noviembre.
2. Pulsa **Ver detalle** en la primera. Míralo y vuelve a **Ventas**.
3. Elige otra vez **Mes anterior** y pulsa **Exportar CSV**. **Resultado:** se descarga un archivo que se abre en Excel, con las mismas tres ventas.
4. En el menú, pulsa **Ingresos y egresos**. Pon **Desde** `01/11/2026` y **Hasta** `30/11/2026`, y pulsa **Exportar CSV**. **Resultado:** un archivo con
   los movimientos de noviembre.

#### 7. Dashboard

1. En el menú, pulsa **Dashboard**. Mira las tarjetas **Cuentas por cobrar**, **Stock bajo**, **Alertas** y **Proyección de ventas del mes**. Con tan poca
   historia, las dos últimas pueden no tener nada que mostrar: no es un error.
2. Baja hasta **Análisis por período** y pulsa **Mes anterior**. **Resultado:** 3 ventas por RD$39,558.00 y compras por RD$54,150.00.

#### 8. Asistente

1. Arriba, pulsa el botón del asistente.
2. Pregunta `¿Quién me debe más?` y después `¿Qué productos se venden más?`.

**Resultado:** responde con datos de la empresa. Si el asistente no está encendido en esta computadora, lo dice: no es un error.

### 9.3 El contador de varias empresas

Un contador suele llevar varias empresas. Aquí Luisa Beltré, que ya es la contadora de Suministros Faro Este, recibe también Ferretería La Esperanza.
Suministros Faro Este es la empresa de ejemplo del [anexo](#anexo-una-empresa-con-cuatro-meses-de-datos), y tiene que estar ya llena.

**A. Darle acceso**

1. Con Rosa, en Empresa y equipo → Usuarios, pulsa **+ Invitar usuario**. Escribe `contador@sanigest.local`, elige el rol **Contador** y pulsa **Enviar
   invitación**.
2. En la ventana de incógnito, cierra la sesión que haya. Abre http://localhost:3000, pulsa **Iniciar sesión** y entra con `contador@sanigest.local` y
   `SaniGestDemo2026`.
3. En Mailpit, copia el enlace de la invitación para contador@sanigest.local y pégalo en la ventana de incógnito.
4. Marca **Acepto incorporarme a esta empresa** y pulsa **Aceptar invitación**.
5. Pulsa su nombre arriba a la derecha → **Cerrar sesión**, y vuelve a entrar. **Resultado:** empieza en **Mis clientes**, con las dos empresas y el mes de
   noviembre.

**B. Mirar qué falta por declarar**

| Empresa | Resultado en noviembre de 2026 |
|---|---|
| Ferretería La Esperanza | Mes **Cerrado**, 606 **Presentado**, IT-1 con "A pagar RD$3,600.00" y "Saldo a favor RD$2,896.20" |
| Suministros Faro Este | 606, 607, 608 e IT-1 **Pendiente** o **Vencido**, según si ya pasó la fecha límite |

En **Mes**, elige **octubre de 2026**. **Resultado:** en Faro Este, los cuatro dicen **Presentado**. Vuelve a **noviembre de 2026**.

**C. Trabajar desde la lista**

1. En la fila de Ferretería La Esperanza, columna 607, pulsa **Marcar como presentado**. Deja la fecha de hoy y pulsa **Guardar**. **Resultado:** cambia a
   **Presentado** sin salir de la lista.
2. Con Rosa, en Reportes financieros → **607**, elige **noviembre de 2026**. **Resultado:** también dice que está presentado, y que lo marcó Luisa.
3. Con Luisa, en la fila de Suministros Faro Este, pulsa **Ver 608**. **Resultado:** abre el 608 de esa empresa y de ese mes.
4. Arriba a la derecha, pulsa su nombre y luego **Mis clientes** para volver.

**D. Quitarle el acceso**

1. Con Rosa, en Empresa y equipo → Usuarios, pulsa **Ver detalle** en la fila de Luisa Beltré.
2. Pulsa **Retirar acceso** y, en el cuadro que sale, **Retirar acceso** otra vez.
3. Con Luisa, recarga la página con F5. **Resultado:** ya no ve Ferretería La Esperanza. Como le queda una sola empresa, tampoco sale **Mis clientes**.

## 10. Lo que debe rechazar

Aquí haces cosas mal a propósito. SaniGest **no debe permitirlas**. Si alguna pasa sin avisar, es un error: anota el número. Hazlo todo con Rosa y, al
terminar cada una, sal con **Cancelar** sin guardar.

**1. Vender más de lo que hay**

1. Facturación → **+ Nueva factura**: cliente **Cliente de contado**, condición **Contado**, medio **Efectivo**, cuenta **Caja general**.
2. En **Artículo 1** elige **Martillo de uña 16 oz**, cantidad `1000`, y pulsa **Emitir factura**.

**Resultado:** "Existencias insuficientes", con las que hay disponibles.

**2. Facturar con una fecha futura**

1. En la misma factura, cambia la cantidad a `1` y la **Fecha de emisión** a la de mañana. Pulsa **Emitir factura**.

**Resultado:** "No puede ser posterior a hoy".

**3. Registrar dos veces la misma factura de un proveedor**

1. Compras y gastos → **+ Registrar compra o gasto**. Usa el NCF de la compra del paso 5.2:

   | Campo | Valor |
   |---|---|
   | Tipo de operación\* | Compra de mercancía o suministros |
   | Proveedor\* | Distribuidora Ferretera Central SRL |
   | Tipo de comprobante\* | Crédito fiscal |
   | NCF o e-NCF\* | `B0100000501` |
   | Condición de pago\* | Crédito |
   | Artículo 1: Producto\* | Martillo de uña 16 oz |
   | Artículo 1: Cantidad\* | `1` |

2. Pulsa **Registrar operación** y, en el cuadro que sale, **Registrar operación** otra vez. **Resultado:** "Ya está registrado con este proveedor en
   CMP-000001".

**4. Cobrar más de lo que deben**

1. Cuentas por cobrar → en la fila de `FV-0098`, **Registrar cobro**. En **Monto** escribe `9000`; debe 8,260.00.

**Resultado:** dice que supera el saldo pendiente, y el botón **Registrar cobro** no se puede pulsar.

**5. Acreditar más de lo vendido**

1. En Facturación, abre con **Ver detalle** la factura de Constructora del Norte de RD$7,552.00 y pulsa **Nota de crédito**.
2. En **Martillo de uña 16 oz** escribe `5`, en **Motivo** `Prueba`, y pulsa **Emitir nota de crédito**.

**Resultado:** no la emite. Se vendieron 2 y ya se devolvió 1: solo queda 1 por acreditar.

**6. Editar una factura emitida**

1. Mira los botones de esa misma factura.

**Resultado:** no hay botón **Editar**. Una factura emitida se corrige con una nota de crédito.

**7. Un RNC inventado**

1. Clientes → **+ Nuevo cliente**: tipo **Persona jurídica**, razón social `Prueba SRL`, RNC `123456789`. Pulsa **Guardar cliente**.

**Resultado:** dice que el RNC no es válido.

**8. Repetir un cliente**

1. En el mismo formulario, cambia el RNC a `199009029`, que es el de Constructora del Norte. Pulsa **Guardar cliente**.

**Resultado:** avisa que ya existe un cliente con ese RNC.

**9. Anular un movimiento ya conciliado**

1. Ingresos y egresos: pon **Desde** `02/11/2026` y **Hasta** `02/11/2026`. Sale el aporte de RD$50,000.00.
2. Pulsa **Ver detalle** y luego **Anular**. En **Motivo** escribe `Prueba` y pulsa **Anular movimiento**.

**Resultado:** no lo anula: pide deshacer antes la conciliación, o dice que el mes está cerrado.

**10. Usar números de comprobante anulados**

1. Empresa y equipo → Comprobantes → en la fila **B01 · Crédito fiscal**, **Cargar rango**: Desde `41`, Hasta `60`, Vence `31/12/2027`. Pulsa **Guardar
   rango**.

**Resultado:** dice que esos números están anulados. Los anulaste en el paso 7.1.

**11. Dos personas editan lo mismo a la vez**

1. Facturación → Cotizaciones → abre la de Ramón Castillo con **Ver detalle** y pulsa **Editar**.
2. Copia la dirección de la página y ábrela también en otra pestaña del navegador.
3. En la primera pestaña, escribe `Cambio A` en **Observaciones** y pulsa **Guardar cotización**.
4. En la segunda, escribe `Cambio B` en **Observaciones** y pulsa **Guardar cotización**.

**Resultado:** la segunda avisa que la cotización cambió, y no borra "Cambio A".

**12. Emitir dos veces la misma factura**

1. Facturación → **+ Nueva factura**: Cliente de contado, **Contado**, **Efectivo**, **Caja general**, y `1` Martillo de uña 16 oz.
2. Pulsa **Emitir factura** y, en el cuadro que sale, pulsa **Emitir factura** varias veces seguidas, muy rápido.

**Resultado:** en Facturación hay una sola factura nueva.

## 11. Permisos por rol

Compruebas que cada empleado ve solo lo suyo:

1. En la ventana de incógnito, entra con el correo de la persona y la contraseña `Esperanza2026*`.
2. Compara su menú con la columna de su rol en la tabla.
3. Pulsa su nombre arriba a la derecha y **Cerrar sesión**. Repite con la siguiente persona.

| Rol | Entra con |
|---|---|
| Facturador | `mario.pena@esperanza.local` |
| Cajero | `julia.santos@esperanza.local` |
| Compras | `pablo.reyes@esperanza.local` |
| Contador | `elena.cruz@esperanza.local` |
| Consulta | `ines.mora@esperanza.local` |

**Cómo leer la tabla:** una celda vacía es que ese módulo **no sale** en su menú. **Mira** es que puede entrar y ver, pero no tiene botones para crear ni
cambiar. Las demás palabras dicen qué puede hacer. **✓** es acceso completo a ese módulo.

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

**Cuatro comprobaciones más:**

1. **Con Julia (cajera),** escribe en la barra de direcciones http://localhost:3000/reports/income-statement y pulsa Intro. **Resultado:** "Sin acceso".
2. **Con Elena (contadora),** entra en Reportes financieros → **Cierre de mes**. **Resultado:** no tiene el botón **Reabrir mes**. Ella puede cerrar, pero
   no reabrir.
3. **Con Mario (facturador),** abre cualquier factura emitida con **Ver detalle**. **Resultado:** no tiene el botón **Nota de crédito**.
4. **Con Rosa,** en Empresa y equipo → Usuarios, pulsa **Ver detalle** en la fila de Mario y luego **Cambiar rol**. En **Nuevo rol** elige
   **Administrador** y pulsa **Guardar**. Después, con Mario, recarga la página con F5. **Resultado:** ahora ve todos los módulos. En Empresa y equipo →
   Suscripción no puede pagar: eso es solo del propietario.

## 12. Suscripción y panel de plataforma

### 12.1 Pagar

La empresa está en su prueba gratis. Aquí la pagas, con tarjetas de mentira:

1. Con Rosa, en el menú, pulsa **Empresa y equipo** y luego la pestaña **Suscripción**.
2. Pulsa **Pagar plan Pro**. Elige **Visa terminada en 0002** y pulsa el botón **Pagar**. **Resultado:** "Pago rechazado", por fondos insuficientes. Nada
   cambia.
3. En el mismo cuadro, elige **Visa terminada en 4242** y pulsa **Pagar**. **Resultado:** el plan queda activo, y en Mailpit hay un correo para
   contacto@esperanza.local.
4. Pulsa **Cancelar renovación** y, en el cuadro que sale, **Cancelar renovación** otra vez. **Resultado:** el plan sigue activo hasta que termine el
   periodo, pero no se cobrará otra vez.
5. Pulsa **Reactivar renovación**. **Resultado:** vuelve a renovarse solo.
6. En la tarjeta del plan Básico, pulsa **Cambiar a Básico al renovar**. **Resultado:** sigues en Pro, y el mes que viene pasas a Básico.
7. En la tarjeta del plan Pro, pulsa **Cambiar a Pro al renovar** para dejarlo como estaba.

Para ver cómo vence un plan o cómo falla una renovación sin esperar un mes, sigue [subscriptions.md](subscriptions.md#probar-en-local). Es para quien sabe
usar la terminal.

### 12.2 Panel de SaniGest

Es la vista de quien administra SaniGest, no de una empresa.

**A. Entrar**

1. En la ventana de incógnito, cierra la sesión que haya. Abre http://localhost:3000, pulsa **Iniciar sesión** y entra con `plataforma@sanigest.local` y
   `SaniGestDemo2026`.
2. La primera vez pide configurar la verificación en dos pasos. Instala en tu teléfono Google Authenticator, o una app parecida, y escanea con ella el
   código que sale en la pantalla.
3. Escribe los 6 números que muestra la app y continúa. Las próximas veces, pedirá los números del momento.

**B. Ver una empresa**

1. En el menú, pulsa **Empresas**. Busca Ferretería La Esperanza y pulsa **Ver ficha**.
2. Pide un motivo. En **Motivo** escribe `Prueba del manual` y pulsa **Ver ficha**. **Resultado:** su plan, su consumo y sus pagos. No se ven sus facturas
   ni sus clientes.

**C. Suspenderla y reactivarla**

1. En **Acciones**, pulsa **Suspender empresa**. En **Motivo** escribe `Prueba de suspensión` y pulsa **Suspender**.
2. Con Rosa, en la ventana normal, recarga la página con F5. **Resultado:** un aviso dice que la empresa está suspendida. Puede consultar, pero no
   registrar nada.
3. En el aviso, Rosa pulsa **Contactar a SaniGest**. En **Mensaje** escribe `¿Por qué está suspendida?` y pulsa **Enviar**. **Resultado:** el mensaje llega
   a Mailpit.
4. En el panel, pulsa **Reactivar empresa**. En **Motivo** escribe `Fin de la prueba` y pulsa **Reactivar**.
5. Con Rosa, recarga con F5. **Resultado:** el aviso desaparece y puede trabajar otra vez.

**D. Ver quién hizo qué**

1. En el menú del panel, pulsa **Registro de accesos**. **Resultado:** están la ficha que abriste, la suspensión y la reactivación, con quién, cuándo y el
   motivo.

### 12.3 Al final: entregar la empresa

Rosa le pasa la empresa a Mario. **Hazlo lo último**: después, solo Mario puede devolvérsela.

1. Con Rosa, en Empresa y equipo → **Mi empresa**, baja hasta **Transferir propiedad**.
2. En **Nuevo propietario**, elige a Mario Peña y pulsa **Transferir propiedad**.
3. En el cuadro que sale, pulsa **Transferir propiedad** otra vez. **Resultado:** Mario es el propietario. Rosa queda como administradora: sigue trabajando
   igual, pero ya no controla el plan.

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
| `vendedor@sanigest.local` | Nelson Peralta | Vendedor de mostrador |
| `plataforma@sanigest.local` | Paula Medina | Dueña de SaniGest, sin empresa |

| # | Menú | Qué hacer | Resultado |
|---|---|---|---|
| 1.1 | Dashboard | Cambia el período a un mes terminado | Ventas, compras, ticket promedio, más vendidos y gráfico con datos |
| 1.2 | Dashboard | Mira la proyección y las alertas | Aparecen porque la empresa tiene el plan Pro |
| 1.3 | Facturación | Busca `Duarte` y abre una factura | Número, NCF, cliente con RNC, líneas, ITBIS y total |
| 1.4 | Facturación | **Imprimir** | Vista de impresión solo con la factura, sin menús |
| 1.5 | Ventas | En el período, elige **Mes anterior** | Cambian el total vendido, las operaciones y la lista |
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

Para repetir el manual basta con registrar otra empresa con otro RNC. `docker compose down -v` y `docker compose up -d` borran **todas** las bases locales
y crean los datos de ejemplo de nuevo. Ver [docker.md](docker.md#rehacer-los-datos).
