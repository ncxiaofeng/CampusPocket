package com.ecut.campuspocket.data.parcel

import com.ecut.campuspocket.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParcelDeepLinkTest {

    @Test
    fun `parses parcel home and codes deep links`() {
        assertEquals(Routes.PARCEL_HOME, ParcelDeepLink.routeFor("campuspocket://parcel/home"))
        assertEquals(Routes.PARCEL_CODES, ParcelDeepLink.routeFor("campuspocket://parcel/codes"))
        assertEquals(Routes.PARCEL_CODES, ParcelDeepLink.routeFor("CAMPUSPOCKET://PARCEL/codes/"))
    }

    @Test
    fun `parses provider focus query`() {
        assertEquals(
            Routes.PARCEL_CODES + "?focus=pdd",
            ParcelDeepLink.routeFor("campuspocket://parcel/codes?provider=PDD")
        )
        assertEquals(
            Routes.PARCEL_CODES + "?focus=taobao_cainiao",
            ParcelDeepLink.routeFor("campuspocket://parcel/codes?foo=1&provider=taobao_cainiao")
        )
        assertEquals(
            Routes.PARCEL_CODES,
            ParcelDeepLink.routeFor("campuspocket://parcel/codes?provider=")
        )
    }

    @Test
    fun `ignores claim links and unknown targets`() {
        assertNull(ParcelDeepLink.routeFor("campuspocket://claim?code=ABCD-EFGH"))
        assertNull(ParcelDeepLink.routeFor("campuspocket://parcel/unknown"))
        assertNull(ParcelDeepLink.routeFor("https://parcel/home"))
        assertNull(ParcelDeepLink.routeFor(""))
        assertNull(ParcelDeepLink.routeFor(null))
    }
}
