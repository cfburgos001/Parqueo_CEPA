package com.cepa.parqueo.printer

import android.content.Context

/**
 * MAC de la impresora térmica del dispositivo.
 * Fuente: IOT_Dispositivos.MacImpresora → prefs (sincronizada por
 * DispositivoManager). Si el sitio no la configura, se usa el default
 * histórico que estaba quemado en cada printer.
 */
object PrinterConfig {

    const val DEFAULT_MAC = "66:11:22:33:44:55"

    fun mac(context: Context): String {
        val prefs = context.getSharedPreferences("DeviceConfig", Context.MODE_PRIVATE)
        return prefs.getString("mac_impresora", null)
            ?.takeIf { it.isNotBlank() }
            ?: prefs.getString("mac_impresora_usada", null)
                ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_MAC
    }

    /**
     * Recuerda la MAC de la impresora que acaba de imprimir bien —
     * útil cuando el sitio no configuró MacImpresora en la BD.
     */
    fun recordUsed(context: Context, mac: String) {
        context.getSharedPreferences("DeviceConfig", Context.MODE_PRIVATE)
            .edit().putString("mac_impresora_usada", mac).apply()
    }
}
