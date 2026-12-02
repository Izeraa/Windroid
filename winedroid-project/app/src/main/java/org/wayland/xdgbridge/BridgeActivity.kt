package org.wayland.xdgbridge

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.wayland.commoncore.ModelCatalog
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max

class BridgeActivity : AppCompatActivity() {

    private enum class HomeTab {
        MAIN,
        WINDOWS,
        LINUX,
        SYSTEM
    }

    companion object {
        private const val LLAMAFILE_VERSION = "0.10.6"
        private const val LLAMAFILE_BASE_URL =
            "https://github.com/mozilla-ai/llamafile/releases/download/$LLAMAFILE_VERSION"
        private const val TERMUX_PACKAGE = "com.termux"
        private const val TERMUX_SERVICE = "com.termux.app.RunCommandService"
        private const val TERMUX_PERMISSION = "com.termux.permission.RUN_COMMAND"
        private const val REQUEST_TERMUX_PERMISSION = 9001
        private const val REQUEST_STORAGE_PERMISSION = 9002
        private const val REQUEST_NOTIFICATION_PERMISSION = 9003
    }

    private val qwenPresets = ModelCatalog.qwenPresets
    private val hardwareOptions = ModelCatalog.hardwareOptions
    private val perfOptions = ModelCatalog.perfOptions
    private val runModeOptions = ModelCatalog.runModeOptions

    private lateinit var waylandRootDir: File
    private lateinit var brainsDir: File
    private lateinit var modelsDir: File

    // Header / Sistema
    private lateinit var storagePathText: TextView
    private lateinit var btnGrantStorage: Button
    private lateinit var backgroundStatusText: TextView
    private lateinit var btnToggleWakeLock: Button
    private lateinit var btnBatteryExempt: Button
    private lateinit var topExposeLanCheck: CheckBox
    private lateinit var topUbuntuPortInput: EditText
    private lateinit var btnTopExposeLan: Button
    private lateinit var topLanStatusText: TextView

    // Abas
    private var activeTab: HomeTab = HomeTab.MAIN
    private lateinit var btnTabMain: Button
    private lateinit var btnTabWindows: Button
    private lateinit var btnTabLinux: Button
    private lateinit var btnTabSystem: Button
    private lateinit var tabMainContainer: LinearLayout
    private lateinit var tabWindowsContainer: LinearLayout
    private lateinit var tabLinuxContainer: LinearLayout
    private lateinit var tabSystemContainer: LinearLayout

    // Aba Principal: 1. Ligar Cérebro (.llamafile)
    private lateinit var downloadedLlmsContainer: LinearLayout
    private lateinit var selectedDownloadedText: TextView
    private lateinit var detectedEndpointText: TextView
    private lateinit var btnStartServer: Button
    private lateinit var btnOpenQwenBrowser: Button
    private lateinit var brainWebUrlInput: EditText

    // Aba Principal: 2. GitHub Importer & Aplicativos Criados
    private lateinit var githubUrlInput: EditText
    private lateinit var appNameInput: EditText
    private lateinit var instructionsInput: EditText
    private lateinit var importStatusText: TextView
    private lateinit var importProgress: ProgressBar
    private lateinit var appsListContainer: LinearLayout

    // Aba Principal: 3. Baixar + Empacotar Cérebro (.llamafile)
    private lateinit var brainUrlInput: EditText
    private lateinit var brainStatusText: TextView
    private lateinit var brainProgress: ProgressBar

    // Aba Windows
    private lateinit var wineExeInput: EditText
    private lateinit var wineStatusText: TextView
    private lateinit var wineAppsListContainer: LinearLayout
    private var selectedWineRendererIndex = 0
    private var selectedWineResIndex = 0

    // Aba Linux
    private lateinit var linuxProgramInput: EditText
    private lateinit var linuxStatusText: TextView
    private lateinit var linuxAppsListContainer: LinearLayout
    private var selectedLinuxAbiIndex = 0

    // Aba Sistema / Ubuntu / Termux
    private lateinit var ubuntuExposeLanCheck: CheckBox
    private lateinit var ubuntuPortInput: EditText
    private lateinit var ubuntuLanStatusText: TextView
    private lateinit var btnExposeUbuntuPort: Button
    private lateinit var termuxStatusText: TextView
    private lateinit var termuxCommandInput: EditText
    private lateinit var termuxOutputText: TextView

    private var selectedPresetIndex = 0
    private var selectedHardwareIndex = 0
    private var selectedPerfIndex = 0
    private var selectedRunModeIndex = 0
    private var selectedUbuntuGpuIndex = 0
    private var ubuntuExposeLan = false
    private var ubuntuPort = 8080
    private var syncingLanControls = false
    private var detectedLlamafilePort: Int? = null
    private var lastAutoDetectedUrl: String = ""
    private var selectedDownloadedFile: File? = null
    private var pendingTermuxCmd: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        initStorageDirectories()
        BridgeSessionService.ensureRunning(this)
        requestBackgroundNotificationIfNeeded()

