package com.deeper.vigil.notify

import android.util.Base64
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

open class EmailPermanentFailureException(message: String) : IOException(message)

class EmailAttachmentTooLargeException(message: String) : EmailPermanentFailureException(message)

data class EmailAttachment(
    val file: File,
    val mimeType: String,
    val fileName: String = file.name,
)

/** Inline image referenced from the HTML as cid:[cid] (evidence previews). */
data class EmailInlineImage(
    val cid: String,
    val mimeType: String,
    val bytes: ByteArray,
    val fileName: String,
) {
    override fun equals(other: Any?): Boolean =
        other is EmailInlineImage && cid == other.cid && mimeType == other.mimeType &&
            fileName == other.fileName && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int =
        31 * (31 * (31 * cid.hashCode() + mimeType.hashCode()) + fileName.hashCode()) +
            bytes.contentHashCode()
}

/**
 * Only these replies are permanent: 535 (bad credentials) and 550/551/553
 * (recipient rejected). Everything else — 421/450/451/452/503/552, any
 * other 4xx/5xx, and malformed replies — is treated as transient so the
 * delivery queue retries instead of giving up on evidence forever. Gmail
 * uses 552/503 for temporary size/rate conditions, not permanent refusal.
 */
internal fun isPermanentSmtpResponse(reply: String): Boolean =
    reply.take(3).toIntOrNull() in setOf(535, 550, 551, 553)

/** RCPT replies meaning this one recipient is undeliverable; drop and continue. */
internal fun isRecipientPermanentlyRejected(reply: String): Boolean =
    reply.take(3).toIntOrNull() in setOf(550, 551, 553)

/**
 * Google displays app passwords in spaced groups (xxxx xxxx xxxx xxxx); the spaces are
 * presentation only and must never reach AUTH LOGIN, or Gmail replies 535.
 */
internal fun normalizeGmailAppPassword(value: String): String =
    value.filterNot { it.isWhitespace() }

/**
 * Minimal SMTP over TLS for Gmail app passwords.
 * Attachments are streamed in small Base64 chunks so large evidence files are not loaded in RAM.
 */
object EmailSender {

