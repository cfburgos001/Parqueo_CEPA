package com.cepa.parqueo.database

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.Connection
import java.sql.SQLException

/**
 * Repository para descuentos de tickets (tabla IOT_TiposDescuentos +
 * IOT_Vehiculos.Descuento). Llama a los SPs por jTDS, mismo patrón que
 * VehiculoRepository.
 */
class DescuentoRepository(context: Context) {

    private val dbHelper = DatabaseHelper(context)

    companion object {
        private const val TAG = "DescuentoRepository"
    }

    /**
     * Lista los tipos de descuento activos del catálogo.
     * SP: IOT_sp_ListarTiposDescuentos(@SoloActivos)
     */
    suspend fun listarTiposDescuentos(soloActivos: Boolean = true): TiposDescuentoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext TiposDescuentoResult.Error("No se pudo conectar a la base de datos")

                val sql = "{CALL dbo.IOT_sp_ListarTiposDescuentos(?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setBoolean(1, soloActivos)

                val resultSet = callableStatement.executeQuery()
                val tipos = mutableListOf<TipoDescuento>()

                while (resultSet.next()) {
                    tipos.add(
                        TipoDescuento(
                            id = resultSet.getInt("Id"),
                            codigo = resultSet.getString("Codigo") ?: "",
                            tipoDescuento = resultSet.getString("TipoDescuento") ?: "",
                            valor = resultSet.getDouble("Valor"),
                            descripcion = resultSet.getString("Descripcion") ?: "",
                            activo = resultSet.getBoolean("Activo")
                        )
                    )
                }

                resultSet.close()
                callableStatement.close()

                Log.d(TAG, "✓ ${tipos.size} tipos de descuento cargados")
                TiposDescuentoResult.Success(tipos)

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al listar tipos de descuento", e)
                TiposDescuentoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al listar tipos de descuento", e)
                TiposDescuentoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Aplica un código de descuento al ticket DENTRO de la placa.
     * SP: IOT_sp_AplicarDescuento(@Placa, @CodigoDescuento, @IdOperador,
     *                            @NombreOperador, @IdDispositivo)
     * Sobrescribe el descuento anterior si el ticket ya tenía uno.
     */
    suspend fun aplicarDescuento(
        placa: String,
        codigo: String,
        nombreOperador: String? = null,
        idDispositivo: String? = null
    ): DescuentoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext DescuentoResult.Error("No se pudo conectar a la base de datos")

                val sql = "{CALL dbo.IOT_sp_AplicarDescuento(?,?,?,?,?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, placa)
                callableStatement.setString(2, codigo)
                if (nombreOperador != null) {
                    callableStatement.setNull(3, java.sql.Types.INTEGER)
                    callableStatement.setString(4, nombreOperador)
                } else {
                    callableStatement.setNull(3, java.sql.Types.INTEGER)
                    callableStatement.setNull(4, java.sql.Types.NVARCHAR)
                }
                if (idDispositivo != null) {
                    callableStatement.setString(5, idDispositivo)
                } else {
                    callableStatement.setNull(5, java.sql.Types.NVARCHAR)
                }

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getBoolean("Exitoso")
                    val mensaje = resultSet.getString("Mensaje") ?: ""

                    resultSet.close()
                    callableStatement.close()

                    if (exitoso) {
                        Log.d(TAG, "✓ Descuento $codigo aplicado a $placa")
                        DescuentoResult.Success(mensaje)
                    } else {
                        Log.w(TAG, "⚠ Descuento rechazado: $mensaje")
                        DescuentoResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    DescuentoResult.Error("Sin respuesta del servidor")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al aplicar descuento", e)
                DescuentoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al aplicar descuento", e)
                DescuentoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Quita el descuento del ticket DENTRO de la placa (lo deja en '0').
     * SP: IOT_sp_QuitarDescuento(@Placa, @IdOperador, @NombreOperador,
     *                          @IdDispositivo)
     */
    suspend fun quitarDescuento(
        placa: String,
        nombreOperador: String? = null,
        idDispositivo: String? = null
    ): DescuentoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext DescuentoResult.Error("No se pudo conectar a la base de datos")

                val sql = "{CALL dbo.IOT_sp_QuitarDescuento(?,?,?,?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, placa)
                callableStatement.setNull(2, java.sql.Types.INTEGER)
                if (nombreOperador != null) {
                    callableStatement.setString(3, nombreOperador)
                } else {
                    callableStatement.setNull(3, java.sql.Types.NVARCHAR)
                }
                if (idDispositivo != null) {
                    callableStatement.setString(4, idDispositivo)
                } else {
                    callableStatement.setNull(4, java.sql.Types.NVARCHAR)
                }

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getBoolean("Exitoso")
                    val mensaje = resultSet.getString("Mensaje") ?: ""

                    resultSet.close()
                    callableStatement.close()

                    if (exitoso) {
                        Log.d(TAG, "✓ Descuento removido de $placa")
                        DescuentoResult.Success(mensaje)
                    } else {
                        Log.w(TAG, "⚠ No se pudo quitar: $mensaje")
                        DescuentoResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    DescuentoResult.Error("Sin respuesta del servidor")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al quitar descuento", e)
                DescuentoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al quitar descuento", e)
                DescuentoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }
}

/**
 * Tipo de descuento del catálogo (IOT_TiposDescuentos).
 */
data class TipoDescuento(
    val id: Int,
    val codigo: String,
    val tipoDescuento: String,   // PORCENTAJE | TIEMPO
    val valor: Double,           // % o minutos
    val descripcion: String,
    val activo: Boolean
) {
    /** Texto legible para mostrar en listas: "A10 — 10% de descuento" */
    fun etiqueta(): String {
        val detalle = if (tipoDescuento == "PORCENTAJE") {
            "${valor.toInt()}% de descuento"
        } else {
            val mins = valor.toInt()
            if (mins >= 60 && mins % 60 == 0) "${mins / 60} h de tiempo gratis"
            else "$mins min de tiempo gratis"
        }
        return "$codigo — $detalle"
    }
}

// ===== RESULTADOS =====

sealed class TiposDescuentoResult {
    data class Success(val tipos: List<TipoDescuento>) : TiposDescuentoResult()
    data class Error(val message: String) : TiposDescuentoResult()
}

sealed class DescuentoResult {
    data class Success(val message: String) : DescuentoResult()
    data class Error(val message: String) : DescuentoResult()
}
