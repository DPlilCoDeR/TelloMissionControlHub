package server

import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss")

/** Escriu un missatge amb l'hora. No s'hi han d'escriure mai contrasenyes ni tokens. */
fun log(message: String) = println("[${LocalTime.now().format(timeFormat)}] $message")
