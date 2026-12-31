package app.klipino.client

import android.app.*
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.IntentFilter
import android.os.Handler
import android.os.PowerManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import app.klipino.ClipApplication
import app.klipino.R
import app.klipino.core.NoticeButton
import app.klipino.core.NotificationDateFormat
import app.klipino.core.Situation
import app.klipino.core.noticeButtons
import app.klipino.ui.AppLock
import app.klipino.ui.AppSettings
import app.klipino.ui.ClipboardPayload
import app.klipino.ui.FolderLock
import app.klipino.ui.MainActivity
import app.klipino.ui.RecorderWords

/** Optional Android supervisor; only the authorized Shizuku helper reads the clipboard. */
class RecordingRecoveryService : Service() {
    private val client get()=(application as ClipApplication).daemon
    private var stopFailed=false
    /** A Pause or Resume from this notification that the recorder did not confirm: its message, shown until the state changes. */
    private var failure=0
    private var failedIn:Situation?=null
    /** When the recorder confirmed a Pause from here. Resume takes that button's place, so a second tap right after is not taken as Resume. */
    private var pausedAt=0L
    private var resumedAt=0L
    private var displayed:Any?=null
    /** Set when recording stopped without the person: this notification then sounds once and shows on the lock screen, instead of a second one beside it. */
    private var alerting=false
    private val changed:()->Unit={ if(client.shouldStopRecovery())stopSelf() else updateNotification() }
    // HyperOS can fold an unchanged notification after six hours. Never wake the phone or undo a swipe.
    private inner class Renewal : BroadcastReceiver(), Runnable {
        private val main=Handler(mainLooper)
        private var due=0L
        fun arm() {
            main.removeCallbacks(this)
            due=SystemClock.elapsedRealtime()+RENEW_MS
            main.postDelayed(this,RENEW_MS)
        }
        override fun onReceive(context:Context,intent:Intent) {
            if(intent.action==Intent.ACTION_SCREEN_ON)run()
        }
        override fun run() {
            main.removeCallbacks(this)
            if(due==0L || !getSystemService(PowerManager::class.java).isInteractive)return
            // Handler time excludes deep sleep. Recalculate the remaining delay on each wake.
            val wait=due-SystemClock.elapsedRealtime()
            if(wait>0) { main.postDelayed(this,wait);return }
            due=0L
            val state=client.situation()
            if(alerting || stopFailed || failure!=0 || !(state.working || state==Situation.PAUSED))return
            val manager=getSystemService(NotificationManager::class.java)
            if(manager.activeNotifications.none { it.id==7 && it.tag==null && it.notification.channelId==CHANNEL })return
            displayed=null
            updateNotification()
        }
        fun end() { main.removeCallbacks(this);unregisterReceiver(this) }
    }
    private var renewal:Renewal?=null
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL,getString(R.string.recovery_channel),NotificationManager.IMPORTANCE_LOW)
                .apply { description=getString(R.string.recovery_channel_body);setShowBadge(false) })
        val state=client.situation()
        displayed=key(state)
        val notice=notification(state,false)
        // Android can refuse a foreground start (for example from the background); stop quietly then.
        try {
            if(Build.VERSION.SDK_INT>=34)startForeground(7,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(7,notice)
        } catch (_:Exception) { client.recoveryRefused();stopSelf();return }
        // From here on this notification names the state; an alert of its own would say the same a second time.
        running=this;RecorderAlerts.hide(this)
        if(Build.VERSION.SDK_INT>=34 && app.klipino.ui.BackgroundSettings.xiaomi) {
            val receiver=Renewal()
            registerReceiver(receiver,IntentFilter(Intent.ACTION_SCREEN_ON),Context.RECEIVER_NOT_EXPORTED)
            renewal=receiver
            receiver.arm()
        }
        client.addListener(changed);client.setRecoveryActive(true)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action==STOP)client.stopRecording { result ->
            if(result.getBoolean("ok"))stopSelf()
            else if(client.preferences.options().explicitlyStopped) {
                // The user's Stop blocks recovery even when the helper did not confirm shutdown.
                stopSelf();RecorderAlerts.stopUnconfirmed(this)
            }
            else { stopFailed=true;updateNotification() }
        }
        // Pause sets the state rather than switching it, so a repeated tap keeps it paused. The notification changes only once the recorder confirms.
        // A button left over from a state that has already ended (the helper stopped as it was tapped) only brings the notification up to date.
        // A tap in the same place within TAP_GUARD_MS of a confirmed Pause or Resume is taken as a repeated tap.
        else if(intent?.action==PAUSE) { val from=client.situation()
            if(!from.working) { displayed=null;updateNotification() }
            else if(SystemClock.elapsedRealtime()-resumedAt>=TAP_GUARD_MS)client.command({ it.setPaused(true) }) { result ->
                if(answered(result,from,true,R.string.notice_pause_failed))pausedAt=SystemClock.elapsedRealtime()
            }
        }
        else if(intent?.action==RESUME) {
            val from=client.situation()
            if(from!=Situation.PAUSED) { displayed=null;updateNotification() }
            else if(SystemClock.elapsedRealtime()-pausedAt>=TAP_GUARD_MS)client.command({ it.setPaused(false) }) { result ->
                if(answered(result,from,false,R.string.notice_resume_failed))resumedAt=SystemClock.elapsedRealtime()
            }
        }
        else if(intent?.action==COPY_DATE) {
            val date=NotificationDateFormat.format(AppSettings(this).notificationDatePattern)
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipboardPayload.text(getString(R.string.app_name),date))
        }
        else if(intent?.action==COPY_PREVIOUS)copyPrevious()
        else if(intent?.action==REFRESH) { displayed=null;updateNotification() }
        else if(!client.initialized)return START_STICKY
        else if(!client.recoveryAllowed()){stopSelf();return START_NOT_STICKY}
        return if(client.shouldStopRecovery())START_NOT_STICKY else START_STICKY
    }
    private fun copyPrevious() {
        fun message(id:Int)=android.widget.Toast.makeText(this,id,android.widget.Toast.LENGTH_SHORT).show()
        fun locked()=getSystemService(KeyguardManager::class.java).isKeyguardLocked || AppLock.locked(this)
        if(locked())return message(R.string.locked_title)
        client.command({ it.previousText() }) { result ->
            if(running!==this || NoticeButton.COPY_PREVIOUS !in AppSettings(this).notificationActions)return@command
            val text=result.getString("text")
            if(locked())message(R.string.locked_title)
            else if(!result.getBoolean("ok"))message(R.string.copy_failed_title)
            else if(FolderLock.isLocked(this,result.getString("folder")))return@command
            else if(text==null)message(R.string.previous_unavailable)
            else try {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipboardPayload.text(getString(R.string.app_name),text))
            } catch (_:Exception) { message(R.string.copy_failed_title) }
        }
    }
    /** Confirmed only when the recorder reports the state that was asked for. Returns whether it was. */
    private fun answered(result:android.os.Bundle,from:Situation,paused:Boolean,failed:Int):Boolean {
        val confirmed=result.getBoolean("ok") && result.containsKey("paused") && result.getBoolean("paused")==paused
        failure=if(confirmed)0 else failed;failedIn=from
        displayed=null;updateNotification()
        return confirmed
    }
    /** What the notification shows; it is posted again only when this changes. */
    private fun key(state:Situation)=listOf(state,stopFailed,failure,alerting,RecorderWords.name(this,state))
    private fun notification(state:Situation,sound:Boolean):Notification {
        val open=PendingIntent.getActivity(this,7,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop=PendingIntent.getService(this,8,Intent(this,RecordingRecoveryService::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if(alerting)RecorderAlerts.channel(this)
        val builder=Notification.Builder(this,if(alerting)RecorderAlerts.CHANNEL else CHANNEL).setSmallIcon(AppSettings(this).notificationIconOption.drawable)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(!sound).setShowWhen(false)
            .setVisibility(if(alerting)Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_SECRET)
        // The state under its one name, with its one way out: Resume while paused, the service app while that is not running, and so on.
        if(stopFailed)builder.setContentTitle(RecorderWords.notificationTitle(this,getString(R.string.recovery_stop_failed))) else RecorderAlerts.describe(this,builder,state)
        failure.takeIf { it!=0 && !stopFailed }?.let { getString(it).let { text -> builder.setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)) } }
        val preferences=AppSettings(this)
        var actions=preferences.notificationActions
        val appLaunch=preferences.notificationAppPackage?.let { packageManager.getLaunchIntentForPackage(it) }
        if(NoticeButton.OPEN_APP in actions && appLaunch==null) {
            preferences.notificationAppPackage=null
            actions=actions-NoticeButton.OPEN_APP
            preferences.notificationActions=actions
        }
        for(button in noticeButtons(state,actions)) when(button) {
            // The state's way out (Resume while paused) was added with its name.
            NoticeButton.WAY_OUT->{}
            NoticeButton.PAUSE->builder.addAction(Notification.Action.Builder(null,getString(R.string.notice_pause),
                PendingIntent.getService(this,13,Intent(this,RecordingRecoveryService::class.java).setAction(PAUSE),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            // Tapping the notification opens the app; this action opens the small picker over any app. Not offered while a state asks for something else first.
            NoticeButton.QUICK_COPY->builder.addAction(Notification.Action.Builder(null,getString(R.string.shortcut_quick_copy),
                PendingIntent.getActivity(this,10,Intent(this,app.klipino.ui.PickerActivity::class.java)
                    .setAction(app.klipino.ui.PickerActivity.ACTION_QUICK_COPY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            // Stop ends the waiting too: after it nothing is shown, in the shade or as an alert, because the person did it.
            NoticeButton.STOP->builder.addAction(Notification.Action.Builder(null,getString(R.string.notice_stop),stop).build())
            NoticeButton.NEW_KLIP,NoticeButton.SEARCH->{
                val note=button==NoticeButton.NEW_KLIP
                val intent=Intent(this,MainActivity::class.java).setAction(if(note)MainActivity.ACTION_NEW_NOTE else MainActivity.ACTION_SEARCH)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                builder.addAction(Notification.Action.Builder(null,getString(if(note)R.string.new_klip else R.string.picker_search),
                    PendingIntent.getActivity(this,15,intent,PendingIntent.FLAG_IMMUTABLE)).build())
            }
            NoticeButton.COPY_PREVIOUS->builder.addAction(Notification.Action.Builder(null,getString(R.string.copy_previous),
                PendingIntent.getService(this,16,Intent(this,RecordingRecoveryService::class.java).setAction(COPY_PREVIOUS),
                    PendingIntent.FLAG_IMMUTABLE)).build())
            NoticeButton.COPY_DATE->builder.addAction(Notification.Action.Builder(null,getString(R.string.copy_date),
                PendingIntent.getService(this,14,Intent(this,RecordingRecoveryService::class.java).setAction(COPY_DATE),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            NoticeButton.OPEN_APP->appLaunch?.let { launch ->
                builder.addAction(Notification.Action.Builder(null,getString(R.string.notification_open_app),
                    PendingIntent.getActivity(this,17,launch,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            }
        }
        return builder.build()
    }
    private fun updateNotification(sound:Boolean=false) {
        val state=client.situation()
        if(state!=failedIn)failure=0
        // Recording again: back to the quiet channel.
        if(state.working || state==Situation.PAUSED)alerting=false
        val next=key(state)
        // Clipboard changes do not change this notification; avoid Android dropping a real state change.
        if(next==displayed && !sound)return
        getSystemService(NotificationManager::class.java).notify(7,notification(state,sound))
        displayed=next;renewal?.arm()
    }
    override fun onDestroy() { renewal?.end();if(running===this)running=null;client.removeListener(changed);client.setRecoveryActive(false);super.onDestroy() }
    override fun onBind(intent:Intent?):IBinder?=null
    companion object {
        private const val RENEW_MS=5*60*60*1000L
        private const val COPY_PREVIOUS="app.klipino.COPY_PREVIOUS"
        const val CHANNEL="recording_recovery";const val STOP="app.klipino.STOP_RECORDER";const val RESUME="app.klipino.RESUME_RECORDER";const val PAUSE="app.klipino.PAUSE_RECORDER";const val COPY_DATE="app.klipino.COPY_DATE";const val REFRESH="app.klipino.REFRESH_NOTICE"
        /** The service whose notification is up, if any. Main thread only. */
        private var running:RecordingRecoveryService?=null
        /** How long after a confirmed Pause (or Resume) from the notification a tap on Resume (or Pause), in the same place, is taken as a repeated tap. */
        private const val TAP_GUARD_MS=1000L
        /** Raises the ongoing notification as the alert. False when it is not up, so the caller shows an alert of its own. */
        fun alert():Boolean {
            val service=running ?: return false
            service.alerting=true;service.updateNotification(sound=true);return true
        }
    }
}
