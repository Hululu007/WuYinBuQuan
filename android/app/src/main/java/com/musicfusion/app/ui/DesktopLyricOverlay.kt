package com.musicfusion.app.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Android 桌面悬浮歌词（静态骨架，未编译验证）：
 * WindowManager TYPE_APPLICATION_OVERLAY 悬浮窗（minSdk 26
 * 直用），普通 View 实现（Compose 进悬浮窗需自备
 * LifecycleOwner/SavedStateRegistry，骨架期不引入）：
 * 当前行大字 + 下一行弱化、半透明底、可拖动移位、点击穿透
 * 关闭（FLAG_NOT_FOCUSABLE；拖动靠触摸监听，单击不拦截
 * 下层应用操作的部分取舍见下）。
 *
 * 权限：SYSTEM_ALERT_WINDOW 特殊权限，manifest 已声明，
 * 运行时须跳系统设置授权（[requestPermissionIntent]），
 * [canShow] 为假时宿主先引导授权，不强行 addView 崩溃。
 * 数据由宿主喂入：播放状态变化时 [update] 当前/下一行文本
 * （逐字扫光骨架期整行显示，字级高亮待 Spannable 步）。
 * 生命周期：宿主开关控制 [show]/[hide]；进程被杀悬浮窗随
 * 进程消失（前台服务保活与通知栏控制待服务层接入步）。
 * 电视端不启用（无悬浮窗权限体系，环境模式大字歌词替代）。
 */
class DesktopLyricOverlay(private val context: Context) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var rootView: LinearLayout? = null
    private var currentLineView: TextView? = null
    private var nextLineView: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    val isShowing: Boolean get() = rootView != null

    fun canShow(): Boolean = Settings.canDrawOverlays(context)

    /** 跳系统「在其他应用上层显示」授权页（宿主 startActivity）。 */
    fun requestPermissionIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:" + context.packageName),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * 显示悬浮歌词；无权限返回 false 不崩溃，宿主提示去授权。
     * 重复调用幂等（已显示只更新文本）。
     */
    fun show(currentLine: String, nextLine: String): Boolean {
        if (!canShow()) return false
        if (rootView == null) {
            val density = context.resources.displayMetrics.density
            fun dp(value: Int): Int = (value * density).toInt()
            val current = TextView(context).apply {
                textSize = 20f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setShadowLayer(4f, 0f, 2f, Color.BLACK)
            }
            val next = TextView(context).apply {
                textSize = 14f
                setTextColor(Color.argb(200, 255, 255, 255))
                gravity = Gravity.CENTER
                setShadowLayer(3f, 0f, 1f, Color.BLACK)
            }
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(6), dp(20), dp(6))
                // fix56：信息岛/灵动岛式胶囊底（圆角半透明黑）
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(999).toFloat()
                    setColor(Color.argb(170, 0, 0, 0))
                }
                addView(current)
                addView(next)
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                // fix56：默认贴顶部信息岛区域（状态栏下方居中），
                // 避开状态栏图标/挖孔；仍可拖动移位
                y = statusBarHeight() + dp(4)
            }
            attachDrag(root, params)
            val added = runCatching {
                windowManager.addView(root, params)
            }.isSuccess
            if (!added) return false
            rootView = root
            currentLineView = current
            nextLineView = next
            layoutParams = params
        }
        update(currentLine, nextLine)
        return true
    }

    private fun statusBarHeight(): Int {
        val id = context.resources.getIdentifier(
            "status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id)
            else (24 * context.resources.displayMetrics.density).toInt()
    }

    /** 更新歌词文本（未显示时忽略，宿主开关状态为准）。 */
    fun update(currentLine: String, nextLine: String) {
        currentLineView?.text = currentLine
        nextLineView?.text = nextLine
        nextLineView?.visibility =
            if (nextLine.isBlank()) View.GONE else View.VISIBLE
    }

    fun hide() {
        val root = rootView ?: return
        runCatching { windowManager.removeView(root) }
        rootView = null
        currentLineView = null
        nextLineView = null
        layoutParams = null
    }

    /** 纵向拖动移位（横向全宽不拖）；小位移不拦截单击。 */
    private fun attachDrag(
        root: View,
        params: WindowManager.LayoutParams,
    ) {
        var downY = 0f
        var downX = 0f
        var startY = 0
        var startX = 0
        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    downX = event.rawX
                    startY = params.y
                    startX = params.x
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (event.rawY - downY).toInt()
                    val dx = (event.rawX - downX).toInt()
                    if (abs(dy) > 4 || abs(dx) > 4) {
                        params.y = (startY + dy).coerceAtLeast(0)
                        params.x = startX + dx
                        runCatching {
                            windowManager.updateViewLayout(root, params)
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }
}
