package com.ven.assistsxkit.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.blankj.utilcode.util.ActivityUtils
import com.blankj.utilcode.util.BarUtils
import com.blankj.utilcode.util.FragmentUtils
import com.ven.assists.window.AssistsWindowManager
import com.ven.assistsxkit.R
import com.ven.assistsxkit.XWebview
import com.ven.assistsxkit.databinding.FragmentContainerActivityBinding
import com.ven.assistsxkit.model.Plugin
import com.ven.assistsxkit.model.url
import com.ven.assistsxkit.plugin.PluginChromeController
import com.ven.assistsxkit.plugin.PluginErrorPageInteractor
import com.ven.assistsxkit.plugin.PluginRuntimeManager
import com.ven.assistsxkit.server.PluginWebServerManager
import com.ven.assistsxkit.web.event.AssistsxWebEventBus

open class IndexActivity : AppCompatActivity() {

    companion object {
        fun open(plugin: Plugin, sessionId: String? = null): Boolean {
            val id = sessionId ?: when (val reservation = PluginRuntimeManager.reserve(plugin)) {
                is PluginRuntimeManager.Reservation.Acquired -> reservation.session.id
                is PluginRuntimeManager.Reservation.Existing,
                is PluginRuntimeManager.Reservation.Busy -> return false
            }
            val activity = ActivityUtils.getTopActivity()
            return try {
                activity.startActivity(
                    Intent(activity, IndexActivity::class.java)
                        .putExtra("plugin", plugin)
                        .putExtra(EXTRA_PLUGIN_SESSION_ID, id),
                )
                true
            } catch (_: Exception) {
                PluginRuntimeManager.clear(id)
                false
            }
        }

        const val EXTRA_PLUGIN_SESSION_ID = "plugin_session_id"
    }

    val binding: FragmentContainerActivityBinding by lazy { FragmentContainerActivityBinding.inflate(layoutInflater) }

    /** 插件页悬浮操作条，供子类按需配置（如隐藏退出按钮） */
    protected lateinit var floatingActionBar: FloatingActionBar

    /** 错误页 Handler 实例（需为字段以保证 PluginErrorPageInteractor.unbind 引用相等） */
    private var errorPageHandler: PluginErrorPageInteractor.Handler? = null
    private var pluginSessionId: String? = null

    /** 进入页面时顶部 ActionBar 是否默认可见，子类可覆写为 false 以默认隐藏 */
    open val defaultActionBarVisible: Boolean = true

