package com.paesecia.consultaprodutos

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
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

class MainActivity : AppCompatActivity() {
    private val prefs by lazy { getSharedPreferences("consulta_config", MODE_PRIVATE) }
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var barcode: EditText
    private lateinit var result: LinearLayout
    private lateinit var header: TextView
    private lateinit var serverIndicator: View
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
                runOnUiThread { setServerStatus(online) }
                statusHandler.postDelayed(this, 15000)
            }
        }
    }

    private val keys = listOf("cod_produto","cod_barra","desc_produto","preco_custo","markup","preco_venda","fracao_qtde","estoque","desc_familia")
    private val defaults = listOf("Código do produto","Código de barras","Descrição do produto","Preço de custo","Markup","Preço de venda","Fração / quantidade","Estoque","Família")
    private fun cfg(k:String, d:String="") = prefs.getString(k,d) ?: d
    private fun label(i:Int) = cfg("label_$i", defaults[i])

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        statusHandler.post(connectionCheck)
        intent?.getStringExtra("barcode")?.let { barcode.setText(it); search() }
    }

    private fun dp(v:Int)= (v*resources.displayMetrics.density).toInt()
    private fun buildUi() {
        root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(18),dp(18),dp(18)); setBackgroundColor(Color.rgb(245,247,250)) }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(10), dp(8))
            setBackgroundColor(Color.rgb(13, 59, 102))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Logo"
        }
        topBar.addView(logo, LinearLayout.LayoutParams(dp(42), dp(42)).apply {
            marginEnd = dp(12)
        })
        header = TextView(this).apply {
            text = "Consultas"
            textSize = 23f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        topBar.addView(header, LinearLayout.LayoutParams(0, dp(54), 1f))
        serverIndicator = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(145, 150, 158))
            }
            contentDescription = "Status do servidor: verificando"
        }
        topBar.addView(serverIndicator, LinearLayout.LayoutParams(dp(13), dp(13)).apply {
            marginEnd = dp(8)
        })
        val settingsButton = TextView(this).apply {
            text = "⚙"
            textSize = 28f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "Configurações"
            setPadding(dp(10), 0, dp(10), 0)
            setOnClickListener { settingsDialog() }
            isClickable = true
            isFocusable = true
        }
        topBar.addView(settingsButton, LinearLayout.LayoutParams(dp(52), dp(52)))
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))
        barcode=EditText(this).apply { hint="Digite o código de barras ou nome do produto"; textSize=18f; setSingleLine(true); setTextColor(Color.BLACK); setHintTextColor(Color.DKGRAY); setPadding(dp(12),dp(12),dp(12),dp(12)); setBackgroundColor(Color.WHITE) }
        root.addView(barcode, LinearLayout.LayoutParams(-1,-2))
        val actions=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER; setPadding(0,dp(10),0,dp(10)) }
        val scan=Button(this).apply { text="📷 LER CÓDIGO"; setOnClickListener { openScanner() } }
        val search=Button(this).apply { text="CONSULTAR"; setOnClickListener { search() } }
        actions.addView(scan, LinearLayout.LayoutParams(0,-2,1f)); actions.addView(search, LinearLayout.LayoutParams(0,-2,1f))
        root.addView(actions)
        result=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(12),dp(12),dp(12),dp(12)); setBackgroundColor(Color.WHITE) }
        // Toda a tela fica dentro de uma rolagem vertical, inclusive os campos
        // superiores e todos os dados do produto.
        root.addView(result, LinearLayout.LayoutParams(-1,-2))
        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            addView(root)
        }
        setContentView(scrollView)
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

        val host=cfg("db_host","192.168.0.200").trim()
        val port=cfg("db_port","5432").trim()
        val portNumber = port.toIntOrNull()
        if(host.isEmpty() || portNumber == null || portNumber !in 1..65535) {
            showMessage("Informe um IP e uma porta PostgreSQL válidos nas configurações.")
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
                val detail = when {
                    e.message?.contains("Connection refused",true)==true -> "Conexão recusada. Confira o IP, a porta e o firewall."
                    e.message?.contains("timeout",true)==true -> "Tempo esgotado. Confira se o PostgreSQL aceita conexões pela rede."
                    e.message?.contains("password",true)==true || e.message?.contains("authentication",true)==true -> "Falha de autenticação no PostgreSQL."
                    e is LinkageError || e is NoClassDefFoundError -> "O driver PostgreSQL não é compatível com este Android: ${e.message ?: "biblioteca ausente"}"
                    else -> (e.message ?: e.javaClass.simpleName)
                }
                runOnUiThread { showMessage("Não foi possível consultar o PostgreSQL. $detail") }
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
        statusExecutor.shutdownNow()
        executor.shutdown()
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
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(12), dp(8), dp(12))
                isClickable = true
                isFocusable = true
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { showProduct(product) }
            }
            item.addView(TextView(this).apply {
                text = product.optString("desc_produto", "Produto")
                textSize = 16f
                setTextColor(Color.rgb(25, 45, 65))
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            item.addView(TextView(this).apply {
                text = "Código: ${product.optString("cod_produto")}   |   Barras: ${product.optString("cod_barra")}"
                textSize = 13f
                setTextColor(Color.DKGRAY)
                setPadding(0, dp(4), 0, 0)
            })
            item.addView(TextView(this).apply {
                text = "Preço: R$ ${formatProductValue("preco_venda", product.optString("preco_venda"))}"
                textSize = 14f
                setTextColor(Color.rgb(25, 125, 75))
                setPadding(0, dp(4), 0, 0)
            })
            result.addView(item)
            result.addView(View(this).apply {
                setBackgroundColor(Color.rgb(230, 233, 237))
            }, LinearLayout.LayoutParams(-1, dp(1)))
        }
    }

    private fun showProduct(p:JSONObject) {
        result.removeAllViews()
        result.addView(TextView(this).apply { text="PRODUTO ENCONTRADO"; textSize=17f; setTextColor(Color.rgb(25,125,75)); setPadding(0,0,0,dp(8)) })
        keys.forEachIndexed { i,key ->
            val value=formatProductValue(key,p.optString(key,""))
            val line=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(4),dp(8),dp(4),dp(8)) }
            line.addView(TextView(this).apply { text=label(i); textSize=12f; setTextColor(Color.GRAY) })
            line.addView(TextView(this).apply { text=value; textSize=17f; setTextColor(Color.rgb(30,40,50)) })
            result.addView(line)
            val divider=View(this).apply { setBackgroundColor(Color.rgb(230,233,237)) }
            result.addView(divider,LinearLayout.LayoutParams(-1,dp(1)))
        }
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
            text = "Banco de dados"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(12), 0, dp(3))
        })
        val databaseInput = EditText(this).apply {
            setText(cfg("db_name", "gestores"))
            textSize = 15f
            setSingleLine(true)
            hint = "Nome do banco"
        }
        form.addView(databaseInput, LinearLayout.LayoutParams(-1, -2))

        form.addView(TextView(this).apply {
            text = "Usuário PostgreSQL"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(12), 0, dp(3))
        })
        val userInput = EditText(this).apply {
            setText(cfg("db_user"))
            textSize = 15f
            setSingleLine(true)
            hint = "Usuário"
        }
        form.addView(userInput, LinearLayout.LayoutParams(-1, -2))

        form.addView(TextView(this).apply {
            text = "Senha PostgreSQL"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(12), 0, dp(3))
        })
        val passwordInput = EditText(this).apply {
            setText(cfg("db_password"))
            textSize = 15f
            setSingleLine(true)
            hint = "Senha"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        form.addView(passwordInput, LinearLayout.LayoutParams(-1, -2))

        form.addView(TextView(this).apply {
            text = "Porta PostgreSQL"
            textSize = 14f
            setTextColor(Color.DKGRAY)
            setPadding(0, dp(12), 0, dp(3))
        })
        val portInput = EditText(this).apply {
            setText(cfg("db_port", "5432"))
            textSize = 15f
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            hint = "5432"
        }
        form.addView(portInput, LinearLayout.LayoutParams(-1, -2))

        AlertDialog.Builder(this)
            .setTitle("Configurações")
            .setView(form)
            .setPositiveButton("SALVAR") { _, _ ->
                val host = ipInput.text.toString().trim()
                val port = portInput.text.toString().trim()
                val portNumber = port.toIntOrNull()
                val database = databaseInput.text.toString().trim()
                val dbUser = userInput.text.toString().trim()
                val dbPassword = passwordInput.text.toString()
                if (host.isEmpty() || portNumber == null || portNumber !in 1..65535 ||
                    database.isEmpty() || dbUser.isEmpty() || dbPassword.isEmpty()) {
                    Toast.makeText(this, "Preencha todos os dados de conexão corretamente.", Toast.LENGTH_LONG).show()
                    settingsDialog()
                } else {
                    prefs.edit()
                        .putString("db_host", host)
                        .putString("db_port", port)
                        .putString("db_name", database)
                        .putString("db_user", dbUser)
                        .putString("db_password", dbPassword)
                        .apply()
                    Toast.makeText(this, "Configurações salvas.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("CANCELAR", null)
            .show()
    }

}
