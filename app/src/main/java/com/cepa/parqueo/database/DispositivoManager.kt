package com.cepa.parqueo.database

import android.content.Context
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.Connection

class DispositivoManager(private val context: Context) {

    private val dbHelper = DatabaseHelper(context)
    private val TAG = "DispositivoManager"

    companion object {
        private const val PREFS_DEVICE            = "DeviceConfig"
        private const val KEY_COBROS_HABILITADOS  = "cobros_habilitados_pos"
        private const val KEY_ID_BARRERA_ENTRADA  = "id_barrera_entrada"
        private const val KEY_ID_BARRERA_SALIDA   = "id_barrera_salida"
        private const val KEY_MAC_IMPRESORA       = "mac_impresora"
        private const val KEY_NOMBRE_DISPOSITIVO  = "nombre_dispositivo"

        // Capacidades del dispositivo (flags de IOT_Dispositivos).
        // Default true: un sitio sin las columnas/SP nuevo se comporta como antes.
        private const val KEY_PERMITE_ENTRADA       = "permite_entrada"
        private const val KEY_PERMITE_SALIDA        = "permite_salida"
        private const val KEY_PERMITE_COBRO         = "permite_cobro"
        private const val KEY_PERMITE_RECARGA       = "permite_recarga"
        private const val KEY_PERMITE_REIMPRESION   = "permite_reimpresion"
        private const val KEY_PERMITE_TICKET_PERDIDO = "permite_ticket_perdido"
        private const val KEY_PERMITE_CORTES        = "permite_cortes"
    }

    suspend fun obtenerIdDispositivo(): String {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        var idDispositivo = sharedPref.getString("id_dispositivo", null)

        if (idDispositivo == null) {
            val androidId = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ANDROID_ID
            )
            idDispositivo = "POS-${androidId.takeLast(8).uppercase()}"
            sharedPref.edit().putString("id_dispositivo", idDispositivo).apply()
            Log.d(TAG, "Nuevo ID de dispositivo generado: $idDispositivo")
        }

