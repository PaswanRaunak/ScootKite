package io.ather.pro.ble

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.ather.pro.appContainer

/**
 * Notification bridge — faithful port of the real app's routing
 * (ble_mobile_library.NotificationListener): dispatch by notification.category
 *
 *   "msg"       + WhatsApp/WA-Business + not a group summary → message to dash (t=4)
 *   "call"      + WhatsApp/WA-Business                                  → WhatsApp call (t=1, whatsapp=true)
 *   "call"      + any other package (dialer)                            → capture caller name; the
 *                 TelephonyCallback feed in VehicleLinkController drives the state, exactly
 *                 like the real CallManager (state from TelephonyManager, name from the
 *                 call notification's android.callPerson last-10-digits or android.title)
 *
 * Needs one-time user grant: Settings → Notifications → App settings → ScootKite →
 * Notification access.
 */
class WhatsAppNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeListener = this
        restoreCalls()
        // MediaBridge needs this component for MediaSessionManager.getActiveSessions.
        io.ather.pro.ble.MediaBridge.listenerComponent = ComponentName(this, javaClass)
        MediaBridge.pollAndPush(applicationContext, force = true)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (activeListener === this) activeListener = null
        MediaBridge.listenerComponent = null
        MediaBridge.pollAndPush(applicationContext, force = true)
        MediaBridge.reset()
        clearCallActions()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn?.notification ?: return
        val link = applicationContext.appContainer.vehicleLink
        if (!link.feedsAllowed() || sbn.packageName == packageName) return
        var category = n.category
        if (category == null) n.publicVersion?.let { category = it.category }

        when (category) {
            NotificationConstant_MSG -> if (sbn.packageName in WHATSAPP_PACKAGES) handleMessage(sbn)
                else showAppAlert(sbn)
            NotificationConstant_CALL -> handleCall(sbn)
            NotificationConstant_TRANSPORT -> MediaBridge.pollAndPush(applicationContext)
            else -> if (n.extras.containsKey("android.callPerson")) handleCall(sbn) else showAppAlert(sbn)
        }
    }

    private fun showAppAlert(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (sbn.isOngoing || !sbn.isClearable || n.visibility == Notification.VISIBILITY_SECRET ||
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || sbn.packageName in WHATSAPP_PACKAGES ||
            !getSharedPreferences(BleVehicleProfile.PREFS_FILE, MODE_PRIVATE).getBoolean(APP_ALERTS, false)) return
        val app = runCatching { packageManager.getApplicationLabel(
            packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrNull() ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - (lastAlert[sbn.packageName] ?: -10_000L) < 5000) return
        lastAlert[sbn.packageName] = now
        applicationContext.appContainer.vehicleLink.sendAppAlert(app)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        if (key == activeKey) {
            activeKey = null
            waCallActive = false
            waCallActions = null
            waIntents = null
            applicationContext.appContainer.vehicleLink.onWhatsAppCallEnded()
        } else if (key == dialerKey) {
            dialerKey = null
            dialerActions = null
            dialerIntents = null
            applicationContext.appContainer.vehicleLink.onCallerNameCaptured("")
        }
    }

    // ---------------------------------------------------------------- messages (t=4)

    private fun handleMessage(sbn: StatusBarNotification) {
        if (sbn.packageName !in WHATSAPP_PACKAGES) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = sbn.notification.extras

        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        if (text.isNullOrBlank()) return

        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val isGroup = conversationTitle != null ||
            extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val from = title ?: conversationTitle ?: "WhatsApp"

        val key = "${sbn.packageName}|$from|$text"
        val now = System.currentTimeMillis()
        synchronized(lastPosted) {
            val last = lastPosted[key]
            if (last != null && now - last < 3_000) return
            lastPosted[key] = now
            if (lastPosted.size > 60) {
                val cutoff = now - 60_000
                lastPosted.entries.removeIf { it.value < cutoff }
            }
        }

        runCatching { applicationContext.appContainer.vehicleLink }.getOrNull()
            ?.sendWhatsapp(from, text, isGroup)
    }

    // ---------------------------------------------------------------- calls (t=1)

    private fun handleCall(sbn: StatusBarNotification) {
        val vehicleLink = runCatching { applicationContext.appContainer.vehicleLink }.getOrNull() ?: return
        val extras = sbn.notification.extras

        @Suppress("DEPRECATION")
        val intents = CallIntents(extras.getParcelable("android.answerIntent"),
            extras.getParcelable<PendingIntent>("android.declineIntent") ?: extras.getParcelable("android.hangUpIntent"))
        @Suppress("DEPRECATION")
        val person = if (android.os.Build.VERSION.SDK_INT >= 28)
            extras.getParcelable<android.app.Person>("android.callPerson") else null
        if (sbn.packageName in WHATSAPP_PACKAGES) {
            waIntents = intents
            activeKey = sbn.key
            waCallActions = sbn.notification.actions
            waCallActive = true
            val name = person?.name?.toString()?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
                ?: sbn.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                ?: "WhatsApp call"
            val ringing = intents.answer != null || waCallActions?.any { isAnswer(it.title) } == true ||
                extras.getInt("android.callType") == 1
            val state = if (sbn.isOngoing && !ringing) 2 else 1
            vehicleLink.onWhatsAppCall(name, state)
            return
        }

        val dialer = getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage
        if (sbn.packageName != dialer && sbn.packageName != "com.android.incallui" &&
            sbn.packageName != "com.samsung.android.incallui") return
        dialerIntents = intents
        dialerKey = sbn.key
        dialerActions = sbn.notification.actions
        @Suppress("DEPRECATION")
        val uri = person?.uri ?: extras.getStringArray(Notification.EXTRA_PEOPLE)?.firstOrNull { it.startsWith("tel:") }
        val tel = uri?.takeIf { it.startsWith("tel:") }?.let { android.net.Uri.parse(it).schemeSpecificPart }.orEmpty()
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val name = person?.name?.toString()?.takeIf { it.isNotBlank() }
            ?: title.takeUnless { it.isBlank() || it.equals("call", true) || it.equals("incoming call", true) }
            ?: tel
        if (name.isNotBlank()) vehicleLink.onCallerNameCaptured(name, tel)
    }

    private data class CallIntents(val answer: PendingIntent?, val end: PendingIntent?)
    private val lastAlert = mutableMapOf<String, Long>()

    companion object {
        const val APP_ALERTS = "dash_app_name_alerts"
        private var activeListener: WhatsAppNotificationListener? = null
        private var waIntents: CallIntents? = null
        private var dialerIntents: CallIntents? = null

        /** Re-read only active calls after a bind or dash reconnect. Never replay old messages. */
        internal fun restoreCalls() {
            val listener = activeListener ?: return
            if (!listener.applicationContext.appContainer.vehicleLink.feedsAllowed()) return
            val current = runCatching { listener.activeNotifications }.getOrNull() ?: return
            current.filter { it.notification.category == Notification.CATEGORY_CALL ||
                it.notification.extras.containsKey("android.callPerson") }
                .sortedBy { it.postTime }.forEach { listener.handleCall(it) }
        }

        // Real NotificationConstant values.
        private const val NotificationConstant_MSG = "msg"
        private const val NotificationConstant_CALL = "call"
        private const val NotificationConstant_TRANSPORT = "transport"

        private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
        private val lastPosted = HashMap<String, Long>()
        private var activeKey: String? = null
        private var dialerKey: String? = null
        private var waCallActions: Array<Notification.Action>? = null
        private var dialerActions: Array<Notification.Action>? = null
        @Volatile internal var waCallActive: Boolean = false
            private set

        internal fun clearCallActions() {
            activeKey = null
            dialerKey = null
            waIntents = null
            dialerIntents = null
            waCallActions = null
            dialerActions = null
            waCallActive = false
        }

        private fun isAnswer(title: CharSequence?): Boolean =
            listOf("answer", "accept", "उत्तर", "जवाब").any { title?.contains(it, ignoreCase = true) == true }

        internal fun dispatchCallAction(answer: Boolean): Boolean {
            val intents = if (waCallActive) waIntents else dialerIntents
            val callStyle = if (answer) intents?.answer else intents?.end
            if (callStyle != null && runCatching { callStyle.send() }.isSuccess) return true
            val actions = if (waCallActive) waCallActions else dialerActions
            val action = actions?.firstOrNull {
                if (answer) isAnswer(it.title)
                else listOf("decline", "reject", "hang up", "end call", "अस्वीकार").any { word ->
                    it.title?.contains(word, ignoreCase = true) == true
                }
            }?.actionIntent ?: return false
            return runCatching { action.send() }.isSuccess
        }

        /** True if the user granted this app notification-listener access. */
        fun hasAccess(context: Context): Boolean {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                ?: return false
            return flat.split(':').any {
                ComponentName.unflattenFromString(it)?.packageName == context.packageName
            }
        }
    }
}
