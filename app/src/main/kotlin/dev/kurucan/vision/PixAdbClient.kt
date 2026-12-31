package dev.kurucan.vision

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.android.AdbMdns
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.conscrypt.Conscrypt
import java.io.File
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Audited TLS 1.3 + SPAKE2 embedded ADB loopback client using:
 *   - com.github.MuntashirAkon:libadb-android:3.1.1 (dual GPL-3.0-or-later OR Apache-2.0)
 *   - com.github.MuntashirAkon.spake2-java:spake2-android:2.2.1 (LGPL-3.0 + CC0 EdDSA)
 *   - org.conscrypt:conscrypt-android:2.5.3 (Apache-2.0)
 *   - org.bouncycastle:bcpkix-jdk15to18:1.81 / bcprov-jdk15to18:1.81 (Bouncy Castle MIT-style)
 *
 * Security invariants:
 *   - Strictly loopback-only: validates host in {127.0.0.1, localhost, ::1} before EVERY pair/connect.
 *   - RSA-2048 private key is envelope-encrypted with an AndroidKeyStore AES-256-GCM master key.
 *   - Executes ONLY our allowlisted [PixBridge.bridgeStartCommand] launching [PixBridgeServer].
 *   - Revoke wipes encrypted key, cert, Keystore master key, pairing flag, and live server.
 */
class PixAdbClient private constructor(private val appContext: Context) : AbsAdbConnectionManager() {
    private val keyFile = File(appContext.filesDir, KEY_ENC_FILE)
    private val certFile = File(appContext.filesDir, CERT_DER_FILE)

    @Volatile private var cachedKey: PrivateKey? = null
    @Volatile private var cachedCert: Certificate? = null

    init {
        installConscrypt()
        setApi(Build.VERSION.SDK_INT)
        setTimeout(10, TimeUnit.SECONDS)
        setThrowOnUnauthorised(true)
        ensureIdentityLoaded()
    }

    override fun getPrivateKey(): PrivateKey = synchronized(this) {
        ensureIdentityLoaded()
        checkNotNull(cachedKey) { "Pix Bridge private key unavailable" }
    }

    override fun getCertificate(): Certificate = synchronized(this) {
        ensureIdentityLoaded()
        checkNotNull(cachedCert) { "Pix Bridge certificate unavailable" }
    }

    override fun getDeviceName(): String = "Pix-${Build.MODEL}".take(32)

    private fun installConscrypt() {
        runCatching {
            if (Security.getProvider("Conscrypt") == null) {
                Security.insertProviderAt(Conscrypt.newProvider(), 1)
            }
        }.onFailure { Log.w("Pix", "Conscrypt install warning", it) }
    }

    @Synchronized
    private fun ensureIdentityLoaded() {
        if (cachedKey != null && cachedCert != null) return
        if (keyFile.exists() && certFile.exists()) {
            val loaded = runCatching {
                val priv = decryptPrivateKey(keyFile.readBytes())
                val cert = certFile.inputStream().use {
                    CertificateFactory.getInstance("X.509").generateCertificate(it)
                }
                priv to cert
            }.onFailure { Log.w("Pix", "Failed loading bridge identity; regenerating", it) }.getOrNull()
            if (loaded != null) {
                cachedKey = loaded.first
                cachedCert = loaded.second
                return
            }
        }
        generateAndPersistIdentity()
    }

    private fun generateAndPersistIdentity() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val pair = kpg.generateKeyPair()

