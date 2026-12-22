package com.cepa.parqueo.database

import android.content.Context
import android.util.Log
import com.cepa.parqueo.UserType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.Connection

/**
 * Cache en memoria de la matriz de permisos por rol (IOT_PermisosApp).
 * Se sincroniza desde la BD (Home/Login) y cae a los defaults
 * hardcodeados históricos si el sitio no tiene la tabla/SP.
 *
 * Permiso efectivo = rol ∩ dispositivo — la parte del dispositivo
 * vive en DispositivoManager (permiteXxx); esto es solo el rol.
 */
object PermisosManager {

    private const val TAG = "PermisosManager"

    // Defaults = reglas que estaban quemadas en UserPermissions.kt
    // accion -> Triple(operador, caja, admin)
    private val DEFAULTS = mapOf(
        "ENTRADA"        to Triple(true, false, true),
        "SALIDA"         to Triple(true, true, true),
        "COBRO"          to Triple(true, true, true),
        "DESCUENTOS"     to Triple(false, true, true),
        "RECARGA"        to Triple(false, true, true),
        "REIMPRESION"    to Triple(true, true, true),
        "TICKET_PERDIDO" to Triple(true, true, true),
        "CORTES"         to Triple(true, true, true),
        "PLUMA"          to Triple(true, false, true),
        "MANTENIMIENTO"  to Triple(false, false, true)
    )

    // accion -> Triple(operador, caja, admin); null = nunca sincronizado (usa DEFAULTS)
    @Volatile
    private var matriz: Map<String, Triple<Boolean, Boolean, Boolean>>? = null

    // Descripciones de la BD para el editor de permisos
    @Volatile
    private var descripciones: Map<String, String> = emptyMap()

    /** Fila de la matriz para la UI del editor (admin siempre habilitado). */
    data class PermisoRol(
        val accion: String,
        val descripcion: String,
        val permiteOperador: Boolean,
        val permiteCaja: Boolean
    )

    /** Matriz actual (sincronizada o defaults) para el editor de permisos. */
    fun lista(): List<PermisoRol> {
        val fuente = matriz ?: DEFAULTS
        return fuente.map { (accion, flags) ->
            PermisoRol(
                accion = accion,
                descripcion = descripciones[accion] ?: accion,
                permiteOperador = flags.first,
                permiteCaja = flags.second
            )
        }.sortedBy { it.accion }
    }

    /**
     * ¿El rol puede ejecutar la acción? Si nunca se sincronizó la matriz
     * (o el sitio no la tiene), responde con los defaults históricos.
     */
    fun puede(accion: String, userType: UserType): Boolean {
        val reglas = matriz?.get(accion) ?: DEFAULTS[accion] ?: return true
        return when (userType) {
            UserType.OPERADOR -> reglas.first
            UserType.CAJA -> reglas.second
            UserType.ADMINISTRADOR -> reglas.third
        }
    }

    fun clear() {
        matriz = null
        descripciones = emptyMap()
    }

    /**
     * Descarga la matriz desde IOT_sp_ObtenerPermisosApp.
     * Si el SP no existe en el sitio, deja los defaults (no es error).
     */
    suspend fun sincronizar(context: Context) {
        withContext(Dispatchers.IO) {
            var connection: Connection? = null
            val dbHelper = DatabaseHelper(context)
            try {
                connection = dbHelper.getConnection() ?: return@withContext

                val cs = connection.prepareCall("{CALL dbo.IOT_sp_ObtenerPermisosApp}")
                val rs = cs.executeQuery()

                val nueva = mutableMapOf<String, Triple<Boolean, Boolean, Boolean>>()
                val descs = mutableMapOf<String, String>()
                while (rs.next()) {
                    val accion = rs.getString("Accion")?.uppercase() ?: continue
                    nueva[accion] = Triple(
                        rs.getBoolean("PermiteOperador"),
                        rs.getBoolean("PermiteCaja"),
                        rs.getBoolean("PermiteAdmin")
                    )
                    rs.getString("Descripcion")?.let { descs[accion] = it }
                }
                rs.close()
                cs.close()

                if (nueva.isNotEmpty()) {
                    matriz = nueva
                    descripciones = descs
                    Log.d(TAG, "✓ Matriz de permisos sincronizada (${nueva.size} acciones)")
                }
            } catch (e: Exception) {
                // Sitio sin la tabla/SP → defaults; no molestar al operador
                Log.d(TAG, "PermisosApp no disponible, usando defaults (${e.message})")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Persiste un permiso de rol en BD (IOT_sp_ActualizarPermisoApp) y
     * actualiza el cache local. Admin siempre queda habilitado.
     */
    suspend fun actualizar(
        context: Context,
        accion: String,
        permiteOperador: Boolean,
        permiteCaja: Boolean
    ): Boolean {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            val dbHelper = DatabaseHelper(context)
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext false

                val cs = connection.prepareCall(
                    "{CALL dbo.IOT_sp_ActualizarPermisoApp(?, ?, ?)}"
                )
                cs.setString(1, accion)
                cs.setBoolean(2, permiteOperador)
                cs.setBoolean(3, permiteCaja)
                val rs = cs.executeQuery()

                val ok = rs.next() && rs.getInt("Exitoso") == 1
                rs.close()
                cs.close()

                if (ok) {
                    val actual = (matriz ?: DEFAULTS).toMutableMap()
                    val viejo = actual[accion] ?: Triple(true, true, true)
                    actual[accion] = Triple(permiteOperador, permiteCaja, viejo.third)
                    matriz = actual
                    Log.d(TAG, "✓ Permiso $accion → op=$permiteOperador caja=$permiteCaja")
                }
                ok
            } catch (e: Exception) {
                Log.e(TAG, "Error al actualizar permiso $accion", e)
                false
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }
}
