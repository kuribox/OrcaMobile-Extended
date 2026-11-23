# Guía para principiantes — OrcaMobile Extended (Android)

Esta guía asume que la app ya está instalada y el perfil de impresora configurado. Si todavía no lo está, empieza por [Configurar la impresora](#14-configurar-la-impresora-en-2-minutos).

Todos los nombres de botones y ajustes son los que verás **en español**.

---

## 0. Modo asistente — la Vista con un panel guiado (empieza por aquí)

El asistente **no es otra pantalla**: es un panel que se abre encima de la Vista. Todo lo que ves
detrás es la cama de verdad, con tus modelos, así que puedes moverlos con el dedo mientras el panel
te guía. Ocho pasos:

**Paso 1 · Archivos.** Al pulsar **Vista → Archivo → Asistente** aparece el panel, no el selector.
Pulsa **Elegir archivos STL / 3MF** y marca **varias piezas a la vez**; se colocan todas en la cama.
Puedes volver a pulsarlo para añadir más y quitar cualquiera con la **✕** de la lista.

**Paso 2 · La cama.** El panel baja y deja ver la cama real. Arriba puedes **arrastrar** una pieza
para moverla, **girarla con dos dedos** y **pellizcar** para acercar la vista. En el panel:

- **Escalar** — abre el mismo menú de escala de **Herramientas** (barras X / Y / Z). Toca la pieza antes.
- **Organizar** — reparte las piezas sin que se solapen.

**Paso 3 · Impresora.** Lista de perfiles de impresora; el que está en uso va resaltado.

**Paso 4 · Calidad.** La calidad es un **perfil de impresión** completo (altura de capa, velocidades,
temperaturas). Aquí eliges cuál usar; el que está activo va resaltado y al elegir otro se guarda.

**Paso 5 · Ajustes.** Soportes (ninguno / árbol / normales), **borde de adherencia** (ninguno /
automático / exterior), falda (sí / no) y relleno (10 / 25 / 40 %). Estos cuatro se guardan **en el
perfil que elegiste en el paso anterior**, así que no se pierden al cambiar de calidad.

**Paso 6 · Filamento.** Lista de filamentos cargados.

**Paso 7 · Temperatura y velocidad volumétrica.** (aquí está **Terminar sin laminar**) Los dos valores de filamento que más se tocan:
**temperatura de boquilla** (PLA sobre 200–215 °C, PETG 230–240 °C) y **velocidad volumétrica máxima**
(el techo de material fundido por segundo: PLA 12–21 mm³/s, PETG 10–15; 0 quita el límite). Se guardan
en el filamento elegido.

**Paso 8 · Laminar.** Al llegar a este paso **lamina solo**, sin botón: muestra el progreso y al
terminar verás el resultado en 3D detrás del panel, igual que en Vista, con tiempo, gramos, capas y
velocidad media. Los botones son **Enviar**, **Enviar e imprimir**, **Descargar** y **Compartir**, y
cada uno te pregunta G-code o `.gcode.3mf`.

**Salir cuando quieras.** La ✕ de arriba o **Terminar** cierran el panel y **no se pierde nada**: las
piezas siguen en la cama, las respuestas quedan aplicadas en la configuración actual (sin guardar) y
si ya laminaste, el G-code sigue en el visor. Puedes usar el asistente como primer paso y seguir a
mano después.

## 1. El mapa de la pantalla (léelo aunque tengas prisa)

Abajo, fija, está la **barra de navegación** de la app con cinco pestañas:

| Pestaña | Para qué sirve |
| --- | --- |
| **Vista** | La cama 3D: abrir, mover y laminar la pieza |
| **Impresión** | La calidad: altura de capa, relleno, soportes, falda… |
| **Filamento** | Temperaturas y tipo de material |
| **Impresora** | Perfil de la máquina y datos de conexión |
| **Ajustes** | Idioma, tema, etc. |

Dentro de **Vista**, en la parte baja, hay una **segunda barra** con cuatro secciones: **Archivo · Cámara · Barra de herramientas · Laminar**.

Cada sección muestra **una fila de botones que se desplaza en horizontal**. Casi nunca caben todos: si no encuentras un botón, **desliza esa fila con el dedo hacia la izquierda**. Es el motivo número uno de "no me aparece el botón", así que cuando algo no esté, desliza antes de pensar que no existe.

> **Truco**: la fila de botones y la fila de pestañas de ajustes funcionan igual. Si ves un borde cortado a la derecha, hay más.

---

## 2. Abrir un modelo (STL, 3MF, STEP u OBJ)

1. Pestaña **Vista**.
2. Sección **Archivo**.
3. Botón **Abrir modelo** (el primero, icono de carpeta con un `+`).
4. Elige el archivo en el selector de Android.

Consejos:

- **STL**: lo más común; viene sin colores ni unidades, la app lo coloca en la cama.
- **3MF**: puede traer varias piezas, colores y ajustes; si lo preparaste en el escritorio, aquí se abre tal cual.
- Si el archivo no aparece en el selector, comprueba que está en el almacenamiento del teléfono y no sólo en la nube.

---

## 3. Colocar la pieza en la cama

- **Toca la pieza** para seleccionarla (se resalta). Los botones de transformación actúan sobre la pieza seleccionada.
- Sección **Barra de herramientas**. El orden de los botones es: **Platos · Auto Orient. · Organizar modelos · Dividir · Altura de capa · Mover · Rotar · Escalar · Aplanar · Cortar · Grabar · Medir**. Los últimos cinco están **fuera de pantalla**: desliza la fila.
- **Mantén pulsado sobre la pieza** y aparece el menú **Acciones del modelo**, con: Duplicar, Eliminar, Rellenar cama, Centrar en la cama, Auto orientar, Restablecer rotación, Restablecer escala, Apoyar en cara, Seleccionar todo y Eliminar todo.

Rutina rápida para una pieza nueva: **Auto Orient.** → **Organizar modelos** → comprobar que está apoyada en la cama (si flota, **Aplanar** o **Mover** en Z).

---

## 4. Configurar la calidad

1. Pestaña **Impresión**.
2. Arriba, el **nombre del perfil** en un desplegable: tócalo para cambiar de perfil, **Clonar actual** (para no tocar el original) o **Eliminar actual**.
3. Debajo hay una **fila de pestañas de categorías** que también **se desliza**: *Altura de la capa, Ancho de línea, Costura, Paredes y superficies, Relleno, Velocidad, Aceleración, Soportes, Falda, Borde de adherencia…* Son unas cuarenta, así que hay que deslizar.
4. Ajustes que de verdad notas en la impresión:

| Pestaña | Ajuste | Valor típico |
| --- | --- | --- |
| **Altura de la capa** | *Altura de la capa* | 0,2 mm (0,1 detalle / 0,28 rápido) |
| **Relleno** | *Densidad de relleno de baja densidad* | 15 % decorativo, 25–40 % resistente |
| **Ancho de línea** | *Ancho de línea* | déjalo en automático salvo que sepas por qué |
| **Velocidad** | velocidades por tipo de pared | baja la de pared exterior si ves brillos |

1. Para aplicar: botón **Guardar**, abajo a la derecha. El **icono de refresco (↺)** que está a su lado descarta los cambios y vuelve al perfil guardado.

> **Ojo**: los cambios se guardan **en el perfil**. Si cambias de perfil sin pulsar Guardar, se pierden.

---

## 5. Activar soportes

1. Pestaña **Impresión** → pestaña **Soportes** (desliza la fila de categorías hasta encontrarla).
2. Interruptor **Habilitar los soportes**.
3. Ajustes que conviene tocar:
    - **Tipo**: **Árbol (auto)** para figuras y figuras con brazos; **Normal (auto)** para piezas mecánicas.
    - **Estilo**: *Orgánico* deja menos marca; *Árbol Fuerte* aguanta más.
    - **Pendiente máxima**: a partir de qué inclinación se genera soporte (30–45° es lo habitual).
4. **Guardar**.

Prueba de que funciona: al laminar, en **Info impresión** aparece la línea **Soporte** con su tiempo y gramos.

---

## 6. Poner o quitar la falda y el borde de adherencia

Son dos cosas distintas y mucha gente las confunde:

- **Falda**: un hilo suelto alrededor de la pieza, para cebar la boquilla antes de empezar.
- **Borde de adherencia (brim)**: una base ancha **pegada** a la pieza, para que no se despegue.

**Falda** → pestaña **Falda** (desliza):

- *Bucles de la falda*: **0 = sin falda**, 1–2 es lo normal.
- *Altura de falda*, *Protector contra corrientes de aire* (útil con ABS).

**Borde de adherencia** → pestaña **Borde de adherencia** (desliza):

- *Tipo de borde de adherencia*: **Sin borde de adherencia**, **Solo borde de adherencia exterior**, **Exterior e interior**, **Orejas de ratón**, **Automático**.
- *Anchura del borde de adherencia*: 3–5 mm suele bastar.

Regla práctica: pieza alta y estrecha → borde exterior; pieza ancha con buena base → sin borde.

Después de cambiarlo, **Guardar**.

---

## 7. Cambiar el filamento

1. Pestaña **Filamento**.
2. Arriba, el desplegable del **perfil de filamento** (suele haber uno por material de tu perfil de impresora). Cambiar de perfil cambia temperaturas y ventiladores en bloque.
3. Ajustes que se tocan a mano:
    - **Otras capas**: temperatura de la boquilla en el resto de capas.
    - Primera capa: un poco más caliente para que pegue.
    - **Cama**: temperatura de la cama.
    - Prueba de flujo: si salen huecos o sobre-extrusión, ajusta el flujo en lugar de la temperatura.
4. En la pantalla **Impresión** verás además la **barra de filamentos** (cuadros de color numerados) con las ranuras del material; el botón **+** añade una ranura.

> **Aviso honesto**: esta versión no incluye editor de pintura multicolor. Para imprimir varias piezas de distinto color, prepara el 3MF en el escritorio con los colores ya asignados y ábrelo aquí; la app respeta esas asignaciones.

---

## 8. Laminar

1. Pestaña **Vista** → sección **Laminar** (la cuarta; en versiones anteriores al cambio de nombre aparecía como "Cortar").
2. Aparece una hoja con el **progreso**. Al terminar, la pantalla cambia al **visor del G-code** con la pieza en colores.
3. Si no hay nada en la cama, avisa: *"No hay objetos visibles"*.

Laminar no imprime: sólo calcula. Puedes volver a **Archivo** y cambiar cosas, y laminar otra vez.

---

## 9. Ver la información de impresión

Con el laminado hecho, la sección **Laminar** muestra botones nuevos. La fila **se desliza**:

- **Info impresión**: el panel con el desglose. Arriba la **leyenda de color** (mínimo – media – máximo del esquema activo) y debajo la lista de tipos de línea (perímetro, pared exterior, relleno, soportes, falda…) con su **color, tiempo y gramos**. El panel se desplaza en vertical; el botón **Esquema** cambia la vista del modelo a Velocidad, Flujo, Altura de capa, Temperatura, Tiempo de capa, Filamento… y la leyenda se actualiza con los valores de ese esquema.
- **Capas**: navegador para ver capa a capa, con control de rango.
- **Rendimiento**: modo rápido del visor, útil en móviles modestos.

Toca una fila del desglose para cambiar de esquema directamente desde ahí.

---

## 10. Exportar el archivo o compartirlo

En la sección **Laminar**:

- **Exportar** → primero elige **formato**: *Solo G-code (.gcode)* o *Paquete de impresión (.gcode.3mf)*; después eliges la carpeta del teléfono.
- **Compartir** → mismo diálogo de formato y luego el menú de apps (WhatsApp, Drive, Telegram…).

Cuál elegir:

- **.gcode**: cualquier impresora lo lee si lo metes por USB o SD.
- **.gcode.3mf**: el paquete completo (G-code + miniaturas + datos de la placa). Es el que aceptan Flashforge, Bambu Lab y Qidi por wifi, y el que muestra miniatura en la pantalla de la impresora.

---

## 11. Enviar a la impresora

1. Sección **Laminar** → **desliza la fila hasta el final**: **Enviar** y **Enviar e imprimir** son los dos últimos botones.
2. Antes hace falta que el perfil de impresora tenga la **IP** (pestaña **Impresora** → **Print host**, o el botón **Buscar impresoras Flashforge** que la rellena sola).
3. Qué manda según lo que tengas configurado:
    - Con **número de serie + API key**: sube el **`.gcode.3mf`** por HTTP (puerto 8898).
    - Sin código de verificación: sube el **G-code** por el puerto serie TCP 8899, que no pide credenciales (igual que el OrcaSlicer de escritorio).
4. **Enviar e imprimir** lanza la impresión al terminar la subida; **Enviar** sólo deja el archivo en la impresora.

Si no ves estos botones, es que falta la IP en el perfil o que no hay G-code laminado.

---

## 12. Problemas frecuentes

| Síntoma | Qué hacer |
| --- | --- |
| "No me aparece un botón" | Desliza la fila de botones o la de pestañas: casi siempre está más a la derecha |
| No salen **Enviar** / **Enviar e imprimir** | Falta la IP en **Impresora → Print host** |
| "Falta el código de verificación" | Escríbelo en **API key**, o deja el campo vacío y la app usará el puerto 8899 |
| La impresora dice "error de archivo" | Necesitas la versión con el arreglo del empaquetado `.gcode.3mf` |
| Cambios que no se aplican | Falta pulsar **Guardar** en el perfil |
| La pieza flota o atraviesa la cama | **Aplanar** o **Mover** en Z desde **Barra de herramientas** |
| El laminado tarda mucho | Baja la densidad de relleno, sube la altura de capa o activa **Rendimiento** |
| No sé si el soporte se generó | **Info impresión** debe listar la línea **Soporte** con tiempo y gramos |

---

## 13. Glosario rápido

- **Laminar / slice**: convertir el modelo en instrucciones (G-code) que la impresora entiende.
- **Altura de capa**: grosor de cada pasada. Menos altura = más detalle y más tiempo.
- **Relleno (infill)**: estructura interior. No hace falta macizo.
- **Falda (skirt)**: hilo de cebado alrededor, no se pega a la pieza.
- **Borde de adherencia (brim)**: base extra pegada a la pieza para que no se suelte.
- **Soporte**: estructura temporal bajo voladizos; se rompe al acabar.
- **G-code**: el archivo que imprime la máquina.
- **`.gcode.3mf`**: ese mismo G-code dentro de un paquete con miniaturas y datos de la placa.
- **Perfil**: conjunto guardado de ajustes (impresora, filamento, impresión).

---

## 14. Configurar la impresora (en 2 minutos)

1. Pestaña **Impresora**.
2. En **Print Host upload**, elige **Tipo** = `Flashforge` (o el que corresponda).
3. Pulsa **Buscar impresoras Flashforge**: aparece la lista de impresoras de la red; elige la tuya y se rellenan la IP y el número de serie.
4. Si tu impresora muestra un **código de verificación**, escríbelo en **API key**. Si no lo muestra, déjalo vacío: la app usará el puerto 8899, que no lo necesita.
5. Pulsa **Probar conexión**. El subtítulo del botón te dice qué ruta va a usar: `HTTP 8898` o `serie TCP 8899`.
6. **Guardar**.

---

## 15. Laminar desde la PC (servidor local)

El móvil puede servir una página web para trabajar desde el ordenador sin cambiar de pantalla. El
motor sigue siendo el del teléfono: la PC solo manda los archivos y las órdenes.

1. En el móvil: pestaña **Ajustes** → **Servidor local (PC)** (es una entrada propia de la lista).
   Dentro verás el **estado**, el **puerto**, la **dirección del móvil** y la **URL completa con el
   token**. Déjalo conectado al mismo WiFi que la PC.
2. Pulsa **Arrancar servidor** (el botón cambia a **Parar servidor**). Luego:
   - **Compartir dirección** la manda por WhatsApp, Telegram o correo para abrirla en la PC.
   - **Copiar dirección** la deja en el portapapeles.
   - **Cambiar puerto** si el 8080 está ocupado (1024–65535); el servidor se reinicia solo.
   - **Ver registro** muestra qué pasó si algo falla, con el motivo del último fallo.
   Con varias redes, usa la dirección de `wlan0`, que es el WiFi.
3. **Objetos**: suelta los STL en cualquier parte de la ventana (o pulsa **+**). Aparecen en la cama del
   teléfono y en la lista de la izquierda.
4. **Cama**: arrastra una pieza con el ratón para **moverla**; *Mover / Girar / Escalar* cambian el
   manipulador (teclas M, R y S). En la barra están *Orientar*, *Centrar*, *Dividir* y *Cortar*, y con el
   botón derecho sale el mismo menú más **Eliminar**. La tecla **Supr** también borra la pieza
   seleccionada. La web y el móvil tienen **cada uno su propia cama**: lo que hagas en uno no cambia el otro por sí solo.
   Para pasar cosas, usa **Enviar al móvil** (arriba en la web; el móvil te pregunta si reemplaza su
   cama y toma tus ajustes) o, en el móvil, el botón **Enviar a la web** del menú **Archivo** (solo aparece si hay una pestaña
   web abierta; la web te pregunta si la carga). Si pulsas F5 no
   pierdes nada: la cama se guarda en el móvil y la página recuerda tu selección y tu cámara.
5. **Ajustes**: elige impresora, calidad y filamento, y toca lo que quieras cambiar. Estos cambios
   valen para lo que lamina el servidor; **no** modifican los perfiles guardados en la app.
6. **Laminar** → espera la barra de progreso → verás tiempo, gramos, capas y el `sha256`. Desde ahí
   puedes **descargar** el `.gcode` o el `.3mf`, o **enviar** a la impresora.
7. **G-code**: vista por capas del último laminado.

Cosas prácticas:

- El servidor se apaga solo a los 30 minutos sin uso, y también al cerrar la app desde las recientes.
- Si cambias de token en el móvil, vuelve a copiar la dirección: la anterior deja de valer.
- Si algo va mal, la pestaña **Registro** muestra lo que pasó, incluida la última caída del motor.
- Solo para tu red de casa. No lo abras a internet.
