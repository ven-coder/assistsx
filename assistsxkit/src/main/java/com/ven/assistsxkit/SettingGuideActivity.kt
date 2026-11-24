package com.ven.assistsxkit

import android.graphics.Color
import android.os.Bundle
import android.os.Build
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.blankj.utilcode.util.BarUtils
import com.ven.assists.utils.CoroutineWrapper
import com.ven.assistsxkit.databinding.SettingGuideBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class SettingGuideActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BarUtils.setStatusBarColor(this, Color.TRANSPARENT)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.navigationBarColor = Color.BLACK
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false
        CoroutineWrapper.launch {
            delay(500)
            withContext(Dispatchers.Main) {
                SettingGuideBinding.inflate(layoutInflater).apply {
                    ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
                        val types = WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()
                        val rootInsets = ViewCompat.getRootWindowInsets(root)
                        val navigationBottom = maxOf(
                            insets.getInsets(types).bottom,
                            rootInsets?.getInsets(types)?.bottom ?: 0,
                        )
                        guideNavigationBar.layoutParams = guideNavigationBar.layoutParams.apply {
                            height = navigationBottom
                        }
                        insets
                    }
                    setContentView(root)
                    ViewCompat.requestApplyInsets(root)
                    root.setOnClickListener { finish() }
                    ivClose.setOnClickListener {
                        finish()
                    }
                }
            }
        }
    }
}
