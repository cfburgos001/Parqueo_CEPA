package com.cepa.parqueo

import java.util.Date

/**
 * Datos para imprimir el recibo de una operación de tarjeta recargable.
 * tipo: "RECARGA" (abono de saldo) o "ALTA" (tarjeta nueva creada).
 */
data class TarjetaTicketData(
    val tipo: String,              // "RECARGA" o "ALTA"
    val codigoTarjeta: String,
    val nombreTitular: String,
    val nivel: String,
    val fechaVencimiento: String,
    val montoOperacion: Double,    // monto recargado o saldo inicial
    val saldoAnterior: Double?,
    val saldoNuevo: Double?,
    val metodoPago: String,        // "Efectivo" o "Tarjeta"
    val operador: String,
    val idDispositivo: String,
    val fecha: Date
)
