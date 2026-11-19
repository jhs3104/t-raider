package com.traid.support.toss

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 마스터 키가 없거나 맞지 않아 풀 수 없다. 메시지에는 값도 경로도 담지 않는다. */
class CredentialCryptoException(
    message: String,
) : RuntimeException(message)

/**
 * 토스 키를 DB에 암호화해서 두기 위한 AES-256-GCM. 값마다 무작위 12바이트 nonce를 만들어 앞에 붙이고 base64로 적는다.
 * 마스터 키는 파일에 든 무작위 32바이트다. 파일은 암호화가 처음 필요할 때 만들고(가능하면 소유자만 읽고 쓰기),
 * 풀기만 할 때는 만들지 않는다. 키 내용과 경로는 로그에 남기지 않는다.
 */
class TossCredentialCipher(
    private val keyFile: Path,
) {
    private val random = SecureRandom()

    fun encrypt(plain: String): String {
        val key = loadKey(create = true)
        val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        val c = Cipher.getInstance(ALGORITHM)
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        return Base64.getEncoder().encodeToString(nonce + c.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    fun decrypt(encoded: String): String {
        try {
            val key = loadKey(create = false)
            val raw = Base64.getDecoder().decode(encoded)
            val c = Cipher.getInstance(ALGORITHM)
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, raw.copyOfRange(0, NONCE_BYTES)))
            return String(c.doFinal(raw, NONCE_BYTES, raw.size - NONCE_BYTES), Charsets.UTF_8)
        } catch (e: CredentialCryptoException) {
            throw e
        } catch (e: Exception) {
            throw CredentialCryptoException("토스 키 복호화 실패")
        }
    }

    @Synchronized
    private fun loadKey(create: Boolean): ByteArray {
        if (Files.exists(keyFile)) {
            val bytes = Files.readAllBytes(keyFile)
            if (bytes.size != KEY_BYTES) throw CredentialCryptoException("마스터 키 형식이 맞지 않다")
            return bytes
        }
        if (!create) throw CredentialCryptoException("마스터 키 없음")
        val bytes = ByteArray(KEY_BYTES).also { random.nextBytes(it) }
        keyFile.toAbsolutePath().parent?.let { Files.createDirectories(it) }
        try {
            Files.createFile(keyFile, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } catch (e: UnsupportedOperationException) {
            Files.createFile(keyFile) // POSIX 권한이 없는 파일 시스템(Windows)
        }
        Files.write(keyFile, bytes)
        return bytes
    }

    private companion object {
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        const val KEY_BYTES = 32
    }
}
