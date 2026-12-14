package com.Johnny.wcx.siwc.auth

import android.app.Application
import android.content.Context
import android.os.Process
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import android.util.AtomicFile
import com.Johnny.wcx.constants.PackageNames
import com.Johnny.wcx.siwc.SiwcProtocol
import com.Johnny.wcx.siwc.SiwcUse
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// Non-data classes: never stringify credentials, even accidentally in diagnostics.
@Serializable
internal class Tokens(
    val access: String,
    val refresh: String?,
    val identity: String,
    val scopes: Set<String>,
    val expiresAt: Long,
    val nonce: String,
) {
    val planEnabled: Boolean get() = DIRECT in scopes && "resource.invoke" in scopes
}

@Serializable
internal class Registration(
    val client: String,
    val subject: String,
    val tokens: Tokens?,
    val revision: String,
    val maskedEmail: String? = null,
)

@Serializable
internal class Accounts(
    val host: String,
    val entries: List<Registration> = emptyList(),
    val selected: Int = -1,
) {
    val active: Registration? get() = entries.getOrNull(selected)
    fun label(i: Int) = "ChatGPT 账号 ${i + 1}" + entries[i].maskedEmail?.let { " · $it" }.orEmpty()

    fun status(): SiwcAuth.Status {
        val item = active
        val tokens = item?.tokens ?: return SiwcAuth.Status(false, false)
        return SiwcAuth.Status(true, tokens.planEnabled, label(selected), item.revision)
    }

    fun signedIn(client: String, subject: String, tokens: Tokens, maskedEmail: String? = null): Accounts {
        val previous = entries.indexOfFirst { it.client == client }
        if (previous >= 0 && entries[previous].subject != subject) {
            throw SiwcAuth.Failure("登录账号与原注册信息不符，未替换原账号")
        }
        val updated = Registration(client, subject, tokens, UUID.randomUUID().toString(), maskedEmail)
        if (previous < 0) return Accounts(host, entries + updated, entries.size)
        return Accounts(host, entries.toMutableList().apply { this[previous] = updated }, previous)
    }

    /** A rotation preserves the selection revision; logout invalidates prior manual consent. */
    fun replaceTokens(tokens: Tokens?): Accounts {
        val item = checkNotNull(active)
        val updated = Registration(item.client, item.subject, tokens, item.revision, item.maskedEmail)
        return Accounts(host, entries.toMutableList().apply { this[selected] = updated }, selected)
    }
}

internal fun standalone(context: Context): Context {
    val app = context.applicationContext
    val expected = PackageNames.MODULE
    val uid = Process.myUid()
    if (app.packageName != expected || context.packageName != expected ||
        Application.getProcessName() != expected || app.applicationInfo.uid != uid ||
        app.packageManager.getApplicationInfo(expected, 0).uid != uid
    ) throw SiwcAuth.Failure("请在独立应用 WCX 中管理 ChatGPT 登录")
    return app
}

/** The only credential file. The no-backup directory also excludes device-to-device transfers. */
internal class CredentialVault(context: Context) {
    private val directory = standalone(context).noBackupFilesDir
    private val file = AtomicFile(File(directory, "siwc-v1.bin"))

    // #229 uses a strict Accounts decoder. Keep its credential bytes/schema untouched on save.
    // Only the validated slug goes in the sidecar; never put a label, token or raw ID in its path.
    private fun modelFile(scope: ByteArray) = AtomicFile(File(directory, "siwc-model-${scope.toHexString()}.bin"))

    fun status(accounts: Accounts, use: SiwcUse? = null): SiwcAuth.Status {
        val status = accounts.status()
        if (!status.planEnabled) return status
        return try {
            // Only absence inherits the account default. A damaged or retired saved
            // purpose choice must not silently use a different model.
            val override = use?.let { readModel(accounts.modelScope(it)) }
            status.copy(defaultModel = override ?: readModel(accounts.modelScope()), purposeSaved = override != null)
        } catch (_: Exception) {
            status.copy(defaultUnreadable = true)
        }
    }

    private fun readModel(scope: ByteArray): String? {
        val encrypted = modelFile(scope).readIfPresent() ?: return null
        val clear = VaultCodec.decrypt(encrypted, key(false), scope)
        val slug = try { clear.decodeToString() } finally { clear.fill(0) }
        check(SiwcProtocol.validModelId(slug))
        return slug
    }

    fun saveDefault(accounts: Accounts, slug: String, use: SiwcUse? = null) {
        require(SiwcProtocol.validModelId(slug))
        val scope = accounts.modelScope(use)
        val clear = slug.encodeToByteArray()
        val encrypted = try { VaultCodec.encrypt(clear, key(false), scope) } finally { clear.fill(0) }
        modelFile(scope).writeAtomic(encrypted)
    }

    private fun key(create: Boolean): SecretKey {
        val alias = "wcx.siwc.v1"
        val provider = "AndroidKeyStore"
        val store = KeyStore.getInstance(provider).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, provider).run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            generateKey()
        }
    }

    private fun AtomicFile.readIfPresent(): ByteArray? = try {
        readFully()
    } catch (e: FileNotFoundException) {
        if (baseFile.exists()) throw e
        null
    }

    fun read(): Accounts? {
        val encrypted = file.readIfPresent() ?: return null
        val clear = VaultCodec.decrypt(encrypted, key(false))
        return try {
            Json.decodeFromString<Accounts>(String(clear, Charsets.UTF_8))
        } finally {
            clear.fill(0)
        }
    }

    fun write(accounts: Accounts) {
        val clear = Json.encodeToString(accounts).toByteArray()
        val encrypted = try { VaultCodec.encrypt(clear, key(true)) } finally { clear.fill(0) }
        file.writeAtomic(encrypted)
    }

    private fun AtomicFile.writeAtomic(encrypted: ByteArray) {
        val stream = startWrite()
        try {
            Os.fchmod(stream.fd, 0x180) // owner read/write only (0600)
            stream.write(encrypted)
            stream.fd.sync()
        } catch (e: Exception) {
            failWrite(stream)
            throw e
        }
        finishWrite(stream)
        // Some AtomicFile implementations report a failed final rename only via a system log.
        check(readFully().contentEquals(encrypted))
    }
}

// The random installation host salts the opaque key. Binding it as GCM AAD also rejects
// credentials or preferences copied from a different registration, including the same label.
internal fun Accounts.modelScope(use: SiwcUse? = null): ByteArray {
    val item = checkNotNull(active)
    val parts = listOf("com.Johnny.wcx/siwc/model/v1", host, item.client, item.subject) + listOfNotNull(use?.name)
    return MessageDigest.getInstance("SHA-256").digest(Json.encodeToString(parts).encodeToByteArray())
}

internal object VaultCodec {
    private val credentialAad = "com.Johnny.wcx/siwc/v1".toByteArray()
    private const val MODE = "AES/GCM/NoPadding"

    fun encrypt(clear: ByteArray, key: SecretKey, aad: ByteArray = credentialAad): ByteArray = Cipher.getInstance(MODE).run {
        init(Cipher.ENCRYPT_MODE, key)
        check(iv.size == 12)
        updateAAD(aad)
        iv + doFinal(clear)
    }

    fun decrypt(encrypted: ByteArray, key: SecretKey, aad: ByteArray = credentialAad): ByteArray = Cipher.getInstance(MODE).run {
        require(encrypted.size > 28)
        init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encrypted, 0, 12))
        updateAAD(aad)
        doFinal(encrypted, 12, encrypted.size - 12)
    }
}
