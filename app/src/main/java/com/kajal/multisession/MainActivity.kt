package com.kajal.multisession

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.print.PrintAttributes
import android.print.PrintManager
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import org.json.JSONObject
import androidx.core.content.FileProvider
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

class MainActivity : Activity() {

    companion object {
        const val HOME = "about:home"
        const val START_ASSET = "file:///android_asset/start.html"
        const val ERROR_ASSET = "file:///android_asset/error.html"
        const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"
        const val AUTH = "com.kajal.browser.files"
        val AD_HOSTS = listOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
            "adnxs.com", "adsrvr.org", "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
            "scorecardresearch.com", "quantserve.com", "moatads.com", "amazon-adsystem.com",
            "rubiconproject.com", "pubmatic.com", "openx.net", "casalemedia.com", "adform.net",
            "smartadserver.com", "advertising.com", "popads.net", "propellerads.com", "exoclick.com"
        )
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private lateinit var store: Store
    private lateinit var pal: Palette
    private val sessions = mutableListOf<Session>()
    private val tabs = mutableListOf<TabState>()
    private val bookmarks = mutableListOf<Bookmark>()
    private val history = mutableListOf<HistoryItem>()
    private var activeId = ""
    private var supported = false

    private lateinit var tabStrip: LinearLayout
    private lateinit var tabScroll: HorizontalScrollView
    private lateinit var addressBox: EditText
    private lateinit var lockIcon: ImageView
    private lateinit var reloadIcon: ImageView
    private lateinit var progress: ProgressBar
    private lateinit var content: FrameLayout
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var topBar: LinearLayout
    private lateinit var shell: FrameLayout
    private lateinit var addressPill: LinearLayout
    private lateinit var fab: ImageView
    private var barsHidden = false
    private var adBlockOn = false
    private var sugPopup: PopupWindow? = null
    private var sugBox: LinearLayout? = null
    private var programmatic = false
    private lateinit var handle: ImageView
    private var autoHidden = false
    private var keyboardOpen = false
    private var lastToggle = 0L
    private var scrollAccum = 0f
    private var lastBack = 0L
    private val saveHandler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { saveTabs() }

    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var pendingPerm: PermissionRequest? = null
    private var cameraFile: File? = null
    private val bridgeScript: String by lazy {
        assets.open("bridge.js").bufferedReader().use { it.readText() }
    }

    private val dialogTheme: Int
        get() = if (pal.dark) android.R.style.Theme_DeviceDefault_Dialog_Alert
        else android.R.style.Theme_DeviceDefault_Light_Dialog_Alert

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        try {
            File(cacheDir, "uploads").deleteRecursively()
            File(cacheDir, "dl").deleteRecursively()
        } catch (e: Exception) {
        }
        supported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = when (store.theme) {
            1 -> false
            2 -> true
            else -> night
        }
        pal = Palette(dark)

        sessions.addAll(store.loadSessions())
        tabs.addAll(store.loadTabs().filter { t -> sessions.any { it.id == t.sessionId } })
        bookmarks.addAll(store.loadBookmarks())
        history.addAll(store.loadHistory())

        buildUi()
        adBlockOn = store.adBlock
        watchKeyboard()
        if (store.keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        if (!supported) {
            AlertDialog.Builder(this, dialogTheme)
                .setTitle("Update required")
                .setMessage("Your Android System WebView is outdated, so tabs cannot keep separate logins. Please update \"Android System WebView\" and \"Chrome\" from the Play Store.")
                .setPositiveButton("OK", null)
                .show()
        }

        activeId = store.activeTab
        if (tabs.isEmpty()) {
            val s = if (sessions.isEmpty()) newSession() else sessions[0]
            openTab(s.id)
        } else {
            selectTab(if (tabs.any { it.id == activeId }) activeId else tabs[0].id)
        }
        if (savedInstanceState == null) handleIntent(intent)
        if (savedInstanceState == null && store.splash) showSplash()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        val data = i?.data ?: return
        if (i.action == Intent.ACTION_VIEW) {
            val sid = activeTab()?.sessionId ?: newSession().id
            openTab(sid, data.toString())
        }
    }

