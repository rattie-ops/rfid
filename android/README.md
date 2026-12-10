# Inventario RFID — app Android para Zebra TC22 + RFD40

App nativa (Kotlin + Jetpack Compose) que reemplaza a NUEVA-APP-RFID-TC22.

## Qué hace

| Función | Detalle |
| --- | --- |
| **Menú inicial** | 7 opciones: Conteo Inventario, Identificar RFID, Búsqueda de Artículo, Recibir Mercancía (próximamente), Grabar Etiquetas RFID, Imprimir Etiquetas, Configuración. El tamaño de los cuadros se ajusta a la pantalla (TC21 de 5" y TC22 de 6"). |
| **Conteo Inventario** | Tienda elegida en Configuración. Botón **Sync** (arriba a la derecha): sube lo leído y baja del servidor el inventario esperado de la tienda (Retail Pro, Oracle WMS o el CSV cargado en la web) con su categoría. Muestra cada categoría con leídas / esperadas y %, que se llenan mientras se lee; más las no esperadas y sin EAN. **Terminar** sube todo y cierra el conteo en el servidor (sale en el Historial de conteos de la web). Si se sale de la pantalla, el conteo se retoma. |
| **Identificar RFID** | (antes "Conteos de Inventario") Lee los artículos para identificar los que traen RFID de fábrica: EAN + cantidad, lista de UID y exportar. |
| **Lectura (Identificar RFID)** | Gatillo del RFD40 o botón LEER. Únicas, lecturas totales, lecturas/s, sin EAN, lista EAN + cantidad en vivo. Miles de etiquetas sin trabar la pantalla. |
| **EAN correcto** | Decodificador SGTIN-96 según GS1 para prefijos de 6 a 12 dígitos y GTIN-14 de caja (con pruebas unitarias, incluido el vector oficial GS1). |
| **Conteos guardados** | Cada conteo queda en el equipo (Room). Se puede retomar, limpiar o borrar. Nada se pierde si se cierra la app. |
| **Zonas** | Si el conteo viene del servidor, se elige zona (piso, bodega, ubicación) y cada etiqueta queda con su zona. |
| **Exportar** | EAN+QTY, Zona+EAN+QTY o detalle por EPC, en Excel (.xlsx) o CSV. Destinos: Descargas/InventarioRFID, carpeta de red Windows (SMB2/3) o Compartir (correo, WhatsApp, Drive). |
| **Servidor (opcional)** | Muestra las sesiones abiertas del backend, sube las lecturas en lotes de 500 cada 5 s, funciona sin red y sube al volver la conexión. Muestra el avance contra lo esperado. |
| **Buscar artículo** | Modo detector (Zebra tag locate): por EAN (cualquier unidad) o por EPC exacto; número 0-100 + pitido más rápido al acercarse. Se abre tocando un EAN de la lista. Toda la pantalla hace scroll y el teclado se oculta al buscar, así la lista de UID encontrados siempre se ve. |
| **Grabar etiquetas** | Escanee el EAN (imager del TC22 vía DataWedge) → acerque una etiqueta en blanco → Grabar. Toma la etiqueta más cercana, escribe el SGTIN-96 con el siguiente serial (del servidor o local) y verifica. |
| **Imprimir etiquetas** | Reemplaza al app viejo RFIDPrinterApp ("Impresión RFID - Bodega"). Escanee el LPN → SAP devuelve los artículos. Si el campo RFID viene vacío, la etiqueta sale en la **impresora RFID** y graba un EPC nuevo; si viene con X (RFID de fábrica), sale solo la etiqueta de precio en la **impresora normal**. Primero todas las RFID, después las normales; cada RFID se confirma con la impresora ("RFID OK") y si una falla se detiene sin imprimir las normales. Mismos diseños (Chile/Panamá, 5.5×3.5, 4.5×2.5, Avery, simple/doble). Registro de cada LPN en Descargas/InventarioRFID. |
| **Ajustes** | Tienda (lista del servidor), potencia 10-30 dBm, modo de lectura (S1 rápido / S0 releer), servidor, carpeta de red (contraseña cifrada), largo del prefijo GS1, lector simulado. |
| **Conexión al lector** | Prueba USB/eConnex, serial, Bluetooth y todos; prefiere dispositivos "RFD4"; se reconecta solo si se cae; muestra batería. |

## Compilar

1. El SDK de Zebra **2.0.5.297** ya viene incluido: `app/libs/rfidapi3lib-2.0.5.297.aar` (librería integrada, un solo archivo).
2. **Android Studio** (Ladybug o más nuevo, JDK 17): *Open* → carpeta `android/` → Run en el TC22.
   **o GitHub Actions**: suba el proyecto a un repositorio **privado**; el workflow corre las pruebas y deja el APK como artefacto.
3. Pruebas unitarias: `gradle :app:testDebugUnitTest`.

DataWedge: para escanear el EAN en "Grabar etiquetas" o "Buscar", o el LPN en "Imprimir etiquetas", el perfil de DataWedge debe enviar el código como teclado (keystroke) con Enter — es la configuración por defecto (Profile0).

## Verificación contra el SDK

Todas las llamadas al SDK de Zebra de `reader/ZebraRfidReader.kt` (conexión por cada transporte, gatillo, potencia,
sesión S0/S1, lectura, batería, búsqueda `TagLocationing.Perform`, grabación `TagAccess.writeWait`) se verificaron
contra las clases de `rfidapi3lib-2.0.5.297.aar`. La app no se ha compilado todavía (no había SDK de Android en el
entorno donde se escribió); la lógica de EAN y exportación tiene pruebas unitarias.

## Estructura

```
reader/   RfidReader (interfaz), ZebraRfidReader, SimulatedReader, Sgtin96
data/     LocalDb (Room), CountRepository (deduplicación en memoria), SyncService, Api (Retrofit), Settings (cifrado)
export/   Exports (EAN/QTY, CSV, XLSX sin librerías), Destinations (Descargas, compartir, SMB)
print/    LpnClient + LpnXml (servicio SAP), ZplLabels (diseños), LabelPrintJob (regla de 2 impresoras), PrinterUtils (9100, RFID OK)
inventory/ Inventory (avance por categoría, guardar/retomar el esperado)
ui/       MainActivity, MainViewModel, Menu, Screens (Identificar, Lectura, Buscar, Grabar, Ajustes), InventoryScreen (Conteo Inventario, Tienda), PrintScreens (Imprimir), Beeper
```

## Imprimir etiquetas — configuración

Configuración → Impresión de etiquetas:

1. **Servicio LPN**: URL de SAP Integration Suite (viene puesta), usuario y clave (se guardan cifrados; ya no van dentro del código).
2. **Diseño**: Chile o Panamá.
3. **Impresora RFID** y **impresora normal**: IP (puerto 9100), tamaño, DPI, velocidad, oscuridad, mover horizontal/vertical, escala. Botones *Probar conexión* y *Calibrar RFID*.

Seriales RFID: con servidor configurado se piden al servidor (`/api/encode/next`, nunca se repiten); sin servidor se usan seriales al azar de 38 bits, igual que el app viejo. La impresora graba exactamente el EPC que queda en el registro (`^RFW,E` con los mismos comandos del app viejo; con prefijo de 7 dígitos es idéntico byte a byte).

Pruebas: `print/PrintTest.kt` (lectura del XML, regla de impresoras, orden, parada ante error, bloque RFID igual al del app viejo). Los 36 formatos de etiqueta (3 tamaños × 2 diseños × 2 DPI × normal/doble/RFID) se compararon contra el generador viejo: salen idénticos.
