# AGENTS.md — Parqueo_CEPA (App Android)

Guía de arquitectura y convenciones de la app Android del sistema de parqueo
Datapark IOT. **Lee este archivo antes de implementar cualquier cambio.**

> **Regla principal:** NO modificar código existente sin autorización explícita
> del usuario. Las nuevas funcionalidades se agregan siguiendo el patrón ya
> establecido. La lógica de negocio vive en los **stored procedures** de la BD —
> la app solo orquesta UI + llamadas a SPs.

---

## 1. ¿Qué es este proyecto?

App Android **nativa en Kotlin** que usan los operadores del parqueo en campo:
registro de entrada/salida, cobro de tickets, tickets extraviados, reimpresión,
apertura/cierre de caja, mantenimiento, control de pluma (barrera) e impresión
térmica de tickets.

- **Repo:** `https://github.com/cfburgos001/Parqueo_CEPA.git` (rama `main`).
- **Stack:** Kotlin, Gradle Kotlin DSL, `compileSdk/targetSdk 34`, `minSdk 24`.
- **Compilar:** `gradlew assembleDebug` (o Android Studio). El APK queda en
  `app/build/outputs/apk/`.
- **Dependencias clave** (`app/build.gradle.kts`):
  - `net.sourceforge.jtds:jtds:1.3.1` — **driver JDBC a SQL Server**.
  - `zxing` + `zxing-android-embedded` — escaneo de códigos de barras.
  - `gson`, `kotlinx-coroutines`, Material Components, ViewBinding.

## 2. Arquitectura — CRÍTICO ENTENDER

### La app NO usa la API REST

```
Activity → Repository → DatabaseHelper → jTDS JDBC → SQL Server
                                                    ↘ {CALL dbo.IOT_sp_Xxx(...)}
```

La app se conecta **directamente a SQL Server** (`jdbc:jtds:sqlserver://IP:1433/Datapark`)
y ejecuta los **mismos stored procedures `IOT_sp_*`** que usa la API .NET.
La BD es el contrato común entre la app, la API web y los dispositivos.

**Consecuencia:** si una funcionalidad vive solo en un `Service` de la API,
la app nunca la ve. **Toda lógica de negocio debe vivir en SPs.**

### Configuración de conexión (multi-sitio)

`DatabaseHelper` lee la config de `SharedPreferences("ServerConfig")`:
`server_ip`, `server_port`, `database_name`, `db_username`, `db_password`
(defaults: `10.0.1.39:1433/Datapark`, `pos`). Cada parqueo puede apuntar a su
propio servidor — **nunca hardcodear** IP/credenciales ni supuestos de sitio.

## 3. Patrón de código (copiar esta forma)

### Repository — siempre igual

```kotlin
suspend fun hacerAlgo(placa: String): MiResult {
    return withContext(Dispatchers.IO) {
        var connection: Connection? = null
        try {
            connection = dbHelper.getConnection()
                ?: return@withContext MiResult.Error("No se pudo conectar a la base de datos")

            val sql = "{CALL dbo.IOT_sp_HacerAlgo(?)}"
            val cs = connection.prepareCall(sql)
            cs.setString(1, placa)
            val rs = cs.executeQuery()

            if (rs.next()) {
                val exitoso = rs.getBoolean("Exitoso")
                val mensaje = rs.getString("Mensaje") ?: ""
                // leer columnas POR NOMBRE, nunca por ordinal
            }
            rs.close(); cs.close()
            MiResult.Success(...)
        } catch (e: SQLException) {
            Log.e(TAG, "Error SQL al hacer algo", e)
            MiResult.Error("Error SQL: ${e.message}")
        } catch (e: Exception) {
            Log.e(TAG, "Error al hacer algo", e)
            MiResult.Error("Error: ${e.message}")
        } finally {
            dbHelper.closeConnection(connection)
        }
    }
}
```

- Resultados como `sealed class XxxResult { Success(...) / Error(msg) }`.
- Todo en `withContext(Dispatchers.IO)` — JDBC nunca en el hilo UI.
- **Columnas por nombre** (`rs.getInt("TiempoTotalMinutos")`) — los SPs pueden
  agregar columnas al final del resultset sin romper la app.
- Logs con `Log.d/e(TAG, ...)`; `✓` en éxitos.

### Activity — con Drawer

```kotlin
class MiActivity : DrawerActivity() {
    override fun onCreate(...) {
        binding = ActivityMiBinding.inflate(layoutInflater)
        setContentViewWithDrawer(binding.root, R.id.nav_mi_opcion) // en vez de setContentView
    }
}
```

- `DrawerActivity` provee el menú lateral, el header con operador/rol,
  `applyRolePermissions()` y `onDrawerItemSelected()` (agregar ahí el `when`
  del nuevo `R.id.nav_xxx` → Activity).
- `userType` disponible desde la base (lee `ParkingSession.userType`).

