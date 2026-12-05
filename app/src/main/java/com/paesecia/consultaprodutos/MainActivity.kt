package com.paesecia.consultaprodutos

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.sql.DriverManager
import java.util.Properties
import android.graphics.drawable.GradientDrawable
import java.text.NumberFormat
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.concurrent.Executors
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import android.util.Base64

class MainActivity : AppCompatActivity() {
    private val prefs by lazy { getSharedPreferences("consulta_config", MODE_PRIVATE) }
    private val executor = Executors.newSingleThreadExecutor()
    private val imageExecutor = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var barcode: EditText
    private lateinit var result: LinearLayout
    private lateinit var header: TextView
    private lateinit var storeName: TextView
    private lateinit var serverIndicator: View
    private lateinit var productCountView: TextView
    private lateinit var advertisementView: android.webkit.WebView
    private val advertisementHandler = Handler(Looper.getMainLooper())
    private val showAdvertisementRunnable = Runnable { advertisementView.visibility = View.VISIBLE }
    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusExecutor = Executors.newSingleThreadExecutor()
    private val connectionCheck = object : Runnable {
        override fun run() {
            statusExecutor.execute {
                val online = try {
                    testDatabaseConnection()
                } catch (_: Throwable) {
                    false
                }
                val totalProducts = if (online) {
                    try { fetchProductCount() } catch (_: Throwable) { null }
                } else null
                runOnUiThread {
                    setServerStatus(online)
                    updateProductCount(totalProducts)
                }
                statusHandler.postDelayed(this, 15000)
            }
        }
    }

