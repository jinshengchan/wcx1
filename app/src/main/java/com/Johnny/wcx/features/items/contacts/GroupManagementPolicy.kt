package com.Johnny.wcx.features.items.contacts

internal enum class GroupRemovalResult(val description: String) {
    UNAVAILABLE("无法核实名单，未提交"),
    DENIED("身份或权限无法确认，未提交"),
    DUPLICATE("已有相同请求在核对"),
    REJECTED("移出请求未提交"),
    UNCONFIRMED("已提交，结果待确认"),
    ABSENT("已核实成员不在群内"),
}

/**
 * Do not treat queue acceptance as removal. Only trust a full roster that still
 * contains the same operator; two successive absences avoid transient reloads.
 * The observation is not a claim about what caused the membership change.
 */
internal suspend fun verifyGroupRemoval(
    account: String,
    member: String,
    permitted: () -> Boolean,
    roster: () -> Set<String>,
    authorized: () -> Boolean,
    submit: () -> Boolean,
    waitForUpdate: suspend () -> Unit,
): GroupRemovalResult {
    if (account.isBlank() || member.isBlank() || account == member || !permitted()) return GroupRemovalResult.DENIED
    val before = roster()
    if (account !in before || member !in before) return GroupRemovalResult.UNAVAILABLE
    if (!permitted() || !authorized() || !permitted()) return GroupRemovalResult.DENIED
    if (!submit()) return GroupRemovalResult.REJECTED
    var absent = false
    repeat(6) {
        waitForUpdate()
        if (!permitted()) return GroupRemovalResult.UNCONFIRMED
        val now = roster()
        if (!permitted()) return GroupRemovalResult.UNCONFIRMED
        val left = account in now && member !in now
        if (left && absent) return GroupRemovalResult.ABSENT
        absent = left
    }
    return GroupRemovalResult.UNCONFIRMED
}

internal fun groupCsvRow(vararg fields: String): String =
    fields.joinToString(",", postfix = "\r\n") { raw ->
        val text = raw.replace("\u0000", "").replace("\"", "\"\"")
        val first = text.dropWhile { it.isWhitespace() || it.isISOControl() || it == '\uFEFF' }.firstOrNull()
        val safe = if (first != null && first in "=+-@＝＋－＠") "'$text" else text
        "\"$safe\""
    }
