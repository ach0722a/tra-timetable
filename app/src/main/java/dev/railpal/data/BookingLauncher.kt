package dev.railpal.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 訂票不代訂：開啟官方「台鐵e訂通」App（Google Play 套件 tw.gov.tra.twtraffic）；
 * 未安裝則開啟臺鐵官網訂票頁。
 */
object BookingLauncher {
    const val OFFICIAL_PACKAGE = "tw.gov.tra.twtraffic"
    const val WEB_BOOKING_URL = "https://tip.railway.gov.tw/tra-tip-web/tip/tip001/tip121/query"

    fun isOfficialAppInstalled(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(OFFICIAL_PACKAGE) != null

    /** 回傳 true 表示開了官方 App，false 表示改開網頁。 */
    fun open(context: Context): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(OFFICIAL_PACKAGE)
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(launch)
                return true
            } catch (_: ActivityNotFoundException) {
                // 落到網頁
            }
        }
        val web = Intent(Intent.ACTION_VIEW, Uri.parse(WEB_BOOKING_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(web)
        return false
    }
}
