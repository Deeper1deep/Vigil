package com.deeper.vigil.notify

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Professional dark email card matching the app identity:
 * Bg #0B1018, Surface #131C29, Primary #4D8DFF, Accent #73D9E8 (shield-eye logo).
 * The logo PNG is embedded inline (cid:) because mail clients strip SVG.
 */
object EmailTemplate {

    const val LOGO_CID = "vigil-logo"

    /** Base64 PNG of the launcher foreground (cyan shield + eye, transparent). */
    val LOGO_PNG_BASE64: String =
        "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"

    private val URL_REGEX = Regex("https?://\\S+")

    fun subject(title: String): String = "تنبيه Vigil: $title"

    fun plainText(title: String, detail: String, atMillis: Long, device: String): String = buildString {
        append("Vigil — ").append(title).append("\n\n")
        append(detail).append("\n\n")
        append("الوقت: ").append(formatTime(atMillis)).append("\n")
        append("الجهاز: ").append(device).append("\n\n")
        append("رسالة تلقائية من تطبيق Vigil على تليفونك. لو مش انت اللي طلبت ده، راجع إعدادات الحماية فورًا.")
    }

    fun html(title: String, detail: String, atMillis: Long, device: String): String {
        val url = URL_REGEX.find(detail)?.value?.trimEnd('.', '،', ')')
        val detailHtml = escape(detail).replace("\n", "<br>")
        val button = if (url != null) {
            val label = if (url.contains("maps") || url.contains("goo.gl")) {
                "افتح الموقع في الخرائط"
            } else {
                "افتح الرابط"
            }
            """<a href="${escape(url)}" style="display:block;text-align:center;background:linear-gradient(90deg,#4D8DFF,#3B7BEA);color:#ffffff;font-weight:800;font-size:15px;text-decoration:none;padding:13px;border-radius:12px;margin:18px 0 6px">$label</a>"""
        } else {
            ""
        }
        return """
<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head>
<body style="margin:0;padding:0;background:#0B1018">
<div dir="rtl" style="font-family:system-ui,-apple-system,'Segoe UI',Tahoma,Arial,sans-serif;background:#0B1018;padding:24px 14px;color:#E9F0FA">
  <div style="max-width:560px;margin:0 auto;background:#131C29;border:1px solid #2A3648;border-radius:16px;overflow:hidden">
    <div style="padding:28px 24px 18px;text-align:center;border-bottom:1px solid rgba(255,255,255,.08)">
      <img src="cid:$LOGO_CID" width="72" alt="Vigil" style="display:block;margin:0 auto 10px">
      <div style="font-size:22px;font-weight:800;letter-spacing:.5px">Vigil</div>
      <div style="font-size:12px;color:#93A1B5;margin-top:2px">حماية تليفونك على مدار الساعة</div>
    </div>
    <div style="padding:22px 24px 8px">
      <div style="display:inline-block;background:rgba(77,141,255,.15);color:#4D8DFF;font-size:12px;font-weight:700;padding:4px 12px;border-radius:999px">تنبيه أمني</div>
      <div style="font-size:20px;font-weight:800;margin:12px 0 8px">${escape(title)}</div>
      <div style="font-size:15px;line-height:1.8;color:#C9D6E8">$detailHtml</div>
      $button
    </div>
    <div style="padding:14px 24px 22px">
      <table style="width:100%;border-collapse:collapse;font-size:13.5px">
        <tr><td style="padding:9px 0;color:#93A1B5;border-top:1px solid rgba(255,255,255,.08)">الوقت</td><td style="padding:9px 0;text-align:left;border-top:1px solid rgba(255,255,255,.08)">${escape(formatTime(atMillis))}</td></tr>
        <tr><td style="padding:9px 0;color:#93A1B5;border-top:1px solid rgba(255,255,255,.08)">الجهاز</td><td style="padding:9px 0;text-align:left;border-top:1px solid rgba(255,255,255,.08)">${escape(device)}</td></tr>
      </table>
    </div>
  </div>
  <div style="max-width:560px;margin:14px auto 0;text-align:center;font-size:11.5px;color:#63718A;line-height:1.7">رسالة تلقائية من تطبيق Vigil على تليفونك.<br>لو مش انت اللي طلبت ده، راجع إعدادات الحماية فورًا.</div>
</div>
</body>
</html>
""".trim()
    }

