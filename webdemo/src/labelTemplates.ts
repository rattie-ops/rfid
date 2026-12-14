// Factory label designs: the ZPL of the app's ZplGenerator.kt (5.5 x 3.5 cm, 300 DPI) with {FIELDS}.
// One RFID design and one normal design. The web page "Diseños de etiqueta" starts from these (version 1).
export type FactoryTemplate = { id: string; layout: string; size: string; type: string; zpl: string };
export const FACTORY_TEMPLATES: FactoryTemplate[] = [
 {
  "id": "etiqueta_rfid",
  "layout": "ASW",
  "size": "5.5 × 3.5",
  "type": "RFID",
  "zpl": "^XA\n^MMT\n^PW650\n^LL413\n^LS0\n^CI28\n{VELOCIDAD}\n{OSCURIDAD}\n^LH0,0\n^PON\n{BLOQUE_RFID}\n^FO25,22^A0N,34,30^FB330,1,0,L^FH\\^FD{MARCA}^FS\n^FO355,16^A0N,54,50^FB270,1,0,R^FH\\^FD{PRECIO1}^FS\n^FO405,76^A0N,30,28^FB220,1,0,R^FH\\^FD{MONEDA2} {PRECIO2}^FS\n^FO25,70^A0N,26,22^FB370,1,0,L^FH\\^FD{DESCRIPCION}^FS\n^FO25,108^A0N,34,28^FB300,1,0,L^FH\\^FD{CODIGO} {COLOR}^FS\n^FO335,108^A0N,34,28^FB205,1,0,L^FH\\^FDTALLA: {TALLA}^FS\n^FO25,156^A0N,26,22^FB380,1,0,L^FH\\^FD{COLOR_TEXTO}^FS\n^FO545,112^BXN,4,200,0,0,1,_,1^FD{DATAMATRIX}^FS\n^FO545,184^A0N,18,16^FB80,1,0,L^FH\\^FD{FECHA}^FS\n^BY4,2,118\n^FO79,218^BCN,118,N,N,N,A^FD{EAN}^FS\n^FO0,342^A0N,42,40^FB650,1,0,C^FH\\^FD{EAN}^FS\n^PQ1,0,1,Y\n^XZ\n"
 },
 {
  "id": "etiqueta_normal",
  "layout": "ASW",
  "size": "5.5 × 3.5",
  "type": "Normal",
  "zpl": "^XA\n^MMT\n^PW650\n^LL413\n^LS0\n^CI28\n{VELOCIDAD}\n{OSCURIDAD}\n^LH0,0\n^PON\n^FO25,22^A0N,34,30^FB330,1,0,L^FH\\^FD{MARCA}^FS\n^FO355,16^A0N,54,50^FB270,1,0,R^FH\\^FD{PRECIO1}^FS\n^FO405,76^A0N,30,28^FB220,1,0,R^FH\\^FD{MONEDA2} {PRECIO2}^FS\n^FO25,70^A0N,26,22^FB370,1,0,L^FH\\^FD{DESCRIPCION}^FS\n^FO25,108^A0N,34,28^FB300,1,0,L^FH\\^FD{CODIGO} {COLOR}^FS\n^FO335,108^A0N,34,28^FB205,1,0,L^FH\\^FDTALLA: {TALLA}^FS\n^FO25,156^A0N,26,22^FB380,1,0,L^FH\\^FD{COLOR_TEXTO}^FS\n^FO545,150^A0N,18,16^FB80,1,0,L^FH\\^FD{FECHA}^FS\n^BY4,2,118\n^FO79,218^BCN,118,N,N,N,A^FD{EAN}^FS\n^FO0,342^A0N,42,40^FB650,1,0,C^FH\\^FD{EAN}^FS\n^PQ1,0,1,Y\n^XZ\n"
 }
];
