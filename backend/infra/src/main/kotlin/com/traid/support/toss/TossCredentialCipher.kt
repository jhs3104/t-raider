package com.traid.support.toss

import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64
import java.util.EnumSet
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 메시지에 값도 경로도 담지 않는다. */
class CredentialCryptoException(
    message: String,
) : RuntimeException(message)

/** AES-256-GCM. 마스터 키 내용과 경로는 로그에 남기지 않는다. */
class TossCredentialCipher(
    private val keyFile: Path,
    private val link: (Path, Path) -> Unit = { target, source -> Files.createLink(target, source) },
    private val afterExistsCheck: () -> Unit = {},
) {
    private val random = SecureRandom()

    fun encrypt(
        plain: String,
        createKey: Boolean = true,
    ): String {
        val key = loadKey(create = createKey)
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

    fun keyAvailable(): Boolean =
        Files.isRegularFile(keyFile) && runCatching { Files.size(keyFile) == KEY_BYTES.toLong() }.getOrDefault(false)

    @Synchronized
    private fun loadKey(create: Boolean): ByteArray {
        if (Files.exists(keyFile)) return readKey()
        if (!create) throw CredentialCryptoException("마스터 키 없음")
        createKeyFile()
        return readKey()
    }

    private fun readKey(): ByteArray {
        val bytes = Files.readAllBytes(keyFile)
        if (bytes.size != KEY_BYTES) {
            throw CredentialCryptoException("마스터 키 파일이 비었거나 길이가 맞지 않다. 파일을 직접 확인하라(자동으로 덮어쓰지 않는다)")
        }
        return bytes
    }

    /** 이미 있는 마스터 키 파일은 덮어쓰지 않는다. 덮어쓰면 그 키로 암호화한 값을 풀 수 없게 된다. */
    private fun createKeyFile() {
        val dir = keyFile.toAbsolutePath().parent
        Files.createDirectories(dir)
        val tmp =
            try {
                Files.createTempFile(
                    dir,
                    "master",
                    ".tmp",
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
                )
            } catch (e: UnsupportedOperationException) {
                Files.createTempFile(dir, "master", ".tmp").also { restrictToOwner(it) }
            }
        try {
            Files.write(tmp, ByteArray(KEY_BYTES).also { random.nextBytes(it) })
            try {
                link(keyFile, tmp)
            } catch (e: FileAlreadyExistsException) {
                return
            } catch (e: java.io.IOException) {
                placeWithoutLink(tmp)
            } catch (e: UnsupportedOperationException) {
                placeWithoutLink(tmp)
            }
        } catch (e: FileAlreadyExistsException) {
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    private fun placeWithoutLink(tmp: Path) {
        val bytes = Files.readAllBytes(tmp)
        if (Files.exists(keyFile)) return
        afterExistsCheck()
        try {
            val out =
                try {
                    Files.newByteChannel(
                        keyFile,
                        setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
                    )
                } catch (e: UnsupportedOperationException) {
                    Files
                        .newByteChannel(
                            keyFile,
                            setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                        ).also { restrictToOwner(keyFile) }
                }
            out.use { it.write(java.nio.ByteBuffer.wrap(bytes)) }
        } catch (e: FileAlreadyExistsException) {
        }
    }

    private fun restrictToOwner(path: Path) {
        try {
            val view = Files.getFileAttributeView(path, AclFileAttributeView::class.java) ?: return
            val owner = view.owner
            val entry =
                AclEntry
                    .newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(owner)
                    .setPermissions(EnumSet.allOf(AclEntryPermission::class.java))
                    .build()
            view.acl = listOf(entry)
        } catch (e: Exception) {
        }
    }

    private companion object {
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        const val KEY_BYTES = 32
    }
}
