package com.cepa.parqueo

import com.cepa.parqueo.database.PermisosManager

/**
 * Permisos por rol — delegan en PermisosManager (matriz IOT_PermisosApp
 * sincronizada desde BD; si el sitio no la tiene, usa los defaults que
 * antes estaban quemados aquí). Además el DrawerActivity combina cada
 * permiso con las capacidades del dispositivo (DispositivoManager).
 */
fun UserType.canAccessMaintenance(): Boolean =
    PermisosManager.puede("MANTENIMIENTO", this)

fun UserType.canAccessEntry(): Boolean =
    PermisosManager.puede("ENTRADA", this)

fun UserType.canAccessExit(): Boolean =
    PermisosManager.puede("SALIDA", this)

fun UserType.canOpenGate(): Boolean =
    PermisosManager.puede("PLUMA", this)

fun UserType.canApplyDiscount(): Boolean =
    PermisosManager.puede("DESCUENTOS", this)

fun UserType.canRechargeCard(): Boolean =
    PermisosManager.puede("RECARGA", this)

fun UserType.canReprint(): Boolean =
    PermisosManager.puede("REIMPRESION", this)

fun UserType.canIssueLostTicket(): Boolean =
    PermisosManager.puede("TICKET_PERDIDO", this)

fun UserType.canDoCortes(): Boolean =
    PermisosManager.puede("CORTES", this)

fun UserType.canCharge(): Boolean =
    PermisosManager.puede("COBRO", this)

/**
 * Verifica si el usuario es tipo CAJA
 */
fun UserType.isCaja(): Boolean {
    return this == UserType.CAJA
}
