package nl.serverhub.desktop

import nl.serverhub.ui.*
/** Hulpprogramma voor de test: probeert ServerDeck een tweede keer te starten. */
fun main(args: Array<String>) { println(SingleInstance.acquire(java.io.File(args[0])) {}) }
