package app.klipino.client

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.klipino.ClipApplication
import app.klipino.core.NoticeButton
import app.klipino.ui.AppSettings

class NotificationAppReceiver : BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action!=Intent.ACTION_PACKAGE_REMOVED || intent.getBooleanExtra(Intent.EXTRA_REPLACING,false))return
        val packageName=intent.data?.schemeSpecificPart ?: return
        val settings=AppSettings(context)
        if(settings.notificationAppPackage!=packageName)return
        settings.notificationAppPackage=null
        settings.notificationActions=settings.notificationActions-NoticeButton.OPEN_APP
        (context.applicationContext as ClipApplication).daemon.refreshRecoveryNotice()
    }
}
