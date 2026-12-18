package com.titanvps.desktop

import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.channels.Channel
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** The installer invokes the exe directly with one quoted URI, never through a command shell. */
internal object ImportProtocol {
    const val ARG = "--import-url"
    private const val SAME_LOGON = 2 // CRYPTPROTECTMEMORY_SAME_LOGON
    private interface Crypt32 : StdCallLibrary {
        fun CryptProtectMemory(data: ByteArray, size: Int, flags: Int): Boolean
        fun CryptUnprotectMemory(data: ByteArray, size: Int, flags: Int): Boolean
    }

    private val windows by lazy { Native.load("Crypt32", Crypt32::class.java) }
    private val random by lazy { SecureRandom() }

    fun fromArgs(args: Array<String>): String? {
        if (args.size != 2 || args[0] != ARG) return null
        val link = args[1]
        if (!link.startsWith("titan://", true) && !link.startsWith("titanvps://", true)) return null
        return SubscriptionImport.parse(link, Links::isAllowed)
    }

    // A one-use key wrapped for this Windows logon only. No user profile files or
    // plaintext subscriptions on the local port. GCM also rejects modified messages.
    fun send(out: DataOutputStream, url: String) {
        val key = ByteArray(32).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            val data = cipher.doFinal(url.toByteArray(Charsets.UTF_8))
            check(windows.CryptProtectMemory(key, key.size, SAME_LOGON))
            out.writeInt(data.size)
            out.write(key)
            out.write(nonce)
            out.write(data)
            out.flush()
        } finally { key.fill(0) }
    }

    fun receive(input: DataInputStream): String? {
        val size = input.readInt()
        if (size !in 17..32768) return null
        val key = ByteArray(32).also(input::readFully)
        val nonce = ByteArray(12).also(input::readFully)
        val data = ByteArray(size).also(input::readFully)
        try {
            if (!windows.CryptUnprotectMemory(key, key.size, SAME_LOGON)) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            val link = runCatching { String(cipher.doFinal(data), Charsets.UTF_8) }.getOrNull() ?: return null
            return SubscriptionImport.parse(link, Links::isAllowed)
        } finally { key.fill(0) }
    }
}

/** A second start brings the window to the front, including while the first copy is still starting. */
class SingleInstance private constructor(private val server: ServerSocket) {
    val requests = Channel<String?>(capacity = 8)

    init {
        thread(isDaemon = true, name = "single-instance") {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        socket.soTimeout = 1500
                        // A plain launch just connects and closes, as in previous versions.
                        val url = runCatching { ImportProtocol.receive(DataInputStream(socket.getInputStream())) }.getOrNull()
                        val accepted = requests.trySend(url).isSuccess
                        if (accepted && url != null) socket.getOutputStream().write(1)
                    }
                }
            }
        }
    }

    companion object {
        private const val PORT = 47613

        /** Wait for a previous copy quitting to restart elevated. A running copy handles new links. */
        fun claim(waitMs: Long = 0, incoming: String? = null): SingleInstance? {
            val loopback = InetAddress.getLoopbackAddress()
            val until = System.currentTimeMillis() + waitMs
            while (System.currentTimeMillis() < until) {
                runCatching { return SingleInstance(ServerSocket(PORT, 4, loopback)) }
                Thread.sleep(200)
            }
            return runCatching { SingleInstance(ServerSocket(PORT, 4, loopback)) }.getOrElse {
                val other = runCatching { Socket(loopback, PORT) }.getOrNull()
                    ?: return SingleInstance(ServerSocket(0, 4, loopback))
                val delivered = other.use { socket ->
                    incoming == null || runCatching {
                        socket.soTimeout = 3500
                        ImportProtocol.send(DataOutputStream(socket.getOutputStream()), incoming)
                        socket.getInputStream().read() == 1
                    }.getOrDefault(false)
                }
                if (!delivered) {
                    Splash.close()
                    javax.swing.JOptionPane.showMessageDialog(
                        null, "Не удалось передать ключ в Titan VPS. Закройте приложение через трей и снова откройте ссылку.",
                        "Titan VPS", javax.swing.JOptionPane.WARNING_MESSAGE,
                    )
                }
                null
            }
        }
    }
}
