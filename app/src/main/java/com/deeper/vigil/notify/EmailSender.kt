package com.deeper.vigil.notify

import android.util.Base64
import java.net.Socket
import javax.net.ssl.SSLSocketFactory

/**
 * Minimal SMTP over TLS, enough to send an alert through Gmail with an app password.
 * Runs on a background thread; throws on any non-success reply so the caller can log it.
 */
object EmailSender {

    private const val HOST = "smtp.gmail.com"
    private const val PORT = 465

    fun send(from: String, appPassword: String, recipients: List<String>, subject: String, body: String) {
        if (from.isEmpty() || appPassword.isEmpty() || recipients.isEmpty()) return

        val socket: Socket = SSLSocketFactory.getDefault().createSocket(HOST, PORT)
        socket.soTimeout = 25_000
        socket.use { s ->
            val reader = s.getInputStream().bufferedReader()
            val writer = s.getOutputStream().bufferedWriter()

            fun readReply(): String {
                val first = reader.readLine() ?: error("smtp closed")
                var line = first
                // Multi-line replies continue while the 4th character is a dash.
                while (line.length >= 4 && line[3] == '-') {
                    line = reader.readLine() ?: break
                }
                return first
            }

            fun expect(code: String) {
                val reply = readReply()
                if (!reply.startsWith(code)) error("smtp expected $code, got $reply")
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
            command(Base64.encodeToString(from.toByteArray(), Base64.NO_WRAP))
            expect("334")
            command(Base64.encodeToString(appPassword.toByteArray(), Base64.NO_WRAP))
            expect("235")

            command("MAIL FROM:<$from>")
            expect("250")
            recipients.distinct().forEach { recipient ->
                command("RCPT TO:<$recipient>")
                expect("250")
            }

            command("DATA")
            expect("354")
            val message = buildString {
                append("From: Vigil <").append(from).append(">\r\n")
                append("To: ").append(recipients.distinct().joinToString(", ")).append("\r\n")
                append("Subject: ").append(encodeSubject(subject)).append("\r\n")
                append("MIME-Version: 1.0\r\n")
                append("Content-Type: text/plain; charset=UTF-8\r\n")
                append("Content-Transfer-Encoding: 8bit\r\n")
                append("\r\n")
                append(body)
                append("\r\n.\r\n")
            }
            writer.write(message)
            writer.flush()
            expect("250")
            command("QUIT")
        }
    }

    /** Arabic subjects need an encoded word; ASCII passes through untouched. */
    private fun encodeSubject(subject: String): String {
        val ascii = subject.all { it.code < 128 }
        if (ascii) return subject
        val encoded = Base64.encodeToString(subject.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "=?UTF-8?B?$encoded?="
    }
}
