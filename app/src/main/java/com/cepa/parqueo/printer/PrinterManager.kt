package com.cepa.parqueo.printer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.widget.Toast
import com.cepa.parqueo.ReceiptData
import com.cepa.parqueo.TicketExtraviadoData
import java.io.OutputStream
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID

@SuppressLint("MissingPermission")
object PrinterManager {

    
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private fun getDevice(context: Context): BluetoothDevice? {
        return try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || !adapter.isEnabled) return null
            adapter.getRemoteDevice(PrinterConfig.mac(context))
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /** Toast seguro desde cualquier hilo (los prints corren en Dispatchers.IO). */
    private fun toastOnMain(context: Context, msg: String, length: Int = Toast.LENGTH_LONG) {
        android.os.Handler(context.mainLooper).post {
            Toast.makeText(context, msg, length).show()
        }
    }

    fun printReceipt(context: Context, data: ReceiptData) {
        val fallbackText = buildReceiptText(data)

        try {
            val device = getDevice(context)
            if (device == null) {
                showFallback(context, fallbackText, "Impresora no encontrada")
                return
            }

            val adapter = BluetoothAdapter.getDefaultAdapter()
            adapter?.cancelDiscovery()

            val socket = try {
                val socketSafe = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socketSafe.connect()
                socketSafe
            } catch (e1: Exception) {
                try {
                    val insecure = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                    insecure.connect()
                    insecure
                } catch (e2: Exception) {
                    showFallback(context, fallbackText, "No se pudo conectar")
                    return
                }
            }

            val outputStream: OutputStream = socket.outputStream
            sendEscPosPrint(outputStream, data)
            outputStream.flush()
            socket.close()
            PrinterConfig.recordUsed(context, PrinterConfig.mac(context))

            Toast.makeText(context, "Ticket impreso", Toast.LENGTH_SHORT).show()

        } catch (e: Exception) {
            e.printStackTrace()
            showFallback(context, fallbackText, "Error: ${e.message}")
        }
    }

