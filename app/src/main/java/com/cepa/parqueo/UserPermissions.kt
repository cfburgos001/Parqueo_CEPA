package com.cepa.parqueo

/**
 * Funciones de extensión para verificar permisos de usuario
 */
fun UserType.canAccessMaintenance(): Boolean {
    return this == UserType.ADMINISTRADOR
}

fun UserType.canAccessEntry(): Boolean {
    // CAJA no puede registrar entradas
    return this != UserType.CAJA
}

fun UserType.canAccessExit(): Boolean {
    return true // Todos pueden registrar salidas
}

/**
 * CAJA solo puede cobrar, no puede abrir la pluma
 */
fun UserType.canOpenGate(): Boolean {
    return this != UserType.CAJA
}

/**
 * Verifica si el usuario es tipo CAJA
 */
fun UserType.isCaja(): Boolean {
    return this == UserType.CAJA
}

/**
 * Solo CAJA y ADMINISTRADOR pueden aplicar/quitar descuentos a tickets
 */
fun UserType.canApplyDiscount(): Boolean {
    return this == UserType.CAJA || this == UserType.ADMINISTRADOR
}

/**
 * Solo CAJA y ADMINISTRADOR pueden recargar tarjetas recargables
 * (es un cobro de dinero, mismo criterio que los descuentos)
 */
fun UserType.canRechargeCard(): Boolean {
    return this == UserType.CAJA || this == UserType.ADMINISTRADOR
}