### Roles y permisos

`UserType { ADMINISTRADOR, OPERADOR, CAJA }` (en `User.kt`) + extensiones en
`UserPermissions.kt` (`canAccessMaintenance`, `canAccessEntry`, `canOpenGate`…).
Para un permiso nuevo: agregar una extensión ahí y aplicarla en la UI
(`applyRolePermissions` del drawer y/o visibilidad de botones).

- **Permisos dinámicos (implementado 2026-12-22):** permiso efectivo =
  ROL (`IOT_PermisosApp`, matriz Acción×Rol) ∩ DISPOSITIVO
  (`IOT_Dispositivos.Permite*` flags). `PermisosManager` cachea la matriz
  (defaults = reglas viejas si el sitio no la tiene); `DispositivoManager`
  cachea los flags (`permite*` + `obtenerMacImpresora`); ambos se
  sincronizan en `HomeActivity` (`ObtenerDispositivo`/`ObtenerPermisosApp`)
  y se limpian al logout. `UserPermissions` delega en la matriz;
  `DrawerActivity`/`HomeActivity` gatean cada item/card con rol∩dispositivo;
  `PagoVehiculoActivity` oculta "Procesar Pago" si no `permiteCobro()`.
  `IOT_sp_ActualizarConfigDispositivo` persiste flags + MAC (params NULL
  conservan; MAC '' = sin impresora → default). La matriz de roles se
  edita desde el handheld: Mantenimiento → "Permisos por Rol"
  (`dialog_permisos_roles.xml`, checkbox Operador/Caja por acción —
  admin siempre habilitado) → `PermisosManager.actualizar` →
  `IOT_sp_ActualizarPermisoApp`. Solo filas que cambiaron se guardan.
- **Impresora térmica:** `PrinterConfig.mac(context)` lee la MAC del
  dispositivo (prefs `DeviceConfig.mac_impresora`), luego
  `mac_impresora_usada` (última impresora que imprimió bien —
  `recordUsed()` la guardan los printers tras cada éxito), fallback
  `DEFAULT_MAC`. Los printers la consultan — ya no hay MAC quemada.
  Se edita en Mantenimiento → Configurar Dispositivo (campo + flags +
  botón "Emparejadas" que lista `BluetoothAdapter.bondedDevices`
  — requiere BLUETOOTH_CONNECT en runtime en Android 12+ — y botón
  "Probar impresión" → `PrinterManager.printTestPage(context, mac, id)`
  imprime página de prueba con la MAC del campo sin guardarla).
  Ojo: las térmicas aceptan SPP inseguro — imprimen aunque NO estén
  emparejadas a nivel de SO (`createInsecureRfcommSocket` fallback).

### Sesión

`SharedPreferences("ParkingSession")`: `userType`, `nombre_completo`, operador
logueado. El login valida contra `IOT_sp_ValidarOperador`.

## 4. Estructura

```
app/src/main/java/com/cepa/parqueo/
├── *Activity.kt            Pantallas (Login, Home, Ingreso, Pago, Salida,
│                           TicketPerdido, Reimpresion, AperturaCierre,
│                           Mantenimiento, GestionUsuarios, ConfigurarBarrera…)
├── DrawerActivity.kt       Base con menú lateral + permisos por rol
├── User.kt / UserType      Modelo + enum de roles
├── UserPermissions.kt      canAccess*() por rol
├── database/
│   ├── DatabaseHelper.kt   Conexión jTDS + ServerConfig (SharedPreferences)
│   ├── VehiculoRepository.kt    Entradas, montos, pagos, salidas, extraviados
│   ├── OperadorRepository.kt    Login/operadores
│   ├── AperturaCierreRepository.kt / AperturaManualRepository.kt
│   ├── DispositivoManager.kt    Identidad del dispositivo (ENTRY/POS…)
│   └── SiteConfigCache.kt       Cache de IOT_ControlDeSitio
├── hardware/PlumaController.kt  Barrera física
└── printer/                Impresión térmica (tickets, reporte X, cierre)
```

## 5. SPs que consume la app

`IOT_sp_ValidarOperador`, `ListarOperadores`, `CrearOperador`,
`RegistrarEntradaApp`, `RegistrarSalida`, `RegistrarSalidaSinCobro`,
`RegistrarSalidaYReingresoPorGracia`, `CalcularMonto`,
`RegistrarPagoDesdeApp`, `MarcarPagoSinCobro`, `CrearTicketExtraviado`,
`CrearTicketExtraviadoPesado`, `IncrementarBitCopy`, `ListarTarifas`,
`ObtenerConfigSitio`, `ObtenerModoCobro`, `CambiarModoCobro`,
`ObtenerTiempoGracia`, `GuardarTiempoGracia`, `RegistrarApertura`,
`RegistrarCierre`, `GenerarReporteX`, `ObtenerEstadoApertura`,
`ObtenerLogsParaApertura`, `AgregarLogAContexto`, `QuitarLogDeContexto`,
`ListarTodosLosTiposLog`, `EjecutarAperturaManualConLog`,
`RegistrarDispositivo`, `ListarBarreras`.

