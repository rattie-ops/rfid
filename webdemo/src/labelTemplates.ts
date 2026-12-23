// Factory label designs: the ZPL of the app's ZplGenerator.kt (300 DPI) with {FIELDS}.
// RFID 5.4 x 3.3 cm and normal 5.7 x 3.2 cm. The web page "Diseños de etiqueta" starts from these (version 1).
export type FactoryTemplate = { id: string; layout: string; size: string; type: string; zpl: string };
export const FACTORY_TEMPLATES: FactoryTemplate[] = [
 {
  "id": "etiqueta_rfid",
  "layout": "ASW",
  "size": "5.4 × 3.3",
  "type": "RFID",
  "zpl": "^XA\n^MMT\n^PW638\n^LL390\n^LS0\n^CI28\n{VELOCIDAD}\n{OSCURIDAD}\n^LH0,0\n^PON\n{BLOQUE_RFID}\n^FO25,16^A0N,34,30^FB310,1,0,L^FH\\^FD{MARCA}^FS\n^FO343,12^A0N,54,50^FB270,1,0,R^FH\\^FD{PRECIO1}^FS\n^FO393,70^A0N,30,28^FB220,1,0,R^FH\\^FD{MONEDA2} {PRECIO2}^FS\n^FO25,62^A0N,26,22^FB360,1,0,L^FH\\^FD{DESCRIPCION}^FS\n^FO25,98^A0N,34,28^FB300,1,0,L^FH\\^FD{CODIGO} {COLOR}^FS\n^FO330,98^A0N,34,28^FB205,1,0,L^FH\\^FDSize {TALLA}^FS\n^FO25,140^A0N,26,22^FB400,1,0,L^FH\\^FD{COLOR_TEXTO}^FS\n^FO549,108^BXN,4,200,0,0,1,_,1^FD{DATAMATRIX}^FS\n^FO549,178^A0N,18,16^FB64,1,0,L^FH\\^FD{FECHA}^FS\n^BY3,2,124\n^FO134,202^BCN,124,N,N,N,A^FD{EAN}^FS\n^FO0,332^A0N,34,28^FB638,1,0,C^FH\\^FD{EAN}^FS\n^PQ1,0,1,Y\n^XZ\n"
 },
 {
  "id": "etiqueta_normal",
  "layout": "ASW",
  "size": "5.7 × 3.2",
  "type": "Normal",
  "zpl": "^XA\n^MMT\n^PW673\n^LL378\n^LS0\n^CI28\n{VELOCIDAD}\n{OSCURIDAD}\n^LH0,0\n^PON\n^FO25,16^A0N,34,30^FB330,1,0,L^FH\\^FD{MARCA}^FS\n^FO378,12^A0N,54,50^FB270,1,0,R^FH\\^FD{PRECIO1}^FS\n^FO428,70^A0N,30,28^FB220,1,0,R^FH\\^FD{MONEDA2} {PRECIO2}^FS\n^FO25,62^A0N,26,22^FB390,1,0,L^FH\\^FD{DESCRIPCION}^FS\n^FO25,98^A0N,34,28^FB320,1,0,L^FH\\^FD{CODIGO} {COLOR}^FS\n^FO360,98^A0N,34,28^FB288,1,0,L^FH\\^FDSize {TALLA}^FS\n^FO25,140^A0N,26,22^FB420,1,0,L^FH\\^FD{COLOR_TEXTO}^FS\n^FO568,142^A0N,18,16^FB80,1,0,R^FH\\^FD{FECHA}^FS\n^BY3,2,124\n^FO152,190^BCN,124,N,N,N,A^FD{EAN}^FS\n^FO0,320^A0N,34,28^FB673,1,0,C^FH\\^FD{EAN}^FS\n^PQ1,0,1,Y\n^XZ\n"
 }
];
