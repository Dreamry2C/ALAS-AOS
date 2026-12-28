package com.aliothmoon.maafw.privileged

import com.aliothmoon.maafw.constant.PrivilegedGrant
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayGrantTest {
    @Test fun reconnectDoesNotRestoreSystemOverlayPermission() {
        assertEquals(0, PrivilegedGrant.AUTOMATIC and PrivilegedGrant.OVERLAY)
        assertEquals(PrivilegedGrant.NOTIFICATION or PrivilegedGrant.BATTERY or PrivilegedGrant.BACKGROUND or
            PrivilegedGrant.ACCESSIBILITY or PrivilegedGrant.STORAGE, PrivilegedGrant.AUTOMATIC)
    }
}