    private const val HOST = "smtp.gmail.com"
    private const val PORT = 465
    // Conservative raw-file ceiling: Base64 adds ~33%, plus MIME headers and message body.
    const val MAX_ATTACHMENT_BYTES = 17L * 1024L * 1024L
    private val MIME_TYPE_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._+-]*/[A-Za-z0-9][A-Za-z0-9._+-]*$")
    private val CID_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")

    fun send(
        from: String,
        appPassword: String,
        recipients: List<String>,
        title: String,
        detail: String,
        atMillis: Long = System.currentTimeMillis(),
    ) {
        val device = android.os.Build.MODEL ?: "جهازك"
        sendInternal(
            from, appPassword, recipients,
            subject = EmailTemplate.subject(title),
            plain = EmailTemplate.plainText(title, detail, atMillis, device),
            html = EmailTemplate.html(title, detail, atMillis, device),
            inlineImages = emptyList(),
            attachments = emptyList(),
        )
    }

    fun sendWithAttachment(
        from: String,
        appPassword: String,
        recipients: List<String>,
        title: String,
        detail: String,
        attachment: EmailAttachment,
        atMillis: Long = System.currentTimeMillis(),
    ) {
        validateAttachments(listOf(attachment), emptyList())
        val device = android.os.Build.MODEL ?: "جهازك"
        sendInternal(
            from, appPassword, recipients,
            subject = EmailTemplate.subject(title),
            plain = EmailTemplate.plainText(title, detail, atMillis, device),
            html = EmailTemplate.html(title, detail, atMillis, device),
            inlineImages = emptyList(),
            attachments = listOf(attachment),
        )
    }

    /**
     * One grouped evidence email: caller-built subject/plain/HTML card, inline
     * preview images (cid:) and every file of the event attached. Total raw
     * attachments + previews must stay under [MAX_ATTACHMENT_BYTES]; the
     * caller chunks larger events into several grouped emails.
     */
    fun sendEvidence(
        from: String,
        appPassword: String,
        recipients: List<String>,
        subject: String,
        plainText: String,
        html: String,
        inlineImages: List<EmailInlineImage>,
        attachments: List<EmailAttachment>,
    ) {
        require(attachments.isNotEmpty()) { "Evidence email needs at least one attachment" }
        validateAttachments(attachments, inlineImages)
        sendInternal(from, appPassword, recipients, subject, plainText, html, inlineImages, attachments)
    }

    private fun validateAttachments(
        attachments: List<EmailAttachment>,
        inlineImages: List<EmailInlineImage>,
    ) {
        var totalBytes = 0L
        for (attachment in attachments) {
            require(attachment.file.isFile) { "Attachment file does not exist" }
            require(attachment.file.length() > 0L) { "Attachment file is empty" }
            require(attachment.mimeType.matches(MIME_TYPE_PATTERN)) {
                "Attachment MIME type is invalid"
            }
            totalBytes += attachment.file.length()
        }
        for (image in inlineImages) {
            require(image.cid.matches(CID_PATTERN)) { "Inline image CID is invalid" }
            require(image.mimeType.matches(MIME_TYPE_PATTERN)) {
                "Inline image MIME type is invalid"
            }
            require(image.bytes.isNotEmpty()) { "Inline image is empty" }
            totalBytes += image.bytes.size
        }
        if (totalBytes > MAX_ATTACHMENT_BYTES) {
            throw EmailAttachmentTooLargeException(
                "Email attachments must be 17 MiB or smaller; use Telegram for larger evidence files"
            )
        }
    }

    private fun sendInternal(
        from: String,
        appPassword: String,
        recipients: List<String>,
        subject: String,
        plain: String,
        html: String,
        inlineImages: List<EmailInlineImage>,
        attachments: List<EmailAttachment>,
    ) {
        val safeFrom = validateAddress(from, "sender")
        val normalizedPassword = normalizeGmailAppPassword(appPassword)
        require(normalizedPassword.isNotEmpty()) { "Gmail app password is not configured" }
        require(recipients.isNotEmpty()) { "At least one email recipient is required" }
        val safeRecipients = recipients.map { validateAddress(it, "recipient") }.distinct()
        val safeSubject = headerSafe(subject)
        val rawSocket = Socket()
        try {
            rawSocket.connect(InetSocketAddress(HOST, PORT), 15_000)
            val sslSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val socket = sslSocketFactory.createSocket(rawSocket, HOST, PORT, true) as SSLSocket
            socket.use { s ->
                // SSLSocket does not guarantee hostname verification unless endpoint identification
                // is explicitly enabled. Validate the certificate against smtp.gmail.com.
                s.sslParameters = s.sslParameters.apply {
                    endpointIdentificationAlgorithm = "HTTPS"
                }
                s.soTimeout = 15_000
                s.startHandshake()
                s.soTimeout = 90_000
                val reader = s.getInputStream().bufferedReader()
                val writer = s.getOutputStream().bufferedWriter()

                fun readReply(): String {
                    val first = reader.readLine() ?: error("smtp closed")
                    var line = first
                    while (line.length >= 4 && line[3] == '-') {
                        line = reader.readLine() ?: break
                    }
                    return first
                }

                fun expect(code: String) {
                    val reply = readReply()
                    if (!reply.startsWith(code)) throw smtpFailure(reply, code)
                }

                fun command(line: String) {
                    writer.write(line + "\r\n")
                    writer.flush()
                }

                expect("220")
                command("EHLO vigil")
                expect("250")
                command("AUTH LOGIN")
                expect("334")
                command(Base64.encodeToString(safeFrom.toByteArray(), Base64.NO_WRAP))
                expect("334")
                command(Base64.encodeToString(normalizedPassword.toByteArray(), Base64.NO_WRAP))
                expect("235")

                command("MAIL FROM:<$safeFrom>")
                expect("250")
                // A permanently rejected recipient (550/551/553) is dropped
                // and the send continues to everyone else; the send only
                // fails when no recipient at all was accepted. Any other
                // RCPT error keeps the previous fail-fast behavior.
                val acceptedRecipients = mutableListOf<String>()
                var lastRecipientRejection: String? = null
                safeRecipients.forEach { recipient ->
                    command("RCPT TO:<$recipient>")
                    val reply = readReply()
                    when {
                        reply.startsWith("250") || reply.startsWith("251") ->
                            acceptedRecipients.add(recipient)
                        isRecipientPermanentlyRejected(reply) ->
                            lastRecipientRejection = reply
                        else -> throw smtpFailure(reply, "250 or 251")
                    }
                }
                if (acceptedRecipients.isEmpty()) {
                    throw smtpFailure(lastRecipientRejection ?: "550 No recipient accepted", "250 or 251")
                }

                command("DATA")
                expect("354")

                val relatedBoundary = "VigilRel_${UUID.randomUUID().toString().replace("-", "")}"
                val altBoundary = "VigilAlt_${UUID.randomUUID().toString().replace("-", "")}"

                fun writeRelatedPart() {
                    writer.write("Content-Type: multipart/related; boundary=\"$relatedBoundary\"\r\n\r\n")
                    writer.write("--$relatedBoundary\r\n")
                    writer.write("Content-Type: multipart/alternative; boundary=\"$altBoundary\"\r\n\r\n")
                    writer.write("--$altBoundary\r\n")
                    writer.write("Content-Type: text/plain; charset=UTF-8\r\n")
                    writer.write("Content-Transfer-Encoding: base64\r\n\r\n")
                    writeBase64(plain.toByteArray(Charsets.UTF_8), writer)
                    writer.write("\r\n--$altBoundary\r\n")
                    writer.write("Content-Type: text/html; charset=UTF-8\r\n")
                    writer.write("Content-Transfer-Encoding: base64\r\n\r\n")
                    writeBase64(html.toByteArray(Charsets.UTF_8), writer)
                    writer.write("\r\n--$altBoundary--\r\n")
                    writer.write("--$relatedBoundary\r\n")
                    writer.write("Content-Type: image/png; name=\"vigil-logo.png\"\r\n")
                    writer.write("Content-Transfer-Encoding: base64\r\n")
                    writer.write("Content-ID: <${EmailTemplate.LOGO_CID}>\r\n")
                    writer.write("Content-Disposition: inline; filename=\"vigil-logo.png\"\r\n\r\n")
                    EmailTemplate.LOGO_PNG_BASE64.chunked(76).forEach { line ->
                        writer.write(line)
                        writer.write("\r\n")
                    }
                    for (image in inlineImages) {
                        writer.write("--$relatedBoundary\r\n")
                        writer.write("Content-Type: ${image.mimeType}; name=\"${safeFileName(image.fileName)}\"\r\n")
                        writer.write("Content-Transfer-Encoding: base64\r\n")
                        writer.write("Content-ID: <${image.cid}>\r\n")
                        writer.write("Content-Disposition: inline; filename=\"${safeFileName(image.fileName)}\"\r\n\r\n")
                        writeBase64(image.bytes, writer)
                    }
                    writer.write("--$relatedBoundary--\r\n")
                }

                writer.write("From: Vigil <$safeFrom>\r\n")
                writer.write("To: ${acceptedRecipients.joinToString(", ")}\r\n")
                writer.write("Subject: ${encodeSubject(safeSubject)}\r\n")
                writer.write("MIME-Version: 1.0\r\n")
                if (attachments.isEmpty()) {
                    writeRelatedPart()
                } else {
                    val boundary = "Vigil_${UUID.randomUUID().toString().replace("-", "")}"
                    writer.write("Content-Type: multipart/mixed; boundary=\"$boundary\"\r\n\r\n")
                    writer.write("--$boundary\r\n")
                    writeRelatedPart()
                    for (attachment in attachments) {
                        writer.write("\r\n--$boundary\r\n")
                        writer.write("Content-Type: ${attachment.mimeType}; name=\"${safeFileName(attachment.fileName)}\"\r\n")
                        writer.write("Content-Disposition: attachment; filename=\"${safeFileName(attachment.fileName)}\"\r\n")
                        writer.write("Content-Transfer-Encoding: base64\r\n\r\n")
                        attachment.file.inputStream().buffered().use { input ->
                            val buffer = ByteArray(57)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                writer.write(Base64.encodeToString(buffer.copyOf(count), Base64.NO_WRAP))
                                writer.write("\r\n")
                            }
                        }
                    }
                    writer.write("\r\n--$boundary--\r\n")
                }

                writer.write(".\r\n")
                writer.flush()
                expect("250")
                command("QUIT")
            }
        } catch (error: Exception) {
            runCatching { rawSocket.close() }
            throw error
        }
    }

    private fun smtpFailure(reply: String, expected: String): IOException {
        val responseCode = reply.take(3).toIntOrNull()
        return if (isPermanentSmtpResponse(reply)) {
            EmailPermanentFailureException(
                if (responseCode == 535) {
                    "جوجل رفضت تسجيل الدخول (535). راجع كلمة سر التطبيق واتأكد إن التحقق بخطوتين شغال."
                } else {
                    "SMTP permanently rejected the request (code ${responseCode ?: "unknown"})"
                }
            )
        } else {
            IOException(
                "SMTP expected $expected but received a temporary or invalid response" +
                    (responseCode?.let { " (code $it)" } ?: "")
            )
        }
    }

    private fun writeBase64(bytes: ByteArray, writer: java.io.BufferedWriter) {
        var offset = 0
        while (offset < bytes.size) {
            val count = minOf(57, bytes.size - offset)
            writer.write(Base64.encodeToString(bytes.copyOfRange(offset, offset + count), Base64.NO_WRAP))
            writer.write("\r\n")
            offset += count
        }
    }

    private fun validateAddress(value: String, field: String): String {
        val address = value.trim()
        require(address.isNotEmpty()) { "Email $field is not configured" }
        require(address.none { it.isWhitespace() || it == '\r' || it == '\n' }) {
            "Email $field contains invalid whitespace"
        }
        require(address.count { it == '@' } == 1 && !address.contains('<') && !address.contains('>')) {
            "Email $field address is invalid"
        }
        return address
    }

    private fun headerSafe(value: String): String =
        value.replace("\r", " ").replace("\n", " ").trim()

    private fun safeFileName(value: String): String =
        File(value).name.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun encodeSubject(subject: String): String {
        if (subject.all { it.code < 128 }) return subject
        val encoded = Base64.encodeToString(subject.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "=?UTF-8?B?$encoded?="
    }
}
