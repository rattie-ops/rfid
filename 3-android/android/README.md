# Inventario RFID — app Android para Zebra TC22 + RFD40

App nativa (Kotlin + Jetpack Compose) que reemplaza a NUEVA-APP-RFID-TC22.

## Qué hace

| Función | Detalle |
| --- | --- |
| **Menú inicial** | Cuadrícula de 6 opciones: Conteos de Inventario, Búsqueda de Artículo, Recibir Mercancía (próximamente), Grabar Etiquetas RFID, Imprimir Etiquetas (próximamente), Configuración. |
| **Conteo** | Gatillo del RFD40 o botón LEER. Únicas, lecturas totales, lecturas/s, sin EAN, lista EAN + cantidad en vivo. Miles de etiquetas sin trabar la pantalla. |
| **EAN correcto** | Decodificador SGTIN-96 según GS1 para prefijos de 6 a 12 dígitos y GTIN-14 de caja (con pruebas unitarias, incluido el vector oficial GS1). |
| **Conteos guardados** | Cada conteo queda en el equipo (Room). Se puede retomar, limpiar o borrar. Nada se pierde si se cierra la app. |
| **Zonas** | Si el conteo viene del servidor, se elige zona (piso, bodega, ubicación) y cada etiqueta queda con su zona. |
| **Exportar** | EAN+QTY, Zona+EAN+QTY o detalle por EPC, en Excel (.xlsx) o CSV. Destinos: Descargas/InventarioRFID, carpeta de red Windows (SMB2/3) o Compartir (correo, WhatsApp, Drive). |
| **Servidor (opcional)** | Muestra las sesiones abiertas del backend, sube las lecturas en lotes de 500 cada 5 s, funciona sin red y sube al volver la conexión. Muestra el avance contra lo esperado. |
| **Buscar artículo** | Modo detector (Zebra tag locate): por EAN (cualquier unidad) o por EPC exacto; número 0-100 + pitido más rápido al acercarse. Se abre tocando un EAN de la lista. |
| **Grabar etiquetas** | Escanee el EAN (imager del TC22 vía DataWedge) → acerque una etiqueta en blanco → Grabar. Toma la etiqueta más cercana, escribe el SGTIN-96 con el siguiente serial (del servidor o local) y verifica. |
| **Ajustes** | Potencia 10-30 dBm, modo de lectura (S1 rápido / S0 releer), servidor, carpeta de red (contraseña cifrada), largo del prefijo GS1, lector simulado. |
| **Conexión al lector** | Prueba USB/eConnex, serial, Bluetooth y todos; prefiere dispositivos "RFD4"; se reconecta solo si se cae; muestra batería. |

## Compilar

1. El SDK de Zebra **2.0.5.297** ya viene incluido: `app/libs/rfidapi3lib-2.0.5.297.aar` (librería integrada, un solo archivo).
2. **Android Studio** (Ladybug o más nuevo, JDK 17): *Open* → carpeta `android/` → Run en el TC22.
   **o GitHub Actions**: suba el proyecto a un repositorio **privado**; el workflow corre las pruebas y deja el APK como artefacto.
3. Pruebas unitarias: `gradle :app:testDebugUnitTest`.

DataWedge: para escanear el EAN en "Grabar etiquetas" o "Buscar", el perfil de DataWedge debe enviar el código como teclado (keystroke) con Enter — es la configuración por defecto (Profile0).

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
ui/       MainActivity, MainViewModel, Screens (Inicio, Conteo, Buscar, Grabar, Ajustes), Beeper
```