    override fun onPause() {
        super.onPause()
        saveTabs()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == 15 || level >= 40) {
            for (t in tabs) {
                if (t.id != activeId) {
                    val w = t.web
                    if (w != null) {
                        w.destroy()
                        t.web = null
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        for (t in tabs) {
            t.web?.destroy()
            t.web = null
        }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customView != null) {
            hideCustomView()
            return
        }
        if (sugPopup?.isShowing == true) {
            closeSuggestions()
            addressBox.clearFocus()
            return
        }
        if (findBar.visibility == View.VISIBLE) {
            closeFind()
            return
        }
        val w = activeWeb()
        if (w != null && w.canGoBack()) {
            w.goBack()
            return
        }
        if (barsHidden) {
            setFullScreen(false)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastBack < 2000L) {
            super.onBackPressed()
        } else {
            lastBack = now
            toast("Press back again to exit")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 1) {
            val cb = fileCb
            fileCb = null
            if (cb == null) return
            val uris = ArrayList<Uri>()
            if (resultCode == RESULT_OK) {
                val clip = data?.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        val u = clip.getItemAt(i).uri
                        if (u != null) uris.add(u)
                    }
                }
                val single = data?.data
                if (single != null && !uris.contains(single)) uris.add(single)
                val cf = cameraFile
                if (uris.isEmpty() && cf != null && cf.exists() && cf.length() > 0) uris.add(Uri.fromFile(cf))
            }
            if (uris.isEmpty()) {
                cb.onReceiveValue(null)
                return
            }
            // Copy the picked files into the app cache so the website can read them later.
            Thread {
                val out = ArrayList<Uri>()
                for (u in uris) out.add(stabilizeUpload(u))
                runOnUiThread { cb.onReceiveValue(out.toTypedArray()) }
            }.start()
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    private fun stabilizeUpload(u: Uri): Uri {
        if (u.scheme == "file") return u
        try {
            var name = "upload"
            val c = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (c != null) {
                c.use {
                    if (it.moveToFirst()) {
                        val n = it.getString(0)
                        if (!n.isNullOrBlank()) name = n
                    }
                }
            }
            name = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            if (!name.contains(".")) {
                val mt = contentResolver.getType(u)
                val ext = if (mt != null) MimeTypeMap.getSingleton().getExtensionFromMimeType(mt) else null
                if (ext != null) name = name + "." + ext
            }
            val dir = File(File(cacheDir, "uploads"), System.currentTimeMillis().toString() + "_" + (Math.random() * 100000).toInt())
            dir.mkdirs()
            val f = File(dir, name)
            val input = contentResolver.openInputStream(u)
            if (input != null) {
                input.use { ins -> FileOutputStream(f).use { o -> ins.copyTo(o) } }
            }
            if (f.exists() && f.length() > 0) return Uri.fromFile(f)
        } catch (e: Exception) {
        }
        return u
    }

    private fun launchChooser(params: WebChromeClient.FileChooserParams): Boolean {
        val mimes = ArrayList<String>()
        for (a in params.acceptTypes) {
            for (tok in a.split(",")) {
                val t = tok.trim()
                if (t.isEmpty()) continue
                if (t.startsWith(".")) {
                    val m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(t.substring(1).lowercase())
                    if (m != null && !mimes.contains(m)) mimes.add(m)
                } else if (!mimes.contains(t)) {
                    mimes.add(t)
                }
            }
        }
        val pick = Intent(Intent.ACTION_GET_CONTENT)
        pick.addCategory(Intent.CATEGORY_OPENABLE)
        pick.type = if (mimes.size == 1) mimes[0] else "*/*"
        if (mimes.size > 1) pick.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toTypedArray())
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        val chooser = Intent.createChooser(pick, "Choose file")
        val wantsImage = mimes.isEmpty() || mimes.any { it.startsWith("image") || it == "*/*" }
        cameraFile = null
        if (wantsImage && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            try {
                val dir = File(cacheDir, "uploads")
                dir.mkdirs()
                val f = File(dir, "photo_" + System.currentTimeMillis() + ".jpg")
                val cam = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                cam.putExtra(MediaStore.EXTRA_OUTPUT, FileProvider.getUriForFile(this, AUTH, f))
                cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cam))
                cameraFile = f
            } catch (e: Exception) {
                cameraFile = null
            }
        }
        return try {
            startActivityForResult(chooser, 1)
            true
        } catch (e: Exception) {
            false
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == 2) {
            val req = pendingPerm
            pendingPerm = null
            if (req != null) {
                val ok = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
                if (ok) req.grant(req.resources) else req.deny()
            }
        } else if (requestCode == 3) {
            toast("Permission updated. Please try the download again.")
        }
    }

    // ------------------------------------------------------------------ small helpers

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun lp(w: Int, h: Int, weight: Float = 0f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight)

    private fun toast(m: String) {
        Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
    }

    private fun textView(text: String, size: Float, color: Int, bold: Boolean): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = size
        t.setTextColor(color)
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        return t
    }

    private fun iconView(res: Int, tint: Int): ImageView {
        val v = ImageView(this)
        v.setImageResource(res)
        v.setColorFilter(tint)
        v.scaleType = ImageView.ScaleType.CENTER_INSIDE
        return v
    }

    private fun applyRipple(v: View, borderless: Boolean) {
        val tv = TypedValue()
        val attr = if (borderless) android.R.attr.selectableItemBackgroundBorderless
        else android.R.attr.selectableItemBackground
        if (theme.resolveAttribute(attr, tv, true)) v.setBackgroundResource(tv.resourceId)
    }

    private fun hideKeyboard(v: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(v.windowToken, 0)
    }

    private fun pretty(u: String): String {
        var s = u.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        if (s.endsWith("/")) s = s.dropLast(1)
        return s
    }

    private fun isRealUrl(u: String): Boolean = u.startsWith("http://") || u.startsWith("https://")

    private fun startUrl(): String =
        START_ASSET + "#" + (if (pal.dark) "dark" else "light") + "|" + store.engine

    private fun confirm(title: String, msg: String, okLabel: String, onOk: () -> Unit) {
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton(okLabel) { _, _ -> onOk() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun applySystemUi(fullscreen: Boolean, darkSplash: Boolean = false) {
        var f = 0
        if (fullscreen) {
            f = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        } else if (!pal.dark && !darkSplash) {
            f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = f
    }

    private fun applyBars(splash: Boolean) {
        if (splash) {
            window.statusBarColor = 0xFF0B0D12.toInt()
            window.navigationBarColor = 0xFF0B0D12.toInt()
            applySystemUi(false, true)
        } else {
            window.statusBarColor = pal.surface
            window.navigationBarColor = pal.surface
            applySystemUi(barsHidden)
        }
    }

    private fun setFullScreen(hide: Boolean) {
        barsHidden = hide
        autoHidden = false
        topBar.animate().cancel()
        topBar.translationY = 0f
        handle.visibility = View.GONE
        topBar.visibility = if (hide) View.GONE else View.VISIBLE
        fab.visibility = if (hide) View.VISIBLE else View.GONE
        applySystemUi(hide)
        if (hide) toast("Full screen on. Tap the menu button or press Back to exit")
    }

    // ------------------------------------------------------------------ UI

    private fun buildUi() {
        shell = FrameLayout(this)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(pal.bg)

        // --- compact top bar: tabs + address
        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.VERTICAL
        topBar.setBackgroundColor(pal.surface)

        tabScroll = HorizontalScrollView(this)
        tabScroll.isHorizontalScrollBarEnabled = false
        tabScroll.overScrollMode = View.OVER_SCROLL_NEVER
        tabStrip = LinearLayout(this)
        tabStrip.orientation = LinearLayout.HORIZONTAL
        tabStrip.gravity = Gravity.CENTER_VERTICAL
        tabStrip.setPadding(dp(8), dp(5), dp(8), dp(3))
        tabScroll.addView(tabStrip)
        topBar.addView(tabScroll, lp(MATCH, WRAP))

        val row = LinearLayout(this)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(8), dp(2), dp(4), dp(6))

        addressPill = LinearLayout(this)
        addressPill.orientation = LinearLayout.HORIZONTAL
        addressPill.gravity = Gravity.CENTER_VERTICAL
        addressPill.background = rounded(pal.surface2, dp(17).toFloat())
        addressPill.setPadding(dp(12), 0, dp(2), 0)

        lockIcon = iconView(R.drawable.ic_search, pal.dim)
        addressPill.addView(lockIcon, lp(dp(14), dp(14)))

        addressBox = EditText(this)
        addressBox.setBackgroundColor(Color.TRANSPARENT)
        addressBox.setTextColor(pal.text)
        addressBox.setHintTextColor(pal.dim)
        addressBox.hint = "Search or enter address"
        addressBox.textSize = 13f
        addressBox.gravity = Gravity.CENTER_VERTICAL
        addressBox.setSingleLine(true)
        addressBox.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        addressBox.imeOptions = EditorInfo.IME_ACTION_GO
        addressBox.setSelectAllOnFocus(true)
        addressBox.setPadding(dp(8), 0, dp(4), 0)
        addressBox.setOnEditorActionListener { v, _, _ ->
            closeSuggestions()
            navigate(v.text.toString())
            hideKeyboard(v)
            v.clearFocus()
            true
        }
        addressBox.setOnFocusChangeListener { _, has ->
            val t = activeTab()
            if (has && t != null) {
                programmatic = true
                addressBox.setText(if (t.url == HOME) "" else t.url)
                programmatic = false
                addressBox.selectAll()
            } else {
                closeSuggestions()
                updateAddress()
            }
        }
        addressBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!programmatic && addressBox.hasFocus()) updateSuggestions(s?.toString() ?: "")
            }
        })
        addressPill.addView(addressBox, lp(0, MATCH, 1f))

        reloadIcon = iconView(R.drawable.ic_refresh, pal.icon)
        reloadIcon.setPadding(dp(9), dp(9), dp(9), dp(9))
        applyRipple(reloadIcon, true)
        reloadIcon.setOnClickListener {
            val t = activeTab()
            val w = t?.web
            if (t != null && w != null) {
                if (t.loading) w.stopLoading() else w.reload()
            }
        }
        addressPill.addView(reloadIcon, lp(dp(34), dp(34)))
        row.addView(addressPill, lp(0, dp(34), 1f))

        val menuBtn = iconView(R.drawable.ic_menu, pal.icon)
        menuBtn.setPadding(dp(8), dp(8), dp(8), dp(8))
        applyRipple(menuBtn, true)
        menuBtn.setOnClickListener { showMenu() }
        val mp = lp(dp(38), dp(38))
        mp.leftMargin = dp(2)
        row.addView(menuBtn, mp)

        topBar.addView(row, lp(MATCH, WRAP))
        root.addView(topBar, lp(MATCH, WRAP))

        // --- web stage (web views + thin progress line + full-screen menu button)
        val stage = FrameLayout(this)
        content = FrameLayout(this)
        stage.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        progress.isIndeterminate = false
        progress.progressTintList = ColorStateList.valueOf(pal.accent)
        progress.progressBackgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        progress.visibility = View.INVISIBLE
        stage.addView(progress, FrameLayout.LayoutParams(MATCH, dp(2)))

        fab = iconView(R.drawable.ic_menu, Color.WHITE)
        fab.background = oval(0x99000000.toInt())
        fab.setPadding(dp(9), dp(9), dp(9), dp(9))
        fab.visibility = View.GONE
        fab.setOnClickListener { showMenu() }
        val fp = FrameLayout.LayoutParams(dp(38), dp(38))
        fp.gravity = Gravity.TOP or Gravity.END
        fp.setMargins(0, dp(10), dp(10), 0)
        stage.addView(fab, fp)

        handle = ImageView(this)
        val hg = GradientDrawable()
        hg.shape = GradientDrawable.RECTANGLE
        hg.setColor(0xB3202431.toInt())
        val hr = dp(10).toFloat()
        hg.cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, hr, hr, hr, hr)
        handle.background = hg
        handle.setImageResource(R.drawable.ic_down)
        handle.setColorFilter(Color.WHITE)
        handle.scaleType = ImageView.ScaleType.CENTER_INSIDE
        handle.setPadding(dp(14), dp(1), dp(14), dp(1))
        handle.visibility = View.GONE
        handle.setOnClickListener { setBarsVisible(true) }
        val hp = FrameLayout.LayoutParams(dp(54), dp(20))
        hp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        stage.addView(handle, hp)
        root.addView(stage, lp(MATCH, 0, 1f))

        // --- find in page bar
        findBar = LinearLayout(this)
        findBar.orientation = LinearLayout.HORIZONTAL
        findBar.gravity = Gravity.CENTER_VERTICAL
        findBar.setBackgroundColor(pal.surface)
        findBar.setPadding(dp(12), dp(2), dp(4), dp(2))
        findBar.visibility = View.GONE
        findInput = EditText(this)
        findInput.setBackgroundColor(Color.TRANSPARENT)
        findInput.setTextColor(pal.text)
        findInput.setHintTextColor(pal.dim)
        findInput.hint = "Find in page"
        findInput.textSize = 14f
        findInput.setSingleLine(true)
        findInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString() ?: ""
                val w = activeWeb()
                if (w != null) {
                    if (q.isEmpty()) w.clearMatches() else w.findAllAsync(q)
                }
            }
        })
        findBar.addView(findInput, lp(0, dp(42), 1f))
        val fPrev = iconView(R.drawable.ic_up, pal.icon)
        fPrev.setPadding(dp(10), dp(10), dp(10), dp(10))
        applyRipple(fPrev, true)
        fPrev.setOnClickListener { activeWeb()?.findNext(false) }
        findBar.addView(fPrev, lp(dp(42), dp(42)))
        val fNext = iconView(R.drawable.ic_down, pal.icon)
        fNext.setPadding(dp(10), dp(10), dp(10), dp(10))
        applyRipple(fNext, true)
        fNext.setOnClickListener { activeWeb()?.findNext(true) }
        findBar.addView(fNext, lp(dp(42), dp(42)))
        val fClose = iconView(R.drawable.ic_close, pal.icon)
        fClose.setPadding(dp(10), dp(10), dp(10), dp(10))
        applyRipple(fClose, true)
        fClose.setOnClickListener { closeFind() }
        findBar.addView(fClose, lp(dp(42), dp(42)))
        root.addView(findBar, lp(MATCH, WRAP))

        shell.addView(root, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(shell)
        applyBars(false)
    }

    private fun showSplash() {
        applyBars(true)
        val splash = FrameLayout(this)
        splash.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF0B0D12.toInt(), 0xFF1B1032.toInt())
        )
        splash.isClickable = true

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER

        val logoBox = FrameLayout(this)
        val size = dp(150)
        val rings = ArrayList<View>()
        for (i in 0 until 2) {
            val ring = View(this)
            val g = GradientDrawable()
            g.shape = GradientDrawable.OVAL
            g.setColor(Color.TRANSPARENT)
            g.setStroke(dp(2), pal.accent)
            ring.background = g
            ring.alpha = 0.6f
            ring.visibility = View.INVISIBLE
            logoBox.addView(ring, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            rings.add(ring)
        }
        val photo = ImageView(this)
        photo.setImageResource(R.drawable.splash_photo)
        photo.scaleType = ImageView.ScaleType.FIT_CENTER
        photo.alpha = 0f
        photo.scaleX = 0.4f
        photo.scaleY = 0.4f
        logoBox.addView(photo, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        col.addView(logoBox, lp(dp(300), dp(300)))

        val name = textView("KAJAL \uD83D\uDC9D", 30f, Color.WHITE, true)
        name.letterSpacing = 0.18f
        name.alpha = 0f
        name.translationY = dp(24).toFloat()
        val tw = name.paint.measureText(name.text.toString()) * 1.3f
        name.paint.shader = LinearGradient(
            0f, 0f, tw, 0f,
            intArrayOf(0xFFEC4899.toInt(), 0xFF8B5CF6.toInt()), null, Shader.TileMode.CLAMP
        )
        col.addView(name, lp(WRAP, WRAP))

        val tag = textView("EVERY TAB  \u2022  ITS OWN LOGIN", 11f, 0xFF9AA1B2.toInt(), false)
        tag.letterSpacing = 0.2f
        tag.alpha = 0f
        val tp = lp(WRAP, WRAP)
        tp.topMargin = dp(10)
        col.addView(tag, tp)

        val ver = textView("v3.3", 10f, 0xFF6B7186.toInt(), false)
        ver.alpha = 0f
        val vp = lp(WRAP, WRAP)
        vp.topMargin = dp(18)
        col.addView(ver, vp)
        ver.animate().alpha(1f).setStartDelay(1100L).setDuration(500L).start()

        splash.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        shell.addView(splash, FrameLayout.LayoutParams(MATCH, MATCH))

        photo.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(900L)
            .setInterpolator(OvershootInterpolator(1.2f)).start()
        for ((i, r) in rings.withIndex()) {
            r.animate().scaleX(1.9f).scaleY(1.9f).alpha(0f).setDuration(1300L)
                .setStartDelay(600L + i * 450L)
                .withStartAction { r.visibility = View.VISIBLE }
                .start()
        }
        name.animate().alpha(1f).translationY(0f).setStartDelay(500L).setDuration(650L).start()
        tag.animate().alpha(1f).setStartDelay(900L).setDuration(600L).start()

        Handler(Looper.getMainLooper()).postDelayed({
            splash.animate().alpha(0f).setDuration(500L).withEndAction {
                shell.removeView(splash)
                applyBars(false)
            }.start()
        }, 2700L)
    }

    // ------------------------------------------------------------------ sessions & tabs

    private fun activeTab(): TabState? = tabs.firstOrNull { it.id == activeId }

    private fun activeWeb(): WebView? = activeTab()?.web

    private fun sessionOf(t: TabState): Session =
        sessions.firstOrNull { it.id == t.sessionId } ?: Session("0", "Session", pal.accent)

    private fun newSession(): Session {
        val used = HashSet<Int>()
        for (s in sessions) {
            val m = Regex("^Session (\\d+)$").find(s.name)
            val num = m?.groupValues?.get(1)?.toIntOrNull()
            if (num != null && (store.keepSessions || tabs.any { it.sessionId == s.id })) used.add(num)
        }
        var n = 1
        while (used.contains(n)) n++
        if (!store.keepSessions) {
            // a closed tab's old session with the same number is replaced by the new one
            for (old in sessions.filter { it.name == "Session " + n && tabs.none { t -> t.sessionId == it.id } }) {
                wipeProfile(old.id, true)
                sessions.remove(old)
            }
        }
        val s = Session(store.nextId(), "Session " + n, SessionColors.all[(n - 1) % SessionColors.all.size])
        sessions.add(s)
        store.saveSessions(sessions)
        return s
    }

    private fun openTab(sessionId: String, url: String = HOME): TabState {
        val t = TabState(store.nextId(), sessionId, url, "")
        tabs.add(t)
        selectTab(t.id)
        return t
    }

    private fun newIsolatedTab() {
        val s = newSession()
        openTab(s.id)
    }

    private fun saveTabsLater() {
        saveHandler.removeCallbacks(saveRunnable)
        saveHandler.postDelayed(saveRunnable, 600L)
    }

    private fun pushCompact() {
        val w = activeWeb() ?: return
        w.evaluateJavascript("window.__kajalCompact && window.__kajalCompact(" + store.compactBox + ")", null)
    }

    private val docStart: Boolean by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) }

    private fun scriptFor(): String = "window.__kajalCompactOn=" + store.compactBox + ";\n" + bridgeScript

    private fun saveTabs() {
        store.saveTabs(tabs)
        store.activeTab = activeId
    }

    private fun saveSessions() {
        store.saveSessions(sessions)
    }

    private fun selectTab(id: String) {
        val t = tabs.firstOrNull { it.id == id } ?: return
        activeId = id
        closeSuggestions()
        setBarsVisible(true)
        content.removeAllViews()
        val w = ensureWeb(t)
        (w.parent as? ViewGroup)?.removeView(w)
        content.addView(w, FrameLayout.LayoutParams(MATCH, MATCH))
        addressBox.clearFocus()
        renderTabs()
        updateChrome()
        saveTabs()
        pushCompact()
    }

    private fun dropTab(t: TabState) {
        val w = t.web
        if (w != null) {
            content.removeView(w)
            w.destroy()
        }
        t.web = null
        tabs.remove(t)
        if (!store.keepSessions && tabs.none { it.sessionId == t.sessionId }) {
            val s = sessions.firstOrNull { it.id == t.sessionId }
            if (s != null) {
                wipeProfile(s.id, true)
                sessions.remove(s)
                saveSessions()
            }
        }
    }

    private fun closeTab(t: TabState) {
        val idx = tabs.indexOf(t)
        dropTab(t)
        if (tabs.isEmpty()) {
            val sid = if (sessions.any { it.id == t.sessionId }) t.sessionId else newSession().id
            openTab(sid)
            return
        }
        if (activeId == t.id) {
            selectTab(tabs[minOf(idx, tabs.size - 1)].id)
        } else {
            renderTabs()
            updateChrome()
            saveTabs()
        }
    }

    private fun yesNo(title: String, msg: String, onNo: (() -> Unit)?, onYes: () -> Unit) {
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton("Yes") { _, _ -> onYes() }
            .setNegativeButton("No") { _, _ -> if (onNo != null) onNo() }
            .setOnCancelListener { if (onNo != null) onNo() }
            .show()
    }

    private fun confirmCloseTab(t: TabState, reopenTabs: Boolean = false) {
        val s = sessionOf(t)
        val lastOfSession = tabs.count { it.sessionId == t.sessionId } == 1
        var msg = "Are you sure you want to close \"" + s.name + "\"?"
        if (lastOfSession && !store.keepSessions) msg += "\n\nYou will be signed out of this session."
        yesNo("Close tab?", msg, { if (reopenTabs) showTabs() }) {
            closeTab(t)
            if (reopenTabs) showTabs()
        }
    }

    private fun deleteSession(s: Session) {
        for (t in tabs.filter { it.sessionId == s.id }) {
            val w = t.web
            if (w != null) {
                content.removeView(w)
                w.destroy()
            }
            t.web = null
            tabs.remove(t)
        }
        wipeProfile(s.id, true)
        sessions.remove(s)
        saveSessions()
        if (tabs.isEmpty()) {
            val ns = newSession()
            openTab(ns.id)
        } else if (tabs.none { it.id == activeId }) {
            selectTab(tabs[0].id)
        } else {
            renderTabs()
            updateChrome()
        }
        saveTabs()
    }

    private fun wipeProfile(sid: String, delete: Boolean) {
        if (!supported) {
            CookieManager.getInstance().removeAllCookies(null)
            return
        }
        try {
            val ps = ProfileStore.getInstance()
            val p = ps.getProfile("s$sid")
            if (p != null) {
                p.cookieManager.removeAllCookies(null)
                p.webStorage.deleteAllData()
            }
            if (delete) ps.deleteProfile("s$sid")
        } catch (e: Exception) {
        }
    }

    private fun clearSessionData(s: Session) {
        wipeProfile(s.id, false)
        for (t in tabs.filter { it.sessionId == s.id }) {
            val w = t.web
            if (w != null) {
                w.clearCache(true)
                w.clearHistory()
                w.reload()
            }
        }
        toast("Session data cleared")
    }

    private fun renderTabs() {
        tabStrip.removeAllViews()
        var activeChip: View? = null
        for (t in tabs) {
            val s = sessionOf(t)
            val isActive = t.id == activeId
            val chip = LinearLayout(this)
            chip.orientation = LinearLayout.HORIZONTAL
            chip.gravity = Gravity.CENTER_VERTICAL
            chip.setPadding(dp(10), 0, dp(3), 0)
            chip.background = rounded(
                if (isActive) pal.surface2 else Color.TRANSPARENT,
                dp(15).toFloat(),
                if (isActive) s.color else pal.divider,
                dp(1)
            )
            val dot = View(this)
            dot.background = oval(s.color)
            val dp1 = lp(dp(8), dp(8))
            dp1.rightMargin = dp(6)
            chip.addView(dot, dp1)

            val nameTv = textView(s.name, 12f, if (isActive) pal.text else pal.dim, isActive)
            nameTv.setSingleLine(true)
            nameTv.ellipsize = TextUtils.TruncateAt.END
            nameTv.maxWidth = dp(110)
            chip.addView(nameTv, lp(WRAP, WRAP))

            val x = iconView(R.drawable.ic_close, pal.dim)
            x.setPadding(dp(6), dp(6), dp(6), dp(6))
            applyRipple(x, true)
            x.setOnClickListener { confirmCloseTab(t) }
            val xp = lp(dp(24), dp(24))
            xp.leftMargin = dp(2)
            chip.addView(x, xp)

            chip.setOnClickListener { selectTab(t.id) }
            chip.setOnLongClickListener {
                renameSession(s)
                true
            }
            val cp = lp(WRAP, dp(30))
            cp.rightMargin = dp(6)
            tabStrip.addView(chip, cp)
            if (isActive) activeChip = chip
        }
        val plus = iconView(R.drawable.ic_add, pal.icon)
        plus.setPadding(dp(6), dp(6), dp(6), dp(6))
        plus.background = oval(pal.surface2)
        plus.setOnClickListener { newIsolatedTab() }
        tabStrip.addView(plus, lp(dp(30), dp(30)))
        val chipToShow = activeChip
        if (chipToShow != null) {
            tabScroll.post { tabScroll.smoothScrollTo(maxOf(0, chipToShow.left - dp(24)), 0) }
        }
    }

    // ------------------------------------------------------------------ chrome state

    private fun updateAddress() {
        val t = activeTab() ?: return
        if (!addressBox.hasFocus()) {
            val shown = if (t.url == HOME) "" else pretty(t.url)
            if (addressBox.text.toString() != shown) {
                programmatic = true
                addressBox.setText(shown)
                programmatic = false
            }
        }
        if (t.url == HOME) {
            lockIcon.setImageResource(R.drawable.ic_search)
            lockIcon.setColorFilter(pal.dim)
        } else if (t.url.startsWith("https://")) {
            lockIcon.setImageResource(R.drawable.ic_lock)
            lockIcon.setColorFilter(pal.good)
        } else {
            lockIcon.setImageResource(R.drawable.ic_lock)
            lockIcon.setColorFilter(pal.warn)
        }
    }

    private fun updateChrome() {
        val t = activeTab() ?: return
        updateAddress()
        reloadIcon.setImageResource(if (t.loading) R.drawable.ic_close else R.drawable.ic_refresh)
        progress.visibility = if (t.loading) View.VISIBLE else View.INVISIBLE
    }

    // ------------------------------------------------------------------ navigation

    private fun toUrl(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return startUrl()
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t)) return t
        if (t.startsWith("about:") || t.startsWith("file:")) return t
        if (!t.contains(" ")) {
            if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$").containsMatchIn(t) || t.startsWith("localhost")) {
                return "http://$t"
            }
            if (Regex("\\.[a-zA-Z]{2,}").containsMatchIn(t)) return "https://$t"
        }
        return searchBase() + Uri.encode(t)
    }

    private fun searchBase(): String {
        return when (store.engine) {
            1 -> "https://duckduckgo.com/?q="
            2 -> "https://www.bing.com/search?q="
            3 -> "https://search.brave.com/search?q="
            else -> "https://www.google.com/search?q="
        }
    }

    private fun navigate(input: String) {
        val w = activeWeb() ?: return
        w.loadUrl(toUrl(input))
    }

    // ------------------------------------------------------------------ web views

    private fun cookieManagerFor(tab: TabState): CookieManager {
        if (supported) {
            try {
                return ProfileStore.getInstance().getOrCreateProfile("s" + tab.sessionId).cookieManager
            } catch (e: Exception) {
            }
        }
        return CookieManager.getInstance()
    }

    private fun applyMode(tab: TabState, w: WebView) {
        val s = w.settings
        if (tab.desktop) {
            s.userAgentString = DESKTOP_UA
            s.useWideViewPort = true
            s.loadWithOverviewMode = true
        } else {
            s.userAgentString = WebSettings.getDefaultUserAgent(this).replace("; wv", "")
            s.useWideViewPort = true
            s.loadWithOverviewMode = false
        }
        s.textZoom = store.textZoom
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(s, store.forceDark)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureWeb(tab: TabState): WebView {
        val existing = tab.web
        if (existing != null) return existing
        val w = WebView(this)
        // Each session gets its own profile = its own cookies, logins and storage.
        if (supported) WebViewCompat.setProfile(w, "s" + tab.sessionId)
        w.setBackgroundColor(pal.bg)

        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.javaScriptCanOpenWindowsAutomatically = true
        s.setSupportMultipleWindows(false)
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.allowFileAccess = false
        s.allowContentAccess = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        applyMode(tab, w)

        val cm = cookieManagerFor(tab)
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(w, true)

        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!docStart) view?.evaluateJavascript(scriptFor(), null)
                tab.loading = true
                if (tab.id == activeId) setBarsVisible(true)
                if (tab.id == activeId) updateChrome()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!docStart) view?.evaluateJavascript(scriptFor(), null)
                tab.loading = false
                val u = url ?: ""
                if (isRealUrl(u)) {
                    tab.title = view?.title ?: ""
                    addHistory(tab.title, u)
                } else if (u.startsWith(START_ASSET)) {
                    tab.title = ""
                }
                if (tab.id == activeId) updateChrome()
                if (tab.id == activeId) pushCompact()
                saveTabsLater()
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                if (adBlockOn && request != null) {
                    val host = request.url.host
                    if (host != null && isAdHost(host)) {
                        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                val u = url ?: return
                if (u.startsWith(START_ASSET)) {
                    tab.url = HOME
                } else if (isRealUrl(u)) {
                    tab.url = u
                }
                if (tab.id == activeId) updateChrome()
                saveTabsLater()
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url ?: return false
                val scheme = u.scheme ?: return false
                if (scheme == "blob") {
                    view?.evaluateJavascript("window.__kajalSaveBlob && window.__kajalSaveBlob(" + JSONObject.quote(u.toString()) + ", null)", null)
                    return true
                }
                if (scheme == "http" || scheme == "https" || scheme == "file" || scheme == "about" ||
                    scheme == "data" || scheme == "javascript"
                ) {
                    return false
                }
                try {
                    if (scheme == "intent") {
                        val i = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME)
                        startActivity(i)
                    } else {
                        startActivity(Intent(Intent.ACTION_VIEW, u))
                    }
                } catch (e: Exception) {
                    toast("No app found to open this link")
                }
                return true
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (view == null || request == null || error == null) return
                if (!request.isForMainFrame) return
                val code = error.errorCode
                if (code == WebViewClient.ERROR_HOST_LOOKUP || code == WebViewClient.ERROR_CONNECT ||
                    code == WebViewClient.ERROR_TIMEOUT || code == WebViewClient.ERROR_IO
                ) {
                    val failing = request.url.toString()
                    view.loadUrl(ERROR_ASSET + "#" + Uri.encode(failing) + "|" + Uri.encode(error.description.toString()))
                }
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                tab.loading = newProgress < 100
                if (tab.id == activeId) {
                    progress.progress = newProgress
                    updateChrome()
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                val u = view?.url ?: ""
                if (title != null && isRealUrl(u)) {
                    tab.title = title
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: WebChromeClient.FileChooserParams?
            ): Boolean {
                if (filePathCallback == null || fileChooserParams == null) return false
                fileCb?.onReceiveValue(null)
                fileCb = filePathCallback
                val ok = launchChooser(fileChooserParams)
                if (!ok) fileCb = null
                return ok
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread { handleWebPermission(request) }
            }

            override fun onShowCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customCb = callback
                (window.decorView as FrameLayout).addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
                applySystemUi(true)
            }

            override fun onHideCustomView() {
                hideCustomView()
            }
        }

        w.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            if (tab.id == activeId) onScrollDelta((scrollY - oldScrollY) / resources.displayMetrics.density)
        }
        w.addJavascriptInterface(Bridge(tab), "KajalBridge")
        if (docStart) {
            WebViewCompat.addDocumentStartJavaScript(w, scriptFor(), setOf("*"))
        }

        w.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                val nm = if (contentDisposition.isNullOrBlank()) "null"
                else JSONObject.quote(URLUtil.guessFileName(url, contentDisposition, mimeType))
                w.evaluateJavascript("window.__kajalSaveBlob && window.__kajalSaveBlob(" + JSONObject.quote(url) + ", " + nm + ")", null)
            } else {
                startDownload(tab, url, userAgent, contentDisposition, mimeType)
            }
        }

        w.setOnLongClickListener {
            val r = w.hitTestResult
            val extra = r.extra
            val type = r.type
            var handled = false
            if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE && extra != null) {
                linkMenu(tab, extra)
                handled = true
            } else if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                resolveLink(w, extra) { linkMenu(tab, it) }
                handled = true
            } else if (type == WebView.HitTestResult.IMAGE_TYPE && extra != null) {
                imageMenu(tab, extra)
                handled = true
            }
            handled
        }

        w.loadUrl(if (tab.url == HOME || tab.url.isBlank()) startUrl() else tab.url)
        tab.web = w
        return w
    }

    private fun isAdHost(host: String): Boolean {
        for (d in AD_HOSTS) {
            if (host == d || host.endsWith("." + d)) return true
        }
        return false
    }

    private fun resolveLink(w: WebView, fallback: String?, cb: (String) -> Unit) {
        val h = object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                val u = msg.data.getString("url") ?: fallback
                if (u != null) cb(u)
            }
        }
        w.requestFocusNodeHref(h.obtainMessage())
    }

    private fun hideCustomView() {
        val v = customView ?: return
        (window.decorView as FrameLayout).removeView(v)
        customView = null
        customCb?.onCustomViewHidden()
        customCb = null
        applySystemUi(barsHidden)
    }

    private fun handleWebPermission(req: PermissionRequest) {
        val need = mutableListOf<String>()
        val names = mutableListOf<String>()
        for (r in req.resources) {
            if (r == PermissionRequest.RESOURCE_AUDIO_CAPTURE) {
                need.add(Manifest.permission.RECORD_AUDIO)
                names.add("microphone")
            }
            if (r == PermissionRequest.RESOURCE_VIDEO_CAPTURE) {
                need.add(Manifest.permission.CAMERA)
                names.add("camera")
            }
        }
        if (need.isEmpty()) {
            req.deny()
            return
        }
        val host = req.origin.host ?: "This site"
        confirm("Permission request", "$host wants to use your " + names.joinToString(" and ") + ".", "Allow") {
            val missing = need.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isEmpty()) {
                req.grant(req.resources)
            } else {
                pendingPerm = req
                requestPermissions(missing.toTypedArray(), 2)
            }
        }
    }

    private fun startDownload(tab: TabState, url: String?, ua: String?, cd: String?, mime: String?) {
        if (url == null || !isRealUrl(url)) {
            toast("This download type is not supported")
            return
        }
        if (Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 3)
            return
        }
        try {
            val req = DownloadManager.Request(Uri.parse(url))
            if (mime != null) req.setMimeType(mime)
            val cookies = cookieManagerFor(tab).getCookie(url)
            if (cookies != null) req.addRequestHeader("Cookie", cookies)
            if (ua != null) req.addRequestHeader("User-Agent", ua)
            val ref = tab.web?.url
            if (ref != null && isRealUrl(ref)) req.addRequestHeader("Referer", ref)
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(url, cd, mime))
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(req)
            toast("Download started. Check your notifications.")
        } catch (e: Exception) {
            toast("Download failed")
        }
    }

    // ------------------------------------------------------------------ JS bridge (copy / share / blob downloads)

    inner class Bridge(private val tab: TabState) {
        private val files = HashMap<String, File>()
        private val outs = HashMap<String, FileOutputStream>()
        private val meta = HashMap<String, Pair<String, String>>()

        @JavascriptInterface
        fun copy(text: String) {
            runOnUiThread { copyText(text) }
        }

        @JavascriptInterface
        fun share(title: String, text: String, url: String) {
            runOnUiThread {
                val msg = if (url.isNotEmpty() && !text.contains(url)) {
                    if (text.isEmpty()) url else text + "\n" + url
                } else if (text.isNotEmpty()) text else url
                val i = Intent(Intent.ACTION_SEND)
                i.type = "text/plain"
                if (title.isNotEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, title)
                i.putExtra(Intent.EXTRA_TEXT, msg)
                try {
                    startActivity(Intent.createChooser(i, "Share"))
                } catch (e: Exception) {
                    toast("Cannot share")
                }
            }
        }

        @JavascriptInterface
        fun beginSave(name: String, mime: String): String {
            val id = System.currentTimeMillis().toString() + "_" + (Math.random() * 100000).toInt()
            val dir = File(cacheDir, "dl")
            dir.mkdirs()
            val f = File(dir, id)
            files[id] = f
            outs[id] = FileOutputStream(f)
            meta[id] = Pair(name, mime)
            return id
        }

        @JavascriptInterface
        fun chunk(id: String, data: String) {
            try {
                outs[id]?.write(Base64.decode(data, Base64.DEFAULT))
            } catch (e: Exception) {
            }
        }

        @JavascriptInterface
        fun finish(id: String) {
            try {
                outs[id]?.close()
            } catch (e: Exception) {
            }
            val f = files.remove(id)
            val m = meta.remove(id)
            outs.remove(id)
            if (f != null && m != null) saveDownloadedFile(f, m.first, m.second)
        }

        @JavascriptInterface
        fun scrollBy(dy: Double) {
            runOnUiThread { if (tab.id == activeId) onScrollDelta(dy.toFloat()) }
        }

        @JavascriptInterface
        fun typing(on: Boolean) {
            runOnUiThread {
                if (tab.id == activeId && store.autoHide && !barsHidden) {
                    if (on) setBarsVisible(false) else if (!keyboardOpen) setBarsVisible(true)
                }
            }
        }

        @JavascriptInterface
        fun fail(msg: String) {
            runOnUiThread { toast("Download failed") }
        }
    }

    private fun saveDownloadedFile(src: File, rawName: String, mime: String) {
        var name = rawName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (name.isBlank()) name = "download"
        if (!name.contains(".")) {
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            if (ext != null) name = name + "." + ext
        }
        var saved: Uri? = null
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues()
                v.put(MediaStore.Downloads.DISPLAY_NAME, name)
                v.put(MediaStore.Downloads.MIME_TYPE, mime)
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                v.put(MediaStore.Downloads.IS_PENDING, 1)
                val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                if (uri != null) {
                    val o = contentResolver.openOutputStream(uri)
                    if (o != null) {
                        o.use { out -> FileInputStream(src).use { ins -> ins.copyTo(out) } }
                    }
                    val done = ContentValues()
                    done.put(MediaStore.Downloads.IS_PENDING, 0)
                    contentResolver.update(uri, done, null, null)
                    saved = uri
                }
            } else {
                val dir = if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                else getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                if (dir != null) {
                    dir.mkdirs()
                    var target = File(dir, name)
                    var n = 1
                    while (target.exists()) {
                        val dot = name.lastIndexOf('.')
                        val base = if (dot > 0) name.substring(0, dot) else name
                        val ext = if (dot > 0) name.substring(dot) else ""
                        target = File(dir, base + " (" + n + ")" + ext)
                        n++
                    }
                    src.copyTo(target)
                    saved = FileProvider.getUriForFile(this, AUTH, target)
                }
            }
        } catch (e: Exception) {
            saved = null
        }
        src.delete()
        val result = saved
        runOnUiThread {
            if (result != null) showSaved(result, name, mime) else toast("Could not save the file")
        }
    }

    private fun showSaved(uri: Uri, name: String, mime: String) {
        AlertDialog.Builder(this, dialogTheme)
            .setTitle("Download complete")
            .setMessage(name + "\nSaved in your Downloads folder.")
            .setPositiveButton("Open") { _, _ -> openSaved(uri, mime) }
            .setNeutralButton("Share") { _, _ -> shareSaved(uri, mime) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun openSaved(uri: Uri, mime: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, mime)
            i.clipData = ClipData.newRawUri("file", uri)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(i)
        } catch (e: Exception) {
            toast("No app found to open this file")
        }
    }

    private fun shareSaved(uri: Uri, mime: String) {
        try {
            val i = Intent(Intent.ACTION_SEND)
            i.type = mime
            i.putExtra(Intent.EXTRA_STREAM, uri)
            i.clipData = ClipData.newRawUri("file", uri)
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, "Share file"))
        } catch (e: Exception) {
            toast("Cannot share this file")
        }
    }

    // ------------------------------------------------------------------ auto-hide toolbars

    private fun setBarsVisible(show: Boolean) {
        if (barsHidden) return
        if (show == !autoHidden) return
        if (!show && !store.autoHide) return
        autoHidden = !show
        lastToggle = SystemClock.uptimeMillis()
        scrollAccum = 0f
        topBar.animate().cancel()
        if (show) {
            handle.visibility = View.GONE
            topBar.visibility = View.VISIBLE
            topBar.translationY = -topBar.height.toFloat()
            topBar.animate().translationY(0f).setDuration(180L).start()
        } else {
            closeSuggestions()
            topBar.animate().translationY(-topBar.height.toFloat()).setDuration(160L).withEndAction {
                if (autoHidden) {
                    topBar.visibility = View.GONE
                    topBar.translationY = 0f
                    handle.visibility = View.VISIBLE
                }
            }.start()
        }
    }

    private fun onScrollDelta(dyDp: Float) {
        if (!store.autoHide || barsHidden) return
        if (SystemClock.uptimeMillis() - lastToggle < 450L) return
        if (addressBox.hasFocus() || findInput.hasFocus()) return
        if ((dyDp > 0f && scrollAccum < 0f) || (dyDp < 0f && scrollAccum > 0f)) scrollAccum = 0f
        scrollAccum += dyDp
        if (scrollAccum > 28f) {
            scrollAccum = 0f
            setBarsVisible(false)
        } else if (scrollAccum < -28f) {
            scrollAccum = 0f
            setBarsVisible(true)
        }
    }

    private fun watchKeyboard() {
        val decor = window.decorView
        decor.viewTreeObserver.addOnGlobalLayoutListener {
            val r = Rect()
            decor.getWindowVisibleDisplayFrame(r)
            val full = decor.rootView.height
            val open = full > 0 && (full - r.bottom) > full * 0.15f
            if (open != keyboardOpen) {
                keyboardOpen = open
                if (store.autoHide && !barsHidden) {
                    if (open && !addressBox.hasFocus() && !findInput.hasFocus()) setBarsVisible(false)
                    else if (!open) setBarsVisible(true)
                }
            }
        }
    }

    // ------------------------------------------------------------------ address suggestions

    private fun closeSuggestions() {
        sugPopup?.dismiss()
    }

    private fun goTo(url: String) {
        closeSuggestions()
        addressBox.clearFocus()
        hideKeyboard(addressBox)
        activeWeb()?.loadUrl(url)
    }

    private fun suggestionRow(res: Int, title: String, sub: String, onClick: () -> Unit): View {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(dp(14), 0, dp(14), 0)
        applyRipple(r, false)
        r.addView(iconView(res, pal.dim), lp(dp(16), dp(16)))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val t1 = textView(title, 13f, pal.text, false)
        t1.setSingleLine(true)
        t1.ellipsize = TextUtils.TruncateAt.END
        val t2 = textView(sub, 11f, pal.dim, false)
        t2.setSingleLine(true)
        t2.ellipsize = TextUtils.TruncateAt.END
        col.addView(t1, lp(MATCH, WRAP))
        col.addView(t2, lp(MATCH, WRAP))
        val cp = lp(0, WRAP, 1f)
        cp.leftMargin = dp(12)
        r.addView(col, cp)
        r.setOnClickListener { onClick() }
        return r
    }

    private fun updateSuggestions(q: String) {
        val query = q.trim()
        if (query.isEmpty() || !addressBox.hasFocus()) {
            closeSuggestions()
            return
        }
        val lower = query.lowercase()
        val found = ArrayList<Pair<String, String>>()
        for (b in bookmarks) {
            if (found.size >= 6) break
            if (b.title.lowercase().contains(lower) || b.url.lowercase().contains(lower)) found.add(Pair(b.title, b.url))
        }
        for (h in history) {
            if (found.size >= 6) break
            if ((h.title.lowercase().contains(lower) || h.url.lowercase().contains(lower)) &&
                found.none { it.second == h.url }
            ) {
                found.add(Pair(h.title, h.url))
            }
        }
        var box = sugBox
        if (box == null) {
            box = LinearLayout(this)
            box.orientation = LinearLayout.VERTICAL
            sugBox = box
        }
        box.removeAllViews()
        box.addView(
            suggestionRow(R.drawable.ic_search, "Search for \"" + query + "\"", Engines.names[store.engine]) { goTo(toUrl(query)) },
            lp(MATCH, dp(46))
        )
        for (f in found) {
            val title = if (f.first.isBlank()) pretty(f.second) else f.first
            box.addView(
                suggestionRow(R.drawable.ic_history, title, pretty(f.second)) { goTo(f.second) },
                lp(MATCH, dp(46))
            )
        }
        var pop = sugPopup
        if (pop == null) {
            pop = PopupWindow(box, addressPill.width, ViewGroup.LayoutParams.WRAP_CONTENT, false)
            pop.setBackgroundDrawable(rounded(pal.surface, dp(14).toFloat(), pal.divider, dp(1)))
            pop.elevation = dp(8).toFloat()
            pop.inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            sugPopup = pop
        }
        if (pop.isShowing) {
            pop.update(addressPill, 0, dp(4), addressPill.width, ViewGroup.LayoutParams.WRAP_CONTENT)
        } else {
            pop.showAsDropDown(addressPill, 0, dp(4))
        }
    }

    // ------------------------------------------------------------------ extra actions

    private fun shareCurrent(t: TabState) {
        if (t.url == HOME) {
            toast("Open a page first")
            return
        }
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TEXT, t.url)
        startActivity(Intent.createChooser(i, "Share link"))
    }

    private fun printPage() {
        val w = activeWeb() ?: return
        val raw = activeTab()?.title ?: ""
        val name = if (raw.isBlank()) "KAJAL page" else raw
        try {
            val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
            pm.print(name, w.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
        } catch (e: Exception) {
            toast("Printing is not available")
        }
    }

    private fun openWithOtherApp(t: TabState) {
        if (t.url == HOME) {
            toast("Open a page first")
            return
        }
        try {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(t.url)), "Open with"))
        } catch (e: Exception) {
            toast("No app found")
        }
    }

    private fun closeOtherTabs(keep: TabState) {
        for (o in tabs.filter { it.id != keep.id }) dropTab(o)
        selectTab(keep.id)
    }

    // ------------------------------------------------------------------ bookmarks & history

    private fun isBookmarked(url: String): Boolean = url != HOME && bookmarks.any { it.url == url }

    private fun toggleBookmark() {
        val t = activeTab() ?: return
        if (t.url == HOME) {
            toast("Open a page first")
            return
        }
        val existing = bookmarks.firstOrNull { it.url == t.url }
        if (existing != null) {
            bookmarks.remove(existing)
            toast("Bookmark removed")
        } else {
            bookmarks.add(0, Bookmark(if (t.title.isBlank()) pretty(t.url) else t.title, t.url))
            toast("Bookmark added")
        }
        store.saveBookmarks(bookmarks)
        updateChrome()
    }

    private fun addHistory(title: String, url: String) {
        if (history.isNotEmpty() && history[0].url == url) return
        history.add(0, HistoryItem(if (title.isBlank()) pretty(url) else title, url, System.currentTimeMillis()))
        while (history.size > 300) history.removeAt(history.size - 1)
        store.saveHistory(history)
    }

    // ------------------------------------------------------------------ find in page

    private fun openFind() {
        findBar.visibility = View.VISIBLE
        findInput.setText("")
        findInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(findInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeFind() {
        activeWeb()?.clearMatches()
        hideKeyboard(findInput)
        findBar.visibility = View.GONE
    }

    // ------------------------------------------------------------------ sheets & menus

    private fun showSheet(title: String?, build: (LinearLayout, Dialog) -> Unit): Dialog {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.background = topRounded(pal.surface, dp(24).toFloat())
        col.setPadding(dp(8), dp(10), dp(8), dp(16))

        val handle = View(this)
        handle.background = rounded(pal.divider, dp(2).toFloat())
        val hp = lp(dp(40), dp(4))
        hp.gravity = Gravity.CENTER_HORIZONTAL
        hp.bottomMargin = dp(10)
        col.addView(handle, hp)

        if (title != null) {
            val tt = textView(title, 18f, pal.text, true)
            tt.setPadding(dp(12), dp(4), dp(12), dp(10))
            col.addView(tt, lp(MATCH, WRAP))
        }
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(this)
        scroll.addView(body)
        col.addView(scroll, lp(MATCH, WRAP))
        build(body, d)
        d.setContentView(col)
        val win = d.window
        if (win != null) {
            win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            win.setGravity(Gravity.BOTTOM)
            win.setLayout(MATCH, WRAP)
            win.setWindowAnimations(android.R.style.Animation_InputMethod)
        }
        d.show()
        return d
    }

    private fun sheetRow(
        res: Int,
        label: String,
        trailing: String? = null,
        tint: Int = pal.icon,
        onClick: () -> Unit
    ): View {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(dp(14), 0, dp(14), 0)
        applyRipple(r, false)
        r.addView(iconView(res, tint), lp(dp(22), dp(22)))
        val tv = textView(label, 15f, if (tint == pal.danger) pal.danger else pal.text, false)
        val tp = lp(0, WRAP, 1f)
        tp.leftMargin = dp(16)
        r.addView(tv, tp)
        if (trailing != null) r.addView(textView(trailing, 13f, pal.dim, false), lp(WRAP, WRAP))
        r.setOnClickListener { onClick() }
        r.layoutParams = lp(MATCH, dp(52))
        return r
    }

    private fun tile(res: Int, label: String, active: Boolean, enabled: Boolean, onClick: () -> Unit): View {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.gravity = Gravity.CENTER_HORIZONTAL
        c.setPadding(0, dp(6), 0, dp(6))
        val iv = iconView(res, if (active) Color.WHITE else pal.accent)
        iv.background = oval(if (active) pal.accent else pal.surface2)
        iv.setPadding(dp(13), dp(13), dp(13), dp(13))
        c.addView(iv, lp(dp(48), dp(48)))
        val tv = textView(label, 11f, pal.text, false)
        tv.gravity = Gravity.CENTER
        val tp = lp(WRAP, WRAP)
        tp.topMargin = dp(6)
        c.addView(tv, tp)
        c.alpha = if (enabled) 1f else 0.35f
        if (enabled) c.setOnClickListener { onClick() }
        return c
    }

    private fun addGrid(body: LinearLayout, items: List<MenuTile>) {
        for (chunk in items.chunked(4)) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            for (m in chunk) row.addView(tile(m.res, m.label, m.active, m.enabled, m.action), lp(0, WRAP, 1f))
            for (k in chunk.size until 4) row.addView(View(this), lp(0, 1, 1f))
            body.addView(row, lp(MATCH, WRAP))
        }
    }

    private fun showMenu() {
        val t = activeTab() ?: return
        closeSuggestions()
        showSheet(null) { body, d ->
            val w = t.web
            val marked = isBookmarked(t.url)

            // quick navigation row
            val nav = LinearLayout(this)
            nav.orientation = LinearLayout.HORIZONTAL
            nav.addView(tile(R.drawable.ic_back, "Back", false, w != null && w.canGoBack()) {
                d.dismiss()
                w?.goBack()
            }, lp(0, WRAP, 1f))
            nav.addView(tile(R.drawable.ic_forward, "Forward", false, w != null && w.canGoForward()) {
                d.dismiss()
                w?.goForward()
            }, lp(0, WRAP, 1f))
            nav.addView(tile(if (t.loading) R.drawable.ic_close else R.drawable.ic_refresh, if (t.loading) "Stop" else "Refresh", false, true) {
                d.dismiss()
                if (t.loading) w?.stopLoading() else w?.reload()
            }, lp(0, WRAP, 1f))
            nav.addView(tile(if (marked) R.drawable.ic_star_fill else R.drawable.ic_star, if (marked) "Saved" else "Bookmark", marked, true) {
                d.dismiss()
                toggleBookmark()
            }, lp(0, WRAP, 1f))
            nav.addView(tile(R.drawable.ic_share, "Share", false, true) {
                d.dismiss()
                shareCurrent(t)
            }, lp(0, WRAP, 1f))
            body.addView(nav, lp(MATCH, WRAP))

            val line = View(this)
            line.setBackgroundColor(pal.divider)
            val lineLp = lp(MATCH, 1)
            lineLp.setMargins(dp(8), dp(4), dp(8), dp(4))
            body.addView(line, lineLp)

            addGrid(body, listOf(
                MenuTile(R.drawable.ic_add, "New Tab") { d.dismiss(); newIsolatedTab() },
                MenuTile(R.drawable.ic_add, "Same Session") { d.dismiss(); openTab(t.sessionId) },
                MenuTile(R.drawable.ic_shield, "Sessions") { d.dismiss(); showSessions() },
                MenuTile(R.drawable.ic_tabs, "Tabs (" + tabs.size + ")") { d.dismiss(); showTabs() },
                MenuTile(R.drawable.ic_bookmark, "Bookmarks") { d.dismiss(); showBookmarks() },
                MenuTile(R.drawable.ic_history, "History") { d.dismiss(); showHistory() },
                MenuTile(R.drawable.ic_download, "Downloads") {
                    d.dismiss()
                    try {
                        startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
                    } catch (e: Exception) {
                        toast("Downloads app not found")
                    }
                },
                MenuTile(R.drawable.ic_search, "Find in Page") { d.dismiss(); openFind() },
                MenuTile(R.drawable.ic_desktop, "Desktop Site", active = t.desktop) {
                    d.dismiss()
                    t.desktop = !t.desktop
                    val ww = t.web
                    if (ww != null) {
                        applyMode(t, ww)
                        ww.reload()
                    }
                    saveTabs()
                },
                MenuTile(R.drawable.ic_fullscreen, "Full Screen", active = barsHidden) {
                    d.dismiss()
                    setFullScreen(!barsHidden)
                },
                MenuTile(R.drawable.ic_print, "Print / PDF") { d.dismiss(); printPage() },
                MenuTile(R.drawable.ic_browser, "Open With") { d.dismiss(); openWithOtherApp(t) },
                MenuTile(R.drawable.ic_eye, "Keep Awake", active = store.keepAwake) {
                    d.dismiss()
                    store.keepAwake = !store.keepAwake
                    if (store.keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    toast(if (store.keepAwake) "Screen will stay on" else "Screen can sleep again")
                },
                MenuTile(R.drawable.ic_home, "Home") { d.dismiss(); activeWeb()?.loadUrl(startUrl()) },
                MenuTile(R.drawable.ic_copy, "Copy Link") { d.dismiss(); copyText(t.url) },
                MenuTile(R.drawable.ic_settings, "Settings") { d.dismiss(); showSettings() }
            ))

            body.addView(sheetRow(R.drawable.ic_edit, "Rename / Session Options") {
                d.dismiss()
                showSessionOptions(sessionOf(t))
            })
            body.addView(sheetRow(R.drawable.ic_copy, "Duplicate Tab") {
                d.dismiss()
                openTab(t.sessionId, t.url)
            })
            if (tabs.size > 1) {
                body.addView(sheetRow(R.drawable.ic_close, "Close Other Tabs") {
                    d.dismiss()
                    yesNo("Close other tabs?", "All tabs except \"" + sessionOf(t).name + "\" will be closed.", null) {
                        closeOtherTabs(t)
                    }
                })
            }
            body.addView(sheetRow(R.drawable.ic_close, "Close Tab") {
                d.dismiss()
                confirmCloseTab(t)
            })
        }
    }

    private fun copyText(text: String) {
        val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("link", text))
        toast("Copied to clipboard")
    }

    private fun showTabs() {
        showSheet("Tabs (" + tabs.size + ")") { body, d ->
            for (t in tabs.toList()) {
                val s = sessionOf(t)
                val r = LinearLayout(this)
                r.orientation = LinearLayout.HORIZONTAL
                r.gravity = Gravity.CENTER_VERTICAL
                r.setPadding(dp(14), 0, dp(6), 0)
                applyRipple(r, false)
                val dot = View(this)
                dot.background = oval(s.color)
                r.addView(dot, lp(dp(12), dp(12)))
                val col = LinearLayout(this)
                col.orientation = LinearLayout.VERTICAL
                col.addView(textView(s.name, 14f, pal.text, true), lp(WRAP, WRAP))
                val sub = if (t.title.isNotBlank()) t.title else if (t.url == HOME) "New Tab" else pretty(t.url)
                val subTv = textView(sub, 12f, pal.dim, false)
                subTv.setSingleLine(true)
                subTv.ellipsize = TextUtils.TruncateAt.END
                col.addView(subTv, lp(WRAP, WRAP))
                val cp = lp(0, WRAP, 1f)
                cp.leftMargin = dp(14)
                r.addView(col, cp)
                val x = iconView(R.drawable.ic_close, pal.dim)
                x.setPadding(dp(11), dp(11), dp(11), dp(11))
                applyRipple(x, true)
                x.setOnClickListener {
                    d.dismiss()
                    confirmCloseTab(t, true)
                }
                r.addView(x, lp(dp(44), dp(44)))
                r.setOnClickListener {
                    d.dismiss()
                    selectTab(t.id)
                }
                body.addView(r, lp(MATCH, dp(58)))
            }
            body.addView(sheetRow(R.drawable.ic_add, "New Tab") {
                d.dismiss()
                newIsolatedTab()
            })
        }
    }

    private fun showSessions() {
        showSheet("Sessions") { body, d ->
            for (s in sessions.toList()) {
                val n = tabs.count { it.sessionId == s.id }
                val r = LinearLayout(this)
                r.orientation = LinearLayout.HORIZONTAL
                r.gravity = Gravity.CENTER_VERTICAL
                r.setPadding(dp(14), 0, dp(6), 0)
                applyRipple(r, false)
                val dot = View(this)
                dot.background = oval(s.color)
                r.addView(dot, lp(dp(12), dp(12)))
                val col = LinearLayout(this)
                col.orientation = LinearLayout.VERTICAL
                col.addView(textView(s.name, 14f, pal.text, true), lp(WRAP, WRAP))
                val label = if (n == 0) "No open tabs" else if (n == 1) "1 open tab" else "$n open tabs"
                col.addView(textView(label, 12f, pal.dim, false), lp(WRAP, WRAP))
                val cp = lp(0, WRAP, 1f)
                cp.leftMargin = dp(14)
                r.addView(col, cp)
                val del = iconView(R.drawable.ic_delete, pal.dim)
                del.setPadding(dp(11), dp(11), dp(11), dp(11))
                applyRipple(del, true)
                del.setOnClickListener {
                    confirm(
                        "Delete session?",
                        "\"" + s.name + "\" will be removed together with its tabs. You will be signed out of every site in this session.",
                        "Delete"
                    ) {
                        d.dismiss()
                        deleteSession(s)
                    }
                }
                r.addView(del, lp(dp(44), dp(44)))
                r.setOnClickListener {
                    d.dismiss()
                    openTab(s.id)
                }
                body.addView(r, lp(MATCH, dp(58)))
            }
            body.addView(sheetRow(R.drawable.ic_add, "New Session") {
                d.dismiss()
                newIsolatedTab()
            })
        }
    }

    private fun showSessionOptions(s: Session) {
        showSheet(s.name) { body, d ->
            body.addView(sheetRow(R.drawable.ic_edit, "Rename Session") {
                d.dismiss()
                renameSession(s)
            })
            body.addView(sheetRow(R.drawable.ic_palette, "Change Color") {
                d.dismiss()
                pickColor(s)
            })
            body.addView(sheetRow(R.drawable.ic_add, "New Tab in This Session") {
                d.dismiss()
                openTab(s.id)
            })
            body.addView(sheetRow(R.drawable.ic_refresh, "Clear Session Data") {
                d.dismiss()
                confirm("Clear session data?", "This signs you out of every site in \"" + s.name + "\".", "Clear") {
                    clearSessionData(s)
                }
            })
            body.addView(sheetRow(R.drawable.ic_delete, "Delete Session", null, pal.danger) {
                d.dismiss()
                confirm("Delete session?", "\"" + s.name + "\" and all of its tabs will be removed.", "Delete") {
                    deleteSession(s)
                }
            })
        }
    }

    private fun renameSession(s: Session) {
        val input = EditText(this)
        input.setText(s.name)
        input.setSelection(s.name.length)
        input.setSingleLine(true)
        input.setTextColor(pal.text)
        val box = FrameLayout(this)
        box.setPadding(dp(22), dp(8), dp(22), 0)
        box.addView(input, FrameLayout.LayoutParams(MATCH, WRAP))
        AlertDialog.Builder(this, dialogTheme)
            .setTitle("Rename Tab")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val n = input.text.toString().trim()
                if (n.isNotEmpty()) {
                    s.name = n
                    saveSessions()
                    renderTabs()
                }
            }
            .setNeutralButton("More") { _, _ -> showSessionOptions(s) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickColor(s: Session) {
        showSheet("Session Color") { body, d ->
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER
            row.setPadding(0, dp(8), 0, dp(12))
            for (c in SessionColors.all) {
                val sw = View(this)
                val g = oval(c)
                if (c == s.color) g.setStroke(dp(3), pal.text)
                sw.background = g
                val p = lp(dp(30), dp(30))
                p.setMargins(dp(5), 0, dp(5), 0)
                sw.setOnClickListener {
                    s.color = c
                    saveSessions()
                    renderTabs()
                    d.dismiss()
                }
                row.addView(sw, p)
            }
            body.addView(row, lp(MATCH, WRAP))
        }
    }

    private fun showBookmarks() {
        showSheet("Bookmarks") { body, d ->
            if (bookmarks.isEmpty()) {
                val e = textView("No bookmarks yet. Tap the star in the address bar to add one.", 14f, pal.dim, false)
                e.setPadding(dp(14), dp(8), dp(14), dp(16))
                body.addView(e, lp(MATCH, WRAP))
            }
            for (b in bookmarks.toList()) {
                val r = LinearLayout(this)
                r.orientation = LinearLayout.HORIZONTAL
                r.gravity = Gravity.CENTER_VERTICAL
                r.setPadding(dp(14), 0, dp(6), 0)
                applyRipple(r, false)
                r.addView(iconView(R.drawable.ic_bookmark, pal.accent), lp(dp(20), dp(20)))
                val col = LinearLayout(this)
                col.orientation = LinearLayout.VERTICAL
                val t1 = textView(b.title, 14f, pal.text, true)
                t1.setSingleLine(true)
                t1.ellipsize = TextUtils.TruncateAt.END
                val t2 = textView(pretty(b.url), 12f, pal.dim, false)
                t2.setSingleLine(true)
                t2.ellipsize = TextUtils.TruncateAt.END
                col.addView(t1, lp(WRAP, WRAP))
                col.addView(t2, lp(WRAP, WRAP))
                val cp = lp(0, WRAP, 1f)
                cp.leftMargin = dp(14)
                r.addView(col, cp)
                val del = iconView(R.drawable.ic_delete, pal.dim)
                del.setPadding(dp(11), dp(11), dp(11), dp(11))
                applyRipple(del, true)
                del.setOnClickListener {
                    bookmarks.remove(b)
                    store.saveBookmarks(bookmarks)
                    updateChrome()
                    d.dismiss()
                    showBookmarks()
                }
                r.addView(del, lp(dp(44), dp(44)))
                r.setOnClickListener {
                    d.dismiss()
                    activeWeb()?.loadUrl(b.url)
                }
                body.addView(r, lp(MATCH, dp(58)))
            }
        }
    }

    private fun showHistory() {
        showSheet("History") { body, d ->
            if (history.isEmpty()) {
                val e = textView("Your browsing history is empty.", 14f, pal.dim, false)
                e.setPadding(dp(14), dp(8), dp(14), dp(16))
                body.addView(e, lp(MATCH, WRAP))
            } else {
                body.addView(sheetRow(R.drawable.ic_delete, "Clear History", null, pal.danger) {
                    history.clear()
                    store.saveHistory(history)
                    d.dismiss()
                    toast("History cleared")
                })
            }
            for (h in history.take(100)) {
                val r = LinearLayout(this)
                r.orientation = LinearLayout.VERTICAL
                r.gravity = Gravity.CENTER_VERTICAL
                r.setPadding(dp(14), 0, dp(14), 0)
                applyRipple(r, false)
                val t1 = textView(h.title, 14f, pal.text, true)
                t1.setSingleLine(true)
                t1.ellipsize = TextUtils.TruncateAt.END
                val t2 = textView(pretty(h.url), 12f, pal.dim, false)
                t2.setSingleLine(true)
                t2.ellipsize = TextUtils.TruncateAt.END
                r.addView(t1, lp(MATCH, WRAP))
                r.addView(t2, lp(MATCH, WRAP))
                r.setOnClickListener {
                    d.dismiss()
                    activeWeb()?.loadUrl(h.url)
                }
                body.addView(r, lp(MATCH, dp(58)))
            }
        }
    }

    private fun showSettings() {
        val themeNames = listOf("System default", "Light", "Dark")
        val zooms = intArrayOf(80, 90, 100, 115, 130, 150)
        showSheet("Settings") { body, d ->
            body.addView(sheetRow(R.drawable.ic_search, "Search Engine", Engines.names[store.engine]) {
                d.dismiss()
                AlertDialog.Builder(this, dialogTheme)
                    .setTitle("Search Engine")
                    .setItems(Engines.names.toTypedArray()) { _, i ->
                        store.engine = i
                        toast("Search engine: " + Engines.names[i])
                    }
                    .show()
            })
            body.addView(sheetRow(R.drawable.ic_palette, "Theme", themeNames[store.theme]) {
                d.dismiss()
                AlertDialog.Builder(this, dialogTheme)
                    .setTitle("Theme")
                    .setItems(themeNames.toTypedArray()) { _, i ->
                        store.theme = i
                        recreate()
                    }
                    .show()
            })
            body.addView(sheetRow(R.drawable.ic_desktop, "Dark Mode for Web Pages", if (store.forceDark) "On" else "Off") {
                d.dismiss()
                store.forceDark = !store.forceDark
                for (t in tabs) {
                    val w = t.web
                    if (w != null) applyMode(t, w)
                }
                toast("Dark mode for web pages: " + (if (store.forceDark) "On" else "Off"))
            })
            body.addView(sheetRow(R.drawable.ic_textsize, "Text Size", store.textZoom.toString() + "%") {
                d.dismiss()
                AlertDialog.Builder(this, dialogTheme)
                    .setTitle("Text Size")
                    .setItems(zooms.map { it.toString() + "%" }.toTypedArray()) { _, i ->
                        store.textZoom = zooms[i]
                        for (t in tabs) {
                            val w = t.web
                            if (w != null) applyMode(t, w)
                        }
                    }
                    .show()
            })
            body.addView(sheetRow(R.drawable.ic_fullscreen, "Auto-Hide Toolbars", if (store.autoHide) "On" else "Off") {
                d.dismiss()
                store.autoHide = !store.autoHide
                if (!store.autoHide) setBarsVisible(true)
                toast("Auto-hide toolbars " + (if (store.autoHide) "on" else "off"))
            })
            body.addView(sheetRow(R.drawable.ic_textsize, "Compact Message Box", if (store.compactBox) "On" else "Off") {
                d.dismiss()
                store.compactBox = !store.compactBox
                pushCompact()
                toast("Compact message box " + (if (store.compactBox) "on" else "off"))
            })
            body.addView(sheetRow(R.drawable.ic_shield, "Keep Login After Closing Tab", if (store.keepSessions) "On" else "Off") {
                d.dismiss()
                store.keepSessions = !store.keepSessions
                toast(if (store.keepSessions) "Closed tabs keep their login (Sessions list)" else "Closing a tab also removes its login")
            })
            body.addView(sheetRow(R.drawable.ic_block, "Block Ads & Trackers", if (store.adBlock) "On" else "Off") {
                d.dismiss()
                store.adBlock = !store.adBlock
                adBlockOn = store.adBlock
                toast("Ad blocking " + (if (store.adBlock) "on. Reload pages to apply." else "off"))
            })
            body.addView(sheetRow(R.drawable.ic_shield, "Startup Animation", if (store.splash) "On" else "Off") {
                d.dismiss()
                store.splash = !store.splash
                toast("Startup animation " + (if (store.splash) "on" else "off"))
            })
            body.addView(sheetRow(R.drawable.ic_refresh, "Clear Cache") {
                d.dismiss()
                for (t in tabs) t.web?.clearCache(true)
                toast("Cache cleared")
            })
            body.addView(sheetRow(R.drawable.ic_delete, "Clear Browsing History") {
                d.dismiss()
                history.clear()
                store.saveHistory(history)
                toast("History cleared")
            })
            body.addView(sheetRow(R.drawable.ic_shield, "About KAJAL \uD83D\uDC9D", "v3.3") {
                d.dismiss()
                toast("Every tab keeps its own login")
            })
        }
    }

    private fun linkMenu(tab: TabState, url: String) {
        AlertDialog.Builder(this, dialogTheme)
            .setTitle(pretty(url))
            .setItems(arrayOf("Open in New Tab", "Open in New Session", "Copy Link", "Share Link")) { _, i ->
                when (i) {
                    0 -> openTab(tab.sessionId, url)
                    1 -> {
                        val s = newSession()
                        openTab(s.id, url)
                    }
                    2 -> copyText(url)
                    3 -> {
                        val share = Intent(Intent.ACTION_SEND)
                        share.type = "text/plain"
                        share.putExtra(Intent.EXTRA_TEXT, url)
                        startActivity(Intent.createChooser(share, "Share link"))
                    }
                }
            }
            .show()
    }

    private fun imageMenu(tab: TabState, url: String) {
        AlertDialog.Builder(this, dialogTheme)
            .setTitle("Image")
            .setItems(arrayOf("Download Image", "Open Image in New Tab", "Copy Image Address")) { _, i ->
                when (i) {
                    0 -> startDownload(tab, url, tab.web?.settings?.userAgentString, null, null)
                    1 -> openTab(tab.sessionId, url)
                    2 -> copyText(url)
                }
            }
            .show()
    }
}
