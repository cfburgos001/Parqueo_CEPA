package com.cepa.parqueo.printer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.widget.Toast
import com.cepa.parqueo.TarjetaTicketData
import java.io.OutputStream
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.UUID

/**
 * Printer Manager para recibos de Tarjeta Recargable:
 * tipo "RECARGA" (abono de saldo) y "ALTA" (tarjeta nueva).
 * Mismo patrón Bluetooth SPP que PagoTicketPrinter.
 */
@SuppressLint("MissingPermission")
object TarjetaTicketPrinter {

    
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private fun String.utf8(): ByteArray = this.toByteArray(Charset.forName("UTF-8"))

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

    fun printTarjetaTicket(context: Context, data: TarjetaTicketData) {
        val fallbackText = buildTicketText(data)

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

            Toast.makeText(context, "Recibo impreso", Toast.LENGTH_SHORT).show()

        } catch (e: Exception) {
            e.printStackTrace()
            showFallback(context, fallbackText, "Error: ${e.message}")
        }
    }

    private fun sendEscPosPrint(out: OutputStream, data: TarjetaTicketData) {
        val dateFormat = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val titulo = if (data.tipo == "ALTA") "TARJETA RECARGABLE" else "RECARGA DE SALDO"

        // Inicializar impresora
        out.write(byteArrayOf(0x1B, 0x40))

        // ========== ENCABEZADO ==========
        out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Centrar
        out.write(byteArrayOf(0x1B, 0x45, 0x01)) // Negrita
        out.write("${com.cepa.parqueo.database.SiteConfigCache.nombreComercial()}\n".utf8())
        out.write("$titulo\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x00)) // Quitar negrita
        out.write("===============================\n".utf8())

        // ========== CÓDIGO DE TARJETA ==========
        out.write(byteArrayOf(0x1B, 0x45, 0x01)) // Negrita
        out.write(byteArrayOf(0x1D, 0x21, 0x11)) // Doble tamaño
        out.write("${data.codigoTarjeta}\n".utf8())
        out.write(byteArrayOf(0x1D, 0x21, 0x00)) // Reset tamaño
        out.write(byteArrayOf(0x1B, 0x45, 0x00)) // Quitar negrita
        out.write("-------------------------------\n".utf8())

        // ========== DATOS DE LA TARJETA ==========
        out.write(byteArrayOf(0x1B, 0x61, 0x00)) // Alinear izquierda
        if (data.nombreTitular.isNotBlank()) {
            out.write("TITULAR:  ${data.nombreTitular}\n".utf8())
        }
        if (data.nivel.isNotBlank()) {
            out.write("NIVEL:    ${data.nivel}\n".utf8())
        }
        if (data.fechaVencimiento.isNotBlank()) {
            out.write("VENCE:    ${data.fechaVencimiento}\n".utf8())
        }
        out.write("FECHA:    ${dateFormat.format(data.fecha)} ${timeFormat.format(data.fecha)}\n".utf8())
        out.write("-------------------------------\n".utf8())

        // ========== MONTO ==========
        out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Centrar
        out.write(byteArrayOf(0x1B, 0x45, 0x01)) // Negrita
        out.write(if (data.tipo == "ALTA") "SALDO INICIAL\n".utf8() else "RECARGADO\n".utf8())
        out.write(byteArrayOf(0x1D, 0x21, 0x11)) // Doble tamaño
        out.write("$${String.format("%.2f", data.montoOperacion)}\n".utf8())
        out.write(byteArrayOf(0x1D, 0x21, 0x00)) // Reset tamaño
        out.write(byteArrayOf(0x1B, 0x45, 0x00)) // Quitar negrita

        // ========== SALDOS Y MÉTODO ==========
        out.write(byteArrayOf(0x1B, 0x61, 0x00)) // Alinear izquierda
        if (data.saldoAnterior != null || data.saldoNuevo != null) {
            val ant = data.saldoAnterior?.let { String.format("$%.2f", it) } ?: "-"
            val nue = data.saldoNuevo?.let { String.format("$%.2f", it) } ?: "-"
            out.write("SALDO:    $ant -> $nue\n".utf8())
        }
        out.write("-------------------------------\n".utf8())
        out.write("METODO:     ${data.metodoPago}\n".utf8())
        out.write("OPERADOR:   ${data.operador}\n".utf8())
        out.write("DISPOSITIVO:${data.idDispositivo}\n".utf8())

        // ========== FOOTER ==========
        out.write(byteArrayOf(0x1B, 0x61, 0x01)) // Centrar
        out.write("===============================\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x01)) // Negrita
        out.write(if (data.tipo == "ALTA") "TARJETA ACTIVADA\n".utf8() else "RECARGA APLICADA\n".utf8())
        out.write(byteArrayOf(0x1B, 0x45, 0x00)) // Quitar negrita
        out.write("Conserve este recibo\n".utf8())
        out.write("===============================\n".utf8())

        // Espacio final y corte
        out.write("\n\n".utf8())
        out.write(byteArrayOf(0x1D, 0x56, 0x01)) // Corte parcial
    }

    /**
     * Texto de fallback si no se puede imprimir
     */
    private fun buildTicketText(data: TarjetaTicketData): String {
        val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        val titulo = if (data.tipo == "ALTA") "TARJETA RECARGABLE" else "RECARGA DE SALDO"

        return buildString {
            appendLine("${com.cepa.parqueo.database.SiteConfigCache.nombreComercial()} - $titulo")
            appendLine("================================")
            appendLine("TARJETA: ${data.codigoTarjeta}")
            appendLine("--------------------------------")
            if (data.nombreTitular.isNotBlank()) appendLine("TITULAR: ${data.nombreTitular}")
            if (data.nivel.isNotBlank()) appendLine("NIVEL: ${data.nivel}")
            if (data.fechaVencimiento.isNotBlank()) appendLine("VENCE: ${data.fechaVencimiento}")
            appendLine("FECHA: ${dateFormat.format(data.fecha)}")
            appendLine("--------------------------------")
            appendLine(if (data.tipo == "ALTA") "SALDO INICIAL: $${String.format("%.2f", data.montoOperacion)}"
                       else "RECARGADO: $${String.format("%.2f", data.montoOperacion)}")
            if (data.saldoAnterior != null || data.saldoNuevo != null) {
                val ant = data.saldoAnterior?.let { String.format("$%.2f", it) } ?: "-"
                val nue = data.saldoNuevo?.let { String.format("$%.2f", it) } ?: "-"
                appendLine("SALDO: $ant -> $nue")
            }
            appendLine("METODO: ${data.metodoPago}")
            appendLine("OPERADOR: ${data.operador}")
            appendLine("================================")
            appendLine(if (data.tipo == "ALTA") "TARJETA ACTIVADA" else "RECARGA APLICADA")
        }
    }

    private fun showFallback(context: Context, text: String, reason: String) {
        Toast.makeText(context, "$reason\n\n$text", Toast.LENGTH_LONG).show()
    }
}
