package com.deeper.vigil.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveLocationPermissionTest {
    @Test
    fun liveSessionDoesNotStartWithoutFineOrCoarseLocationPermission() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val hadFine = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val hadCoarse = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

        try {
            shell("pm revoke ${context.packageName} ${Manifest.permission.ACCESS_FINE_LOCATION}")
            shell("pm revoke ${context.packageName} ${Manifest.permission.ACCESS_COARSE_LOCATION}")

            assertEquals(
                LiveLocation.StartResult.PERMISSION_DENIED,
                LiveLocation.start(context),
            )
            assertFalse("A denied location request must not create a worker", LiveLocation.running)
        } finally {
            if (hadFine) shell("pm grant ${context.packageName} ${Manifest.permission.ACCESS_FINE_LOCATION}")
            if (hadCoarse) shell("pm grant ${context.packageName} ${Manifest.permission.ACCESS_COARSE_LOCATION}")
        }
    }

    private fun shell(command: String) {
        val descriptor: ParcelFileDescriptor =
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        descriptor.close()
    }
}
