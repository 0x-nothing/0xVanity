package com.example.vanityaddress

import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.jcajce.provider.digest.Keccak
import java.math.BigInteger
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

object VanityGenerator {
    private val curve = SECNamedCurves.getByName("secp256k1")
    private val curveN: BigInteger = curve.n

    fun findBySuffix(
        suffix: String,
        threadCount: Int = max(1, Runtime.getRuntime().availableProcessors()),
        shouldStop: () -> Boolean,
        onProgress: (attempts: Long, elapsedMs: Long) -> Unit
    ): VanityResult? {
        val normalizedSuffix = suffix.lowercase()
        val startNs = System.nanoTime()
        val attempts = AtomicLong(0)
        val failures = AtomicLong(0)
        val shouldHalt = AtomicBoolean(false)
        val resultRef = AtomicReference<VanityResult?>(null)
        val errorRef = AtomicReference<Exception?>(null)

        val workers = Executors.newFixedThreadPool(threadCount)
        val progress = Executors.newSingleThreadScheduledExecutor()

        progress.scheduleAtFixedRate(
            {
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                onProgress(attempts.get(), elapsedMs)
            },
            0,
            500,
            TimeUnit.MILLISECONDS
        )

        repeat(threadCount) {
            workers.submit {
                val random = SecureRandom()
                while (!shouldHalt.get() && !shouldStop()) {
                    try {
                        val privateKey = createPrivateKey(random)
                        val publicPoint = curve.g.multiply(privateKey).normalize()
                        val publicKey = publicPoint.getEncoded(false)
                        val addressNoPrefix = ethereumAddressFromPublicKey(publicKey)
                        val totalAttempts = attempts.incrementAndGet()

                        if (addressNoPrefix.endsWith(normalizedSuffix)) {
                            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                            val result = VanityResult(
                                address = "0x$addressNoPrefix",
                                privateKey = "0x" + privateKey.toString(16).padStart(64, '0'),
                                attempts = totalAttempts,
                                elapsedMs = elapsedMs
                            )
                            if (resultRef.compareAndSet(null, result)) {
                                shouldHalt.set(true)
                            }
                        }
                    } catch (_: Exception) {
                        // If key generation keeps failing, stop instead of looping forever.
                        val totalFailures = failures.incrementAndGet()
                        if (totalFailures >= 500 && attempts.get() == 0L) {
                            errorRef.compareAndSet(
                                null,
                                IllegalStateException("Cannot generate EVM keys on this device/runtime.")
                            )
                            shouldHalt.set(true)
                        }
                    }
                }
            }
        }

        workers.shutdown()
        while (!workers.awaitTermination(200, TimeUnit.MILLISECONDS)) {
            if (shouldStop()) {
                shouldHalt.set(true)
                workers.shutdownNow()
                break
            }
        }

        progress.shutdownNow()
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
        onProgress(attempts.get(), elapsedMs)

        errorRef.get()?.let { throw it }
        return resultRef.get()
    }

    private fun createPrivateKey(random: SecureRandom): BigInteger {
        while (true) {
            val privateKeyBytes = ByteArray(32)
            random.nextBytes(privateKeyBytes)
            val privateKey = BigInteger(1, privateKeyBytes)
            if (privateKey > BigInteger.ZERO && privateKey < curveN) {
                return privateKey
            }
        }
    }

    private fun ethereumAddressFromPublicKey(uncompressedPublicKey: ByteArray): String {
        // Input is 65-byte uncompressed EC key: 0x04 || X(32) || Y(32)
        val digest = Keccak.Digest256()
        digest.update(uncompressedPublicKey, 1, 64)
        val hash = digest.digest()
        return toHex(hash.copyOfRange(12, 32))
    }

    private fun toHex(bytes: ByteArray): String {
        val hexChars = "0123456789abcdef".toCharArray()
        val out = CharArray(bytes.size * 2)
        var i = 0
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out[i++] = hexChars[v ushr 4]
            out[i++] = hexChars[v and 0x0F]
        }
        return String(out)
    }
}