    private val keys = listOf("cod_produto","cod_barra","desc_produto","preco_custo","markup","preco_venda","fracao_qtde","estoque","desc_familia","data_cadastro")
    private val defaults = listOf("Código do produto","Código de barras","Descrição do produto","Preço de custo","Markup","Preço de venda","Fração / quantidade","Estoque","Família")
    private fun cfg(k:String, d:String="") = prefs.getString(k,d) ?: d
    private fun label(i:Int) = cfg("label_$i", defaults[i])

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        // Controla explicitamente as áreas do sistema para evitar conteúdo atrás da barra de status
        // em aparelhos Android 15 ou superior (targetSdk 35).
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
            .isAppearanceLightStatusBars = false
        initializeDefaultAdminPassword()
        startAppUi()
    }

    // Define a senha padrão 2214 na primeira execução desta versão.
    // Se o usuário já tiver uma senha antiga, ela é migrada para o novo padrão uma única vez.
    private fun initializeDefaultAdminPassword() {
        if (!prefs.getBoolean("admin_password_default_2214_initialized", false)) {
            saveAdminPassword("2214")
            prefs.edit().putBoolean("admin_password_default_2214_initialized", true).apply()
        }
    }

    private fun saveAdminPassword(password: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = hashAdminPassword(password.toCharArray(), salt)
        prefs.edit()
            .putString("admin_password_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("admin_password_hash", hash)
            .apply()
    }

    private fun changeAdminPasswordDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
        }
        val newPassword = EditText(this).apply {
            hint = "Nova senha"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val confirmPassword = EditText(this).apply {
            hint = "Confirmar nova senha"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
        }
        form.addView(newPassword)
        form.addView(confirmPassword)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Alterar senha de acesso")
            .setMessage("Você pode definir uma nova senha numérica para proteger o acesso.")
            .setView(form)
            .setPositiveButton("SALVAR", null)
            .setNegativeButton("CANCELAR", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val first = newPassword.text.toString()
                val second = confirmPassword.text.toString()
                when {
                    first.length < 4 -> newPassword.error = "Use pelo menos 4 números."
                    !first.all { it.isDigit() } -> newPassword.error = "Use somente números."
                    first != second -> confirmPassword.error = "As senhas não conferem."
                    else -> {
                        saveAdminPassword(first)
                        dialog.dismiss()
                        Toast.makeText(this, "Senha de acesso alterada.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun startAppUi() {
        buildUi()
        loadStoreName()
        statusHandler.post(connectionCheck)
        val initialQuery = intent?.getStringExtra("barcode")
            ?.takeIf { it.isNotBlank() }
            ?: cfg("last_product_search").takeIf { it.isNotBlank() }
        if (initialQuery != null) {
            barcode.setText(initialQuery)
            search()
        }
    }

    private fun hashAdminPassword(password: CharArray, salt: ByteArray): String {
        val spec = PBEKeySpec(password, salt, 120000, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
                .generateSecret(spec).encoded
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
            spec.clearPassword()
        }
    }

    private fun showCreateAdminPasswordDialog(onCreated: () -> Unit) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
        }
        val passwordInput = EditText(this).apply {
            hint = "Criar senha de administrador"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val confirmInput = EditText(this).apply {
            hint = "Confirmar senha"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        form.addView(passwordInput)
        form.addView(confirmInput)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Criar senha administradora")
            .setMessage("Cadastre uma senha para proteger a edição das configurações do banco de dados.")
            .setView(form)
            .setCancelable(false)
            .setPositiveButton("CRIAR", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = passwordInput.text.toString()
                val confirmation = confirmInput.text.toString()
                when {
                    password.length < 6 -> passwordInput.error = "Use pelo menos 6 caracteres."
                    password != confirmation -> confirmInput.error = "As senhas não conferem."
                    else -> {
                        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
                        val hash = hashAdminPassword(password.toCharArray(), salt)
                        prefs.edit()
                            .putString("admin_password_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                            .putString("admin_password_hash", hash)
                            .apply()
                        dialog.dismiss()
                        Toast.makeText(this, "Senha administradora criada.", Toast.LENGTH_LONG).show()
                        onCreated()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun verifyAdminPasswordDialog(onSuccess: () -> Unit) {
        val passwordInput = EditText(this).apply {
            hint = "Senha administradora"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Acesso administrativo")
            .setMessage("Digite a senha administradora para continuar.")
            .setView(passwordInput)
            .setPositiveButton("CONFIRMAR", null)
            .setNegativeButton("CANCELAR", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val saltText = cfg("admin_password_salt")
                val savedHash = cfg("admin_password_hash")
                val salt = try { Base64.decode(saltText, Base64.NO_WRAP) } catch (_: Throwable) { byteArrayOf() }
                val enteredHash = try { hashAdminPassword(passwordInput.text.toString().toCharArray(), salt) } catch (_: Throwable) { "" }
                if (salt.isNotEmpty() && savedHash.isNotBlank() && enteredHash == savedHash) {
                    dialog.dismiss()
                    onSuccess()
                } else {
                    passwordInput.error = "Senha incorreta."
                    passwordInput.text?.clear()
                }
            }
        }
        dialog.show()
    }

    private fun dp(v:Int)= (v*resources.displayMetrics.density).toInt()
    private fun buildUi() {
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(8))
            setBackgroundColor(Color.rgb(245, 247, 250))
        }
        // Mantém todo o conteúdo abaixo da barra de status e acima da navegação.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val systemBars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars()
            )
            view.setPadding(
                dp(10) + systemBars.left,
                dp(10) + systemBars.top,
                dp(10) + systemBars.right,
                dp(8) + systemBars.bottom
            )
            insets
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(6), dp(4))
            setBackgroundColor(Color.rgb(13, 59, 102))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Logo"
        }
        topBar.addView(logo, LinearLayout.LayoutParams(dp(38), dp(38)).apply {
            marginEnd = dp(8)
        })
        val titleContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header = TextView(this).apply {
            text = "Consultas"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        storeName = TextView(this).apply {
            text = "Identificando loja..."
            textSize = 11f
            setTextColor(Color.rgb(220, 232, 244))
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        titleContainer.addView(header, LinearLayout.LayoutParams(-1, -2))
        titleContainer.addView(storeName, LinearLayout.LayoutParams(-1, -2))
        topBar.addView(titleContainer, LinearLayout.LayoutParams(0, dp(44), 1f))
        productCountView = TextView(this).apply {
            text = "—"
            textSize = 13f
            setTextColor(Color.rgb(76, 220, 130))
            gravity = Gravity.CENTER
            setTypeface(null, android.graphics.Typeface.BOLD)
            contentDescription = "Quantidade de produtos cadastrados no servidor"
            setPadding(dp(2), 0, dp(5), 0)
        }
        topBar.addView(productCountView, LinearLayout.LayoutParams(-2, dp(36)))
        serverIndicator = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(145, 150, 158))
            }
            contentDescription = "Status do servidor: verificando"
        }
        topBar.addView(serverIndicator, LinearLayout.LayoutParams(dp(12), dp(12)).apply {
            marginEnd = dp(3)
        })
        val refreshButton = TextView(this).apply {
            text = "🔄"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "Atualizar produtos e preços"
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener {
                val query = barcode.text.toString().trim().ifBlank { cfg("last_product_search") }
                if (query.isBlank()) {
                    Toast.makeText(this@MainActivity, "Faça uma pesquisa primeiro para atualizar os resultados.", Toast.LENGTH_SHORT).show()
                } else {
                    barcode.setText(query)
                    search()
                }
            }
            isClickable = true
            isFocusable = true
        }
        topBar.addView(refreshButton, LinearLayout.LayoutParams(dp(38), dp(44)))
        val settingsButton = TextView(this).apply {
            text = "⚙"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "Configurações"
            setPadding(dp(6), 0, dp(6), 0)
            setOnClickListener { settingsDialog() }
            isClickable = true
            isFocusable = true
        }
        topBar.addView(settingsButton, LinearLayout.LayoutParams(dp(44), dp(44)))

        val aboutButton = TextView(this).apply {
            text = "?"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "Sobre o aplicativo"
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Sobre o aplicativo")
                    .setMessage("Desenvolvido por Magno Alonso")
                    .setPositiveButton("FECHAR", null)
                    .show()
            }
            isClickable = true
            isFocusable = true
        }
        topBar.addView(aboutButton, LinearLayout.LayoutParams(dp(36), dp(44)))
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(4))
        }
        val scanButton = TextView(this).apply {
            text = "📷"
            textSize = 27f
            setTextColor(Color.rgb(13, 59, 102))
            gravity = Gravity.CENTER
            contentDescription = "Ler código de barras"
            isClickable = true
            isFocusable = true
            setOnClickListener { openScanner() }
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(215, 222, 230))
            }
        }
        searchRow.addView(scanButton, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            marginEnd = dp(7)
        })
        barcode = EditText(this).apply {
            hint = "Código de barras ou nome do produto"
            textSize = 16f
            setSingleLine(true)
            setTextColor(Color.BLACK)
            setHintTextColor(Color.DKGRAY)
            setPadding(dp(11), dp(8), dp(11), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(215, 222, 230))
            }
        }
        searchRow.addView(barcode, LinearLayout.LayoutParams(0, dp(48), 1f))

        val searchButton = TextView(this).apply {
            text = "🔍"
            textSize = 22f
            gravity = Gravity.CENTER
            contentDescription = "Consultar produto"
            isClickable = true
            isFocusable = true
            setOnClickListener { search() }
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(215, 222, 230))
            }
        }
        searchRow.addView(searchButton, LinearLayout.LayoutParams(dp(46), dp(48)).apply {
            marginStart = dp(6)
        })

        val clearButton = TextView(this).apply {
            text = "✕"
            textSize = 22f
            setTextColor(Color.rgb(90, 98, 108))
            gravity = Gravity.CENTER
            contentDescription = "Limpar pesquisa"
            isClickable = true
            isFocusable = true
            setOnClickListener {
                barcode.text.clear()
                prefs.edit().remove("last_product_search").apply()
                result.removeAllViews()
                advertisementHandler.removeCallbacks(showAdvertisementRunnable)
                advertisementView.visibility = View.GONE
                advertisementHandler.postDelayed(showAdvertisementRunnable, 3000)
                barcode.requestFocus()
            }
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(215, 222, 230))
            }
        }
        searchRow.addView(clearButton, LinearLayout.LayoutParams(dp(42), dp(48)).apply {
            marginStart = dp(5)
        })
        root.addView(searchRow, LinearLayout.LayoutParams(-1, -2))

        result = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(Color.WHITE)
        }
        val resultScroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            addView(result, android.view.ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(resultScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Faixa de publicidade da página de slides do servidor configurado no aplicativo.
        advertisementView = android.webkit.WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.setSupportZoom(false)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            webViewClient = object : android.webkit.WebViewClient() {
                private fun showAdvertisementError(message: String) {
                    val html = "<html><head><meta name='viewport' content='width=device-width, initial-scale=1'>" +
                        "<style>body{margin:0;background:#fff;color:#555;font-family:Arial,sans-serif;" +
                        "display:flex;align-items:center;justify-content:center;text-align:center;" +
                        "height:100vh;padding:12px;box-sizing:border-box;font-size:13px}</style></head>" +
                        "<body>" + message + "</body></html>"
                    advertisementView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                }

                override fun onReceivedError(
                    view: android.webkit.WebView?,
                    request: android.webkit.WebResourceRequest?,
                    error: android.webkit.WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        showAdvertisementError("Não foi possível carregar a publicidade.<br>Verifique a conexão e o endereço do servidor.")
                    }
                }

                override fun onReceivedHttpError(
                    view: android.webkit.WebView?,
                    request: android.webkit.WebResourceRequest?,
                    errorResponse: android.webkit.WebResourceResponse?
                ) {
                    super.onReceivedHttpError(view, request, errorResponse)
                    if (request?.isForMainFrame == true) {
                        val status = errorResponse?.statusCode?.toString() ?: "desconhecido"
                        showAdvertisementError("O servidor recusou a publicidade.<br>Erro HTTP: " + status + ".")
                    }
                }

                override fun onReceivedSslError(
                    view: android.webkit.WebView?,
                    handler: android.webkit.SslErrorHandler?,
                    error: android.net.http.SslError?
                ) {
                    handler?.cancel()
                    showAdvertisementError("Falha na validação do certificado HTTPS.<br>Confira se o certificado do servidor está instalado e válido para o IP configurado.")
                }
            }
            setOnClickListener {
                val host = cfg("db_host", "192.168.0.200").trim()
                    .removePrefix("http://").removePrefix("https://").trimEnd('/')
                if (host.isNotBlank()) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://$host/marketing/slides.php")))
                    } catch (_: Throwable) {
                        Toast.makeText(this@MainActivity, "Não foi possível abrir a publicidade.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        root.addView(advertisementView, LinearLayout.LayoutParams(-1, dp(300)).apply {
            topMargin = dp(6)
        })
        loadAdvertisement()
        setContentView(root)
        androidx.core.view.ViewCompat.requestApplyInsets(root)
    }

    private fun loadAdvertisement() {
        val host = cfg("db_host", "192.168.0.200").trim()
            .removePrefix("http://").removePrefix("https://").trimEnd('/')
        if (host.isBlank()) {
            advertisementView.visibility = View.GONE
            return
        }
        advertisementView.loadUrl("http://$host/marketing/slides.php")
    }

    private fun openScanner() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 50); return
        }
        startActivityForResult(Intent(this, ScannerActivity::class.java), 51)
    }
    override fun onRequestPermissionsResult(requestCode:Int, permissions:Array<out String>, grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==50 && grantResults.isNotEmpty() && grantResults[0]==PackageManager.PERMISSION_GRANTED) openScanner()
        else if(requestCode==50) Toast.makeText(this,"Permissão da câmera necessária para ler códigos.",Toast.LENGTH_LONG).show()
    }
    @Deprecated("Activity result compatibility")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==51 && resultCode==RESULT_OK) { barcode.setText(data?.getStringExtra("barcode") ?: ""); search() }
    }

    private fun search() {
        val code=barcode.text.toString().trim()
        if(code.isEmpty()){ Toast.makeText(this,"Informe ou leia um código de barras.",Toast.LENGTH_SHORT).show(); return }
        // Oculta a publicidade enquanto houver uma pesquisa/lista de produtos.
        advertisementHandler.removeCallbacks(showAdvertisementRunnable)
        advertisementView.visibility = View.GONE
        // Guarda a última pesquisa para atualizar os mesmos produtos ao reabrir o aplicativo.
        prefs.edit().putString("last_product_search", code).apply()

        val host=cfg("db_host","192.168.0.200").trim()
        val port=cfg("db_port","5432").trim()
        val portNumber = port.toIntOrNull()
        if(host.isEmpty() || portNumber == null || portNumber !in 1..65535) {
            showMessage("Informe um IP e uma porta PostgreSQL válidos nas configurações.")
            return
        }
        if (cfg("db_user").isBlank()) {
            showMessage("A configuração do banco de dados ainda não foi feita. Configure o usuário e a senha.")
            return
        }

        result.removeAllViews()
        result.addView(TextView(this).apply { text="Consultando produto..."; textSize=16f })
        executor.execute {
            try {
                Class.forName("org.postgresql.Driver")
                val props=Properties().apply {
                    setProperty("user", cfg("db_user").trim())
                    setProperty("password", cfg("db_password"))
                    setProperty("sslmode", "disable")
                    setProperty("connectTimeout", "10")
                    setProperty("socketTimeout", "15")
                    setProperty("tcpKeepAlive", "true")
                }
                val jdbcUrl="jdbc:postgresql://$host:$port/${cfg("db_name", "gestores").trim()}"
                DriverManager.getConnection(jdbcUrl,props).use { connection ->
                    runOnUiThread { setServerStatus(true) }
                    // Pesquisa por código exato ou por parte do nome do produto.
                    val sql = """
                        SELECT *
                        FROM public.vw_pesquisa_produto
                        WHERE CAST(cod_barra AS TEXT) = ?
                           OR COALESCE(desc_produto::TEXT, '') ILIKE ?
                        ORDER BY CASE WHEN CAST(cod_barra AS TEXT) = ? THEN 0 ELSE 1 END,
                                 desc_produto
                        LIMIT 50
                    """.trimIndent()
                    connection.prepareStatement(sql).use { statement ->
                        statement.setString(1, code)
                        statement.setString(2, "%$code%")
                        statement.setString(3, code)
                        statement.executeQuery().use { rs ->
                            val productsByKey = LinkedHashMap<String, JSONObject>()
                            val metadata = rs.metaData
                            val availableColumns = (1..metadata.columnCount).associateBy {
                                metadata.getColumnLabel(it).lowercase(Locale.ROOT)
                            }
                            while (rs.next()) {
                                val product = JSONObject()
                                keys.forEach { key ->
                                    // Markup não existe como coluna na view: é calculado a partir do custo e da venda.
                                    if (key == "markup") {
                                        val costIndex = availableColumns["preco_custo"]
                                        val saleIndex = availableColumns["preco_venda"]
                                        val cost = costIndex?.let { rs.getString(it) }?.replace(",", ".")?.toBigDecimalOrNull()
                                        val sale = saleIndex?.let { rs.getString(it) }?.replace(",", ".")?.toBigDecimalOrNull()
                                        val markup = if (cost != null && sale != null && cost.compareTo(BigDecimal.ZERO) != 0) {
                                            sale.divide(cost, 8, RoundingMode.HALF_UP)
                                                .subtract(BigDecimal.ONE)
                                                .multiply(BigDecimal("100"))
                                                .stripTrailingZeros()
                                                .toPlainString()
                                        } else ""
                                        product.put(key, markup)
                                        return@forEach
                                    }
                                    val columnIndex = availableColumns[key.lowercase(Locale.ROOT)]
                                    if (key == "desc_familia") {
                                        val familyColumns = (1..metadata.columnCount).filter {
                                            metadata.getColumnLabel(it).lowercase(Locale.ROOT)
                                                .replace("_", "").contains("famil")
                                        }.sortedBy {
                                            val n = metadata.getColumnLabel(it).lowercase(Locale.ROOT)
                                            when {
                                                n.contains("desc") || n.contains("descr") -> 0
                                                n.contains("nome") || n.contains("name") -> 1
                                                n.startsWith("cod") || n.startsWith("id") -> 3
                                                else -> 2
                                            }
                                        }
                                        val familyValue = familyColumns.firstNotNullOfOrNull { index ->
                                            rs.getObject(index)?.toString()?.takeIf { it.isNotBlank() && it != "null" }
                                        }
                                        product.put(key, familyValue ?: "")
                                    } else {
                                        val value = if (columnIndex != null) rs.getObject(columnIndex) else null
                                        product.put(key, if (value == null) "" else value.toString())
                                    }
                                }
                                // Identificadores internos necessários para atualizar as tabelas-base.
                                listOf("id_produto", "cod_filial").forEach { internalKey ->
                                    val index = availableColumns[internalKey]
                                    val value = if (index != null) rs.getObject(index) else null
                                    product.put(internalKey, if (value == null) "" else value.toString())
                                }
                                val productCode = product.optString("cod_produto").trim()
                                val barcodeCode = product.optString("cod_barra").trim()
                                val description = product.optString("desc_produto").trim()
                                val uniqueKey = when {
                                    productCode.isNotEmpty() -> "produto:$productCode"
                                    barcodeCode.isNotEmpty() -> "barra:$barcodeCode"
                                    else -> "descricao:${description.lowercase(Locale.ROOT)}"
                                }
                                if (!productsByKey.containsKey(uniqueKey)) {
                                    productsByKey[uniqueKey] = product
                                }
                            }
                            val products = productsByKey.values.toList()
                            runOnUiThread {
                                when (products.size) {
                                    0 -> showMessage("Produto não encontrado.")
                                    1 -> showProduct(products[0])
                                    else -> showProductList(products)
                                }
                            }
                        }
                    }
                }
            } catch(e:Throwable) {
                runOnUiThread { setServerStatus(false) }
                android.util.Log.e("ConsultaPreco","Falha na consulta PostgreSQL",e)
                val errorMessages = generateSequence(e) { it.cause }
                    .mapNotNull { it.message }
                    .joinToString(" | ")
                val detail = when {
                    errorMessages.contains("no PostgreSQL user name specified", true) ||
                        errorMessages.contains("nenhum nome de usuário do PostgreSQL", true) ||
                        errorMessages.contains("user name", true) && errorMessages.contains("startup packet", true) ->
                        "A configuração do banco de dados ainda não foi feita. Configure o usuário e a senha."
                    errorMessages.contains("Connection refused", true) ||
                        errorMessages.contains("Conexão recusada", true) ->
                        "Servidor offline ou desligado. Verifique se o servidor está ligado e conectado à rede."
                    errorMessages.contains("timeout", true) ->
                        "Não foi possível alcançar o servidor. Verifique se ele está ligado e conectado à rede."
                    errorMessages.contains("password", true) ||
                        errorMessages.contains("authentication", true) ->
                        "Não foi possível acessar o banco de dados. Verifique as configurações de acesso."
                    e is LinkageError || e is NoClassDefFoundError ->
                        "Não foi possível iniciar a conexão com o banco de dados."
                    else ->
                        "Não foi possível consultar os dados. Verifique a configuração do banco de dados."
                }
                runOnUiThread { showMessage(detail) }
            }
        }
    }

    // Localiza a coluna razao_social nas tabelas/views do schema public e exibe o nome da loja.
    private fun loadStoreName() {
        executor.execute {
            var detectedName = ""
            try {
                Class.forName("org.postgresql.Driver")
                val props = Properties().apply {
                    setProperty("user", cfg("db_user").trim())
                    setProperty("password", cfg("db_password"))
                    setProperty("sslmode", "disable")
                    setProperty("connectTimeout", "10")
                    setProperty("socketTimeout", "10")
                }
                val jdbcUrl = "jdbc:postgresql://${cfg("db_host", "192.168.0.200").trim()}:${cfg("db_port", "5432").trim()}/${cfg("db_name", "gestores").trim()}"
                DriverManager.getConnection(jdbcUrl, props).use { connection ->
                    val candidates = mutableListOf<Pair<String, String>>()
                    connection.prepareStatement(
                        """SELECT table_schema, table_name
                           FROM information_schema.columns
                           WHERE table_schema = 'public'
                             AND lower(column_name) = 'razao_social'
                           ORDER BY table_name"""
                    ).use { statement ->
                        statement.executeQuery().use { rs ->
                            while (rs.next()) candidates.add(rs.getString(1) to rs.getString(2))
                        }
                    }
                    for ((schema, table) in candidates) {
                        val safeSchema = schema.replace("\"", "\"\"")
                        val safeTable = table.replace("\"", "\"\"")
                        val sql = """SELECT NULLIF(TRIM("razao_social"::text), '')
                                     FROM "$safeSchema"."$safeTable"
                                     WHERE NULLIF(TRIM("razao_social"::text), '') IS NOT NULL
                                     LIMIT 1"""
                        var candidateName = ""
                        try {
                            connection.createStatement().use { statement ->
                                statement.executeQuery(sql).use { rs ->
                                    if (rs.next()) candidateName = rs.getString(1)?.trim().orEmpty()
                                }
                            }
                        } catch (_: Throwable) {
                            // Continua procurando em outra tabela/view se uma delas não permitir leitura.
                        }
                        if (candidateName.isNotBlank()) {
                            detectedName = candidateName
                            break
                        }
                    }
                }
            } catch (e: Throwable) {
                android.util.Log.w("ConsultaPreco", "Não foi possível identificar a loja", e)
            }
            runOnUiThread {
                if (::storeName.isInitialized) {
                    storeName.text = detectedName.ifBlank { "Loja não identificada" }
                    storeName.visibility = if (detectedName.isBlank()) View.GONE else View.VISIBLE
                }
            }
        }
    }

    private fun setServerStatus(online: Boolean) {
        if (!::serverIndicator.isInitialized) return
        val color = if (online) Color.rgb(38, 166, 91) else Color.rgb(145, 150, 158)
        serverIndicator.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        serverIndicator.contentDescription =
            if (online) "Servidor PostgreSQL conectado" else "Servidor PostgreSQL offline"
    }

    private fun updateProductCount(count: Long?) {
        if (!::productCountView.isInitialized) return
        productCountView.text = count?.let {
            NumberFormat.getIntegerInstance(Locale("pt", "BR")).format(it)
        } ?: "—"
    }

    private fun fetchProductCount(): Long? {
        val host = cfg("db_host", "192.168.0.200").trim()
        val port = cfg("db_port", "5432").trim().toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        Class.forName("org.postgresql.Driver")
        val props = Properties().apply {
            setProperty("user", cfg("db_user").trim())
            setProperty("password", cfg("db_password"))
            setProperty("sslmode", "disable")
            setProperty("connectTimeout", "5")
            setProperty("socketTimeout", "10")
            setProperty("tcpKeepAlive", "true")
        }
        val url = "jdbc:postgresql://$host:$port/${cfg("db_name", "gestores").trim()}"
        DriverManager.getConnection(url, props).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT COUNT(*) FROM public.vw_pesquisa_produto").use { rs ->
                    return if (rs.next()) rs.getLong(1) else null
                }
            }
        }
    }

    private fun testDatabaseConnection(): Boolean {
        val host = cfg("db_host", "192.168.0.200").trim()
        val port = cfg("db_port", "5432").trim().toIntOrNull() ?: return false
        if (host.isEmpty() || port !in 1..65535) return false
        Class.forName("org.postgresql.Driver")
        val props = Properties().apply {
            setProperty("user", cfg("db_user").trim())
            setProperty("password", cfg("db_password"))
            setProperty("sslmode", "disable")
            setProperty("connectTimeout", "3")
            setProperty("socketTimeout", "3")
            setProperty("tcpKeepAlive", "true")
        }
        val url = "jdbc:postgresql://$host:$port/${cfg("db_name", "gestores").trim()}"
        DriverManager.getConnection(url, props).use { return true }
    }

    override fun onDestroy() {
        statusHandler.removeCallbacks(connectionCheck)
        advertisementHandler.removeCallbacks(showAdvertisementRunnable)
        advertisementView.stopLoading()
        advertisementView.destroy()
        statusExecutor.shutdownNow()
        executor.shutdown()
        imageExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun showMessage(message:String) {
        result.removeAllViews()
        result.addView(TextView(this).apply { text=message; textSize=16f; setTextColor(Color.rgb(150,55,35)); setPadding(0,dp(12),0,dp(12)) })
    }
    private fun formatProductValue(key:String, raw:String):String {
        if (raw.isBlank() || raw == "null") return ""
        val decimalFields = setOf("preco_custo", "preco_venda", "fracao_qtde", "estoque", "markup")
        if (key !in decimalFields) return raw
        val number = raw.replace(",", ".").toBigDecimalOrNull() ?: return raw
        val formatter = NumberFormat.getNumberInstance(Locale("pt", "BR")).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        return formatter.format(number)
    }

    private fun showProductList(products: List<JSONObject>) {
        result.removeAllViews()
        result.addView(TextView(this).apply {
            text = "${products.size} PRODUTOS ENCONTRADOS"
            textSize = 17f
            setTextColor(Color.rgb(25, 100, 150))
            setPadding(0, 0, 0, dp(8))
        })
        products.forEach { product ->
            val imageHost = cfg("db_host", "192.168.0.200").trim()
                .removePrefix("http://").removePrefix("https://").trimEnd('/')
            val productBarcode = product.optString("cod_barra").trim()
            val imageUrl = if (imageHost.isNotBlank() && productBarcode.isNotBlank()) {
                "http://$imageHost/Imagens/$productBarcode.png"
            } else ""

            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(9), dp(8), dp(9))
                isClickable = true
                isFocusable = true
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { showProduct(product) }
            }
            val thumbnail = ImageView(this).apply {
                tag = imageUrl
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = "Miniatura do produto"
                setImageResource(android.R.drawable.ic_menu_gallery)
                background = GradientDrawable().apply {
                    setColor(Color.rgb(242, 244, 247))
                    cornerRadius = dp(6).toFloat()
                }
            }
            item.addView(thumbnail, LinearLayout.LayoutParams(dp(66), dp(66)).apply {
                marginEnd = dp(11)
            })

            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            details.addView(TextView(this).apply {
                text = product.optString("desc_produto", "Produto")
                textSize = 16f
                setTextColor(Color.rgb(25, 45, 65))
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            details.addView(TextView(this).apply {
                text = "Código: ${product.optString("cod_produto")}   |   Barras: ${product.optString("cod_barra")}"
                textSize = 13f
                setTextColor(Color.DKGRAY)
                setPadding(0, dp(4), 0, 0)
            })
            details.addView(TextView(this).apply {
                text = "Preço venda: R$ ${formatProductValue("preco_venda", product.optString("preco_venda"))}"
                textSize = 14f
                setTextColor(Color.rgb(25, 125, 75))
                setPadding(0, dp(4), 0, 0)
            })
            item.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            result.addView(item)
            result.addView(View(this).apply {
                setBackgroundColor(Color.rgb(230, 233, 237))
            }, LinearLayout.LayoutParams(-1, dp(1)))

            if (imageUrl.isNotBlank()) {
                imageExecutor.execute {
                    val bitmap = try {
                        val connection = java.net.URL(imageUrl).openConnection() as java.net.HttpURLConnection
                        connection.connectTimeout = 5000
                        connection.readTimeout = 7000
                        connection.instanceFollowRedirects = true
                        try {
                            connection.inputStream.use { stream ->
                                val options = BitmapFactory.Options().apply { inSampleSize = 4 }
                                BitmapFactory.decodeStream(stream, null, options)
                            }
                        } finally {
                            connection.disconnect()
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    runOnUiThread {
                        if (bitmap != null && thumbnail.tag == imageUrl) {
                            thumbnail.setImageBitmap(bitmap)
                        }
                    }
                }
            }
        }
    }

    private fun showProduct(p:JSONObject) {
        result.removeAllViews()
        val productTitleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        productTitleRow.addView(TextView(this).apply {
            text = "PRODUTO ENCONTRADO"
            textSize = 17f
            setTextColor(Color.rgb(25, 125, 75))
            setTypeface(null, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        productTitleRow.addView(TextView(this).apply {
            text = "✎"
            textSize = 27f
            setTextColor(Color.rgb(13, 59, 102))
            gravity = Gravity.CENTER
            contentDescription = "Editar produto"
            setPadding(dp(12), dp(2), dp(12), dp(2))
            isClickable = true
            isFocusable = true
            setOnClickListener { employeeLoginDialog(p) }
        }, LinearLayout.LayoutParams(dp(52), dp(44)))
        result.addView(productTitleRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        keys.forEachIndexed { i,key ->
            // A data de cadastro será exibida depois da imagem, no final dos detalhes.
            if (key == "data_cadastro") return@forEachIndexed
            val value=formatProductValue(key,p.optString(key,""))
            val line=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(4),dp(8),dp(4),dp(8)) }
            line.addView(TextView(this).apply { text=label(i); textSize=12f; setTextColor(Color.GRAY) })
            line.addView(TextView(this).apply { text=value; textSize=17f; setTextColor(Color.rgb(30,40,50)) })
            result.addView(line)
            val divider=View(this).apply { setBackgroundColor(Color.rgb(230,233,237)) }
            result.addView(divider,LinearLayout.LayoutParams(-1,dp(1)))
        }

        // A imagem usa o mesmo IP configurado para o servidor e o código de barras do produto.
        val imageHost = cfg("db_host", "192.168.0.200").trim()
            .removePrefix("http://").removePrefix("https://").trimEnd('/')
        val productBarcode = p.optString("cod_barra").trim()
        val imageUrl = if (imageHost.isNotBlank() && productBarcode.isNotBlank()) {
            "http://$imageHost/Imagens/$productBarcode.png"
        } else ""

        val imageContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(12), dp(4), dp(12))
        }
        imageContainer.addView(TextView(this).apply {
            text = "IMAGEM DO PRODUTO"
            textSize = 12f
            setTextColor(Color.GRAY)
            gravity = Gravity.START
        }, LinearLayout.LayoutParams(-1, -2))
        val imageView = ImageView(this).apply {
            tag = imageUrl
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Imagem do produto"
            setImageResource(android.R.drawable.ic_menu_gallery)
        }
        val imageStatus = TextView(this).apply {
            text = "SEM IMAGEM"
            textSize = 14f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
        }
        imageContainer.addView(imageStatus, LinearLayout.LayoutParams(-1, dp(150)))
        result.addView(imageContainer, LinearLayout.LayoutParams(-1, -2))

        val registrationDate = p.optString("data_cadastro").trim()
        val dateLine = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        dateLine.addView(TextView(this).apply {
            text = "DATA DE CADASTRO"
            textSize = 12f
            setTextColor(Color.GRAY)
        })
        dateLine.addView(TextView(this).apply {
            text = registrationDate.ifBlank { "—" }
            textSize = 17f
            setTextColor(Color.rgb(30, 40, 50))
        })
        result.addView(dateLine)

        if (imageUrl.isNotBlank()) {
            imageExecutor.execute {
                val bitmap = try {
                    val connection = java.net.URL(imageUrl).openConnection() as java.net.HttpURLConnection
                    connection.connectTimeout = 5000
                    connection.readTimeout = 7000
                    connection.instanceFollowRedirects = true
                    try {
                        connection.inputStream.use { BitmapFactory.decodeStream(it) }
                    } finally {
                        connection.disconnect()
                    }
                } catch (_: Throwable) {
                    null
                }
                runOnUiThread {
                    if (imageStatus.parent != null && imageView.tag == imageUrl) {
                        if (bitmap != null) {
                            imageContainer.removeView(imageStatus)
                            imageView.setImageBitmap(bitmap)
                            imageContainer.addView(imageView, LinearLayout.LayoutParams(-1, dp(220)))
                        } else {
                            imageStatus.text = "SEM IMAGEM"
                        }
                    }
                }
            }
        }
    }

    // Sugere nomes de funcionários ativos conforme o usuário digita.
    // A consulta retorna somente a descrição; nenhuma informação de senha é carregada.
    private fun searchEmployeeNames(prefix: String, onResult: (List<String>) -> Unit) {
        executor.execute {
            val names = try {
                val host = cfg("db_host", "192.168.0.200").trim()
                val port = cfg("db_port", "5432").trim()
                val props = Properties().apply {
                    setProperty("user", cfg("db_user").trim())
                    setProperty("password", cfg("db_password"))
                    setProperty("sslmode", "disable")
                    setProperty("connectTimeout", "5")
                    setProperty("socketTimeout", "5")
                }
                val url = "jdbc:postgresql://$host:$port/${cfg("db_name", "gestores").trim()}"
                DriverManager.getConnection(url, props).use { connection ->
                    connection.prepareStatement(
                        """
                        SELECT DISTINCT upper(trim(desc_usuario)) AS nome
                        FROM public.seg_usuario
                        WHERE sit = 'A'
                          AND COALESCE(trim(desc_usuario), '') <> ''
                          AND upper(trim(desc_usuario)) LIKE ?
                        ORDER BY nome
                        LIMIT 10
                        """.trimIndent()
                    ).use { statement ->
                        statement.setString(1, prefix.uppercase(Locale.ROOT) + "%")
                        statement.executeQuery().use { rs ->
                            val found = mutableListOf<String>()
                            while (rs.next()) found.add(rs.getString("nome"))
                            found
                        }
                    }
                }
            } catch (error: Throwable) {
                android.util.Log.w("ConsultaPreco", "Não foi possível buscar sugestões de funcionários", error)
                emptyList()
            }
            runOnUiThread { onResult(names) }
        }
    }

    // Diagnóstico temporário: compara somente formatos comuns, sem liberar a edição.
    // A senha digitada e os valores armazenados nunca são exibidos nem gravados em log.
    private fun diagnoseEmployeePassword(username: String, password: String, onResult: (String) -> Unit) {
        executor.execute {
            val message = try {
                val host = cfg("db_host", "192.168.0.200").trim()
                val port = cfg("db_port", "5432").trim()
                val props = Properties().apply {
                    setProperty("user", cfg("db_user").trim())
                    setProperty("password", cfg("db_password"))
                    setProperty("sslmode", "disable")
                    setProperty("connectTimeout", "8")
                    setProperty("socketTimeout", "8")
                }
                val url = "jdbc:postgresql://$host:$port/${cfg("db_name", "gestores").trim()}"
                DriverManager.getConnection(url, props).use { connection ->
                    val storedValues = mutableListOf<String>()
                    connection.prepareStatement(
                        """SELECT senha
                           FROM public.seg_usuario
                           WHERE sit = 'A'
                             AND upper(trim(desc_usuario)) = ?
                             AND senha IS NOT NULL
                             AND trim(senha) <> ''"""
                    ).use { statement ->
                        statement.setString(1, username.uppercase(Locale.ROOT))
                        statement.executeQuery().use { rs ->
                            while (rs.next()) storedValues.add(rs.getString(1).orEmpty().trim())
                        }
                    }
                    if (storedValues.isEmpty()) {
                        "Nenhum cadastro ativo com senha foi encontrado para esse nome."
                    } else {
                        val inputBytes = password.toByteArray(Charsets.UTF_8)
                        val candidates = linkedMapOf<String, String>()
                        candidates["Texto convertido para hexadecimal"] =
                            inputBytes.joinToString("") { "%02x".format(it) }
                        listOf("MD5", "SHA-1", "SHA-256", "SHA-512").forEach { algorithm ->
                            val digest = java.security.MessageDigest.getInstance(algorithm).digest(inputBytes)
                            candidates[algorithm] = digest.joinToString("") { "%02x".format(it) }
                        }
                        val match = candidates.entries.firstOrNull { candidate ->
                            storedValues.any { it.equals(candidate.value, ignoreCase = true) }
                        }
                        if (match != null) {
                            "Correspondência encontrada com: ${match.key}.\n\nIsso é apenas uma pista técnica; o login continua bloqueado até validarmos o método oficial e o contexto da filial."
                        } else {
                            "Foram encontrados ${storedValues.size} cadastro(s) ativo(s), mas nenhum correspondeu aos formatos testados (texto em hexadecimal, MD5, SHA-1, SHA-256 ou SHA-512).\n\nIsso não prova que a senha esteja errada: o Gestores pode usar criptografia, chave própria ou outra transformação."
                        }
                    }
                }
            } catch (error: Throwable) {
                android.util.Log.w("ConsultaPreco", "Falha no diagnóstico do formato de senha", error)
                "Não foi possível executar o diagnóstico. Verifique a conexão e as permissões de leitura da tabela seg_usuario."
            }
            runOnUiThread { onResult(message) }
        }
    }

    // Validação inicial do funcionário: consulta usuários ativos e testa formatos comuns de senha.
    // Não altera a senha nem grava a credencial no aparelho.
    private fun verifyEmployeeCredentials(username: String, password: String, onResult: (Boolean, String) -> Unit) {
        executor.execute {
            val result = try {
                val host = cfg("db_host", "192.168.0.200").trim()
                val port = cfg("db_port", "5432").trim()
                val props = Properties().apply {
                    setProperty("user", cfg("db_user").trim())
                    setProperty("password", cfg("db_password"))
                    setProperty("sslmode", "disable")
                    setProperty("connectTimeout", "8")
                    setProperty("socketTimeout", "8")
                }
                val url = "jdbc:postgresql://$host:$port/${cfg("db_name", "gestores").trim()}"
                DriverManager.getConnection(url, props).use { connection ->
                    val stored = mutableListOf<String>()
                    connection.prepareStatement(
                        """SELECT senha FROM public.seg_usuario
                           WHERE sit = 'A' AND upper(trim(desc_usuario)) = ? LIMIT 2"""
                    ).use { statement ->
                        statement.setString(1, username.trim().uppercase(Locale.ROOT))
                        statement.executeQuery().use { rs ->
                            while (rs.next()) stored.add(rs.getString(1)?.trim().orEmpty())
                        }
                    }
                    if (stored.isEmpty()) {
                        false to "Usuário ativo não encontrado."
                    } else {
                        val bytes = password.toByteArray(Charsets.UTF_8)
                        val candidates = linkedSetOf<String>()
                        candidates.add(password)
                        candidates.add(bytes.joinToString("") { "%02x".format(it) })
                        candidates.add(bytes.joinToString("") { "%02X".format(it) })
                        listOf("MD5", "SHA-1", "SHA-256", "SHA-512").forEach { algorithm ->
                            val digest = java.security.MessageDigest.getInstance(algorithm).digest(bytes)
                            candidates.add(digest.joinToString("") { "%02x".format(it) })
                            candidates.add(digest.joinToString("") { "%02X".format(it) })
                            candidates.add(Base64.encodeToString(digest, Base64.NO_WRAP))
                        }
                        val valid = stored.any { saved ->
                            val normalized = saved.removePrefix("\\x").removePrefix("0x")
                            candidates.any { it == saved || it.equals(saved, ignoreCase = true) || it.equals(normalized, ignoreCase = true) }
                        }
                        if (valid) true to "Acesso autorizado."
                        else false to "Senha não reconhecida. O Gestores pode usar uma codificação própria; nenhuma senha foi alterada."
                    }
                }
            } catch (error: Throwable) {
                android.util.Log.w("ConsultaPreco", "Falha ao validar login do funcionário", error)
                false to "Não foi possível validar o acesso. Confira a conexão com o servidor."
            }
            runOnUiThread { onResult(result.first, result.second) }
        }
    }
    // Login do funcionário. A validação consulta a tabela seg_usuario.
    private fun employeeLoginDialog(product: JSONObject) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val userInput = AutoCompleteTextView(this).apply {
            hint = "USUÁRIO"
            setSingleLine(true)
            threshold = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(android.text.InputFilter.AllCaps())
            textSize = 16f
            setAdapter(ArrayAdapter(this@MainActivity, android.R.layout.simple_dropdown_item_1line, mutableListOf<String>()))
        }
        val passwordInput = EditText(this).apply {
            hint = "SENHA"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            textSize = 16f
        }
        // Ao selecionar uma sugestão, preenche o usuário e avança direto para a senha.
        userInput.setOnItemClickListener { parent, _, position, _ ->
            val selectedName = parent.getItemAtPosition(position)?.toString().orEmpty()
            if (selectedName.isNotBlank()) {
                userInput.setText(selectedName, false)
                passwordInput.requestFocus()
                passwordInput.post {
                    passwordInput.requestFocus()
                    val keyboard = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                    keyboard.showSoftInput(passwordInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        val suggestionHandler = Handler(Looper.getMainLooper())
        var lastRequestedPrefix = ""
        var suggestionRunnable: Runnable? = null
        userInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val prefix = s?.toString()?.trim().orEmpty().uppercase(Locale.ROOT)
                suggestionRunnable?.let { suggestionHandler.removeCallbacks(it) }
                if (prefix.length < 2) {
                    (userInput.adapter as? ArrayAdapter<String>)?.clear()
                    return
                }
                val task = Runnable {
                    lastRequestedPrefix = prefix
                    searchEmployeeNames(prefix) { names ->
                        // Descarta respostas antigas caso o usuário já tenha continuado digitando.
                        if (userInput.text.toString().trim().uppercase(Locale.ROOT) == prefix) {
                            val adapter = userInput.adapter as ArrayAdapter<String>
                            adapter.clear()
                            adapter.addAll(names)
                            adapter.notifyDataSetChanged()
                            if (names.isNotEmpty() && userInput.hasFocus()) userInput.showDropDown()
                        }
                    }
                }
                suggestionRunnable = task
                suggestionHandler.postDelayed(task, 250)
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        form.addView(TextView(this).apply {
            text = "USUÁRIO"
            textSize = 13f
            setTextColor(Color.DKGRAY)
        })
        form.addView(userInput, LinearLayout.LayoutParams(-1, -2))
        form.addView(TextView(this).apply {
            text = "SENHA"
            textSize = 13f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(12), 0, 0)
        })
        form.addView(passwordInput, LinearLayout.LayoutParams(-1, -2))
        val dialog = AlertDialog.Builder(this)
            .setTitle("Acesso do funcionário")
            .setView(form)
            .setPositiveButton("LOGAR", null)
            .setNeutralButton("ADM", null)
            .setNegativeButton("CANCELAR", null)
            .create()
        dialog.setOnDismissListener {
            suggestionRunnable?.let { suggestionHandler.removeCallbacks(it) }
            passwordInput.text?.clear()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                verifyAdminPasswordDialog {
                    dialog.dismiss()
                    editProductDialog(product)
                }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val username = userInput.text.toString().trim().uppercase(Locale.ROOT)
                val password = passwordInput.text.toString()
                when {
                    username.isBlank() -> userInput.error = "Informe o usuário."
                    password.isBlank() -> passwordInput.error = "Informe a senha."
                    else -> {
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                        verifyEmployeeCredentials(username, password) { valid, message ->
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            passwordInput.text?.clear()
                            if (valid) {
                                dialog.dismiss()
                                editProductDialog(product)
                            } else {
                                AlertDialog.Builder(this)
                                    .setTitle("Não foi possível entrar")
                                    .setMessage(message)
                                    .setPositiveButton("OK", null)
                                    .show()
                            }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun editProductDialog(product: JSONObject) {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)) }
        val nameInput = EditText(this).apply { hint = "Nome do produto"; minLines = 2; setText(product.optString("desc_produto")); textSize = 16f }
        val priceInput = EditText(this).apply {
            hint = "Preço de venda"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText((product.optString("preco_venda").replace(",", ".").toBigDecimalOrNull() ?: BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).toPlainString().replace(".", ","))
            textSize = 16f
        }
        form.addView(TextView(this).apply { text = "Nome do produto"; textSize = 13f; setTextColor(Color.DKGRAY) })
        form.addView(nameInput, LinearLayout.LayoutParams(-1, -2))
        form.addView(TextView(this).apply { text = "Valor de venda"; textSize = 13f; setTextColor(Color.DKGRAY); setPadding(0, dp(12), 0, 0) })
        form.addView(priceInput, LinearLayout.LayoutParams(-1, -2))
        val dialog = AlertDialog.Builder(this).setTitle("Editar produto").setView(form)
            .setPositiveButton("SALVAR ALTERAÇÃO", null).setNegativeButton("CANCELAR", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newName = nameInput.text.toString().trim()
                val priceText = priceInput.text.toString().trim()
                val normalizedPrice = if (priceText.contains(",")) priceText.replace(".", "").replace(",", ".") else priceText
                val newPrice = normalizedPrice.toBigDecimalOrNull()?.setScale(2, RoundingMode.HALF_UP)
                when {
                    newName.isBlank() -> nameInput.error = "Informe o nome do produto."
                    newPrice == null || newPrice < BigDecimal.ZERO -> priceInput.error = "Informe um valor de venda válido."
                    product.optString("cod_produto").isBlank() -> Toast.makeText(this, "Código do produto não identificado.", Toast.LENGTH_LONG).show()
                    else -> {
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                        executor.execute {
                            try {
                                val host = cfg("db_host", "192.168.0.200").trim()
                                val port = cfg("db_port", "5432").trim()
                                val props = Properties().apply {
                                    setProperty("user", cfg("db_user").trim())
                                    setProperty("password", cfg("db_password"))
                                    setProperty("sslmode", "disable")
                                    setProperty("connectTimeout", "10")
                                    setProperty("socketTimeout", "15")
                                }
                                val url = "jdbc:postgresql://$host:$port/${cfg("db_name", "gestores").trim()}"
                                DriverManager.getConnection(url, props).use { connection ->
                                    val productId = product.optString("id_produto").trim().toLongOrNull()
                                        ?: throw IllegalStateException("Identificador interno do produto não encontrado.")
                                    val branchCode = product.optString("cod_filial").trim()
                                    if (branchCode.isBlank()) throw IllegalStateException("Código da filial não encontrado.")
                                    connection.autoCommit = false
                                    try {
                                        connection.prepareStatement(
                                            "UPDATE public.est_produto SET desc_produto = ? WHERE id_produto = ?"
                                        ).use { statement ->
                                            statement.setString(1, newName)
                                            statement.setLong(2, productId)
                                            if (statement.executeUpdate() == 0) throw IllegalStateException("Produto não encontrado na tabela est_produto.")
                                        }
                                        connection.prepareStatement(
                                            "UPDATE public.est_produto_preco SET preco_venda = ? WHERE id_produto = ? AND cod_filial::text = ?"
                                        ).use { statement ->
                                            statement.setBigDecimal(1, newPrice)
                                            statement.setLong(2, productId)
                                            statement.setString(3, branchCode)
                                            if (statement.executeUpdate() == 0) throw IllegalStateException("Preço não encontrado para este produto e filial.")
                                        }
                                        connection.commit()
                                    } catch (error: Throwable) {
                                        try { connection.rollback() } catch (_: Throwable) {}
                                        throw error
                                    } finally {
                                        connection.autoCommit = true
                                    }
                                }
                                runOnUiThread {
                                    product.put("desc_produto", newName)
                                    product.put("preco_venda", newPrice.stripTrailingZeros().toPlainString())
                                    val cost = product.optString("preco_custo").replace(",", ".").toBigDecimalOrNull()
                                    if (cost != null && cost.compareTo(BigDecimal.ZERO) != 0) {
                                        val markup = newPrice.divide(cost, 8, RoundingMode.HALF_UP).subtract(BigDecimal.ONE).multiply(BigDecimal("100"))
                                        product.put("markup", markup.stripTrailingZeros().toPlainString())
                                    }
                                    dialog.dismiss()
                                    showProduct(product)
                                    Toast.makeText(this, "Produto atualizado com sucesso.", Toast.LENGTH_LONG).show()
                                }
                            } catch (e: Throwable) {
                                android.util.Log.e("ConsultaPreco", "Falha ao atualizar produto", e)
                                runOnUiThread {
                                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                                    val message = when {
                                        e.message?.contains("permission", true) == true -> "O usuário do banco não tem permissão para alterar os produtos nas tabelas est_produto e est_produto_preco."
                                        e.message?.contains("Identificador", true) == true || e.message?.contains("filial", true) == true || e.message?.contains("não encontrado", true) == true -> e.message ?: "Não foi possível localizar o produto ou o preço."
                                        else -> "Não foi possível salvar nas tabelas est_produto e est_produto_preco. Verifique as permissões de atualização."
                                    }
                                    AlertDialog.Builder(this).setTitle("Erro ao salvar").setMessage(message).setPositiveButton("OK", null).show()
                                }
                            }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun settingsDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }

        form.addView(TextView(this).apply {
            text = "IP do servidor"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(8), 0, dp(3))
        })
        val ipInput = EditText(this).apply {
            setText(cfg("db_host", "192.168.0.200"))
            textSize = 15f
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            hint = "192.168.0.200"
        }
        form.addView(ipInput, LinearLayout.LayoutParams(-1, -2))

        form.addView(TextView(this).apply {
            text = "Porta"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(10), 0, dp(3))
        })
        val portInput = EditText(this).apply {
            setText(cfg("db_port", "5432"))
            textSize = 15f
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = "5432"
        }
        form.addView(portInput, LinearLayout.LayoutParams(-1, -2))

        val databaseButton = Button(this).apply {
            text = "EDITAR CONFIG. BANCO DADOS"
            isAllCaps = false
            setOnClickListener {
                verifyAdminPasswordDialog {
                    showDatabaseSettingsDialog()
                }
            }
        }
        form.addView(databaseButton, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(16)
        })

        AlertDialog.Builder(this)
            .setTitle("Configurações")
            .setView(form)
            .setPositiveButton("SALVAR IP / PORTA") { _, _ ->
                val host = ipInput.text.toString().trim()
                val port = portInput.text.toString().trim()
                val portNumber = port.toIntOrNull()
                if (host.isEmpty() || portNumber == null || portNumber !in 1..65535) {
                    Toast.makeText(this, "Informe um IP e uma porta válidos.", Toast.LENGTH_LONG).show()
                    settingsDialog()
                } else {
                    prefs.edit().putString("db_host", host).putString("db_port", port).apply()
                    if (::advertisementView.isInitialized) loadAdvertisement()
                    Toast.makeText(this, "IP e porta salvos.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("FECHAR", null)
            .show()
    }

    private fun showDatabaseSettingsDialog() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }

        fun addField(title: String, hintText: String, value: String, password: Boolean = false): EditText {
            form.addView(TextView(this).apply {
                text = title
                textSize = 14f
                setTextColor(Color.DKGRAY)
                setPadding(0, dp(10), 0, dp(3))
            })
            val input = EditText(this).apply {
                setText(value)
                textSize = 15f
                setSingleLine(true)
                hint = hintText
                if (password) {
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
            }
            form.addView(input, LinearLayout.LayoutParams(-1, -2))
            return input
        }

        val databaseInput = addField("Banco de dados", "Nome do banco", cfg("db_name", "gestores"))
        val userInput = addField("Usuário PostgreSQL", "Usuário", cfg("db_user"))
        val passwordInput = addField("Senha PostgreSQL", "Senha", cfg("db_password"), true)

        val changePasswordButton = Button(this).apply {
            text = "ALTERAR SENHA DE ACESSO"
            isAllCaps = false
            setOnClickListener { changeAdminPasswordDialog() }
        }
        form.addView(changePasswordButton, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(14)
        })

        AlertDialog.Builder(this)
            .setTitle("Configurações do banco de dados")
            .setView(form)
            .setPositiveButton("SALVAR") { _, _ ->
                val database = databaseInput.text.toString().trim()
                val dbUser = userInput.text.toString().trim()
                val dbPassword = passwordInput.text.toString()
                if (database.isEmpty() || dbUser.isEmpty() || dbPassword.isEmpty()) {
                    Toast.makeText(this, "Preencha todos os dados do banco de dados.", Toast.LENGTH_LONG).show()
                    showDatabaseSettingsDialog()
                } else {
                    prefs.edit()
                        .putString("db_name", database)
                        .putString("db_user", dbUser)
                        .putString("db_password", dbPassword)
                        .apply()
                    Toast.makeText(this, "Configurações do banco de dados salvas.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("CANCELAR", null)
            .show()
    }

}
