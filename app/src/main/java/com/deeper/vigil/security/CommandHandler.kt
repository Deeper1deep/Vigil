package com.deeper.vigil.security

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.BatteryManager
import com.deeper.vigil.DeadModeActivity
import android.content.IntentFilter
import com.deeper.vigil.LockActivity
import com.deeper.vigil.capture.CapturePolicy
import com.deeper.vigil.capture.CaptureService
import com.deeper.vigil.data.ContactChannel
import com.deeper.vigil.data.TrustedContacts
import com.deeper.vigil.data.VigilSettings
import com.deeper.vigil.location.LiveLocation
import com.deeper.vigil.location.LocationHelper
import com.deeper.vigil.location.LocationHistory
import com.deeper.vigil.notify.AlertDispatcher
import com.deeper.vigil.notify.NetworkPanel
import com.deeper.vigil.notify.RingState
import com.deeper.vigil.notify.UpdateChecker
import com.deeper.vigil.security.SecretHash

/** Runs one command and returns what to send back. Every command is logged with who sent it. */
object CommandHandler {

    /**
     * [isOwner] is the one identity distinction the handler itself needs: controllers
     * added with /add run normal commands, but wipe and /add are owner-only, and both
     * are private-chat-only ([isPrivateChat]) so they can never fire from a group.
     * Callers authenticate the sender first; defaults are the restrictive ones.
     */
    fun handle(
        context: Context,
        rawCommand: String,
        actor: String,
        isOwner: Boolean = false,
        isPrivateChat: Boolean = true,
    ): String {
        val settings = VigilSettings(context)
        val parsed = CommandParser.parse(rawCommand) ?: return "أمر فاضي."
        val parts = parsed.parts
        val command = parsed.command
        val argument = parsed.argument

        return when (command) {
            // Silence the noise from anywhere, without opening the app: /stop stops the ring and
            // mutes every outgoing alert for a while. /resume turns the alerts back on.
            "stop", "mute" -> {
                val minutes = argument?.toIntOrNull()?.coerceIn(1, 240) ?: 30
                settings.mutedUntil = System.currentTimeMillis() + minutes * 60_000L
                RingState.stop(context)
                log(context, "كتم التنبيهات", "الرنة اتوقفت والتنبيهات مكتومة $minutes دقيقة", actor)
                "تمام. الرنة اتوقفت، والتنبيهات مكتومة $minutes دقيقة.\n" +
                    "الأوامر لسه شغالة زي ما هي. للرجوع: /resume"
            }

            "resume", "unmute" -> {
                settings.mutedUntil = 0L
                log(context, "التنبيهات رجعت", "الكتم اتلغى بأمر منك", actor)
                "التنبيهات رجعت شغالة."
            }

            "lock" -> {
                settings.lockScreenArmed = true
                val locked = AdminActions.lockNow(context)
                val shown = runCatching {
                    context.startActivity(
                        Intent(context, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    true
                }.getOrDefault(false)
                log(
                    context,
                    "قفل عن بعد",
                    when {
                        locked && shown -> "الشاشة اتقفلت وشاشة القفل ظهرت"
                        shown -> "شاشة القفل ظهرت، لكن قفل الشاشة نفسه ماشتغلش (مدير الجهاز مش مفعّل)"
                        else -> "ماعرفتش أعرض شاشة القفل"
                    },
                    actor,
                )
                when {
                    locked && shown -> "اتقفل ✅"
                    shown -> "شاشة القفل ظهرت. قفل الشاشة نفسه ماشتغلش لأن مدير الجهاز مش مفعّل."
                    else -> "ماعرفتش أقفل التليفون. اتأكد إن مدير الجهاز مفعّل، وإن التليفون مش في وضع مشغول."
                }
            }

            "ring" -> {
                if (argument == "stop") {
                    val wasRinging = RingState.isRinging()
                    RingState.stop(context)
                    log(
                        context,
                        "رنة عن بعد",
                        if (wasRinging) "الرنة اتوقفت بأمر منك" else "مفيش رنة شغالة",
                        actor,
                    )
                    if (wasRinging) "الرنة اتوقفت." else "مفيش رنة شغالة دلوقتي."
                } else {
                    val rang = ringNow(context)
                    log(
                        context,
                        "رنة عن بعد",
                        if (rang) "التليفون بيرن بأعلى صوت" else "الرنة ماشتغلتش",
                        actor,
                    )
                    if (rang) "بيرن دلوقتي 🔔\nللإيقاف: /ring stop\n$lastRingDetail" else "ماعرفتش أشغّل الرنة. اتأكد من صلاحيات الصوت والتليفون مش في وضع صامت كامل."
                }
            }

            "loc" -> {
                if (argument == "stop") {
                    LiveLocation.stop(context)
                    return "الموقع المباشر اتوقف."
                }
                val location = if (argument == "now") {
                    LocationHelper.fresh(context) ?: LocationHelper.lastKnown(context)
                } else {
                    LocationHelper.lastKnown(context)
                }
                val text = LocationHelper.describe(location)
                log(context, "طلب موقع", text.replace("\n", " · "), actor)
                when (LiveLocation.start(context)) {
                    LiveLocation.StartResult.STARTED ->
                        "$text\n\nبدأت جلسة موقع مباشر: نقطة كل 30 ثانية لمدة 15 دقيقة.\nللإيقاف: /loc stop"
                    LiveLocation.StartResult.ALREADY_RUNNING ->
                        "$text\n\nجلسة الموقع المباشر شغالة بالفعل، وتم تمديدها لمدة 15 دقيقة.\nللإيقاف: /loc stop"
                    LiveLocation.StartResult.PERMISSION_DENIED ->
                        "$text\n\nلم تبدأ جلسة الموقع المباشر: صلاحية الموقع غير ممنوحة. افتح إعدادات التطبيق واسمح بالموقع ثم أعد المحاولة."
                    LiveLocation.StartResult.LOCATION_DISABLED ->
                        "$text\n\nلم تبدأ جلسة الموقع المباشر: فعّل خدمات الموقع على الهاتف ثم أعد المحاولة."
                }
            }

            "dead" -> {
                settings.deadMode = true
                val locked = AdminActions.lockNow(context)
                val shown = runCatching {
                    context.startActivity(
                        Intent(context, DeadModeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    true
                }.getOrDefault(false)
                log(context, "وضع ميت", if (shown) "الشاشة بقت سودة" else "الشاشة السودة مظهرتش", actor)
                if (shown) {
                    "الوضع الميت شغال. للخروج: /normal" + if (locked) "" else " (قفل الشاشة نفسه ماشتغلش)"
                } else {
                    "ماعرفتش أعرض الشاشة السودة. جرّب تاني والتليفون مفتوح."
                }
            }

            "normal" -> {
                settings.deadMode = false
                settings.lockScreenArmed = false
                // Tell a running dead-mode screen to close itself; the flag alone would leave it black.
                context.sendBroadcast(
                    Intent(DeadModeActivity.ACTION_DEAD_MODE_OFF).setPackage(context.packageName),
                    DeadModeActivity.INTERNAL_BROADCAST_PERMISSION,
                )
                // ACTION_CLOSE_SYSTEM_DIALOGS is protected by a signature-level permission.
                // A regular app must not broadcast it; Android closes its own system UI as needed.
                log(context, "رجوع للوضع الطبيعي", "الوضع الميت اتقفل", actor)
                "رجعت طبيعي ✅"
            }

            "add" -> addCommand(context, parts, actor, isOwner, isPrivateChat)

            "wipe" -> {
                if (!isOwner || !isPrivateChat) {
                    // Hidden like /add: a controller (or anyone in a group) learns
                    // nothing, and the owner hears about the attempt.
                    log(context, "محاولة مسح من غير المالك", "اترفضت محاولة مسح من $actor", actor)
                    return "أمر مش معروف: /wipe\nابعت /help عشان تشوف الأوامر."
                }
                val now = System.currentTimeMillis()
                if (WipeLockoutPolicy.isLocked(settings.wipeLockedUntil, now)) {
                    "المسح مقفول مؤقتًا بعد محاولات كتير. جرّب بعد ${(settings.wipeLockedUntil - now) / 60_000L + 1} دقيقة."
                } else if (!settings.hasWipeCode) {
                    "مفيش كود مسح متظبط في الإعدادات، والمسح مش هيتنفذ من غير كود مخصص ليه."
                } else {
                    val code = parts.getOrNull(2).orEmpty()
                    if (argument != "confirm" || code.isEmpty()) {
                        "الأمر دا بيمسح كل حاجة على التليفون ومش بيتفك.\nلو متأكد ابعت: /wipe confirm <كود المسح>"
                    } else if (!SecretHash.verify(code, settings.wipeCodeHash)) {
                        val failures = settings.wipeFailures + 1
                        val state = WipeLockoutPolicy.onFailure(settings.wipeFailures, now)
                        settings.wipeFailures = state.failures
                        if (state.lockedUntil > 0L) settings.wipeLockedUntil = state.lockedUntil
                        AlertDispatcher.dispatch(
                            context,
                            "محاولة مسح بكود غلط",
                            "محاولة رقم $failures من $actor",
                            actor,
                        )
                        "الكود غلط. المسح مابدأش."
                    } else {
                        settings.wipeFailures = 0
                        val started = AdminActions.wipe(context, confirm = true)
                        log(
                            context,
                            "مسح عن بعد",
                            if (started) "بدأ المسح" else "المسح مابدأش — مدير الجهاز مش مفعّل",
                            actor,
                        )
                        if (started) "المسح بدأ." else "المسح مابدأش: مدير الجهاز مش مفعّل."
                    }
                }
            }

            "net" -> {
                NetworkPanel.post(context)
                log(context, "طلب الشبكة", "من $actor", actor)
                "وضع الطيران وبيانات الموبايل مش مسموح لتطبيق عادي يفتحهم أو يقفلهم - ديه حماية من أندرويد نفسه.\n" +
                    "بعتلك إشعار فيه زرارين: وضع الطيران، وبيانات الموبايل. دوسة واحدة على كل واحد."
            }

            "diag" -> {
                val report = Diagnostics.report(context)
                log(context, "طلب تشخيص", "من $actor", actor)
                report
            }

            "status" -> {
                log(context, "طلب حالة", "من $actor", actor)
                val battery = context.getSystemService(BatteryManager::class.java)
                    ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
                "الحالة:\nمدير الجهاز: ${if (isDeviceAdmin(context)) "مفعّل" else "مقفول"}\n" +
                    "الوضع الميت: ${if (settings.deadMode) "شغال" else "مقفول"}\n" +
                    "تصوير الأدلة: ${Diagnostics.captureStatusText(context)}\n" +
                    "أدلة معلقة: ${Diagnostics.pendingEvidenceCount(context)?.toString() ?: "مش معروف"}\n" +
                    "البطارية: $battery%"
            }

            "photo", "video", "audio" -> captureCommand(context, settings, command, actor)

            "lost" -> lostCommand(context, settings, actor)

            "msg" -> msgCommand(context, settings, parsed.rest, actor)

            "history" -> {
                val limit = argument?.toIntOrNull()?.coerceIn(1, 50) ?: 10
                log(context, "طلب سجل الموقع", "آخر $limit نقطة، من $actor", actor)
                runCatching { LocationHistory.formatForOwner(context, limit) }
                    .getOrElse { "ماعرفتش أقرا سجل الموقع دلوقتي." }
                    .ifBlank { "مفيش سجل موقع لسه." }
            }

            "update" -> {
                // Blocking network call. Every caller of handle() is off the main
                // thread (Telegram poller, scheduled-poll thread, SMS worker), so this
                // can wait for the answer instead of replying twice.
                log(context, "طلب فحص تحديث", "من $actor", actor)
                runCatching { UpdateChecker.checkNow(context) }
                    .getOrElse { "ماعرفتش أفحص التحديثات دلوقتي. اتأكد إن التليفون متصل بالإنترنت وجرّب تاني." }
                    .ifBlank { "مفيش رد من فحص التحديثات." }
            }

            "version" -> {
                log(context, "طلب الإصدار", "من $actor", actor)
                val info = runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0)
                }.getOrNull()
                val version = info?.versionName ?: "مش معروف"
                @Suppress("DEPRECATION")
                val code = info?.let {
                    if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode
                    else it.versionCode.toLong()
                }
                "إصدار Vigil: $version" + (code?.let { " ($it)" } ?: "") + "\n" +
                    "تصوير الأدلة: ${Diagnostics.captureStatusText(context)}\n" +
                    "بيسجل دلوقتي: ${if (CaptureService.isCapturing()) "أيوه" else "لا"}\n" +
                    "خطوات تصوير معلقة: ${settings.pendingCaptureSteps.size}\n" +
                    "أدلة معلقة: ${Diagnostics.pendingEvidenceCount(context)?.toString() ?: "مش معروف"}"
            }

            "help", "start", "commands", "اوامر", "أوامر" -> HELP_TEXT

            else -> {
                // Never persist arbitrary command arguments; they may contain credentials.
                log(context, "أمر مش معروف", "أمر غير معروف: /$command", actor)
                "أمر مش معروف: /$command\nابعت /help عشان تشوف الأوامر."
            }
        }
    }

    /**
     * /add <telegramId|-groupId|+phone> [label...] — hidden, owner-only, private-only.
     * Promotes someone from alerts-only to controller: they can then run normal bot
     * commands (or SMS commands from that number, still secret-gated). A negative id
     * adds a group as a venue + alert target; inside it only the owner/controllers
     * can command. Not in the Telegram menu, not in /اوامر, never a button — same
     * treatment as wipe. Removal is from the app's Control screen.
     */
    private fun addCommand(
        context: Context,
        parts: List<String>,
        actor: String,
        isOwner: Boolean,
        isPrivateChat: Boolean,
    ): String {
        if (!isOwner || !isPrivateChat) {
            log(context, "محاولة إضافة متحكم من غير المالك", "اترفضت محاولة /add من $actor", actor)
            return "أمر مش معروف: /add\nابعت /help عشان تشوف الأوامر."
        }
        val usage = "الاستخدام: /add <تليجرام ID أو رقم +كود الدولة أو ID جروب> [الاسم]\n" +
            "مثال: /add 123456789 أخويا\n" +
            "أو: /add +201001234567 أخويا\n" +
            "أو لجروب: /add -100123456789 جروب العيلة"
        val target = parts.getOrNull(1)?.trim().orEmpty()
        if (target.isEmpty() || target.contains('@')) return usage
        val label = parts.drop(2).joinToString(" ").trim()
        val contact = runCatching {
            TrustedContacts(context).add(target, label, canControl = true)
        }.getOrNull() ?: return "ماعرفتش أضيف «$target».\n$usage"
        val who = if (contact.label == contact.value) contact.value
            else "${contact.label} (${contact.value})"
        log(context, "اتضاف متحكم جديد", "$who بقى يقدر يتحكم، بأمر من $actor", actor)
        return when {
            contact.channel == ContactChannel.TELEGRAM && contact.value.startsWith("-") ->
                "تمام ✅ الجروب $who اتضاف.\n" +
                    "التنبيهات هتوصله، والأوامر جواه هتشتغل منك ومن المتحكمين بس، مش من كل اللي في الجروب.\n" +
                    "للحذف: افتح التطبيق ← التحكم ← الأشخاص الموثوقين."
            contact.channel == ContactChannel.PHONE ->
                "تمام ✅ $who اتضاف وبقى يقدر يتحكم برسائل SMS (بنفس السر) ويستقبل التنبيهات.\n" +
                    "للحذف: افتح التطبيق ← التحكم ← الأشخاص الموثوقين."
            else ->
                "تمام ✅ $who اتضاف وبقى يقدر يتحكم في البوت ويستقبل التنبيهات.\n" +
                    "المسح و/add لسه منك انت بس.\n" +
                    "للحذف: افتح التطبيق ← التحكم ← الأشخاص الموثوقين."
        }
    }

    /**
     * /photo, /video, /audio: explicit owner capture through the armed/pending model.
     * Auth is the caller's (owner Telegram chat, or owner number + SMS secret); this
     * only runs the request and reports honestly what Android will actually do.
     */
    private fun captureCommand(
        context: Context,
        settings: VigilSettings,
        command: String,
        actor: String,
    ): String {
        val steps = CapturePolicy.stepsForOwnerCommand(command) ?: return "أمر مش معروف: /$command"
        val wasEnabled = settings.dualCameraEvidenceEnabled
        if (!wasEnabled) {
            // The owner explicitly ordering a capture is consent to switch evidence
            // capture on; without it the request could never run or even queue. Said
            // out loud in the reply, and it stays on for intruder capture too.
            settings.dualCameraEvidenceEnabled = true
        }
        val result = CaptureService.requestCapture(context, steps, "أمر /$command من $actor")
        val droppedNote = if (result.droppedSteps.isEmpty()) {
            ""
        } else {
            "\nاتخطى لصلاحية ناقصة: " +
                result.droppedSteps.joinToString("، ") { stepLabel(it) } +
                ". افتح إعدادات التطبيق واسمح بالكاميرا والمايك."
        }
        val enabledNote = if (wasEnabled) "" else "\nتصوير الأدلة كان مقفول، ففعّلته."
        val reply = (when (result.status) {
            CaptureService.Companion.RequestStatus.STARTED ->
                "بدأ التسجيل: ${result.steps.joinToString("، ") { stepLabel(it) }}.\n" +
                    "الأدلة هتوصلك هنا أول ما تتسجل."
            CaptureService.Companion.RequestStatus.QUEUED_BEHIND_ACTIVE ->
                "فيه تسجيل شغال دلوقتي، وطلبك اتحط في الطابور بعده على طول: " +
                    result.steps.joinToString("، ") { stepLabel(it) } +
                    ".\nالأدلة هتوصلك هنا أول ما تتسجل."
            CaptureService.Companion.RequestStatus.QUEUED_TAP_TO_CAPTURE ->
                "التصوير مش مجهّز في الخلفية دلوقتي (Android بيمنع بدء الكاميرا من أمر " +
                    "في الخلفية)، فحطيت الطلب في الانتظار: " +
                    result.steps.joinToString("، ") { stepLabel(it) } +
                    ".\nهيظهر إشعار على التليفون، لمسة واحدة عليه تبدأ التسجيل. " +
                    "ولو فتحت التطبيق مرة هيتجهّز والأوامر الجاية هتشتغل على طول."
            CaptureService.Companion.RequestStatus.NO_PERMISSION ->
                "ماعرفتش أسجل: صلاحية الكاميرا والمايك مش ممنوحة للتطبيق."
            CaptureService.Companion.RequestStatus.FEATURE_DISABLED ->
                "تصوير الأدلة مقفول من الإعدادات، فالطلب ما اتنفذش."
        }) + droppedNote + enabledNote
        log(context, "طلب تصوير عن بعد", "/$command من $actor — ${result.status}", actor)
        return reply
    }

    /**
     * /lost: everything at once for a phone that is gone — front photo, lock, loud
     * ring, live location, and an owner message on the lock screen. Each part reports
     * its own result; one failing part never blocks the rest.
     */
    private fun lostCommand(context: Context, settings: VigilSettings, actor: String): String {
        // Photo first, before the lock and the noise: armed capture works on the lock
        // screen, and an unarmed request is queued for a tap either way.
        val wasEnabled = settings.dualCameraEvidenceEnabled
        if (!wasEnabled) settings.dualCameraEvidenceEnabled = true
        val photo = CaptureService.requestCapture(
            context,
            listOf(CapturePolicy.Step.FRONT_PHOTO),
            "أمر /lost من $actor",
        )
        settings.lockScreenArmed = true
        val locked = AdminActions.lockNow(context)
        val shown = runCatching {
            context.startActivity(
                Intent(context, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
        val rang = ringNow(context)
        val locationText = LocationHelper.describe(LocationHelper.lastKnown(context))
        val live = when (LiveLocation.start(context)) {
            LiveLocation.StartResult.STARTED -> "بدأت جلسة موقع مباشر (نقطة كل 30 ثانية لمدة 15 دقيقة). للإيقاف: /loc stop"
            LiveLocation.StartResult.ALREADY_RUNNING -> "جلسة الموقع المباشر شغالة وتم تمديدها 15 دقيقة. للإيقاف: /loc stop"
            LiveLocation.StartResult.PERMISSION_DENIED -> "الموقع المباشر مابدأش: صلاحية الموقع مش ممنوحة."
            LiveLocation.StartResult.LOCATION_DISABLED -> "الموقع المباشر مابدأش: خدمات الموقع مقفولة على التليفون."
        }
        // Owner message: keep a custom /msg if one is set, otherwise put the lost
        // default on the lock screen so whoever finds it knows what to do.
        val messageNote = if (lockScreenMessage(context).isNotEmpty()) {
            "رسالة شاشة القفل اللي ظبطتها قبل كده لسه موجودة."
        } else {
            setLockScreenMessage(context, settings, DEFAULT_LOST_MESSAGE)
            "حطيت رسالة على شاشة القفل: «$DEFAULT_LOST_MESSAGE»" +
                (if (settings.ownerPhone.isNotEmpty()) " ورقمك ظاهر تحتها." else ".")
        }
        val photoNote = when (photo.status) {
            CaptureService.Companion.RequestStatus.STARTED -> "الصورة الأمامية بتتاخد دلوقتي وهتوصلك هنا."
            CaptureService.Companion.RequestStatus.QUEUED_BEHIND_ACTIVE ->
                "الصورة الأمامية في الطابور بعد التسجيل اللي شغال، وهتوصلك هنا."
            CaptureService.Companion.RequestStatus.QUEUED_TAP_TO_CAPTURE ->
                "الصورة الأمامية معلقة: التصوير مش مجهّز في الخلفية، وهيظهر إشعار على " +
                    "التليفون لمسة واحدة عليه تبدأ التسجيل."
            CaptureService.Companion.RequestStatus.NO_PERMISSION ->
                "الصورة ماتاخدتش: صلاحية الكاميرا مش ممنوحة."
            CaptureService.Companion.RequestStatus.FEATURE_DISABLED ->
                "الصورة ماتاخدتش: تصوير الأدلة مقفول."
        }
        log(
            context,
            "وضع الضياع",
            "قفل: ${if (locked || shown) "تمام" else "فشل"}، رنة: ${if (rang) "شغالة" else "فشلت"}، " +
                "صورة: ${photo.status}، من $actor",
            actor,
        )
        return buildString {
            appendLine("وضع الضياع شغال:")
            appendLine(
                "القفل: " + (when {
                    locked && shown -> "اتقفل وشاشة القفل ظهرت ✅"
                    shown -> "شاشة القفل ظهرت، وقفل الشاشة نفسه ماشتغلش (مدير الجهاز مش مفعّل)"
                    locked -> "اتقفل ✅"
                    else -> "ماعرفتش أقفل التليفون (مدير الجهاز مش مفعّل)"
                })
            )
            appendLine("الرنة: " + (if (rang) "بيرن بأعلى صوت 🔔 للإيقاف: /ring stop" else "ماعرفتش أشغّل الرنة"))
            appendLine("الصورة: $photoNote")
            if (!wasEnabled) appendLine("تصوير الأدلة كان مقفول، ففعّلته.")
            appendLine(messageNote)
            appendLine(locationText)
            append(live)
        }
    }

    /** /msg <text> sets the lock-screen owner message; /msg off clears it. */
    private fun msgCommand(
        context: Context,
        settings: VigilSettings,
        rest: String,
        actor: String,
    ): String {
        val text = rest.trim()
        if (text.isEmpty()) {
            val current = lockScreenMessage(context)
            return if (current.isEmpty()) {
                "مفيش رسالة على شاشة القفل دلوقتي.\n" +
                    "لتعيين واحدة: /msg <النص> (لحد ${CommandParser.MAX_MESSAGE_CHARS} حرف)"
            } else {
                "رسالة شاشة القفل دلوقتي: «$current»\n" +
                    "للتغيير: /msg <النص> — وللمسح: /msg off"
            }
        }
        if (text.equals("off", ignoreCase = true) || text.equals("clear", ignoreCase = true)) {
            clearLockScreenMessage(context, settings)
            log(context, "رسالة شاشة القفل اتمسحت", "من $actor", actor)
            return "رسالة شاشة القفل اتمسحت."
        }
        val (capped, truncated) = CommandParser.capMessage(text)
        val systemApplied = setLockScreenMessage(context, settings, capped)
        // The message itself is meant to be read by strangers, but the log keeps only
        // its length: command arguments are never persisted verbatim.
        log(context, "رسالة شاشة قفل جديدة", "${capped.length} حرف، من $actor", actor)
        return "الرسالة بقت على شاشة قفل Vigil: «$capped»" +
            (if (truncated) "\nالنص كان أطول من ${CommandParser.MAX_MESSAGE_CHARS} حرف فاتقص." else "") +
            (if (systemApplied) {
                "\nوظهرت كمان على شاشة قفل أندرويد نفسها."
            } else {
                "\nملحوظة: شاشة قفل أندرويد نفسها مش بتقبل رسالة من تطبيق مدير جهاز " +
                    "عادي، فالرسالة بتظهر على شاشة قفل Vigil."
            })
    }

    private fun stepLabel(step: CapturePolicy.Step): String = when (step) {
        CapturePolicy.Step.FRONT_PHOTO -> "صورة أمامية"
        CapturePolicy.Step.BACK_PHOTO -> "صورة خلفية"
        CapturePolicy.Step.FRONT_VIDEO -> "فيديو أمامي 10 ثواني"
        CapturePolicy.Step.BACK_VIDEO -> "فيديو خلفي 10 ثواني"
        CapturePolicy.Step.AUDIO -> "تسجيل صوت 10 ثواني"
    }

    // The lock-screen message lives in VigilSettings' prefs file under a raw key (the
    // settings class is not extended here) and is mirrored into rewardText, which is
    // the line Vigil's lock screen already shows under the warning, above the owner's
    // number. The reward text it replaced is kept aside and restored by /msg off.
    private fun lockScreenPrefs(context: Context) =
        context.applicationContext.getSharedPreferences("vigil_settings", Context.MODE_PRIVATE)

    private fun lockScreenMessage(context: Context): String =
        lockScreenPrefs(context).getString(KEY_LOCK_MESSAGE, "").orEmpty()

    /** Returns true only when Android's own lock screen accepted the message too. */
    private fun setLockScreenMessage(
        context: Context,
        settings: VigilSettings,
        message: String,
    ): Boolean {
        val prefs = lockScreenPrefs(context)
        val editor = prefs.edit().putString(KEY_LOCK_MESSAGE, message)
        if (lockScreenMessage(context).isEmpty()) {
            editor.putString(KEY_REWARD_BEFORE_MESSAGE, settings.rewardText)
        }
        editor.apply()
        settings.rewardText = message
        return AdminActions.setLockScreenMessage(context, message)
    }

    private fun clearLockScreenMessage(context: Context, settings: VigilSettings) {
        val prefs = lockScreenPrefs(context)
        val previousReward = prefs.getString(KEY_REWARD_BEFORE_MESSAGE, null)
        prefs.edit().remove(KEY_LOCK_MESSAGE).remove(KEY_REWARD_BEFORE_MESSAGE).apply()
        settings.rewardText = previousReward ?: DEFAULT_REWARD_TEXT
        AdminActions.setLockScreenMessage(context, null)
    }

    private const val KEY_LOCK_MESSAGE = "lock_screen_message"
    private const val KEY_REWARD_BEFORE_MESSAGE = "reward_before_lock_message"
    private const val DEFAULT_REWARD_TEXT = "فيه مكافأة لمن يرجّعه"
    private const val DEFAULT_LOST_MESSAGE = "التليفون دا ضايع، لو لقيته كلمني على الرقم اللي تحت"

    private val HELP_TEXT = """
        🛡️ ━━━ Vigil ━━━ 🛡️
        حماية تليفونك على مدار الساعة

        📍 الموقع
        /loc — الموقع دلوقتي + مباشر 15 دقيقة
        /history — سجل آخر المواقع

        📸 التصوير
        /photo — صورة أمامية وخلفية
        /video — فيديو أمامي وخلفي 10 ثواني
        /audio — تسجيل صوت 10 ثواني

        🚨 الطوارئ
        /lost — وضع الضياع الكامل
        /lock — قفل التليفون دلوقتي
        /ring — رنة بأعلى صوت
        /dead — الشاشة السودة
        /normal — الرجوع من الشاشة السودة
        /msg — رسالة على شاشة القفل

        ⚙️ التحكم
        /status — حالة التليفون والحماية
        /stop — كتم التنبيهات مؤقتًا
        /resume — رجوع التنبيهات
        /net — الطيران وبيانات الموبايل
        /diag — تشخيص كامل
        /version — إصدار التطبيق
        /update — فحص التحديثات
        /اوامر — القائمة دي

        ━━━━━━━━━━━━━━━
        👇 أو اضغط زر من تحت
    """.trimIndent()

    /**
     * The "رن" button on the home screen goes through the same path as /ring, so the sound can be
     * stopped from the notification and it never runs past its minute. Tapping it again stops it.
     */
    fun startRing(context: Context): Boolean {
        if (RingState.isRinging()) {
            RingState.stop(context)
            log(context, "رنة من Vigil", "الرنة اتوقفت من التطبيق", "انت")
            return true
        }
        val rang = ringNow(context)
        log(
            context,
            "رنة من Vigil",
            if (rang) "التليفون بيرن بأعلى صوت." else "الرنة ماشتغلتش.",
            "انت",
        )
        return rang
    }

    /**
     * Rings at full volume even when the phone is on silent: the Do Not Disturb access the app
     * asks for is what lets it lift the filter for the alarm, and the volumes are put back after.
     */
    fun ringNow(context: Context): Boolean {
        RingState.stop(context)
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        val notificationManager = context.getSystemService(android.app.NotificationManager::class.java)
        val hadDndAccess = notificationManager?.isNotificationPolicyAccessGranted == true
        val previousFilter = if (hadDndAccess) notificationManager?.currentInterruptionFilter else null
        val previousAlarm = runCatching { audio.getStreamVolume(AudioManager.STREAM_ALARM) }.getOrNull()

        if (hadDndAccess) {
            runCatching {
                notificationManager?.setInterruptionFilter(android.app.NotificationManager.INTERRUPTION_FILTER_ALL)
            }
        }
        runCatching {
            audio.setStreamVolume(
                AudioManager.STREAM_ALARM,
                audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
                0,
            )
        }
        val alarmVolume = runCatching { audio.getStreamVolume(AudioManager.STREAM_ALARM) }.getOrDefault(-1)
        val maxVolume = runCatching { audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) }.getOrDefault(-1)

        // Play it, do not just turn the volume up. Alarm stream first, then the ringtone, and a
        // generated tone if the phone has no alarm sound set at all.
        val stop = playAlarm(context)
        if (stop == null) {
            restore(audio, previousAlarm, notificationManager, hadDndAccess, previousFilter)
            return false
        }
        RingState.start(context) {
            runCatching { stop() }
            restore(audio, previousAlarm, notificationManager, hadDndAccess, previousFilter)
        }
        Thread {
            runCatching { Thread.sleep(60_000) }
            RingState.stop(context)
        }.apply { isDaemon = true }.start()
        lastRingDetail = "الصوت: $alarmVolume من $maxVolume، وإذن عدم الإزعاج: " +
            if (hadDndAccess) "ممنوح" else "مش ممنوح"
        return true
    }

    /** Holds the last thing worth telling the owner about the ring, for the reply text. */
    @Volatile
    var lastRingDetail: String = ""

    /** Starts the loudest sound this phone will make, and returns how to stop it. */
    private fun playAlarm(context: Context): (() -> Unit)? {
        val candidates = listOf(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
        ).filterNotNull()

        for (uri in candidates) {
            val played = runCatching {
                android.media.MediaPlayer().apply {
                    setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(context, uri)
                    isLooping = true
                    prepare()
                    start()
                }
            }.getOrNull()
            if (played != null) {
                return {
                    runCatching { played.stop() }
                    runCatching { played.release() }
                }
            }
        }

        // Nothing to play on this phone: make a tone instead of failing silently.
        return runCatching {
            val tone = android.media.ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tone.startTone(android.media.ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 60_000)
            val stopper: () -> Unit = {
                runCatching { tone.stopTone() }
                runCatching { tone.release() }
            }
            stopper
        }.getOrNull()
    }

    private fun restore(
        audio: AudioManager,
        previousAlarm: Int?,
        notificationManager: android.app.NotificationManager?,
        hadDndAccess: Boolean,
        previousFilter: Int?,
    ) {
        if (previousAlarm != null) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, previousAlarm, 0) }
        }
        if (hadDndAccess && previousFilter != null) {
            runCatching { notificationManager?.setInterruptionFilter(previousFilter) }
        }
    }

    private fun log(context: Context, title: String, detail: String, actor: String) {
        AlertDispatcher.dispatch(context, title, detail, actor)
    }
}

/**
 * Pure command parsing, kept Android-free so it is unit-testable. Accepts the Telegram
 * form ("/photo", "/photo@BotName", "/msg some text") and the SMS form the receiver
 * passes after stripping "vigil <secret>" ("photo", "msg some text"). [Parsed.rest]
 * preserves the original case and spacing after the command word, because /msg text
 * is shown to whoever finds the phone exactly as the owner wrote it.
 */
internal object CommandParser {

    /** Lock-screen messages longer than this are truncated, never silently dropped. */
    const val MAX_MESSAGE_CHARS = 120

    data class Parsed(
        val command: String,
        val argument: String?,
        val rest: String,
        val parts: List<String>,
    )

    fun parse(raw: String): Parsed? {
        val trimmed = raw.trim().trimStart('/')
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val first = parts.firstOrNull() ?: return null
        // Telegram appends @BotName when a command is tapped from the menu in some
        // clients; the command is still the same owner command.
        val command = first.substringBefore('@').lowercase()
        if (command.isEmpty()) return null
        val rest = trimmed.substring(first.length).trim()
        return Parsed(
            command = command,
            argument = parts.getOrNull(1)?.lowercase(),
            rest = rest,
            parts = parts,
        )
    }

    /** Returns the message capped at [MAX_MESSAGE_CHARS] and whether it was truncated. */
    fun capMessage(text: String): Pair<String, Boolean> {
        val trimmed = text.trim()
        return if (trimmed.length <= MAX_MESSAGE_CHARS) {
            trimmed to false
        } else {
            trimmed.take(MAX_MESSAGE_CHARS).trimEnd() to true
        }
    }
}