        val subject = X500Name("CN=PixBridge-${PixBridge.PIX_PACKAGE}")
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 60_000L)
        val notAfter = Date(now + 10L * 365L * 24L * 60L * 60L * 1000L)
        val serial = BigInteger(63, SecureRandom()).abs().max(BigInteger.ONE)
        val builder = JcaX509v3CertificateBuilder(subject, serial, notBefore, notAfter, subject, pair.public)
        val signer = JcaContentSignerBuilder("SHA256withRSA").build(pair.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))

        val encKey = encryptPrivateKey(pair.private.encoded)
        keyFile.writeBytes(encKey)
        certFile.writeBytes(cert.encoded)
        cachedKey = pair.private
        cachedCert = cert
        Log.i("Pix", "Generated envelope-encrypted RSA-2048 Pix Bridge identity")
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(PixBridge.ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(MASTER_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PixBridge.ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                MASTER_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encryptPrivateKey(plainPkcs8: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plainPkcs8)
        return ByteArray(1 + iv.size + ct.size).apply {
            this[0] = iv.size.toByte()
            iv.copyInto(this, 1)
            ct.copyInto(this, 1 + iv.size)
        }
    }

    private fun decryptPrivateKey(blob: ByteArray): PrivateKey {
        require(blob.size > 16) { "Corrupt encrypted bridge key" }
        val ivLen = blob[0].toInt() and 0xFF
        require(ivLen in 12..16 && blob.size > 1 + ivLen + 16) { "Invalid IV length" }
        val iv = blob.copyOfRange(1, 1 + ivLen)
        val ct = blob.copyOfRange(1 + ivLen, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
        val plain = cipher.doFinal(ct)
        return try {
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(plain))
        } finally {
            plain.fill(0)
        }
    }

    private fun requireLoopback(host: String, port: Int) {
        if (!PixBridge.isAllowedLoopbackHost(host)) {
            throw SecurityException("Blocked non-loopback Pix Bridge host: $host")
        }
        if (!PixBridge.isValidPort(port)) {
            throw IllegalArgumentException("Invalid Wireless Debugging port: $port")
        }
    }

    /** Performs real TLS 1.3 + SPAKE2 Wireless Debugging pairing strictly on 127.0.0.1. */
    fun pairLoopback(pairingPort: Int, rawCode: String): Result<Unit> = runCatching {
        val code = PixBridge.validatePairingCode(rawCode)
            ?: throw IllegalArgumentException("Pairing code must be exactly 6 digits")
        requireLoopback(LOOPBACK, pairingPort)
        Log.i("Pix", "Starting loopback TLS1.3+SPAKE2 pairing on $LOOPBACK:$pairingPort")
        val ok = pair(LOOPBACK, pairingPort, code)
        if (!ok) error("Pairing rejected (wrong code or dialog closed)")
        Prefs(appContext).bridgePaired = true
        Log.i("Pix", "Loopback ADB pairing succeeded")
    }

    enum class Stage { CONNECTING, STARTING, VERIFYING }

    /** Discovers the local _adb-tls-connect._tcp port (or uses [explicitPort]), connects over 127.0.0.1, starts [PixBridgeServer], and verifies live binder round-trip. */
    fun connectAndStartBridge(
        explicitPort: Int? = null,
        timeoutMs: Long = 8000L,
        onStage: (Stage) -> Unit = {},
    ): Result<Unit> = runCatching {
        onStage(Stage.CONNECTING)
        var port = explicitPort ?: discoverLocalPort(AdbMdns.SERVICE_TYPE_TLS_CONNECT, timeoutMs)
            ?: error("Wireless Debugging port not found. Ensure Wireless Debugging is turned ON.")
        requireLoopback(LOOPBACK, port)
        Log.i("Pix", "Connecting loopback TLS 1.3 ADB on $LOOPBACK:$port")
        var connectErr: Throwable? = null
        var connected = if (isConnected) true else runCatching { connect(LOOPBACK, port) }
            .onFailure { connectErr = it }.getOrDefault(false)
        if (!connected && explicitPort != null) {
            // Pairing dialog dismissal sometimes rotates/delays the connect port; re-discover once.
            val retryPort = discoverLocalPort(AdbMdns.SERVICE_TYPE_TLS_CONNECT, timeoutMs)
            if (retryPort != null && retryPort != explicitPort) {
                port = retryPort
                requireLoopback(LOOPBACK, port)
                connected = runCatching { connect(LOOPBACK, port) }
                    .onFailure { connectErr = it }.getOrDefault(false)
            }
        }
        if (!connected) {
            val detail = connectErr?.let { " (${it.javaClass.simpleName}: ${it.message})" }.orEmpty()
            error("ADB loopback connection refused on port $port$detail (re-pair if revoked)")
        }
        onStage(Stage.STARTING)
        val cmd = PixBridge.bridgeStartCommand(appContext.applicationInfo.sourceDir)
        check(PixBridge.isAllowedBridgeCommand(cmd)) { "Bridge command failed allowlist check" }
        val attached = CountDownLatch(1)
        val listener = { if (PixBridgeSession.isConnected) attached.countDown() }
        PixBridgeSession.addListener(listener)
        try {
            if (!PixBridgeSession.isConnected) {
                openStream("shell:$cmd").use { stream ->
                    runCatching { stream.flush() }
                    Thread.sleep(400L)
                }
            } else {
                attached.countDown()
            }
            if (!attached.await(6000L, TimeUnit.MILLISECONDS) && !PixBridgeSession.isConnected) {
                error("PixBridgeServer did not attach in time")
            }
        } finally {
            PixBridgeSession.removeListener(listener)
        }
        onStage(Stage.VERIFYING)
        if (!verifyBridgeAlive()) {
            error("PixBridgeServer attached but binder verification failed")
        }
        Log.i("Pix", "Pix Bridge connected and verified (shell UID 2000 restricted)")
    }

    /** Executes a harmless restricted binder round-trip proving UID guard & live IPC work. */
    fun verifyBridgeAlive(): Boolean = runCatching {
        val svc = PixBridgeSession.service ?: return false
        PixBridgeSession.isConnected && svc.hasContent(-1) == -1
    }.getOrDefault(false)

    /** Discovers a loopback mDNS service port using Android NsdManager via libadb-android. */
    fun discoverLocalPort(serviceType: String, timeoutMs: Long = 5000L): Int? {
        val latch = CountDownLatch(1)
        val foundPort = java.util.concurrent.atomic.AtomicReference<Int?>(null)
        val mdns = AdbMdns(appContext, serviceType) { address: InetAddress?, port: Int ->
            val host = address?.hostAddress.orEmpty()
            val isLocal = address == null || isOwnDeviceAddress(address) || PixBridge.isAllowedLoopbackHost(host)
            if (isLocal && PixBridge.isValidPort(port)) {
                foundPort.set(port)
                latch.countDown()
            }
        }
        return try {
            mdns.start()
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            foundPort.get()
        } catch (t: Throwable) {
            Log.w("Pix", "mDNS discovery failed for $serviceType", t)
            null
        } finally {
            runCatching { mdns.stop() }
        }
    }

    private fun isOwnDeviceAddress(address: InetAddress): Boolean {
        if (address.isLoopbackAddress) return true
        val ownAddrs = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .flatMap { it.inetAddresses.toList() }
        }.getOrNull() ?: return address.isSiteLocalAddress
        return ownAddrs.any { it.hostAddress == address.hostAddress }
    }

    /** Revokes pairing credentials, wipes Keystore + encrypted key + cert, disconnects, and stops server. */
    fun revokeAndReset() {
        runCatching { disconnect() }
        PixBridgeSession.detachAndDestroy()
        synchronized(this) {
            cachedKey = null
            cachedCert = null
            runCatching { keyFile.delete() }
            runCatching { certFile.delete() }
            runCatching {
                val ks = KeyStore.getInstance(PixBridge.ANDROID_KEYSTORE).apply { load(null) }
                if (ks.containsAlias(MASTER_KEY_ALIAS)) ks.deleteEntry(MASTER_KEY_ALIAS)
            }
            PixBridge.revokeKeystoreIdentity()
        }
        Prefs(appContext).bridgePaired = false
        Log.i("Pix", "Pix Bridge pairing & Keystore identity revoked")
    }

    companion object {
        const val LOOPBACK = "127.0.0.1"
        private const val MASTER_KEY_ALIAS = "in.uthakkan.pix.bridge_wrap_key"
        private const val KEY_ENC_FILE = "pix_bridge_key.enc"
        private const val CERT_DER_FILE = "pix_bridge_cert.der"

        @Volatile private var instance: PixAdbClient? = null

        fun getInstance(context: Context): PixAdbClient =
            instance ?: synchronized(this) {
                instance ?: PixAdbClient(context.applicationContext).also { instance = it }
            }

        fun hasPersistedIdentity(context: Context): Boolean {
            val app = context.applicationContext
            return File(app.filesDir, KEY_ENC_FILE).exists() && File(app.filesDir, CERT_DER_FILE).exists()
        }
    }
}
