package com.linlang.vli

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 单 Activity + 原生 View，三个页面（登录/首页/买短剧）与 iOS 版一一对应。
 * 网络请求全部在后台线程阻塞执行，结果切回主线程刷新界面，不用协程依赖。
 */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var device: DeviceProfile
    private val api = ApiClient()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    // 全局状态（对应 iOS AppViewModel）
    @Volatile private var session: SessionInfo? = null
    @Volatile private var growth: GrowthInfo? = null
    @Volatile private var balance: BalanceInfo? = null
    private var lastRun: BuyRunSummary? = null
    private var isWorking = false
    private var statusMessage: String? = null
    private var errorMessage: String? = null

    // 登录流程状态
    @Volatile private var isPolling = false
    private var authURL: String? = null
    private var authDeadlineMillis: Long = 0
    private var pollingText = ""
    private var debugStatusText = ""
    private var photoSaveMessage: String? = null
    private var qrBitmap: Bitmap? = null
    private var countdownRunning = false

    // 购买状态（对应 iOS BuyViewModel）
    private var selectedDramaIndex = 0
    private var fromSet = 11
    private var toSet = 999
    private var intervalMs = 1800
    private var maxSpendDiamonds = 120
    @Volatile private var previewEpisodes: List<Episode> = emptyList()
    private var previewBalance: Int? = null
    private var previewGrowthPerEpisode: Int? = null
    private var previewMessage: String? = null
    private var hasPreview = false
    @Volatile private var isPreviewing = false
    @Volatile private var isBuying = false
    @Volatile private var stopRequested = false
    private var processedCount = 0
    private var totalCount = 0
    private val logs = mutableListOf<String>()

    private val selectedDrama: Drama get() = Drama.all[selectedDramaIndex]
    private val estimatedCostDiamonds: Int get() = previewEpisodes.size
    private val estimatedGrowth: Int?
        get() = previewGrowthPerEpisode?.let { previewEpisodes.size * it }

    // 根布局与底部导航
    private lateinit var contentFrame: FrameLayout
    private lateinit var bottomNav: LinearLayout
    private lateinit var navHomeButton: TextView
    private lateinit var navBuyButton: TextView
    private var currentTab = 0

    private var loginScreen: View? = null
    private var homeScreen: View? = null
    private var buyScreen: View? = null

    // 登录页控件
    private var loginGenerateButton: Button? = null
    private var loginPollingBox: LinearLayout? = null
    private var pollingTextView: TextView? = null
    private var countdownTextView: TextView? = null
    private var reopenButton: Button? = null
    private var qrBox: LinearLayout? = null
    private var qrImageView: ImageView? = null
    private var photoSaveTextView: TextView? = null
    private var loginErrorTextView: TextView? = null
    private var debugTextView: TextView? = null

    // 首页控件
    private var avatarImageView: ImageView? = null
    private var avatarLoadedForURL: String? = null
    private var nicknameTextView: TextView? = null
    private var membershipTextView: TextView? = null
    private var homeSpinner: ProgressBar? = null
    private var monthDataBox: LinearLayout? = null
    private var monthEmptyTextView: TextView? = null
    private var monthValueTextView: TextView? = null
    private var monthStateTextView: TextView? = null
    private var monthProgressBar: ProgressBar? = null
    private var monthLimitTextView: TextView? = null
    private var totalScoreValueView: TextView? = null
    private var levelValueView: TextView? = null
    private var balanceValueView: TextView? = null
    private var perEpisodeValueView: TextView? = null
    private var lastRunCard: LinearLayout? = null
    private val lastRunValueViews = mutableMapOf<String, TextView>()
    private var lastRunGrowthRow: LinearLayout? = null
    private var homeRefreshButton: Button? = null
    private var homeStatusTextView: TextView? = null
    private var homeErrorTextView: TextView? = null

    // 买短剧页控件
    private val dramaButtons = mutableListOf<Button>()
    private var dramaNoteTextView: TextView? = null
    private var fromSetInput: EditText? = null
    private var toSetInput: EditText? = null
    private var maxSpendInput: EditText? = null
    private var intervalLabelTextView: TextView? = null
    private var intervalSeekBar: SeekBar? = null
    private val buyInputViews = mutableListOf<View>()
    private var previewButton: Button? = null
    private var previewMessageTextView: TextView? = null
    private var previewRowsBox: LinearLayout? = null
    private var previewCountValueView: TextView? = null
    private var previewCostValueView: TextView? = null
    private var previewGrowthValueView: TextView? = null
    private var previewBalanceValueView: TextView? = null
    private var balanceWarningTextView: TextView? = null
    private var startBuyButton: Button? = null
    private var startHintTextView: TextView? = null
    private var buyProgressBox: LinearLayout? = null
    private var buyProgressBar: ProgressBar? = null
    private var buyProgressTextView: TextView? = null
    private var stopBuyButton: Button? = null
    private var logCard: LinearLayout? = null
    private var logScrollView: ScrollView? = null
    private var logTextView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        device = store.loadOrCreateDevice()
        session = store.loadSession()
        lastRun = store.loadLastRun()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.page_background))
        }
        contentFrame = FrameLayout(this)
        root.addView(
            contentFrame,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        val divider = View(this).apply { setBackgroundColor(color(R.color.border)) }
        root.addView(
            divider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        )
        bottomNav = buildBottomNav()
        root.addView(
            bottomNav,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        setContentView(root)

        if (session == null) {
            showLogin()
        } else {
            showTab(0)
            // 启动时续期一次并拉首页数据（与 iOS 版 launch 一致）。
            executor.execute {
                refreshSessionBlocking(showMessage = false)
                loadHomeDataBlocking()
            }
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            isPolling = false
            stopRequested = true
        }
        super.onDestroy()
    }

    // MARK: - 通用小工具

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
        ).toInt()

    private fun color(resId: Int): Int = getColor(resId)

    private fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    private fun errorText(e: Exception): String = e.message ?: "未知错误"

    private fun matchWrap(topMarginDp: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(topMarginDp) }

    private fun wrapWrap(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun roundedBackground(
        fillColorRes: Int,
        radiusDp: Int,
        strokeColorRes: Int? = null
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color(fillColorRes))
        if (strokeColorRes != null) setStroke(dp(1), color(strokeColorRes))
    }

    private fun label(
        text: String,
        sizeSp: Float = 15f,
        colorRes: Int = R.color.text_primary,
        bold: Boolean = false
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color(colorRes))
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setLineSpacing(0f, 1.15f)
    }

    private fun sectionTitle(text: String): TextView =
        label(text, 13f, R.color.text_secondary, bold = true).apply {
            setPadding(dp(4), 0, 0, dp(8))
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBackground(R.color.card_background, 16, R.color.border)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun filledButton(text: String): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 16f
        setTextColor(color(R.color.on_accent))
        background = RippleDrawable(
            ColorStateList.valueOf(0x33FFFFFF),
            roundedBackground(R.color.accent, 12),
            null
        )
        minHeight = dp(52)
        stateListAnimator = null
    }

    private fun outlineButton(
        text: String,
        textColorRes: Int = R.color.accent
    ): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 16f
        setTextColor(color(textColorRes))
        background = RippleDrawable(
            ColorStateList.valueOf(0x1A4F46E5),
            roundedBackground(R.color.card_background, 12, R.color.border),
            null
        )
        minHeight = dp(52)
        stateListAnimator = null
    }

    /** 一行「名称 … 值」，返回整行和值控件。 */
    private fun labeledRow(name: String): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
        }
        row.addView(label(name, 15f, R.color.text_secondary), wrapWrap())
        val value = label("—", 15f, R.color.text_primary).apply {
            gravity = Gravity.END
        }
        row.addView(
            value,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        return row to value
    }

    private fun byLinlang(): TextView =
        label("By 琳琅", 12f, R.color.text_tertiary).apply {
            gravity = Gravity.CENTER
        }

    private fun pageScroll(content: LinearLayout): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        setBackgroundColor(color(R.color.page_background))
        addView(
            content,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun pageContent(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(20), dp(20), dp(28))
    }

    private fun pageTitle(text: String): TextView =
        label(text, 24f, R.color.text_primary, bold = true)

    private fun buildBottomNav(): LinearLayout {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(color(R.color.nav_background))
        }
        fun navItem(text: String, tab: Int): TextView = TextView(this).apply {
            this.text = text
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(16))
            isClickable = true
            isFocusable = true
            setOnClickListener { showTab(tab) }
        }
        navHomeButton = navItem("首页", 0)
        navBuyButton = navItem("买短剧", 1)
        nav.addView(
            navHomeButton,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        nav.addView(
            navBuyButton,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        return nav
    }

    private fun refreshBottomNav() {
        fun style(view: TextView, selected: Boolean) {
            view.setTextColor(
                color(if (selected) R.color.accent else R.color.text_secondary)
            )
            view.setTypeface(view.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
        style(navHomeButton, currentTab == 0)
        style(navBuyButton, currentTab == 1)
    }

    private fun showLogin() {
        bottomNav.visibility = View.GONE
        if (loginScreen == null) loginScreen = buildLoginScreen()
        contentFrame.removeAllViews()
        contentFrame.addView(loginScreen)
        refreshLoginUI()
    }

    private fun showTab(tab: Int) {
        currentTab = tab
        bottomNav.visibility = View.VISIBLE
        refreshBottomNav()
        val screen = if (tab == 0) {
            if (homeScreen == null) homeScreen = buildHomeScreen()
            homeScreen
        } else {
            if (buyScreen == null) buyScreen = buildBuyScreen()
            buyScreen
        }
        contentFrame.removeAllViews()
        contentFrame.addView(screen)
        if (tab == 0) {
            refreshHomeUI()
        } else {
            refreshBuyUI()
            // 进买短剧页时若还没有预览，自动预览一次（与 iOS 版一致）。
            if (!hasPreview && !isPreviewing && !isBuying && session != null) {
                previewAsync()
            }
        }
    }

    // MARK: - 登录页

    private fun buildLoginScreen(): View {
        val content = pageContent()
        content.addView(pageTitle("V力小助手"), matchWrap())
        content.addView(
            label("登录腾讯视频账号", 20f, R.color.text_primary, bold = true),
            matchWrap(24)
        )
        content.addView(
            label(
                "点下面的按钮生成授权链接，在打开的页面里用你自己的账号确认登录。" +
                    "确认后会自动回到这里，不需要扫码。登录状态只保存在这台手机里（加密存储）。",
                14f, R.color.text_secondary
            ),
            matchWrap(8)
        )

        loginGenerateButton = filledButton("生成授权链接并登录").apply {
            setOnClickListener { startLogin() }
        }
        content.addView(loginGenerateButton, matchWrap(24))

        // 轮询中状态
        loginPollingBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val pollingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        pollingRow.addView(
            ProgressBar(this),
            LinearLayout.LayoutParams(dp(24), dp(24))
        )
        pollingTextView = label("等待确认中…", 14f, R.color.text_primary).apply {
            setPadding(dp(10), 0, 0, 0)
        }
        pollingRow.addView(
            pollingTextView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        loginPollingBox?.addView(pollingRow, matchWrap())
        countdownTextView = label("", 12f, R.color.text_secondary)
        loginPollingBox?.addView(countdownTextView, matchWrap(8))
        reopenButton = outlineButton("重新打开确认页面").apply {
            setOnClickListener { openAuthPage() }
        }
        loginPollingBox?.addView(reopenButton, matchWrap(16))
        val cancelButton = outlineButton("取消登录", R.color.destructive).apply {
            setOnClickListener { cancelLogin() }
        }
        loginPollingBox?.addView(cancelButton, matchWrap(12))
        content.addView(loginPollingBox, matchWrap(24))

        // 备用方式：二维码
        qrBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        qrBox?.addView(label("备用方式：二维码", 17f, R.color.text_primary, bold = true), matchWrap())
        qrBox?.addView(
            label(
                "如果确认页面打不开，可以把二维码存到相册，用另一台设备扫码确认。",
                12f, R.color.text_secondary
            ),
            matchWrap(6)
        )
        qrImageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val qrParams = LinearLayout.LayoutParams(dp(220), dp(220)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(12)
        }
        qrBox?.addView(qrImageView, qrParams)
        val saveButton = outlineButton("保存二维码到相册").apply {
            setOnClickListener { saveQRToGallery() }
        }
        qrBox?.addView(saveButton, matchWrap(12))
        photoSaveTextView = label("", 12f, R.color.text_secondary)
        qrBox?.addView(photoSaveTextView, matchWrap(8))
        content.addView(qrBox, matchWrap(28))

        loginErrorTextView = label("", 14f, R.color.destructive)
        content.addView(loginErrorTextView, matchWrap(20))
        debugTextView = label("", 12f, R.color.text_secondary).apply {
            typeface = Typeface.MONOSPACE
        }
        content.addView(debugTextView, matchWrap(8))
        content.addView(byLinlang(), matchWrap(24))

        return pageScroll(content)
    }

    private fun refreshLoginUI() {
        loginGenerateButton?.visibility = if (isPolling) View.GONE else View.VISIBLE
        loginPollingBox?.visibility = if (isPolling) View.VISIBLE else View.GONE
        pollingTextView?.text = pollingText.ifEmpty { "等待确认中…" }
        reopenButton?.visibility = if (authURL != null) View.VISIBLE else View.GONE
        qrBox?.visibility = if (authURL != null && qrBitmap != null) View.VISIBLE else View.GONE
        qrBitmap?.let { qrImageView?.setImageBitmap(it) }
        photoSaveTextView?.text = photoSaveMessage ?: ""
        photoSaveTextView?.visibility =
            if (photoSaveMessage.isNullOrEmpty()) View.GONE else View.VISIBLE
        loginErrorTextView?.text = errorMessage ?: ""
        loginErrorTextView?.visibility =
            if (errorMessage.isNullOrEmpty()) View.GONE else View.VISIBLE
        debugTextView?.text = debugStatusText
        debugTextView?.visibility =
            if (debugStatusText.isEmpty()) View.GONE else View.VISIBLE
        updateCountdown()
        if (isPolling && !countdownRunning) {
            countdownRunning = true
            mainHandler.postDelayed(object : Runnable {
                override fun run() {
                    if (!isPolling) {
                        countdownRunning = false
                        return
                    }
                    updateCountdown()
                    mainHandler.postDelayed(this, 1000)
                }
            }, 1000)
        }
    }

    private fun updateCountdown() {
        val view = countdownTextView ?: return
        if (authDeadlineMillis <= 0) {
            view.visibility = View.GONE
            return
        }
        val remaining = maxOf(0, (authDeadlineMillis - System.currentTimeMillis()) / 1000)
        view.text = "授权链接剩余有效时间：${remaining / 60} 分 ${remaining % 60} 秒"
        view.visibility = View.VISIBLE
    }

    private fun startLogin() {
        if (isPolling) return
        errorMessage = null
        photoSaveMessage = null
        pollingText = "正在生成授权链接…"
        debugStatusText = ""
        isPolling = true
        refreshLoginUI()
        Thread {
            try {
                val ticket = api.generateQRCode(device)
                if (!isPolling) return@Thread
                ui {
                    authURL = ticket.authURL
                    authDeadlineMillis = ticket.deadlineMillis
                    pollingText = "请在打开的页面里确认登录，确认后这里会自动完成"
                    qrBitmap = makeQRBitmap(ticket.authURL)
                    refreshLoginUI()
                    openAuthPage()
                }
                pollUntilConfirmed(ticket)
            } catch (e: Exception) {
                if (isPolling) {
                    isPolling = false
                    ui {
                        errorMessage = "生成授权链接失败：${errorText(e)}"
                        pollingText = ""
                        refreshLoginUI()
                    }
                }
            }
        }.start()
    }

    private fun cancelLogin() {
        isPolling = false
        authURL = null
        authDeadlineMillis = 0
        pollingText = ""
        debugStatusText = ""
        qrBitmap = null
        if (loginScreen != null) refreshLoginUI()
    }

    private fun pollUntilConfirmed(ticket: ApiClient.QRCodeTicket) {
        var initialStatus: String? = null
        var lastLoginAttemptAt = 0L
        while (isPolling) {
            if (System.currentTimeMillis() >= ticket.deadlineMillis) {
                isPolling = false
                ui {
                    pollingText = "授权链接已过期，请重新生成"
                    debugStatusText = "状态：已过期"
                    refreshLoginUI()
                }
                return
            }
            try {
                val status = api.qrCodeStatus(ticket.qrCodeID, device)
                if (!isPolling) return
                ui {
                    debugStatusText = "状态码：$status"
                    refreshLoginUI()
                }
                if (initialStatus == null) initialStatus = status
                val lowered = status.lowercase()
                val looksConfirmed = lowered.contains("confirm") ||
                    lowered.contains("success") ||
                    lowered.contains("logged") ||
                    lowered == "ok"
                val changed = initialStatus != null && status != initialStatus
                if (looksConfirmed || changed) {
                    // 状态一变化就尝试换取登录；若只是中间状态导致失败，
                    // 隔几秒再试，直到过期为止。
                    val now = System.currentTimeMillis()
                    val shouldAttempt = lastLoginAttemptAt == 0L ||
                        now - lastLoginAttemptAt >= 6000
                    if (shouldAttempt) {
                        lastLoginAttemptAt = now
                        ui {
                            pollingText = "已检测到确认，正在完成登录…"
                            refreshLoginUI()
                        }
                        try {
                            val info = api.login(ticket.qrCodeID, device)
                            if (!isPolling) return
                            store.saveSession(info)
                            ui {
                                session = info
                                isPolling = false
                                authURL = null
                                authDeadlineMillis = 0
                                pollingText = ""
                                qrBitmap = null
                                statusMessage = "登录成功"
                                errorMessage = null
                                showTab(0)
                            }
                            executor.execute { loadHomeDataBlocking() }
                            return
                        } catch (e: Exception) {
                            ui {
                                pollingText = "等待确认中…（刚才尝试登录未成功，会自动重试）"
                                debugStatusText =
                                    "状态码：$status；登录尝试：${errorText(e)}"
                                refreshLoginUI()
                            }
                        }
                    }
                } else {
                    ui {
                        pollingText = "等待确认中…"
                        refreshLoginUI()
                    }
                }
            } catch (e: Exception) {
                if (!isPolling) return
                ui {
                    debugStatusText = "查询状态失败：${errorText(e)}"
                    pollingText = "等待确认中…（网络不稳，正在重试）"
                    refreshLoginUI()
                }
            }
            try {
                Thread.sleep(2000)
            } catch (e: InterruptedException) {
                return
            }
        }
    }

    private fun openAuthPage() {
        val url = authURL ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            errorMessage = "没有找到可打开确认页面的浏览器，请用下面的二维码备用方式"
            refreshLoginUI()
        }
    }

    private fun makeQRBitmap(text: String): Bitmap? {
        return try {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 2
            )
            val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 660, 660, hints)
            val pixels = IntArray(matrix.width * matrix.height)
            for (y in 0 until matrix.height) {
                for (x in 0 until matrix.width) {
                    pixels[y * matrix.width + x] =
                        if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
                .apply { setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height) }
        } catch (e: Exception) {
            null
        }
    }

    private fun saveQRToGallery() {
        val bitmap = qrBitmap ?: return
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_SAVE_QR
            )
            return
        }
        Thread {
            val success = try {
                if (Build.VERSION.SDK_INT >= 29) saveQRViaMediaStore(bitmap)
                else saveQRLegacy(bitmap)
            } catch (e: Exception) {
                false
            }
            ui {
                photoSaveMessage = if (success) {
                    "二维码已存入相册，可用另一台设备扫码确认"
                } else {
                    "存入相册失败，请重试"
                }
                refreshLoginUI()
            }
        }.start()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_SAVE_QR) {
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            ) {
                saveQRToGallery()
            } else {
                photoSaveMessage = "没有相册权限，请在系统设置里允许添加照片"
                refreshLoginUI()
            }
        }
    }

    private fun saveQRViaMediaStore(bitmap: Bitmap): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "vli-login-qr-${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ) ?: return false
        val written = contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        } ?: false
        if (!written) {
            contentResolver.delete(uri, null, null)
            return false
        }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        contentResolver.update(uri, values, null, null)
        return true
    }

    private fun saveQRLegacy(bitmap: Bitmap): Boolean {
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "vli-login-qr-${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) return false
        }
        MediaScannerConnection.scanFile(this, arrayOf(file.absolutePath), null, null)
        return true
    }

    // MARK: - 首页

    private fun buildHomeScreen(): View {
        val content = pageContent()
        content.addView(pageTitle("首页"), matchWrap())

        // 账号卡：头像 + 昵称 + 会员状态
        val accountCard = card()
        val accountRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        avatarImageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color(R.color.border))
            }
        }
        accountRow.addView(avatarImageView, LinearLayout.LayoutParams(dp(52), dp(52)))
        val nameBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        nicknameTextView = label("腾讯视频用户", 17f, R.color.text_primary, bold = true)
        membershipTextView = label("会员状态：读取中", 14f, R.color.text_secondary)
        nameBox.addView(nicknameTextView, matchWrap())
        nameBox.addView(membershipTextView, matchWrap(4))
        accountRow.addView(
            nameBox,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        homeSpinner = ProgressBar(this).apply { visibility = View.GONE }
        accountRow.addView(homeSpinner, LinearLayout.LayoutParams(dp(24), dp(24)))
        accountCard.addView(accountRow, matchWrap())
        content.addView(accountCard, matchWrap(20))

        // 本月成长值卡
        content.addView(sectionTitle("本月成长值"), matchWrap(24))
        val monthCard = card()
        monthDataBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val monthRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        monthValueTextView = label("0", 20f, R.color.text_primary, bold = true)
        monthRow.addView(monthValueTextView, wrapWrap())
        monthRow.addView(
            label(" / $MONTH_TARGET", 15f, R.color.text_secondary).apply {
                setPadding(dp(2), 0, 0, 0)
            },
            wrapWrap()
        )
        monthStateTextView = label("", 15f, R.color.text_secondary).apply {
            gravity = Gravity.END
        }
        monthRow.addView(
            monthStateTextView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        monthDataBox?.addView(monthRow, matchWrap())
        monthProgressBar = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = MONTH_TARGET
            progressTintList = ColorStateList.valueOf(color(R.color.accent))
        }
        monthDataBox?.addView(monthProgressBar, matchWrap(10))
        monthLimitTextView = label("", 12f, R.color.text_secondary)
        monthDataBox?.addView(monthLimitTextView, matchWrap(8))
        monthCard.addView(monthDataBox, matchWrap())
        monthEmptyTextView = label(
            "还没有读到本月成长值，点下面刷新试试", 15f, R.color.text_secondary
        )
        monthCard.addView(monthEmptyTextView, matchWrap())
        content.addView(monthCard, matchWrap())

        // 账户卡
        content.addView(sectionTitle("账户"), matchWrap(24))
        val walletCard = card()
        val (totalRow, totalValue) = labeledRow("总 V 力值")
        totalScoreValueView = totalValue
        walletCard.addView(totalRow, matchWrap())
        val (levelRow, levelValue) = labeledRow("等级")
        levelValueView = levelValue
        walletCard.addView(levelRow, matchWrap())
        val (balanceRow, balanceValue) = labeledRow("钻石余额")
        balanceValueView = balanceValue
        walletCard.addView(balanceRow, matchWrap())
        walletCard.addView(
            label(
                "1 钻石 = 0.01 元，买一集短剧通常扣 1 钻石。",
                12f, R.color.text_secondary
            ),
            matchWrap(4)
        )
        val (perEpisodeRow, perEpisodeValue) = labeledRow("每集预计成长值")
        perEpisodeValueView = perEpisodeValue
        walletCard.addView(perEpisodeRow, matchWrap(4))
        content.addView(walletCard, matchWrap())

        // 上次购买卡
        lastRunCard = card()
        lastRunCard?.addView(
            label("上次购买", 13f, R.color.text_secondary, bold = true),
            matchWrap()
        )
        for (name in listOf("剧目", "买到", "跳过已拥有", "失败", "共花")) {
            val (row, value) = labeledRow(name)
            lastRunValueViews[name] = value
            lastRunCard?.addView(row, matchWrap())
        }
        val (growthRow, growthValue) = labeledRow("本月成长值变化")
        lastRunGrowthRow = growthRow
        lastRunValueViews["本月成长值变化"] = growthValue
        lastRunCard?.addView(growthRow, matchWrap())
        for (name in listOf("结束原因", "完成时间")) {
            val (row, value) = labeledRow(name)
            lastRunValueViews[name] = value
            lastRunCard?.addView(row, matchWrap())
        }
        content.addView(lastRunCard, matchWrap(24))

        // 操作
        homeRefreshButton = outlineButton("续期并刷新数据").apply {
            setOnClickListener { refreshAll() }
        }
        content.addView(homeRefreshButton, matchWrap(24))
        val logoutButton = outlineButton("退出登录", R.color.destructive).apply {
            setOnClickListener { confirmLogout() }
        }
        content.addView(logoutButton, matchWrap(12))

        homeStatusTextView = label("", 14f, R.color.text_secondary)
        content.addView(homeStatusTextView, matchWrap(16))
        homeErrorTextView = label("", 14f, R.color.destructive)
        content.addView(homeErrorTextView, matchWrap(8))
        content.addView(byLinlang(), matchWrap(24))

        return pageScroll(content)
    }

    private fun refreshHomeUI() {
        if (homeScreen == null) return
        nicknameTextView?.text = session?.nickname ?: "腾讯视频用户"
        membershipTextView?.text = "会员状态：${growth?.membershipText ?: "读取中"}"
        homeSpinner?.visibility = if (isWorking) View.VISIBLE else View.GONE
        loadAvatarIfNeeded()

        val month = growth?.monthScore
        monthDataBox?.visibility = if (month != null) View.VISIBLE else View.GONE
        monthEmptyTextView?.visibility = if (month != null) View.GONE else View.VISIBLE
        if (month != null) {
            monthValueTextView?.text = month.toString()
            if (month >= MONTH_TARGET) {
                monthStateTextView?.text = "已达标"
                monthStateTextView?.setTextColor(color(R.color.success))
                monthStateTextView?.setTypeface(
                    monthStateTextView?.typeface, Typeface.BOLD
                )
            } else {
                monthStateTextView?.text = "还差 ${MONTH_TARGET - month}"
                monthStateTextView?.setTextColor(color(R.color.text_secondary))
                monthStateTextView?.setTypeface(
                    monthStateTextView?.typeface, Typeface.NORMAL
                )
            }
            monthProgressBar?.progress = minOf(month, MONTH_TARGET)
            val limit = growth?.monthLimit
            monthLimitTextView?.text = limit?.let { "本月上限 $it" } ?: ""
            monthLimitTextView?.visibility = if (limit != null) View.VISIBLE else View.GONE
        }

        totalScoreValueView?.text = growth?.totalScore?.toString() ?: "—"
        levelValueView?.text = growth?.level?.let { "Lv.$it" } ?: "—"
        balanceValueView?.text = balance?.let {
            "${it.count} 钻石（约 ${it.yuanText} 元）"
        } ?: "—"
        perEpisodeValueView?.text = growth?.growthPerEpisode?.let { "+$it" }
            ?: "未知（未识别到会员状态）"

        val run = lastRun
        lastRunCard?.visibility = if (run != null) View.VISIBLE else View.GONE
        if (run != null) {
            lastRunValueViews["剧目"]?.text = "《${run.dramaTitle}》"
            lastRunValueViews["买到"]?.text = "${run.boughtCount} 集"
            lastRunValueViews["跳过已拥有"]?.text = "${run.skippedCount} 集"
            lastRunValueViews["失败"]?.text = "${run.failedCount} 集"
            lastRunValueViews["共花"]?.text = "${run.spentDiamonds} 钻石"
            lastRunGrowthRow?.visibility =
                if (run.growthDelta != null) View.VISIBLE else View.GONE
            lastRunValueViews["本月成长值变化"]?.text = "+${run.growthDelta ?: 0}"
            lastRunValueViews["结束原因"]?.text = run.stopReason
            lastRunValueViews["完成时间"]?.text = SimpleDateFormat(
                "yyyy年M月d日 HH:mm", Locale.CHINA
            ).format(Date((run.finishedAt * 1000).toLong()))
        }

        homeRefreshButton?.isEnabled = !isWorking
        homeStatusTextView?.text = statusMessage ?: ""
        homeStatusTextView?.visibility =
            if (statusMessage.isNullOrEmpty()) View.GONE else View.VISIBLE
        homeErrorTextView?.text = errorMessage ?: ""
        homeErrorTextView?.visibility =
            if (errorMessage.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun loadAvatarIfNeeded() {
        val url = session?.avatarURL ?: return
        if (url.isEmpty() || url == avatarLoadedForURL) return
        avatarLoadedForURL = url
        Thread {
            val bitmap = try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.inputStream.use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                null
            }
            if (bitmap != null) {
                ui {
                    if (session?.avatarURL == url) {
                        avatarImageView?.setImageBitmap(bitmap)
                    }
                }
            }
        }.start()
    }

    /** 续期会话（阻塞，须在后台线程调用）。 */
    private fun refreshSessionBlocking(showMessage: Boolean) {
        val current = session ?: return
        try {
            val updated = api.refresh(current, device)
            store.saveSession(updated)
            ui {
                session = updated
                if (showMessage) {
                    statusMessage = "登录状态已续期"
                    errorMessage = null
                }
                refreshHomeUI()
            }
        } catch (e: Exception) {
            ui {
                if (showMessage) {
                    errorMessage = "续期没有成功：${errorText(e)}。" +
                        "如果购买时也失败，请退出后重新登录。"
                } else {
                    statusMessage = "自动续期没有成功，已沿用原登录状态"
                }
                refreshHomeUI()
            }
        }
    }

    /** 拉余额与成长值（阻塞，须在后台线程调用）。 */
    private fun loadHomeDataBlocking() {
        val current = session ?: return
        ui {
            isWorking = true
            refreshHomeUI()
        }
        val problems = mutableListOf<String>()
        try {
            val loaded = api.diamondBalance(current, device)
            ui { balance = loaded }
        } catch (e: Exception) {
            problems.add("钻石余额：${errorText(e)}")
        }
        try {
            val loaded = api.growth(current, device)
            ui { growth = loaded }
        } catch (e: Exception) {
            problems.add("V力值：${errorText(e)}")
        }
        ui {
            errorMessage = if (problems.isEmpty()) null else problems.joinToString("\n")
            isWorking = false
            refreshHomeUI()
        }
    }

    private fun refreshAll() {
        executor.execute {
            refreshSessionBlocking(showMessage = true)
            loadHomeDataBlocking()
        }
    }

    private fun confirmLogout() {
        AlertDialog.Builder(this)
            .setTitle("退出登录？")
            .setMessage("会清掉这台手机上保存的登录状态，下次需要重新确认登录。")
            .setNegativeButton("取消", null)
            .setPositiveButton("退出") { _, _ -> logout() }
            .show()
    }

    private fun logout() {
        cancelLogin()
        session = null
        growth = null
        balance = null
        statusMessage = null
        errorMessage = null
        avatarLoadedForURL = null
        avatarImageView?.setImageBitmap(null)
        store.clearSession()
        // 购买页状态一并重置，下次登录重新预览。
        previewEpisodes = emptyList()
        previewBalance = null
        previewGrowthPerEpisode = null
        previewMessage = null
        hasPreview = false
        logs.clear()
        processedCount = 0
        totalCount = 0
        showLogin()
    }

    // MARK: - 买短剧页

    private fun buildBuyScreen(): View {
        val content = pageContent()
        content.addView(pageTitle("买短剧"), matchWrap())

        // 选择短剧
        content.addView(sectionTitle("选择短剧"), matchWrap(24))
        val dramaCard = card()
        val dramaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBackground(R.color.page_background, 12, R.color.border)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        Drama.all.forEachIndexed { index, drama ->
            val button = Button(this).apply {
                text = "《${drama.title}》"
                isAllCaps = false
                textSize = 14f
                minHeight = dp(44)
                stateListAnimator = null
                setOnClickListener { selectDrama(index) }
            }
            dramaButtons.add(button)
            dramaRow.addView(
                button,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        dramaCard.addView(dramaRow, matchWrap())
        dramaNoteTextView = label("", 12f, R.color.text_secondary)
        dramaCard.addView(dramaNoteTextView, matchWrap(10))
        content.addView(dramaCard, matchWrap())

        // 购买范围
        content.addView(sectionTitle("购买范围"), matchWrap(24))
        val rangeCard = card()
        val (fromRow, fromInput) = numberInputRow("起始集", fromSet, 1, 999, "集")
        fromSetInput = fromInput
        rangeCard.addView(fromRow, matchWrap())
        val (toRow, toInput) = numberInputRow("结束集", toSet, 1, 999, "集")
        toSetInput = toInput
        rangeCard.addView(toRow, matchWrap())
        val intervalTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        intervalTitleRow.addView(label("每集间隔", 15f), wrapWrap())
        intervalLabelTextView = label("$intervalMs 毫秒", 15f, R.color.text_secondary)
            .apply { gravity = Gravity.END }
        intervalTitleRow.addView(
            intervalLabelTextView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        rangeCard.addView(intervalTitleRow, matchWrap())
        intervalSeekBar = SeekBar(this).apply {
            max = 49 // 100..5000 毫秒，步进 100
            progress = (intervalMs - 100) / 100
            progressTintList = ColorStateList.valueOf(color(R.color.accent))
            thumbTintList = ColorStateList.valueOf(color(R.color.accent))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar?, progress: Int, fromUser: Boolean
                ) {
                    intervalMs = 100 + progress * 100
                    intervalLabelTextView?.text = "$intervalMs 毫秒"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        rangeCard.addView(intervalSeekBar, matchWrap(4))
        rangeCard.addView(
            label(
                "间隔太短容易触发风控，建议保持默认或更长。",
                12f, R.color.text_secondary
            ),
            matchWrap(2)
        )
        val (spendRow, spendInput) =
            numberInputRow("本次最多花", maxSpendDiamonds, 1, 1000, "钻石")
        maxSpendInput = spendInput
        rangeCard.addView(spendRow, matchWrap(6))
        content.addView(rangeCard, matchWrap())

        // 预览
        content.addView(sectionTitle("预览"), matchWrap(24))
        val previewCard = card()
        previewButton = outlineButton("预览集数与花费").apply {
            setOnClickListener { previewAsync() }
        }
        previewCard.addView(previewButton, matchWrap())
        previewMessageTextView = label("", 14f, R.color.text_primary)
        previewCard.addView(previewMessageTextView, matchWrap(12))
        previewRowsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val (countRow, countValue) = labeledRow("待处理集数")
        previewCountValueView = countValue
        previewRowsBox?.addView(countRow, matchWrap())
        val (costRow, costValue) = labeledRow("预计花费")
        previewCostValueView = costValue
        previewRowsBox?.addView(costRow, matchWrap())
        val (growthRow, growthValue) = labeledRow("预计成长值")
        previewGrowthValueView = growthValue
        previewRowsBox?.addView(growthRow, matchWrap())
        val (previewBalanceRow, previewBalanceValue) = labeledRow("当前余额")
        previewBalanceValueView = previewBalanceValue
        previewRowsBox?.addView(previewBalanceRow, matchWrap())
        previewCard.addView(previewRowsBox, matchWrap(4))
        balanceWarningTextView = label("", 14f, R.color.warning)
        previewCard.addView(balanceWarningTextView, matchWrap(8))
        content.addView(previewCard, matchWrap())

        // 开始 / 停止
        buyProgressBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buyProgressBar = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 1
            progressTintList = ColorStateList.valueOf(color(R.color.accent))
        }
        buyProgressBox?.addView(buyProgressBar, matchWrap())
        buyProgressTextView = label("进度 0 / 0", 14f, R.color.text_secondary)
        buyProgressBox?.addView(buyProgressTextView, matchWrap(8))
        content.addView(buyProgressBox, matchWrap(24))
        stopBuyButton = filledButton("停止购买").apply {
            background = RippleDrawable(
                ColorStateList.valueOf(0x33FFFFFF),
                roundedBackground(R.color.destructive, 12),
                null
            )
            setOnClickListener { stopBuy() }
        }
        content.addView(stopBuyButton, matchWrap(12))
        startBuyButton = filledButton("开始逐集购买").apply {
            setOnClickListener { requestStart() }
        }
        content.addView(startBuyButton, matchWrap(24))
        startHintTextView = label(
            "先点上面的预览，确认集数和花费后再开始。", 12f, R.color.text_secondary
        )
        content.addView(startHintTextView, matchWrap(8))

        // 购买日志
        logCard = card()
        logCard?.addView(
            label("购买日志", 13f, R.color.text_secondary, bold = true),
            matchWrap()
        )
        logScrollView = ScrollView(this).apply {
            setOnTouchListener { view, event ->
                // 日志区内滑动不要带动整页。
                if (event.action == MotionEvent.ACTION_DOWN) {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
                false
            }
        }
        logTextView = label("", 12f, R.color.text_primary).apply {
            typeface = Typeface.MONOSPACE
            setLineSpacing(0f, 1.3f)
        }
        logScrollView?.addView(
            logTextView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        logCard?.addView(
            logScrollView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220)
            ).apply { topMargin = dp(10) }
        )
        content.addView(logCard, matchWrap(24))

        return pageScroll(content)
    }

    /** 数字行：可直接点输入框打字，也可点 −/+ 微调。 */
    private fun numberInputRow(
        title: String,
        initialValue: Int,
        min: Int,
        max: Int,
        unit: String
    ): Pair<LinearLayout, EditText> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(label(title, 15f), wrapWrap())
        val spacer = View(this)
        row.addView(
            spacer,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val input = EditText(this).apply {
            setText(initialValue.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            textSize = 16f
            setTextColor(color(R.color.text_primary))
            background = roundedBackground(R.color.input_background, 10, R.color.border)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setSelectAllOnFocus(true)
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) clampInput(this, min, max)
            }
        }
        row.addView(input, LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(
            label(unit, 14f, R.color.text_secondary).apply {
                setPadding(dp(6), 0, dp(6), 0)
            },
            wrapWrap()
        )
        fun stepButton(text: String, delta: Int): Button = Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 18f
            setTextColor(color(R.color.accent))
            background = RippleDrawable(
                ColorStateList.valueOf(0x1A4F46E5),
                roundedBackground(R.color.card_background, 10, R.color.border),
                null
            )
            minWidth = dp(44)
            minHeight = dp(44)
            stateListAnimator = null
            setOnClickListener {
                val current = input.text.toString().toIntOrNull() ?: initialValue
                input.setText((current + delta).coerceIn(min, max).toString())
            }
        }
        val minus = stepButton("−", -1)
        val plus = stepButton("+", 1)
        row.addView(minus, LinearLayout.LayoutParams(dp(44), dp(44)))
        row.addView(
            plus,
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(8) }
        )
        buyInputViews.add(input)
        buyInputViews.add(minus)
        buyInputViews.add(plus)
        return row to input
    }

    private fun clampInput(input: EditText, min: Int, max: Int) {
        val value = input.text.toString().toIntOrNull() ?: min
        input.setText(value.coerceIn(min, max).toString())
    }

    private fun readBuyInputs() {
        fromSetInput?.let {
            fromSet = (it.text.toString().toIntOrNull() ?: fromSet).coerceIn(1, 999)
            it.setText(fromSet.toString())
        }
        toSetInput?.let {
            toSet = (it.text.toString().toIntOrNull() ?: toSet).coerceIn(1, 999)
            it.setText(toSet.toString())
        }
        maxSpendInput?.let {
            maxSpendDiamonds =
                (it.text.toString().toIntOrNull() ?: maxSpendDiamonds).coerceIn(1, 1000)
            it.setText(maxSpendDiamonds.toString())
        }
    }

    private fun syncBuyInputs() {
        fromSetInput?.setText(fromSet.toString())
        toSetInput?.setText(toSet.toString())
        maxSpendInput?.setText(maxSpendDiamonds.toString())
    }

    private fun balanceWarning(): String? {
        if (!hasPreview) return null
        val currentBalance = previewBalance ?: return null
        if (estimatedCostDiamonds > currentBalance) {
            return "预计需要 $estimatedCostDiamonds 钻石，当前余额 $currentBalance 钻石，" +
                "不够买完所选范围；可以缩小范围，或先充值。" +
                "开始后也会在余额/上限处自动停下。"
        }
        if (estimatedCostDiamonds > maxSpendDiamonds) {
            return "所选集数预计花费超过本次上限 $maxSpendDiamonds 钻石，买到上限会自动停下。"
        }
        return null
    }

    private fun confirmationText(): String {
        val balanceText = previewBalance?.toString() ?: "未知"
        return "剧目：《${selectedDrama.title}》\n" +
            "范围：第 $fromSet 集到第 $toSet 集，共 ${previewEpisodes.size} 集待处理\n" +
            "预计花费：约 $estimatedCostDiamonds 钻石（按每集 1 钻石估算，已拥有的会跳过）\n" +
            "本次上限：$maxSpendDiamonds 钻石\n" +
            "当前余额：$balanceText 钻石\n" +
            "间隔：$intervalMs 毫秒\n\n" +
            "购买会真实扣除钻石。建议第一次先只买 3 集验证。"
    }

    private fun refreshBuyUI() {
        if (buyScreen == null) return
        dramaButtons.forEachIndexed { index, button ->
            val selected = index == selectedDramaIndex
            button.background = if (selected) {
                roundedBackground(R.color.accent, 10)
            } else {
                GradientDrawable().apply { setColor(Color.TRANSPARENT) }
            }
            button.setTextColor(
                color(if (selected) R.color.on_accent else R.color.text_secondary)
            )
            button.isEnabled = !isBuying
        }
        dramaNoteTextView?.text = "付费集从第 ${selectedDrama.paidFromSet} 集开始" +
            "（第 ${selectedDrama.paidFromSet}–${selectedDrama.paidToSet} 集），" +
            "已拥有的集会自动跳过。"
        for (view in buyInputViews) view.isEnabled = !isBuying
        intervalSeekBar?.isEnabled = !isBuying
        intervalLabelTextView?.text = "$intervalMs 毫秒"

        previewButton?.isEnabled = !isPreviewing && !isBuying
        previewButton?.text = if (isPreviewing) "正在读取剧集…" else "预览集数与花费"
        previewMessageTextView?.text = previewMessage ?: ""
        previewMessageTextView?.visibility =
            if (previewMessage.isNullOrEmpty()) View.GONE else View.VISIBLE
        previewRowsBox?.visibility = if (hasPreview) View.VISIBLE else View.GONE
        previewCountValueView?.text = "${previewEpisodes.size} 集"
        previewCostValueView?.text = "约 $estimatedCostDiamonds 钻石"
        previewGrowthValueView?.text = estimatedGrowth?.let { "约 +$it" }
            ?: "未知（未识别到会员状态）"
        previewBalanceValueView?.text = previewBalance?.let { "$it 钻石" } ?: "未读到"
        val warning = balanceWarning()
        balanceWarningTextView?.text = warning ?: ""
        balanceWarningTextView?.visibility =
            if (warning.isNullOrEmpty()) View.GONE else View.VISIBLE

        buyProgressBox?.visibility = if (isBuying) View.VISIBLE else View.GONE
        stopBuyButton?.visibility = if (isBuying) View.VISIBLE else View.GONE
        startBuyButton?.visibility = if (isBuying) View.GONE else View.VISIBLE
        startBuyButton?.isEnabled = hasPreview && previewEpisodes.isNotEmpty()
        startHintTextView?.visibility = if (!hasPreview && !isBuying) {
            View.VISIBLE
        } else {
            View.GONE
        }
        refreshBuyProgress()

        logCard?.visibility = if (logs.isEmpty()) View.GONE else View.VISIBLE
        synchronized(logs) {
            logTextView?.text = logs.joinToString("\n")
        }
        logScrollView?.post { logScrollView?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun refreshBuyProgress() {
        buyProgressBar?.max = maxOf(totalCount, 1)
        buyProgressBar?.progress = processedCount
        buyProgressTextView?.text = "进度 $processedCount / $totalCount"
    }

    private fun selectDrama(index: Int) {
        if (isBuying || index == selectedDramaIndex) return
        selectedDramaIndex = index
        fromSet = selectedDrama.paidFromSet
        toSet = 999
        previewEpisodes = emptyList()
        previewBalance = null
        previewGrowthPerEpisode = null
        previewMessage = null
        hasPreview = false
        syncBuyInputs()
        refreshBuyUI()
        previewAsync()
    }

    // MARK: - 预览

    private fun previewAsync() {
        if (session == null || isPreviewing || isBuying) return
        readBuyInputs()
        isPreviewing = true
        refreshBuyUI()
        executor.execute { previewBlocking() }
    }

    private fun previewBlocking() {
        val current = session
        if (current == null) {
            isPreviewing = false
            ui { refreshBuyUI() }
            return
        }
        val drama = selectedDrama
        try {
            val all = api.episodes(drama, current, device)
            val paid = all.filter { it.set >= drama.paidFromSet }
            val maxSet = paid.maxOfOrNull { it.set }
            if (maxSet != null && toSet > maxSet) toSet = maxSet
            if (fromSet < drama.paidFromSet) fromSet = drama.paidFromSet
            val lower = minOf(fromSet, toSet)
            val upper = maxOf(fromSet, toSet)
            previewEpisodes = paid.filter { it.set in lower..upper }
            hasPreview = true
            previewMessage = if (previewEpisodes.isEmpty()) {
                "所选范围内没有可购买的集数，请调整范围后重新预览"
            } else {
                val first = previewEpisodes.first()
                val last = previewEpisodes.last()
                "共 ${previewEpisodes.size} 集（第 ${first.set} 集到第 ${last.set} 集），" +
                    "预计约 $estimatedCostDiamonds 钻石" +
                    (estimatedGrowth?.let { "，成长值约 +$it" } ?: "")
            }
        } catch (e: Exception) {
            hasPreview = false
            previewEpisodes = emptyList()
            previewMessage = "预览失败：${errorText(e)}"
            isPreviewing = false
            ui {
                syncBuyInputs()
                refreshBuyUI()
            }
            return
        }
        // 顺带刷新余额与每集成长值，估算才有依据。
        try {
            val loaded = api.diamondBalance(current, device)
            previewBalance = loaded.count
            balance = loaded
        } catch (e: Exception) {
            // 预览时读不到余额不阻断，开始购买后仍有余额保护。
        }
        try {
            val loaded = api.growth(current, device)
            previewGrowthPerEpisode = loaded.growthPerEpisode
            growth = loaded
            if (hasPreview && previewEpisodes.isNotEmpty()) {
                val first = previewEpisodes.first()
                val last = previewEpisodes.last()
                previewMessage =
                    "共 ${previewEpisodes.size} 集（第 ${first.set} 集到第 ${last.set} 集），" +
                        "预计约 $estimatedCostDiamonds 钻石" +
                        (estimatedGrowth?.let { "，成长值约 +$it" } ?: "，每集成长值未知")
            }
        } catch (e: Exception) {
            // 同上，不阻断预览。
        }
        isPreviewing = false
        ui {
            syncBuyInputs()
            refreshBuyUI()
            refreshHomeUI()
        }
    }

    // MARK: - 购买

    private fun requestStart() {
        readBuyInputs()
        if (!hasPreview || previewEpisodes.isEmpty() || isBuying) return
        refreshBuyUI()
        AlertDialog.Builder(this)
            .setTitle("确认开始购买")
            .setMessage(confirmationText())
            .setNegativeButton("取消", null)
            .setPositiveButton("确认购买") { _, _ -> startBuy() }
            .show()
    }

    private fun startBuy() {
        val current = session ?: return
        if (isBuying || !hasPreview) return
        val episodes = previewEpisodes
        val drama = selectedDrama
        val interval = intervalMs
        val cap = maxSpendDiamonds
        stopRequested = false
        isBuying = true
        processedCount = 0
        totalCount = episodes.size
        synchronized(logs) { logs.clear() }
        appendLog("开始购买《${drama.title}》，共 ${episodes.size} 集待处理，上限 $cap 钻石")
        refreshBuyUI()
        Thread {
            runBuy(current, drama, episodes, interval, cap)
        }.start()
    }

    private fun stopBuy() {
        if (!isBuying) return
        stopRequested = true
        appendLog("已收到停止指令，当前这一集处理完就停")
    }

    private fun appendLog(text: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        synchronized(logs) {
            logs.add("[$time] $text")
            while (logs.size > 300) logs.removeAt(0)
        }
        ui { refreshBuyUI() }
    }

    /**
     * 逐集购买，安全规则与 iOS 版一致：
     * 跳过已拥有、连续失败 3 次停、单集扣费 >1 钻停、累计超上限停、
     * 余额读不到停、每买 10 集核对成长值没涨停、停止标志在集间生效。
     */
    private fun runBuy(
        current: SessionInfo,
        drama: Drama,
        episodes: List<Episode>,
        interval: Int,
        cap: Int
    ) {
        var bought = 0
        var skipped = 0
        var failed = 0
        var consecutiveFailures = 0
        var stopReason = "全部处理完成"

        var initialBalance: Int? = null
        var lastBalance: Int? = null
        try {
            val loaded = api.diamondBalance(current, device)
            initialBalance = loaded.count
            lastBalance = loaded.count
            balance = loaded
            appendLog("开始前余额 ${loaded.count} 钻石")
        } catch (e: Exception) {
            appendLog("开始前没能读到余额，将在每次支付后核对；核对不到会停下")
        }

        var growthBaseline: Int? = null
        var initialMonthGrowth: Int? = null
        try {
            val loaded = api.growth(current, device)
            growthBaseline = loaded.monthScore
            initialMonthGrowth = loaded.monthScore
            growth = loaded
            loaded.monthScore?.let { appendLog("开始前本月成长值 $it") }
        } catch (e: Exception) {
            // 读不到基准时，第一次 10 集核对只记录不拦截（与 iOS 版一致）。
        }

        var totalSpent = 0
        var aborted = false

        for ((index, episode) in episodes.withIndex()) {
            if (stopRequested) {
                stopReason = "手动停止"
                break
            }
            if (totalSpent >= cap) {
                stopReason = "已达到本次上限 $cap 钻石"
                appendLog(stopReason)
                break
            }
            processedCount = index
            ui { refreshBuyProgress() }
            val episodeLabel = "第${episode.set}集"
            try {
                when (val price = api.priceCheck(drama, episode, current, device)) {
                    is PriceCheckResult.AlreadyOwned -> {
                        skipped++
                        consecutiveFailures = 0
                        appendLog("$episodeLabel：已拥有，跳过")
                    }
                    is PriceCheckResult.Failed -> {
                        failed++
                        consecutiveFailures++
                        appendLog("$episodeLabel：查价失败（${price.message}）")
                    }
                    is PriceCheckResult.Available -> {
                        val orderID = api.createOrder(drama, episode, current, device)
                        api.payOrder(orderID, current, device)
                        bought++
                        consecutiveFailures = 0
                        val priceNote = price.priceText?.let { "，标价 $it" } ?: ""
                        appendLog("$episodeLabel：购买成功$priceNote")

                        // 每买一集立刻核对余额：单集超过 1 钻石或累计超过上限，马上停。
                        try {
                            val loaded = api.diamondBalance(current, device)
                            balance = loaded
                            val previous = lastBalance
                            if (previous != null) {
                                val consumed = previous - loaded.count
                                if (consumed > 1) {
                                    stopReason =
                                        "单集扣了 $consumed 钻石，超过预期 1 钻石，已停止"
                                    appendLog(stopReason)
                                    aborted = true
                                }
                            }
                            lastBalance = loaded.count
                            val initial = initialBalance
                            totalSpent = if (initial != null) {
                                maxOf(0, initial - loaded.count)
                            } else {
                                totalSpent + 1
                            }
                            if (!aborted && totalSpent > cap) {
                                stopReason =
                                    "累计已花 $totalSpent 钻石，超过上限 $cap，已停止"
                                appendLog(stopReason)
                                aborted = true
                            }
                        } catch (e: Exception) {
                            totalSpent += 1
                            stopReason =
                                "支付后没能核对余额（${errorText(e)}），为安全已停止"
                            appendLog(stopReason)
                            aborted = true
                        }

                        // 每买满 10 集核对一次本月成长值有没有涨。
                        if (!aborted && bought % 10 == 0) {
                            var checkedGrowth: GrowthInfo? = null
                            for (attempt in 0 until 2) {
                                try {
                                    checkedGrowth = api.growth(current, device)
                                    break
                                } catch (e: Exception) {
                                    // 再试一次
                                }
                            }
                            val checked = checkedGrowth
                            if (checked != null) {
                                growth = checked
                                val month = checked.monthScore
                                if (month != null) {
                                    val baseline = growthBaseline
                                    if (baseline != null) {
                                        if (month <= baseline) {
                                            stopReason = "已买 $bought 集但本月成长值没有增加" +
                                                "（$baseline → $month），已停止"
                                            appendLog(stopReason)
                                            aborted = true
                                        } else {
                                            appendLog(
                                                "已买 $bought 集，本月成长值 $baseline → $month"
                                            )
                                            growthBaseline = month
                                        }
                                    } else {
                                        growthBaseline = month
                                        appendLog("已买 $bought 集，本月成长值 $month（此前未读到基准）")
                                    }
                                }
                            } else {
                                appendLog("提醒：这次没能核对成长值，继续购买；余额与上限保护仍然生效")
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                failed++
                consecutiveFailures++
                appendLog("$episodeLabel：失败（${errorText(e)}）")
            }

            processedCount = index + 1
            ui { refreshBuyProgress() }

            if (aborted) break
            if (consecutiveFailures >= 3) {
                stopReason = "连续失败 3 次，已停止，请检查登录状态与余额"
                appendLog(stopReason)
                break
            }
            if (stopRequested) {
                stopReason = "手动停止"
                break
            }
            if (index < episodes.size - 1) {
                try {
                    Thread.sleep(interval.toLong())
                } catch (e: InterruptedException) {
                    stopReason = "手动停止"
                    break
                }
            }
        }

        if (stopRequested && stopReason == "全部处理完成") {
            stopReason = "手动停止"
        }

        // 收尾再读一次余额与成长值，汇总才准确。
        try {
            val loaded = api.diamondBalance(current, device)
            balance = loaded
            val initial = initialBalance
            if (initial != null) {
                totalSpent = maxOf(0, initial - loaded.count)
            }
        } catch (e: Exception) {
            // 沿用购买过程中的累计值。
        }
        var growthDelta: Int? = null
        try {
            val loaded = api.growth(current, device)
            growth = loaded
            val initial = initialMonthGrowth
            val month = loaded.monthScore
            if (initial != null && month != null) {
                growthDelta = month - initial
            }
        } catch (e: Exception) {
            // 汇总里不显示成长值变化。
        }

        appendLog(
            "结束：买到 $bought 集，跳过已拥有 $skipped 集，失败 $failed 集，" +
                "共花 $totalSpent 钻石" +
                (growthDelta?.let { "，本月成长值 +$it" } ?: "") +
                "。$stopReason"
        )

        val summary = BuyRunSummary(
            finishedAt = System.currentTimeMillis() / 1000.0,
            dramaTitle = drama.title,
            boughtCount = bought,
            skippedCount = skipped,
            failedCount = failed,
            spentDiamonds = totalSpent,
            growthDelta = growthDelta,
            stopReason = stopReason
        )
        lastRun = summary
        store.saveLastRun(summary)
        isBuying = false
        ui {
            refreshBuyUI()
            refreshHomeUI()
        }
    }

    companion object {
        private const val MONTH_TARGET = 2000
        private const val REQUEST_SAVE_QR = 1001
    }
}
