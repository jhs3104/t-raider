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
    /** 임시 파일을 제자리에 하드 링크로 놓는 단계. 테스트에서 실패시켜 대비책을 시험할 수 있다. */
    private val link: (Path, Path) -> Unit = { target, source -> Files.createLink(target, source) },
    /** 대비책이 "파일이 없다"고 확인한 직후에 부르는 지점. 테스트가 그 사이에 파일을 만들어 경쟁을 재현한다. */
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

    /** 마스터 키 파일이 있고 길이가 맞는가. 만들지 않는다. */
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

    /**
     * 같은 디렉터리에 소유자만 읽는 임시 파일을 쓰고, 이미 있는 파일을 덮어쓰지 않는 방식(하드 링크, 안 되면 이동)으로 제자리에 놓는다.
     * 다른 프로세스가 먼저 만들었으면 그 파일을 그대로 쓴다.
     */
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
            // 다른 프로세스가 먼저 만들었다.
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    /**
     * 하드 링크를 못 쓰는 파일 시스템에서의 대비책. 최종 파일을 CREATE_NEW로 직접 만들어(이미 있으면 실패) 그 사이에 나타난
     * 파일을 덮어쓰지 않는다. 이미 있으면 그 파일을 쓴다. 호출한 쪽이 파일을 다시 읽는다.
     */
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
            // 그 사이 다른 프로세스가 만들었다. 그 파일을 쓴다.
        }
    }

    /** POSIX 권한이 없는 파일 시스템(Windows)에서는 ACL을 소유자 전용으로 줄인다. 안 되면 넘어간다. */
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
            // 최선을 다한다.
        }
    }

    private companion object {
        const val ALGORITHM = "AES/GCM/NoPadding"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
        const val KEY_BYTES = 32
    }
}