- **Descuentos (implementado 2026-12-15):** `DescuentoRepository` consume
  `IOT_sp_ListarTiposDescuentos`, `IOT_sp_AplicarDescuento`, `IOT_sp_QuitarDescuento`.
  `PagoVehiculoActivity` muestra el botón "Aplicar/Cambiar Descuento" solo para
  `CAJA`/`ADMINISTRADOR` (`canApplyDiscount()`) y solo si el ticket no pagó;
  muestra el descuento activo y el monto antes/después (columnas extra de
  `IOT_sp_CalcularMonto` leídas de forma tolerante — si la BD del sitio no
  tiene el módulo, la app sigue igual). El catálogo se administra desde el
  portal web (`/visitas/descuentos.html`).
- **Tarjetas Recargables (implementado 2026-12-21):**
  `TarjetaRecargableRepository` consume `IOT_sp_PagarConTarjetaRecargable`
  (débito TODO-o-NADA del saldo, `OperationType=4` en el ticket).
  `PagoVehiculoActivity` agrega la opción "Tarjeta Recargable" al selector de
  método (solo tickets normales — en tickets TR el débito ya ocurre dentro de
  `RegistrarPagoDesdeApp`) → diálogo pide el código → confirmación → débito.
  `CalculoMonto` lee tolerante las columnas TR extra del SP
  (`SaldoTarjeta/MontoDebitar/MontoEnCaja/FondosSuficientes/MensajeTarjeta`) y
  `esTarjetaTR()` detecta tickets TR → `tvTarjetaInfo` muestra
  "saldo · débito · en caja" (+ aviso SIN FONDOS en rojo).
  `ParkingSession.id_operador` (Int) alimenta `@IdOperador` del SP.
  Las tarjetas se administran en el portal (`/visitas/tarjetas-recargables.html`).
  - **Gestión desde la app:** `RecargaTarjetaActivity` (DrawerActivity,
    `nav_recarga_tarjeta`, título "Tarjetas Recargables") con dos modos:
    RECARGA — consulta ficha (`ConsultarSaldoTarjeta`) y recarga
    (`RecargarTarjeta`, metodoPago 1=Efectivo/2=Tarjeta); NUEVA — formulario
    (código/titular/DUI/teléfono/vencimiento con DatePicker/nivel desde
    `ListarNivelesTarjeta`/saldo inicial+método) → `CrearTarjetaRecargable`.
    Ambas imprimen recibo térmico con `TarjetaTicketPrinter` (mismo patrón
    Bluetooth SPP que `PagoTicketPrinter`; data class `TarjetaTicketData`,
    tipos "RECARGA"/"ALTA"). Solo `CAJA`/`ADMINISTRADOR` (`canRechargeCard()`
    — mismo criterio que descuentos): oculta el item del drawer y la card
    del Home para otros roles.
  - **Espacios en Home:** card "Espacios disponibles" muestra
    `ObtenerEspaciosDisponibles` (TotalEspacios/VehiculosDentro/Disponibles/
    EstadoCapacidad DISPONIBLE-CASI_LLENO-LLENO); refresca en `onResume` y
    al tocar la card; badge `bg_pill` con tint por estado.
- **Compilar:** usar JDK 11+ (`JAVA_HOME="D:\Android Studio\jbr"`) — el
  `java` del PATH es JRE 8 y AGP 8.13 falla con él.

## 6. Reglas de diseño

- **Lógica de negocio SIEMPRE en SPs** (`IOT_sp_*` en la BD `Datapark`) — es el
  contrato común app/API/dispositivos. La app solo llama y muestra.
- **Todo dinámico/multi-sitio:** hay parqueos distintos; tarifas, descuentos,
  config de sitio y roles se leen de la BD, nada hardcodeado.
- Cambios de BD se hacen en el proyecto API (`D:\proyectos\ParqueoIzalcoAPI`,
  scripts en `DB/YYYY-MM-DD_*.sql`); aquí solo se consume.
- Al agregar un feature nuevo verificar: ¿el SP existe? ¿qué columnas
  devuelve? ¿qué rol puede usarlo? (preguntar al usuario si no está claro).

## 7. Qué NO hacer sin autorización

- Cambiar `DatabaseHelper`, credenciales default o el mecanismo de conexión.
- Modificar SPs/tablas existentes (se hacen desde el proyecto API).
- Introducir Retrofit/HTTP a la API — la arquitectura es JDBC directo.
- Cambiar roles, `UserPermissions` o el Drawer sin avisar.

---

*Creado 2026-12-15 — análisis del código fuente de la app.*
