package com.deeper.vigil.location

/** Pure access decision so permission/provider edge cases can be tested without an Android device. */
enum class LocationAccessState {
    AVAILABLE,
    PERMISSION_DENIED,
    LOCATION_DISABLED,
}

object LocationAccessPolicy {
    fun evaluate(hasLocationPermission: Boolean, hasEnabledProvider: Boolean): LocationAccessState = when {
        !hasLocationPermission -> LocationAccessState.PERMISSION_DENIED
        !hasEnabledProvider -> LocationAccessState.LOCATION_DISABLED
        else -> LocationAccessState.AVAILABLE
    }
}
