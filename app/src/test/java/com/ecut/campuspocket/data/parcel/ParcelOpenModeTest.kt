package com.ecut.campuspocket.data.parcel

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 拼多多打开模式默认值：`ParcelPreferences.pddOpenMode` 读取不到配置时走
 * [PddOpenMode.fromStorage] 的默认分支，即官方 App 一键直达；网页版仅显式选择后生效。
 */
class ParcelOpenModeTest {

    @Test
    fun `pdd defaults to official app quick launch`() {
        assertEquals(PddOpenMode.SCHEME, PddOpenMode.fromStorage(null))
        assertEquals(PddOpenMode.SCHEME, PddOpenMode.fromStorage(""))
        assertEquals(PddOpenMode.SCHEME, PddOpenMode.fromStorage("   "))
        assertEquals(PddOpenMode.SCHEME, PddOpenMode.fromStorage("unknown"))
        assertEquals(PddOpenMode.SCHEME, PddOpenMode.fromStorage("scheme"))
    }

    @Test
    fun `webview remains explicitly selectable`() {
        assertEquals(PddOpenMode.WEBVIEW, PddOpenMode.fromStorage("webview"))
        assertEquals(PddOpenMode.WEBVIEW, PddOpenMode.fromStorage("WEBVIEW"))
    }
}
