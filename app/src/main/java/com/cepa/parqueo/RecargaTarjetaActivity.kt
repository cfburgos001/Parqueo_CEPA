package com.cepa.parqueo

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.os.Bundle
import android.view.View
import android.widget.RadioButton
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.cepa.parqueo.database.CrearTarjetaResult
import com.cepa.parqueo.database.InfoTarjeta
import com.cepa.parqueo.database.NivelTarjeta
import com.cepa.parqueo.database.NivelesTarjetaResult
import com.cepa.parqueo.database.RecargaResult
import com.cepa.parqueo.database.SaldoTarjetaResult
import com.cepa.parqueo.database.TarjetaRecargableRepository
import com.cepa.parqueo.databinding.ActivityRecargaTarjetaBinding
import com.cepa.parqueo.printer.TarjetaTicketPrinter
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Gestión de tarjetas recargables desde el dispositivo.
 * Modo RECARGA: código → ficha → monto+método → RecargarTarjeta.
 * Modo NUEVA: formulario → CrearTarjetaRecargable.
 * Ambas operaciones imprimen recibo térmico (TarjetaTicketPrinter).
 * Permiso: CAJA/ADMINISTRADOR (canRechargeCard).
 */
class RecargaTarjetaActivity : DrawerActivity() {

    private lateinit var binding: ActivityRecargaTarjetaBinding
    private lateinit var tarjetaRepository: TarjetaRecargableRepository

    private var idOperador: Int = 0
    private var nombreOperador: String = "Operador"
    private var idDispositivo: String = ""
    private var codigoActual: String = ""
    private var tarjetaActual: InfoTarjeta? = null
    private var nivelesDisponibles: List<NivelTarjeta> = emptyList()
    private var fechaVencSeleccionada: String = ""   // "yyyy-MM-dd" para el SP

    companion object {
        private const val TAG = "RecargaTarjeta"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRecargaTarjetaBinding.inflate(layoutInflater)
        setContentViewWithDrawer(binding.root, R.id.nav_recarga_tarjeta)

        tarjetaRepository = TarjetaRecargableRepository(this)

        val sharedPref = getSharedPreferences("ParkingSession", MODE_PRIVATE)
        idOperador = sharedPref.getInt("id_operador", 0)
        nombreOperador = sharedPref.getString("nombre_completo", "Operador") ?: "Operador"
        val devicePref = getSharedPreferences("DeviceConfig", MODE_PRIVATE)
        idDispositivo = devicePref.getString("id_dispositivo", null) ?: "POS-001"

        supportActionBar?.title = "Tarjetas Recargables"

        // Toggle de modo
        binding.rgModo.setOnCheckedChangeListener { _, checkedId ->
            if (checkedId == R.id.rbModoRecarga) {
                binding.layoutModoRecarga.visibility = View.VISIBLE
                binding.layoutModoCrear.visibility = View.GONE
            } else {
                binding.layoutModoRecarga.visibility = View.GONE
                binding.layoutModoCrear.visibility = View.VISIBLE
                if (nivelesDisponibles.isEmpty()) cargarNiveles()
            }
        }

        binding.btnConsultarTarjeta.setOnClickListener { consultarTarjeta() }
        binding.btnRecargar.setOnClickListener { ejecutarRecarga() }
        binding.btnCrearTarjeta.setOnClickListener { confirmarCreacion() }

        binding.etCodigoTarjeta.setOnEditorActionListener { _, _, _ ->
            consultarTarjeta()
            true
        }

        binding.etNuevoVencimiento.setOnClickListener { mostrarDatePicker() }
    }

    // ==================== MODO RECARGA ====================

