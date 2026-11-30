package com.traid.support.web.config

import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

class BindAddressGuardTest {
    @Test
    fun loopbackAddressesStart() {
        BindAddressGuard("127.0.0.1", false)
        BindAddressGuard("localhost", false)
        BindAddressGuard("::1", false)
    }

    @Test
    fun emptyOrNonLoopbackAddressFailsStartup() {
        for (a in listOf("", "  ", null, "0.0.0.0", "192.168.0.7", "::")) {
            assertFailsWith<IllegalStateException>("주소 '$a'") { BindAddressGuard(a, false) }
        }
    }

    @Test
    fun explicitOptInAllowsOthers() {
        BindAddressGuard("0.0.0.0", true)
        BindAddressGuard("", true)
    }
}
