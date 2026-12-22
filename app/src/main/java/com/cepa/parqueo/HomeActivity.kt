package com.cepa.parqueo

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.lifecycle.lifecycleScope
import com.cepa.parqueo.database.EspaciosResult
import com.cepa.parqueo.database.VehiculoRepository
import com.cepa.parqueo.databinding.ActivityHomeBinding
import kotlinx.coroutines.launch

class HomeActivity : DrawerActivity() {

    private lateinit var binding: ActivityHomeBinding
    private lateinit var username: String
    private lateinit var currentUserType: UserType
    private lateinit var vehiculoRepository: VehiculoRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)

        username = intent.getStringExtra("USERNAME") ?: "Usuario"
        val userTypeString = intent.getStringExtra("USER_TYPE") ?: "OPERADOR"
        currentUserType = UserType.valueOf(userTypeString)

        setContentViewWithDrawer(binding.root, R.id.nav_dashboard)
        supportActionBar?.subtitle = com.cepa.parqueo.database.SiteConfigCache.nombreComercial()

        vehiculoRepository = VehiculoRepository(this)

        setupUI()
        applyPermissions()
        cargarEspacios()
        sincronizarConfig()
    }

    override fun onResume() {
        super.onResume()
        // Al volver de ingreso/salida/pago el conteo pudo cambiar
        cargarEspacios()
    }

    private fun setupUI() {
        binding.tvWelcome.text = "Bienvenido, $username"
        binding.tvUserRole.text = "Rol: ${currentUserType.name}"

        binding.btnIngresoVehiculo.setOnClickListener {
            if (currentUserType.canAccessEntry()) {
                startActivity(Intent(this, IngresoVehiculoActivity::class.java))
            } else {
                showNoPermissionDialog()
            }
        }

        binding.btnSalidaVehiculo.setOnClickListener {
            if (currentUserType.canAccessExit()) {
                // Pasar el tipo de usuario a SalidaVehiculoActivity
                val intent = Intent(this, SalidaVehiculoActivity::class.java)
                intent.putExtra("USER_TYPE", currentUserType.name)
                startActivity(intent)
            } else {
                showNoPermissionDialog()
            }
        }

        // Botón Apertura/Cierre - Visible para todos
        binding.btnAperturaCierre.setOnClickListener {
            startActivity(Intent(this, AperturaCierreActivity::class.java))
        }

        binding.btnMantenimiento.setOnClickListener {
            if (currentUserType.canAccessMaintenance()) {
                startActivity(Intent(this, MantenimientoActivity::class.java))
            } else {
                showNoPermissionDialog()
            }
        }

        // Reimpresión — disponible para todos los tipos de usuario, igual que Salida,
        // ya que cualquiera en caseta puede necesitar reimprimir un ticket o factura.
        binding.btnReimpresion.setOnClickListener {
            startActivity(Intent(this, ReimpresionActivity::class.java))
        }

        // Ticket Extraviado — disponible para todos, mismo criterio que Reimpresión.
        binding.btnTicketPerdido.setOnClickListener {
            startActivity(Intent(this, TicketPerdidoActivity::class.java))
        }

        // Recargar Tarjeta — CAJA/ADMINISTRADOR (cobro de dinero)
        binding.btnRecargaTarjeta.setOnClickListener {
            if (currentUserType.canRechargeCard()) {
                startActivity(Intent(this, RecargaTarjetaActivity::class.java))
            } else {
                showNoPermissionDialog()
            }
        }

        // Tap en la card refresca la ocupación manualmente
        binding.cardEspacios.setOnClickListener {
            cargarEspacios()
        }
    }

    /**
     * Ocupa la card "Espacios disponibles" del dashboard con el SP
     * IOT_sp_ObtenerEspaciosDisponibles. Si el sitio no tiene el SP,
     * la card queda oculta sin romper la pantalla.
     */
    private fun cargarEspacios() {
        lifecycleScope.launch {
            when (val result = vehiculoRepository.obtenerEspaciosDisponibles()) {
                is EspaciosResult.Success -> {
                    val e = result.espacios
                    binding.tvEspaciosNumero.text = e.espaciosDisponibles.toString()
                    binding.tvEspaciosTotal.text = "de ${e.totalEspacios} espacios"
                    binding.tvEspaciosDetalle.text =
                        "${e.vehiculosDentro} vehículos dentro ahora"

                    val (texto, color) = when (e.estadoCapacidad) {
                        "LLENO" -> "LLENO" to R.color.status_danger
                        "CASI_LLENO" -> "CASI LLENO" to R.color.status_warning
                        else -> "DISPONIBLE" to R.color.status_success
                    }
                    binding.tvEspaciosEstado.text = texto
                    binding.tvEspaciosEstado.backgroundTintList =
                        ContextCompat.getColorStateList(this@HomeActivity, color)
                    binding.tvEspaciosEstado.visibility = View.VISIBLE
                }
                is EspaciosResult.Error -> {
                    binding.tvEspaciosNumero.text = "—"
                    binding.tvEspaciosTotal.text = ""
                    binding.tvEspaciosDetalle.text = "No se pudo cargar la ocupación"
                    binding.tvEspaciosEstado.visibility = View.GONE
                }
            }
        }
    }

    /**
     * Visibilidad de cards = rol (IOT_PermisosApp) ∩ capacidad del
     * dispositivo (IOT_Dispositivos). Mismo criterio que el drawer.
     */
    private fun applyPermissions() {
        val dm = com.cepa.parqueo.database.DispositivoManager(this)
        fun gate(btn: View, permisoRol: Boolean, permiteDispositivo: Boolean) {
            btn.visibility = if (permisoRol && permiteDispositivo) View.VISIBLE else View.GONE
        }
        gate(binding.btnIngresoVehiculo, currentUserType.canAccessEntry(),   dm.permiteEntrada())
        gate(binding.btnSalidaVehiculo,  currentUserType.canAccessExit(),    dm.permiteSalida())
        gate(binding.btnAperturaCierre,  currentUserType.canDoCortes(),      dm.permiteCortes())
        gate(binding.btnReimpresion,     currentUserType.canReprint(),       dm.permiteReimpresion())
        gate(binding.btnTicketPerdido,   currentUserType.canIssueLostTicket(), dm.permiteTicketPerdido())
        gate(binding.btnRecargaTarjeta,  currentUserType.canRechargeCard(),  dm.permiteRecarga())
        gate(binding.btnMantenimiento,   currentUserType.canAccessMaintenance(), true)
    }

    /**
     * Sincroniza la config del dispositivo (flags + MAC impresora) y la
     * matriz de permisos por rol desde la BD; al terminar re-aplica el
     * gating por si el admin cambió algo. Defaults si el sitio no tiene
     * los objetos nuevos — no molesta al operador.
     */
    private fun sincronizarConfig() {
        lifecycleScope.launch {
            val dm = com.cepa.parqueo.database.DispositivoManager(this@HomeActivity)
            dm.sincronizarConfigDispositivo()
            com.cepa.parqueo.database.PermisosManager.sincronizar(this@HomeActivity)
            applyPermissions()
            refreshRolePermissions()
        }
    }

    /**
     * El menú lateral reutiliza EXACTAMENTE la acción de cada botón (mismos
     * intents, extras, chequeos de permiso y diálogos). Home es la pantalla
     * raíz: aquí NO se hace finish() al navegar.
     */
    override fun onDrawerItemSelected(itemId: Int) {
        when (itemId) {
            R.id.nav_dashboard -> { /* ya estamos en Home */ }
            R.id.nav_ingreso -> binding.btnIngresoVehiculo.performClick()
            R.id.nav_salida -> binding.btnSalidaVehiculo.performClick()
            R.id.nav_apertura_cierre -> binding.btnAperturaCierre.performClick()
            R.id.nav_recarga_tarjeta -> binding.btnRecargaTarjeta.performClick()
            R.id.nav_reimpresion -> binding.btnReimpresion.performClick()
            R.id.nav_ticket_perdido -> binding.btnTicketPerdido.performClick()
            R.id.nav_mantenimiento -> binding.btnMantenimiento.performClick()
            R.id.nav_cerrar_sesion -> showLogoutDialog()
        }
    }

    private fun showNoPermissionDialog() {
        AlertDialog.Builder(this)
            .setTitle("Acceso Denegado")
            .setMessage("No tienes permisos para acceder a esta sección.")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showLogoutDialog() {
        AlertDialog.Builder(this)
            .setTitle("Cerrar Sesión")
            .setMessage("¿Está seguro que desea cerrar sesión?")
            .setPositiveButton("Sí") { _, _ ->
                logout()
            }
            .setNegativeButton("No", null)
            .show()
    }

    private fun logout() {
        val sharedPref = getSharedPreferences("ParkingSession", MODE_PRIVATE)
        with(sharedPref.edit()) {
            clear()
            apply()
        }

        // Limpia el nombre/dirección del sitio en memoria — la próxima sesión
        // (posiblemente en otro sitio con el mismo APK) debe recargarlo.
        com.cepa.parqueo.database.SiteConfigCache.clear()
        com.cepa.parqueo.database.PermisosManager.clear()

        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    override fun onBackPressed() {
        if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
            drawerLayout.closeDrawer(GravityCompat.START)
        } else {
            showLogoutDialog()
        }
    }
}
