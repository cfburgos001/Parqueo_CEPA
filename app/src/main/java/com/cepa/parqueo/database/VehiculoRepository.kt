package com.cepa.parqueo.database

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.sql.Connection
import java.sql.SQLException
import java.util.Date

/**
 * Repositorio para operaciones con la tabla IOT_Vehiculos
 * VERSIÓN 2: Con soporte para tipos de vehículo y tarifas escalonadas/sin máximo
 */
class VehiculoRepository(private val context: Context) {

    private val dbHelper = DatabaseHelper(context)
    private val TAG = "VehiculoRepository"

    /**
     * Trae los datos del sitio (IOT_ControlDeSitio) — nombre comercial,
     * dirección, teléfono, etc. Se llama UNA vez al iniciar sesión
     * (LoginActivity) y el resultado se guarda en SiteConfigCache; la
     * impresión de tickets no vuelve a consultar la BD para esto.
     */
    suspend fun obtenerConfigSitio(): ConfigSitioResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext ConfigSitioResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_ObtenerConfigSitio}"
                val callableStatement = connection.prepareCall(sql)
                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val config = ConfigSitio(
                        nombreComercial = resultSet.getString("NombreComercial") ?: "PARQUEO",
                        razonSocial = resultSet.getString("RazonSocial"),
                        direccion = resultSet.getString("Direccion"),
                        municipio = resultSet.getString("Municipio"),
                        departamento = resultSet.getString("Departamento"),
                        telefono = resultSet.getString("Telefono")
                    )

                    resultSet.close()
                    callableStatement.close()

                    Log.d(TAG, "✓ Config de sitio cargada: ${config.nombreComercial}")
                    ConfigSitioResult.Success(config)
                } else {
                    resultSet.close()
                    callableStatement.close()
                    ConfigSitioResult.Error("No hay un sitio activo en IOT_ControlDeSitio (Activo = 1)")
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error al obtener config de sitio", e)
                ConfigSitioResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     *  Obtiene el modo de cobro actual (Escalonado/Sin Máximo)
     */
    suspend fun obtenerModoCobro(): ModoCobroResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext ModoCobroResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_ObtenerModoCobro}"
                val callableStatement = connection.prepareCall(sql)
                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val cobroIndefinido = resultSet.getInt("CobroIndefinido") == 1
                    val modoTexto = resultSet.getString("ModoTexto")

                    resultSet.close()
                    callableStatement.close()

                    Log.d(TAG, "✓ Modo de cobro: $modoTexto")
                    ModoCobroResult.Success(cobroIndefinido, modoTexto)
                } else {
                    resultSet.close()
                    callableStatement.close()
                    ModoCobroResult.Success(false, "Escalonado (Con Tope Diario)")
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error al obtener modo de cobro", e)
                ModoCobroResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     *  Cambia el modo de cobro (Escalonado/Sin Máximo)
     */
    suspend fun cambiarModoCobro(cobroIndefinido: Boolean, usuarioModificacion: String? = null): DatabaseResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext DatabaseResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_CambiarModoCobro(?, ?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setInt(1, if (cobroIndefinido) 1 else 0)
                callableStatement.setString(2, usuarioModificacion)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje")

                    resultSet.close()
                    callableStatement.close()

                    if (exitoso == 1) {
                        Log.d(TAG, "✓ Modo de cobro cambiado: $mensaje")
                        DatabaseResult.Success(mensaje)
                    } else {
                        Log.d(TAG, "✗ Error al cambiar modo: $mensaje")
                        DatabaseResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    DatabaseResult.Error("No se obtuvo respuesta del procedimiento")
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error al cambiar modo de cobro", e)
                DatabaseResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     *  Lista todas las tarifas activas
     */
    suspend fun listarTarifas(): ListaTarifasResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext ListaTarifasResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_ListarTarifas}"
                val callableStatement = connection.prepareCall(sql)
                val resultSet = callableStatement.executeQuery()

                val tarifas = mutableListOf<TarifaDetalle>()

                while (resultSet.next()) {
                    tarifas.add(
                        TarifaDetalle(
                            id = resultSet.getInt("Id"),
                            tipoTarifa = resultSet.getString("TipoTarifa"),
                            strRateKey = resultSet.getString("strRateKey"),
                            tipoVehiculo = resultSet.getString("TipoVehiculo") ?: "",
                            precioPorHora = resultSet.getDouble("PrecioPorHora"),
                            precio1Hora = resultSet.getDouble("Precio1Hora"),
                            precio2Horas = resultSet.getDouble("Precio2Horas"),
                            precioDiaCompleto = resultSet.getDouble("PrecioDiaCompleto"),
                            precioMax = resultSet.getDouble("PrecioMax"),
                            cobroIndefinido = resultSet.getInt("CobroIndefinido") == 1,
                            modoCobroTexto = resultSet.getString("ModoCobroTexto"),
                            descripcion = resultSet.getString("Descripcion") ?: ""
                        )
                    )
                }

                resultSet.close()
                callableStatement.close()

                Log.d(TAG, "✓ ${tarifas.size} tarifas listadas")
                ListaTarifasResult.Success(tarifas)

            } catch (e: Exception) {
                Log.e(TAG, "Error al listar tarifas", e)
                ListaTarifasResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Registra la entrada de un vehículo con tipo de vehículo
     */
    suspend fun registrarEntrada(
        placa: String,
        usuario: String,
        idOperador: Int,
        idDispositivo: String,
        strRateKey: String = "A"  //  Tipo de vehículo
    ): RegistroEntradaResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext RegistroEntradaResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_RegistrarEntradaApp(?, ?, ?, ?, ?)}"
                val callableStatement = connection.prepareCall(sql)

                callableStatement.setString(1, placa)
                callableStatement.setString(2, usuario)
                callableStatement.setInt(3, idOperador)
                callableStatement.setString(4, idDispositivo)
                callableStatement.setString(5, strRateKey)  //

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val id = resultSet.getInt("Id")
                    val codigoBarras = resultSet.getString("CodigoBarras")

                    resultSet.close()
                    callableStatement.close()

                    if (id > 0) {
                        Log.d(TAG, "✓ Entrada registrada - ID: $id, Código: $codigoBarras, Tipo: $strRateKey")
                        return@withContext RegistroEntradaResult.Success(
                            id = id,
                            codigoBarras = codigoBarras
                        )
                    } else {
                        return@withContext RegistroEntradaResult.Error("Error al registrar entrada")
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    return@withContext RegistroEntradaResult.Error("No se obtuvo respuesta del procedimiento")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al registrar entrada", e)
                return@withContext RegistroEntradaResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al registrar entrada", e)
                return@withContext RegistroEntradaResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    // ===== MANTENER MÉTODOS EXISTENTES =====
    // (Los demás métodos permanecen igual que antes)

    suspend fun registrarPagoDesdeApp(
        placa: String,
        monto: Double,
        idPayDevice: Int,
        strRateKey: String = "A",
        operationType: Int = 1
    ): PagoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext PagoResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_RegistrarPagoDesdeApp(?, ?, ?, ?, ?)}"
                val callableStatement = connection.prepareCall(sql)

                callableStatement.setString(1, placa)
                callableStatement.setBigDecimal(2, monto.toBigDecimal())
                callableStatement.setInt(3, idPayDevice)
                callableStatement.setString(4, strRateKey)
                callableStatement.setInt(5, operationType)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje")

                    if (exitoso == 1) {
                        val idVehiculo = resultSet.getInt("IdVehiculo")
                        val montoRegistrado = resultSet.getBigDecimal("MontoRegistrado")?.toDouble() ?: monto

                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✓ Pago registrado - ID: $idVehiculo, Monto: $montoRegistrado, Tipo: $operationType")
                        return@withContext PagoResult.Success(
                            mensaje = mensaje,
                            idVehiculo = idVehiculo,
                            montoRegistrado = montoRegistrado
                        )
                    } else {
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✗ Error al registrar pago: $mensaje")
                        return@withContext PagoResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    return@withContext PagoResult.Error("No se obtuvo respuesta del procedimiento")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al registrar pago", e)
                return@withContext PagoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al registrar pago", e)
                return@withContext PagoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    suspend fun buscarVehiculoPorPlaca(placa: String): VehiculoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext VehiculoResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = """
                    SELECT TOP 1 
                        Id, 
                        Placa, 
                        FechaEntrada, 
                        CodigoBarras, 
                        Estado,
                        ISNULL(bitPaid, 0) as bitPaid,
                        FechaPago,
                        ISNULL(Monto, 0.0) as Monto,
                        ISNULL(strRateKey, 'A') as strRateKey,
                        ISNULL(TiempoEstancia, 0) as TiempoEstancia
                    FROM dbo.IOT_Vehiculos 
                    WHERE Placa = ? AND Estado = 'DENTRO'
                    ORDER BY FechaEntrada DESC
                """

                val preparedStatement = connection.prepareStatement(sql)
                preparedStatement.setString(1, placa)

                val resultSet = preparedStatement.executeQuery()

                if (resultSet.next()) {
                    val vehiculo = VehiculoDB(
                        id = resultSet.getInt("Id"),
                        placa = resultSet.getString("Placa"),
                        fechaEntrada = resultSet.getTimestamp("FechaEntrada"),
                        codigoBarras = resultSet.getString("CodigoBarras"),
                        estado = resultSet.getString("Estado"),
                        bitPaid = resultSet.getInt("bitPaid"),
                        fechaPago = resultSet.getTimestamp("FechaPago"),
                        monto = resultSet.getBigDecimal("Monto")?.toDouble() ?: 0.0,
                        strRateKey = resultSet.getString("strRateKey") ?: "A",
                        tiempoEstancia = resultSet.getInt("TiempoEstancia")
                    )

                    resultSet.close()
                    preparedStatement.close()

                    Log.d(TAG, "✓ Vehículo encontrado: ${vehiculo.placa} - Tipo: ${vehiculo.strRateKey}")
                    VehiculoResult.Found(vehiculo)
                } else {
                    resultSet.close()
                    preparedStatement.close()

                    Log.d(TAG, "✗ Vehículo no encontrado: $placa")
                    VehiculoResult.NotFound
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al buscar vehículo", e)
                VehiculoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al buscar vehículo", e)
                VehiculoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    suspend fun buscarVehiculoPorCodigo(codigo: String): VehiculoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext VehiculoResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = """
                    SELECT TOP 1 
                        Id, 
                        Placa, 
                        FechaEntrada, 
                        CodigoBarras, 
                        Estado,
                        ISNULL(bitPaid, 0) as bitPaid,
                        FechaPago,
                        ISNULL(Monto, 0.0) as Monto,
                        ISNULL(strRateKey, 'A') as strRateKey,
                        ISNULL(TiempoEstancia, 0) as TiempoEstancia
                    FROM dbo.IOT_Vehiculos 
                    WHERE CodigoBarras = ? AND Estado = 'DENTRO'
                    ORDER BY FechaEntrada DESC
                """

                val preparedStatement = connection.prepareStatement(sql)
                preparedStatement.setString(1, codigo)

                val resultSet = preparedStatement.executeQuery()

                if (resultSet.next()) {
                    val vehiculo = VehiculoDB(
                        id = resultSet.getInt("Id"),
                        placa = resultSet.getString("Placa"),
                        fechaEntrada = resultSet.getTimestamp("FechaEntrada"),
                        codigoBarras = resultSet.getString("CodigoBarras"),
                        estado = resultSet.getString("Estado"),
                        bitPaid = resultSet.getInt("bitPaid"),
                        fechaPago = resultSet.getTimestamp("FechaPago"),
                        monto = resultSet.getBigDecimal("Monto")?.toDouble() ?: 0.0,
                        strRateKey = resultSet.getString("strRateKey") ?: "A",
                        tiempoEstancia = resultSet.getInt("TiempoEstancia")
                    )

                    resultSet.close()
                    preparedStatement.close()

                    Log.d(TAG, "✓ Vehículo encontrado por código: ${vehiculo.placa}")
                    VehiculoResult.Found(vehiculo)
                } else {
                    resultSet.close()
                    preparedStatement.close()

                    Log.d(TAG, "✗ Vehículo no encontrado con código: $codigo")
                    VehiculoResult.NotFound
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al buscar por código", e)
                VehiculoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al buscar por código", e)
                VehiculoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Busca el registro MÁS RECIENTE de una placa, SIN filtrar por Estado.
     * A diferencia de buscarVehiculoPorPlaca() (que solo encuentra vehículos
     * 'DENTRO'), esta función encuentra cualquier visita — ya haya salido,
     * esté pagada o no. Se usa para la sección de Reimpresión (ticket/factura)
     * cuando un cliente dañó su comprobante físico.
     *
     * Si la placa tiene varias visitas históricas, regresa la más reciente
     * (ORDER BY FechaEntrada DESC).
     */
    suspend fun buscarVehiculoParaReimpresion(placa: String): VehiculoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext VehiculoResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = """
                    SELECT TOP 1 
                        Id, 
                        Placa, 
                        FechaEntrada, 
                        CodigoBarras, 
                        Estado,
                        ISNULL(bitPaid, 0) as bitPaid,
                        FechaPago,
                        ISNULL(Monto, 0.0) as Monto,
                        ISNULL(strRateKey, 'L') as strRateKey,
                        ISNULL(TiempoEstancia, 0) as TiempoEstancia,
                        ISNULL(OperationType, 1) as OperationType
                    FROM dbo.IOT_Vehiculos 
                    WHERE Placa = ?
                    ORDER BY FechaEntrada DESC
                """

                val preparedStatement = connection.prepareStatement(sql)
                preparedStatement.setString(1, placa)

                val resultSet = preparedStatement.executeQuery()

                if (resultSet.next()) {
                    val vehiculo = VehiculoDB(
                        id = resultSet.getInt("Id"),
                        placa = resultSet.getString("Placa"),
                        fechaEntrada = resultSet.getTimestamp("FechaEntrada"),
                        codigoBarras = resultSet.getString("CodigoBarras"),
                        estado = resultSet.getString("Estado"),
                        bitPaid = resultSet.getInt("bitPaid"),
                        fechaPago = resultSet.getTimestamp("FechaPago"),
                        monto = resultSet.getBigDecimal("Monto")?.toDouble() ?: 0.0,
                        strRateKey = resultSet.getString("strRateKey") ?: "L",
                        tiempoEstancia = resultSet.getInt("TiempoEstancia"),
                        operationType = resultSet.getInt("OperationType")
                    )

                    resultSet.close()
                    preparedStatement.close()

                    Log.d(TAG, "✓ Vehículo encontrado para reimpresión: ${vehiculo.placa} - Estado: ${vehiculo.estado} - Pagado: ${vehiculo.bitPaid}")
                    VehiculoResult.Found(vehiculo)
                } else {
                    resultSet.close()
                    preparedStatement.close()

                    Log.d(TAG, "✗ No hay registros para la placa: $placa")
                    VehiculoResult.NotFound
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al buscar vehículo para reimpresión", e)
                VehiculoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al buscar vehículo para reimpresión", e)
                VehiculoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Registra la salida de un vehículo usando el SP
     * CORREGIDO:  Ahora usa IOT_sp_RegistrarSalida para que se registre el log
     */
    suspend fun registrarSalida(placa: String, idDispositivo: String): SalidaResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper. getConnection()

                if (connection == null) {
                    return@withContext SalidaResult.Error("No se pudo conectar a la base de datos")
                }

                // ✅ USAR EL STORED PROCEDURE
                val sql = "{CALL dbo.IOT_sp_RegistrarSalida(?, ?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, placa)
                callableStatement.setString(2, idDispositivo)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val filasAfectadas = resultSet. getInt("FilasAfectadas")

                    // Manejar posible null en IdDispositivoSalida
                    val idDispositivoSalida = resultSet.getString("IdDispositivoSalida") ?: idDispositivo

                    resultSet.close()
                    callableStatement.close()

                    if (filasAfectadas > 0) {
                        Log.d(TAG, "✓ Salida registrada - Placa: $placa, Dispositivo: $idDispositivoSalida")
                        SalidaResult.Success("Salida registrada correctamente", idDispositivoSalida)
                    } else {
                        Log.d(TAG, "✗ No se encontró vehículo para salida:  $placa")
                        SalidaResult.Error("No se encontró el vehículo en el sistema")
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    Log.d(TAG, "✗ No se obtuvo respuesta del SP")
                    SalidaResult.Error("No se obtuvo respuesta del servidor")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al registrar salida", e)
                SalidaResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al registrar salida", e)
                SalidaResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    suspend fun calcularMonto(placa: String): CalculoMontoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext CalculoMontoResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_CalcularMonto(?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, placa)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val calculoMonto = CalculoMonto(
                        tiempoTotalMinutos = resultSet.getInt("TiempoTotalMinutos"),
                        tiempoCobrableMinutos = resultSet.getInt("TiempoCobrableMinutos"),
                        montoCalculado = resultSet.getDouble("MontoCalculado"),
                        precioPorHora = resultSet.getDouble("PrecioPorHora"),
                        precioMinimo = resultSet.getDouble("PrecioMinimo"),
                        yaPago = resultSet.getBoolean("YaPago"),
                        estadoCobro = resultSet.getString("EstadoCobro"),
                        // Columnas de descuento (BD con módulo Descuentos).
                        // Lectura tolerante: si el SP no las devuelve (BD vieja
                        // sin el script), quedan en null/'0' y la app sigue igual.
                        descuento = runCatching { resultSet.getString("Descuento") }.getOrNull() ?: "0",
                        tipoDescuento = runCatching { resultSet.getString("TipoDescuento") }.getOrNull(),
                        valorDescuento = runCatching { resultSet.getDouble("ValorDescuento") }.getOrNull() ?: 0.0,
                        montoSinDescuento = runCatching { resultSet.getDouble("MontoSinDescuento") }.getOrNull(),
                        // Columnas TR (solo presentes en tickets de tarjeta
                        // recargable; en tickets normales vienen NULL)
                        saldoTarjeta = runCatching {
                            resultSet.getBigDecimal("SaldoTarjeta")?.toDouble()
                        }.getOrNull(),
                        montoDebitar = runCatching {
                            resultSet.getBigDecimal("MontoDebitar")?.toDouble()
                        }.getOrNull(),
                        montoEnCaja = runCatching {
                            resultSet.getBigDecimal("MontoEnCaja")?.toDouble()
                        }.getOrNull(),
                        fondosSuficientes = runCatching {
                            if (resultSet.getObject("FondosSuficientes") == null) null
                            else resultSet.getBoolean("FondosSuficientes")
                        }.getOrNull(),
                        mensajeTarjeta = runCatching { resultSet.getString("MensajeTarjeta") }.getOrNull()
                    )

                    resultSet.close()
                    callableStatement.close()

                    Log.d(TAG, "✓ Monto calculado: ${calculoMonto.montoCalculado} - Estado: ${calculoMonto.estadoCobro}")
                    CalculoMontoResult.Success(calculoMonto)
                } else {
                    resultSet.close()
                    callableStatement.close()
                    CalculoMontoResult.Error("No se pudo calcular el monto")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al calcular monto", e)
                CalculoMontoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al calcular monto", e)
                CalculoMontoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Espacios del parqueo: total configurado, vehículos dentro y
     * disponibles, con el estado de capacidad calculado por el SP.
     * SP: IOT_sp_ObtenerEspaciosDisponibles (sin parámetros).
     */
    suspend fun obtenerEspaciosDisponibles(): EspaciosResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()
                    ?: return@withContext EspaciosResult.Error("No se pudo conectar a la base de datos")

                val sql = "{CALL dbo.IOT_sp_ObtenerEspaciosDisponibles}"
                val callableStatement = connection.prepareCall(sql)
                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val espacios = EspaciosInfo(
                        totalEspacios = resultSet.getInt("TotalEspacios"),
                        vehiculosDentro = resultSet.getInt("VehiculosDentro"),
                        espaciosDisponibles = resultSet.getInt("EspaciosDisponibles"),
                        estadoCapacidad = resultSet.getString("EstadoCapacidad") ?: ""
                    )
                    resultSet.close()
                    callableStatement.close()

                    Log.d(TAG, "✓ Espacios: ${espacios.espaciosDisponibles}/${espacios.totalEspacios} (${espacios.estadoCapacidad})")
                    EspaciosResult.Success(espacios)
                } else {
                    resultSet.close()
                    callableStatement.close()
                    EspaciosResult.Error("No se pudo obtener la ocupación")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al obtener espacios", e)
                EspaciosResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al obtener espacios", e)
                EspaciosResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    suspend fun incrementarBitCopy(codigoBarras: String): DatabaseResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext DatabaseResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_IncrementarBitCopy(?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, codigoBarras)

                val resultSet = callableStatement.executeQuery()

                var nuevoBitCopy = 0
                if (resultSet.next()) {
                    nuevoBitCopy = resultSet.getInt("NuevoBitCopy")
                }

                resultSet.close()
                callableStatement.close()

                Log.d(TAG, "✓ bitCopy incrementado - Código: $codigoBarras, Nuevo valor: $nuevoBitCopy")
                DatabaseResult.Success("Reimpresiones: $nuevoBitCopy")

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al incrementar bitCopy", e)
                DatabaseResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al incrementar bitCopy", e)
                DatabaseResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    suspend fun obtenerTarifa(): TarifaResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext TarifaResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = """
                SELECT TOP 1 
                    ISNULL(Precio1Hora, 1.25) as Precio1Hora,
                    ISNULL(Precio2Horas, 2.50) as Precio2Horas,
                    ISNULL(PrecioDiaCompleto, 3.75) as PrecioDiaCompleto,
                    ISNULL(strRateKey, 'A') as strRateKey
                FROM dbo.IOT_Tarifas 
                WHERE Activa = 1
            """

                val statement = connection.createStatement()
                val resultSet = statement.executeQuery(sql)

                if (resultSet.next()) {
                    val tarifa = Tarifa(
                        precio1Hora = resultSet.getDouble("Precio1Hora"),
                        precio2Horas = resultSet.getDouble("Precio2Horas"),
                        precioDiaCompleto = resultSet.getDouble("PrecioDiaCompleto"),
                        strRateKey = resultSet.getString("strRateKey") ?: "A"
                    )

                    resultSet.close()
                    statement.close()

                    TarifaResult.Success(tarifa)
                } else {
                    resultSet.close()
                    statement.close()

                    TarifaResult.Success(Tarifa())
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error al obtener tarifa", e)
                TarifaResult.Success(Tarifa())
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    suspend fun registrarSalidaYReingresoPorGracia(
        placa: String,
        idDispositivoSalida: String
    ): ReingresoPorGraciaResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext ReingresoPorGraciaResult.Error(
                        "No se pudo conectar a la base de datos"
                    )
                }

                val sql = "{CALL dbo.IOT_sp_RegistrarSalidaYReingresoPorGracia(?, ?)}"
                val callableStatement = connection.prepareCall(sql)

                callableStatement.setString(1, placa)
                callableStatement.setString(2, idDispositivoSalida)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje")

                    if (exitoso == 1) {
                        val idRegistroAnterior = resultSet.getInt("IdRegistroAnterior")
                        val idNuevoRegistro = resultSet.getInt("IdNuevoRegistro")
                        val codigoBarrasAnterior = resultSet.getString("CodigoBarrasAnterior")
                        val nuevoCodigoBarras = resultSet.getString("NuevoCodigoBarras")

                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✓ Salida y reingreso registrados - Placa: $placa")
                        Log.d(TAG, "  Registro anterior cerrado: $idRegistroAnterior")
                        Log.d(TAG, "  Nuevo registro creado: $idNuevoRegistro (strRateKey=X)")

                        return@withContext ReingresoPorGraciaResult.Success(
                            mensaje = mensaje,
                            idRegistroAnterior = idRegistroAnterior,
                            idNuevoRegistro = idNuevoRegistro,
                            codigoBarrasAnterior = codigoBarrasAnterior,
                            nuevoCodigoBarras = nuevoCodigoBarras
                        )
                    } else {
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✗ Error en reingreso: $mensaje")
                        return@withContext ReingresoPorGraciaResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    return@withContext ReingresoPorGraciaResult.Error(
                        "No se obtuvo respuesta del procedimiento"
                    )
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al registrar salida y reingreso", e)
                return@withContext ReingresoPorGraciaResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al registrar salida y reingreso", e)
                return@withContext ReingresoPorGraciaResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }
    /**
     * Registra una salida sin cobro (cortesía) usando IOT_sp_RegistrarSalidaSinCobro
     * Cambia la tarifa a Z ($0.00) y registra la salida
     */
    suspend fun registrarSalidaSinCobro(
        placa: String,
        idDispositivo: String,
        idOperador: Int,
        motivo: String = "Cortesía"
    ): SalidaSinCobroResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext SalidaSinCobroResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_RegistrarSalidaSinCobro(?, ?, ?, ?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, placa)
                callableStatement.setString(2, idDispositivo)
                callableStatement.setInt(3, idOperador)
                callableStatement.setString(4, motivo)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje")

                    if (exitoso == 1) {
                        val idVehiculo = resultSet.getInt("IdVehiculo")
                        val idDispositivoSalida = resultSet.getString("IdDispositivoSalida") ?: idDispositivo

                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✓ Salida sin cobro registrada - Placa: $placa")
                        SalidaSinCobroResult.Success(mensaje, idVehiculo, idDispositivoSalida)
                    } else {
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✗ Error en salida sin cobro: $mensaje")
                        SalidaSinCobroResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    SalidaSinCobroResult.Error("No se obtuvo respuesta del servidor")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al registrar salida sin cobro", e)
                SalidaSinCobroResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al registrar salida sin cobro", e)
                SalidaSinCobroResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }
    /**
     * Registra un pago sin cobro (cortesía) usando IOT_sp_MarcarPagoSinCobro
     * Cambia la tarifa a Z ($0.00) y marca como pagado
     * NO registra salida, NO abre pluma - eso lo hace el operador después
     */
    suspend fun marcarPagoSinCobro(
        placa: String,
        idPayDevice: Int,
        idOperador: Int,
        motivo: String = "Cortesía"
    ): PagoSinCobroResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext PagoSinCobroResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_MarcarPagoSinCobro(?, ?, ?, ?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, placa)
                callableStatement.setInt(2, idPayDevice)
                callableStatement.setInt(3, idOperador)
                callableStatement.setString(4, motivo)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje")

                    if (exitoso == 1) {
                        val idVehiculo = resultSet.getInt("IdVehiculo")
                        val idPayDeviceResult = resultSet.getInt("IdPayDevice")

                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✓ Pago sin cobro registrado - Placa: $placa, IdPayDevice: $idPayDeviceResult")
                        PagoSinCobroResult.Success(mensaje, idVehiculo, idPayDeviceResult)
                    } else {
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✗ Error en pago sin cobro: $mensaje")
                        PagoSinCobroResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    PagoSinCobroResult.Error("No se obtuvo respuesta del servidor")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al registrar pago sin cobro", e)
                PagoSinCobroResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al registrar pago sin cobro", e)
                PagoSinCobroResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Genera un Ticket Extraviado (tarifa 'E', $10 fijo) — usado cuando un
     * cliente perdió su ticket original. No pide placa: el SP genera su
     * propio código (que queda como Placa Y CodigoBarras a la vez, igual
     * que las entradas normales desde el fix de RegistrarEntradaApp).
     */
    suspend fun crearTicketExtraviado(idDispositivo: String, idOperador: Int): TicketExtraviadoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext TicketExtraviadoResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_CrearTicketExtraviado(?, ?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, idDispositivo)
                callableStatement.setInt(2, idOperador)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje")

                    if (exitoso == 1) {
                        val id = resultSet.getInt("Id")
                        val codigo = resultSet.getString("CodigoBarras")
                        val monto = resultSet.getBigDecimal("Monto")?.toDouble() ?: 10.0

                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✓ Ticket extraviado creado: $codigo - $$monto")
                        TicketExtraviadoResult.Success(id, codigo, monto, mensaje)
                    } else {
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✗ Error al crear ticket extraviado: $mensaje")
                        TicketExtraviadoResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    TicketExtraviadoResult.Error("No se obtuvo respuesta del procedimiento")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al crear ticket extraviado", e)
                TicketExtraviadoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al crear ticket extraviado", e)
                TicketExtraviadoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }

    /**
     * Igual que crearTicketExtraviado() pero para vehículos pesados
     * (tarifa 'EP', $25 fijo).
     */
    suspend fun crearTicketExtraviadoPesado(idDispositivo: String, idOperador: Int): TicketExtraviadoResult {
        return withContext(Dispatchers.IO) {
            var connection: Connection? = null
            try {
                connection = dbHelper.getConnection()

                if (connection == null) {
                    return@withContext TicketExtraviadoResult.Error("No se pudo conectar a la base de datos")
                }

                val sql = "{CALL dbo.IOT_sp_CrearTicketExtraviadoPesado(?, ?)}"
                val callableStatement = connection.prepareCall(sql)
                callableStatement.setString(1, idDispositivo)
                callableStatement.setInt(2, idOperador)

                val resultSet = callableStatement.executeQuery()

                if (resultSet.next()) {
                    val exitoso = resultSet.getInt("Exitoso")
                    val mensaje = resultSet.getString("Mensaje")

                    if (exitoso == 1) {
                        val id = resultSet.getInt("Id")
                        val codigo = resultSet.getString("CodigoBarras")
                        val monto = resultSet.getBigDecimal("Monto")?.toDouble() ?: 25.0

                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✓ Ticket extraviado pesado creado: $codigo - $$monto")
                        TicketExtraviadoResult.Success(id, codigo, monto, mensaje)
                    } else {
                        resultSet.close()
                        callableStatement.close()

                        Log.d(TAG, "✗ Error al crear ticket extraviado pesado: $mensaje")
                        TicketExtraviadoResult.Error(mensaje)
                    }
                } else {
                    resultSet.close()
                    callableStatement.close()
                    TicketExtraviadoResult.Error("No se obtuvo respuesta del procedimiento")
                }

            } catch (e: SQLException) {
                Log.e(TAG, "Error SQL al crear ticket extraviado pesado", e)
                TicketExtraviadoResult.Error("Error SQL: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "Error al crear ticket extraviado pesado", e)
                TicketExtraviadoResult.Error("Error: ${e.message}")
            } finally {
                dbHelper.closeConnection(connection)
            }
        }
    }
}

// ===== DATA CLASSES =====

data class VehiculoDB(
    val id: Int,
    val placa: String,
    val fechaEntrada: Date,
    val codigoBarras: String,
    val estado: String,
    val bitPaid: Int = 0,
    val fechaPago: Date? = null,
    val monto: Double = 0.0,
    val strRateKey: String = "A",
    val tiempoEstancia: Int = 0,
    val operationType: Int = 1  // 1=Efectivo, 2=Tarjeta, 3=Cortesía (usado en reimpresión de factura)
) {
    fun estaPagado(): Boolean = bitPaid == 1 && monto > 0.0
    fun tieneMontoRegistrado(): Boolean = monto > 0.0
}

data class CalculoMonto(
    val tiempoTotalMinutos: Int,
    val tiempoCobrableMinutos: Int,
    val montoCalculado: Double,
    val precioPorHora: Double,
    val precioMinimo: Double,
    val yaPago: Boolean,
    val estadoCobro: String,
    // Campos del módulo de descuentos (aditivos; default = sin descuento)
    val descuento: String = "0",
    val tipoDescuento: String? = null,
    val valorDescuento: Double = 0.0,
    val montoSinDescuento: Double? = null,
    // Campos del módulo Tarjetas Recargables (aditivos; solo los llena
    // el SP cuando el ticket es TR — placa = código de tarjeta)
    val saldoTarjeta: Double? = null,
    val montoDebitar: Double? = null,
    val montoEnCaja: Double? = null,
    val fondosSuficientes: Boolean? = null,
    val mensajeTarjeta: String? = null
) {
    /** true si el ticket tiene un código de descuento aplicado */
    fun tieneDescuento(): Boolean = !descuento.isNullOrBlank() && descuento != "0"

    /** true si el ticket es de tarjeta recargable (el SP devuelve SaldoTarjeta) */
    fun esTarjetaTR(): Boolean = saldoTarjeta != null
}

data class Tarifa(
    val precio1Hora: Double = 1.25,
    val precio2Horas: Double = 2.50,
    val precioDiaCompleto: Double = 3.75,
    val strRateKey: String = "A"
) {
    val precioPorHora: Double
        get() = precio1Hora

    val precioMinimo: Double
        get() = precio1Hora
}

/**
 *  Data class para detalles de tarifa
 */
data class TarifaDetalle(
    val id: Int,
    val tipoTarifa: String,
    val strRateKey: String,
    val tipoVehiculo: String,
    val precioPorHora: Double,
    val precio1Hora: Double,
    val precio2Horas: Double,
    val precioDiaCompleto: Double,
    val precioMax: Double,
    val cobroIndefinido: Boolean,
    val modoCobroTexto: String,
    val descripcion: String
)

/**
 * Datos del sitio (tabla IOT_ControlDeSitio), usados para que los
 * tickets impresos ya no tengan el nombre del lugar quemado en el código.
 */
data class ConfigSitio(
    val nombreComercial: String,
    val razonSocial: String? = null,
    val direccion: String? = null,
    val municipio: String? = null,
    val departamento: String? = null,
    val telefono: String? = null
)

// ===== SEALED CLASSES =====

sealed class DatabaseResult {
    data class Success(val message: String) : DatabaseResult()
    data class Error(val message: String) : DatabaseResult()
}

sealed class PagoResult {
    data class Success(
        val mensaje: String,
        val idVehiculo: Int,
        val montoRegistrado: Double
    ) : PagoResult()

    data class Error(val message: String) : PagoResult()
}

sealed class CalculoMontoResult {
    data class Success(val calculo: CalculoMonto) : CalculoMontoResult()
    data class Error(val message: String) : CalculoMontoResult()
}

sealed class SalidaResult {
    data class Success(val message: String, val idDispositivoSalida: String) : SalidaResult()
    data class Error(val message: String) : SalidaResult()
}

sealed class VehiculoResult {
    data class Found(val vehiculo: VehiculoDB) : VehiculoResult()
    object NotFound : VehiculoResult()
    data class Error(val message: String) : VehiculoResult()
}

sealed class TarifaResult {
    data class Success(val tarifa: Tarifa) : TarifaResult()
    data class Error(val message: String) : TarifaResult()
}

data class EspaciosInfo(
    val totalEspacios: Int,
    val vehiculosDentro: Int,
    val espaciosDisponibles: Int,
    val estadoCapacidad: String   // DISPONIBLE / CASI_LLENO / LLENO
)

sealed class EspaciosResult {
    data class Success(val espacios: EspaciosInfo) : EspaciosResult()
    data class Error(val message: String) : EspaciosResult()
}

sealed class ReingresoPorGraciaResult {
    data class Success(
        val mensaje: String,
        val idRegistroAnterior: Int,
        val idNuevoRegistro: Int,
        val codigoBarrasAnterior: String,
        val nuevoCodigoBarras: String
    ) : ReingresoPorGraciaResult()

    data class Error(val message: String) : ReingresoPorGraciaResult()
}

sealed class RegistroEntradaResult {
    data class Success(
        val id: Int,
        val codigoBarras: String
    ) : RegistroEntradaResult()

    data class Error(val message: String) : RegistroEntradaResult()
}

/**
 *  Resultado de consulta de modo de cobro
 */
sealed class ModoCobroResult {
    data class Success(val cobroIndefinido: Boolean, val modoTexto: String) : ModoCobroResult()
    data class Error(val message: String) : ModoCobroResult()
}

/**
 *  Resultado de lista de tarifas
 */
sealed class ListaTarifasResult {
    data class Success(val tarifas: List<TarifaDetalle>) : ListaTarifasResult()
    data class Error(val message: String) : ListaTarifasResult()
}

sealed class ConfigSitioResult {
    data class Success(val config: ConfigSitio) : ConfigSitioResult()
    data class Error(val message: String) : ConfigSitioResult()
}

/**
 * Resultado de salida sin cobro
 */
sealed class SalidaSinCobroResult {
    data class Success(
        val mensaje: String,
        val idVehiculo: Int,
        val idDispositivoSalida: String
    ) : SalidaSinCobroResult()

    data class Error(val message: String) : SalidaSinCobroResult()
}
/**
 * Resultado de pago sin cobro (cortesía)
 */
sealed class PagoSinCobroResult {
    data class Success(
        val mensaje: String,
        val idVehiculo: Int,
        val idPayDevice: Int
    ) : PagoSinCobroResult()

    data class Error(val message: String) : PagoSinCobroResult()
}

/**
 * Resultado de crear un ticket extraviado (normal o pesado)
 */
sealed class TicketExtraviadoResult {
    data class Success(
        val id: Int,
        val codigo: String,
        val monto: Double,
        val mensaje: String
    ) : TicketExtraviadoResult()

    data class Error(val message: String) : TicketExtraviadoResult()
}