        return idDispositivo
    }

    fun configurarCobrosHabilitados(habilitado: Boolean) {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        sharedPref.edit().putBoolean(KEY_COBROS_HABILITADOS, habilitado).apply()
        Log.d(TAG, "Cobros en POS ${if (habilitado) "HABILITADOS" else "DESHABILITADOS"}")
    }

    fun estanCobrosHabilitados(): Boolean {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getBoolean(KEY_COBROS_HABILITADOS, true)
    }

    fun configurarTipoDispositivo(tipo: String) {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        sharedPref.edit().putString("tipo_dispositivo", tipo).apply()
        Log.d(TAG, "Tipo de dispositivo configurado: $tipo")
    }

    fun obtenerTipoDispositivo(): String {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getString("tipo_dispositivo", "MIXTO") ?: "MIXTO"
    }

    fun obtenerNombreDispositivo(): String {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getString(KEY_NOMBRE_DISPOSITIVO, "") ?: ""
    }

    fun configurarIdNumerico(idNumerico: Int) {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        sharedPref.edit().putInt("id_numerico", idNumerico).apply()
        Log.d(TAG, "ID numérico configurado: $idNumerico")
    }

    fun obtenerIdNumerico(): Int {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getInt("id_numerico", 0)
    }

    fun configurarIdEntryDevice(idEntryDevice: Int) {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        sharedPref.edit().putInt("id_entry_device", idEntryDevice).apply()
        Log.d(TAG, "ID Entry Device configurado: $idEntryDevice")
    }

    fun obtenerIdEntryDevice(): Int {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getInt("id_entry_device", 1)
    }

    fun configurarIdExitDevice(idExitDevice: Int) {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        sharedPref.edit().putInt("id_exit_device", idExitDevice).apply()
        Log.d(TAG, "ID Exit Device configurado: $idExitDevice")
    }

    fun obtenerIdExitDevice(): Int {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getInt("id_exit_device", 2)
    }

    // =============================================
    // BARRERAS (entrada y salida por separado)
    // =============================================

    fun configurarBarreraEntrada(idBarrera: Int) {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        sharedPref.edit().putInt(KEY_ID_BARRERA_ENTRADA, idBarrera).apply()
        Log.d(TAG, "Barrera de ENTRADA configurada: ID $idBarrera")
    }

    fun obtenerIdBarreraEntrada(): Int {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getInt(KEY_ID_BARRERA_ENTRADA, 1)
    }

    fun configurarBarreraSalida(idBarrera: Int) {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        sharedPref.edit().putInt(KEY_ID_BARRERA_SALIDA, idBarrera).apply()
        Log.d(TAG, "Barrera de SALIDA configurada: ID $idBarrera")
    }

    fun obtenerIdBarreraSalida(): Int {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getInt(KEY_ID_BARRERA_SALIDA, 1)
    }

    /** Persiste IdBarreraEntrada e IdBarreraSalida en IOT_Dispositivos */
    suspend fun persistirBarrerasEnBD(idEntrada: Int, idSalida: Int) {
        withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection() ?: return@withContext
                val idDispositivo = obtenerIdDispositivo()
                val sql = """
                    UPDATE IOT_Dispositivos
                    SET IdBarreraEntrada = ?, IdBarreraSalida = ?
                    WHERE IdDispositivo = ?
                """.trimIndent()
                val stmt = connection.prepareStatement(sql)
                stmt.setInt(1, idEntrada)
                stmt.setInt(2, idSalida)
                stmt.setString(3, idDispositivo)
                stmt.executeUpdate()
                stmt.close()
                Log.d(TAG, "Barreras persistidas - Entrada: $idEntrada, Salida: $idSalida")
            } catch (e: Exception) {
                Log.e(TAG, "Error al persistir barreras en BD", e)
                throw e
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    // =============================================
    // HELPERS
    // =============================================

    fun obtenerIdEntryDeviceParaRegistro(): Int {
        val tipo = obtenerTipoDispositivo()
        return when (tipo) {
            "ENTRADA", "MIXTO" -> obtenerIdEntryDevice()
            else -> 0
        }
    }

    fun obtenerIdExitDeviceParaRegistro(): Int {
        val tipo = obtenerTipoDispositivo()
        return when (tipo) {
            "SALIDA", "MIXTO" -> obtenerIdExitDevice()
            else -> 0
        }
    }

    fun puedeRegistrarEntrada(): Boolean {
        val tipo = obtenerTipoDispositivo()
        return tipo == "ENTRADA" || tipo == "MIXTO"
    }

    fun puedeRegistrarSalida(): Boolean {
        val tipo = obtenerTipoDispositivo()
        return tipo == "SALIDA" || tipo == "MIXTO"
    }

    // =============================================
    // CAPACIDADES DE LA APP (flags en IOT_Dispositivos)
    // =============================================

    private fun permite(key: String): Boolean {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getBoolean(key, true)
    }

    fun permiteEntrada(): Boolean = permite(KEY_PERMITE_ENTRADA)
    fun permiteSalida(): Boolean = permite(KEY_PERMITE_SALIDA)
    fun permiteCobro(): Boolean = permite(KEY_PERMITE_COBRO)
    fun permiteRecarga(): Boolean = permite(KEY_PERMITE_RECARGA)
    fun permiteReimpresion(): Boolean = permite(KEY_PERMITE_REIMPRESION)
    fun permiteTicketPerdido(): Boolean = permite(KEY_PERMITE_TICKET_PERDIDO)
    fun permiteCortes(): Boolean = permite(KEY_PERMITE_CORTES)

    /** MAC de la impresora asignada a este dispositivo en BD; null = usar default del código. */
    fun obtenerMacImpresora(): String? {
        val sharedPref = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
        return sharedPref.getString(KEY_MAC_IMPRESORA, null)?.takeIf { it.isNotBlank() }
    }

    /**
     * Sincroniza las capacidades del dispositivo desde IOT_sp_ObtenerDispositivo
     * (flags + MacImpresora). Si el SP no devuelve las columnas nuevas (sitio
     * sin actualizar), conserva los defaults habilitados.
     */
    suspend fun sincronizarConfigDispositivo() {
        withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection() ?: return@withContext

                val idDispositivo = obtenerIdDispositivo()
                val sql = "{CALL dbo.IOT_sp_ObtenerDispositivo(?)}"
                val cs = connection.prepareCall(sql)
                cs.setString(1, idDispositivo)
                val rs = cs.executeQuery()

                if (rs.next()) {
                    val prefs = context.getSharedPreferences(PREFS_DEVICE, Context.MODE_PRIVATE)
                    val editor = prefs.edit()

                    // Tipo e ID numérico siempre vienen; los flags pueden no existir
                    // en sitios con el SP viejo → runCatching por columna.
                    rs.getString("TipoDispositivo")?.let { editor.putString("tipo_dispositivo", it) }
                    runCatching {
                        rs.getString("NombreDispositivo")?.let { editor.putString(KEY_NOMBRE_DISPOSITIVO, it) }
                    }
                    runCatching { editor.putInt("id_numerico", rs.getInt("IdNumerico")) }
                    runCatching {
                        rs.getString("MacImpresora")?.let { editor.putString(KEY_MAC_IMPRESORA, it) }
                    }
                    runCatching { editor.putBoolean(KEY_PERMITE_ENTRADA, rs.getBoolean("PermiteEntrada")) }
                    runCatching { editor.putBoolean(KEY_PERMITE_SALIDA, rs.getBoolean("PermiteSalida")) }
                    runCatching { editor.putBoolean(KEY_PERMITE_COBRO, rs.getBoolean("PermiteCobro")) }
                    runCatching { editor.putBoolean(KEY_PERMITE_RECARGA, rs.getBoolean("PermiteRecarga")) }
                    runCatching { editor.putBoolean(KEY_PERMITE_REIMPRESION, rs.getBoolean("PermiteReimpresion")) }
                    runCatching { editor.putBoolean(KEY_PERMITE_TICKET_PERDIDO, rs.getBoolean("PermiteTicketPerdido")) }
                    runCatching { editor.putBoolean(KEY_PERMITE_CORTES, rs.getBoolean("PermiteCortes")) }

                    editor.apply()
                    Log.d(TAG, "✓ Config de dispositivo sincronizada: $idDispositivo")
                } else {
                    Log.d(TAG, "Dispositivo no encontrado en BD: $idDispositivo — defaults conservados")
                }
                rs.close()
                cs.close()
            } catch (e: Exception) {
                Log.d(TAG, "No se pudo sincronizar config de dispositivo (${e.message})")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Persiste la MAC de impresora (y opcionalmente los flags) en BD vía
     * IOT_sp_ActualizarConfigDispositivo, y la guarda en prefs.
     */
    suspend fun guardarConfigDispositivoEnBD(
        macImpresora: String?,
        permiteEntrada: Boolean? = null,
        permiteSalida: Boolean? = null,
        permiteCobro: Boolean? = null,
        permiteRecarga: Boolean? = null,
        permiteReimpresion: Boolean? = null,
        permiteTicketPerdido: Boolean? = null,
        permiteCortes: Boolean? = null
    ) {
        withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: throw Exception("No se pudo conectar a la base de datos")

                val sql = "{CALL dbo.IOT_sp_ActualizarConfigDispositivo(?, ?, ?, ?, ?, ?, ?, ?, ?)}"
                val cs = connection.prepareCall(sql)
                cs.setString(1, obtenerIdDispositivo())
                if (macImpresora != null) cs.setString(2, macImpresora) else cs.setNull(2, java.sql.Types.VARCHAR)
                if (permiteEntrada != null) cs.setBoolean(3, permiteEntrada) else cs.setNull(3, java.sql.Types.BIT)
                if (permiteSalida != null) cs.setBoolean(4, permiteSalida) else cs.setNull(4, java.sql.Types.BIT)
                if (permiteCobro != null) cs.setBoolean(5, permiteCobro) else cs.setNull(5, java.sql.Types.BIT)
                if (permiteRecarga != null) cs.setBoolean(6, permiteRecarga) else cs.setNull(6, java.sql.Types.BIT)
                if (permiteReimpresion != null) cs.setBoolean(7, permiteReimpresion) else cs.setNull(7, java.sql.Types.BIT)
                if (permiteTicketPerdido != null) cs.setBoolean(8, permiteTicketPerdido) else cs.setNull(8, java.sql.Types.BIT)
                if (permiteCortes != null) cs.setBoolean(9, permiteCortes) else cs.setNull(9, java.sql.Types.BIT)

                val rs = cs.executeQuery()
                if (rs.next() && rs.getInt("Exitoso") != 1) {
                    throw Exception(rs.getString("Mensaje") ?: "Error al guardar config")
                }
                rs.close()
                cs.close()
                Log.d(TAG, "✓ Config de dispositivo guardada en BD")
            } catch (e: Exception) {
                Log.e(TAG, "Error al guardar config de dispositivo en BD", e)
                throw e
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    suspend fun registrarDispositivoEnBD(
        idDispositivo: String,
        nombreDispositivo: String,
        tipoDispositivo: String,
        idNumerico: Int,
        idEntryDevice: Int = 1,
        idExitDevice: Int = 2
    ) {
        withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: throw Exception("No se pudo conectar a la base de datos")

                val macAddress = obtenerMacAddress()

                val sql = "{CALL dbo.IOT_sp_RegistrarDispositivo(?, ?, ?, ?, ?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, idDispositivo)
                callableStatement.setString(2, nombreDispositivo)
                callableStatement.setString(3, tipoDispositivo)
                callableStatement.setString(4, macAddress)
                callableStatement.setInt(5, idNumerico)

                val resultSet = callableStatement.executeQuery()
                if (resultSet.next()) {
                    val mensaje = resultSet.getString("Mensaje")
                    Log.d(TAG, "Dispositivo registrado: $idDispositivo - $mensaje")
                }
                resultSet.close()
                callableStatement.close()

                val sqlUpdate = """
                    UPDATE IOT_Dispositivos
                    SET IdEntryDevice    = ?,
                        IdExitDevice     = ?,
                        IdBarreraEntrada = ?,
                        IdBarreraSalida  = ?
                    WHERE IdDispositivo = ?
                """.trimIndent()
                val stmtUpdate = connection.prepareStatement(sqlUpdate)
                stmtUpdate.setInt(1, idEntryDevice)
                stmtUpdate.setInt(2, idExitDevice)
                stmtUpdate.setInt(3, obtenerIdBarreraEntrada())
                stmtUpdate.setInt(4, obtenerIdBarreraSalida())
                stmtUpdate.setString(5, idDispositivo)
                stmtUpdate.executeUpdate()
                stmtUpdate.close()

                Log.d(TAG, "IDs actualizados - Entry: $idEntryDevice, Exit: $idExitDevice, " +
                        "BarreraEntrada: ${obtenerIdBarreraEntrada()}, BarreraSlida: ${obtenerIdBarreraSalida()}")

            } catch (e: Exception) {
                Log.e(TAG, "Error al registrar dispositivo en BD", e)
                throw e
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    private fun obtenerMacAddress(): String {
        return try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "UNKNOWN"
        } catch (e: Exception) {
            "UNKNOWN"
        }
    }
}