    /** 进入页面时悬浮操作按钮是否默认可见，子类可覆写为 false 以默认隐藏 */
    open val defaultFloatingButtonVisible: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val plugin = intent.getSerializableExtra("plugin") as? Plugin
        if (plugin == null) {
            finish()
            return
        }
        pluginSessionId = intent.getStringExtra(EXTRA_PLUGIN_SESSION_ID)?.takeIf { id ->
            PluginRuntimeManager.current()?.id == id
        } ?: when (val reservation = PluginRuntimeManager.reserve(plugin)) {
            is PluginRuntimeManager.Reservation.Acquired -> reservation.session.id
            is PluginRuntimeManager.Reservation.Existing,
            is PluginRuntimeManager.Reservation.Busy -> {
                finish()
                return
            }
        }
        setContentView(binding.root)
        BarUtils.setStatusBarColor(this, Color.TRANSPARENT)
        // 顶部由状态栏占位 View 控制，其余边缘按系统栏和键盘的实际尺寸避让。
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, 0, bars.right, maxOf(bars.bottom, keyboard.bottom))
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
        // 状态栏占位 View：资源高度取决于设备状态栏，按顶部占位为原生布局预留空间
        binding.statusBarPlaceholder.updateLayoutParams<ViewGroup.LayoutParams> {
            height = BarUtils.getStatusBarHeight()
        }
        setSupportActionBar(binding.toolbar)
        binding.toolbar.setTitleTextColor(resources.getColor(R.color.colorPrimary, theme))
        binding.toolbar.setSubtitleTextColor(resources.getColor(R.color.colorPrimary, theme))
        binding.toolbar.visibility = if (defaultActionBarVisible) View.VISIBLE else View.GONE
        FragmentUtils.add(supportFragmentManager, IndexFragment.get(plugin).apply {
            onReceivedTitle = {
                this@IndexActivity.binding.toolbar.title = it
            }
        }, binding.container.id)
        pluginSessionId?.let { sessionId ->
            PluginRuntimeManager.bindStopAction(sessionId) { closePluginAndFinish() }
            PluginRuntimeManager.attachActivity(this)
            PluginRuntimeManager.markRunning(sessionId)
        }

        floatingActionBar = FloatingActionBar(this).apply {
            onCloseClick = {
                MaterialAlertDialogBuilder(this@IndexActivity)
                    .setMessage(R.string.plugin_close_confirm_message)
                    .setNegativeButton(R.string.action_cancel, null)
                    .setPositiveButton(R.string.action_confirm) { _, _ ->
                        closePluginAndFinish()
                    }
                    .show()
            }
            onBackClick = {
                (FragmentUtils.findFragment(supportFragmentManager, IndexFragment::class.java) as? IndexFragment)
                    ?.binding?.webView?.goBack()
            }
            onForwardClick = {
                (FragmentUtils.findFragment(supportFragmentManager, IndexFragment::class.java) as? IndexFragment)
                    ?.binding?.webView?.goForward()
            }
            onRefreshClick = {
                (FragmentUtils.findFragment(supportFragmentManager, IndexFragment::class.java) as? IndexFragment)
                    ?.binding?.webView?.reload()
            }
            attachToActivity(this@IndexActivity)
        }
        floatingActionBar.visibility = if (defaultFloatingButtonVisible) View.VISIBLE else View.GONE

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
//                // 执行你的自定义逻辑
//                AssistsWindowManager.removeAllWindow()
//                PluginWebServerManager.stopServer()
//                finish()
                val fragment = FragmentUtils.findFragment(supportFragmentManager, IndexFragment::class.java)
                if (fragment is IndexFragment) {
                    fragment.binding.webView.apply {
                        if (canGoBack()) {
                            goBack()
                        } else {
                            closePluginAndFinish()
                        }
                    }
                }
            }
        })

        PluginChromeController.bind(this)

        // 注册错误页交互：错误页 JS 触发「重试/关闭」时由本容器处理
        errorPageHandler = object : PluginErrorPageInteractor.Handler {
            override fun onErrorRetry(url: String?) {
                runOnUiThread {
                    if (errorPageHandler == null) return@runOnUiThread
                    val webView = findIndexWebView()
                    val target = url?.takeIf { it.isNotBlank() }
                    if (webView == null) return@runOnUiThread
                    if (target == null && webView is XWebview) {
                        webView.retryFailedUrl()
                    } else {
                        webView.loadUrl(target ?: pluginUrl())
                    }
                }
            }

            override fun onErrorClose() {
                runOnUiThread { closePluginAndFinish() }
            }
        }.also { PluginErrorPageInteractor.bind(it) }
    }

    /** 当前插件 URL（用于错误页重试兜底） */
    private fun pluginUrl(): String {
        return (intent.getSerializableExtra("plugin") as? Plugin)?.url() ?: ""
    }

    override fun onDestroy() {
        errorPageHandler?.let { PluginErrorPageInteractor.unbind(it) }
        errorPageHandler = null
        PluginChromeController.unbind(this)
        pluginSessionId?.let { sessionId ->
            if (PluginRuntimeManager.isCurrent(sessionId)) {
                val detached = PluginRuntimeManager.detachActivity(this, sessionId)
                if (detached && !PluginRuntimeManager.hasFloatingWebViews()) {
                    AssistsxWebEventBus.clearScope()
                    PluginWebServerManager.stopServer()
                }
            }
        }
        super.onDestroy()
    }

    /** 控制插件页顶部状态栏占位 View 显隐（由 JS Bridge 拦截器派发） */
    internal fun setStatusBarPlaceholderVisible(visible: Boolean) {
        binding.statusBarPlaceholder.isVisible = visible
    }

    /** 设置插件页顶部状态栏占位 View 背景色（由 JS Bridge 拦截器派发） */
    internal fun setStatusBarPlaceholderColor(color: Int) {
        binding.statusBarPlaceholder.setBackgroundColor(color)
    }

    /** 获取当前 IndexFragment 内的 WebView（供 Chrome 控制器调用） */
    private fun findIndexWebView(): WebView? {
        val fragment = FragmentUtils.findFragment(supportFragmentManager, IndexFragment::class.java)
        return (fragment as? IndexFragment)?.binding?.webView
    }

    /** 设置顶部 ActionBar 标题栏显隐（由 JS Bridge 拦截器派发） */
    internal fun setChromeActionBarVisible(visible: Boolean) {
        binding.toolbar.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** 设置悬浮操作按钮显隐（由 JS Bridge 拦截器派发） */
    internal fun setChromeFloatingButtonVisible(visible: Boolean) {
        floatingActionBar.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** 插件 WebView 后退（由 JS Bridge 拦截器派发） */
    internal fun chromeWebViewGoBack() {
        findIndexWebView()?.goBack()
    }

    /** 插件 WebView 前进（由 JS Bridge 拦截器派发） */
    internal fun chromeWebViewGoForward() {
        findIndexWebView()?.goForward()
    }

    /** 插件 WebView 刷新（由 JS Bridge 拦截器派发） */
    internal fun chromeWebViewReload() {
        findIndexWebView()?.reload()
    }

    /** 退出当前插件（由 JS Bridge 拦截器派发，无确认框） */
    internal fun chromeExitPlugin() {
        closePluginAndFinish()
    }

    /** 关闭插件页面并清理悬浮窗、事件总线客户端与本地服务 */
    internal fun closePluginAndFinish() {
        val sessionId = pluginSessionId ?: return
        if (!PluginRuntimeManager.isCurrent(sessionId)) return
        if (isTaskRoot) {
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                it.action = null
                startActivity(it)
            }
        }
        finish()
        PluginRuntimeManager.stopActivitySession(sessionId)
    }

}
