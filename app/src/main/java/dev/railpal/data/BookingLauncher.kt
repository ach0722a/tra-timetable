package dev.railpal.data

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.time.LocalDate

/** 訂票前自動複製到剪貼簿的乘車摘要。 */
data class BookingInfo(
    val trainNo: String,
    val date: LocalDate,
    val originName: String,
    val destName: String,
)

/** 開啟訂票的執行結果。 */
data class BookingLaunchResult(
    val launchedOfficialApp: Boolean,
    val launchedWeb: Boolean,
    val clipboardText: String?,
    val toastMessage: String?,
)

/**
 * 訂票不代訂：優先開啟官方「台鐵e訂通」App（Google Play 套件 tw.gov.tra.twtraffic）；
 * 未安裝則開啟臺鐵官網現行個人訂票頁（https://tip.railway.gov.tw/tra-tip-web/tip/tip001/tip121/query）。
 * 每次點擊皆自動複製「車次、日期、起訖站」到系統剪貼簿並提示，方便直接貼上查看。
 */
object BookingLauncher {
    const val OFFICIAL_PACKAGE = "tw.gov.tra.twtraffic"
    const val BOOKING_PACKAGE = OFFICIAL_PACKAGE
    const val WEB_BOOKING_URL = "https://tip.railway.gov.tw/tra-tip-web/tip/tip001/tip121/query"
    const val BOOKING_WEB_URL = WEB_BOOKING_URL
    /** 台鐵官網現行「個人訂票紀錄查詢／修改訂票／網路付款」頁面（不自動查、不存身分證字號）。 */
    const val BOOKING_RECORD_WEB_URL = "https://tip.railway.gov.tw/tra-tip-web/tip/tip001/tip115/query"

    fun formatClipboardText(
        trainNo: String,
        date: LocalDate,
        originName: String,
        destName: String,
    ): String {
        val cleanNo = trainNo.trim()
        val dateStr = "${date.monthValue}/${date.dayOfMonth}"
        return if (cleanNo.isNotEmpty()) {
            "$cleanNo 次 $dateStr $originName→$destName"
        } else {
            "$dateStr $originName→$destName"
        }
    }

    fun formatClipboardText(info: BookingInfo): String =
        formatClipboardText(info.trainNo, info.date, info.originName, info.destName)

    fun formatToastMessage(clipboardText: String): String = "已複製 $clipboardText"

    fun formatBookingCodeClipboardText(bookingCode: String): String = bookingCode.trim()

    fun formatBookingCodeToastMessage(bookingCode: String): String =
        "已複製訂票代碼 ${bookingCode.trim()}"

    fun isOfficialAppInstalled(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(OFFICIAL_PACKAGE) != null

    /**
     * 查訂票紀錄／前往付款（不自動查、不存身分證字號、不爬官網）：
     * - 複製訂票代碼（如 1234567）到系統剪貼簿並跳出 Toast 提示；
     * - 優先開啟已安裝的官方「台鐵e訂通」App（tw.gov.tra.twtraffic）；
     * - 未安裝則開啟台鐵官網個人訂票紀錄查詢／網路付款頁（[BOOKING_RECORD_WEB_URL]）。
     */
    fun openBookingRecord(context: Context, bookingCode: String): BookingLaunchResult {
        val cleanCode = formatBookingCodeClipboardText(bookingCode)
        val clipText = cleanCode.takeIf { it.isNotEmpty() }
        val toastMsg = clipText?.let { formatBookingCodeToastMessage(it) }
        return openUrlWithClipboard(
            context = context,
            clipLabel = "台鐵訂票代碼",
            clipText = clipText,
            toastMsg = toastMsg,
            fallbackWebUrl = BOOKING_RECORD_WEB_URL,
        )
    }

    /**
     * 複製乘車資訊（若有提供）並開啟官方「台鐵e訂通」App，未安裝則開外部瀏覽器個人訂票頁。
     * 妥善處理 ActivityNotFoundException，絕不閃退。
     */
    fun open(context: Context, info: BookingInfo? = null): BookingLaunchResult {
        val clipText = info?.let { formatClipboardText(it) }
        val toastMsg = clipText?.let { formatToastMessage(it) }
        return openUrlWithClipboard(
            context = context,
            clipLabel = "台鐵乘車資訊",
            clipText = clipText,
            toastMsg = toastMsg,
            fallbackWebUrl = WEB_BOOKING_URL,
        )
    }

    private fun openUrlWithClipboard(
        context: Context,
        clipLabel: String,
        clipText: String?,
        toastMsg: String?,
        fallbackWebUrl: String,
    ): BookingLaunchResult {
        if (clipText != null && toastMsg != null) {
            runCatching {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText(clipLabel, clipText))
            }
            runCatching {
                Toast.makeText(context.applicationContext, toastMsg, Toast.LENGTH_SHORT).show()
            }
        }

        val launch = context.packageManager.getLaunchIntentForPackage(OFFICIAL_PACKAGE)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(launch)
                return BookingLaunchResult(
                    launchedOfficialApp = true,
                    launchedWeb = false,
                    clipboardText = clipText,
                    toastMessage = toastMsg,
                )
            } catch (_: ActivityNotFoundException) {
                // 落到網頁
            }
        }

        val web = Intent(Intent.ACTION_VIEW, Uri.parse(fallbackWebUrl))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val openedWeb = try {
            context.startActivity(web)
            true
        } catch (_: ActivityNotFoundException) {
            runCatching {
                Toast.makeText(context.applicationContext, "找不到可開啟訂票網頁的瀏覽器", Toast.LENGTH_SHORT).show()
            }
            false
        }
        return BookingLaunchResult(
            launchedOfficialApp = false,
            launchedWeb = openedWeb,
            clipboardText = clipText,
            toastMessage = toastMsg,
        )
    }
}
