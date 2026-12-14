// Offline JVM checks. Compile as a friend of :app:compileStandardDebugKotlin with the Kotlin,
// Compose runtime, coroutines and serialization JVM jars. Only synthetic values; no API calls.
package com.Johnny.wcx.siwc

import com.Johnny.wcx.siwc.auth.*
import javax.crypto.KeyGenerator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

fun main() {
    val models = SiwcProtocol.models("""{"models":[
        {"slug":"model-a","display_name":"Same","visibility":"list"},
        {"slug":"retired","display_name":"Same","visibility":"hide"},
        {"slug":"model-b","display_name":"Same","visibility":"list"}]}""")
    val (first, second) = models
    val verified = SiwcAuth.Status(true, true, "Synthetic", defaultModel = second.slug)
    for (page in SiwcEntry.Page.entries) {
        val canReply = page != SiwcEntry.Page.MODEL && page != SiwcEntry.Page.TEXT_TASK
        val ui = SiwcUi(page, true, "Synthetic",
            textTask = SiwcTextTask.GROUP_DIGEST.takeIf { page == SiwcEntry.Page.TEXT_TASK },
            pickerUse = SiwcUse.FRIEND_SUGGEST.takeIf { page == SiwcEntry.Page.MODEL })
        val auth = verified.copy(purposeSaved = ui.modelUse != null)
        ui.status = auth
        check(!ui.canSave && !ui.canGenerate && ui.selected == null)
        ui.applyCatalog(models)
        check(ui.selected === second && !ui.canSave && ui.canGenerate == canReply)
        ui.draft = "Synthetic"
        ui.select(first)
        check(ui.draft == null && ui.canSave && ui.status == auth)
        val prior = ui.temporarySlug
        ui.resetCatalog()
        val relabelled = first.copy(label = "Updated")
        ui.applyCatalog(listOf(second, relabelled), prior)
        check(ui.selected === relabelled && ui.canSave && ui.status == auth)
        ui.applyCatalog(listOf(second), ui.temporarySlug)
        check(ui.selected == null && !ui.canSave && !ui.canGenerate)
        ui.applyCatalog(models, ui.temporarySlug)
        check(ui.selected === first)
        ui.select(SiwcModel("not-in-list", "Same"))
        check(ui.selected == first)
        ui.busy = SiwcWork.SAVE
        ui.select(second)
        check(!ui.canSave && !ui.canGenerate && ui.selected == first)
        ui.busy = null
        ui.status = auth.copy(defaultModel = first.slug)
        check(!ui.canSave && ui.canGenerate == canReply)
        ui.resetCatalog()
        check(ui.status?.defaultModel == first.slug && !ui.canGenerate && !ui.canSave)
        val renamed = first.copy(label = "New label")
        ui.applyCatalog(listOf(second, renamed))
        check(ui.selected === renamed && !ui.canSave)
        ui.status = auth.copy(defaultModel = "retired")
        ui.applyCatalog(models)
        check(ui.selected == null && !ui.canSave && !ui.canGenerate)
        ui.select(first)
        check(ui.canSave && ui.canGenerate == canReply && ui.status?.defaultModel == "retired")
        ui.status = auth.copy(defaultModel = null, defaultUnreadable = true)
        ui.applyCatalog(models)
        check(ui.selected == null && !ui.canSave && !ui.canGenerate)
        ui.status = auth.copy(defaultModel = null, purposeSaved = false)
        ui.applyCatalog(models)
        check(ui.status?.defaultModel == null)
        if (ui.modelUse != null) {
            check(ui.selected == null && !ui.canSave)
            ui.select(first)
        }
        check(ui.canSave)
        ui.limit = true
        check(!ui.canGenerate && !ui.canSave)
    }
    val disabled = SiwcUi(SiwcEntry.Page.CONNECTION, false, null)
    disabled.status = verified.copy(defaultModel = null)
    disabled.applyCatalog(models)
    check(!disabled.canGenerate && disabled.canSave)
    val picker = SiwcUi(SiwcEntry.Page.MODEL, false, null, pickerUse = SiwcUse.DAILY_REPORT)
    picker.status = verified
    picker.applyCatalog(models)
    check(picker.selected == second && picker.canSave && !picker.canDisplayModel)
    picker.status = verified.copy(purposeSaved = true)
    check(!picker.canSave && picker.canDisplayModel)
    val protected = SiwcUi(SiwcEntry.Page.TEXT_TASK, true, null, textTask = SiwcTextTask.TODO)
    protected.status = verified
    protected.applyCatalog(models)
    val material = checkNotNull(protected.material)
    val note = "  一段已授权的文字。\n"
    material.edit(note)
    material.edit("x".repeat(SiwcProtocol.MAX_MESSAGE + 1))
    check(material.tooLong && !material.canPreview && material.input == note)
    material.edit(note)
    material.showPreview()
    check(!protected.canGenerate && !protected.canSubmitText && material.preview == note)
    material.approve(true)
    check(protected.canSubmitText && material.consumeApproval() == note)
    check(!protected.canSubmitText && material.consumeApproval() == null)
    material.approve(true)
    protected.select(first)
    check(!protected.canSubmitText)
    material.approve(true)
    material.returnToEdit()
    check(!protected.canSubmitText && material.preview == null)
    check(!SiwcProtocol.validModelId("a/b") && !SiwcProtocol.validModelId("a".repeat(181)))

    val tokens = Tokens("synthetic", null, "synthetic", setOf(DIRECT, "resource.invoke"), 1L, "synthetic")
    fun registration(host: String, client: String, subject: String) =
        Accounts(host).signedIn(client, subject, tokens, "Same")
    val owner = registration("install", "one", "person")
    val scope = owner.modelScope()
    check(scope.contentEquals(owner.replaceTokens(tokens).modelScope()))
    val signedOut = owner.replaceTokens(null)
    check(!signedOut.status().signedIn)
    val again = signedOut.signedIn("one", "person", tokens, "New label")
    check(scope.contentEquals(again.modelScope()) && owner.status() != again.status())
    val credentialJson = Json.encodeToString(owner)
    val registrationJson = Json.parseToJsonElement(credentialJson).jsonObject.getValue("entries").jsonArray[0]
    check(registrationJson.jsonObject.keys == setOf("client", "subject", "tokens", "revision", "maskedEmail"))
    val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    val sidecar = VaultCodec.encrypt(second.slug.encodeToByteArray(), key, scope)
    val vault = VaultCodec.encrypt(credentialJson.encodeToByteArray(), key)
    check(VaultCodec.decrypt(sidecar, key, again.modelScope()).decodeToString() == second.slug)
    check(VaultCodec.decrypt(vault, key).decodeToString() == credentialJson)
    check(runCatching { VaultCodec.decrypt(sidecar, key) }.isFailure)
    check(runCatching { VaultCodec.decrypt(vault, key, scope) }.isFailure)
    for (other in listOf(
        registration("another-install", "one", "person"),
        registration("install", "two", "person"),
        registration("install", "one", "another-person"),
    )) {
        check(!scope.contentEquals(other.modelScope()))
        check(runCatching { VaultCodec.decrypt(sidecar, key, other.modelScope()) }.isFailure)
    }
    for (use in SiwcUse.entries) {
        val purposeScope = owner.modelScope(use)
        check(!scope.contentEquals(purposeScope))
        val saved = VaultCodec.encrypt(first.slug.encodeToByteArray(), key, purposeScope)
        check(VaultCodec.decrypt(saved, key, again.modelScope(use)).decodeToString() == first.slug)
        check(runCatching { VaultCodec.decrypt(saved, key, scope) }.isFailure)
        for (otherUse in SiwcUse.entries.filter { it != use })
            check(runCatching { VaultCodec.decrypt(saved, key, owner.modelScope(otherUse)) }.isFailure)
    }
    sidecar[0] = (sidecar[0].toInt() xor 1).toByte()
    check(runCatching { VaultCodec.decrypt(sidecar, key, scope) }.isFailure)
    println("SIWC: all pages, explicit save/override, missing model, registration and vault isolation passed.")
}