        setContentView(buildHomeUi())
        applyActiveTabUi()
        refreshStorageBanner()
        refreshBackgroundBanner()
        refreshDownloadedLlms()
        refreshAppsList()
        refreshWineExeList()
        refreshLinuxProgramsList()
        refreshTermuxStatus()
        refreshDetectedEndpointAsync(showToast = false)
    }

    override fun onResume() {
        super.onResume()
        initStorageDirectories()
        BridgeSessionService.ensureRunning(this)
        if (::storagePathText.isInitialized) refreshStorageBanner()
        if (::backgroundStatusText.isInitialized) refreshBackgroundBanner()
        if (::ubuntuLanStatusText.isInitialized) refreshUbuntuLanStatus()
        refreshDetectedEndpointAsync(showToast = false)
        if (::downloadedLlmsContainer.isInitialized) refreshDownloadedLlms()
        if (::brainStatusText.isInitialized && brainProgress.visibility != View.VISIBLE) {
            brainStatusText.text = getSavedBrainsSummary()
        }
        if (::appsListContainer.isInitialized) refreshAppsList()
        if (::wineAppsListContainer.isInitialized) refreshWineExeList()
        if (::linuxAppsListContainer.isInitialized) refreshLinuxProgramsList()
        if (::termuxStatusText.isInitialized) refreshTermuxStatus()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_TERMUX_PERMISSION) {
            refreshTermuxStatus()
            val cmd = pendingTermuxCmd
            pendingTermuxCmd = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (!cmd.isNullOrBlank()) {
                    dispatchTermuxRunCommand(cmd)
                }
            } else if (!cmd.isNullOrBlank()) {
                showTermuxPermissionHelpDialog(cmd)
            }
        } else if (requestCode == REQUEST_STORAGE_PERMISSION) {
            initStorageDirectories()
            if (::storagePathText.isInitialized) refreshStorageBanner()
            if (::downloadedLlmsContainer.isInitialized) refreshDownloadedLlms()
            if (::brainStatusText.isInitialized) brainStatusText.text = getSavedBrainsSummary()
            if (::appsListContainer.isInitialized) refreshAppsList()
            if (::wineAppsListContainer.isInitialized) refreshWineExeList()
            if (::linuxAppsListContainer.isInitialized) refreshLinuxProgramsList()
        }
    }

    private fun hasSharedStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun resolveWaylandRootDir(): File {
        if (hasSharedStoragePermission()) {
            val extRoot = Environment.getExternalStorageDirectory()
            if (extRoot != null) {
                val candidate = File(extRoot, "WaylandDroid")
                if (candidate.exists() || candidate.mkdirs()) {
                    if (candidate.canWrite()) return candidate
                }
            }
        }
        val appExt = getExternalFilesDir(null)
        if (appExt != null) {
            val fallbackExt = File(appExt, "WaylandDroid")
            if (fallbackExt.exists() || fallbackExt.mkdirs()) {
                return fallbackExt
            }
        }
        return File(filesDir, "WaylandDroid").apply { mkdirs() }
    }

    private fun initStorageDirectories() {
        waylandRootDir = resolveWaylandRootDir()
        brainsDir = File(waylandRootDir, ".brains").apply { mkdirs() }
        modelsDir = File(brainsDir, "models").apply { mkdirs() }
        File(waylandRootDir, "wine-apps").mkdirs()
        File(waylandRootDir, "linux-apps").mkdirs()
        seedStarterAppsIfNeeded()
    }

    private fun refreshStorageBanner() {
        val usingSharedRoot = waylandRootDir.absolutePath.endsWith("/WaylandDroid") &&
            !waylandRootDir.absolutePath.contains("/Android/data/") &&
            !waylandRootDir.absolutePath.contains("/data/user/")
        if (usingSharedRoot) {
            storagePathText.text = "Pasta raiz ativa: ${waylandRootDir.absolutePath}"
            btnGrantStorage.visibility = View.GONE
        } else {
            storagePathText.text =
                "Pasta temporária: ${waylandRootDir.absolutePath}\nLibere acesso para salvar direto em /storage/emulated/0/WaylandDroid"
            btnGrantStorage.visibility = View.VISIBLE
        }
    }

    private fun requestSharedStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (_: Exception) {
                    Toast.makeText(
                        this,
                        "Abra Configurações > Apps > WineDroid > Acesso a todos os arquivos.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ),
                REQUEST_STORAGE_PERMISSION
            )
        }
    }

    private fun requestBackgroundNotificationIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQUEST_NOTIFICATION_PERMISSION
                )
            }
        }
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(packageName)
        } catch (_: Exception) {
            false
        }
    }

    private fun requestIgnoreBatteryOptimization() {
        try {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Abra Configurações > Apps > WineDroid > Bateria > Sem restrições.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun refreshBackgroundBanner() {
        val daemon = if (BridgeSessionService.isServiceRunning) "2º Plano ATIVO" else "Iniciando 2º plano..."
        val wl = if (BridgeSessionService.isWakeLockHeld) "WakeLock ON" else "WakeLock OFF"
        val srv = if (BridgeSessionService.isServerRunning) " · Cérebro rodando (:${BridgeSessionService.serverPort})" else " · Pronto para :8080"
        val lan = if (BridgeSessionService.isForwarderRunning) " · LAN EXPOSTA :${BridgeSessionService.forwarderPublicPort}" else ""
        val bat = if (isIgnoringBatteryOptimizations()) "Bateria: Sem restrições ✓" else "Bateria: Toque para liberar"
        backgroundStatusText.text = "$daemon · $wl$srv$lan\n$bat (orquestrador, Ubuntu PRoot e Wine/Box64 em 2º plano)"
        btnToggleWakeLock.text = if (BridgeSessionService.isWakeLockHeld) "WakeLock: ATIVO" else "Ativar WakeLock"
        btnBatteryExempt.visibility = if (isIgnoringBatteryOptimizations()) View.GONE else View.VISIBLE
        if (::btnTopExposeLan.isInitialized) {
            if (BridgeSessionService.isForwarderRunning) {
                btnTopExposeLan.text = "Fechar Rede :${BridgeSessionService.forwarderPublicPort}"
                btnTopExposeLan.background = buttonDrawable("#DC2626")
            } else {
                btnTopExposeLan.text = "Expor na Rede"
                btnTopExposeLan.background = buttonDrawable("#2563EB")
            }
        }
        if (::ubuntuLanStatusText.isInitialized || ::topLanStatusText.isInitialized) {
            refreshUbuntuLanStatus()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun cardDrawable(bgHex: String = "#1E293B", borderHex: String = "#334155"): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            setStroke(dp(1), Color.parseColor(borderHex))
            cornerRadius = dp(12).toFloat()
        }
    }

    private fun buttonDrawable(bgHex: String): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(8).toFloat()
        }
    }

    private fun styleInput(edit: EditText, hintText: String) {
        edit.hint = hintText
        edit.setHintTextColor(Color.parseColor("#64748B"))
        edit.setTextColor(Color.parseColor("#F8FAFC"))
        edit.textSize = 13f
        edit.setPadding(dp(12), dp(10), dp(12), dp(10))
        edit.background = cardDrawable("#0F172A", "#334155")
    }

    private fun makeDarkSpinnerAdapter(items: List<String>): ArrayAdapter<String> {
        return object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#F8FAFC"))
                view.textSize = 12f
                return view
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getDropDownView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#F8FAFC"))
                view.setBackgroundColor(Color.parseColor("#0F172A"))
                view.setPadding(dp(12), dp(10), dp(12), dp(10))
                view.textSize = 12f
                return view
            }
        }
    }

    private fun makeCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable()
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14)
            }
        }
    }

    private fun makeSectionTitle(title: String, subtitle: String? = null): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@BridgeActivity).apply {
                text = title
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
            })
            if (subtitle != null) {
                addView(TextView(this@BridgeActivity).apply {
                    text = subtitle
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 12f
                    setPadding(0, dp(2), 0, dp(10))
                })
            }
        }
    }

    private fun applyActiveTabUi() {
        tabMainContainer.visibility = if (activeTab == HomeTab.MAIN) View.VISIBLE else View.GONE
        tabWindowsContainer.visibility = if (activeTab == HomeTab.WINDOWS) View.VISIBLE else View.GONE
        tabLinuxContainer.visibility = if (activeTab == HomeTab.LINUX) View.VISIBLE else View.GONE
        tabSystemContainer.visibility = if (activeTab == HomeTab.SYSTEM) View.VISIBLE else View.GONE

        btnTabMain.background = buttonDrawable(if (activeTab == HomeTab.MAIN) "#7C3AED" else "#1E293B")
        btnTabMain.setTextColor(Color.parseColor(if (activeTab == HomeTab.MAIN) "#FFFFFF" else "#CBD5E1"))

        btnTabWindows.background = buttonDrawable(if (activeTab == HomeTab.WINDOWS) "#EA580C" else "#1E293B")
        btnTabWindows.setTextColor(Color.parseColor(if (activeTab == HomeTab.WINDOWS) "#FFFFFF" else "#CBD5E1"))

        btnTabLinux.background = buttonDrawable(if (activeTab == HomeTab.LINUX) "#2563EB" else "#1E293B")
        btnTabLinux.setTextColor(Color.parseColor(if (activeTab == HomeTab.LINUX) "#FFFFFF" else "#CBD5E1"))

        btnTabSystem.background = buttonDrawable(if (activeTab == HomeTab.SYSTEM) "#059669" else "#1E293B")
        btnTabSystem.setTextColor(Color.parseColor(if (activeTab == HomeTab.SYSTEM) "#FFFFFF" else "#CBD5E1"))
    }

    private fun buildHomeUi(): View {
        val scrollView = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F172A"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }

        // Header
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        headerRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_app_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply {
                marginEnd = dp(12)
            }
        })
        val headerTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerTextCol.addView(TextView(this).apply {
            text = "WineDroid"
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
        })
        headerTextCol.addView(TextView(this).apply {
            text = "Orquestrador Wayland/XDG · Container Ubuntu 24.04 aarch64 · Windows & Linux"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
        })
        headerRow.addView(headerTextCol)
        root.addView(headerRow)

        // Storage path indicator
        val storageCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable("#0F172A", "#334155")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        storagePathText = TextView(this).apply {
            text = "Pasta: ${waylandRootDir.absolutePath}"
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        storageCard.addView(storagePathText)
        btnGrantStorage = Button(this).apply {
            text = "Liberar Pasta /WaylandDroid na Raiz"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { topMargin = dp(8) }
            setOnClickListener { requestSharedStoragePermission() }
        }
        storageCard.addView(btnGrantStorage)
        root.addView(storageCard)

        // Background persistence & quick LAN / kill controls
        val bgCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable("#0F172A", "#059669")
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        backgroundStatusText = TextView(this).apply {
            text = "2º Plano ATIVO · WakeLock ON"
            setTextColor(Color.parseColor("#6EE7B7"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
        }
        bgCard.addView(backgroundStatusText)

        val bgRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        btnToggleWakeLock = Button(this).apply {
            text = "WakeLock: ATIVO"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#059669")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                BridgeSessionService.toggleWakeLock(this@BridgeActivity)
                backgroundStatusText.postDelayed({ refreshBackgroundBanner() }, 180)
            }
        }
        btnBatteryExempt = Button(this).apply {
            text = "Liberar Bateria"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#D97706")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { requestIgnoreBatteryOptimization() }
        }
        val btnExitDaemon = Button(this).apply {
            text = "Parar 2º Plano"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#475569")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
            setOnClickListener {
                BridgeSessionService.exitBackgroundSession(this@BridgeActivity)
                Toast.makeText(this@BridgeActivity, "Sessão em segundo plano encerrada.", Toast.LENGTH_SHORT).show()
                backgroundStatusText.postDelayed({ refreshBackgroundBanner() }, 200)
            }
        }
        bgRow.addView(btnToggleWakeLock)
        bgRow.addView(btnBatteryExempt)
        bgRow.addView(btnExitDaemon)
        bgCard.addView(bgRow)

        val bgRowLanCheck = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        topExposeLanCheck = CheckBox(this).apply {
            text = "Expor na rede (0.0.0.0)"
            isChecked = ubuntuExposeLan
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 11f
            setOnCheckedChangeListener { _, checked ->
                if (!syncingLanControls) {
                    setExposeLanCheckedSynced(checked)
                }
            }
        }
        topUbuntuPortInput = EditText(this).apply {
            styleInput(this, "8080")
            setText(ubuntuPort.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(36)).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (!syncingLanControls) {
                        syncPortTextFromInput(s?.toString() ?: "", fromTop = true)
                    }
                }
            })
        }
        btnTopExposeLan = Button(this).apply {
            text = "Expor na Rede"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f)
            setOnClickListener { toggleUbuntuLanPort() }
        }
        bgRowLanCheck.addView(topExposeLanCheck)
        bgRowLanCheck.addView(topUbuntuPortInput)
        bgRowLanCheck.addView(btnTopExposeLan)
        bgCard.addView(bgRowLanCheck)

        topLanStatusText = TextView(this).apply {
            text = "Rede LAN: porta :$ubuntuPort"
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(4), 0, 0)
        }
        bgCard.addView(topLanStatusText)

        val bgRowStop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        bgRowStop.addView(Button(this).apply {
            text = "pkill -f llama-server"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#DC2626")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { killTermuxLlamaServer() }
        })
        bgRowStop.addView(Button(this).apply {
            text = "Fechar Container Ubuntu"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#B91C1C")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
            setOnClickListener { closeUbuntuContainer() }
        })
        bgCard.addView(bgRowStop)
        root.addView(bgCard)

        // Tab Bar: Principal | Windows | Linux | Ubuntu/Termux
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = cardDrawable("#0B1120", "#334155")
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        btnTabMain = Button(this).apply {
            text = "Principal"
            textSize = 11f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(4) }
            setOnClickListener {
                activeTab = HomeTab.MAIN
                applyActiveTabUi()
            }
        }
        btnTabWindows = Button(this).apply {
            text = "Windows"
            textSize = 11f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(4) }
            setOnClickListener {
                activeTab = HomeTab.WINDOWS
                applyActiveTabUi()
            }
        }
        btnTabLinux = Button(this).apply {
            text = "Linux"
            textSize = 11f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(4) }
            setOnClickListener {
                activeTab = HomeTab.LINUX
                applyActiveTabUi()
            }
        }
        btnTabSystem = Button(this).apply {
            text = "Ubuntu"
            textSize = 11f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 0.9f)
            setOnClickListener {
                activeTab = HomeTab.SYSTEM
                applyActiveTabUi()
            }
        }
        tabBar.addView(btnTabMain)
        tabBar.addView(btnTabWindows)
        tabBar.addView(btnTabLinux)
        tabBar.addView(btnTabSystem)
        root.addView(tabBar)

        // ============================================================
        // ABA 1: PRINCIPAL (1. Ligar Cérebro | 2. Link GitHub | 3. Baixar Cérebro)
        // ============================================================
        tabMainContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // 1. LIGAR O CÉREBRO (LLAMAFILE ORQUESTRADOR)
        val execCard = makeCard()
        execCard.addView(
            makeSectionTitle(
                "1. Ligar o Cérebro (Orquestrador .llamafile)",
                "Escolha o cérebro em WaylandDroid/.brains para orquestrar a tradução Wayland/XDG, Ubuntu PRoot NDK e Android."
            )
        )

        selectedDownloadedText = TextView(this).apply {
            text = "Cérebro ativo: verificando WaylandDroid/.brains..."
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(6))
        }
        execCard.addView(selectedDownloadedText)

        downloadedLlmsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        execCard.addView(downloadedLlmsContainer)

        execCard.addView(Button(this).apply {
            text = "Atualizar Lista de Cérebros Baixados"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#1E293B")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { refreshDownloadedLlms() }
        })

        val runModeSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#4F46E5")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        runModeSpinner.adapter = makeDarkSpinnerAdapter(runModeOptions.map { it.label })
        runModeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedRunModeIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        execCard.addView(runModeSpinner)

        val hwSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#334155")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        hwSpinner.adapter = makeDarkSpinnerAdapter(hardwareOptions.map { it.label })
        hwSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedHardwareIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        execCard.addView(hwSpinner)

        val perfSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#334155")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        perfSpinner.adapter = makeDarkSpinnerAdapter(perfOptions.map { it.label })
        perfSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedPerfIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        execCard.addView(perfSpinner)

        val brainRowExec = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        btnStartServer = Button(this).apply {
            text = "Ligar Cérebro (:8080)"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#7C3AED")
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { startLlamafileServer() }
        }
        val btnTermuxCmd = Button(this).apply {
            text = "Comando sh (Termux)"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            setOnClickListener { showTermuxShDialog(null) }
        }
        brainRowExec.addView(btnStartServer)
        brainRowExec.addView(btnTermuxCmd)
        execCard.addView(brainRowExec)

        execCard.addView(Button(this).apply {
            text = "Rodar .llamafile pelo Container Ubuntu (:8080)"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#6D28D9")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { launchBrainInsideUbuntu() }
        })

        val endpointBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardDrawable("#0F172A", "#1E3A8A")
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        detectedEndpointText = TextView(this).apply {
            text = "IP do celular + porta do llamafile: detectando..."
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(6))
        }
        endpointBox.addView(detectedEndpointText)

        val endpointBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        endpointBtnRow.addView(Button(this).apply {
            text = "Detectar IP + Porta"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#0284C7")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { refreshDetectedEndpointAsync(showToast = true) }
        })
        endpointBtnRow.addView(Button(this).apply {
            text = "Usar/Copiar IP:Porta"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#1D4ED8")
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
            setOnClickListener { copyDetectedEndpointUrl() }
        })
        endpointBox.addView(endpointBtnRow)
        execCard.addView(endpointBox)

        brainWebUrlInput = EditText(this).apply {
            styleInput(this, "http://127.0.0.1:8080")
            setText("http://127.0.0.1:8080")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        execCard.addView(brainWebUrlInput)

        btnOpenQwenBrowser = Button(this).apply {
            text = "Abrir Cérebro no Navegador (:8080)"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#0F766E")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            )
            setOnClickListener { openQwenInBrowser() }
        }
        execCard.addView(btnOpenQwenBrowser)
        tabMainContainer.addView(execCard)

        // 2. LINK DO GITHUB + APLICATIVOS CRIADOS (TRADUÇÃO WAYLAND / XDG)
        val githubCard = makeCard()
        githubCard.addView(
            makeSectionTitle(
                "2. Baixar Aplicativo do GitHub (Wayland/XDG)",
                "Cole o link de um repositório GitHub para salvar em WaylandDroid/nome_do_app com instruções de tradução para o cérebro."
            )
        )
        githubUrlInput = EditText(this).apply {
            styleInput(this, "https://github.com/usuario/projeto ou usuario/projeto")
        }
        githubCard.addView(githubUrlInput)

        appNameInput = EditText(this).apply {
            styleInput(this, "Nome do aplicativo (opcional)")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        githubCard.addView(appNameInput)

        instructionsInput = EditText(this).apply {
            styleInput(this, "Instruções para traduzir para o Android (wl_surface + NDK)")
            setText("Mapear janelas para wl_surface + xdg_toplevel e compilar ARM64.")
            minLines = 2
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        githubCard.addView(instructionsInput)

        importProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        githubCard.addView(importProgress)

        importStatusText = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 12f
            setPadding(0, dp(6), 0, dp(8))
        }
        githubCard.addView(importStatusText)

        githubCard.addView(Button(this).apply {
            text = "Baixar e Preparar Aplicativo"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { startGithubDownload() }
        })

        githubCard.addView(
            makeSectionTitle(
                "Aplicativos Criados (WaylandDroid/)",
                "Toque em Abrir App para iniciar o compositor C11 com o mouse azul."
            )
        )
        appsListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        githubCard.addView(appsListContainer)
        tabMainContainer.addView(githubCard)

        // 3. BAIXAR E EMPACOTAR O CÉREBRO (.llamafile / .gguf)
        val downloadCard = makeCard()
        downloadCard.addView(
            makeSectionTitle(
                "3. Baixar e Empacotar o Cérebro (.llamafile)",
                "Escolha um dos 16 modelos (Qwen Coder, Qwen 3, Gemma 3, Llama 3.2, SD-Turbo) ou cole uma URL .gguf / .llamafile para baixar e empacotar com zipalign."
            )
        )

        val presetSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#334155")
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        presetSpinner.adapter = makeDarkSpinnerAdapter(qwenPresets.map { it.label })
        downloadCard.addView(presetSpinner)

        brainUrlInput = EditText(this).apply {
            styleInput(this, "Cole a URL do .gguf ou .llamafile para baixar")
            setText(qwenPresets[0].url)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        downloadCard.addView(brainUrlInput)

        var presetInitSkipped = false
        presetSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedPresetIndex = pos
                val preset = qwenPresets[pos]
                if (preset.url.isNotEmpty()) {
                    brainUrlInput.setText(preset.url)
                }
                if (presetInitSkipped) {
                    selectedDownloadedFile = null
                    refreshDownloadedLlms()
                }
                presetInitSkipped = true
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        brainProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        downloadCard.addView(brainProgress)

        brainStatusText = TextView(this).apply {
            text = getSavedBrainsSummary()
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
            setPadding(0, dp(8), 0, dp(10))
        }
        downloadCard.addView(brainStatusText)

        val brainRowDownload = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        brainRowDownload.addView(Button(this).apply {
            text = "Baixar + Empacotar Novo Cérebro"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { startDownloadBrain() }
        })
        brainRowDownload.addView(Button(this).apply {
            text = "Remover Modelos"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#DC2626")
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
            setOnClickListener { showRemoveModelsDialog() }
        })
        downloadCard.addView(brainRowDownload)
        tabMainContainer.addView(downloadCard)

        root.addView(tabMainContainer)

        // ============================================================
        // ABA 2: PROGRAMAS WINDOWS (Wine + Box64 + DXVK + .exe)
        // ============================================================
        tabWindowsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val wineCard = makeCard()
        wineCard.addView(
            makeSectionTitle(
                "Programas Windows (.exe / Wine + Box64 + DXVK)",
                "Coloque arquivos .exe/.msi em WaylandDroid/wine-apps/ ou rode winecfg e explorer no desktop virtual Wayland."
            )
        )

        val wineRenderers = UbuntuContainerManager.WineRenderer.values().toList()
        val wineRendererSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#EA580C")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        wineRendererSpinner.adapter = makeDarkSpinnerAdapter(
            wineRenderers.map { "Renderer DirectX: ${it.label}" }
        )
        wineRendererSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedWineRendererIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        wineCard.addView(wineRendererSpinner)

        val wineResOptions = listOf("1280x720", "1600x900", "1920x1080", "800x600")
        val wineResSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#334155")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        wineResSpinner.adapter = makeDarkSpinnerAdapter(
            wineResOptions.map { "Desktop Virtual Wine: $it" }
        )
        wineResSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedWineResIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        wineCard.addView(wineResSpinner)

        val wineTargetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        wineExeInput = EditText(this).apply {
            styleInput(this, "winecfg ou app.exe")
            setText("winecfg")
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val btnScanExe = Button(this).apply {
            text = "Detectar .exe"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40))
            setOnClickListener { pickDetectedWineExe() }
        }
        wineTargetRow.addView(wineExeInput)
        wineTargetRow.addView(btnScanExe)
        wineCard.addView(wineTargetRow)

        wineStatusText = TextView(this).apply {
            text = "WineApps: ${File(waylandRootDir, "wine-apps").absolutePath}"
            setTextColor(Color.parseColor("#FDBA74"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(8))
        }
        wineCard.addView(wineStatusText)

        wineCard.addView(Button(this).apply {
            text = "Executar .exe (Wine + Box64 + Wayland)"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            background = buttonDrawable("#EA580C")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { runWineExeViaTermux() }
        })

        val wineToolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        wineToolsRow.addView(Button(this).apply {
            text = "Instalar Wine + Box64 + DXVK"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#0F766E")
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { installWineBox64ViaTermux() }
        })
        wineToolsRow.addView(Button(this).apply {
            text = "Abrir Compositor C11"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener {
                openCompositorDirect("WineDroid Wayland", File(waylandRootDir, "wine-apps"))
            }
        })
        wineCard.addView(wineToolsRow)
        tabWindowsContainer.addView(wineCard)

        val wineListCard = makeCard()
        wineListCard.addView(
            makeSectionTitle(
                "Executáveis Windows em WaylandDroid/wine-apps/",
                "Lista automática de arquivos .exe e .msi prontos para executar."
            )
        )
        wineAppsListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wineListCard.addView(wineAppsListContainer)
        wineListCard.addView(Button(this).apply {
            text = "Atualizar Lista .exe"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { topMargin = dp(8) }
            setOnClickListener { refreshWineExeList() }
        })
        tabWindowsContainer.addView(wineListCard)
        root.addView(tabWindowsContainer)

        // ============================================================
        // ABA 3: PROGRAMAS LINUX (Tradutor ELF/Box64/Wayland)
        // ============================================================
        tabLinuxContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val linuxRunnerCard = makeCard()
        linuxRunnerCard.addView(
            makeSectionTitle(
                "Programas Linux (Tradutor ARM64 / Box64 / Wayland)",
                "Traduza e execute binários Linux (ARM64 nativo ou x86_64 via Box64), .AppImage, .sh e .deb em WaylandDroid/linux-apps/."
            )
        )

        val ubuntuGpuOptions = UbuntuContainerManager.GpuBackend.values().toList()
        val linuxGpuSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#2563EB")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        linuxGpuSpinner.adapter = makeDarkSpinnerAdapter(
            ubuntuGpuOptions.map { "GPU Linux: ${it.label}" }
        )
        linuxGpuSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedUbuntuGpuIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        linuxRunnerCard.addView(linuxGpuSpinner)

        val abiOptions = UbuntuContainerManager.LinuxAbiMode.values().toList()
        val linuxAbiSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#334155")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        linuxAbiSpinner.adapter = makeDarkSpinnerAdapter(
            abiOptions.map { "Tradução ABI: ${it.label}" }
        )
        linuxAbiSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedLinuxAbiIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        linuxRunnerCard.addView(linuxAbiSpinner)

        val linuxTargetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        linuxProgramInput = EditText(this).apply {
            styleInput(this, "xterm, glxgears, app.AppImage ou binário")
            setText("xterm")
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        val btnScanLinux = Button(this).apply {
            text = "Detectar Linux"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40))
            setOnClickListener { pickDetectedLinuxProgram() }
        }
        linuxTargetRow.addView(linuxProgramInput)
        linuxTargetRow.addView(btnScanLinux)
        linuxRunnerCard.addView(linuxTargetRow)

        linuxStatusText = TextView(this).apply {
            text = "LinuxApps: ${File(waylandRootDir, "linux-apps").absolutePath}"
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(8))
        }
        linuxRunnerCard.addView(linuxStatusText)

        linuxRunnerCard.addView(Button(this).apply {
            text = "Executar Programa Linux (PRoot + Wayland)"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { runLinuxProgramViaTermux() }
        })

        val linuxRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        linuxRow1.addView(Button(this).apply {
            text = "Instalar Tradutor Linux + Box64"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#0F766E")
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
            setOnClickListener { installLinuxTranslatorViaTermux() }
        })
        linuxRow1.addView(Button(this).apply {
            text = "Terminal Tradutor aarch64"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#EA580C")
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener { openUbuntuContainer() }
        })
        linuxRunnerCard.addView(linuxRow1)

        linuxRunnerCard.addView(Button(this).apply {
            text = "Abrir Compositor C11 (Mouse Azul)"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#1D4ED8")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(38)
            )
            setOnClickListener {
                openCompositorDirect("Linux Wayland", File(waylandRootDir, "linux-apps"))
            }
        })
        tabLinuxContainer.addView(linuxRunnerCard)

        val linuxDetectedCard = makeCard()
        linuxDetectedCard.addView(
            makeSectionTitle(
                "Programas Linux em WaylandDroid/linux-apps/",
                "Detecta binários ELF (ARM64 / x86_64 Box64), .AppImage, .sh e .deb."
            )
        )
        linuxAppsListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        linuxDetectedCard.addView(linuxAppsListContainer)
        linuxDetectedCard.addView(Button(this).apply {
            text = "Atualizar Lista Linux"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { topMargin = dp(8) }
            setOnClickListener { refreshLinuxProgramsList() }
        })
        tabLinuxContainer.addView(linuxDetectedCard)
        root.addView(tabLinuxContainer)

        // ============================================================
        // ABA 4: UBUNTU 24.04 & TERMUX (PRoot NDK / OpenGL / Vulkan / Shell)
        // ============================================================
        tabSystemContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val ubuntuCard = makeCard()
        ubuntuCard.addView(
            makeSectionTitle(
                "Container Ubuntu 24.04 (aarch64 · ART/NDK + OpenGL/Vulkan)",
                "Tradução dual ART/JVM vs NDK Bionic para seu aparelho aarch64, seleção OpenGL ES / Vulkan e rede LAN."
            )
        )

        val ubuntuGpuSpinner = Spinner(this).apply {
            background = cardDrawable("#0F172A", "#EA580C")
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        ubuntuGpuSpinner.adapter = makeDarkSpinnerAdapter(
            ubuntuGpuOptions.map { "GPU Ubuntu: ${it.label}" }
        )
        ubuntuGpuSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                selectedUbuntuGpuIndex = pos
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        ubuntuCard.addView(ubuntuGpuSpinner)

        val ubuntuLanRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        ubuntuExposeLanCheck = CheckBox(this).apply {
            text = "Expor na rede (0.0.0.0)"
            isChecked = ubuntuExposeLan
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 11f
            setOnCheckedChangeListener { _, checked ->
                if (!syncingLanControls) {
                    setExposeLanCheckedSynced(checked)
                }
            }
        }
        ubuntuPortInput = EditText(this).apply {
            styleInput(this, "8080")
            setText(ubuntuPort.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(38)).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    if (!syncingLanControls) {
                        syncPortTextFromInput(s?.toString() ?: "", fromTop = false)
                    }
                }
            })
        }
        btnExposeUbuntuPort = Button(this).apply {
            text = "Expor na Rede"
            setTextColor(Color.WHITE)
            textSize = 11f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener { toggleUbuntuLanPort() }
        }
        ubuntuLanRow.addView(ubuntuExposeLanCheck)
        ubuntuLanRow.addView(ubuntuPortInput)
        ubuntuLanRow.addView(btnExposeUbuntuPort)
        ubuntuCard.addView(ubuntuLanRow)

        ubuntuLanStatusText = TextView(this).apply {
            setTextColor(Color.parseColor("#6EE7B7"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, 0, dp(8))
        }
        ubuntuCard.addView(ubuntuLanStatusText)
        refreshUbuntuLanStatus()

        ubuntuCard.addView(Button(this).apply {
            text = "Abrir Container Ubuntu + Tradutor aarch64"
            setTextColor(Color.WHITE)
            textSize = 13f
            isAllCaps = false
            background = buttonDrawable("#EA580C")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { openUbuntuContainer() }
        })
        ubuntuCard.addView(Button(this).apply {
            text = "Expor Porta na LAN pelo Container Ubuntu"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#0284C7")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { exposePortViaUbuntuContainer() }
        })
        ubuntuCard.addView(Button(this).apply {
            text = "Instalar GCC/G++ (C++) + llama-server no Ubuntu"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#0F766E")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            )
            setOnClickListener { installUbuntuToolchainViaTermux() }
        })
        tabSystemContainer.addView(ubuntuCard)

        val termuxCard = makeCard()
        termuxCard.addView(
            makeSectionTitle(
                "Termux (GPLv3) & Shell Local",
                "Executa PRoot Ubuntu, Box64, Wine e llama-server ARM64 via Termux RUN_COMMAND."
            )
        )
        termuxStatusText = TextView(this).apply {
            text = "Verificando Termux (com.termux)..."
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
            setPadding(0, 0, 0, dp(10))
        }
        termuxCard.addView(termuxStatusText)

        termuxCard.addView(Button(this).apply {
            text = "Instalar llama-server + GCC/G++ (C++) no Termux"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#0F766E")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { installTermuxToolchain() }
        })

        val termuxRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        termuxRow.addView(Button(this).apply {
            text = "Liberar / Instalar Termux"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#334155")
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(8) }
            setOnClickListener { openOrUnlockTermux() }
        })
        termuxRow.addView(Button(this).apply {
            text = "GitHub Termux (GPLv3)"
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#1E293B")
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
            setOnClickListener {
                launchBrowserIntent("https://github.com/termux/termux-app/releases")
            }
        })
        termuxCard.addView(termuxRow)

        termuxCommandInput = EditText(this).apply {
            styleInput(this, "Comando shell (ex: ls -la .brains linux-apps wine-apps)")
            setText("ls -la .brains")
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        termuxCard.addView(termuxCommandInput)

        termuxCard.addView(Button(this).apply {
            text = "Executar no Shell Local (WaylandDroid/)"
            setTextColor(Color.WHITE)
            textSize = 12f
            isAllCaps = false
            background = buttonDrawable("#2563EB")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { runLocalShellCommand() }
        })

        termuxOutputText = TextView(this).apply {
            text = "Saída do terminal integrado aparecerá aqui."
            setTextColor(Color.parseColor("#6EE7B7"))
            setBackgroundColor(Color.parseColor("#020617"))
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        termuxCard.addView(termuxOutputText)
        tabSystemContainer.addView(termuxCard)

        root.addView(tabSystemContainer)

        scrollView.addView(root)
        return scrollView
    }

    // ============================================================
    // 1 & 3: CÉREBRO (.llamafile / .gguf) + EMPACOTAMENTO
    // ============================================================

    private fun resolveThreadsCount(): Int {
        val total = max(2, Runtime.getRuntime().availableProcessors())
        return when (perfOptions.getOrNull(selectedPerfIndex)?.mode) {
            "eco" -> 1
            "balanced" -> max(1, total / 2)
            else -> total
        }
    }

    private fun resolveTargetNames(preferDownloaded: Boolean = true): Pair<String, String> {
        val downloaded = if (preferDownloaded) selectedDownloadedFile?.takeIf { it.exists() } else null
        if (downloaded != null) {
            val dName = downloaded.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            if (dName.endsWith(".llamafile", true)) {
                val matchedPreset = qwenPresets.firstOrNull { it.outputLlamafileName.equals(dName, true) }
                val baseGguf = matchedPreset?.modelFileName
                    ?: (dName.removeSuffix(".llamafile").removeSuffix(".LLAMAFILE") + ".gguf")
                return baseGguf to dName
            }
            val outLlama = qwenPresets.firstOrNull { it.modelFileName.equals(dName, true) }?.outputLlamafileName
                ?: (dName.removeSuffix(".gguf").removeSuffix(".GGUF") + ".llamafile")
            return dName to outLlama
        }

        val rawUrl = brainUrlInput.text.toString().trim()
        val preset = qwenPresets.getOrNull(selectedPresetIndex)
        val pathName = try {
            File(URL(rawUrl).path).name.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
        val modelName = (pathName ?: preset?.modelFileName ?: "qwen2.5-coder-0.5b-instruct-q5_k_m.gguf")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val outputName = if (modelName.endsWith(".llamafile", true)) {
            modelName
        } else if (preset != null && preset.url == rawUrl) {
            preset.outputLlamafileName
        } else {
            modelName.removeSuffix(".gguf").removeSuffix(".GGUF") + ".llamafile"
        }
        return modelName to outputName
    }

    private fun listDownloadedLlmFiles(): List<File> {
        val result = mutableListOf<File>()
        brainsDir.listFiles()?.filter {
            it.isFile && it.name.endsWith(".llamafile", true)
        }?.sortedByDescending { it.lastModified() }?.let { result.addAll(it) }
        modelsDir.listFiles()?.filter {
            it.isFile && it.name.endsWith(".gguf", true)
        }?.sortedByDescending { it.lastModified() }?.let { result.addAll(it) }
        return result
    }

    private fun refreshDownloadedLlms() {
        if (!::downloadedLlmsContainer.isInitialized) return
        downloadedLlmsContainer.removeAllViews()
        val files = listDownloadedLlmFiles()

        if (selectedDownloadedFile != null && selectedDownloadedFile?.exists() != true) {
            selectedDownloadedFile = null
        }
        if (selectedDownloadedFile == null && files.isNotEmpty()) {
            selectedDownloadedFile = files.first()
        }

        if (files.isEmpty()) {
            selectedDownloadedText.text = "Nenhum cérebro baixado em WaylandDroid/.brains ainda."
            downloadedLlmsContainer.addView(TextView(this).apply {
                text = "Baixe um cérebro na seção '3. Baixar e Empacotar o Cérebro' abaixo ou coloque .llamafile / .gguf em WaylandDroid/.brains/."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(10), dp(12), dp(10))
            })
            return
        }

        val activeName = selectedDownloadedFile?.name ?: files.first().name
        selectedDownloadedText.text = "Cérebro selecionado: $activeName"

        for (file in files) {
            val isSelected = selectedDownloadedFile?.absolutePath == file.absolutePath
            val mb = max(1L, file.length() / (1024L * 1024L))
            val kindTag = if (file.name.endsWith(".llamafile", true)) ".llamafile" else "models/.gguf"

            val itemCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardDrawable(
                    if (isSelected) "#172554" else "#0F172A",
                    if (isSelected) "#3B82F6" else "#334155"
                )
                setPadding(dp(10), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    selectedDownloadedFile = file
                    refreshDownloadedLlms()
                }
            }

            itemCard.addView(TextView(this).apply {
                text = (if (isSelected) "▶ " else "• ") + file.name
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
            })
            itemCard.addView(TextView(this).apply {
                text = "$kindTag · ${mb} MB" + if (isSelected) " · Selecionado" else " · Toque para selecionar"
                setTextColor(Color.parseColor(if (isSelected) "#93C5FD" else "#94A3B8"))
                textSize = 11f
                setPadding(0, dp(2), 0, dp(8))
            })

            val rowBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowBtns.addView(Button(this).apply {
                text = "Ligar"
                setTextColor(Color.WHITE)
                textSize = 11f
                isAllCaps = false
                background = buttonDrawable("#7C3AED")
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
                setOnClickListener {
                    selectedDownloadedFile = file
                    refreshDownloadedLlms()
                    startLlamafileServer()
                }
            })
            rowBtns.addView(Button(this).apply {
                text = "Ubuntu"
                setTextColor(Color.WHITE)
                textSize = 11f
                isAllCaps = false
                background = buttonDrawable("#EA580C")
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(6) }
                setOnClickListener {
                    selectedDownloadedFile = file
                    refreshDownloadedLlms()
                    launchBrainInsideUbuntu()
                }
            })
            rowBtns.addView(Button(this).apply {
                text = "Remover"
                setTextColor(Color.WHITE)
                textSize = 11f
                isAllCaps = false
                background = buttonDrawable("#DC2626")
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                setOnClickListener {
                    AlertDialog.Builder(this@BridgeActivity)
                        .setTitle("Remover Cérebro")
                        .setMessage("Deseja apagar '${file.name}' de WaylandDroid/.brains?")
                        .setPositiveButton("Remover") { _, _ ->
                            BridgeSessionService.stopServerOnly(this@BridgeActivity)
                            file.delete()
                            if (selectedDownloadedFile?.absolutePath == file.absolutePath) {
                                selectedDownloadedFile = null
                            }
                            refreshDownloadedLlms()
                            brainStatusText.text = getSavedBrainsSummary()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            })
            itemCard.addView(rowBtns)
            downloadedLlmsContainer.addView(itemCard)
        }
    }

    private fun buildArgsText(modelName: String): String {
        val hw = hardwareOptions.getOrNull(selectedHardwareIndex) ?: hardwareOptions[0]
        val perf = perfOptions.getOrNull(selectedPerfIndex) ?: perfOptions[0]
        val threads = resolveThreadsCount()
        return listOf(
            "-m",
            "/zip/$modelName",
            "-c",
            perf.contextSize.toString(),
            "-n",
            "512",
            "--threads",
            threads.toString(),
            "--gpu",
            hw.backend,
            "-ngl",
            hw.gpuLayers.toString(),
            "--load-mode",
            "mmap",
            "..."
        ).joinToString("\n") + "\n"
    }

    private fun resolveTargetUrl(modelName: String, outputName: String): String {
        val mStem = modelName.substringBeforeLast('.').lowercase()
        val oStem = outputName.substringBeforeLast('.').lowercase()
        val presetMatch = qwenPresets.firstOrNull {
            it.modelFileName.equals(modelName, true) ||
                it.outputLlamafileName.equals(outputName, true) ||
                it.modelFileName.substringBeforeLast('.').lowercase() == mStem ||
                it.outputLlamafileName.substringBeforeLast('.').lowercase() == oStem
        }
        val inputUrl = brainUrlInput.text.toString().trim()
        if (inputUrl.isNotEmpty() &&
            (inputUrl.contains(modelName, ignoreCase = true) || inputUrl.contains(outputName, ignoreCase = true))
        ) {
            return inputUrl
        }
        return presetMatch?.url ?: inputUrl.ifEmpty { qwenPresets[0].url }
    }

    private fun buildTermuxUnlockPrefix(): String {
        return "mkdir -p ~/.termux && (grep -q 'allow-external-apps=true' ~/.termux/termux.properties 2>/dev/null || (echo 'allow-external-apps=true' >> ~/.termux/termux.properties && (termux-reload-settings >/dev/null 2>&1 || true)))"
    }

    private fun resolveQuickShCommand(modelName: String, outputName: String): String {
        val runMode = runModeOptions.getOrNull(selectedRunModeIndex)?.mode ?: "termux_llama_server"
        val hw = hardwareOptions.getOrNull(selectedHardwareIndex) ?: hardwareOptions[0]
        val perf = perfOptions.getOrNull(selectedPerfIndex) ?: perfOptions[0]
        val threads = resolveThreadsCount()
        val rawUrl = resolveTargetUrl(modelName, outputName)
        val appModelsDir = modelsDir.absolutePath
        val appBrainsDir = brainsDir.absolutePath
        val unlockPrefix = buildTermuxUnlockPrefix()
        val portVal = currentUbuntuPort()
        val bindHost = if (ubuntuExposeLan) "0.0.0.0" else "127.0.0.1"

        if (runMode == "llamafile_sh") {
            return "$unlockPrefix; BRAINS_DIR=\"\$HOME/WaylandDroid/.brains\"; mkdir -p \"\$BRAINS_DIR/models\" && cd \"\$BRAINS_DIR\" && (for l in \"$appBrainsDir/$outputName\" \"/sdcard/WaylandDroid/.brains/$outputName\" \"/storage/emulated/0/WaylandDroid/.brains/$outputName\" \"\$HOME/storage/shared/WaylandDroid/.brains/$outputName\"; do [ -r \"\$l\" ] && [ -s \"\$l\" ] && [ ! -s \"\$BRAINS_DIR/$outputName\" ] && cp \"\$l\" \"\$BRAINS_DIR/$outputName\" 2>/dev/null && chmod 755 \"\$BRAINS_DIR/$outputName\" && break; done || true); (sh \"\$BRAINS_DIR/$outputName\" --server --nobrowser --host $bindHost --port $portVal || (command -v unzip >/dev/null 2>&1 || pkg install -y unzip; command -v llama-server >/dev/null 2>&1 || pkg install -y llama-cpp; [ -s \"\$BRAINS_DIR/$outputName\" ] && unzip -o \"\$BRAINS_DIR/$outputName\" '*.gguf' -d \"\$BRAINS_DIR/models\" >/dev/null 2>&1 || true; M=\$(ls -S \"\$BRAINS_DIR/models\"/*.gguf \"$appModelsDir\"/*.gguf /sdcard/WaylandDroid/.brains/models/*.gguf ~/storage/shared/WaylandDroid/.brains/models/*.gguf 2>/dev/null | head -n1); [ -s \"\$M\" ] && llama-server -m \"\$M\" -c ${perf.contextSize} -t $threads -ngl ${hw.gpuLayers} --port $portVal --host $bindHost)) || echo 'ERRO: $outputName não encontrado.'"
        }
        if (runMode == "ubuntu_container") {
            val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
                ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
            return UbuntuContainerManager(this, waylandRootDir).buildProotRunBrainScript(modelName, outputName, rawUrl, gpu, bindHost, portVal)
        }
        if (modelName.endsWith(".llamafile", true)) {
            return "$unlockPrefix; command -v llama-server >/dev/null 2>&1 || (pkg update -y && pkg install -y llama-cpp unzip); BRAINS_DIR=\"\$HOME/WaylandDroid/.brains\"; mkdir -p \"\$BRAINS_DIR/models\" && cd \"\$BRAINS_DIR\"; for l in \"$appBrainsDir/$outputName\" \"/sdcard/WaylandDroid/.brains/$outputName\" \"\$HOME/storage/shared/WaylandDroid/.brains/$outputName\" \"\$BRAINS_DIR/$outputName\"; do if [ -r \"\$l\" ] && [ -s \"\$l\" ]; then unzip -o \"\$l\" '*.gguf' -d \"\$BRAINS_DIR/models\" >/dev/null 2>&1 || true; break; fi; done; M=\$(ls -S \"\$BRAINS_DIR/models\"/*.gguf \"$appModelsDir\"/*.gguf /sdcard/WaylandDroid/.brains/models/*.gguf ~/storage/shared/WaylandDroid/.brains/models/*.gguf 2>/dev/null | head -n1); if [ ! -s \"\$M\" ]; then curl -fL --retry 3 -C - -o \"\$BRAINS_DIR/$outputName.part\" '$rawUrl' && mv \"\$BRAINS_DIR/$outputName.part\" \"\$BRAINS_DIR/$outputName\" && unzip -o \"\$BRAINS_DIR/$outputName\" '*.gguf' -d \"\$BRAINS_DIR/models\" >/dev/null 2>&1 || true; M=\$(ls -S \"\$BRAINS_DIR/models\"/*.gguf 2>/dev/null | head -n1); fi; [ -s \"\$M\" ] && llama-server -m \"\$M\" -c ${perf.contextSize} -t $threads -ngl ${hw.gpuLayers} --port $portVal --host $bindHost || echo 'ERRO: Nenhum GGUF válido encontrado para $outputName.'"
        }
        return "$unlockPrefix; command -v llama-server >/dev/null 2>&1 || (pkg update -y && pkg install -y llama-cpp curl); BRAINS_DIR=\"\$HOME/WaylandDroid/.brains\"; mkdir -p \"\$BRAINS_DIR/models\" && cd \"\$BRAINS_DIR\"; M=\"\"; for p in \"$appModelsDir/$modelName\" \"/sdcard/WaylandDroid/.brains/models/$modelName\" \"/storage/emulated/0/WaylandDroid/.brains/models/$modelName\" \"\$HOME/storage/shared/WaylandDroid/.brains/models/$modelName\" \"\$BRAINS_DIR/models/$modelName\" \"\$HOME/WaylandAndroid/.brains/models/$modelName\"; do if [ -r \"\$p\" ] && [ -s \"\$p\" ]; then M=\"\$p\"; break; fi; done; if [ -z \"\$M\" ]; then for l in \"$appBrainsDir/$outputName\" \"/sdcard/WaylandDroid/.brains/$outputName\" \"\$HOME/storage/shared/WaylandDroid/.brains/$outputName\" \"\$BRAINS_DIR/$outputName\"; do if [ -r \"\$l\" ] && [ -s \"\$l\" ]; then (command -v unzip >/dev/null 2>&1 || pkg install -y unzip) && unzip -o \"\$l\" '*.gguf' -d \"\$BRAINS_DIR/models\" >/dev/null 2>&1 || true; break; fi; done; M=\$(ls -S \"\$BRAINS_DIR/models\"/*.gguf 2>/dev/null | head -n1); fi; if [ ! -s \"\$M\" ]; then echo 'Baixando $modelName...'; curl -fL --retry 3 -C - -o \"\$BRAINS_DIR/models/$modelName.part\" '$rawUrl' && mv \"\$BRAINS_DIR/models/$modelName.part\" \"\$BRAINS_DIR/models/$modelName\" && M=\"\$BRAINS_DIR/models/$modelName\" || rm -f \"\$BRAINS_DIR/models/$modelName.part\"; fi; [ -s \"\$M\" ] && llama-server -m \"\$M\" -c ${perf.contextSize} -t $threads -ngl ${hw.gpuLayers} --port $portVal --host $bindHost || echo 'ERRO: Falha ao localizar ou baixar $modelName.'"
    }

    private fun buildTermuxSetupAndRunCommand(): String {
        val (modelName, outputName) = resolveTargetNames()
        val rawUrl = resolveTargetUrl(modelName, outputName)
        val argsText = buildArgsText(modelName).trimEnd()
        val runMode = runModeOptions.getOrNull(selectedRunModeIndex)?.mode ?: "termux_llama_server"
        val hw = hardwareOptions.getOrNull(selectedHardwareIndex) ?: hardwareOptions[0]
        val perf = perfOptions.getOrNull(selectedPerfIndex) ?: perfOptions[0]
        val threads = resolveThreadsCount()
        val appModelsDir = modelsDir.absolutePath
        val appBrainsDir = brainsDir.absolutePath
        val unlockPrefix = buildTermuxUnlockPrefix()
        val portVal = currentUbuntuPort()
        val bindHost = if (ubuntuExposeLan) "0.0.0.0" else "127.0.0.1"

        if (runMode == "ubuntu_container") {
            val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
                ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
            return UbuntuContainerManager(this, waylandRootDir).buildProotRunBrainScript(modelName, outputName, rawUrl, gpu, bindHost, portVal)
        }

        if (runMode == "llamafile_sh") {
            return buildString {
                appendLine(unlockPrefix)
                appendLine("BRAINS_DIR=\"\$HOME/WaylandDroid/.brains\"")
                appendLine("mkdir -p \"\$BRAINS_DIR/models\" && cd \"\$BRAINS_DIR\"")
                appendLine("if [ ! -s \"\$BRAINS_DIR/$outputName\" ]; then")
                appendLine("  for l in \"$appBrainsDir/$outputName\" \"/sdcard/WaylandDroid/.brains/$outputName\" \"/storage/emulated/0/WaylandDroid/.brains/$outputName\" \"\$HOME/storage/shared/WaylandDroid/.brains/$outputName\"; do")
                appendLine("    if [ -r \"\$l\" ] && [ -s \"\$l\" ]; then cp \"\$l\" \"\$BRAINS_DIR/$outputName\" 2>/dev/null && chmod 755 \"\$BRAINS_DIR/$outputName\"; break; fi")
                appendLine("  done")
                appendLine("fi")
                appendLine("MODEL_PATH=\"\"")
                appendLine("for p in \"$appModelsDir/$modelName\" \"/sdcard/WaylandDroid/.brains/models/$modelName\" \"/storage/emulated/0/WaylandDroid/.brains/models/$modelName\" \"\$HOME/storage/shared/WaylandDroid/.brains/models/$modelName\" \"\$BRAINS_DIR/models/$modelName\" \"\$HOME/WaylandAndroid/.brains/models/$modelName\"; do")
                appendLine("  if [ -r \"\$p\" ] && [ -s \"\$p\" ]; then MODEL_PATH=\"\$p\"; break; fi")
                appendLine("done")
                appendLine("if [ ! -s \"\$BRAINS_DIR/$outputName\" ]; then")
                appendLine("  if [ -z \"\$MODEL_PATH\" ]; then curl -fL --retry 3 -C - -o \"\$BRAINS_DIR/models/$modelName.part\" '$rawUrl' && mv \"\$BRAINS_DIR/models/$modelName.part\" \"\$BRAINS_DIR/models/$modelName\" && MODEL_PATH=\"\$BRAINS_DIR/models/$modelName\"; else [ \"\$MODEL_PATH\" != \"\$BRAINS_DIR/models/$modelName\" ] && cp \"\$MODEL_PATH\" \"\$BRAINS_DIR/models/$modelName\" 2>/dev/null || true; fi")
                appendLine("  if [ ! -s \"\$BRAINS_DIR/llamafile\" ]; then curl -fL --retry 3 -o \"\$BRAINS_DIR/llamafile.part\" '$LLAMAFILE_BASE_URL/llamafile-$LLAMAFILE_VERSION' && mv \"\$BRAINS_DIR/llamafile.part\" \"\$BRAINS_DIR/llamafile\" && chmod 755 \"\$BRAINS_DIR/llamafile\"; fi")
                appendLine("  if [ ! -s \"\$BRAINS_DIR/zipalign\" ]; then curl -fL --retry 3 -o \"\$BRAINS_DIR/zipalign.part\" '$LLAMAFILE_BASE_URL/zipalign-$LLAMAFILE_VERSION' && mv \"\$BRAINS_DIR/zipalign.part\" \"\$BRAINS_DIR/zipalign\" && chmod 755 \"\$BRAINS_DIR/zipalign\"; fi")
                appendLine("  cat << 'EOF' > \"\$BRAINS_DIR/models/.args\"")
                appendLine(argsText)
                appendLine("EOF")
                appendLine("  [ -s \"\$BRAINS_DIR/models/$modelName\" ] && cp \"\$BRAINS_DIR/llamafile\" \"\$BRAINS_DIR/$outputName\" && (cd \"\$BRAINS_DIR/models\" && sh ../zipalign -j0 ../$outputName $modelName .args)")
                appendLine("fi")
                appendLine("LLAMAFILE_OK=0")
                appendLine("if [ -s \"\$BRAINS_DIR/$outputName\" ]; then sh \"\$BRAINS_DIR/$outputName\" --server --nobrowser --host $bindHost --port $portVal && LLAMAFILE_OK=1 || LLAMAFILE_OK=0; fi")
                appendLine("if [ \"\$LLAMAFILE_OK\" = \"0\" ]; then")
                appendLine("  echo 'Aviso: sh .llamafile falhou neste kernel (PHDR/APE). Iniciando automaticamente via llama-server ARM64...'")
                appendLine("  if [ ! -s \"\$BRAINS_DIR/models/$modelName\" ] && [ -s \"\$BRAINS_DIR/$outputName\" ]; then")
                appendLine("    command -v unzip >/dev/null 2>&1 || pkg install -y unzip")
                appendLine("    unzip -o \"\$BRAINS_DIR/$outputName\" '*.gguf' -d \"\$BRAINS_DIR/models\" >/dev/null 2>&1 || true")
                appendLine("  fi")
                appendLine("  M=\"\$MODEL_PATH\"")
                appendLine("  [ ! -s \"\$M\" ] && M=\$(ls -S \"\$BRAINS_DIR/models\"/*.gguf \"$appModelsDir\"/*.gguf /sdcard/WaylandDroid/.brains/models/*.gguf ~/storage/shared/WaylandDroid/.brains/models/*.gguf 2>/dev/null | head -n1)")
                appendLine("  if [ ! -s \"\$M\" ]; then curl -fL --retry 3 -C - -o \"\$BRAINS_DIR/models/$modelName.part\" '$rawUrl' && mv \"\$BRAINS_DIR/models/$modelName.part\" \"\$BRAINS_DIR/models/$modelName\" && M=\"\$BRAINS_DIR/models/$modelName\"; fi")
                appendLine("  command -v llama-server >/dev/null 2>&1 || (pkg update -y && pkg install -y llama-cpp)")
                appendLine("  [ -s \"\$M\" ] && llama-server -m \"\$M\" -c ${perf.contextSize} -t $threads -ngl ${hw.gpuLayers} --port $portVal --host $bindHost || echo 'ERRO: Falha ao preparar $outputName / $modelName.'")
                append("fi")
            }
        }

        if (modelName.endsWith(".llamafile", true)) {
            return buildString {
                appendLine(unlockPrefix)
                appendLine("BRAINS_DIR=\"\$HOME/WaylandDroid/.brains\"")
                appendLine("mkdir -p \"\$BRAINS_DIR/models\" && cd \"\$BRAINS_DIR\"")
                appendLine("if [ ! -s \"\$BRAINS_DIR/$outputName\" ]; then")
                appendLine("  for l in \"$appBrainsDir/$outputName\" \"/sdcard/WaylandDroid/.brains/$outputName\" \"/storage/emulated/0/WaylandDroid/.brains/$outputName\" \"\$HOME/storage/shared/WaylandDroid/.brains/$outputName\"; do")
                appendLine("    if [ -r \"\$l\" ] && [ -s \"\$l\" ]; then cp \"\$l\" \"\$BRAINS_DIR/$outputName\" 2>/dev/null && chmod 755 \"\$BRAINS_DIR/$outputName\"; break; fi")
                appendLine("  done")
                appendLine("fi")
                appendLine("if [ ! -s \"\$BRAINS_DIR/$outputName\" ]; then curl -fL --retry 3 -C - -o \"\$BRAINS_DIR/$outputName.part\" '$rawUrl' && mv \"\$BRAINS_DIR/$outputName.part\" \"\$BRAINS_DIR/$outputName\" && chmod 755 \"\$BRAINS_DIR/$outputName\"; fi")
                appendLine("if [ -n \"\$TERMUX_VERSION\" ] || [ -d /data/data/com.termux ]; then")
                appendLine("  command -v llama-server >/dev/null 2>&1 || (pkg update -y && pkg install -y llama-cpp unzip)")
                appendLine("  command -v unzip >/dev/null 2>&1 || pkg install -y unzip")
                appendLine("  [ -s \"\$BRAINS_DIR/$outputName\" ] && unzip -o \"\$BRAINS_DIR/$outputName\" '*.gguf' -d \"\$BRAINS_DIR/models\" >/dev/null 2>&1 || true")
                appendLine("  M=\$(ls -S \"\$BRAINS_DIR/models\"/*.gguf \"$appModelsDir\"/*.gguf /sdcard/WaylandDroid/.brains/models/*.gguf ~/storage/shared/WaylandDroid/.brains/models/*.gguf 2>/dev/null | head -n1)")
                appendLine("  if [ -s \"\$M\" ]; then llama-server -m \"\$M\" -c ${perf.contextSize} -t $threads -ngl ${hw.gpuLayers} --port $portVal --host $bindHost; else echo 'ERRO: Nenhum arquivo .gguf válido extraído ou baixado.'; fi")
                appendLine("else")
                appendLine("  sh \"\$BRAINS_DIR/$outputName\" --server --nobrowser --host $bindHost --port $portVal")
                append("fi")
            }
        }
        return buildString {
            appendLine(unlockPrefix)
            appendLine("BRAINS_DIR=\"\$HOME/WaylandDroid/.brains\"")
            appendLine("mkdir -p \"\$BRAINS_DIR/models\" && cd \"\$BRAINS_DIR\"")
            appendLine("MODEL_PATH=\"\"")
            appendLine("for p in \"$appModelsDir/$modelName\" \"/sdcard/WaylandDroid/.brains/models/$modelName\" \"/storage/emulated/0/WaylandDroid/.brains/models/$modelName\" \"\$HOME/storage/shared/WaylandDroid/.brains/models/$modelName\" \"\$BRAINS_DIR/models/$modelName\" \"\$HOME/WaylandAndroid/.brains/models/$modelName\"; do")
            appendLine("  if [ -r \"\$p\" ] && [ -s \"\$p\" ]; then MODEL_PATH=\"\$p\"; break; fi")
            appendLine("done")
            appendLine("if [ -z \"\$MODEL_PATH\" ]; then")
            appendLine("  for l in \"$appBrainsDir/$outputName\" \"/sdcard/WaylandDroid/.brains/$outputName\" \"/storage/emulated/0/WaylandDroid/.brains/$outputName\" \"\$HOME/storage/shared/WaylandDroid/.brains/$outputName\" \"\$BRAINS_DIR/$outputName\"; do")
            appendLine("    if [ -r \"\$l\" ] && [ -s \"\$l\" ]; then")
            appendLine("      command -v unzip >/dev/null 2>&1 || pkg install -y unzip")
            appendLine("      unzip -o \"\$l\" '*.gguf' -d \"\$BRAINS_DIR/models\" >/dev/null 2>&1 || true")
            appendLine("      [ -s \"\$BRAINS_DIR/models/$modelName\" ] && MODEL_PATH=\"\$BRAINS_DIR/models/$modelName\" && break")
            appendLine("    fi")
            appendLine("  done")
            appendLine("fi")
            appendLine("if [ -z \"\$MODEL_PATH\" ]; then")
            appendLine("  echo 'Baixando modelo GGUF ($modelName)...'")
            appendLine("  if curl -fL --retry 3 -C - -o \"\$BRAINS_DIR/models/$modelName.part\" '$rawUrl'; then")
            appendLine("    mv \"\$BRAINS_DIR/models/$modelName.part\" \"\$BRAINS_DIR/models/$modelName\"")
            appendLine("    MODEL_PATH=\"\$BRAINS_DIR/models/$modelName\"")
            appendLine("  else")
            appendLine("    rm -f \"\$BRAINS_DIR/models/$modelName.part\"")
            appendLine("  fi")
            appendLine("fi")
            appendLine("if [ -z \"\$MODEL_PATH\" ] || [ ! -s \"\$MODEL_PATH\" ]; then")
            appendLine("  MODEL_PATH=\$(ls -S \"\$BRAINS_DIR/models\"/*.gguf \"$appModelsDir\"/*.gguf /sdcard/WaylandDroid/.brains/models/*.gguf ~/storage/shared/WaylandDroid/.brains/models/*.gguf 2>/dev/null | head -n1)")
            appendLine("fi")
            appendLine("if [ -z \"\$MODEL_PATH\" ] || [ ! -s \"\$MODEL_PATH\" ]; then")
            appendLine("  echo 'ERRO: Modelo $modelName não encontrado e download falhou ($rawUrl).'")
            appendLine("else")
            appendLine("  cat << 'EOF' > \"\$BRAINS_DIR/models/.args\"")
            appendLine(argsText)
            appendLine("EOF")
            appendLine("  if [ -n \"\$TERMUX_VERSION\" ] || [ -d /data/data/com.termux ]; then")
            appendLine("    command -v llama-server >/dev/null 2>&1 || (pkg update -y && pkg install -y llama-cpp)")
            appendLine("    llama-server -m \"\$MODEL_PATH\" -c ${perf.contextSize} -t $threads -ngl ${hw.gpuLayers} --port $portVal --host $bindHost")
            appendLine("  else")
            appendLine("    if [ ! -s \"\$BRAINS_DIR/$outputName\" ]; then")
            appendLine("      if [ ! -s \"\$BRAINS_DIR/llamafile\" ]; then curl -fL --retry 3 -o \"\$BRAINS_DIR/llamafile.part\" '$LLAMAFILE_BASE_URL/llamafile-$LLAMAFILE_VERSION' && mv \"\$BRAINS_DIR/llamafile.part\" \"\$BRAINS_DIR/llamafile\" && chmod 755 \"\$BRAINS_DIR/llamafile\"; fi")
            appendLine("      if [ ! -s \"\$BRAINS_DIR/zipalign\" ]; then curl -fL --retry 3 -o \"\$BRAINS_DIR/zipalign.part\" '$LLAMAFILE_BASE_URL/zipalign-$LLAMAFILE_VERSION' && mv \"\$BRAINS_DIR/zipalign.part\" \"\$BRAINS_DIR/zipalign\" && chmod 755 \"\$BRAINS_DIR/zipalign\"; fi")
            appendLine("      cp \"\$BRAINS_DIR/llamafile\" \"\$BRAINS_DIR/$outputName\" && (cd \"\$BRAINS_DIR/models\" && sh ../zipalign -j0 ../$outputName $modelName .args)")
            appendLine("    fi")
            appendLine("    sh \"\$BRAINS_DIR/$outputName\" --server --nobrowser --host $bindHost --port $portVal")
            appendLine("  fi")
            append("fi")
        }
    }

    private fun showRemoveModelsDialog() {
        val modelFiles = mutableListOf<File>()
        brainsDir.listFiles()?.filter {
            it.isFile && (it.name.endsWith(".llamafile", true) || it.name == "llamafile" || it.name == "zipalign" || it.name == "run_server.sh")
        }?.sortedBy { it.name }?.let { modelFiles.addAll(it) }

        modelsDir.listFiles()?.filter {
            it.isFile && (it.name.endsWith(".gguf", true) || it.name == ".args")
        }?.sortedBy { it.name }?.let { modelFiles.addAll(it) }

        if (modelFiles.isEmpty()) {
            Toast.makeText(this, "Nenhum cérebro salvo em WaylandDroid/.brains.", Toast.LENGTH_SHORT).show()
            brainStatusText.text = getSavedBrainsSummary()
            return
        }

        val labels = modelFiles.map { f ->
            val mb = max(1L, f.length() / (1024L * 1024L))
            val prefix = if (f.parentFile?.name == "models") "models/" else ""
            "$prefix${f.name} (${mb} MB)"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Remover Cérebros (WaylandDroid/.brains)")
            .setItems(labels) { _, which ->
                val target = modelFiles[which]
                AlertDialog.Builder(this)
                    .setTitle("Confirmar Remoção")
                    .setMessage("Deseja apagar '${target.name}' de WaylandDroid/.brains?")
                    .setPositiveButton("Remover") { _, _ ->
                        BridgeSessionService.stopServerOnly(this)
                        val deleted = target.delete()
                        if (selectedDownloadedFile?.absolutePath == target.absolutePath) {
                            selectedDownloadedFile = null
                        }
                        refreshDownloadedLlms()
                        brainStatusText.text = getSavedBrainsSummary()
                        Toast.makeText(
                            this,
                            if (deleted) "Removido: ${target.name}" else "Não foi possível remover.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            .setNeutralButton("Apagar Todos") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Apagar Todos os Cérebros?")
                    .setMessage("Isso removerá todos os arquivos .llamafile e .gguf de WaylandDroid/.brains.")
                    .setPositiveButton("Apagar Tudo") { _, _ ->
                        BridgeSessionService.stopServerOnly(this)
                        var count = 0
                        modelFiles.forEach { if (it.delete()) count++ }
                        selectedDownloadedFile = null
                        refreshDownloadedLlms()
                        brainStatusText.text = getSavedBrainsSummary()
                        Toast.makeText(this, "$count arquivo(s) removido(s).", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun getAvailableMb(dir: File): Long {
        return try {
            val st = StatFs(dir.absolutePath)
            st.availableBytes / (1024L * 1024L)
        } catch (_: Exception) {
            -1L
        }
    }

    private fun getSavedBrainsSummary(): String {
        val llamafiles = brainsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".llamafile", true) } ?: emptyList()
        val ggufs = modelsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".gguf", true) } ?: emptyList()
        val freeMb = getAvailableMb(brainsDir)
        val freeLabel = if (freeMb >= 0L) " · Espaço livre: ${freeMb} MB" else ""
        if (llamafiles.isEmpty() && ggufs.isEmpty()) {
            return "Nenhum .llamafile/.gguf salvo ainda$freeLabel. Toque em 'Baixar + Empacotar Novo Cérebro'."
        }
        val parts = mutableListOf<String>()
        llamafiles.forEach { parts.add("${it.name} (${it.length() / (1024 * 1024)} MB)") }
        ggufs.forEach { parts.add("models/${it.name} (${it.length() / (1024 * 1024)} MB)") }
        return "Salvos: " + parts.joinToString(", ") + freeLabel
    }

    private fun checkServerHealth(baseUrl: String): Boolean {
        return try {
            val clean = baseUrl.trimEnd('/')
            val conn = (URL("$clean/health").openConnection() as HttpURLConnection).apply {
                connectTimeout = 900
                readTimeout = 900
            }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadToFile(urlStr: String, destFile: File, label: String) {
        val partFile = File(destFile.parentFile, destFile.name + ".download-part")
        var existingBytes = if (partFile.exists()) partFile.length() else 0L

        fun openDownloadConn(rangeStart: Long): HttpURLConnection {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15000
                readTimeout = 30000
                if (rangeStart > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStart-")
                }
            }
            conn.connect()
            return conn
        }

        var conn = openDownloadConn(existingBytes)
        if (conn.responseCode == 416) {
            conn.disconnect()
            partFile.delete()
            existingBytes = 0L
            conn = openDownloadConn(0L)
        }

        val code = conn.responseCode
        if (code !in 200..299 && code != 206) {
            conn.disconnect()
            throw Exception("$label: HTTP $code")
        }

        val isResuming = (code == 206 && existingBytes > 0L)
        if (!isResuming && existingBytes > 0L) {
            existingBytes = 0L
        }

        val remainingLen = conn.contentLengthLong
        val total = if (remainingLen > 0L) existingBytes + remainingLen else -1L
        val freeBytes = try {
            StatFs(destFile.parentFile?.absolutePath ?: filesDir.absolutePath).availableBytes
        } catch (_: Exception) {
            Long.MAX_VALUE
        }
        if (remainingLen > 0L && freeBytes < remainingLen + (32L * 1024L * 1024L)) {
            conn.disconnect()
            val availMb = freeBytes / (1024L * 1024L)
            val needMb = (remainingLen / (1024L * 1024L)) + 32L
            throw Exception("Espaço insuficiente para $label: livre ${availMb} MB, necessário ${needMb} MB.")
        }

        runOnUiThread {
            if (total > 0) {
                brainProgress.isIndeterminate = false
                brainProgress.progress = ((existingBytes * 100) / total).toInt().coerceIn(0, 100)
            } else {
                brainProgress.isIndeterminate = true
            }
            if (freeBytes < 1024L * 1024L * 1024L) {
                Toast.makeText(
                    this,
                    "Aviso: pouco espaço livre (${freeBytes / (1024L * 1024L)} MB).",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        conn.inputStream.use { input ->
            FileOutputStream(partFile, isResuming).use { output ->
                val buf = ByteArray(16384)
                var downloaded = existingBytes
                var lastUi = 0L
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    downloaded += read
                    val now = System.currentTimeMillis()
                    if (now - lastUi > 300) {
                        lastUi = now
                        val mb = downloaded / (1024 * 1024)
                        val pct = if (total > 0) ((downloaded * 100) / total).toInt() else 0
                        runOnUiThread {
                            if (total > 0) brainProgress.progress = pct
                            val modeTag = if (isResuming) "Retomando" else "Baixando"
                            brainStatusText.text = "$modeTag $label: ${mb} MB (${pct}%)"
                        }
                    }
                }
            }
        }
        conn.disconnect()
        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
            partFile.copyTo(destFile, overwrite = true)
            partFile.delete()
        }
    }

    private fun startDownloadBrain() {
        val rawUrl = brainUrlInput.text.toString().trim()
        val parsed = try { URL(rawUrl) } catch (_: Exception) { null }
        if (parsed == null || parsed.protocol != "https") {
            brainStatusText.text = "Informe uma URL HTTPS válida (.gguf ou .llamafile)."
            return
        }

        val (modelName, outputName) = resolveTargetNames(preferDownloaded = false)
        val isDirectLlamafile = modelName.endsWith(".llamafile", true)

        brainProgress.visibility = View.VISIBLE
        brainProgress.isIndeterminate = true
        brainStatusText.text = "Preparando motor llamafile-$LLAMAFILE_VERSION + $outputName..."

        Thread {
            try {
                if (isDirectLlamafile) {
                    val outFile = File(brainsDir, outputName)
                    downloadToFile(rawUrl, outFile, outputName)
                    outFile.setExecutable(true, false)
                    selectedDownloadedFile = outFile
                } else {
                    val llamafileBin = File(brainsDir, "llamafile")
                    if (!llamafileBin.exists()) {
                        downloadToFile("$LLAMAFILE_BASE_URL/llamafile-$LLAMAFILE_VERSION", llamafileBin, "llamafile")
                    }
                    llamafileBin.setExecutable(true, false)

                    val zipalignBin = File(brainsDir, "zipalign")
                    if (!zipalignBin.exists()) {
                        downloadToFile("$LLAMAFILE_BASE_URL/zipalign-$LLAMAFILE_VERSION", zipalignBin, "zipalign")
                    }
                    zipalignBin.setExecutable(true, false)

                    val ggufFile = File(modelsDir, modelName)
                    if (!ggufFile.exists()) {
                        downloadToFile(rawUrl, ggufFile, modelName)
                    }

                    val argsFile = File(modelsDir, ".args")
                    argsFile.writeText(buildArgsText(modelName))

                    runOnUiThread {
                        brainProgress.isIndeterminate = true
                        brainStatusText.text = "Empacotando $outputName com zipalign + .args..."
                    }

                    val outputFile = File(brainsDir, outputName)
                    llamafileBin.copyTo(outputFile, overwrite = true)
                    outputFile.setExecutable(true, false)

                    try {
                        val proc = ProcessBuilder(
                            "sh",
                            zipalignBin.absolutePath,
                            "-j0",
                            outputFile.absolutePath,
                            modelName,
                            ".args"
                        ).directory(modelsDir).redirectErrorStream(true).start()
                        val exit = proc.waitFor()
                        if (exit != 0) {
                            outputFile.delete()
                            selectedDownloadedFile = ggufFile
                        } else {
                            argsFile.delete()
                            selectedDownloadedFile = outputFile
                        }
                    } catch (_: Exception) {
                        outputFile.delete()
                        selectedDownloadedFile = ggufFile
                    }
                }

                File(brainsDir, "run_server.sh").writeText(
                    "#!/system/bin/sh\n" + buildTermuxSetupAndRunCommand() + "\n"
                )

                runOnUiThread {
                    brainProgress.visibility = View.GONE
                    refreshDownloadedLlms()
                    brainStatusText.text = getSavedBrainsSummary() + "\nToque em 'Ligar Cérebro (:8080)' acima para subir."
                    Toast.makeText(this, "Cérebro pronto em WaylandDroid/.brains/", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    brainProgress.visibility = View.GONE
                    brainStatusText.text = "Erro ao baixar/empacotar: ${e.message}"
                }
            }
        }.start()
    }

    private fun currentUbuntuPort(): Int {
        val parsedTop = if (::topUbuntuPortInput.isInitialized) topUbuntuPortInput.text.toString().trim().toIntOrNull() else null
        val parsedCard = if (::ubuntuPortInput.isInitialized) ubuntuPortInput.text.toString().trim().toIntOrNull() else null
        return (parsedTop ?: parsedCard ?: ubuntuPort).coerceIn(1024, 65535)
    }

    private fun setExposeLanCheckedSynced(checked: Boolean) {
        syncingLanControls = true
        ubuntuExposeLan = checked
        if (::topExposeLanCheck.isInitialized && topExposeLanCheck.isChecked != checked) {
            topExposeLanCheck.isChecked = checked
        }
        if (::ubuntuExposeLanCheck.isInitialized && ubuntuExposeLanCheck.isChecked != checked) {
            ubuntuExposeLanCheck.isChecked = checked
        }
        syncingLanControls = false
        refreshUbuntuLanStatus()
    }

    private fun setPortInputsSynced(portVal: Int) {
        syncingLanControls = true
        ubuntuPort = portVal
        val str = portVal.toString()
        if (::topUbuntuPortInput.isInitialized && topUbuntuPortInput.text.toString().trim() != str) {
            topUbuntuPortInput.setText(str)
        }
        if (::ubuntuPortInput.isInitialized && ubuntuPortInput.text.toString().trim() != str) {
            ubuntuPortInput.setText(str)
        }
        syncingLanControls = false
    }

    private fun syncPortTextFromInput(raw: String, fromTop: Boolean) {
        syncingLanControls = true
        val trimmed = raw.trim()
        val parsed = trimmed.toIntOrNull()
        if (parsed != null && parsed in 1024..65535) {
            ubuntuPort = parsed
        }
        if (fromTop) {
            if (::ubuntuPortInput.isInitialized && ubuntuPortInput.text.toString() != raw) {
                ubuntuPortInput.setText(raw)
            }
        } else {
            if (::topUbuntuPortInput.isInitialized && topUbuntuPortInput.text.toString() != raw) {
                topUbuntuPortInput.setText(raw)
            }
        }
        syncingLanControls = false
        refreshUbuntuLanStatus()
    }

    private fun refreshUbuntuLanStatus(detected: UbuntuContainerManager.LlamafileEndpointDetection? = null) {
        val port = detected?.activePort ?: detectedLlamafilePort ?: currentUbuntuPort()
        val ips = detected?.lanIps ?: UbuntuContainerManager(this, waylandRootDir).getLanIpAddresses()
        val ipStr = ips.firstOrNull() ?: "sem Wi-Fi/Hotspot"
        val statusMsg = if (BridgeSessionService.isForwarderRunning) {
            if (::btnExposeUbuntuPort.isInitialized) {
                btnExposeUbuntuPort.text = "Fechar Rede :${BridgeSessionService.forwarderPublicPort}"
                btnExposeUbuntuPort.background = buttonDrawable("#DC2626")
            }
            if (::btnTopExposeLan.isInitialized) {
                btnTopExposeLan.text = "Fechar Rede :${BridgeSessionService.forwarderPublicPort}"
                btnTopExposeLan.background = buttonDrawable("#DC2626")
            }
            "PORTA EXPOSTA NA REDE: http://$ipStr:${BridgeSessionService.forwarderPublicPort} -> 127.0.0.1:${BridgeSessionService.forwarderTargetPort}"
        } else {
            if (::btnExposeUbuntuPort.isInitialized) {
                btnExposeUbuntuPort.text = "Expor na Rede"
                btnExposeUbuntuPort.background = buttonDrawable("#2563EB")
            }
            if (::btnTopExposeLan.isInitialized) {
                btnTopExposeLan.text = "Expor na Rede"
                btnTopExposeLan.background = buttonDrawable("#2563EB")
            }
            val activeTag = if (detected?.activePort != null) "llamafile ATIVO em :$port" else "porta padrão :$port"
            if (ubuntuExposeLan) {
                "Modo LAN 0.0.0.0 ativo ($activeTag) -> http://$ipStr:$port"
            } else {
                "IP do celular: $ipStr · $activeTag · URL: http://$ipStr:$port"
            }
        }
        if (::ubuntuLanStatusText.isInitialized) ubuntuLanStatusText.text = statusMsg
        if (::topLanStatusText.isInitialized) topLanStatusText.text = statusMsg
    }

    private fun refreshDetectedEndpointAsync(showToast: Boolean) {
        Thread {
            val mgr = UbuntuContainerManager(this, waylandRootDir)
            val det = mgr.detectLlamafileEndpoint(currentUbuntuPort())
            runOnUiThread {
                val activePort = det.activePort
                if (activePort != null) {
                    detectedLlamafilePort = activePort
                    val curPortText = if (::ubuntuPortInput.isInitialized) ubuntuPortInput.text.toString().trim() else ""
                    if (curPortText.isEmpty() || curPortText == "8080") {
                        setPortInputsSynced(activePort)
                    } else {
                        ubuntuPort = activePort
                    }
                }
                val displayPort = activePort ?: detectedLlamafilePort ?: currentUbuntuPort()
                val ipLabel = det.primaryLanIp ?: "sem Wi-Fi/Hotspot"
                val allIps = if (det.lanIps.isNotEmpty()) det.lanIps.joinToString(", ") else "127.0.0.1"
                val extraPorts = det.listeningPorts.filter { it != activePort }
                val extraSuffix = if (extraPorts.isNotEmpty()) " | Outras portas: ${extraPorts.joinToString(",")}" else ""
                val bestHost = if (det.primaryLanIp != null && (det.lanReachable || ubuntuExposeLan || BridgeSessionService.isForwarderRunning)) {
                    det.primaryLanIp
                } else {
                    "127.0.0.1"
                }
                val bestUrl = "http://$bestHost:$displayPort"

                if (::btnStartServer.isInitialized) {
                    btnStartServer.text = "Ligar Cérebro (:$displayPort)"
                }
                if (::btnOpenQwenBrowser.isInitialized) {
                    btnOpenQwenBrowser.text = "Abrir Cérebro no Navegador (:$displayPort)"
                }
                if (::brainWebUrlInput.isInitialized) {
                    val curUrl = brainWebUrlInput.text.toString().trim()
                    if (curUrl.isEmpty() || curUrl.startsWith("http://127.0.0.1:") || curUrl == lastAutoDetectedUrl) {
                        brainWebUrlInput.setText(bestUrl)
                    }
                }
                lastAutoDetectedUrl = bestUrl

                if (::detectedEndpointText.isInitialized) {
                    val statusTag = when {
                        activePort != null && det.lanReachable -> "ATIVO NA REDE (${det.source})"
                        activePort != null -> "ATIVO LOCAL (${det.source})"
                        else -> "cérebro offline (porta $displayPort)"
                    }
                    detectedEndpointText.setTextColor(
                        Color.parseColor(if (activePort != null) "#6EE7B7" else "#93C5FD")
                    )
                    detectedEndpointText.text =
                        "IP celular: $ipLabel ($allIps)\n" +
                        "Porta llamafile: :$displayPort · $statusTag$extraSuffix\n" +
                        "URL: ${det.summaryUrl}"
                }

                refreshUbuntuLanStatus(det)

                if (showToast) {
                    val msg = if (activePort != null) {
                        "Detectado! IP $ipLabel | llamafile na porta :$activePort"
                    } else {
                        "IP do celular: $ipLabel · Nenhum cérebro ativo ainda (padrão :$displayPort)"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun copyDetectedEndpointUrl() {
        Thread {
            val mgr = UbuntuContainerManager(this, waylandRootDir)
            val det = mgr.detectLlamafileEndpoint(currentUbuntuPort())
            val port = det.activePort ?: detectedLlamafilePort ?: currentUbuntuPort()
            val host = det.primaryLanIp ?: "127.0.0.1"
            val url = "http://$host:$port"
            runOnUiThread {
                if (::brainWebUrlInput.isInitialized) brainWebUrlInput.setText(url)
                lastAutoDetectedUrl = url
                runCatching {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("llamafile_endpoint", url))
                }
                refreshDetectedEndpointAsync(showToast = false)
                Toast.makeText(this, "Endpoint definido e copiado: $url", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun toggleUbuntuLanPort() {
        if (BridgeSessionService.isForwarderRunning) {
            BridgeSessionService.stopPortForwarder(this)
            Toast.makeText(this, "Porta fechada na rede LAN.", Toast.LENGTH_SHORT).show()
            ubuntuLanStatusText.postDelayed({
                refreshBackgroundBanner()
                refreshDetectedEndpointAsync(showToast = false)
            }, 200)
            return
        }
        Toast.makeText(this, "Detectando IP do celular e porta do llamafile...", Toast.LENGTH_SHORT).show()
        Thread {
            val mgr = UbuntuContainerManager(this, waylandRootDir)
            val det = mgr.detectLlamafileEndpoint(currentUbuntuPort())
            val port = det.activePort ?: currentUbuntuPort()
            val ip = det.primaryLanIp ?: "127.0.0.1"
            val lanUrl = "http://$ip:$port"
            runOnUiThread {
                detectedLlamafilePort = det.activePort
                setPortInputsSynced(port)
                setExposeLanCheckedSynced(true)
                BridgeSessionService.startPortForwarder(this, port, port)
                if (::brainWebUrlInput.isInitialized) {
                    brainWebUrlInput.setText(lanUrl)
                    lastAutoDetectedUrl = lanUrl
                }
                runCatching {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ubuntu_lan_url", lanUrl))
                }
                Toast.makeText(this, "Porta $port exposta na rede! URL copiada: $lanUrl", Toast.LENGTH_LONG).show()
                ubuntuLanStatusText.postDelayed({
                    refreshBackgroundBanner()
                    refreshDetectedEndpointAsync(showToast = false)
                }, 250)
            }
        }.start()
    }

    private fun exposePortViaUbuntuContainer() {
        Toast.makeText(this, "Preparando porta na LAN pelo Container Ubuntu...", Toast.LENGTH_SHORT).show()
        Thread {
            val mgr = UbuntuContainerManager(this, waylandRootDir)
            val det = mgr.detectLlamafileEndpoint(currentUbuntuPort())
            val port = det.activePort ?: currentUbuntuPort()
            val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
                ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
            runOnUiThread {
                detectedLlamafilePort = det.activePort
                setPortInputsSynced(port)
                setExposeLanCheckedSynced(true)
                if (!BridgeSessionService.isForwarderRunning) {
                    BridgeSessionService.startPortForwarder(this, port, port)
                }
                val intent = Intent(this, UbuntuShellActivity::class.java).apply {
                    putExtra("GPU_BACKEND", gpu.id)
                    putExtra("EXPOSE_LAN", true)
                    putExtra("AUTO_EXPOSE_LAN", true)
                    putExtra("PORT", port)
                }
                startActivity(intent)
            }
        }.start()
    }

    private fun openUbuntuContainer() {
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val intent = Intent(this, UbuntuShellActivity::class.java).apply {
            putExtra("GPU_BACKEND", gpu.id)
            putExtra("EXPOSE_LAN", ubuntuExposeLan)
            putExtra("PORT", currentUbuntuPort())
        }
        startActivity(intent)
    }

    private fun launchBrainInsideUbuntu() {
        val (modelName, outputName) = resolveTargetNames()
        val rawUrl = resolveTargetUrl(modelName, outputName)
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val intent = Intent(this, UbuntuShellActivity::class.java).apply {
            putExtra("AUTO_RUN_BRAIN", true)
            putExtra("BRAIN_MODEL_FILE", modelName)
            putExtra("BRAIN_LLAMAFILE_NAME", outputName)
            putExtra("BRAIN_MODEL_URL", rawUrl)
            putExtra("GPU_BACKEND", gpu.id)
            putExtra("EXPOSE_LAN", ubuntuExposeLan)
            putExtra("PORT", currentUbuntuPort())
        }
        startActivity(intent)
    }

    private fun startLlamafileServer() {
        val runMode = runModeOptions.getOrNull(selectedRunModeIndex)?.mode ?: "termux_llama_server"
        if (runMode == "ubuntu_container") {
            launchBrainInsideUbuntu()
            return
        }

        val (modelName, outputName) = resolveTargetNames()
        val packagedLlamafile = File(brainsDir, outputName)
        val engineBin = File(brainsDir, "llamafile")
        val ggufFile = File(modelsDir, modelName)
        val portVal = currentUbuntuPort()
        val bindHost = if (ubuntuExposeLan) "0.0.0.0" else "127.0.0.1"
        val baseUrl = brainWebUrlInput.text.toString().trim().ifEmpty { "http://127.0.0.1:$portVal" }

        brainProgress.visibility = View.VISIBLE
        brainProgress.isIndeterminate = true
        brainStatusText.text = if (runMode == "llamafile_sh") {
            "Ligando .llamafile: sh ./$outputName --server ($bindHost:$portVal)..."
        } else {
            "Verificando/iniciando cérebro :$portVal ..."
        }

        Thread {
            if (checkServerHealth(baseUrl)) {
                runOnUiThread {
                    brainProgress.visibility = View.GONE
                    brainStatusText.text = "Cérebro já está ativo em $baseUrl!"
                }
                return@Thread
            }

            if (isTermuxInstalled() &&
                ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
            ) {
                runOnUiThread {
                    brainProgress.visibility = View.GONE
                    brainStatusText.text = "Chamando Termux para ligar o cérebro (:$portVal)..."
                    dispatchTermuxRunCommand(buildTermuxSetupAndRunCommand())
                }
                return@Thread
            }

            val hw = hardwareOptions.getOrNull(selectedHardwareIndex) ?: hardwareOptions[0]
            val perf = perfOptions.getOrNull(selectedPerfIndex) ?: perfOptions[0]
            val threads = resolveThreadsCount()

            val cmd: List<String>? = when {
                packagedLlamafile.exists() -> listOf(
                    "sh",
                    packagedLlamafile.absolutePath,
                    "--server",
                    "--nobrowser",
                    "--host",
                    bindHost,
                    "--port",
                    portVal.toString()
                )
                engineBin.exists() && ggufFile.exists() -> listOf(
                    "sh",
                    engineBin.absolutePath,
                    "-m",
                    ggufFile.absolutePath,
                    "-c",
                    perf.contextSize.toString(),
                    "-n",
                    "512",
                    "--threads",
                    threads.toString(),
                    "--gpu",
                    hw.backend,
                    "-ngl",
                    hw.gpuLayers.toString(),
                    "--load-mode",
                    "mmap",
                    "--server",
                    "--nobrowser",
                    "--host",
                    bindHost,
                    "--port",
                    portVal.toString()
                )
                else -> null
            }

            if (cmd == null) {
                runOnUiThread {
                    brainProgress.visibility = View.GONE
                    brainStatusText.text = "Baixe primeiro na seção 3 ou execute via Termux."
                    showTermuxShDialog("Nenhum .llamafile/.gguf encontrado localmente ainda.")
                }
                return@Thread
            }

            try {
                BridgeSessionService.startServer(this, cmd, brainsDir.absolutePath, outputName, portVal)

                var online = false
                for (i in 0 until 24) {
                    Thread.sleep(500)
                    if (checkServerHealth(baseUrl)) {
                        online = true
                        break
                    }
                    if (i >= 4 && !BridgeSessionService.isServerRunning) break
                }

                runOnUiThread {
                    brainProgress.visibility = View.GONE
                    refreshBackgroundBanner()
                    if (online) {
                        brainStatusText.text = "Cérebro ativo em 2º plano ($baseUrl)!"
                        Toast.makeText(this, "Cérebro ativo em 2º plano na porta $portVal!", Toast.LENGTH_SHORT).show()
                        refreshDetectedEndpointAsync(showToast = false)
                    } else {
                        val detail = BridgeSessionService.recentLog.trim().ifEmpty {
                            "O Android bloqueou execução direta na pasta privada (SELinux noexec)."
                        }
                        brainStatusText.text = "Não foi possível abrir direto pelo APK: $detail"
                        showTermuxShDialog(detail)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    brainProgress.visibility = View.GONE
                    val msg = e.message ?: "Permission denied"
                    brainStatusText.text = "Execução local bloqueada ($msg). Use sh no Termux."
                    showTermuxShDialog(msg)
                }
            }
        }.start()
    }

    private fun openQwenInBrowser() {
        val raw = brainWebUrlInput.text.toString().trim()
        val parsed = try { URL(raw) } catch (_: Exception) { null }
        if (parsed == null || (parsed.protocol != "http" && parsed.protocol != "https")) {
            Toast.makeText(this, "Informe uma URL http:// ou https:// válida.", Toast.LENGTH_SHORT).show()
            return
        }
        val targetUrl = parsed.toString()
        val urlPort = if (parsed.port > 0) parsed.port else currentUbuntuPort()
        Thread {
            val isOnline = checkServerHealth(targetUrl)
            runOnUiThread {
                if (isOnline) {
                    launchBrowserIntent(targetUrl)
                } else {
                    val (_, outputName) = resolveTargetNames()
                    AlertDialog.Builder(this)
                        .setTitle("Cérebro offline em :$urlPort")
                        .setMessage(
                            "Ainda não há resposta em $targetUrl.\n\n" +
                                "Recomendado iniciar com:\nsh ./$outputName --server\n\nO que deseja fazer?"
                        )
                        .setPositiveButton("Ligar Cérebro") { _, _ -> startLlamafileServer() }
                        .setNeutralButton("Comando Termux") { _, _ -> showTermuxShDialog(null) }
                        .setNegativeButton("Abrir Mesmo Assim") { _, _ -> launchBrowserIntent(targetUrl) }
                        .show()
                }
            }
        }.start()
    }

    private fun showTermuxShDialog(reason: String?) {
        val (modelName, outputName) = resolveTargetNames()
        val fullCmd = buildTermuxSetupAndRunCommand()
        val quickCmd = resolveQuickShCommand(modelName, outputName)
        runCatching {
            File(brainsDir, "run_server.sh").writeText("#!/system/bin/sh\n" + fullCmd + "\n")
        }
        val message = buildString {
            if (!reason.isNullOrBlank()) {
                appendLine("Motivo: $reason")
                appendLine()
            }
            appendLine("No Termux/Android, o script já destrava allow-external-apps=true, procura seu .gguf em WaylandDroid e baixa via curl -fL caso falte.")
            appendLine()
            appendLine("Comando pronto (:8080):")
            appendLine(quickCmd)
        }

        AlertDialog.Builder(this)
            .setTitle("Ligar Cérebro no Termux (:8080)")
            .setMessage(message)
            .setPositiveButton("Copiar + Abrir Termux") { _, _ ->
                copyCommandToClipboard("llamafile_full", fullCmd)
                packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
                Toast.makeText(this, "Comando completo copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Rodar no Ubuntu (:8080)") { _, _ -> launchBrainInsideUbuntu() }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ============================================================
    // 2: GITHUB IMPORTER & APLICATIVOS CRIADOS (WaylandDroid/)
    // ============================================================

    private fun parseGithubOwnerRepo(raw: String): Pair<String, String>? {
        val cleaned = raw.trim().removeSuffix("/").removeSuffix(".git")
        val shortMatch = Regex("^([a-zA-Z0-9_.-]+)/([a-zA-Z0-9_.-]+)$").find(cleaned)
        if (shortMatch != null) {
            return shortMatch.groupValues[1] to shortMatch.groupValues[2]
        }
        return try {
            val u = URL(cleaned)
            if (u.protocol != "https" || u.host.lowercase() != "github.com") return null
            val parts = u.path.split("/").filter { it.isNotEmpty() }
            if (parts.size < 2) null else parts[0] to parts[1]
        } catch (_: Exception) {
            null
        }
    }

    private fun startGithubDownload() {
        val parsed = parseGithubOwnerRepo(githubUrlInput.text.toString())
        if (parsed == null) {
            importStatusText.text = "Informe um link válido do GitHub (ex: https://github.com/dono/repo)."
            return
        }
        val (owner, repo) = parsed
        val rawName = appNameInput.text.toString().trim().ifEmpty { repo }
        val safeApp = rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val appDir = File(waylandRootDir, safeApp)
        val srcDir = File(appDir, "src").apply { mkdirs() }
        val instructions = instructionsInput.text.toString().trim()
        val chosenBrain = selectedDownloadedFile?.name
            ?: qwenPresets.getOrNull(selectedPresetIndex)?.outputLlamafileName
            ?: "Qwen-Coder-0.5B.llamafile"

        importProgress.visibility = View.VISIBLE
        importProgress.isIndeterminate = false
        importProgress.progress = 15
        importStatusText.text = "Baixando repositório $owner/$repo..."

        Thread {
            try {
                val repoConn = (URL("https://api.github.com/repos/$owner/$repo").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "WineDroid-Wayland")
                }
                if (repoConn.responseCode !in 200..299) {
                    throw Exception("Repositório não encontrado (HTTP ${repoConn.responseCode})")
                }
                val repoJson = JSONObject(repoConn.inputStream.bufferedReader().readText())
                val branch = repoJson.optString("default_branch", "main")

                val treeConn = (URL("https://api.github.com/repos/$owner/$repo/git/trees/$branch?recursive=1").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "WineDroid-Wayland")
                }
                if (treeConn.responseCode !in 200..299) {
                    throw Exception("Erro ao listar arquivos (HTTP ${treeConn.responseCode})")
                }
                val treeJson = JSONObject(treeConn.inputStream.bufferedReader().readText())
                val treeArr = treeJson.optJSONArray("tree") ?: throw Exception("Árvore vazia")

                val allowedExts = setOf(".c", ".h", ".cpp", ".hpp", ".rs", ".py", ".sh", ".md", ".txt", ".cmake", ".mk", ".json", ".kt", ".xml")
                val targets = mutableListOf<String>()
                for (i in 0 until treeArr.length()) {
                    val item = treeArr.getJSONObject(i)
                    if (item.optString("type") != "blob") continue
                    if (item.optLong("size", 0L) > 180_000L) continue
                    val p = item.optString("path")
                    val name = File(p).name
                    if (allowedExts.any { p.endsWith(it, true) } || name == "Makefile" || name == "CMakeLists.txt") {
                        targets.add(p)
                    }
                    if (targets.size >= 24) break
                }

                runOnUiThread {
                    importProgress.progress = 55
                    importStatusText.text = "Baixando ${targets.size} arquivos para WaylandDroid/$safeApp..."
                }

                var savedCount = 0
                for (relPath in targets) {
                    val outFile = File(srcDir, relPath)
                    if (!outFile.canonicalPath.startsWith(srcDir.canonicalPath + File.separator)) continue
                    outFile.parentFile?.mkdirs()
                    val rawUrl = "https://raw.githubusercontent.com/$owner/$repo/$branch/$relPath"
                    try {
                        val fConn = URL(rawUrl).openConnection() as HttpURLConnection
                        if (fConn.responseCode in 200..299) {
                            fConn.inputStream.use { inp ->
                                FileOutputStream(outFile).use { out -> inp.copyTo(out) }
                            }
                            savedCount++
                        }
                    } catch (_: Exception) {}
                }

                val prompt = buildString {
                    appendLine("CÉREBRO ORQUESTRADOR: $chosenBrain")
                    appendLine("PASTA: WaylandDroid/$safeApp")
                    appendLine("ORIGEM: https://github.com/$owner/$repo")
                    appendLine("INSTRUÇÕES: $instructions")
                    appendLine("ARQUIVOS:")
                    targets.forEach { appendLine("- src/$it") }
                }
                File(appDir, "brain_prompt.txt").writeText(prompt)
                File(appDir, "bridge.meta.json").writeText(
                    JSONObject().apply {
                        put("name", safeApp)
                        put("github", "$owner/$repo")
                        put("brain", chosenBrain)
                        put("instructions", instructions)
                    }.toString(2)
                )

                runOnUiThread {
                    importProgress.progress = 100
                    importProgress.visibility = View.GONE
                    importStatusText.text = "Pronto! $savedCount arquivos salvos em WaylandDroid/$safeApp"
                    githubUrlInput.setText("")
                    appNameInput.setText("")
                    refreshAppsList()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    importProgress.visibility = View.GONE
                    importStatusText.text = "Erro: ${e.message}"
                }
            }
        }.start()
    }

    private fun seedStarterAppsIfNeeded() {
        val reserved = setOf("wine-apps", "linux-apps")
        val existing = waylandRootDir.listFiles()?.filter {
            it.isDirectory && !it.name.startsWith(".") && !reserved.contains(it.name)
        } ?: emptyList()
        if (existing.isNotEmpty()) return

        val demo1 = File(waylandRootDir, "compositor-c11-demo")
        File(demo1, "src").mkdirs()
        File(demo1, "src/main.c").writeText("#include <wayland-server.h>\nint main(void) { return 0; }\n")
        File(demo1, "brain_prompt.txt").writeText("Mapear janela principal para wl_surface + xdg_toplevel maximizada.")

        val demo2 = File(waylandRootDir, "editor-vetorial-arm64")
        File(demo2, "src").mkdirs()
        File(demo2, "src/canvas_shm.c").writeText("#include <stdint.h>\n// Canvas 2D ARM64 via wl_shm\n")
        File(demo2, "brain_prompt.txt").writeText("Ativar lupa de precisão e arrasto travado para edição vetorial.")
    }

    private fun refreshAppsList() {
        if (!::appsListContainer.isInitialized) return
        appsListContainer.removeAllViews()
        val reserved = setOf("wine-apps", "linux-apps")
        val appDirs = waylandRootDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") && !reserved.contains(it.name) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()

        if (appDirs.isEmpty()) {
            appsListContainer.addView(TextView(this).apply {
                text = "Nenhum aplicativo criado ainda."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 13f
            })
            return
        }

        for (dir in appDirs) {
            val fileCount = dir.walkTopDown().count { it.isFile }
            val itemBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }

            itemBox.addView(TextView(this).apply {
                text = dir.name
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
            })
            itemBox.addView(TextView(this).apply {
                text = "WaylandDroid/${dir.name} · $fileCount arquivo(s)"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                setPadding(0, dp(2), 0, dp(10))
            })

            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(Button(this).apply {
                text = "Abrir App (Wayland)"
                setTextColor(Color.WHITE)
                textSize = 12f
                isAllCaps = false
                background = buttonDrawable("#2563EB")
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(8) }
                setOnClickListener { openCompositorDirect(dir.name, dir) }
            })
            row.addView(Button(this).apply {
                text = "Ver Pasta / Prompt"
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 12f
                isAllCaps = false
                background = buttonDrawable("#334155")
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                setOnClickListener { showAppFolderDialog(dir) }
            })
            itemBox.addView(row)
            appsListContainer.addView(itemBox)
        }
    }

    private fun showAppFolderDialog(appDir: File) {
        val files = appDir.walkTopDown().filter { it.isFile }.map {
            it.relativeTo(appDir).path
        }.take(25).toList()

        val promptFile = File(appDir, "brain_prompt.txt")
        val promptContent = if (promptFile.exists()) promptFile.readText() else "(Sem instruções salvas)"

        val message = buildString {
            appendLine("Pasta: WaylandDroid/${appDir.name}")
            appendLine()
            appendLine("Arquivos (${files.size}):")
            files.forEach { appendLine("• $it") }
            appendLine()
            appendLine("Prompt para o Cérebro Orquestrador:")
            appendLine(promptContent)
        }

        AlertDialog.Builder(this)
            .setTitle(appDir.name)
            .setMessage(message)
            .setPositiveButton("Copiar Prompt") { _, _ ->
                copyCommandToClipboard("winedroid_prompt", promptContent)
                Toast.makeText(this, "Prompt copiado! Cole no Cérebro.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ============================================================
    // ABA WINDOWS (.exe / Wine + Box64 + DXVK)
    // ============================================================

    private fun refreshWineExeList() {
        if (!::wineAppsListContainer.isInitialized) return
        wineAppsListContainer.removeAllViews()
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val exes = mgr.scanWineExecutables()

        if (exes.isEmpty()) {
            wineAppsListContainer.addView(TextView(this).apply {
                text = "Nenhum .exe/.msi encontrado em WaylandDroid/wine-apps/ ainda.\nCopie arquivos para lá ou use 'winecfg' / 'explorer' acima."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(10), dp(12), dp(10))
            })
            return
        }

        for (file in exes) {
            val kb = max(1L, file.length() / 1024L)
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            infoCol.addView(TextView(this).apply {
                text = file.name
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
            })
            infoCol.addView(TextView(this).apply {
                text = "Windows PE · ${kb} KB"
                setTextColor(Color.parseColor("#FDBA74"))
                textSize = 11f
            })
            box.addView(infoCol)
            box.addView(Button(this).apply {
                text = "Executar"
                setTextColor(Color.WHITE)
                textSize = 11f
                isAllCaps = false
                background = buttonDrawable("#EA580C")
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
                setOnClickListener {
                    wineExeInput.setText(file.name)
                    runWineExeViaTermux()
                }
            })
            wineAppsListContainer.addView(box)
        }
    }

    private fun pickDetectedWineExe() {
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val exes = mgr.scanWineExecutables()
        if (exes.isEmpty()) {
            val builtins = arrayOf("winecfg", "explorer", "notepad.exe", "taskmgr.exe", "cmd.exe")
            AlertDialog.Builder(this)
                .setTitle("Nenhum .exe encontrado")
                .setMessage(
                    "Coloque arquivos .exe ou .msi em:\n${mgr.wineAppsDir.absolutePath}\n\n" +
                        "Ou escolha um utilitário padrão do Wine:"
                )
                .setItems(builtins) { _, idx ->
                    wineExeInput.setText(builtins[idx])
                    wineStatusText.text = "Alvo selecionado: ${builtins[idx]}"
                }
                .setNegativeButton("Fechar", null)
                .show()
            return
        }

        val labels = exes.map { "${it.name} (${max(1L, it.length() / 1024L)} KB)" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Executáveis Windows (.exe / .msi)")
            .setItems(labels) { _, which ->
                val chosen = exes[which]
                wineExeInput.setText(chosen.name)
                wineStatusText.text = "Selecionado: ${chosen.name}"
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun runWineExeViaTermux() {
        val target = wineExeInput.text.toString().trim().ifEmpty { "winecfg" }
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val renderer = UbuntuContainerManager.WineRenderer.values().getOrNull(selectedWineRendererIndex)
            ?: UbuntuContainerManager.WineRenderer.DXVK_VULKAN
        val resList = listOf("1280x720", "1600x900", "1920x1080", "800x600")
        val desktopRes = resList.getOrElse(selectedWineResIndex) { "1280x720" }

        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val script = mgr.buildProotRunWineExeScript(target, gpu, renderer, desktopRes)
        copyCommandToClipboard("winedroid_run", script)
        wineStatusText.text = "Executando $target (${renderer.id} · $desktopRes)..."

        if (isTermuxInstalled() &&
            ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        ) {
            dispatchTermuxRunCommand(script)
            return
        }

        if (isTermuxInstalled()) {
            packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
            Toast.makeText(this, "Script WineDroid copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
        } else {
            openCompositorDirect(target, mgr.wineAppsDir)
        }
    }

    private fun installWineBox64ViaTermux() {
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val renderer = UbuntuContainerManager.WineRenderer.values().getOrNull(selectedWineRendererIndex)
            ?: UbuntuContainerManager.WineRenderer.DXVK_VULKAN
        val script = UbuntuContainerManager(this, waylandRootDir).buildProotInstallWineBox64Script(gpu, renderer)
        copyCommandToClipboard("winedroid_install_wine", script)
        wineStatusText.text = "Instalando Wine + Box64 + DXVK no container Ubuntu ARM64..."

        if (isTermuxInstalled() &&
            ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        ) {
            dispatchTermuxRunCommand(script)
            return
        }
        packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
        Toast.makeText(this, "Script Wine + Box64 + DXVK copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
    }

    // ============================================================
    // ABA LINUX (Tradutor ELF / Box64 / Wayland)
    // ============================================================

    private fun refreshLinuxProgramsList() {
        if (!::linuxAppsListContainer.isInitialized) return
        linuxAppsListContainer.removeAllViews()
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val progs = mgr.scanLinuxPrograms()

        if (progs.isEmpty()) {
            linuxAppsListContainer.addView(TextView(this).apply {
                text = "Nenhum programa Linux em WaylandDroid/linux-apps/ ainda.\nCopie binários ELF, .AppImage, .sh ou .deb para lá, ou rode xterm / glxgears acima."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 12f
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(10), dp(12), dp(10))
            })
            return
        }

        for (file in progs) {
            val kb = max(1L, file.length() / 1024L)
            val archInfo = mgr.inspectElfArch(file)
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = cardDrawable("#0F172A", "#334155")
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            infoCol.addView(TextView(this).apply {
                text = file.name
                setTextColor(Color.parseColor("#F8FAFC"))
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
            })
            infoCol.addView(TextView(this).apply {
                text = "$archInfo · ${kb} KB"
                setTextColor(Color.parseColor("#93C5FD"))
                textSize = 11f
            })
            box.addView(infoCol)
            box.addView(Button(this).apply {
                text = "Executar"
                setTextColor(Color.WHITE)
                textSize = 11f
                isAllCaps = false
                background = buttonDrawable("#2563EB")
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
                setOnClickListener {
                    linuxProgramInput.setText(file.name)
                    runLinuxProgramViaTermux()
                }
            })
            linuxAppsListContainer.addView(box)
        }
    }

    private fun pickDetectedLinuxProgram() {
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val progs = mgr.scanLinuxPrograms()
        if (progs.isEmpty()) {
            val builtins = arrayOf("xterm", "glxgears", "xclock", "xeyes", "uname -a && lscpu")
            AlertDialog.Builder(this)
                .setTitle("Nenhum binário em linux-apps/")
                .setMessage(
                    "Coloque binários Linux (ARM64 ou x86_64), .AppImage, .sh ou .deb em:\n${mgr.linuxAppsDir.absolutePath}\n\n" +
                        "Ou escolha um programa Linux padrão para testar:"
                )
                .setItems(builtins) { _, idx ->
                    linuxProgramInput.setText(builtins[idx])
                    linuxStatusText.text = "Alvo Linux selecionado: ${builtins[idx]}"
                }
                .setNegativeButton("Fechar", null)
                .show()
            return
        }

        val labels = progs.map { "${it.name} (${mgr.inspectElfArch(it)})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Programas Linux Detectados")
            .setItems(labels) { _, which ->
                val chosen = progs[which]
                linuxProgramInput.setText(chosen.name)
                linuxStatusText.text = "Selecionado: ${chosen.name} (${mgr.inspectElfArch(chosen)})"
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun runLinuxProgramViaTermux() {
        val target = linuxProgramInput.text.toString().trim().ifEmpty { "xterm" }
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val abi = UbuntuContainerManager.LinuxAbiMode.values().getOrNull(selectedLinuxAbiIndex)
            ?: UbuntuContainerManager.LinuxAbiMode.AUTO
        val mgr = UbuntuContainerManager(this, waylandRootDir)
        val script = mgr.buildProotRunLinuxProgramScript(target, gpu, abi)
        copyCommandToClipboard("winedroid_linux_run", script)
        linuxStatusText.text = "Executando $target (${abi.id} · ${gpu.id})..."

        if (isTermuxInstalled() &&
            ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        ) {
            dispatchTermuxRunCommand(script)
            return
        }
        if (isTermuxInstalled()) {
            packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
            Toast.makeText(this, "Script Linux copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
        } else {
            openUbuntuContainer()
        }
    }

    private fun installLinuxTranslatorViaTermux() {
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val script = UbuntuContainerManager(this, waylandRootDir).buildProotInstallLinuxTranslatorScript(gpu)
        copyCommandToClipboard("winedroid_install_linux", script)
        linuxStatusText.text = "Instalando Tradutor Linux (Box64 + Wayland + Xwayland + GCC/G++)..."

        if (isTermuxInstalled() &&
            ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        ) {
            dispatchTermuxRunCommand(script)
            return
        }
        packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
        Toast.makeText(this, "Script Tradutor Linux + Box64 copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
    }

    private fun openCompositorDirect(label: String, dir: File) {
        val intent = Intent(this, CompositorActivity::class.java).apply {
            putExtra("APP_NAME", label)
            putExtra("APP_DIR", dir.apply { mkdirs() }.absolutePath)
        }
        startActivity(intent)
    }

    // ============================================================
    // TERMUX & SISTEMA
    // ============================================================

    private fun isTermuxInstalled(): Boolean {
        return try {
            packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun refreshTermuxStatus() {
        val installed = isTermuxInstalled()
        val hasPerm = ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        val (_, outputName) = resolveTargetNames()
        termuxStatusText.text = when {
            !installed -> "Termux (com.termux) não encontrado. Instale pelo GitHub oficial (GPLv3) ou rode no Container Ubuntu."
            hasPerm -> "Termux detectado · Permissão RUN_COMMAND ativa! Pronto para $outputName, Wine e Linux PRoot."
            else -> "Termux detectado · Se o Android negar RUN_COMMAND, use 'Liberar / Instalar Termux' ou Container Ubuntu."
        }
    }

    private fun copyCommandToClipboard(label: String, commandText: String) {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, commandText))
        }
        runCatching {
            File(brainsDir, "run_server.sh").writeText("#!/system/bin/sh\n" + commandText + "\n")
        }
    }

    private fun openAppPermissionsSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Abra Configurações > Apps > WineDroid > Permissões.", Toast.LENGTH_LONG).show()
        }
    }

    private fun launchBrowserIntent(urlStr: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(urlStr)))
        } catch (_: Exception) {
            Toast.makeText(this, "Nenhum navegador encontrado no aparelho.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showTermuxPermissionHelpDialog(scriptText: String) {
        copyCommandToClipboard("llamafile_full", scriptText)
        if (::termuxOutputText.isInitialized) {
            termuxOutputText.text =
                "Permissão RUN_COMMAND negada pelo Android.\n" +
                "O script completo foi COPIADO e salvo em WaylandDroid/.brains/run_server.sh."
        }
        AlertDialog.Builder(this)
            .setTitle("Termux: Comando Copiado")
            .setMessage(
                "O Android bloqueou a chamada automática RUN_COMMAND, mas não se preocupe:\n\n" +
                    "• O comando completo já está COPIADO! Toque em 'Abrir Termux e Colar'.\n" +
                    "• Ou libere 'Run commands in Termux environment' em Permissões.\n" +
                    "• Ou rode direto no Container Ubuntu sem depender do Termux."
            )
            .setPositiveButton("Abrir Termux e Colar") { _, _ ->
                copyCommandToClipboard("llamafile_full", scriptText)
                packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
                Toast.makeText(this, "Cole no Termux e dê Enter!", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Abrir Permissões") { _, _ -> openAppPermissionsSettings() }
            .setNegativeButton("Rodar no Ubuntu (:8080)") { _, _ -> launchBrainInsideUbuntu() }
            .show()
    }

    private fun dispatchTermuxRunCommand(scriptText: String) {
        copyCommandToClipboard("llamafile_full", scriptText)
        try {
            val intent = Intent("com.termux.RUN_COMMAND").apply {
                setClassName(TERMUX_PACKAGE, TERMUX_SERVICE)
                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", scriptText))
                putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            if (::termuxOutputText.isInitialized) {
                termuxOutputText.text = "Comando enviado ao Termux (RUN_COMMAND)!"
            }
            Toast.makeText(this, "Executando no Termux!", Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            val unlockCmd = buildTermuxUnlockPrefix()
            if (::termuxOutputText.isInitialized) {
                termuxOutputText.text =
                    "Termux bloqueou apps externos (allow-external-apps).\nScript COPIADO:\n$unlockCmd"
            }
            AlertDialog.Builder(this)
                .setTitle("Liberar + Rodar no Termux")
                .setMessage(
                    "O Termux exige 'allow-external-apps=true' (configuração única) ou permissão do Android.\n\n" +
                        "O comando completo JÁ FOI COPIADO. Toque em 'Abrir Termux e Colar'!"
                )
                .setPositiveButton("Abrir Termux e Colar") { _, _ ->
                    copyCommandToClipboard("llamafile_full", scriptText)
                    packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
                    Toast.makeText(this, "Comando completo copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
                }
                .setNeutralButton("Abrir Permissões") { _, _ -> openAppPermissionsSettings() }
                .setNegativeButton("Rodar no Ubuntu (:8080)") { _, _ -> launchBrainInsideUbuntu() }
                .show()
        } catch (e: Exception) {
            if (::termuxOutputText.isInitialized) {
                termuxOutputText.text = "Falha ao chamar Termux (${e.message}). Comando copiado."
            }
            showTermuxShDialog(e.message)
        }
    }

    private fun openOrUnlockTermux() {
        val fullCmd = buildTermuxSetupAndRunCommand()
        copyCommandToClipboard("llamafile_full", fullCmd)
        val launch = packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)
        if (launch != null) {
            startActivity(launch)
            Toast.makeText(this, "Script completo (destravar + rodar :8080) copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
        } else {
            launchBrowserIntent("https://github.com/termux/termux-app/releases")
        }
    }

    private fun killTermuxLlamaServer() {
        BridgeSessionService.stopServerOnly(this)
        val killCmd = "pkill -9 -f 'llama-server|llama_server|llamafile' || pkill -f llama-server || true; echo 'Servidor llama-server encerrado.'"
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("pkill_llama_server", "pkill -f llama-server"))
        }
        val hasPerm = isTermuxInstalled() &&
            ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            try {
                val intent = Intent("com.termux.RUN_COMMAND").apply {
                    setClassName(TERMUX_PACKAGE, TERMUX_SERVICE)
                    putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                    putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", killCmd))
                    putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                    putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                    putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
                if (::termuxOutputText.isInitialized) {
                    termuxOutputText.text = "Comando pkill -f llama-server enviado ao Termux!"
                }
                Toast.makeText(this, "pkill -f llama-server enviado ao Termux!", Toast.LENGTH_SHORT).show()
                refreshBackgroundBanner()
                return
            } catch (_: Exception) {}
        }
        if (::termuxOutputText.isInitialized) {
            termuxOutputText.text = "Comando 'pkill -f llama-server' copiado!"
        }
        Toast.makeText(this, "Servidor parado e 'pkill -f llama-server' copiado!", Toast.LENGTH_SHORT).show()
        refreshBackgroundBanner()
    }

    private fun closeUbuntuContainer() {
        UbuntuShellActivity.closeIfOpen()
        BridgeSessionService.stopServerOnly(this)
        runCatching {
            ProcessBuilder("sh", "-c", "pkill -9 -f 'proot|ubuntu-rootfs|ubuntu-arm64|wine|box64' 2>/dev/null || true").start()
        }
        val killUbuntuCmd = "pkill -9 -f 'proot|ubuntu-rootfs|ubuntu-arm64|llama-server|llamafile|wine|box64' || pkill -f proot || true; echo 'Container Ubuntu encerrado.'"
        val hasPerm = isTermuxInstalled() &&
            ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        if (hasPerm) {
            runCatching {
                val intent = Intent("com.termux.RUN_COMMAND").apply {
                    setClassName(TERMUX_PACKAGE, TERMUX_SERVICE)
                    putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
                    putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", killUbuntuCmd))
                    putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
                    putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
                    putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            }
        }
        if (::termuxOutputText.isInitialized) {
            termuxOutputText.text = "Container Ubuntu fechado e processos PRoot encerrados."
        }
        Toast.makeText(this, "Container Ubuntu fechado!", Toast.LENGTH_SHORT).show()
        refreshBackgroundBanner()
    }

    private fun installTermuxToolchain() {
        val unlockPrefix = buildTermuxUnlockPrefix()
        val installCmd =
            "$unlockPrefix; pkg update -y && pkg install -y llama-cpp clang make cmake pkg-config git curl unzip && ln -sf \"\$(command -v clang)\" \"\$PREFIX/bin/gcc\" 2>/dev/null || true; ln -sf \"\$(command -v clang++)\" \"\$PREFIX/bin/g++\" 2>/dev/null || true; llama-server --version || true; g++ --version | head -n1 || true"
        copyCommandToClipboard("termux_toolchain", installCmd)
        if (isTermuxInstalled() &&
            ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        ) {
            dispatchTermuxRunCommand(installCmd)
            return
        }
        packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
        if (::termuxOutputText.isInitialized) {
            termuxOutputText.text = "Comando para instalar llama-server + clang/gcc/g++ no Termux foi copiado!"
        }
        Toast.makeText(this, "Comando llama-server + GCC/G++ copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
    }

    private fun installUbuntuToolchainViaTermux() {
        val gpu = UbuntuContainerManager.GpuBackend.values().getOrNull(selectedUbuntuGpuIndex)
            ?: UbuntuContainerManager.GpuBackend.OPENGL_VULKAN_HYBRID
        val script = UbuntuContainerManager(this, waylandRootDir).buildProotInstallToolchainScript(gpu)
        copyCommandToClipboard("ubuntu_toolchain", script)
        if (isTermuxInstalled() &&
            ContextCompat.checkSelfPermission(this, TERMUX_PERMISSION) == PackageManager.PERMISSION_GRANTED
        ) {
            dispatchTermuxRunCommand(script)
            return
        }
        packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)?.let { startActivity(it) }
        if (::termuxOutputText.isInitialized) {
            termuxOutputText.text = "Script para instalar GCC/G++ (C++) + llama-server no Container Ubuntu copiado!"
        }
        Toast.makeText(this, "Script GCC/G++ + llama-server (Ubuntu) copiado! Cole no Termux.", Toast.LENGTH_LONG).show()
    }

    private fun runLocalShellCommand() {
        val cmd = termuxCommandInput.text.toString().trim()
        if (cmd.isEmpty()) return
        termuxOutputText.text = "$ $cmd\nExecutando..."
        Thread {
            try {
                val proc = ProcessBuilder("sh", "-c", cmd)
                    .directory(waylandRootDir)
                    .redirectErrorStream(true)
                    .start()
                val out = proc.inputStream.bufferedReader().readText()
                val exit = proc.waitFor()
                runOnUiThread {
                    termuxOutputText.text = "$ $cmd (exit $exit)\n" + out.ifBlank { "(sem saída)" }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    termuxOutputText.text = "Erro shell: ${e.message}"
                }
            }
        }.start()
    }
}