    private fun consultarTarjeta() {
        val codigo = binding.etCodigoTarjeta.text.toString().trim().uppercase()
        if (codigo.isEmpty()) {
            binding.tilCodigoTarjeta.error = "Ingresa el código de la tarjeta"
            return
        }
        binding.tilCodigoTarjeta.error = null

        binding.progressBar.visibility = View.VISIBLE
        binding.btnConsultarTarjeta.isEnabled = false
        binding.cardInfoTarjeta.visibility = View.GONE
        binding.cardRecargar.visibility = View.GONE

        lifecycleScope.launch {
            when (val result = tarjetaRepository.consultarSaldo(codigo)) {
                is SaldoTarjetaResult.Success -> {
                    codigoActual = codigo
                    tarjetaActual = result.tarjeta
                    mostrarInfoTarjeta(result.tarjeta)
                }
                is SaldoTarjetaResult.Error -> {
                    tarjetaActual = null
                    Toast.makeText(
                        this@RecargaTarjetaActivity,
                        "✗ ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            binding.progressBar.visibility = View.GONE
            binding.btnConsultarTarjeta.isEnabled = true
        }
    }

    private fun mostrarInfoTarjeta(t: InfoTarjeta) {
        binding.tvInfoTitular.text = t.nombreTitular.ifBlank { t.codigo }
        binding.tvInfoNivel.text = buildString {
            if (t.nivel.isNotBlank()) append("Nivel ${t.nivel}")
            if (t.dentroAhora) append("  ·  🚗 dentro del parqueo")
        }
        binding.tvInfoSaldo.text = String.format("$%.2f", t.saldo)
        binding.tvInfoVencimiento.text = "Vence: ${t.fechaVencimiento}"

        // Badge de estado: VENCIDA > INACTIVA > ACTIVA
        val (texto, color) = when {
            t.vencida -> "VENCIDA" to android.R.color.holo_red_dark
            !t.activa -> "INACTIVA" to android.R.color.holo_red_dark
            else -> "ACTIVA" to R.color.status_success
        }
        binding.tvInfoEstado.text = texto
        binding.tvInfoEstado.backgroundTintList =
            ContextCompat.getColorStateList(this, color)

        binding.cardInfoTarjeta.visibility = View.VISIBLE

        // Solo se recarga si está activa y vigente (el SP también lo valida)
        val puedeRecargar = t.activa && !t.vencida
        binding.cardRecargar.visibility = if (puedeRecargar) View.VISIBLE else View.GONE
        if (!puedeRecargar) {
            Toast.makeText(
                this,
                if (t.vencida) "⚠ Tarjeta vencida — actualiza la vigencia en el portal"
                else "⚠ Tarjeta inactiva — actívala en el portal",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun ejecutarRecarga() {
        val monto = binding.etMonto.text.toString().trim().toDoubleOrNull()
        if (monto == null || monto <= 0) {
            binding.tilMonto.error = "Ingresa un monto mayor a $0.00"
            return
        }
        binding.tilMonto.error = null

        val metodoPago = if (binding.rbEfectivo.isChecked) 1 else 2
        val saldoAnterior = tarjetaActual?.saldo

        binding.progressBar.visibility = View.VISIBLE
        binding.btnRecargar.isEnabled = false

        lifecycleScope.launch {
            when (val result = tarjetaRepository.recargar(
                codigoTarjeta = codigoActual,
                monto = monto,
                metodoPago = metodoPago,
                idOperador = idOperador,
                idDispositivo = idDispositivo
            )) {
                is RecargaResult.Success -> {
                    Toast.makeText(
                        this@RecargaTarjetaActivity,
                        "✓ ${result.mensaje}",
                        Toast.LENGTH_LONG
                    ).show()

                    imprimirReciboTarjeta(
                        tipo = "RECARGA",
                        codigo = codigoActual,
                        titular = tarjetaActual?.nombreTitular ?: "",
                        nivel = tarjetaActual?.nivel ?: "",
                        vencimiento = tarjetaActual?.fechaVencimiento ?: "",
                        monto = monto,
                        saldoAnterior = saldoAnterior,
                        saldoNuevo = result.saldoNuevo,
                        metodoPago = metodoPago
                    )

                    binding.etMonto.text?.clear()
                    // Refresca la ficha con el saldo nuevo
                    consultarTarjeta()
                }
                is RecargaResult.Error -> {
                    Toast.makeText(
                        this@RecargaTarjetaActivity,
                        "✗ ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            binding.progressBar.visibility = View.GONE
            binding.btnRecargar.isEnabled = true
        }
    }

    // ==================== MODO CREAR ====================

    private fun cargarNiveles() {
        binding.progressBar.visibility = View.VISIBLE

        lifecycleScope.launch {
            when (val result = tarjetaRepository.listarNiveles()) {
                is NivelesTarjetaResult.Success -> {
                    nivelesDisponibles = result.niveles.filter { it.activa }
                    binding.rgNiveles.removeAllViews()

                    nivelesDisponibles.forEachIndexed { index, nivel ->
                        val rb = RadioButton(this@RecargaTarjetaActivity).apply {
                            id = View.generateViewId()
                            tag = nivel.id
                            text = nivel.nombre
                            isChecked = index == 0
                        }
                        binding.rgNiveles.addView(rb)
                    }

                    if (nivelesDisponibles.isEmpty()) {
                        Toast.makeText(
                            this@RecargaTarjetaActivity,
                            "⚠ No hay niveles activos — configúralos en el portal",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                is NivelesTarjetaResult.Error -> {
                    Toast.makeText(
                        this@RecargaTarjetaActivity,
                        "✗ ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            binding.progressBar.visibility = View.GONE
        }
    }

    private fun mostrarDatePicker() {
        val hoy = Calendar.getInstance()
        DatePickerDialog(
            this,
            { _, year, month, day ->
                // Para el SP: yyyy-MM-dd; para mostrar: dd/MM/yyyy
                fechaVencSeleccionada = String.format("%04d-%02d-%02d", year, month + 1, day)
                binding.etNuevoVencimiento.setText(String.format("%02d/%02d/%04d", day, month + 1, year))
            },
            hoy.get(Calendar.YEAR),
            hoy.get(Calendar.MONTH),
            hoy.get(Calendar.DAY_OF_MONTH)
        ).apply {
            datePicker.minDate = hoy.timeInMillis   // vencimiento debe ser futuro
        }.show()
    }

    private fun confirmarCreacion() {
        val codigo = binding.etNuevoCodigo.text.toString().trim().uppercase()
        val titular = binding.etNuevoTitular.text.toString().trim()
        val identificacion = binding.etNuevoIdentificacion.text.toString().trim()
        val telefono = binding.etNuevoTelefono.text.toString().trim()
        val saldoInicial = binding.etNuevoSaldo.text.toString().trim().toDoubleOrNull() ?: 0.0

        if (codigo.isEmpty()) {
            binding.tilNuevoCodigo.error = "Código requerido"
            return
        }
        binding.tilNuevoCodigo.error = null

        if (titular.isEmpty()) {
            binding.tilNuevoTitular.error = "Titular requerido"
            return
        }
        binding.tilNuevoTitular.error = null

        if (identificacion.isEmpty()) {
            binding.tilNuevoIdentificacion.error = "Identificación requerida"
            return
        }
        binding.tilNuevoIdentificacion.error = null

        if (telefono.isEmpty()) {
            binding.tilNuevoTelefono.error = "Teléfono requerido"
            return
        }
        binding.tilNuevoTelefono.error = null

        if (fechaVencSeleccionada.isEmpty()) {
            binding.tilNuevoVencimiento.error = "Selecciona el vencimiento"
            return
        }
        binding.tilNuevoVencimiento.error = null

        if (saldoInicial < 0) {
            binding.tilNuevoSaldo.error = "El saldo no puede ser negativo"
            return
        }
        binding.tilNuevoSaldo.error = null

        val rbCheckedId = binding.rgNiveles.checkedRadioButtonId
        val rbNivel = binding.rgNiveles.findViewById<RadioButton>(rbCheckedId)
        val idNivel = rbNivel?.tag as? Int
        if (idNivel == null) {
            Toast.makeText(this, "⚠ Selecciona el nivel de la tarjeta", Toast.LENGTH_LONG).show()
            return
        }

        val metodoPago = if (binding.rbEfectivoCrear.isChecked) 1 else 2
        val nivelNombre = rbNivel.text.toString()
        val metodoTexto = if (metodoPago == 1) "Efectivo" else "Tarjeta"

        AlertDialog.Builder(this)
            .setTitle("Crear tarjeta")
            .setMessage(
                "Código: $codigo\n" +
                    "Titular: $titular\n" +
                    "Nivel: $nivelNombre\n" +
                    "Vence: ${binding.etNuevoVencimiento.text}\n" +
                    "Saldo inicial: $${String.format("%.2f", saldoInicial)} ($metodoTexto)\n\n" +
                    "¿Confirmar la creación?"
            )
            .setPositiveButton("Crear") { _, _ ->
                ejecutarCreacion(codigo, titular, identificacion, telefono, idNivel, nivelNombre, saldoInicial, metodoPago)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun ejecutarCreacion(
        codigo: String,
        titular: String,
        identificacion: String,
        telefono: String,
        idNivel: Int,
        nivelNombre: String,
        saldoInicial: Double,
        metodoPago: Int
    ) {
        binding.progressBar.visibility = View.VISIBLE
        binding.btnCrearTarjeta.isEnabled = false

        lifecycleScope.launch {
            when (val result = tarjetaRepository.crearTarjeta(
                codigoTarjeta = codigo,
                nombreTitular = titular,
                identificacionTitular = identificacion,
                telefonoTitular = telefono,
                idNivel = idNivel,
                fechaVencimiento = fechaVencSeleccionada,
                saldoInicial = saldoInicial,
                metodoPago = metodoPago,
                idOperador = idOperador,
                idDispositivo = idDispositivo
            )) {
                is CrearTarjetaResult.Success -> {
                    Toast.makeText(
                        this@RecargaTarjetaActivity,
                        "✓ ${result.mensaje}",
                        Toast.LENGTH_LONG
                    ).show()

                    imprimirReciboTarjeta(
                        tipo = "ALTA",
                        codigo = result.codigo,
                        titular = titular,
                        nivel = nivelNombre,
                        vencimiento = binding.etNuevoVencimiento.text.toString(),
                        monto = saldoInicial,
                        saldoAnterior = null,
                        saldoNuevo = result.saldoInicial,
                        metodoPago = metodoPago
                    )

                    limpiarFormularioCreacion()
                }
                is CrearTarjetaResult.Error -> {
                    Toast.makeText(
                        this@RecargaTarjetaActivity,
                        "✗ ${result.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            binding.progressBar.visibility = View.GONE
            binding.btnCrearTarjeta.isEnabled = true
        }
    }

    private fun limpiarFormularioCreacion() {
        binding.etNuevoCodigo.text?.clear()
        binding.etNuevoTitular.text?.clear()
        binding.etNuevoIdentificacion.text?.clear()
        binding.etNuevoTelefono.text?.clear()
        binding.etNuevoVencimiento.text?.clear()
        binding.etNuevoSaldo.text?.clear()
        fechaVencSeleccionada = ""
        binding.etNuevoCodigo.requestFocus()
    }

    // ==================== RECIBO ====================

    private fun imprimirReciboTarjeta(
        tipo: String,
        codigo: String,
        titular: String,
        nivel: String,
        vencimiento: String,
        monto: Double,
        saldoAnterior: Double?,
        saldoNuevo: Double?,
        metodoPago: Int
    ) {
        val ticket = TarjetaTicketData(
            tipo = tipo,
            codigoTarjeta = codigo,
            nombreTitular = titular,
            nivel = nivel,
            fechaVencimiento = vencimiento,
            montoOperacion = monto,
            saldoAnterior = saldoAnterior,
            saldoNuevo = saldoNuevo,
            metodoPago = if (metodoPago == 1) "Efectivo" else "Tarjeta",
            operador = nombreOperador,
            idDispositivo = idDispositivo,
            fecha = Date()
        )
        TarjetaTicketPrinter.printTarjetaTicket(this, ticket)
    }
}
