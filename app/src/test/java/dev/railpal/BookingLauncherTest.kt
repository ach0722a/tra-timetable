package dev.railpal

import dev.railpal.data.BookingInfo
import dev.railpal.data.BookingLauncher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class BookingLauncherTest {

    @Test fun officialPackageAndWebUrlMatchVerifiedTraEndpoints() {
        assertEquals("tw.gov.tra.twtraffic", BookingLauncher.BOOKING_PACKAGE)
        assertEquals("tw.gov.tra.twtraffic", BookingLauncher.OFFICIAL_PACKAGE)
        assertEquals(
            "https://tip.railway.gov.tw/tra-tip-web/tip/tip001/tip121/query",
            BookingLauncher.BOOKING_WEB_URL,
        )
        assertEquals(
            "https://tip.railway.gov.tw/tra-tip-web/tip/tip001/tip121/query",
            BookingLauncher.WEB_BOOKING_URL,
        )
        assertEquals(
            "https://tip.railway.gov.tw/tra-tip-web/tip/tip001/tip115/query",
            BookingLauncher.BOOKING_RECORD_WEB_URL,
        )
    }

    @Test fun formatsBookingRecordCodeClipboardAndToastClearly() {
        val code = BookingLauncher.formatBookingCodeClipboardText(" 1234567 ")
        assertEquals("1234567", code)
        assertEquals("已複製訂票代碼 1234567", BookingLauncher.formatBookingCodeToastMessage(code))
    }

    @Test fun formatsClipboardTextAndToastMessageClearly() {
        val info = BookingInfo(
            trainNo = "285",
            date = LocalDate.of(2026, 12, 19),
            originName = "新竹",
            destName = "花壇",
        )
        val clip = BookingLauncher.formatClipboardText(info)
        assertEquals("285 次 12/19 新竹→花壇", clip)
        assertEquals("已複製 285 次 12/19 新竹→花壇", BookingLauncher.formatToastMessage(clip))

        // 轉乘雙車次或無車次亦能正確格式化
        assertEquals(
            "285/2269 次 1/5 新竹→花壇",
            BookingLauncher.formatClipboardText("285/2269", LocalDate.of(2027, 1, 5), "新竹", "花壇"),
        )
        assertEquals(
            "12/19 新竹→花壇",
            BookingLauncher.formatClipboardText("", LocalDate.of(2026, 12, 19), "新竹", "花壇"),
        )
    }

    @Test fun manifestDeclaresAndroid11QueriesForOfficialTraApp() {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        )
        val manifest = candidates.firstOrNull { it.exists() }
            ?: error("找不到 AndroidManifest.xml（cwd=${File(".").absolutePath}）")
        val xml = manifest.readText(Charsets.UTF_8)
        assertTrue("Manifest 必須宣告 <queries>", xml.contains("<queries>"))
        assertTrue(
            "Manifest <queries> 必須宣告 tw.gov.tra.twtraffic 以便 Android 11+ 偵測官方台鐵e訂通",
            xml.contains("""<package android:name="tw.gov.tra.twtraffic" />"""),
        )
    }
}
