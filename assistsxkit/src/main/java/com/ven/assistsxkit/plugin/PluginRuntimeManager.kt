package com.ven.assistsxkit.plugin

import com.ven.assistsxkit.model.Plugin
import com.ven.assistsxkit.model.isRemote
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import java.util.UUID
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.blankj.utilcode.util.Utils
import com.ven.assistsxkit.R

/** Owns the single active plugin session across Activity, overlay, and MCP launchers. */
object PluginRuntimeManager {

    /** 宿主在新会话进入运行状态时接收通知。 */
    @Volatile var onPluginRunning: ((Plugin) -> Unit)? = null

    const val EXTRA_PLUGIN_SESSION_ID = "plugin_session_id"

    enum class Status { STARTING, RUNNING }
    enum class Mode { ACTIVITY, OVERLAY }

    data class Session(
        val id: String,
        val plugin: Plugin,
        val mode: Mode,
        val status: Status,
    )

    sealed interface Reservation {
        data class Acquired(val session: Session) : Reservation
        data class Existing(val session: Session) : Reservation
        data class Busy(val session: Session) : Reservation
    }

    sealed interface StopResult {
        data object Stopped : StopResult
        data object NotRunning : StopResult
        data class Mismatch(val session: Session) : StopResult
        data class Unavailable(val session: Session) : StopResult
    }

    @Volatile
    private var activeSession: Session? = null
    private var activityPresent = false
    private val floatingWebViews = mutableSetOf<Any>()
    private var activityOwner: Any? = null
    private var stopAction: (() -> Unit)? = null
    private val pluginListReadiness = mutableMapOf<String, CompletableDeferred<Boolean>>()

    @Synchronized
    fun reserve(plugin: Plugin): Reservation {
        val current = activeSession
        if (current != null) {
            return if (samePlugin(current.plugin, plugin)) {
                Reservation.Existing(current)
            } else {
                Reservation.Busy(current)
            }
        }
        val session = Session(
            id = UUID.randomUUID().toString(),
            plugin = plugin,
            mode = if (plugin.indexInOverlay == true || plugin.isShowOverlay) Mode.OVERLAY else Mode.ACTIVITY,
            status = Status.STARTING,
        )
        activeSession = session
        return Reservation.Acquired(session)
    }

    fun current(): Session? = activeSession

    @Synchronized
    fun attachActivity(owner: Any) {
        activityOwner = owner
        activityPresent = true
        updateNotification()
    }

    @Synchronized
    fun detachActivity(owner: Any, sessionId: String): Boolean {
        if (activityOwner !== owner || !isCurrent(sessionId)) return false
        activityOwner = null
        activityPresent = false
        stopAction = {
            stopActivitySession(sessionId)
        }
        updateNotification()
        return true
    }

    /** 停止插件及其所有浮窗；调用方须在主线程执行。 */
    @Synchronized
    fun stopActivitySession(sessionId: String) {
        if (!isCurrent(sessionId)) return
        val views = floatingWebViews.filterIsInstance<android.webkit.WebView>()
        if (com.ven.assistsxkit.overlays.OverlayWeb.isActive()) {
            com.ven.assistsxkit.overlays.OverlayWeb.clear()
        }
        com.ven.assists.window.AssistsWindowManager.removeAllWindow()
        views.forEach { it.destroy() }
        com.ven.assistsxkit.web.event.AssistsxWebEventBus.clearScope()
        com.ven.assistsxkit.server.PluginWebServerManager.stopServer()
        clear(sessionId)
    }

    @Synchronized
    fun floatingWebViewAttached(owner: Any) {
        if (activeSession != null) floatingWebViews.add(owner)
        updateNotification()
    }

    @Synchronized
    fun floatingWebViewDetached(owner: Any) {
        floatingWebViews.remove(owner)
        updateNotification()
    }

    @Synchronized
    fun hasFloatingWebViews(): Boolean = floatingWebViews.isNotEmpty()

    private fun updateNotification() {
        val context = Utils.getApp()
        val manager = context.getSystemService(NotificationManager::class.java)
        val session = activeSession
        if (session == null) { manager.cancel(48721); return }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel("plugin_runtime", context.getString(R.string.plugin_notification_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val notification = NotificationCompat.Builder(context, "plugin_runtime")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(session.plugin.name)
            .setContentText(context.getString(if (activityPresent || floatingWebViews.isNotEmpty()) R.string.plugin_notification_running else R.string.plugin_notification_waiting))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (launch != null) {
            notification.setContentIntent(PendingIntent.getActivity(context, 48721, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        }
        try { manager.notify(48721, notification.build()) } catch (_: SecurityException) { }
    }

    @Synchronized
    fun isCurrent(sessionId: String): Boolean = activeSession?.id == sessionId

    @Synchronized
    fun preparePluginListNavigation(sessionId: String): Deferred<Boolean> {
        return pluginListReadiness.getOrPut(sessionId) { CompletableDeferred() }
    }

    @Synchronized
    fun confirmPluginListVisible(sessionId: String) {
        if (activeSession?.id == sessionId) pluginListReadiness[sessionId]?.complete(true)
    }

    @Synchronized
    fun forgetPluginListNavigation(sessionId: String) {
        pluginListReadiness.remove(sessionId)
    }

    @Synchronized
    fun markRunning(sessionId: String) {
        val current = activeSession ?: return
        if (current.id == sessionId && current.status != Status.RUNNING) {
            activeSession = current.copy(status = Status.RUNNING)
            updateNotification()
            runCatching { onPluginRunning?.invoke(current.plugin) }
        }
    }

    /** Clears only the caller's session, so a delayed old-container callback cannot clear a new run. */
    @Synchronized
    fun clear(sessionId: String): Boolean {
        if (activeSession?.id != sessionId) return false
        activeSession = null
        activityPresent = false
        floatingWebViews.clear()
        activityOwner = null
        updateNotification()
        stopAction = null
        pluginListReadiness.remove(sessionId)?.complete(false)
        return true
    }

    @Synchronized
    fun bindStopAction(sessionId: String, action: () -> Unit) {
        if (activeSession?.id == sessionId) stopAction = action
    }

    @Synchronized
    fun stop(packageName: String): StopResult {
        val current = activeSession ?: return StopResult.NotRunning
        if (current.plugin.packageName != packageName) return StopResult.Mismatch(current)
        val action = stopAction ?: return StopResult.Unavailable(current)
        action()
        return StopResult.Stopped
    }

    fun samePlugin(first: Plugin, second: Plugin): Boolean {
        if (first.packageName.isNotBlank() && second.packageName.isNotBlank()) {
            return first.packageName == second.packageName
        }
        return first.id.isNotBlank() && first.id == second.id ||
            first.path == second.path && first.name == second.name
    }
}
