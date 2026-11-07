package com.traid.support.kis

import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

class KisOrderPathGuardTest {
    @Test
    fun allowsReadOnlyPaths() {
        KisOrderPathGuard.check("/oauth2/Approval")
        KisOrderPathGuard.check("/oauth2/tokenP")
        KisOrderPathGuard.check("/uapi/overseas-price/v1/quotations/inquire-daily-chartprice?FID_INPUT_ISCD=SPX")
        KisOrderPathGuard.check("/uapi/overseas-price/v1/quotations/inquire-time-indexchartprice")
        KisOrderPathGuard.check("/common/master/fo_idx_code_mts.mst.zip")
    }

    @Test
    fun refusesTradingPaths() {
        listOf(
            "/uapi/domestic-futureoption/v1/trading/order",
            "/uapi/domestic-stock/v1/trading/order-cash",
            "/UAPI/domestic-stock/v1/TRADING/order-cash",
            "//uapi//domestic-stock//v1//trading//inquire-balance",
            "/uapi/domestic-stock/v1/quotations/../trading/order-cash",
            "/uapi/domestic-stock/v1/trading",
            "/uapi/x/v1/trading/order?a=1",
            "/uapi/overseas-stock/v1/trading/order",
        ).forEach { p -> assertFailsWith<IllegalStateException>(p) { KisOrderPathGuard.check(p) } }
    }
}
