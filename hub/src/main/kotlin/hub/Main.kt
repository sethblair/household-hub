package hub

import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import java.io.File

/** Usage: hub [data folder] [web folder] [port] */
fun main(args: Array<String>) {
    val data = File(args.getOrElse(0) { "data" })
    val store = Store(data)
    val web = File(args.getOrElse(1) { "web" })
    val port = args.getOrElse(2) { "8420" }.toInt()
    val hub = Hub(store, folder(web), photosDir = data, house = House(store, null))
    println("Open http://localhost:$port on this device.")
    println("Pairing code: ${hub.pairing.newCode()} (works once, for 10 minutes)")
    // Listens everywhere, but Network.allowed turns away anyone outside this device and the private network.
    embeddedServer(CIO, port = port, host = "0.0.0.0") { hub.install(this) }.start(wait = true)
}
