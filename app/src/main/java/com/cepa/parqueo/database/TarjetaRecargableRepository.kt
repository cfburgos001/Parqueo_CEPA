package com.cepa.parqueo.database

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.Connection
import java.sql.SQLException

/**
 * Repository para pagar tickets con tarjeta recargable (prepago).
 * SP: IOT_sp_PagarConTarjetaRecargable — débito TODO-o-NADA del saldo
 * (la tarjeta debe cubrir el total del ticket; valida activa/vigente).
 * Mismo patrón jTDS que VehiculoRepository / DescuentoRepository.
 */
class TarjetaRecargableRepository(context: Context) {

    private val dbHelper = DatabaseHelper(context)

    companion object {
        private const val TAG = "TarjetaRecargableRepo"
    }

    /**
     * Consulta la ficha de la tarjeta (titular, nivel, saldo, vigencia,
     * si está dentro del parqueo ahora).
     * SP: IOT_sp_ConsultarSaldoTarjeta(@CodigoTarjeta)
     */
    suspend fun consultarSaldo(codigoTarjeta: String): SaldoTarjetaResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext SaldoTarjetaResult.Error(
                        "No se pudo conectar a la base de datos"
                    )

                val sql = "{CALL dbo.IOT_sp_ConsultarSaldoTarjeta(?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, codigoTarjeta)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val info = InfoTarjeta(
                        codigo = resultSet.getString("CodigoTarjeta") ?: codigoTarjeta,
                        nombreTitular = resultSet.getString("NombreTitular") ?: "",
                        nivel = resultSet.getString("Nivel") ?: "",
                        saldo = resultSet.getBigDecimal("Saldo")?.toDouble() ?: 0.0,
                        fechaVencimiento = resultSet.getString("FechaVencimiento") ?: "",
                        activa = resultSet.getBoolean("Activa"),
                        vencida = resultSet.getBoolean("Vencida"),
                        dentroAhora = resultSet.getBoolean("DentroAhora")
                    )
                    resultSet.close()
                    callableStatement.close()

                    Log.d(TAG, "✓ Tarjeta $codigoTarjeta - saldo ${info.saldo}")
                    return@withContext SaldoTarjetaResult.Success(info)
                } else {
                    resultSet.close()
                    callableStatement.close()
                    return@withContext SaldoTarjetaResult.Error(
                        "La tarjeta '$codigoTarjeta' no existe"
                    )
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al consultar saldo", e)
                SaldoTarjetaResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al consultar saldo", e)
                SaldoTarjetaResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Lista los niveles de tarjeta activos (NORMAL, VIP…) para el picker
     * del alta. SP: IOT_sp_ListarNivelesTarjeta.
     */
    suspend fun listarNiveles(): NivelesTarjetaResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext NivelesTarjetaResult.Error(
                        "No se pudo conectar a la base de datos"
                    )

                val sql = "{CALL dbo.IOT_sp_ListarNivelesTarjeta}"
                val callableStatement = connection.prepareCall(sql)
                val resultSet = callableStatement.executeQuery()

                val niveles = mutableListOf<NivelTarjeta>()
                while (resultSet.next()) {
                    niveles.add(
                        NivelTarjeta(
                            id = resultSet.getInt("Id"),
                            nombre = resultSet.getString("Nombre") ?: "",
                            activa = resultSet.getBoolean("Activa")
                        )
                    )
                }
                resultSet.close()
                callableStatement.close()

                Log.d(TAG, "✓ ${niveles.size} niveles de tarjeta")
                NivelesTarjetaResult.Success(niveles)

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al listar niveles", e)
                NivelesTarjetaResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al listar niveles", e)
                NivelesTarjetaResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Crea una tarjeta recargable nueva. El saldo inicial (si > 0) se cobra
     * con [metodoPago] (1=Efectivo, 2=Tarjeta) y queda en el ledger.
     * SP: IOT_sp_CrearTarjetaRecargable — exige titular+identificación+
     * teléfono y vencimiento; código único.
     */
    suspend fun crearTarjeta(
        codigoTarjeta: String,
        nombreTitular: String,
        identificacionTitular: String,
        telefonoTitular: String,
        idNivel: Int,
        fechaVencimiento: String,   // "yyyy-MM-dd"
        saldoInicial: Double,
        metodoPago: Int,
        idOperador: Int,
        idDispositivo: String
    ): CrearTarjetaResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext CrearTarjetaResult.Error(
                        "No se pudo conectar a la base de datos"
                    )

                val sql = "{CALL dbo.IOT_sp_CrearTarjetaRecargable(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)}"
                val callableStatement = connection.prepareCall(sql)

                callableStatement.setString(1, codigoTarjeta)
                callableStatement.setString(2, nombreTitular)
                callableStatement.setString(3, identificacionTitular)
                callableStatement.setString(4, telefonoTitular)
                callableStatement.setInt(5, idNivel)
                callableStatement.setDate(6, java.sql.Date.valueOf(fechaVencimiento))
                callableStatement.setNull(7, java.sql.Types.INTEGER)   // IdCuenta — opcional
                callableStatement.setBigDecimal(8, saldoInicial.toBigDecimal())
                callableStatement.setInt(9, metodoPago)
                callableStatement.setInt(10, idOperador)
                callableStatement.setString(11, idDispositivo)
                callableStatement.setNull(12, java.sql.Types.VARCHAR)  // Observacion — opcional

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje") ?: ""

                    if (exitoso == 1) {
                        val id = resultSet.getInt("Id")
                        val codigo = resultSet.getString("CodigoTarjeta") ?: codigoTarjeta
                        val saldo = resultSet.getBigDecimal("Saldo")?.toDouble() ?: saldoInicial
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✓ Tarjeta $codigo creada (id $id, saldo $saldo)")
                        return@withContext CrearTarjetaResult.Success(mensaje, id, codigo, saldo)
                    } else {
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✗ Crear tarjeta rechazado: $mensaje")
                        return@withContext CrearTarjetaResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    return@withContext CrearTarjetaResult.Error(
                        "No se obtuvo respuesta del procedimiento"
                    )
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al crear tarjeta", e)
                CrearTarjetaResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al crear tarjeta", e)
                CrearTarjetaResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Recarga saldo a la tarjeta. [metodoPago]: 1 = Efectivo, 2 = Tarjeta.
     * SP: IOT_sp_RecargarTarjeta — suma al saldo y deja el movimiento
     * en el ledger (IOT_MovimientosTarjeta tipo RECARGA).
     */
    suspend fun recargar(
        codigoTarjeta: String,
        monto: Double,
        metodoPago: Int,
        idOperador: Int,
        idDispositivo: String
    ): RecargaResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext RecargaResult.Error(
                        "No se pudo conectar a la base de datos"
                    )

                val sql = "{CALL dbo.IOT_sp_RecargarTarjeta(?, ?, ?, ?, ?)}"
                val callableStatement = connection.prepareCall(sql)

                callableStatement.setString(1, codigoTarjeta)
                callableStatement.setBigDecimal(2, monto.toBigDecimal())
                callableStatement.setInt(3, metodoPago)
                callableStatement.setInt(4, idOperador)
                callableStatement.setString(5, idDispositivo)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje") ?: ""

                    if (exitoso == 1) {
                        val saldoNuevo = resultSet.getBigDecimal("SaldoNuevo")?.toDouble()
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✓ Recarga $$monto en $codigoTarjeta - saldo $saldoNuevo")
                        return@withContext RecargaResult.Success(mensaje, saldoNuevo)
                    } else {
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✗ Recarga rechazada: $mensaje")
                        return@withContext RecargaResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    return@withContext RecargaResult.Error(
                        "No se obtuvo respuesta del procedimiento"
                    )
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al recargar tarjeta", e)
                RecargaResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al recargar tarjeta", e)
                RecargaResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Paga el ticket de [placa] debitando el total del saldo de la
     * tarjeta [codigoTarjeta]. Si el ticket es TR (placa=código) el
     * código puede ir vacío y el SP lo resuelve solo.
     * Devuelve el monto cobrado y el saldo que quedó en la tarjeta.
     */
    suspend fun pagarConTarjetaRecargable(
        placa: String,
        codigoTarjeta: String,
        idPayDevice: Int,
        idOperador: Int
    ): PagoTarjetaRecargableResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext PagoTarjetaRecargableResult.Error(
                        "No se pudo conectar a la base de datos"
                    )

                val sql = "{CALL dbo.IOT_sp_PagarConTarjetaRecargable(?, ?, ?, ?)}"
                val callableStatement = connection.prepareCall(sql)

                callableStatement.setString(1, placa)
                callableStatement.setString(2, codigoTarjeta)
                callableStatement.setInt(3, idPayDevice)
                callableStatement.setInt(4, idOperador)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje") ?: ""

                    if (exitoso == 1) {
                        val idVehiculo = resultSet.getInt("IdVehiculo")
                        val montoCobrado = resultSet.getBigDecimal("MontoCobrado")?.toDouble() ?: 0.0
                        val saldoRestante = resultSet.getBigDecimal("SaldoRestante")?.toDouble()

                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✓ Pago con tarjeta $codigoTarjeta - Ticket $placa: $$montoCobrado, saldo $saldoRestante")
                        return@withContext PagoTarjetaRecargableResult.Success(
                            mensaje = mensaje,
                            idVehiculo = idVehiculo,
                            montoCobrado = montoCobrado,
                            saldoRestante = saldoRestante
                        )
                    } else {
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✗ Pago con tarjeta rechazado: $mensaje")
                        return@withContext PagoTarjetaRecargableResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    return@withContext PagoTarjetaRecargableResult.Error(
                        "No se obtuvo respuesta del procedimiento"
                    )
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al pagar con tarjeta recargable", e)
                PagoTarjetaRecargableResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al pagar con tarjeta recargable", e)
                PagoTarjetaRecargableResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }
}

sealed class PagoTarjetaRecargableResult {
    data class Success(
        val mensaje: String,
        val idVehiculo: Int,
        val montoCobrado: Double,
        val saldoRestante: Double?
    ) : PagoTarjetaRecargableResult()

    data class Error(val message: String) : PagoTarjetaRecargableResult()
}

data class InfoTarjeta(
    val codigo: String,
    val nombreTitular: String,
    val nivel: String,
    val saldo: Double,
    val fechaVencimiento: String,
    val activa: Boolean,
    val vencida: Boolean,
    val dentroAhora: Boolean
)

sealed class SaldoTarjetaResult {
    data class Success(val tarjeta: InfoTarjeta) : SaldoTarjetaResult()
    data class Error(val message: String) : SaldoTarjetaResult()
}

sealed class RecargaResult {
    data class Success(val mensaje: String, val saldoNuevo: Double?) : RecargaResult()
    data class Error(val message: String) : RecargaResult()
}

data class NivelTarjeta(
    val id: Int,
    val nombre: String,
    val activa: Boolean
)

sealed class NivelesTarjetaResult {
    data class Success(val niveles: List<NivelTarjeta>) : NivelesTarjetaResult()
    data class Error(val message: String) : NivelesTarjetaResult()
}

sealed class CrearTarjetaResult {
    data class Success(
        val mensaje: String,
        val idTarjeta: Int,
        val codigo: String,
        val saldoInicial: Double
    ) : CrearTarjetaResult()

    data class Error(val message: String) : CrearTarjetaResult()
}
