package com.deeper.vigil.location

import org.junit.Assert.assertEquals
import org.junit.Test

class LocationAccessPolicyTest {
    @Test
    fun permissionDeniedNeverStartsSessionEvenWhenProviderIsEnabled() {
        assertEquals(
            LocationAccessState.PERMISSION_DENIED,
            LocationAccessPolicy.evaluate(hasLocationPermission = false, hasEnabledProvider = true),
        )
    }

    @Test
    fun disabledProvidersDoNotStartSessionEvenWhenPermissionIsGranted() {
        assertEquals(
            LocationAccessState.LOCATION_DISABLED,
            LocationAccessPolicy.evaluate(hasLocationPermission = true, hasEnabledProvider = false),
        )
    }

    @Test
    fun sessionCanStartOnlyWhenPermissionAndProviderAreAvailable() {
        assertEquals(
            LocationAccessState.AVAILABLE,
            LocationAccessPolicy.evaluate(hasLocationPermission = true, hasEnabledProvider = true),
        )
    }
}
