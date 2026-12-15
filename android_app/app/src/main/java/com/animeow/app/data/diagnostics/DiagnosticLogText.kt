package com.animeow.app.data.diagnostics

import java.time.Instant

private val privateAddress = Regex("""(?i)\b(?:[a-z][a-z0-9+.-]*://|www\.)[^\s"'<>]+""")
private val authorization = Regex("""(?im)\b(?:proxy-)?authorization(?:["'])?\s*[:=]\s*[^\r\n]+""")
private val cookie = Regex("""(?im)\b(?:set[-_])?cookie(?:["'])?\s*[:=]\s*[^\r\n]+""")
private val bearer = Regex("""(?i)\bbearer\s+[a-z0-9._~+/=-]+""")
private val personalField = Regex("""(?im)((?:user[-_]?(?:name|id)|account|email|phone|memo|notes?|review|comment|账号|帐号|邮箱|手机号|备注|评价|私人笔记|用户名|用户编号)["']?\s*[:：=]\s*)[^\r\n]*""")
private val emailAddress = Regex("""(?i)(?<![a-z0-9_.+-])[a-z0-9_.+-]+@[a-z0-9_.-]+\.[a-z]{2,}""")
private val secret = Regex(
    """(?i)((?:password|passwd|(?:access[-_]?|refresh[-_]?)?token|api[-_]?key|client[-_]?secret|secret|密码|令牌|密钥)["']?[ \t]*[:：=][ \t]*)[^\r\n]*""",
)

internal fun sanitizeDiagnosticText(value: String, maxLength: Int): String = value
    .replace(personalField, "$1<个人信息已隐藏>")
    .replace(emailAddress, "<邮箱已隐藏>")
    .replace(privateAddress, "<地址已隐藏>")
    .replace(authorization, "<授权信息已隐藏>")
    .replace(cookie, "<会话信息已隐藏>")
    .replace(bearer, "Bearer <已隐藏>")
    .replace(secret, "$1<已隐藏>")
    .take(maxLength)

internal fun diagnosticStack(error: Throwable): String = error.stackTrace.asSequence().take(60)
    .joinToString("\n") { frame ->
        val line = frame.lineNumber.takeIf { it > 0 } ?: 0
        "at ${frame.className}.${frame.methodName}:$line"
    }

internal fun formatDiagnosticLogs(logs: List<DiagnosticLogEntry>, enabled: Boolean): String = buildString {
    appendLine("# AniMeow 诊断日志")
    appendLine("# 生成时间：${Instant.now()}")
    appendLine("# 操作日志：${if (enabled) "开启" else "关闭"}")
    appendLine()
    logs.forEach { log ->
        appendLine("[${log.timestamp}] [${log.level}] ${sanitizeDiagnosticText(log.message, 1200)}")
        log.detail?.takeIf(String::isNotBlank)?.let { appendLine(sanitizeDiagnosticText(it, 12_000)) }
        appendLine("---")
    }
    if (logs.isEmpty()) appendLine("暂无诊断日志。")
}
