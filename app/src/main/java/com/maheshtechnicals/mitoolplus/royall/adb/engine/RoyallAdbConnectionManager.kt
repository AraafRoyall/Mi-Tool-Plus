package com.maheshtechnicals.mitoolplus.royall.adb.engine

import com.maheshtechnicals.mitoolplus.royall.adb.RoyallAdbSessionService

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbConnection
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.ConcurrentHashMap
import javax.security.auth.x500.X500Principal

/**
 * Network ADB session owner for Royall Tools.
 *
 * This intentionally does not use UsbHub or the existing USB ADB transport.
 * Keep this singleton alive for the process lifetime so the Android Keystore
 * identity remains stable and paired devices can remember this host.
 */
class RoyallAdbConnectionManager private constructor(context: Context) : AbsAdbConnectionManager() {

    private val appContext = context.applicationContext
    private val sessionPreferences = appContext.getSharedPreferences("royall_adb_session", Context.MODE_PRIVATE)
    private val settingsPreferences = appContext.getSharedPreferences("royall_adb_settings", Context.MODE_PRIVATE)
    private val identity = RoyallAdbIdentity.load(appContext)
    private val activeCommandStreams = ConcurrentHashMap.newKeySet<AdbStream>()
    private val cancelledCommandStreams = ConcurrentHashMap.newKeySet<AdbStream>()
    private val connectionStateLock = Any()

    @Volatile
    private var activeAdbConnection: AdbConnection? = null

    @Volatile
    private var pendingProbeSocket: Socket? = null
    private val connectionMutex = Mutex()
    private val shellCommandMutex = Mutex()

    @Volatile
    private var connectedHost: String? = sessionPreferences.getString("host", null)

    @Volatile
    private var connectedPort: Int = sessionPreferences.getInt("port", -1)

    @Volatile
    private var connectedLabel: String = sessionPreferences.getString("label", "Wireless ADB") ?: "Wireless ADB"

    @Volatile
    private var shellReady: Boolean = false

    @Volatile
    private var connectionAttemptActive: Boolean = false

    suspend fun cancelPendingConnection() {
        withContext(Dispatchers.IO) {
            if (connectionAttemptActive || !connected()) {
                runCatching { pendingProbeSocket?.close() }
                pendingProbeSocket = null
                shellReady = false
                closeActiveConnection()
            }
        }
    }

    @Volatile
    private var deviceModel: String = ""

    @Volatile
    private var deviceCodename: String = ""

    @Volatile
    private var androidVersion: String = ""

    fun connectionLabel(): String =
        sessionPreferences.getString("label", null) ?: connectedLabel

    fun connectionDeviceModel(): String = deviceModel

    fun connectionDeviceCodename(): String = deviceCodename

    fun connectionAndroidVersion(): String = androidVersion

    fun connectionEndpoint(): String {
        val host = connectedHost ?: sessionPreferences.getString("host", null)
        val port = if (connectedPort in 1..65535) connectedPort else sessionPreferences.getInt("port", -1)
        return host?.let { if (port in 1..65535) "$it:$port" else it }.orEmpty()
    }

    fun hasSavedSession(): Boolean =
        !sessionPreferences.getString("host", null).isNullOrBlank() &&
            sessionPreferences.getInt("port", -1) in 1..65535

    fun isAutoReconnectEnabled(): Boolean =
        settingsPreferences.getBoolean("auto_reconnect", true)

    fun setAutoReconnectEnabled(enabled: Boolean) {
        settingsPreferences.edit().putBoolean("auto_reconnect", enabled).apply()
    }

    fun defaultTcpPort(): Int =
        settingsPreferences.getInt("default_tcp_port", 5555).coerceIn(1, 65535)

    fun setDefaultTcpPort(port: Int) {
        require(port in 1..65535) { "Enter a valid TCP/IP port." }
        settingsPreferences.edit().putInt("default_tcp_port", port).apply()
    }

