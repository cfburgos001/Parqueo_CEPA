package com.cepa.parqueo

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.lifecycleScope
import com.cepa.parqueo.database.ConnectionResult
import com.cepa.parqueo.database.DatabaseHelper
import com.cepa.parqueo.database.DispositivoManager
import com.cepa.parqueo.database.ListaTarifasResult
import com.cepa.parqueo.database.ModoCobroResult
import com.cepa.parqueo.database.VehiculoRepository
import com.cepa.parqueo.databinding.ActivityMantenimientoBinding
import kotlinx.coroutines.launch

class MantenimientoActivity : DrawerActivity() {

    private lateinit var binding: ActivityMantenimientoBinding
    private lateinit var databaseHelper: DatabaseHelper
    private lateinit var dispositivoManager: DispositivoManager
    private lateinit var vehiculoRepository: VehiculoRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMantenimientoBinding.inflate(layoutInflater)
        setContentViewWithDrawer(binding.root, R.id.nav_mantenimiento)

        databaseHelper = DatabaseHelper(this)
        dispositivoManager = DispositivoManager(this)
        vehiculoRepository = VehiculoRepository(this)

        setupUI()
        loadServerConfig()
        loadDispositivoInfo()
        loadTiempoGraciaConfig()
        loadConfigCobrosPos()
        loadModoCobro()
        loadTarifas()
        loadBarreraInfo()
    }

    override fun onResume() {
        super.onResume()
        loadBarreraInfo()
    }

    private fun setupUI() {
        supportActionBar?.title = "Mantenimiento"

        binding.btnGestionUsuarios.setOnClickListener {
            startActivity(Intent(this, GestionUsuariosActivity::class.java))
        }

        binding.btnPermisosRoles.setOnClickListener {
            mostrarDialogoPermisosRoles()
        }

        binding.btnGuardarTiempoGracia.setOnClickListener {
            guardarTiempoGracia()
        }

        binding.switchCobrosPos.setOnCheckedChangeListener { _, isChecked ->
            guardarConfigCobrosPos(isChecked)
        }

        binding.switchModoCobro.setOnCheckedChangeListener { _, isChecked ->
            cambiarModoCobro(isChecked)
        }

        binding.btnRecargarTarifas.setOnClickListener {
            loadTarifas()
        }

        binding.btnConfigDispositivo.setOnClickListener {
            mostrarDialogoConfigDispositivo()
        }

        binding.btnConfigLogsApertura.setOnClickListener {
            startActivity(Intent(this, ConfigurarLogsAperturaActivity::class.java))
        }

        binding.btnConfigBarrera.setOnClickListener {
            startActivity(Intent(this, ConfigurarBarreraActivity::class.java))
        }

        binding.etServerIp.addTextChangedListener { binding.tilServerIp.error = null }
        binding.etServerPort.addTextChangedListener { binding.tilServerPort.error = null }
        binding.etDatabaseName.addTextChangedListener { binding.tilDatabaseName.error = null }
        binding.etDbUsername.addTextChangedListener { binding.tilDbUsername.error = null }
        binding.etDbPassword.addTextChangedListener { binding.tilDbPassword.error = null }
        binding.etTiempoGracia.addTextChangedListener { binding.tilTiempoGracia.error = null }

        binding.btnGuardar.setOnClickListener { guardarConfiguracion() }
        binding.btnProbarConexion.setOnClickListener { probarConexion() }
        binding.btnRestaurar.setOnClickListener { mostrarDialogoRestaurar() }
    }

    private fun loadBarreraInfo() {
        binding.tvBarreraEntrada.text = "ID ${dispositivoManager.obtenerIdBarreraEntrada()}"
        binding.tvBarreraSalida.text = "ID ${dispositivoManager.obtenerIdBarreraSalida()}"
    }

    private fun loadModoCobro() {
        lifecycleScope.launch {
            when (val result = vehiculoRepository.obtenerModoCobro()) {
                is ModoCobroResult.Success -> {
                    binding.switchModoCobro.setOnCheckedChangeListener(null)
                    binding.switchModoCobro.isChecked = result.cobroIndefinido
                    binding.switchModoCobro.setOnCheckedChangeListener { _, isChecked ->
                        cambiarModoCobro(isChecked)
                    }
                    actualizarTextoModoCobro(result.cobroIndefinido, result.modoTexto)
                }
                is ModoCobroResult.Error -> {
                    Toast.makeText(this@MantenimientoActivity,
                        "⚠ Error al cargar modo de cobro: ${result.message}", Toast.LENGTH_SHORT).show()
                    binding.switchModoCobro.setOnCheckedChangeListener(null)
                    binding.switchModoCobro.isChecked = false
                    binding.switchModoCobro.setOnCheckedChangeListener { _, isChecked ->
                        cambiarModoCobro(isChecked)
                    }
                    actualizarTextoModoCobro(false, "Escalonado")
                }
            }
        }
    }

    private fun actualizarTextoModoCobro(cobroIndefinido: Boolean, modoTexto: String) {
        binding.tvEstadoModoCobro.text = if (cobroIndefinido)
            "✓ Modo Activo: SIN MÁXIMO\nEl cobro es por hora sin límite de tope diario"
        else
            "✓ Modo Activo: ESCALONADO\nCon tope diario según tipo de vehículo"
        binding.tvEstadoModoCobro.setTextColor(
            if (cobroIndefinido) getColor(android.R.color.holo_orange_dark)
            else getColor(android.R.color.holo_green_dark)
        )
    }

    private fun cambiarModoCobro(cobroIndefinido: Boolean) {
        AlertDialog.Builder(this)
            .setTitle("Confirmar Cambio de Modo")
            .setMessage(if (cobroIndefinido)
                "¿Cambiar a modo SIN MÁXIMO?\n\n• Cobro por hora sin límite\n• No habrá tope diario\n• Afecta TODOS los POS"
            else
                "¿Cambiar a modo ESCALONADO?\n\n• Tarifa con tope diario\n• Afecta TODOS los POS"
            )
            .setPositiveButton("Confirmar") { _, _ -> ejecutarCambioModoCobro(cobroIndefinido) }
            .setNegativeButton("Cancelar") { _, _ -> loadModoCobro() }
            .show()
    }

    private fun ejecutarCambioModoCobro(cobroIndefinido: Boolean) {
        binding.switchModoCobro.isEnabled = false
        lifecycleScope.launch {
            val sharedPref = getSharedPreferences("ParkingSession", MODE_PRIVATE)
            val usuarioModificacion = sharedPref.getString("nombre_completo", "Sistema")
            when (val result = vehiculoRepository.cambiarModoCobro(cobroIndefinido, usuarioModificacion)) {
                is com.cepa.parqueo.database.DatabaseResult.Success -> {
                    Toast.makeText(this@MantenimientoActivity,
                        "✓ ${result.message}", Toast.LENGTH_LONG).show()
                    loadModoCobro()
                    loadTarifas()
                }
                is com.cepa.parqueo.database.DatabaseResult.Error -> {
                    Toast.makeText(this@MantenimientoActivity,
                        "✗ Error: ${result.message}", Toast.LENGTH_LONG).show()
                    loadModoCobro()
                }
            }
            binding.switchModoCobro.isEnabled = true
        }
    }

    private fun loadTarifas() {
        binding.progressBarTarifas?.visibility = View.VISIBLE
        lifecycleScope.launch {
            when (val result = vehiculoRepository.listarTarifas()) {
                is ListaTarifasResult.Success -> {
                    val tarifasTexto = buildString {
                        append("📊 TARIFAS ACTUALES:\n\n")
                        result.tarifas.forEach { tarifa ->
                            val icono = when (tarifa.strRateKey) { "A" -> "🚗"; "M" -> "🏍️"; "C" -> "🚚"; else -> "🚙" }
                            append("$icono ${tarifa.tipoTarifa}\n")
                            append("   Precio: \$${String.format("%.2f", tarifa.precioPorHora)}/hora\n")
                            if (tarifa.cobroIndefinido) append("   Modo: Sin Máximo\n\n")
                            else append("   Modo: Escalonado | Tope: \$${String.format("%.2f", tarifa.precioMax)}/día\n\n")
                        }
                    }
                    binding.tvTarifasActuales?.text = tarifasTexto
                    binding.tvTarifasActuales?.visibility = View.VISIBLE
                    binding.progressBarTarifas?.visibility = View.GONE
                }
                is ListaTarifasResult.Error -> {
                    binding.tvTarifasActuales?.text = "Error al cargar tarifas"
                    binding.tvTarifasActuales?.visibility = View.VISIBLE
                    binding.progressBarTarifas?.visibility = View.GONE
                }
            }
        }
    }

    private fun loadConfigCobrosPos() {
        val cobrosHabilitados = dispositivoManager.estanCobrosHabilitados()
        binding.switchCobrosPos.setOnCheckedChangeListener(null)
        binding.switchCobrosPos.isChecked = cobrosHabilitados
        binding.switchCobrosPos.setOnCheckedChangeListener { _, isChecked -> guardarConfigCobrosPos(isChecked) }
        actualizarTextoEstadoCobros(cobrosHabilitados)
    }

    private fun guardarConfigCobrosPos(habilitado: Boolean) {
        AlertDialog.Builder(this)
            .setTitle("Confirmar Cambio")
            .setMessage(if (habilitado)
                "¿Habilitar cobros en este POS?"
            else
                "¿Deshabilitar cobros en este POS?\n\n⚠️ Los operadores NO podrán cobrar desde esta terminal."
            )
            .setPositiveButton("Confirmar") { _, _ ->
                dispositivoManager.configurarCobrosHabilitados(habilitado)
                actualizarTextoEstadoCobros(habilitado)
                Toast.makeText(this,
                    if (habilitado) "✓ Cobros HABILITADOS" else "⚠️ Cobros DESHABILITADOS",
                    Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar") { _, _ -> loadConfigCobrosPos() }
            .show()
    }

    private fun actualizarTextoEstadoCobros(habilitado: Boolean) {
        binding.tvEstadoCobrosPos.text = if (habilitado)
            "✓ Este POS puede procesar pagos"
        else
            "⚠️ Cobros deshabilitados (solo validación de salidas)"
        binding.tvEstadoCobrosPos.setTextColor(
            if (habilitado) getColor(android.R.color.holo_green_dark)
            else getColor(android.R.color.holo_orange_dark)
        )
    }

    private fun loadTiempoGraciaConfig() {
        lifecycleScope.launch {
            val idDispositivo = dispositivoManager.obtenerIdDispositivo()
            val tiempoGracia = ParkingConfigHelper.obtenerTiempoGracia(this@MantenimientoActivity, idDispositivo)
            binding.tvTiempoGraciaActual.text = "$tiempoGracia minutos"
            binding.etTiempoGracia.setText(tiempoGracia.toString())
        }
    }

    private fun guardarTiempoGracia() {
        val tiempoTexto = binding.etTiempoGracia.text.toString().trim()
        if (tiempoTexto.isEmpty()) { binding.tilTiempoGracia.error = "Ingrese el tiempo de gracia"; return }
        val tiempoGracia = tiempoTexto.toIntOrNull()
        if (tiempoGracia == null || tiempoGracia < 1) { binding.tilTiempoGracia.error = "El tiempo debe ser mayor a 0"; return }
        if (tiempoGracia > 120) { binding.tilTiempoGracia.error = "El tiempo máximo es 120 minutos"; return }

        AlertDialog.Builder(this)
            .setTitle("Confirmar Cambio")
            .setMessage("¿Cambiar el tiempo de gracia a $tiempoGracia minutos?")
            .setPositiveButton("Confirmar") { _, _ ->
                binding.btnGuardarTiempoGracia.isEnabled = false
                lifecycleScope.launch {
                    val idDispositivo = dispositivoManager.obtenerIdDispositivo()
                    val sharedPref = getSharedPreferences("ParkingSession", MODE_PRIVATE)
                    val usuarioModificacion = sharedPref.getString("nombre_completo", "Sistema")
                    val resultado = ParkingConfigHelper.guardarTiempoGracia(
                        this@MantenimientoActivity, idDispositivo, tiempoGracia, usuarioModificacion)
                    if (resultado.exitoso) {
                        binding.tvTiempoGraciaActual.text = "$tiempoGracia minutos"
                        Toast.makeText(this@MantenimientoActivity, "✓ ${resultado.mensaje}", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this@MantenimientoActivity, "✗ ${resultado.mensaje}", Toast.LENGTH_LONG).show()
                    }
                    binding.btnGuardarTiempoGracia.isEnabled = true
                }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun loadDispositivoInfo() {
        lifecycleScope.launch {
            val idDispositivo = dispositivoManager.obtenerIdDispositivo()
            val tipoDispositivo = dispositivoManager.obtenerTipoDispositivo()
            val idNumerico = dispositivoManager.obtenerIdNumerico()
            binding.tvIdDispositivo.text = idDispositivo
            binding.tvTipoDispositivo.text = if (idNumerico > 0) "$tipoDispositivo (ID: $idNumerico)"
                else "$tipoDispositivo (Sin ID numérico)"
        }
    }

    private fun mostrarDialogoConfigDispositivo() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_config_dispositivo, null)
        val etIdDispositivo = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etIdDispositivo)
        val etNombreDispositivo = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etNombreDispositivo)
        val etIdNumerico = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etIdNumerico)
        val etIdEntryDevice = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etIdEntryDevice)
        val etIdExitDevice = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etIdExitDevice)
        val spinnerTipo = dialogView.findViewById<android.widget.Spinner>(R.id.spinnerTipoDispositivo)
        val etMacImpresora = dialogView.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etMacImpresora)
        val cbEntrada = dialogView.findViewById<android.widget.CheckBox>(R.id.cbPermiteEntrada)
        val cbSalida = dialogView.findViewById<android.widget.CheckBox>(R.id.cbPermiteSalida)
        val cbCobro = dialogView.findViewById<android.widget.CheckBox>(R.id.cbPermiteCobro)
        val cbRecarga = dialogView.findViewById<android.widget.CheckBox>(R.id.cbPermiteRecarga)
        val cbReimpresion = dialogView.findViewById<android.widget.CheckBox>(R.id.cbPermiteReimpresion)
        val cbTicketPerdido = dialogView.findViewById<android.widget.CheckBox>(R.id.cbPermiteTicketPerdido)
        val cbCortes = dialogView.findViewById<android.widget.CheckBox>(R.id.cbPermiteCortes)

        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnBuscarImpresora)
            .setOnClickListener {
                val emparejadas = obtenerImpresorasEmparejadas() ?: return@setOnClickListener
                if (emparejadas.isEmpty()) {
                    Toast.makeText(this, "No hay dispositivos Bluetooth emparejados", Toast.LENGTH_LONG).show()
                } else {
                    val nombres = emparejadas.map { it.first }.toTypedArray()
                    androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("Impresoras emparejadas")
                        .setItems(nombres) { _, which ->
                            etMacImpresora.setText(emparejadas[which].second)
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }

        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnProbarImpresora)
            .setOnClickListener {
                val mac = etMacImpresora.text.toString().trim().uppercase()
                if (mac.isEmpty()) {
                    Toast.makeText(this, "Ingrese o seleccione una MAC primero", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    com.cepa.parqueo.printer.PrinterManager.printTestPage(
                        this@MantenimientoActivity, mac, dispositivoManager.obtenerIdDispositivo()
                    )
                }
            }

        lifecycleScope.launch {
            etIdDispositivo.setText(dispositivoManager.obtenerIdDispositivo())
            etNombreDispositivo.setText(dispositivoManager.obtenerNombreDispositivo())
            val idNumerico = dispositivoManager.obtenerIdNumerico()
            if (idNumerico > 0) etIdNumerico.setText(idNumerico.toString())
            val idEntry = dispositivoManager.obtenerIdEntryDevice()
            if (idEntry > 0) etIdEntryDevice.setText(idEntry.toString())
            val idExit = dispositivoManager.obtenerIdExitDevice()
            if (idExit > 0) etIdExitDevice.setText(idExit.toString())
            val tipoActual = dispositivoManager.obtenerTipoDispositivo()
            val tipos = resources.getStringArray(R.array.tipos_dispositivo)
            val pos = tipos.indexOf(tipoActual)
            if (pos >= 0) spinnerTipo.setSelection(pos)

            // MAC + capacidades actuales (prefs sincronizadas desde BD)
            etMacImpresora.setText(dispositivoManager.obtenerMacImpresora() ?: "")
            cbEntrada.isChecked = dispositivoManager.permiteEntrada()
            cbSalida.isChecked = dispositivoManager.permiteSalida()
            cbCobro.isChecked = dispositivoManager.permiteCobro()
            cbRecarga.isChecked = dispositivoManager.permiteRecarga()
            cbReimpresion.isChecked = dispositivoManager.permiteReimpresion()
            cbTicketPerdido.isChecked = dispositivoManager.permiteTicketPerdido()
            cbCortes.isChecked = dispositivoManager.permiteCortes()
        }

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Configurar Dispositivo").setView(dialogView)
            .setPositiveButton("Guardar", null).setNegativeButton("Cancelar", null).create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val nuevoId = etIdDispositivo.text.toString().trim()
                val nombre = etNombreDispositivo.text.toString().trim()
                val tipo = spinnerTipo.selectedItem.toString()
                val idNumStr = etIdNumerico.text.toString().trim()
                val idEntryStr = etIdEntryDevice.text.toString().trim()
                val idExitStr = etIdExitDevice.text.toString().trim()

                if (nuevoId.isEmpty()) { Toast.makeText(this, "Ingrese el ID del dispositivo", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                if (nombre.isEmpty()) { Toast.makeText(this, "Ingrese el nombre del dispositivo", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                if (idNumStr.isEmpty()) { Toast.makeText(this, "Ingrese el ID numérico", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                val idNum = idNumStr.toIntOrNull()
                if (idNum == null || idNum <= 0) { Toast.makeText(this, "ID numérico inválido", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                val idEntry = if (idEntryStr.isEmpty()) 1 else idEntryStr.toIntOrNull() ?: run { Toast.makeText(this, "ID Entry inválido", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                val idExit = if (idExitStr.isEmpty()) 2 else idExitStr.toIntOrNull() ?: run { Toast.makeText(this, "ID Exit inválido", Toast.LENGTH_SHORT).show(); return@setOnClickListener }

                val macImpresora = etMacImpresora.text.toString().trim().uppercase()

                getSharedPreferences("DeviceConfig", MODE_PRIVATE).edit().apply {
                    putString("id_dispositivo", nuevoId); putString("nombre_dispositivo", nombre)
                    putInt("id_numerico", idNum)
                    putInt("id_entry_device", idEntry); putInt("id_exit_device", idExit)
                    putString("tipo_dispositivo", tipo)
                    putString("mac_impresora", macImpresora)
                    putBoolean("permite_entrada", cbEntrada.isChecked)
                    putBoolean("permite_salida", cbSalida.isChecked)
                    putBoolean("permite_cobro", cbCobro.isChecked)
                    putBoolean("permite_recarga", cbRecarga.isChecked)
                    putBoolean("permite_reimpresion", cbReimpresion.isChecked)
                    putBoolean("permite_ticket_perdido", cbTicketPerdido.isChecked)
                    putBoolean("permite_cortes", cbCortes.isChecked)
                    apply()
                }

                lifecycleScope.launch {
                    try {
                        dispositivoManager.registrarDispositivoEnBD(nuevoId, nombre, tipo, idNum, idEntry, idExit)
                        dispositivoManager.guardarConfigDispositivoEnBD(
                            macImpresora = macImpresora.ifBlank { null },
                            permiteEntrada = cbEntrada.isChecked,
                            permiteSalida = cbSalida.isChecked,
                            permiteCobro = cbCobro.isChecked,
                            permiteRecarga = cbRecarga.isChecked,
                            permiteReimpresion = cbReimpresion.isChecked,
                            permiteTicketPerdido = cbTicketPerdido.isChecked,
                            permiteCortes = cbCortes.isChecked
                        )
                        Toast.makeText(this@MantenimientoActivity,
                            "✓ Configuración guardada\nID: $nuevoId | Tipo: $tipo", Toast.LENGTH_LONG).show()
                    } catch (e: Exception) {
                        Toast.makeText(this@MantenimientoActivity,
                            "⚠ Guardado localmente (sin BD)", Toast.LENGTH_LONG).show()
                    }
                    dialog.dismiss()
                    loadDispositivoInfo()
                }
            }
        }
        dialog.show()
    }

    /**
     * Lista dispositivos Bluetooth emparejados: "Nombre\nMAC" → MAC.
     * En Android 12+ requiere BLUETOOTH_CONNECT en runtime.
     */
    private fun obtenerImpresorasEmparejadas(): List<Pair<String, String>>? {
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
                androidx.core.content.ContextCompat.checkSelfPermission(
                    this, android.Manifest.permission.BLUETOOTH_CONNECT
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                androidx.core.app.ActivityCompat.requestPermissions(
                    this, arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), 9001
                )
                Toast.makeText(this, "Conceda el permiso Bluetooth y toque de nuevo", Toast.LENGTH_LONG).show()
                return null
            }
            val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || !adapter.isEnabled) {
                Toast.makeText(this, "Bluetooth apagado o no disponible", Toast.LENGTH_LONG).show()
                return null
            }
            @android.annotation.SuppressLint("MissingPermission")
            val bonded = adapter.bondedDevices
            bonded.sortedBy { it.name }.map { "${it.name}\n${it.address}" to it.address }
        } catch (e: SecurityException) {
            Toast.makeText(this, "Sin permiso Bluetooth", Toast.LENGTH_SHORT).show()
            emptyList()
        }
    }

    /**
     * Editor de la matriz de permisos por rol (IOT_PermisosApp).
     * Una fila por acción con checkboxes Operador/Caja (admin siempre todo).
     * Guarda solo las filas que cambiaron vía IOT_sp_ActualizarPermisoApp.
     */
    private fun mostrarDialogoPermisosRoles() {
        // Sincroniza la matriz primero y recién entonces construye el diálogo,
        // para editar siempre los valores actuales de la BD.
        lifecycleScope.launch {
            com.cepa.parqueo.database.PermisosManager.sincronizar(this@MantenimientoActivity)
            construirDialogoPermisosRoles()
        }
    }

    private fun construirDialogoPermisosRoles() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_permisos_roles, null)
        val container = dialogView.findViewById<android.widget.LinearLayout>(R.id.containerPermisos)

        data class Fila(
            val accion: String,
            val original: com.cepa.parqueo.database.PermisosManager.PermisoRol,
            val cbOperador: android.widget.CheckBox,
            val cbCaja: android.widget.CheckBox
        )

        val filas = mutableListOf<Fila>()

        com.cepa.parqueo.database.PermisosManager.lista().forEach { permiso ->
            val row = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, 6, 0, 6)
            }
            val label = android.widget.TextView(this).apply {
                text = "${permiso.descripcion}\n"
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
                textSize = 13f
            }
            val cbOp = android.widget.CheckBox(this).apply {
                isChecked = permiso.permiteOperador
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    76, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { gravity = android.view.Gravity.CENTER }
            }
            val cbCj = android.widget.CheckBox(this).apply {
                isChecked = permiso.permiteCaja
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    64, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { gravity = android.view.Gravity.CENTER }
            }
            row.addView(label); row.addView(cbOp); row.addView(cbCj)
            container.addView(row)
            filas.add(Fila(permiso.accion, permiso, cbOp, cbCj))
        }

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Permisos por Rol")
            .setView(dialogView)
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar", null)
            .create()
            .also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener {
                            val cambios = filas.filter {
                                it.cbOperador.isChecked != it.original.permiteOperador ||
                                    it.cbCaja.isChecked != it.original.permiteCaja
                            }
                            if (cambios.isEmpty()) { dialog.dismiss(); return@setOnClickListener }

                            lifecycleScope.launch {
                                var ok = 0
                                var fallos = 0
                                cambios.forEach { fila ->
                                    val exito = com.cepa.parqueo.database.PermisosManager.actualizar(
                                        this@MantenimientoActivity, fila.accion,
                                        fila.cbOperador.isChecked, fila.cbCaja.isChecked
                                    )
                                    if (exito) ok++ else fallos++
                                }
                                Toast.makeText(
                                    this@MantenimientoActivity,
                                    if (fallos == 0) "✓ $ok permisos actualizados"
                                    else "⚠ $ok guardados, $fallos fallaron",
                                    Toast.LENGTH_LONG
                                ).show()
                                dialog.dismiss()
                            }
                        }
                }
                dialog.show()
            }
    }

    private fun loadServerConfig() {
        val sharedPref = getSharedPreferences("ServerConfig", MODE_PRIVATE)
        binding.etServerIp.setText(sharedPref.getString("server_ip", "10.0.1.39"))
        binding.etServerPort.setText(sharedPref.getString("server_port", "1433"))
        binding.etDatabaseName.setText(sharedPref.getString("database_name", "Datapark"))
        binding.etDbUsername.setText(sharedPref.getString("db_username", "pos"))
        binding.etDbPassword.setText(sharedPref.getString("db_password", "Po\$2025#"))
    }

    private fun guardarConfiguracion(): Boolean {
        val serverIp = binding.etServerIp.text.toString().trim()
        val serverPort = binding.etServerPort.text.toString().trim()
        val databaseName = binding.etDatabaseName.text.toString().trim()
        val dbUsername = binding.etDbUsername.text.toString().trim()

        if (serverIp.isEmpty()) { binding.tilServerIp.error = "Ingrese la IP"; return false }
        if (serverPort.isEmpty()) { binding.tilServerPort.error = "Ingrese el puerto"; return false }
        if (databaseName.isEmpty()) { binding.tilDatabaseName.error = "Ingrese la BD"; return false }
        if (dbUsername.isEmpty()) { binding.tilDbUsername.error = "Ingrese el usuario"; return false }
        if (!isValidIP(serverIp)) { binding.tilServerIp.error = "Formato de IP inválido"; return false }
        val port = serverPort.toIntOrNull()
        if (port == null || port < 1 || port > 65535) { binding.tilServerPort.error = "Puerto inválido"; return false }

        getSharedPreferences("ServerConfig", MODE_PRIVATE).edit().apply {
            putString("server_ip", serverIp); putString("server_port", serverPort)
            putString("database_name", databaseName); putString("db_username", dbUsername)
            putString("db_password", binding.etDbPassword.text.toString()); apply()
        }
        Toast.makeText(this, "✓ Configuración guardada", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun probarConexion() {
        val serverIp = binding.etServerIp.text.toString().trim()
        val serverPort = binding.etServerPort.text.toString().trim()
        val databaseName = binding.etDatabaseName.text.toString().trim()
        if (serverIp.isEmpty() || serverPort.isEmpty() || databaseName.isEmpty()) {
            Toast.makeText(this, "Complete todos los campos primero", Toast.LENGTH_SHORT).show(); return
        }
        if (!guardarConfiguracion()) return
        val progressDialog = AlertDialog.Builder(this)
            .setTitle("Probando Conexión")
            .setMessage("Conectando a $serverIp:$serverPort/$databaseName...")
            .setCancelable(false).create()
        progressDialog.show()
        lifecycleScope.launch {
            val result = databaseHelper.testConnection()
            progressDialog.dismiss()
            when (result) {
                is ConnectionResult.Success -> AlertDialog.Builder(this@MantenimientoActivity)
                    .setTitle("✓ Conexión Exitosa").setMessage(result.message).setPositiveButton("OK", null).show()
                is ConnectionResult.Error -> AlertDialog.Builder(this@MantenimientoActivity)
                    .setTitle("✗ Error de Conexión").setMessage(result.message).setPositiveButton("OK", null).show()
            }
        }
    }

    private fun mostrarDialogoRestaurar() {
        AlertDialog.Builder(this).setTitle("Restaurar Valores")
            .setMessage("¿Desea restaurar los valores por defecto?")
            .setPositiveButton("Restaurar") { _, _ -> restaurarValoresPorDefecto() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun restaurarValoresPorDefecto() {
        binding.etServerIp.setText("10.0.1.39")
        binding.etServerPort.setText("1433")
        binding.etDatabaseName.setText("Datapark")
        binding.etDbUsername.setText("pos")
        binding.etDbPassword.setText("Po\$2025#")
        Toast.makeText(this, "Valores restaurados (no guardados)", Toast.LENGTH_SHORT).show()
    }

    private fun isValidIP(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false
        return parts.all { part -> val num = part.toIntOrNull(); num != null && num in 0..255 }
    }

}