    private fun sendEscPosPrint(out: OutputStream, data: ReceiptData) {
        out.write(byteArrayOf(0x1B, 0x40)) // Inicializar

        // Encabezado
        out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Centrar
        out.write(byteArrayOf(0x1B, 0x45, 0x01)) // Negrita on
        out.write("${com.cepa.parqueo.database.SiteConfigCache.nombreComercial()}\n".utf8())
        out.write("TICKET DE INGRESO\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x00)) // Negrita off
        out.write("============================\n".utf8())

        // QR Code con la placa
        printQRCode(out, data.plate)

        // Datos del vehiculo
        out.write(byteArrayOf(0x1B, 0x61, 0x00)) // Izquierda

        val dateFormatter = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

        out.write(byteArrayOf(0x1B, 0x45, 0x01))
        out.write("TIPO: ${data.vehicleType}\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x00))
        out.write("\n".utf8())

        out.write(byteArrayOf(0x1B, 0x45, 0x01))
        out.write("PLACA: ${data.plate}\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x00))

        out.write("\n".utf8())
        out.write("FECHA: ${dateFormatter.format(data.entryTime)}\n".utf8())
        out.write("HORA:  ${timeFormatter.format(data.entryTime)}\n".utf8())
        out.write("\n".utf8())
        out.write("ID: ${data.uniqueId}\n".utf8())
        out.write("\n".utf8())

        // Footer
        out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Centrar
        out.write("============================\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x01))
        out.write("VALIDAR ESTE TICKET\n".utf8())
        out.write("PARA SU SALIDA\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x00))
        out.write("============================\n".utf8())
        out.write("\n\n".utf8())

        out.write(byteArrayOf(0x1D, 0x56, 0x01)) // Corte
    }

    /**
     * Genera el QR con ZXing y lo envia como imagen raster (GS v 0).
     * Compatible con impresoras que no soportan comandos QR nativos.
     *
     * Para ajustar el tamano del QR, modifica targetPixels:
     *   200 = pequeno | 300 = mediano | 400 = grande
     *
     * Requiere en build.gradle:
     *   implementation 'com.google.zxing:core:3.5.2'
     */
    private fun printQRCode(out: OutputStream, data: String) {
        try {
            val hints = mapOf(
                com.google.zxing.EncodeHintType.ERROR_CORRECTION to com.google.zxing.qrcode.decoder.ErrorCorrectionLevel.M,
                com.google.zxing.EncodeHintType.MARGIN to 1
            )
            val bitMatrix = com.google.zxing.qrcode.QRCodeWriter()
                .encode(data, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, hints)

            val targetPixels = 200
            val scale = maxOf(1, targetPixels / bitMatrix.width)
            val imgWidth  = bitMatrix.width  * scale
            val imgHeight = bitMatrix.height * scale
            val bytesPerRow = (imgWidth + 7) / 8

            val imgData = ByteArray(bytesPerRow * imgHeight)
            for (y in 0 until imgHeight) {
                for (x in 0 until imgWidth) {
                    if (bitMatrix.get(x / scale, y / scale)) {
                        val byteIndex = y * bytesPerRow + (x / 8)
                        imgData[byteIndex] = (imgData[byteIndex].toInt() or (1 shl (7 - x % 8))).toByte()
                    }
                }
            }

            out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Centrar
            out.write(byteArrayOf(
                0x1D, 0x76, 0x30, 0x00,
                (bytesPerRow and 0xFF).toByte(), (bytesPerRow shr 8).toByte(),
                (imgHeight and 0xFF).toByte(),   (imgHeight shr 8).toByte()
            ))
            out.write(imgData)
            out.write("\n".utf8())
            out.write(byteArrayOf(0x1B, 0x61, 0x00)) // Izquierda

        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun buildReceiptText(data: ReceiptData): String {
        val dateFormatter = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
        return buildString {
            appendLine("${com.cepa.parqueo.database.SiteConfigCache.nombreComercial()} - TICKET DE INGRESO")
            appendLine("========================")
            appendLine("[QR: ${data.plate}]")
            appendLine()
            appendLine("TIPO: ${data.vehicleType}")
            appendLine("PLACA: ${data.plate}")
            appendLine(dateFormatter.format(data.entryTime))
            appendLine("ID: ${data.uniqueId}")
            appendLine("========================")
            appendLine("VALIDAR ESTE TICKET")
            appendLine("========================")
        }
    }

    private fun showFallback(context: Context, text: String, reason: String) {
        Toast.makeText(context, "$reason\n\n$text", Toast.LENGTH_LONG).show()
    }

    fun isBluetoothEnabled(): Boolean {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        return adapter != null && adapter.isEnabled
    }

    /**
     * Página de prueba pequeña para validar una MAC antes de guardarla
     * (la recibe como parámetro — no usa la MAC configurada).
     */
    fun printTestPage(context: Context, mac: String, idDispositivo: String) {
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || !adapter.isEnabled) {
                toastOnMain(context, "Bluetooth apagado o no disponible")
                return
            }
            val device = try {
                adapter.getRemoteDevice(mac)
            } catch (e: Exception) {
                toastOnMain(context, "MAC inválida: $mac")
                return
            }
            adapter.cancelDiscovery()

            val socket = try {
                val s = device.createRfcommSocketToServiceRecord(SPP_UUID)
                s.connect()
                s
            } catch (e1: Exception) {
                try {
                    val s = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                    s.connect()
                    s
                } catch (e2: Exception) {
                    toastOnMain(context, "No se pudo conectar a $mac\n¿La impresora está encendida y emparejada?")
                    return
                }
            }

            val out = socket.outputStream
            val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
            out.write(byteArrayOf(0x1B, 0x40)) // init
            out.write(byteArrayOf(0x1B, 0x61, 0x01)) // centro
            out.write(byteArrayOf(0x1B, 0x45, 0x01)) // negrita
            out.write("PRUEBA DE IMPRESION\n".utf8())
            out.write(byteArrayOf(0x1B, 0x45, 0x00))
            out.write("============================\n".utf8())
            out.write(byteArrayOf(0x1B, 0x61, 0x00)) // izquierda
            out.write("DISPOSITIVO: $idDispositivo\n".utf8())
            out.write("IMPRESORA:   $mac\n".utf8())
            out.write("FECHA:       ${fmt.format(java.util.Date())}\n".utf8())
            out.write(byteArrayOf(0x1B, 0x61, 0x01))
            out.write("============================\n".utf8())
            out.write(byteArrayOf(0x1B, 0x45, 0x01))
            out.write("CONEXION OK\n".utf8())
            out.write(byteArrayOf(0x1B, 0x45, 0x00))
            out.write("\n\n".utf8())
            out.write(byteArrayOf(0x1D, 0x56, 0x01)) // corte
            out.flush()
            socket.close()

            toastOnMain(context, "✓ Prueba enviada a $mac", Toast.LENGTH_SHORT)
        } catch (e: Exception) {
            e.printStackTrace()
            toastOnMain(context, "Error de impresión: ${e.message}")
        }
    }

    fun isPrinterPaired(context: Context): Boolean {
        return try {
            val adapter = BluetoothAdapter.getDefaultAdapter() ?: return false
            adapter.bondedDevices.any { it.address == PrinterConfig.mac(context) }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Imprime un Ticket Extraviado (normal o pesado). Reutiliza la misma
     * conexión Bluetooth y el mismo generador de QR que printReceipt().
     */
    fun printTicketExtraviado(context: Context, data: TicketExtraviadoData) {
        val fallbackText = buildTicketExtraviadoText(data)

        try {
            val device = getDevice(context)
            if (device == null) {
                showFallback(context, fallbackText, "Impresora no encontrada")
                return
            }

            val adapter = BluetoothAdapter.getDefaultAdapter()
            adapter?.cancelDiscovery()

            val socket = try {
                val socketSafe = device.createRfcommSocketToServiceRecord(SPP_UUID)
                socketSafe.connect()
                socketSafe
            } catch (e1: Exception) {
                try {
                    val insecure = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID)
                    insecure.connect()
                    insecure
                } catch (e2: Exception) {
                    showFallback(context, fallbackText, "No se pudo conectar")
                    return
                }
            }

            val outputStream: OutputStream = socket.outputStream
            sendEscPosPrintExtraviado(outputStream, data)
            outputStream.flush()
            socket.close()
            PrinterConfig.recordUsed(context, PrinterConfig.mac(context))

            Toast.makeText(context, "Ticket extraviado impreso", Toast.LENGTH_SHORT).show()

        } catch (e: Exception) {
            e.printStackTrace()
            showFallback(context, fallbackText, "Error: ${e.message}")
        }
    }

    private fun sendEscPosPrintExtraviado(out: OutputStream, data: TicketExtraviadoData) {
        out.write(byteArrayOf(0x1B, 0x40)) // Inicializar

        out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Centrar
        out.write(byteArrayOf(0x1B, 0x45, 0x01)) // Negrita on
        out.write("${com.cepa.parqueo.database.SiteConfigCache.nombreComercial()}\n".utf8())
        out.write("${data.tipo}\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x00)) // Negrita off
        out.write("============================\n".utf8())

        printQRCode(out, data.codigo)

        out.write(byteArrayOf(0x1B, 0x61, 0x00)) // Izquierda

        val dateFormatter = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

        out.write("\n".utf8())
        out.write("CODIGO: ${data.codigo}\n".utf8())
        out.write("FECHA: ${dateFormatter.format(data.fecha)}\n".utf8())
        out.write("HORA:  ${timeFormatter.format(data.fecha)}\n".utf8())
        out.write("\n".utf8())

        out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Centrar
        out.write(byteArrayOf(0x1D, 0x21, 0x11)) // Doble ancho + doble alto
        out.write(byteArrayOf(0x1B, 0x45, 0x01))
        out.write("MONTO A PAGAR\n".utf8())
        out.write("$${String.format(Locale.US, "%.2f", data.monto)}\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x00))
        out.write(byteArrayOf(0x1D, 0x21, 0x00)) // Tamaño normal
        out.write("\n".utf8())

        out.write("============================\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x01))
        out.write("PRESENTE ESTE CODIGO EN CAJA\n".utf8())
        out.write("PARA PAGAR Y RETIRAR SU VEHICULO\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x00))
        out.write("============================\n".utf8())
        out.write("\n\n".utf8())

        out.write(byteArrayOf(0x1D, 0x56, 0x01)) // Corte
    }

    private fun buildTicketExtraviadoText(data: TicketExtraviadoData): String {
        val dateFormatter = SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault())
        return buildString {
            appendLine("${com.cepa.parqueo.database.SiteConfigCache.nombreComercial()} - ${data.tipo}")
            appendLine("========================")
            appendLine("[QR: ${data.codigo}]")
            appendLine()
            appendLine("CODIGO: ${data.codigo}")
            appendLine(dateFormatter.format(data.fecha))
            appendLine()
            appendLine("MONTO A PAGAR: $${String.format(Locale.US, "%.2f", data.monto)}")
            appendLine("========================")
            appendLine("PRESENTE ESTE CODIGO EN CAJA")
            appendLine("========================")
        }
    }

    private fun String.utf8(): ByteArray = toByteArray(Charset.forName("UTF-8"))
}