    /** e.g. «تنبيه Vigil: أدلة محاولة فتح — 5 ملفات» (+ «جزء 1 من 2» when split). */
    fun evidenceSubject(title: String, fileCount: Int, part: Int = 1, parts: Int = 1): String {
        val files = when (fileCount) {
            1 -> "ملف واحد"
            2 -> "ملفين"
            else -> "$fileCount ملفات"
        }
        val partNote = if (parts > 1) " — جزء $part من $parts" else ""
        return "تنبيه Vigil: $title — $files$partNote"
    }

    fun evidencePlainText(card: EvidenceEmailCard): String = buildString {
        append("Vigil — ").append(card.title).append("\n\n")
        card.items.forEachIndexed { index, item ->
            append("${index + 1}. ").append(item.label)
                .append(" (").append(item.fileName)
                .append("، ").append(item.sizeLabel).append(")\n")
        }
        append("\nالوقت: ").append(formatTime(card.atMillis)).append("\n")
        append("الجهاز: ").append(card.device).append("\n")
        if (card.mapsUrl != null) {
            append("الموقع: ").append(card.mapsUrl).append("\n")
        }
        append("\nرسالة تلقائية من تطبيق Vigil على تليفونك. لو مش انت اللي طلبت ده، راجع إعدادات الحماية فورًا.")
    }