    suspend fun reconnectSavedSession(): Boolean {
        if (connected()) return true
        val host = sessionPreferences.getString("host", null)?.takeIf { it.isNotBlank() } ?: return false
        val port = sessionPreferences.getInt("port", -1)
        val label = sessionPreferences.getString("label", "Wireless ADB") ?: "Wireless ADB"
        if (port !in 1..65535) return false
        return try {
            connectToDevice(host, port, label, keepServiceAlive = false)
            connected()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    init {
        setApi(Build.VERSION.SDK_INT)
        setTimeout(18, TimeUnit.SECONDS)
    }

    override fun getPrivateKey(): PrivateKey = identity.privateKey

    override fun getCertificate(): Certificate = identity.certificate

    override fun getDeviceName(): String = "Royall ADB"

    fun connected(): Boolean = shellReady && isTransportConnected()

    suspend fun pairWireless(host: String, pairingPort: Int, pairingCode: String): String =
        withContext(Dispatchers.IO) {
            connectionMutex.withLock {
                val cleanHost = validateHost(host)
                require(pairingPort in 1..65535) { "Enter a valid pairing port." }
                require(pairingCode.length in 6..64 && pairingCode.none { it.isWhitespace() || it == ';' }) {
                    "Enter the pairing code or QR secret supplied by the target phone."
                }

                // Pairing uses a separate temporary TLS socket. Keep an existing authenticated
                // ADB connection alive while a second device is being paired.
                val paired = interruptibleConnectionAttempt { superPair(cleanHost, pairingPort, pairingCode) }
                if (!paired) throw IOException("ADB pairing was not completed.")
                "Paired with $cleanHost. Discovering its ADB connection port…"
            }
        }

    suspend fun connectToDevice(
        host: String,
        port: Int,
        transportLabel: String = "Wireless ADB",
        keepServiceAlive: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        connectionMutex.withLock {
            val cleanHost = validateHost(host)
            require(port in 1..65535) { "Enter a valid ADB port." }

            if (isTransportConnected()) {
                if (connectedHost != cleanHost || connectedPort != port) {
                    throw IOException(
                        "Already connected to ${connectedHost ?: "another device"}:${connectedPort}. " +
                            "Disconnect the current device before connecting to another one."
                    )
                }
                try {
                    val info = verifyShellReady()
                    connectedLabel = transportLabel
                    deviceModel = info.first
                    deviceCodename = info.second
                    androidVersion = info.third
                    shellReady = true
                    persistSession(cleanHost, port, transportLabel, keepServiceAlive)
                    return@withLock "Already connected to $cleanHost:$port" +
                        info.first.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    disconnectQuietly()
                }
            }
            val connected = try {
                connectDirect(cleanHost, port)
            } catch (cancelled: CancellationException) {
                disconnectQuietly()
                throw cancelled
            } catch (error: Exception) {
                disconnectQuietly()
                throw IOException("Could not establish authenticated ADB connection to $cleanHost:$port: ${error.message}", error)
            }

            if (!connected && !isTransportConnected()) {
                disconnectQuietly()
                throw IOException("ADB connection was rejected by $cleanHost:$port. Check that Wireless debugging is enabled and the connect port is current.")
            }

            try {
                val info = verifyShellReady()
                connectedHost = cleanHost
                connectedPort = port
                connectedLabel = transportLabel
                deviceModel = info.first
                deviceCodename = info.second
                androidVersion = info.third
                shellReady = true
                persistSession(cleanHost, port, transportLabel, keepServiceAlive)
                "Connected to $cleanHost:$port" + info.first.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            } catch (cancelled: CancellationException) {
                disconnectQuietly()
                throw cancelled
            } catch (error: Exception) {
                disconnectQuietly()
                throw IOException("ADB authenticated, but the target shell did not respond. Recheck the device and connect port: ${error.message}", error)
            }
        }
    }

    private suspend fun verifyShellReady(): Triple<String, String, String> {
        val output = executeShellCommand(
            "printf '__ROYALL_ADB_READY__\\n'; " +
                "printf '__ROYALL_MARKET__%s\\n' \"$(getprop ro.product.marketname)\"; " +
                "printf '__ROYALL_MODEL__%s\\n' \"$(getprop ro.product.model)\"; " +
                "printf '__ROYALL_DEVICE__%s\\n' \"$(getprop ro.product.device)\"; " +
                "printf '__ROYALL_ANDROID__%s\\n' \"$(getprop ro.build.version.release)\"",
            maxOutputChars = 4096,
            timeoutMs = 12000L
        )
        val lines = output.lineSequence().map { it.trim() }.toList()
        if ("__ROYALL_ADB_READY__" !in lines) {
            throw IOException("ADB shell health check failed: target did not return its ready marker.")
        }
        val marketName = lines.firstOrNull { it.startsWith("__ROYALL_MARKET__") }
            ?.removePrefix("__ROYALL_MARKET__").orEmpty()
        val model = lines.firstOrNull { it.startsWith("__ROYALL_MODEL__") }
            ?.removePrefix("__ROYALL_MODEL__").orEmpty()
        val codename = lines.firstOrNull { it.startsWith("__ROYALL_DEVICE__") }
            ?.removePrefix("__ROYALL_DEVICE__").orEmpty()
        val version = lines.firstOrNull { it.startsWith("__ROYALL_ANDROID__") }
            ?.removePrefix("__ROYALL_ANDROID__").orEmpty()
        val displayName = marketName.ifBlank { model }
        if (displayName.isBlank() && codename.isBlank() && version.isBlank()) {
            throw IOException("ADB shell responded, but device information could not be read.")
        }
        return Triple(displayName, codename, version)
    }

    suspend fun executeShellCommand(
        command: String,
        maxOutputChars: Int = 128000,
        timeoutMs: Long = 45000L
    ): String = withContext(Dispatchers.IO) {
        shellCommandMutex.withLock {
            require(command.isNotBlank()) { "Command cannot be empty." }
            require(command.length <= 8192 && !command.contains('\u0000')) { "Command is too long or invalid." }
            require(maxOutputChars in 1024..1_000_000) { "Invalid output buffer size." }
            require(timeoutMs in 1000L..300000L) { "Invalid command timeout." }
            if (!isTransportConnected()) throw IOException("Connect an ADB device first.")

            // Match libadb-android clients that stop on a unique command marker,
            // rather than waiting for the remote stream to report EOF.
            val marker = "__ROYALL_CMD_END_${UUID.randomUUID().toString().replace("-", "")}__"
            val wrappedCommand = "($command) 2>&1; echo '$marker'"
            val stream = try {
                openAdbStream("shell:$wrappedCommand")
            } catch (error: IOException) {
                shellReady = isTransportConnected()
                throw error
            }
            activeCommandStreams.add(stream)

            try {
                try {
                    val result = withTimeout(timeoutMs) {
                        runInterruptible(Dispatchers.IO) {
                            val reader = BufferedReader(
                                InputStreamReader(stream.openInputStream(), StandardCharsets.UTF_8)
                            )
                            val output = StringBuilder()
                            val buffer = CharArray(4096)
                            var pending = ""
                            var truncated = false
                            var completed = false

                            fun appendBounded(value: String) {
                                if (value.isEmpty()) return
                                val remaining = (maxOutputChars - output.length).coerceAtLeast(0)
                                val accepted = minOf(value.length, remaining)
                                if (accepted > 0) output.append(value, 0, accepted)
                                if (accepted < value.length) truncated = true
                            }

                            while (!completed) {
                                val count = reader.read(buffer)
                                if (count < 0) {
                                    throw IOException("ADB shell stream closed before the command completion marker.")
                                }
                                if (count == 0) continue

                                val chunk = pending + String(buffer, 0, count)
                                val markerIndex = chunk.indexOf(marker)
                                if (markerIndex >= 0) {
                                    appendBounded(chunk.substring(0, markerIndex))
                                    completed = true
                                } else {
                                    val safeLength = (chunk.length - marker.length + 1).coerceAtLeast(0)
                                    if (safeLength > 0) {
                                        appendBounded(chunk.substring(0, safeLength))
                                        pending = chunk.substring(safeLength)
                                    } else {
                                        pending = chunk
                                    }
                                }
                            }

                            val result = output.toString().trim().ifBlank { "(no output)" }
                            if (truncated) {
                                "$result\n[Output truncated at $maxOutputChars characters]"
                            } else {
                                result
                            }
                        }
                    }
                    shellReady = true
                    result
                } catch (timeout: TimeoutCancellationException) {
                    shellReady = isTransportConnected()
                    throw IOException("ADB shell command timed out after ${timeoutMs / 1000} seconds.", timeout)
                } catch (error: IOException) {
                    val cancelledByCaller = !currentCoroutineContext().isActive
                    if (!cancelledByCaller && !cancelledCommandStreams.remove(stream)) {
                        shellReady = isTransportConnected()
                    }
                    throw error
                }
            } finally {
                activeCommandStreams.remove(stream)
                cancelledCommandStreams.remove(stream)
                runCatching { stream.close() }
            }
        }
    }
    /** Cancels active shell or sync streams without disconnecting the authenticated ADB session. */
    fun cancelCurrentCommand() {
        activeCommandStreams.toList().forEach { stream ->
            if (activeCommandStreams.remove(stream)) {
                cancelledCommandStreams.add(stream)
                runCatching { stream.close() }
            }
        }
    }

    /** Downloads a remote file through ADB sync without routing binary data through shell text. */
    suspend fun pullFile(remotePath: String, sink: OutputStream): Long = withContext(Dispatchers.IO) {
        require(remotePath.isNotBlank() && !remotePath.contains('\u0000')) { "Invalid remote path." }
        if (!isTransportConnected()) throw IOException("Connect a wireless ADB device before transferring files.")
        val stream = openAdbStream("sync:")
        activeCommandStreams.add(stream)
        try {
            val input = DataInputStream(stream.openInputStream())
            val output = DataOutputStream(stream.openOutputStream())
            writeSyncRequest(output, "RECV", remotePath)
            var received = 0L
            while (true) {
                val id = readSyncId(input)
                val value = readIntLittleEndian(input)
                when (id) {
                    "DATA" -> {
                        if (value !in 0..65536) throw IOException("Invalid ADB sync data frame.")
                        val buffer = ByteArray(value)
                        input.readFully(buffer)
                        sink.write(buffer)
                        received += value
                    }
                    "DONE" -> {
                        sink.flush()
                        return@withContext received
                    }
                    "FAIL" -> {
                        val message = ByteArray(value.coerceIn(0, 65536)).also(input::readFully)
                        throw IOException(String(message, StandardCharsets.UTF_8))
                    }
                    else -> throw IOException("Unexpected ADB sync response: $id")
                }
            }
            0L
        } finally {
            activeCommandStreams.remove(stream)
            cancelledCommandStreams.remove(stream)
            runCatching { stream.close() }
        }
    }

    /** Uploads a local file through ADB sync; the authenticated ADB connection remains open. */
    suspend fun pushFile(source: InputStream, remotePath: String, mode: Int = 420): Long =
        withContext(Dispatchers.IO) {
            require(remotePath.isNotBlank() && !remotePath.contains('\u0000')) { "Invalid remote path." }
            if (!isTransportConnected()) throw IOException("Connect a wireless ADB device before transferring files.")
            val stream = openAdbStream("sync:")
            activeCommandStreams.add(stream)
            try {
                val input = DataInputStream(stream.openInputStream())
                val output = DataOutputStream(stream.openOutputStream())
                writeSyncRequest(output, "SEND", "$remotePath,$mode")
                val buffer = ByteArray(65536)
                var sent = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    writeSyncHeader(output, "DATA", count)
                    output.write(buffer, 0, count)
                    output.flush()
                    sent += count
                }
                writeSyncHeader(output, "DONE", (System.currentTimeMillis() / 1000L).toInt())
                output.flush()
                val id = readSyncId(input)
                val value = readIntLittleEndian(input)
                when (id) {
                    "OKAY" -> sent
                    "FAIL" -> {
                        val message = ByteArray(value.coerceIn(0, 65536)).also(input::readFully)
                        throw IOException(String(message, StandardCharsets.UTF_8))
                    }
                    else -> throw IOException("Unexpected ADB sync response: $id")
                }
            } finally {
                activeCommandStreams.remove(stream)
                cancelledCommandStreams.remove(stream)
                runCatching { stream.close() }
            }
        }

    private fun writeSyncRequest(output: DataOutputStream, id: String, argument: String) {
        val bytes = argument.toByteArray(StandardCharsets.UTF_8)
        writeSyncHeader(output, id, bytes.size)
        output.write(bytes)
        output.flush()
    }

    private fun writeSyncHeader(output: DataOutputStream, id: String, value: Int) {
        output.write(id.toByteArray(StandardCharsets.US_ASCII))
        output.write(value and 0xff)
        output.write((value ushr 8) and 0xff)
        output.write((value ushr 16) and 0xff)
        output.write((value ushr 24) and 0xff)
    }

    private fun readSyncId(input: DataInputStream): String =
        String(ByteArray(4).also(input::readFully), StandardCharsets.US_ASCII)

    private fun readIntLittleEndian(input: DataInputStream): Int =
        input.readUnsignedByte() or
            (input.readUnsignedByte() shl 8) or
            (input.readUnsignedByte() shl 16) or
            (input.readUnsignedByte() shl 24)


    suspend fun disconnectSession() = withContext(Dispatchers.IO) {
        connectionMutex.withLock {
            cancelCurrentCommand()
            shellReady = false
            closeActiveConnection()
            connectedHost = null
            connectedPort = -1
            connectedLabel = "Wireless ADB"
            deviceModel = ""
            deviceCodename = ""
            androidVersion = ""
            sessionPreferences.edit().clear().commit()
            val usbConnected = RoyallAdbUsbBridge.deviceFlow.value
                ?.let { it.isConnected && it.isAuthorized } == true
            if (!usbConnected) RoyallAdbSessionService.stop(appContext)
        }
    }

    private fun persistSession(host: String, port: Int, label: String, keepServiceAlive: Boolean) {
        connectedHost = host
        connectedPort = port
        connectedLabel = label
        sessionPreferences.edit()
            .putString("host", host)
            .putInt("port", port)
            .putString("label", label)
            .commit()
        if (keepServiceAlive) {
            runCatching { RoyallAdbSessionService.start(appContext) }
        }
    }

    private suspend fun connectDirect(host: String, port: Int): Boolean {
        connectionAttemptActive = true
        try {
            val probeSocket = Socket()
            pendingProbeSocket = probeSocket
            try {
                try {
                    runInterruptible(Dispatchers.IO) {
                        probeSocket.connect(InetSocketAddress(host, port), TCP_PROBE_TIMEOUT_MS)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    throw IOException(
                        "No device is accepting TCP connections at $host:$port. Check the IP address and ADB port.",
                        error
                    )
                }
            } finally {
                if (pendingProbeSocket === probeSocket) pendingProbeSocket = null
                runCatching { probeSocket.close() }
            }

            val connection = AdbConnection.create(
                host,
                port,
                getPrivateKey(),
                getCertificate(),
                Build.VERSION.SDK_INT
            ).apply {
                setDeviceName(getDeviceName())
            }
            val previous = synchronized(connectionStateLock) {
                activeAdbConnection.also { activeAdbConnection = connection }
            }
            if (previous !== connection) runCatching { previous?.close() }

            return runInterruptible(Dispatchers.IO) {
                connection.connect(ADB_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS, false)
            }
        } finally {
            connectionAttemptActive = false
        }
    }

    private fun isTransportConnected(): Boolean =
        activeAdbConnection?.let { it.isConnected() && it.isConnectionEstablished() } == true

    private fun openAdbStream(destination: String): AdbStream {
        val connection = activeAdbConnection
            ?.takeIf { it.isConnected() && it.isConnectionEstablished() }
            ?: throw IOException("Connect an ADB device first.")
        return connection.open(destination)
    }

    private fun closeActiveConnection() {
        val connection = synchronized(connectionStateLock) {
            activeAdbConnection.also { activeAdbConnection = null }
        }
        runCatching { connection?.close() }
    }

    private suspend fun interruptibleConnectionAttempt(block: () -> Boolean): Boolean {
        connectionAttemptActive = true
        return try {
            runInterruptible(Dispatchers.IO, block)
        } finally {
            connectionAttemptActive = false
        }
    }

    private fun superPair(host: String, port: Int, code: String): Boolean =
        super.pair(host, port, code)

    private fun disconnectQuietly() {
        shellReady = false
        closeActiveConnection()
        connectedHost = null
        connectedPort = -1
        connectedLabel = "Wireless ADB"
        deviceModel = ""
        deviceCodename = ""
        androidVersion = ""
    }

    private fun validateHost(raw: String): String {
        val host = raw.trim().removePrefix("[").removeSuffix("]")
        require(RoyallAdbIpAddress.isValid(host)) {
            "Enter a valid IPv4 or IPv6 device address."
        }
        return host
    }

    companion object {
        private const val TCP_PROBE_TIMEOUT_MS = 1200
        private const val ADB_CONNECT_TIMEOUT_SECONDS = 5L

        @Volatile
        private var instance: RoyallAdbConnectionManager? = null

        fun getInstance(context: Context): RoyallAdbConnectionManager =
            instance ?: synchronized(this) {
                instance ?: RoyallAdbConnectionManager(context).also { instance = it }
            }
    }
}

private data class RoyallAdbIdentity(val privateKey: PrivateKey, val certificate: Certificate) {
    companion object {
        private const val KEY_ALIAS = "royall_adb_identity_wrap_v1"
        private const val FILE_NAME = "royall_adb_identity.enc"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val IV_SIZE = 12

        fun load(context: Context): RoyallAdbIdentity {
            val file = File(context.filesDir, FILE_NAME)
            val wrappingKey = getOrCreateWrappingKey()
            if (file.exists()) return decryptIdentity(file, wrappingKey)

            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(2048, SecureRandom())
            val pair = generator.generateKeyPair()
            val now = System.currentTimeMillis()
            val subject = X500Name("CN=Royall ADB Host")
            val builder = JcaX509v3CertificateBuilder(
                subject, BigInteger.valueOf(now.coerceAtLeast(1L)),
                Date(now - 60_000L), Date(now + 10L * 365 * 24 * 60 * 60 * 1000),
                subject, pair.public
            )
            // Use Android's platform JCA provider for RSA signing. The BC provider
            // bundled for ASN.1/X.509 helpers does not expose SHA256withRSA on all
            // Android builds, which previously crashed activity initialization.
            val signer = JcaContentSignerBuilder("SHA256withRSA").build(pair.private)
            val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))
            return RoyallAdbIdentity(pair.private, cert).also { encryptIdentity(file, it, wrappingKey) }
        }

        private fun getOrCreateWrappingKey(): SecretKey {
            val store = java.security.KeyStore.getInstance(KEYSTORE).apply { load(null) }
            (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            generator.init(KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build())
            return generator.generateKey()
        }

        private fun encryptIdentity(file: File, identity: RoyallAdbIdentity, key: SecretKey) {
            val plain = ByteArrayOutputStream().use { bytes ->
                DataOutputStream(bytes).use { out ->
                    val privateBytes = identity.privateKey.encoded
                    val certBytes = identity.certificate.encoded
                    out.writeInt(privateBytes.size); out.write(privateBytes)
                    out.writeInt(certBytes.size); out.write(certBytes)
                }
                bytes.toByteArray()
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            file.writeBytes(cipher.iv + cipher.doFinal(plain))
        }

        private fun decryptIdentity(file: File, key: SecretKey): RoyallAdbIdentity {
            val stored = file.readBytes()
            require(stored.size > IV_SIZE) { "Stored ADB identity is damaged. Clear app data to regenerate it." }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, stored.copyOfRange(0, IV_SIZE)))
            val plain = cipher.doFinal(stored.copyOfRange(IV_SIZE, stored.size))
            DataInputStream(ByteArrayInputStream(plain)).use { input ->
                val privateSize = input.readInt()
                require(privateSize in 1..8192)
                val privateBytes = ByteArray(privateSize).also(input::readFully)
                val certSize = input.readInt()
                require(certSize in 1..8192)
                val certBytes = ByteArray(certSize).also(input::readFully)
                val privateKey = KeyFactory.getInstance("RSA").generatePrivate(
                    java.security.spec.PKCS8EncodedKeySpec(privateBytes)
                )
                val cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(certBytes))
                return RoyallAdbIdentity(privateKey, cert)
            }
        }
    }
}
