package com.maheshtechnicals.mitoolplus.royall.adb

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
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.security.auth.x500.X500Principal

/**
 * Network ADB session owner for Royall Tools.
 *
 * This intentionally does not use UsbHub or the existing USB ADB transport.
 * Keep this singleton alive for the process lifetime so the Android Keystore
 * identity remains stable and paired devices can remember this host.
 */
class RoyallAdbConnectionManager private constructor(context: Context) : AbsAdbConnectionManager() {

    private val identity = RoyallAdbIdentity.load(context.applicationContext)

    init {
        setApi(Build.VERSION.SDK_INT)
        setTimeout(18, TimeUnit.SECONDS)
    }

    override fun getPrivateKey(): PrivateKey = identity.privateKey

    override fun getCertificate(): Certificate = identity.certificate

    override fun getDeviceName(): String = "Royall ADB"

    fun connected(): Boolean = isConnected()

    suspend fun pairWireless(host: String, pairingPort: Int, pairingCode: String): String =
        withContext(Dispatchers.IO) {
            val cleanHost = validateHost(host)
            require(pairingPort in 1..65535) { "Enter a valid pairing port." }
            require(pairingCode.matches(Regex("\\d{6}"))) { "ADB Wireless Debugging requires the six-digit pairing code." }

            disconnectQuietly()
            val paired = superPair(cleanHost, pairingPort, pairingCode)
            if (!paired) throw IOException("ADB pairing was not completed.")
            "Paired with $cleanHost:$pairingPort. Now connect using the separate ADB connect port."
        }

    suspend fun connectToDevice(host: String, port: Int): String = withContext(Dispatchers.IO) {
        val cleanHost = validateHost(host)
        require(port in 1..65535) { "Enter a valid ADB port." }

        disconnectQuietly()
        val connected = superConnect(cleanHost, port)
        if (!connected && !isConnected()) {
            throw IOException("ADB connection was rejected by $cleanHost:$port.")
        }
        "Connected to $cleanHost:$port"
    }

    suspend fun executeShellCommand(command: String): String = withContext(Dispatchers.IO) {
        require(command.isNotBlank()) { "Command cannot be empty." }
        require(command.length <= 512 && !command.contains('\u0000')) { "Command is too long or invalid." }
        if (!isConnected()) throw IOException("Connect an ADB device first.")

        val stream: AdbStream = openStream("shell:$command")
        try {
            BufferedReader(InputStreamReader(stream.openInputStream(), StandardCharsets.UTF_8)).use { reader ->
                val result = StringBuilder()
                val buffer = CharArray(2048)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    val remaining = 24000 - result.length
                    if (remaining <= 0) break
                    result.append(buffer, 0, minOf(count, remaining))
                    if (result.length >= 24000) break
                }
                result.toString().trim().ifBlank { "(no output)" }
            }
        } finally {
            runCatching { stream.close() }
        }
    }

    suspend fun disconnectSession() = withContext(Dispatchers.IO) {
        disconnect()
    }

    private fun superPair(host: String, port: Int, code: String): Boolean =
        super.pair(host, port, code)

    private fun superConnect(host: String, port: Int): Boolean =
        super.connect(host, port)

    private fun disconnectQuietly() {
        runCatching { disconnect() }
    }

    private fun validateHost(raw: String): String {
        val host = raw.trim().removePrefix("[").removeSuffix("]")
        require(host.isNotBlank() && host.length <= 253 && !host.contains(' ')) {
            "Enter a device IP address or hostname."
        }
        return host
    }

    companion object {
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
