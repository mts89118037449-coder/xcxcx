package com.zagruzchik.app

import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/** The QR contains a private IPv4 address, port and ephemeral AES key. */
internal object ProfileLink {
    private const val LIMIT = 16 * 1024 * 1024
    private val random = SecureRandom()
    private fun crypt(mode: Int, key: ByteArray, iv: ByteArray, bytes: ByteArray): ByteArray =
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            doFinal(bytes)
        }

    class Session(val code: String, private val server: ServerSocket) : Closeable {
        override fun close() = server.close()
    }

    internal fun receipt(key:ByteArray, iv:ByteArray) =
        javax.crypto.Mac.getInstance("HmacSHA256").run {
            init(javax.crypto.spec.SecretKeySpec(key,"HmacSHA256"))
            doFinal(iv)
        }

    fun serve(address: Inet4Address, profile: String, received:()->Unit = {}): Session {
        require(address.isSiteLocalAddress)
        val key = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val plain = profile.toByteArray()
        require(plain.size in 1..LIMIT)
        val encrypted = crypt(Cipher.ENCRYPT_MODE, key, iv, plain)
        val server = ServerSocket(0, 3, address)
        server.soTimeout = 1000
        val raw = ByteBuffer.allocate(22).put(address.address).putShort(server.localPort.toShort()).put(key).array()
        val code = "SA2" + raw.joinToString("") { "%02X".format(it) }
        thread(name = "profile-send", isDaemon = true) {
            server.use {
                val end = System.nanoTime() + 300_000_000_000L
                while (!server.isClosed && System.nanoTime() < end) {
                    if (server.isClosed) break
                    val peer = try { server.accept() } catch (_: SocketTimeoutException) { continue }
                        catch (_: IOException) { break }
                    runCatching {
                        peer.use {
                            peer.soTimeout = 15000
                            if (DataInputStream(peer.getInputStream()).readInt() == 0x53413221) {
                                DataOutputStream(peer.getOutputStream()).apply {
                                    writeInt(encrypted.size)
                                    write(iv)
                                    write(encrypted)
                                    flush()
                                }
                                val ack=ByteArray(32)
                                DataInputStream(peer.getInputStream()).readFully(ack)
                                if(java.security.MessageDigest.isEqual(ack,receipt(key,iv))) {
                                    server.close()
                                    received()
                                }
                            }
                        }
                    }
                }
            }
        }
        return Session(code, server)
    }

    fun valid(code: String) = code.matches(Regex("SA2[0-9A-F]{44}"))

    fun receive(code: String, socket: Socket, validate: (ByteArray) -> Unit = {}, progress: (Int) -> Unit = {}): ByteArray = socket.use {
        require(valid(code))
        val raw = ByteBuffer.wrap(code.drop(3).chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        val host = InetAddress.getByAddress(ByteArray(4).also { raw.get(it) })
        val port = raw.short.toInt() and 65535
        require(host.isSiteLocalAddress && port >= 1024)
        val key = ByteArray(16).also { raw.get(it) }
        socket.connect(InetSocketAddress(host, port), 6000)
        socket.soTimeout = 15000
        DataOutputStream(socket.getOutputStream()).writeInt(0x53413221)
        val input = DataInputStream(socket.getInputStream())
        val size = input.readInt()
        require(size in 17..(LIMIT + 16))
        val iv = ByteArray(12).also { input.readFully(it) }
        val bytes = ByteArray(size)
        var done = 0
        var reported = -1
        while (done < size) {
            val n = minOf(size-done,65536)
            input.readFully(bytes,done,n)
            done += n
            val pct = done * 100 / size
            if (pct > reported && pct < 100) {
                progress(pct)
                reported = pct
            }
        }
        val verified = crypt(Cipher.DECRYPT_MODE,key,iv,bytes)
        validate(verified)
        // Older senders close immediately after writing the payload.
        runCatching { socket.getOutputStream().apply { write(receipt(key,iv)); flush() } }
        progress(100)
        verified
    }
}
