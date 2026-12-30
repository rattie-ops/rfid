package com.aswgroup.rfidinventory.print

import com.aswgroup.rfidinventory.reader.Sgtin96
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintTest {
    // Values from ZPL_4_EJEMPLOS_ACTUALIZADOS.txt (old app, label validated on the printer).
    private val ean = "8720117139326"
    private val epc = Sgtin96.encode(ean, 7, 123456789L, filter = 1)

    private fun item(rfid: Boolean, qty: Int, ean: String = this.ean) = PriceItem(
        brand_descr = "TOMMY HILFIGER", arktx = "WCC BLEECKER ESSENTI DESERT SK", satnr = "MW0MW23485DW5",
        attribute2 = "DW5", size1 = "36 32", konwa = "$", kbetr2 = "69.990", ean = ean, qty = qty, rfid = rfid,
        fecha = "2026-07-01T00:00:00",
    )

    private fun setup(rfidIp: String = "10.0.0.2", normalIp: String = "10.0.0.3") = PrintSetup(
        normal = PrinterVisualConfig.normalDefault(normalIp),
        rfid = PrinterVisualConfig.rfidDefault(rfidIp),
        autoCalibrateRfid = true,
    )

    /** Records every call; RFID verification fails on the Nth label when failAt is set. */
    private class FakePort(val failAt: Int = -1) : PrinterPort {
        val log = mutableListOf<String>()
        var rfidCount = 0
        override fun send(ip: String, zpl: String): PrinterSendResult { log += "N:$ip"; return PrinterSendResult(true) }
        override fun sendRfidAndVerify(ip: String, zpl: String): RfidPrintVerification {
            log += "R:$ip:" + Regex("\\^RFW,E\\^FD([^^]*)").find(zpl)?.groupValues?.get(1)
            rfidCount++
            return if (rfidCount == failAt) RfidPrintVerification(true, rfidStatus = "RFID VOID", error = "RFID: VOID")
            else RfidPrintVerification(true, rfidStatus = "RFID OK")
        }
        override fun clearQueue(ip: String): PrinterSendResult { log += "JA:$ip"; return PrinterSendResult(true) }
        override fun calibrate(ip: String): RfidCalibrationResult { log += "CAL:$ip"; return RfidCalibrationResult(true, true, "F0") }
    }

    @Test fun rfidBlockMatchesOldAppWithSevenDigitPrefix() {
        val block = ZplGenerator.rfidWriteFromEpc(epc)
        assertTrue(block.contains("^RS8,,,3,N"))
        assertTrue(block.contains("^RB96,8,3,3,24,20,38^FS"))
        assertTrue(block.contains("^RFW,E^FD48,1,5,8720117,013932,123456789^FS"))
    }

    @Test fun rfidBlockUsesTheEpcPartition() {
        val e9 = Sgtin96.encode(ean, 9, 42L)
        val block = ZplGenerator.rfidWriteFromEpc(e9, "F5")
        assertTrue(block.contains("^RS8,F5,,3,N"))
        assertTrue(block.contains("^RB96,8,3,3,30,14,38^FS"))
        assertTrue(block.contains("^RFW,E^FD48,1,3,872011713,0932,42^FS"))
    }

    @Test fun rfidLabelHasExampleContent() {
        val zpl = ZplGenerator.generarZplRfid(item(false, 1), PrinterVisualConfig.rfidDefault("x"), epc)
        assertTrue(zpl.startsWith("^XA"))
        assertTrue(zpl.contains("^PW750") && zpl.contains("^LL390"))   // print width 750, label 5.4 × 3.3 cm
        assertFalse(zpl.contains("^LS"))
        assertTrue(zpl.contains("^RFW,E^FD48,1,5,8720117,013932,123456789^FS"))
        assertTrue(zpl.contains("^BXN,4,200,0,0,1,_,1^FD383732303131373133393332^FS"))   // DataMatrix = ASCII of 12 EAN digits
        assertTrue(zpl.contains("^FD8720117139326^FS"))
        assertTrue(zpl.contains("^FD0726^FS"))                       // MMYY from <fecha>
        assertTrue(zpl.contains("^FDTOMMY HILFIGER^FS"))
        assertTrue(zpl.contains("^FDMW0MW23485DW5 DW5^FS"))
        assertTrue(zpl.contains("^FDSize 36 32^FS"))
    }

    @Test fun normalLabelHasNoRfidBlock() {
        val zpl = ZplGenerator.generarZplNormal(item(true, 1), PrinterVisualConfig.normalDefault("x"))
        assertTrue(zpl.contains("^PW750") && zpl.contains("^LL378"))   // print width 750, label 5.7 × 3.2 cm
        assertFalse(zpl.contains("^LS"))   // the printer's Left Position must not be reset
        assertTrue(zpl.contains("^BY3,2,124"))
        assertFalse(zpl.contains("^RFW"))
        assertFalse(zpl.contains("^BX"))
        assertTrue(zpl.contains("^FD8720117139326^FS"))
    }

    @Test fun barcodeIsCenteredAndInsideTheLabel() {
        for (dpi in PrintDpiOption.entries) {
            val c = PrinterVisualConfig.normalDefault("x").copy(dpi = dpi)
            val zpl = ZplGenerator.generarZplNormal(item(true, 1), c)
            val module = Regex("\\^BY(\\d+)").find(zpl)!!.groupValues[1].toInt()
            val x = Regex("\\^FO(\\d+),\\d+\\^BCN").find(zpl)!!.groupValues[1].toInt()
            val width = ZplGenerator.code128Modules("8720117139326") * module
            assertTrue("$dpi barcode fits", x > 0 && x + width < c.labelWidthDots)
            // every field origin inside the label
            Regex("\\^FO(\\d+),(\\d+)").findAll(zpl).forEach { m ->
                assertTrue(m.groupValues[1].toInt() < c.labelWidthDots && m.groupValues[2].toInt() < c.labelLengthDots)
            }
        }
        assertEquals(673, PrinterVisualConfig.normalDefault().labelWidthDots)
        assertEquals(378, PrinterVisualConfig.normalDefault().labelLengthDots)
        assertEquals(456, PrinterVisualConfig.normalDefault().copy(dpi = PrintDpiOption.DPI_203).labelWidthDots)
    }

    @Test fun secondPriceOnlyWhenSapSendsIt() {
        val one = ZplGenerator.generarZplNormal(item(true, 1), PrinterVisualConfig.normalDefault("x"))
        val two = ZplGenerator.generarZplNormal(item(true, 1).copy(waerk = "USD", kbetr = "59.99"), PrinterVisualConfig.normalDefault("x"))
        assertFalse(one.contains("USD"))
        assertTrue(two.contains("^FDUSD 59.99^FS"))
    }

    @Test fun parsesCpiXml() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <ns0:MT_LPN xmlns:ns0="urn:asw">
              <PRICE><matnr>A1</matnr><Ean>8720117139326</Ean><Qty>2.000</Qty><RFID></RFID>
                <kbetr2>1,
                300.00</kbetr2><color_text>NEGRO</color_text><fecha>2026-07-01</fecha><size1>M</size1></PRICE>
              <PRICE><matnr>A2</matnr><Ean>720117139326</Ean><Qty>1</Qty><RFID>X</RFID></PRICE>
              <PRICE><matnr>A3</matnr><Ean>ABC</Ean><Qty>1</Qty></PRICE>
            </ns0:MT_LPN>"""
        val list = LpnClient.parse(xml)
        assertEquals(3, list.size)
        assertEquals(2, list[0].qty)
        assertTrue(list[0].needsRfidLabel)
        assertEquals("1,300.00", list[0].kbetr2)
        assertEquals("M", list[0].item_size)
        assertFalse(list[1].needsRfidLabel)
        assertNull(list[1].color_text)                           // no leak from the previous <PRICE>
        assertNull(list[1].fecha)
        assertTrue(list[2].eanHadNonDigits)
        assertNull(list[2].ean)
    }

    @Test fun validateRejectsBadLists() {
        assertNotNull(LabelPrintJob.validate(emptyList()))
        assertNotNull(LabelPrintJob.validate(listOf(item(false, 1, ean = "8720117139327"))))  // bad check digit for RFID
        assertNotNull(LabelPrintJob.validate(listOf(PriceItem(qty = 1, rfid = true, eanHadNonDigits = true))))
        assertNull(LabelPrintJob.validate(listOf(item(false, 1), item(true, 2))))
        assertNull(LabelPrintJob.validate(listOf(item(false, 1, ean = "12345678905"))))       // 0012345678905 with zeros stripped
    }

    @Test fun randomEpcsAreUniqueAndDecode() {
        val used = HashSet<Long>()
        val list = LabelPrintJob.randomEpcs("08720117139326", 7, 50, used)
        assertEquals(50, list.toSet().size)
        list.forEach {
            val d = Sgtin96.decode(it)!!
            assertEquals("08720117139326", d.gtin14)
            assertEquals(1, d.filter)
            assertTrue(d.serial > 0)
        }
    }

    @Test fun printsRfidFirstThenNormalWithTheGivenEpcs() {
        val items = listOf(item(true, 2), item(false, 2))
        val epcs = listOf(Sgtin96.encode(ean, 7, 11L), Sgtin96.encode(ean, 7, 12L))
        val port = FakePort()
        val r = LabelPrintJob("LPN1", items, setup(), port, { i -> if (i == 1) epcs else emptyList() }).run()
        assertTrue(r.message, r.ok)
        assertEquals(
            listOf("JA:10.0.0.2", "CAL:10.0.0.2", "R:10.0.0.2:48,1,5,8720117,013932,11", "R:10.0.0.2:48,1,5,8720117,013932,12", "N:10.0.0.3", "N:10.0.0.3"),
            port.log,
        )
        assertEquals(epcs, r.entries.filter { it.printerType == "RFID" }.map { it.epc })
        assertTrue(LabelPrintJob.logText(r).contains("RFID confirmadas: 2"))
    }

    @Test fun rfidFailureStopsAndSkipsNormalLabels() {
        val items = listOf(item(false, 3), item(true, 2))
        val port = FakePort(failAt = 2)
        val r = LabelPrintJob("LPN2", items, setup(), port, { i -> LabelPrintJob.randomEpcs("08720117139326", 7, items[i].qty, HashSet()) }).run()
        assertFalse(r.ok)
        assertEquals(2, port.rfidCount)
        assertTrue(port.log.none { it.startsWith("N:") })
        assertTrue(r.message.contains("detenido"))
    }

    @Test fun missingRfidIpPrintsNothing() {
        val port = FakePort()
        val r = LabelPrintJob("L", listOf(item(false, 1), item(true, 1)), setup(rfidIp = ""), port, { listOf(epc) }).run()
        assertFalse(r.ok)
        assertTrue(port.log.isEmpty())
    }

    @Test fun cancelStopsTheBatch() {
        var n = 0
        val port = FakePort()
        val r = LabelPrintJob("L", listOf(item(false, 5)), setup(), port,
            { LabelPrintJob.randomEpcs("08720117139326", 7, 5, HashSet()) }, cancelled = { n++ >= 2 }).run()
        assertFalse(r.ok)
        assertEquals(2, port.rfidCount)
    }
}