package com.aswgroup.rfidinventory.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.aswgroup.rfidinventory.data.Settings
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import java.io.File
import java.util.Properties

object Downloads {
    /** Saves to the public Downloads/InventarioRFID folder (Android 10+ MediaStore, no storage permission). */
    fun save(ctx: Context, fileName: String, mime: String, bytes: ByteArray): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/InventarioRFID")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("No se pudo crear el archivo en Descargas")
        resolver.openOutputStream(uri)!!.use { it.write(bytes) }
        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    /** Opens the Android share sheet (email, WhatsApp, Drive, ...). */
    fun share(ctx: Context, fileName: String, mime: String, bytes: ByteArray) {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val f = File(dir, fileName).apply { writeBytes(bytes) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Compartir inventario").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

object SmbUploader {
    /** Uploads to \\host\share\[subfolder\]fileName using SMB2/3 (SMB1 disabled). Blocking: call from IO. */
    fun upload(s: Settings, fileName: String, bytes: ByteArray) {
        require(s.smbEnabled) { "Configure la carpeta de red en Ajustes" }
        val props = Properties().apply {
            setProperty("jcifs.smb.client.minVersion", "SMB202")
            setProperty("jcifs.smb.client.maxVersion", "SMB311")
            setProperty("jcifs.smb.client.responseTimeout", "15000")
            setProperty("jcifs.resolveOrder", "DNS")
        }
        val ctx = BaseContext(PropertyConfiguration(props))
            .withCredentials(NtlmPasswordAuthenticator(s.smbDomain, s.smbUser, s.smbPassword))
        val share = s.smbShare.replace('\\', '/').trim('/')
        val host = s.smbHost.removePrefix("\\\\").removePrefix("smb://").trim('/')
        SmbFile("smb://$host/$share/$fileName", ctx).use { f ->
            f.openOutputStream().use { it.write(bytes) }
        }
    }

    fun test(s: Settings) = upload(s, "prueba_conexion_rfid.txt", "OK".toByteArray())
}
