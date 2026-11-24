package com.ven.assistsxkit

import android.graphics.drawable.PictureDrawable
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.toColorInt
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.blankj.utilcode.util.ActivityUtils
import com.blankj.utilcode.util.BarUtils
import com.blankj.utilcode.util.GsonUtils
import com.blankj.utilcode.util.LogUtils
import com.blankj.utilcode.util.ToastUtils
import com.ven.assistsxkit.R
import com.ven.assistsxkit.model.Plugin
import com.ven.assistsxkit.model.createDefaultRemotePlugin
import com.ven.assistsxkit.model.withRemoteDefaults
import com.ven.assists.utils.CoroutineWrapper
import com.ven.assists.utils.runMain
import com.ven.assistsxkit.common.GlideApp
import com.ven.assistsxkit.databinding.ActivityScanBinding
import com.ven.assistsxkit.databinding.ItemPluginBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import android.content.Intent
import com.blankj.utilcode.util.KeyboardUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

class ScanActivity : AppCompatActivity() {
    private var scanJob: Job? = null
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(SOCKET_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout(HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }
    private val viewBind by lazy {
        ActivityScanBinding.inflate(layoutInflater).apply {

        }
    }
    private val scanResults = mutableListOf<ScanResult>()
    private var adapter: ScanAdapter? = null

    data class ScanResult(
        val url: String,
        val plugin: Plugin
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BarUtils.setStatusBarColor(this, "#23252A".toColorInt(), true)
        BarUtils.setStatusBarLightMode(this, false)

        setContentView(viewBind.root)

        // 使用自定义Toolbar替换ActionBar
        setSupportActionBar(viewBind.toolbar)
        // 设置标题
        viewBind.toolbar.title = getString(R.string.open_dynamic_scanactivity_0)
        // 设置返回按钮图标
        viewBind.toolbar.setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
        // 设置返回按钮颜色为colorPrimary
        viewBind.toolbar.navigationIcon?.setTint(resources.getColor(R.color.colorPrimary, theme))
        // 设置菜单项文字颜色
        viewBind.toolbar.setTitleTextColor(resources.getColor(R.color.colorPrimary, theme))
        viewBind.toolbar.setSubtitleTextColor(resources.getColor(R.color.colorPrimary, theme))
        // 设置返回按钮点击事件
        viewBind.toolbar.setNavigationOnClickListener {
            // 返回
            finish()
        }

        // 初始化列表
        adapter = ScanAdapter(scanResults)
        viewBind.recyclerView.apply {
            layoutManager = LinearLayoutManager(this@ScanActivity)
            adapter = this@ScanActivity.adapter
        }

        // 设置扫描按钮点击事件
        viewBind.btnScan.setOnClickListener {
            KeyboardUtils.hideSoftInput(this)
            startScan()
        }

        // 启动时自动扫描
        startScan()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        // 不显示菜单，因为扫描按钮已经移到端口输入框旁边
        return false
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            android.R.id.home -> {
                // 处理返回按钮点击
                finish()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onPrepareOptionsMenu(menu: Menu?): Boolean {
        return super.onPrepareOptionsMenu(menu)
    }

    companion object {
        private const val MENU_REFRESH = 1
        private const val SOCKET_TIMEOUT_MS = 300
        private const val HTTP_TIMEOUT_MS = 600L
        private const val SCAN_WORKER_COUNT = 50
        private val REMOTE_CONFIG_FILES = listOf(
            "assistsx_plugin_config.json",
            "plugin.json",
            "config.json"
        )
    }

    private fun startScan() {
        // 取消之前的扫描
        scanJob?.cancel()

        // 获取端口号
        val portText = viewBind.etPort.text.toString()
        if (portText.isEmpty()) {
            ToastUtils.showShort(getString(R.string.open_dynamic_scanactivity_1))
            return
        }

        val port = portText.toIntOrNull()
        if (port == null || port <= 0 || port > 65535) {
            ToastUtils.showShort(getString(R.string.open_dynamic_scanactivity_2))
            return
        }

        // 清空结果
        scanResults.clear()
        adapter?.notifyDataSetChanged()

        // 显示空视图
        updateEmptyView()

        // 显示进度条
        viewBind.layoutProgress.isVisible = true
        viewBind.progressBar.progress = 0
        viewBind.progressBar.max = 100  // 修改为100以便于百分比显示

        // 设置toolbar标题为扫描中
        viewBind.toolbar.title = getString(R.string.open_dynamic_scanactivity_3)

        scanJob = CoroutineWrapper.launch {

//            runCatching {
//                val url = "http://192.168.10.236:5173"
//
//                val request = Request.Builder().url("$url/assistsx_plugin_config.json")
//                    .get()
//                    .build()
//                val httpClient = OkHttpClient.Builder()
////                    .callTimeout(1000, TimeUnit.MILLISECONDS)
////                    .readTimeout(1000, TimeUnit.MILLISECONDS)
////                    .writeTimeout(1000, TimeUnit.MILLISECONDS)
//                    .build()
//                val response = httpClient.newCall(request).execute()
//
//                if (response.isSuccessful) {
//                    response.body?.string()?.let { jsonString ->
//                        val config = GsonUtils.fromJson(jsonString, Plugin::class.java)
//                        config.path = url
//                        runMain {
//                            scanResults.add(ScanResult(url, config))
//                            adapter?.notifyItemInserted(scanResults.size - 1)
//                            updateEmptyView()
//                        }
//                    }
//                }
//            }.onFailure { LogUtils.e(it) }


            runCatching {
                val subnet = getSubnetAddress()
                val totalIps = 254
                val scannedCount = AtomicInteger(0)

                // 使用固定数量协程并发扫描 IP
                coroutineScope {
                    repeat(SCAN_WORKER_COUNT) { offset ->
                        launch {
                            var i = offset + 1
                            while (i <= totalIps && isActive) {
                                val ip = "$subnet.$i"
                                val scanResult = scanHost(ip = ip, port = port)
                                if (scanResult != null) {
                                    runMain {
                                        val exists = scanResults.any { it.url == scanResult.url }
                                        if (!exists) {
                                            scanResults.add(scanResult)
                                            adapter?.notifyItemInserted(scanResults.size - 1)
                                            updateEmptyView()
                                        }
                                    }
                                }

                                // 更新进度
                                val done = scannedCount.incrementAndGet()
                                val percentage = ((done.toFloat() / totalIps) * 100).toInt()
                                runMain {
                                    viewBind.progressBar.progress = percentage
                                    viewBind.tvProgress.text = "正在扫描: ${percentage}% (已发现${scanResults.size}个插件)"
                                }

                                // 递增到下一个待扫描 IP
                                i += SCAN_WORKER_COUNT
                            }
                        }
                    }
                }

            }.onFailure {
                if (it !is CancellationException) {
                    LogUtils.e("扫描失败", it)
                    ToastUtils.showShort("扫描失败：${it.message}")
                }
            }
            runMain {
                // 扫描结束，恢复标题和隐藏进度条
                viewBind.toolbar.title = getString(R.string.open_dynamic_scanactivity_4)
                viewBind.layoutProgress.isVisible = false
            }
        }
    }

    private suspend fun scanHost(ip: String, port: Int): ScanResult? {
        if (!isPortOpen(ip, port)) {
            return null
        }
        val baseUrl = "http://$ip:$port"
        val plugin = fetchRemotePlugin(baseUrl) ?: createDefaultRemotePlugin(baseUrl)
        return ScanResult(
            url = baseUrl,
            plugin = plugin
        )
    }

    private suspend fun fetchRemotePlugin(baseUrl: String): Plugin? = coroutineScope {
        val tasks = REMOTE_CONFIG_FILES.map { fileName ->
            async {
                fetchPluginFromConfig(baseUrl = baseUrl, fileName = fileName)
            }
        }
        tasks.awaitAll().firstOrNull { it != null }
    }

    private fun fetchPluginFromConfig(baseUrl: String, fileName: String): Plugin? {
        return runCatching {
            val request = Request.Builder()
                .url("$baseUrl/$fileName")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return null
                }
                val jsonString = response.body?.string().orEmpty()
                if (jsonString.isBlank()) {
                    return null
                }
                GsonUtils.fromJson(jsonString, Plugin::class.java)
                    ?.withRemoteDefaults(baseUrl)
            }
        }.getOrNull()
    }

    private fun isPortOpen(ip: String, port: Int): Boolean {
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), SOCKET_TIMEOUT_MS)
            }
            true
        }.getOrElse { false }
    }

    private fun updateEmptyView() {
        viewBind.tvEmpty.isVisible = scanResults.isEmpty()
        viewBind.recyclerView.isVisible = scanResults.isNotEmpty()
        CoroutineWrapper.launch {
            val address = getSubnetAddress()
            runMain {
                if (viewBind.tvEmpty.isVisible) {
                    viewBind.tvEmpty.text = "未发现插件\n\n局域IP：$address\n请检查手机与插件\n是否在相同局域IP以及端口是否一致"
                }
            }
        }
    }

    private fun getSubnetAddress(): String {
        val wifiManager = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        val ipAddress = wifiManager.connectionInfo.ipAddress
        return String.format(
            "%d.%d.%d",
            ipAddress and 0xff,
            ipAddress shr 8 and 0xff,
            ipAddress shr 16 and 0xff
        )
    }

    inner class ScanAdapter(private val items: List<ScanResult>) :
        RecyclerView.Adapter<ScanAdapter.ViewHolder>() {

        inner class ViewHolder(val view: ItemPluginBinding) : RecyclerView.ViewHolder(view.root) {
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemPluginBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.view.txtName.text = item.plugin.name
            holder.view.txtVersion.text = "v${item.plugin.versionName.ifEmpty { item.plugin.version }}"
            holder.view.txtDescription.text = item.plugin.description
            holder.view.txtDescription.isVisible = item.plugin.description.isNotEmpty()
            holder.view.btnAction.isVisible = false
            holder.view.btnAdd.isVisible = true
            // 设置点击事件显示详情对话框
            holder.itemView.setOnClickListener {
                showPluginDetailDialog(item)
            }

            holder.view.btnAdd.setOnClickListener {
                installScanResult(item)
            }

            if (item.url.endsWith(".svg")) {
                GlideApp.with(ActivityUtils.getTopActivity())
                    .`as`(PictureDrawable::class.java)
                    .load(item.url.toUri().buildUpon().appendPath(item.plugin.icon).build())
                    .placeholder(R.drawable.ic_baseline_extension_24)
                    .error(R.drawable.ic_baseline_extension_24)
                    .into(holder.view.imgIcon)

            } else {
                GlideApp.with(ActivityUtils.getTopActivity())
                    .load(item.url.toUri().buildUpon().appendPath(item.plugin.icon).build())
                    .placeholder(R.drawable.ic_baseline_extension_24)
                    .error(R.drawable.ic_baseline_extension_24)
                    .into(holder.view.imgIcon)

            }
        }

        override fun getItemCount() = items.size
    }

    // 安装扫描到的插件：返回结果给上层并结束当前页面
    private fun installScanResult(item: ScanResult) {
        // 生成唯一ID
        item.plugin.id = UUID.randomUUID().toString()
        // 设置插件路径为URL
        item.plugin.path = item.url
        // 创建插件对象并返回
        val intent = Intent()
        intent.putExtra("action", "install_plugin")
        intent.putExtra("plugin_data", GsonUtils.toJson(item.plugin))
        setResult(RESULT_OK, intent)
        finish()
    }

    // 显示插件详情对话框
    private fun showPluginDetailDialog(scanResult: ScanResult) {
        val plugin = scanResult.plugin
        val message = """
            名称：${plugin.name}
            版本：${plugin.versionName.ifEmpty { plugin.version }}
            描述：${plugin.description}
            包名：${plugin.packageName}
            URL：${scanResult.url}
        """.trimIndent()

        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.open_dynamic_scanactivity_5))
            .setMessage(message)
            .setPositiveButton(R.string.action_install) { _, _ ->
                installScanResult(scanResult)
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        scanJob?.cancel()
    }
} 