    /**
     * Grouped evidence card: one email per capture event, previews inline via
     * cid: (Gmail strips <video>, so videos preview as animated GIFs and the
     * full file rides as an attachment). Tables instead of flex because mail
     * clients render them reliably.
     */
    fun evidenceHtml(card: EvidenceEmailCard): String {
        val badgeColor = if (card.intruder) "#ff7b7b" else "#4D8DFF"
        val badgeBg = if (card.intruder) "rgba(255,77,77,.16)" else "rgba(77,141,255,.15)"
        val strip = if (card.sequence.isEmpty()) {
            ""
        } else {
            val cells = card.sequence.joinToString("") { step ->
                val border = if (step.present) "#73D9E8" else "#2A3648"
                val color = if (step.present) "#73D9E8" else "#63718A"
                val mark = if (step.present) "✓" else "—"
                """<td style="width:20%;padding:2px"><div style="border:1px solid $border;border-radius:10px;padding:7px 2px;text-align:center;font-size:10.5px;color:$color;line-height:1.6"><div style="font-size:14px;font-weight:800">$mark</div>${escape(step.label)}</div></td>"""
            }
            """<table style="width:100%;border-collapse:collapse;margin:4px 0 6px"><tr>$cells</tr></table>"""
        }
        val sections = card.items.joinToString("") { item ->
            val preview = when {
                item.previewCid != null -> """
      <img src="cid:${escape(item.previewCid)}" alt="${escape(item.label)}" style="display:block;width:100%;max-width:512px;border-radius:14px;margin:8px 0 4px">""" +
                    if (item.previewAnimated) {
                        """<div style="font-size:12px;color:#93A1B5">معاينة متحركة من أول ثواني — الفيديو الكامل في المرفق تحت</div>"""
                    } else {
                        ""
                    }
                item.isAudio -> """
      <div style="background:#0B1018;border:1px solid #2A3648;border-radius:14px;padding:22px 12px;text-align:center;margin:8px 0 4px">
        <div style="font-size:30px;color:#73D9E8;line-height:1">♪</div>
        <div style="font-size:12.5px;color:#93A1B5;margin-top:6px">${escape(item.note ?: "التسجيل الصوتي في المرفق تحت")}</div>
      </div>"""
                else -> ""
            }
            """
    <div style="padding:14px 24px 4px;border-top:1px solid rgba(255,255,255,.08)">
      <div style="font-size:16px;font-weight:800">${escape(item.label)}</div>
      $preview
      <div dir="ltr" style="background:#0B1018;border:1px solid #2A3648;border-radius:12px;padding:10px 12px;font-size:12.5px;margin:8px 0 10px;text-align:left">📎 ${escape(item.fileName)}<span style="color:#93A1B5"> · ${escape(item.sizeLabel)}</span></div>
    </div>"""
        }
        val locationRow = if (card.mapsUrl != null) {
            """<tr><td style="padding:9px 0;color:#93A1B5;border-top:1px solid rgba(255,255,255,.08)">الموقع</td><td style="padding:9px 0;text-align:left;border-top:1px solid rgba(255,255,255,.08)"><a href="${escape(card.mapsUrl)}" style="color:#73D9E8;font-weight:700;text-decoration:none">افتح في الخرائط ↗</a></td></tr>"""
        } else {
            // No location row at all when unavailable — an "Unavailable" line
            // only adds noise to an alert the owner reads under stress.
            ""
        }
        return """
<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head>
<body style="margin:0;padding:0;background:#0B1018">
<div dir="rtl" style="font-family:system-ui,-apple-system,'Segoe UI',Tahoma,Arial,sans-serif;background:#0B1018;padding:24px 14px;color:#E9F0FA">
  <div style="max-width:560px;margin:0 auto;background:#131C29;border:1px solid #2A3648;border-radius:16px;overflow:hidden">
    <div style="padding:28px 24px 18px;text-align:center;border-bottom:1px solid rgba(255,255,255,.08)">
      <img src="cid:$LOGO_CID" width="72" alt="Vigil" style="display:block;margin:0 auto 10px">
      <div style="font-size:22px;font-weight:800;letter-spacing:.5px">Vigil</div>
      <div style="font-size:12px;color:#93A1B5;margin-top:2px">حماية تليفونك على مدار الساعة</div>
    </div>
    <div style="padding:22px 24px 10px">
      <div style="display:inline-block;background:$badgeBg;color:$badgeColor;font-size:12px;font-weight:700;padding:4px 12px;border-radius:999px">${escape(card.badge)}</div>
      <div style="font-size:20px;font-weight:800;margin:12px 0 8px">${escape(card.title)}</div>
      $strip
    </div>
    $sections
    <div style="padding:8px 24px 22px">
      <table style="width:100%;border-collapse:collapse;font-size:13.5px">
        <tr><td style="padding:9px 0;color:#93A1B5;border-top:1px solid rgba(255,255,255,.08)">الوقت</td><td style="padding:9px 0;text-align:left;border-top:1px solid rgba(255,255,255,.08)">${escape(formatTime(card.atMillis))}</td></tr>
        <tr><td style="padding:9px 0;color:#93A1B5;border-top:1px solid rgba(255,255,255,.08)">الجهاز</td><td style="padding:9px 0;text-align:left;border-top:1px solid rgba(255,255,255,.08)">${escape(card.device)}</td></tr>
        $locationRow
      </table>
    </div>
  </div>
  <div style="max-width:560px;margin:14px auto 0;text-align:center;font-size:11.5px;color:#63718A;line-height:1.7">رسالة تلقائية من تطبيق Vigil على تليفونك.<br>لو مش انت اللي طلبت ده، راجع إعدادات الحماية فورًا.</div>
</div>
</body>
</html>
""".trim()
    }

    internal fun formatTime(atMillis: Long): String =
        SimpleDateFormat("d MMMM yyyy، h:mm a", Locale.forLanguageTag("ar-EG-u-nu-latn"))
            .format(Date(atMillis))

    internal fun escape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}

/** One step of the capture-sequence strip in the evidence card. */
data class EvidenceSequenceStep(val label: String, val present: Boolean)

/** One evidence file section inside the grouped email card. */
data class EvidenceEmailItem(
    val label: String,
    val fileName: String,
    val sizeLabel: String,
    val previewCid: String? = null,
    val previewAnimated: Boolean = false,
    val isAudio: Boolean = false,
    val note: String? = null,
)

/** Everything the grouped evidence email renders; built by EvidenceDelivery. */
data class EvidenceEmailCard(
    val badge: String,
    val intruder: Boolean,
    val title: String,
    val items: List<EvidenceEmailItem>,
    val sequence: List<EvidenceSequenceStep> = emptyList(),
    val atMillis: Long,
    val device: String,
    val mapsUrl: String? = null,
)
