package hub

import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import java.io.File
import kotlin.system.exitProcess

private const val USAGE = """Usage:
  hub [data folder] [web folder] [port]                      try it on this computer
  hub server <data folder> <web folder> <port> <key file>    home server, behind Tailscale Serve
  hub code <data folder>                                     a pairing code for the running server
  hub icloud <data folder> <key file>                        connect the iCloud calendar (asks for the app-specific password)"""

fun main(args: Array<String>) {
    try {
        when (args.firstOrNull()) {
            "server" -> { need(args, 5); server(File(args[1]), File(args[2]), args[3].toInt(), File(args[4])) }
            "code" -> { need(args, 2); println("Pairing code: ${Pairing(Store(existing(args[1]))).leaveCode()} (works once, for 10 minutes)") }
            "icloud" -> { need(args, 3); icloud(existing(args[1]), File(args[2])) }
            "-h", "--help", "help" -> println(USAGE)
            else -> trial(args)
        }
    } catch (e: IllegalArgumentException) { System.err.println(e.message); exitProcess(1) }
}

private fun need(args: Array<String>, n: Int) = require(args.size == n) { USAGE }

/** A mistyped folder must not quietly become a new, empty hub. */
private fun existing(path: String) = File(path).also { require(File(it, "docs").isDirectory) { "There is no hub data in $path." } }

private fun trial(args: Array<String>) {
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

/** Everything the tablet's hub does except updating the tablet app. Only Tailscale Serve on the same computer can reach it. */
private fun server(data: File, web: File, port: Int, keyFile: File) {
    apart(data, keyFile)
    require(File(web, "index.html").isFile) { "There is no index.html in $web." }
    val vault = FileVault(keyFile)
    val store = Store(data)
    val hub = Hub(store, folder(web), port = CalDav(store, vault), photosDir = data, house = House(store, vault), served = true)
    hub.calendar?.start()
    println("The hub is running for Tailscale Serve on 127.0.0.1:$port.")
    embeddedServer(CIO, port = port, host = "127.0.0.1") { hub.install(this) }.start(wait = true)
}

private fun apart(data: File, key: File) = require(!key.canonicalFile.startsWith(data.canonicalFile)) { "Keep the key file outside the data folder, so a backup of the data does not hold it." }

/** Typed on the server itself, so the password never passes through a browser. */
private fun icloud(data: File, keyFile: File) {
    apart(data, keyFile)
    val c = requireNotNull(System.console()) { "Run this in a terminal." }
    println("Use an app-specific password from account.apple.com, never your main Apple password.")
    val name = c.readLine("Apple Account email: ").orEmpty().trim()
    val password = String(c.readPassword("App-specific password: ") ?: CharArray(0)).trim().lowercase()
    try { CalDav(Store(data), FileVault(keyFile)).signIn(name, password) }
    catch (e: SignInRefused) { throw IllegalArgumentException("Apple did not accept that. Check the email address and the app-specific password.") }
    catch (e: java.io.IOException) { throw IllegalArgumentException("iCloud could not be reached. Try again in a moment.") }
    println("Connected. Restart the hub, then choose the calendar on its Calendar page.")
}
