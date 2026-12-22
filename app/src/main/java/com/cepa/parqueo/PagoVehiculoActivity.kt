package com.cepa.parqueo

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import android.text.InputType
import android.widget.EditText
import com.cepa.parqueo.database.DescuentoRepository
import com.cepa.parqueo.database.DescuentoResult
import com.cepa.parqueo.database.PagoTarjetaRecargableResult
import com.cepa.parqueo.database.TarjetaRecargableRepository
import com.cepa.parqueo.database.TipoDescuento
import com.cepa.parqueo.database.TiposDescuentoResult
import com.cepa.parqueo.database.VehiculoDB
import com.cepa.parqueo.database.VehiculoRepository
import com.cepa.parqueo.databinding.ActivityPagoVehiculoBinding
import com.cepa.parqueo.printer.PagoTicketPrinter
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Activity para procesar el pago de un vehículo desde la app
 * VERSIÓN 4: Solo imprime ticket cuando hay pago real (no en periodo de gracia)
 */
class PagoVehiculoActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPagoVehiculoBinding
    private lateinit var vehiculoRepository: VehiculoRepository
    private lateinit var descuentoRepository: DescuentoRepository
    private lateinit var tarjetaRepository: TarjetaRecargableRepository

    private lateinit var vehiculo: VehiculoDB
    private var montoCalculado: Double = 0.0
    private var tiempoTotalMinutos: Int = 0
    private var tiempoCobrableMinutos: Int = 0
    private var estadoCobro: String = ""
    private var strRateKey: String = "A"
    private var operationType: Int = 1  // 1=Efectivo (default), 2=Tarjeta
    private var esUsuarioCaja: Boolean = false
    private var nombreOperador: String = ""
    private var idOperador: Int = 0
    private var idDispositivo: String = ""
    private var esTarjetaTR: Boolean = false

    // Descuentos
    private var userType: UserType = UserType.OPERADOR
    private var yaPago: Boolean = false
    private var descuentoAplicado: String = "0"
    private var tiposDescuentoCache: List<TipoDescuento>? = null

    companion object {
        private const val TAG = "PagoVehiculo"
        private const val REQUEST_CODE_CONFIRMACION = 200
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPagoVehiculoBinding.inflate(layoutInflater)
        setContentView(binding.root)

        vehiculoRepository = VehiculoRepository(this)
        descuentoRepository = DescuentoRepository(this)
        tarjetaRepository = TarjetaRecargableRepository(this)

        cargarDatosSesion()
        cargarDatosIntent()
        setupUI()
        cargarCalculoMonto()
    }

    private fun cargarDatosSesion() {
        val sharedPref = getSharedPreferences("ParkingSession", MODE_PRIVATE)
        nombreOperador = sharedPref.getString("nombre_completo", "Operador") ?: "Operador"
        idOperador = sharedPref.getInt("id_operador", 0)
        userType = runCatching {
            UserType.valueOf(sharedPref.getString("userType", null) ?: "OPERADOR")
        }.getOrDefault(UserType.OPERADOR)

        val devicePref = getSharedPreferences("DeviceConfig", MODE_PRIVATE)
        idDispositivo = devicePref.getString("id_dispositivo", null) ?: "POS-001"
    }

    private fun cargarDatosIntent() {
        val vehiculoId = intent.getIntExtra("VEHICULO_ID", -1)
        val placa = intent.getStringExtra("VEHICULO_PLACA") ?: ""
        val fechaEntrada = intent.getLongExtra("VEHICULO_FECHA", 0)
        val codigoBarras = intent.getStringExtra("VEHICULO_CODIGO") ?: ""
        val bitPaid = intent.getIntExtra("BIT_PAID", 0)
        val monto = intent.getDoubleExtra("MONTO", 0.0)
        val fechaPago = intent.getLongExtra("FECHA_PAGO", 0L)
        esUsuarioCaja = intent.getBooleanExtra("ES_USUARIO_CAJA", false)

        vehiculo = VehiculoDB(
            id = vehiculoId,
            placa = placa,
            fechaEntrada = Date(fechaEntrada),
            codigoBarras = codigoBarras,
            estado = "DENTRO",
            bitPaid = bitPaid,
            fechaPago = if (fechaPago > 0) Date(fechaPago) else null,
            monto = monto
        )

        Log.d(TAG, "Es usuario CAJA: $esUsuarioCaja")
    }

    private fun setupUI() {
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Procesar Pago"

        binding.btnCancelar.setOnClickListener {
            finish()
        }

        binding.btnProcesarPago.setOnClickListener {
            procesarPago()
        }

        binding.btnDescuento.setOnClickListener {
            mostrarDialogoDescuento()
        }

        // Cobro: rol (matriz) ∩ dispositivo (flag PermiteCobro).
        // Sin permiso, el botón desaparece — las salidas sin cobro
        // o por gracia se gestionan desde la pantalla de Salida.
        val dm = com.cepa.parqueo.database.DispositivoManager(this)
        if (!dm.permiteCobro() || !userType.canCharge()) {
            binding.btnProcesarPago.visibility = View.GONE
            Toast.makeText(
                this,
                "Este dispositivo/usuario no tiene permitido cobrar",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun cargarCalculoMonto() {
        binding.progressBar.visibility = View.VISIBLE
        binding.btnProcesarPago.isEnabled = false

        lifecycleScope.launch {
            when (val result = vehiculoRepository.calcularMonto(vehiculo.placa)) {
                is com.cepa.parqueo.database.CalculoMontoResult.Success -> {
                    val calculo = result.calculo

                    montoCalculado = calculo.montoCalculado
                    tiempoTotalMinutos = calculo.tiempoTotalMinutos
                    tiempoCobrableMinutos = calculo.tiempoCobrableMinutos
                    estadoCobro = calculo.estadoCobro
                    yaPago = calculo.yaPago
                    descuentoAplicado = calculo.descuento
                    esTarjetaTR = calculo.esTarjetaTR()

                    strRateKey = obtenerStrRateKey()

                    mostrarInformacion(calculo)
                    actualizarSeccionDescuento(calculo)
                    actualizarInfoTarjeta(calculo)

                    binding.progressBar.visibility = View.GONE
                    binding.btnProcesarPago.isEnabled = true
                }
                is com.cepa.parqueo.database.CalculoMontoResult.Error -> {
                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "Error al calcular monto: ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()
                    binding.progressBar.visibility = View.GONE
                    finish()
                }
            }
        }
    }

    private suspend fun obtenerStrRateKey(): String {
        return when (val result = vehiculoRepository.obtenerTarifa()) {
            is com.cepa.parqueo.database.TarifaResult.Success -> "A"
            is com.cepa.parqueo.database.TarifaResult.Error -> "A"
        }
    }

    private fun mostrarInformacion(calculo: com.cepa.parqueo.database.CalculoMonto) {
        val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

        binding.tvPlaca.text = vehiculo.placa
        binding.tvFechaEntrada.text = dateFormat.format(vehiculo.fechaEntrada)

        val totalHoras = calculo.tiempoTotalMinutos / 60
        val totalMinutos = calculo.tiempoTotalMinutos % 60
        binding.tvTiempoTotal.text = if (totalHoras > 0) {
            "$totalHoras h $totalMinutos min"
        } else {
            "$totalMinutos minutos"
        }

        val cobrableHoras = calculo.tiempoCobrableMinutos / 60
        val cobrableMinutos = calculo.tiempoCobrableMinutos % 60
        binding.tvTiempoCobrable.text = if (cobrableHoras > 0) {
            "$cobrableHoras h $cobrableMinutos min"
        } else {
            "$cobrableMinutos minutos"
        }

        binding.tvMonto.text = String.format("$%.2f", calculo.montoCalculado)

        binding.tvTarifa.text = buildString {
            append("1h: ${String.format("%.2f", calculo.precioPorHora)}")
            append(" | 2h: $2.50")
            append(" | +2h: $3.75/día")
        }

        mostrarEstadoCobro(calculo)
    }

    /**
     * Muestra/oculta la línea de descuento y el botón según rol y estado.
     * Solo CAJA/ADMINISTRADOR ven el botón, y solo si el ticket no ha pagado.
     */
    private fun actualizarSeccionDescuento(calculo: com.cepa.parqueo.database.CalculoMonto) {
        if (calculo.tieneDescuento()) {
            val detalle = when (calculo.tipoDescuento) {
                "PORCENTAJE" -> "${calculo.valorDescuento.toInt()}%"
                "TIEMPO" -> "-${calculo.valorDescuento.toInt()} min"
                else -> ""
            }
            val antes = calculo.montoSinDescuento?.let {
                " (antes: ${String.format("$%.2f", it)})"
            } ?: ""
            binding.tvDescuento.text = "🎟 Descuento ${calculo.descuento} $detalle$antes"
            binding.tvDescuento.visibility = View.VISIBLE
        } else {
            binding.tvDescuento.visibility = View.GONE
        }

        // Botón visible solo para CAJA/ADMIN y mientras el ticket no tenga pago
        val puedeDescuento = userType.canApplyDiscount() && !yaPago
        binding.btnDescuento.visibility = if (puedeDescuento) View.VISIBLE else View.GONE
        binding.btnDescuento.text = if (calculo.tieneDescuento()) {
            "Cambiar Descuento"
        } else {
            "Aplicar Descuento"
        }
    }

    /**
     * Línea informativa para tickets de tarjeta recargable (placa = código):
     * saldo actual, cuánto se debita y cuánto se cobra en caja.
     * El débito real lo hace IOT_sp_RegistrarPagoDesdeApp internamente.
     */
    private fun actualizarInfoTarjeta(calculo: com.cepa.parqueo.database.CalculoMonto) {
        if (!calculo.esTarjetaTR()) {
            binding.tvTarjetaInfo.visibility = View.GONE
            return
        }

        val saldo = calculo.saldoTarjeta?.let { String.format("$%.2f", it) } ?: "-"
        val debito = calculo.montoDebitar?.let { String.format("$%.2f", it) } ?: "-"
        val caja = calculo.montoEnCaja?.let { String.format("$%.2f", it) } ?: "-"
        val sinFondos = calculo.fondosSuficientes == false

        binding.tvTarjetaInfo.text = buildString {
            append("🪪 Tarjeta recargable · saldo $saldo · débito $debito · en caja $caja")
            if (sinFondos && !calculo.mensajeTarjeta.isNullOrBlank()) {
                append("\n⚠ ${calculo.mensajeTarjeta}")
            }
        }
        binding.tvTarjetaInfo.setTextColor(
            ContextCompat.getColor(
                this,
                if (sinFondos) android.R.color.holo_red_light else R.color.brand_primary_light
            )
        )
        binding.tvTarjetaInfo.visibility = View.VISIBLE
    }

    /**
     * Diálogo con el catálogo de descuentos activos + opción de quitar el actual.
     */
    private fun mostrarDialogoDescuento() {
        binding.btnDescuento.isEnabled = false

        lifecycleScope.launch {
            val tipos = tiposDescuentoCache ?: run {
                when (val result = descuentoRepository.listarTiposDescuentos()) {
                    is TiposDescuentoResult.Success -> result.tipos.also { tiposDescuentoCache = it }
                    is TiposDescuentoResult.Error -> {
                        Toast.makeText(
                            this@PagoVehiculoActivity,
                            "Error al cargar descuentos: ${result.message}",
                            Toast.LENGTH_LONG
                        ).show()
                        binding.btnDescuento.isEnabled = true
                        return@launch
                    }
                }
            }

            binding.btnDescuento.isEnabled = true

            if (tipos.isEmpty()) {
                Toast.makeText(
                    this@PagoVehiculoActivity,
                    "No hay descuentos configurados",
                    Toast.LENGTH_SHORT
                ).show()
                return@launch
            }

            val opciones = tipos.map { it.etiqueta() }.toMutableList()
            if (descuentoAplicado != "0") {
                opciones.add("✖ Quitar descuento ($descuentoAplicado)")
            }

            AlertDialog.Builder(this@PagoVehiculoActivity)
                .setTitle("Descuento para ${vehiculo.placa}")
                .setItems(opciones.toTypedArray()) { _, which ->
                    if (which < tipos.size) {
                        aplicarDescuentoSeleccionado(tipos[which])
                    } else {
                        quitarDescuentoActual()
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun aplicarDescuentoSeleccionado(tipo: TipoDescuento) {
        binding.btnDescuento.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            when (val result = descuentoRepository.aplicarDescuento(
                placa = vehiculo.placa,
                codigo = tipo.codigo,
                nombreOperador = nombreOperador,
                idDispositivo = idDispositivo
            )) {
                is DescuentoResult.Success -> {
                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✓ ${result.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                    // Recalcular monto con el descuento ya aplicado
                    cargarCalculoMonto()
                }
                is DescuentoResult.Error -> {
                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✗ ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            binding.btnDescuento.isEnabled = true
            binding.progressBar.visibility = View.GONE
        }
    }

    private fun quitarDescuentoActual() {
        binding.btnDescuento.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            when (val result = descuentoRepository.quitarDescuento(
                placa = vehiculo.placa,
                nombreOperador = nombreOperador,
                idDispositivo = idDispositivo
            )) {
                is DescuentoResult.Success -> {
                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✓ ${result.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                    cargarCalculoMonto()
                }
                is DescuentoResult.Error -> {
                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✗ ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }

            binding.btnDescuento.isEnabled = true
            binding.progressBar.visibility = View.GONE
        }
    }

    private fun mostrarEstadoCobro(calculo: com.cepa.parqueo.database.CalculoMonto) {
        when (calculo.estadoCobro) {
            "GRACIA_ENTRADA" -> {
                binding.cardEstado.setCardBackgroundColor(
                    ContextCompat.getColor(this, android.R.color.holo_green_light)
                )
                binding.tvEstadoTitulo.text = "✓ DENTRO DE PERÍODO DE GRACIA"
                binding.tvEstadoMensaje.text =
                    "Los primeros 15 minutos son gratuitos.\nNo hay cargo por este vehículo."
                binding.btnProcesarPago.text = "Continuar Sin Cobro"
                binding.btnProcesarPago.isEnabled = true
                montoCalculado = 0.0
            }

            "GRACIA_SALIDA" -> {
                binding.cardEstado.setCardBackgroundColor(
                    ContextCompat.getColor(this, android.R.color.holo_blue_light)
                )
                binding.tvEstadoTitulo.text = "✓ YA PAGÓ - TIEMPO DE GRACIA"
                binding.tvEstadoMensaje.text =
                    "El vehículo ya realizó el pago.\nTiene 15 minutos para salir sin cargo adicional."
                binding.btnProcesarPago.text = "Continuar Sin Cobro"
                binding.btnProcesarPago.isEnabled = true
                montoCalculado = 0.0
            }

            "DEBE_PAGAR" -> {
                binding.cardEstado.setCardBackgroundColor(
                    ContextCompat.getColor(this, android.R.color.holo_orange_dark)
                )

                if (calculo.yaPago) {
                    binding.tvEstadoTitulo.text = "⚠ TIEMPO DE GRACIA EXCEDIDO"
                    binding.tvEstadoMensaje.text =
                        "El vehículo ya pagó anteriormente.\n" +
                                "Ha excedido el tiempo de gracia de 15 minutos.\n" +
                                "Se debe cobrar el tiempo adicional."
                } else {
                    binding.tvEstadoTitulo.text = "💵 COBRO REQUERIDO"
                    binding.tvEstadoMensaje.text =
                        "El vehículo debe pagar antes de salir.\n" +
                                "Después del pago tiene 15 minutos para salir."
                }

                binding.btnProcesarPago.text = "Procesar Pago ($${String.format("%.2f", calculo.montoCalculado)})"
                binding.btnProcesarPago.isEnabled = true
            }

            else -> {
                binding.cardEstado.setCardBackgroundColor(
                    ContextCompat.getColor(this, android.R.color.holo_green_dark)
                )
                binding.tvEstadoTitulo.text = "✓ SIN CARGO"
                binding.tvEstadoMensaje.text = "No hay cargo para este vehículo."
                binding.btnProcesarPago.text = "Continuar Sin Cobro"
                binding.btnProcesarPago.isEnabled = true
                montoCalculado = 0.0
            }
        }
    }

    private fun procesarPago() {
        //  Si es periodo de gracia, NO pedir método de pago, solo continuar
        if (montoCalculado <= 0) {
            ejecutarRegistroPagoGratis()
            return
        }
        //  Solo mostrar selector de método cuando HAY monto a cobrar
        mostrarSelectorMetodoPago()
    }

    private fun mostrarSelectorMetodoPago() {
        val opciones = mutableListOf(
            "💵 Efectivo (Cash)",
            "💳 Tarjeta de Crédito"
        )
        // "Tarjeta Recargable" solo para tickets normales: en tickets TR el
        // débito del saldo ya ocurre dentro del flujo de pago normal.
        val idxTarjeta = if (!esTarjetaTR) {
            opciones.add("🪪 Tarjeta Recargable (saldo)")
            opciones.size - 1
        } else -1

        AlertDialog.Builder(this)
            .setTitle("Seleccionar Método de Pago")
            .setItems(opciones.toTypedArray()) { _, which ->
                if (which == idxTarjeta) {
                    mostrarDialogoTarjetaRecargable()
                    return@setItems
                }
                operationType = when (which) {
                    0 -> 1
                    1 -> 2
                    else -> 1
                }
                mostrarConfirmacionPago()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /**
     * Pide el código de la tarjeta recargable para pagar el ticket completo
     * con su saldo (débito TODO-o-NADA vía IOT_sp_PagarConTarjetaRecargable).
     */
    private fun mostrarDialogoTarjetaRecargable() {
        val pad = (18 * resources.displayMetrics.density).toInt()
        val input = EditText(this).apply {
            hint = "Código de tarjeta (ej: TR-001)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setPadding(pad, pad, pad, pad)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Pago con Tarjeta Recargable")
            .setMessage(
                "Se debitará ${String.format("$%.2f", montoCalculado)} del saldo de la tarjeta.\n\n" +
                        "La tarjeta debe cubrir el total; si no alcanza, cobra en otro método o recárgala en el portal."
            )
            .setView(input)
            .setPositiveButton("Continuar", null)
            .setNegativeButton("Cancelar", null)
            .create()

        dialog.show()
        // Se valida el código vacío sin cerrar el diálogo
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val codigo = input.text.toString().trim().uppercase()
            if (codigo.isEmpty()) {
                input.error = "Ingresa el código de la tarjeta"
                return@setOnClickListener
            }
            dialog.dismiss()
            mostrarConfirmacionPagoTarjeta(codigo)
        }
    }

    private fun mostrarConfirmacionPagoTarjeta(codigoTarjeta: String) {
        val mensaje = buildString {
            append("¿Confirmar pago de ${String.format("$%.2f", montoCalculado)} con tarjeta recargable?\n\n")
            append("Placa: ${vehiculo.placa}\n")
            append("Tiempo cobrable: ${tiempoCobrableMinutos} minutos\n")
            append("Tarjeta: $codigoTarjeta\n")
        }

        AlertDialog.Builder(this)
            .setTitle("Confirmar Pago")
            .setMessage(mensaje)
            .setPositiveButton("Debitar y Pagar") { _, _ ->
                ejecutarPagoTarjetaRecargable(codigoTarjeta)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /**
     * Registra el pago debitando el saldo de la tarjeta recargable — SÍ imprime ticket.
     */
    private fun ejecutarPagoTarjetaRecargable(codigoTarjeta: String) {
        binding.btnProcesarPago.isEnabled = false
        binding.btnCancelar.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            val devicePref = getSharedPreferences("DeviceConfig", MODE_PRIVATE)
            val idNumerico = devicePref.getInt("id_numerico", 3)

            val result = tarjetaRepository.pagarConTarjetaRecargable(
                placa = vehiculo.placa,
                codigoTarjeta = codigoTarjeta,
                idPayDevice = idNumerico,
                idOperador = idOperador
            )

            binding.progressBar.visibility = View.GONE

            when (result) {
                is PagoTarjetaRecargableResult.Success -> {
                    val saldoTxt = result.saldoRestante?.let {
                        "\nSaldo restante: ${String.format("$%.2f", it)}"
                    } ?: ""

                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✓ ${result.mensaje}$saldoTxt",
                        Toast.LENGTH_LONG
                    ).show()

                    Log.d(TAG, "Pago con tarjeta $codigoTarjeta - ID: ${result.idVehiculo}, Monto: ${result.montoCobrado}")

                    //  IMPRIMIR TICKET - pago real
                    imprimirTicketPago(result.montoCobrado, "Tarjeta Recargable $codigoTarjeta")

                    if (esUsuarioCaja) {
                        finalizarParaCaja()
                    } else {
                        irAConfirmacionSalida()
                    }
                }
                is PagoTarjetaRecargableResult.Error -> {
                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✗ ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()

                    binding.btnProcesarPago.isEnabled = true
                    binding.btnCancelar.isEnabled = true
                }
            }
        }
    }

    private fun mostrarConfirmacionPago() {
        val metodoTexto = when (operationType) {
            1 -> "💵 Efectivo"
            2 -> "💳 Tarjeta de Crédito"
            else -> "Efectivo"
        }

        val mensaje = buildString {
            append("¿Confirmar pago de ${String.format("%.2f", montoCalculado)}?\n\n")
            append("Placa: ${vehiculo.placa}\n")
            append("Tiempo cobrable: ${tiempoCobrableMinutos} minutos\n")
            append("Método de pago: $metodoTexto\n")

            if (vehiculo.bitPaid == 1) {
                append("\n⚠ Nota: Este es un cargo adicional por exceder el tiempo de gracia")
            }
        }

        AlertDialog.Builder(this)
            .setTitle("Confirmar Pago")
            .setMessage(mensaje)
            .setPositiveButton("Confirmar Pago") { _, _ ->
                ejecutarRegistroPago()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /**
     * Registra sin cobro (periodo de gracia) - NO imprime ticket
     */
    private fun ejecutarRegistroPagoGratis() {
        binding.btnProcesarPago.isEnabled = false
        binding.btnCancelar.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            val sharedPref = getSharedPreferences("DeviceConfig", MODE_PRIVATE)
            val idNumerico = sharedPref.getInt("id_numerico", 3)

            val result = vehiculoRepository.registrarPagoDesdeApp(
                placa = vehiculo.placa,
                monto = 0.00,
                idPayDevice = idNumerico,
                strRateKey = strRateKey,
                operationType = 1
            )

            binding.progressBar.visibility = View.GONE

            when (result) {
                is com.cepa.parqueo.database.PagoResult.Success -> {
                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✓ Registrado - Sin cobro\n(Período de gracia)",
                        Toast.LENGTH_SHORT
                    ).show()

                    //  NO IMPRIMIR TICKET - Es periodo de gracia

                    if (esUsuarioCaja) {
                        finalizarParaCaja()
                    } else {
                        irAConfirmacionSalida()
                    }
                }
                is com.cepa.parqueo.database.PagoResult.Error -> {
                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✗ Error: ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()

                    binding.btnProcesarPago.isEnabled = true
                    binding.btnCancelar.isEnabled = true
                }
            }
        }
    }

    /**
     * Registra pago real (efectivo o tarjeta) - SÍ imprime ticket
     */
    private fun ejecutarRegistroPago() {
        binding.btnProcesarPago.isEnabled = false
        binding.btnCancelar.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            val sharedPref = getSharedPreferences("DeviceConfig", MODE_PRIVATE)
            val idNumerico = sharedPref.getInt("id_numerico", 3)

            val result = vehiculoRepository.registrarPagoDesdeApp(
                placa = vehiculo.placa,
                monto = montoCalculado,
                idPayDevice = idNumerico,
                strRateKey = strRateKey,
                operationType = operationType
            )

            binding.progressBar.visibility = View.GONE

            when (result) {
                is com.cepa.parqueo.database.PagoResult.Success -> {
                    val metodoTexto = when (operationType) {
                        1 -> "Efectivo"
                        2 -> "Tarjeta"
                        else -> "Efectivo"
                    }

                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✓ Pago registrado correctamente\n" +
                                "Monto: ${String.format("%.2f", result.montoRegistrado)}\n" +
                                "Método: $metodoTexto",
                        Toast.LENGTH_LONG
                    ).show()

                    Log.d(TAG, "Pago registrado - ID: ${result.idVehiculo}, Monto: ${result.montoRegistrado}, Tipo: $operationType")

                    //  IMPRIMIR TICKET - Solo cuando hay pago real
                    imprimirTicketPago(result.montoRegistrado, metodoTexto)

                    if (esUsuarioCaja) {
                        finalizarParaCaja()
                    } else {
                        irAConfirmacionSalida()
                    }
                }
                is com.cepa.parqueo.database.PagoResult.Error -> {
                    Toast.makeText(
                        this@PagoVehiculoActivity,
                        "✗ Error al procesar pago: ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()

                    binding.btnProcesarPago.isEnabled = true
                    binding.btnCancelar.isEnabled = true
                }
            }
        }
    }

    /**
     * Imprimir ticket de pago - Solo para pagos reales (efectivo/tarjeta)
     */
    private fun imprimirTicketPago(monto: Double, metodoPago: String) {
        try {
            val ticketData = PagoTicketData(
                placa = vehiculo.placa,
                fechaEntrada = vehiculo.fechaEntrada,
                fechaPago = Date(),
                tiempoTotalMinutos = tiempoTotalMinutos,
                tiempoCobrableMinutos = tiempoCobrableMinutos,
                monto = monto,
                metodoPago = metodoPago,
                operador = nombreOperador,
                idDispositivo = idDispositivo,
                estadoCobro = estadoCobro
            )

            PagoTicketPrinter.printPagoTicket(this, ticketData)

            Log.d(TAG, "✓ Ticket de pago enviado a impresión")

        } catch (e: Exception) {
            Log.e(TAG, "Error al imprimir ticket de pago", e)
            Toast.makeText(
                this,
                "⚠ Error al imprimir ticket: ${e.message}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun finalizarParaCaja() {
        Toast.makeText(
            this,
            "✓ Pago procesado\nEl operador debe validar la salida.",
            Toast.LENGTH_LONG
        ).show()

        setResult(RESULT_OK)
        finish()
    }

    private fun irAConfirmacionSalida() {
        val intent = Intent(this, SalidaConfirmacionActivity::class.java)

        intent.putExtra("VEHICULO_ID", vehiculo.id)
        intent.putExtra("VEHICULO_PLACA", vehiculo.placa)
        intent.putExtra("VEHICULO_FECHA", vehiculo.fechaEntrada.time)
        intent.putExtra("VEHICULO_CODIGO", vehiculo.codigoBarras)
        intent.putExtra("BIT_PAID", 1)
        intent.putExtra("MONTO", montoCalculado)
        intent.putExtra("FECHA_PAGO", System.currentTimeMillis())
        intent.putExtra("TIEMPO_MINUTOS", tiempoCobrableMinutos)

        startActivityForResult(intent, REQUEST_CODE_CONFIRMACION)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQUEST_CODE_CONFIRMACION) {
            setResult(RESULT_OK)
            finish()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }
}