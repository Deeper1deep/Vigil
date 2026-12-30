package com.deeper.vigil.security

import com.deeper.vigil.capture.CapturePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandParserTest {

    @Test fun telegramAndSmsFormsParseTheSame() {
        assertEquals("photo", CommandParser.parse("/photo")?.command)
        assertEquals("photo", CommandParser.parse("photo")?.command)
        assertEquals("photo", CommandParser.parse("  /photo  ")?.command)
        // Telegram menu taps can append the bot name; it is the same command.
        assertEquals("video", CommandParser.parse("/video@VigilBot")?.command)
        assertNull(CommandParser.parse(""))
        assertNull(CommandParser.parse("   "))
        assertNull(CommandParser.parse("/"))
    }

    @Test fun argumentIsLowercasedButRestKeepsOwnerText() {
        val parsed = CommandParser.parse("/msg Call Me on 0100 من فضلك")
        assertEquals("msg", parsed?.command)
        // /msg text is shown to whoever finds the phone, exactly as written.
        assertEquals("Call Me on 0100 من فضلك", parsed?.rest)
        assertEquals("stop", CommandParser.parse("/ring STOP")?.argument)
        assertEquals("off", CommandParser.parse("/msg off")?.rest)
        assertEquals("", CommandParser.parse("/lost")?.rest)
    }

    @Test fun lockScreenMessageIsCappedNotDropped() {
        val short = CommandParser.capMessage("  التليفون ضايع  ")
        assertEquals("التليفون ضايع", short.first)
        assertFalse(short.second)

        val long = CommandParser.capMessage("x".repeat(CommandParser.MAX_MESSAGE_CHARS + 50))
        assertEquals(CommandParser.MAX_MESSAGE_CHARS, long.first.length)
        assertTrue(long.second)
    }

    @Test fun ownerCaptureCommandsMapToSpecSteps() {
        assertEquals(
            listOf(CapturePolicy.Step.FRONT_PHOTO, CapturePolicy.Step.BACK_PHOTO),
            CapturePolicy.stepsForOwnerCommand("photo"),
        )
        assertEquals(
            listOf(CapturePolicy.Step.FRONT_VIDEO, CapturePolicy.Step.BACK_VIDEO),
            CapturePolicy.stepsForOwnerCommand("video"),
        )
        assertEquals(
            listOf(CapturePolicy.Step.AUDIO),
            CapturePolicy.stepsForOwnerCommand("audio"),
        )
        assertNull(CapturePolicy.stepsForOwnerCommand("lost"))
        assertNull(CapturePolicy.stepsForOwnerCommand("wipe"))
    }
}
