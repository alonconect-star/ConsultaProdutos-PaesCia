package com.paesecia.consultaprodutos

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private val prefs by lazy { getSharedPreferences("consulta_config", MODE_PRIVATE) }
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var root: LinearLayout
    private lateinit var barcode: EditText
    private lateinit var result: LinearLayout
    private lateinit var header: TextView

    private val keys = listOf("cod_produto","cod_barra","desc_produto","preco_custo","markup","preco_venda","fracao_qtde","estoque","desc_familia")
    private val defaults = listOf("Código do produto","Código de barras","Descrição do produto","Preço de custo","Markup","Preço de venda","Fração / quantidade","Estoque","Família")
    private fun cfg(k:String, d:String="") = prefs.getString(k,d) ?: d
    private fun label(i:Int) = cfg("label_$i", defaults[i])

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        intent?.getStringExtra("barcode")?.let { barcode.setText(it); search() }
    }

    private fun dp(v:Int)= (v*resources.displayMetrics.density).toInt()
    private fun buildUi() {
        root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(18),dp(18),dp(18)); setBackgroundColor(Color.rgb(245,247,250)) }
        header = TextView(this).apply { text=cfg("app_name","Consulta de Produtos"); textSize=23f; setTextColor(Color.WHITE); gravity=Gravity.CENTER; setPadding(dp(12),dp(18),dp(12),dp(18)); setBackgroundColor(Color.rgb(13,59,102)) }
        root.addView(header, LinearLayout.LayoutParams(-1,-2))
        val company=TextView(this).apply { text=cfg("company","Pães & Cia"); textSize=15f; setTextColor(Color.DKGRAY); gravity=Gravity.CENTER; setPadding(0,dp(10),0,dp(10)) }
        root.addView(company)
        val title=TextView(this).apply { text=cfg("screen_title","Consulta de produtos"); textSize=20f; setTextColor(Color.rgb(25,45,65)); gravity=Gravity.CENTER; setPadding(0,dp(8),0,dp(12)) }
        root.addView(title)
        barcode=EditText(this).apply { hint="Digite ou leia o código de barras"; textSize=18f; setSingleLine(true); setPadding(dp(12),dp(12),dp(12),dp(12)); setBackgroundColor(Color.WHITE) }
        root.addView(barcode, LinearLayout.LayoutParams(-1,-2))
        val actions=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER; setPadding(0,dp(10),0,dp(10)) }
        val scan=Button(this).apply { text="📷 LER CÓDIGO"; setOnClickListener { openScanner() } }
        val search=Button(this).apply { text="CONSULTAR"; setOnClickListener { search() } }
        actions.addView(scan, LinearLayout.LayoutParams(0,-2,1f)); actions.addView(search, LinearLayout.LayoutParams(0,-2,1f))
        root.addView(actions)
        val settings=TextView(this).apply { text="⚙ Configurações"; textSize=14f; setTextColor(Color.rgb(20,93,160)); gravity=Gravity.END; setPadding(0,dp(4),0,dp(10)); setOnClickListener { settingsDialog() } }
        root.addView(settings)
        result=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(12),dp(12),dp(12),dp(12)); setBackgroundColor(Color.WHITE) }
        root.addView(result, LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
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
        val endpoint=cfg("api_url","http://192.168.0.200/consultas-api/produto.php").trim()
        val token=cfg("api_token","")
        result.removeAllViews()
        result.addView(TextView(this).apply { text="Consultando produto..."; textSize=16f })
        executor.execute {
            try {
                val url=URL(endpoint + (if(endpoint.contains("?")) "&" else "?") + "barcode="+URLEncoder.encode(code,"UTF-8"))
                val conn=url.openConnection() as HttpURLConnection
                conn.connectTimeout=10000; conn.readTimeout=15000; conn.requestMethod="GET"
                if(token.isNotBlank()) conn.setRequestProperty("X-API-Key",token)
                val body=(if(conn.responseCode in 200..299) conn.inputStream else conn.errorStream).bufferedReader().use{it.readText()}
                val json=JSONObject(body)
                runOnUiThread {
                    if(json.optBoolean("success")) showProduct(json.getJSONObject("product"))
                    else showMessage(json.optString("message","Produto não encontrado."))
                }
                conn.disconnect()
            } catch(e:Exception) { runOnUiThread { showMessage("Não foi possível consultar. Verifique a URL da API e a conexão.\n${e.message ?: ""}") } }
        }
    }

    private fun showMessage(message:String) {
        result.removeAllViews()
        result.addView(TextView(this).apply { text=message; textSize=16f; setTextColor(Color.rgb(150,55,35)); setPadding(0,dp(12),0,dp(12)) })
    }
    private fun showProduct(p:JSONObject) {
        result.removeAllViews()
        result.addView(TextView(this).apply { text="PRODUTO ENCONTRADO"; textSize=17f; setTextColor(Color.rgb(25,125,75)); setPadding(0,0,0,dp(8)) })
        keys.forEachIndexed { i,key ->
            val value=p.optString(key,"")
            val line=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(4),dp(8),dp(4),dp(8)) }
            line.addView(TextView(this).apply { text=label(i); textSize=12f; setTextColor(Color.GRAY) })
            line.addView(TextView(this).apply { text=if(value=="null") "" else value; textSize=17f; setTextColor(Color.rgb(30,40,50)) })
            result.addView(line)
            val divider=View(this).apply { setBackgroundColor(Color.rgb(230,233,237)) }
            result.addView(divider,LinearLayout.LayoutParams(-1,dp(1)))
        }
    }

    private fun settingsDialog() {
        val fields= mutableListOf<Pair<String,String>>()
        fields.add("Nome do aplicativo" to cfg("app_name","Consulta de Produtos"))
        fields.add("Nome da empresa" to cfg("company","Pães & Cia"))
        fields.add("Título da consulta" to cfg("screen_title","Consulta de produtos"))
        fields.add("Endereço da API (URL completa)" to cfg("api_url","http://192.168.0.200/consultas-api/produto.php"))
        fields.add("Chave da API (opcional)" to cfg("api_token",""))
        defaults.forEachIndexed { i,d -> fields.add("Rótulo: $d" to label(i)) }
        val container=ScrollView(this)
        val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(8),dp(18),dp(8)) }
        val inputs= mutableListOf<EditText>()
        fields.forEach { (hint,value) ->
            form.addView(TextView(this).apply { text=hint; textSize=13f; setTextColor(Color.DKGRAY); setPadding(0,dp(8),0,dp(3)) })
            val edit=EditText(this).apply { setText(value); textSize=15f; setSingleLine(true) }
            if(hint.contains("Chave")) edit.inputType= android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            form.addView(edit); inputs.add(edit)
        }
        container.addView(form)
        AlertDialog.Builder(this).setTitle("Configurações").setView(container)
            .setPositiveButton("SALVAR") { _,_ ->
                val e=prefs.edit()
                e.putString("app_name",inputs[0].text.toString()); e.putString("company",inputs[1].text.toString())
                e.putString("screen_title",inputs[2].text.toString()); e.putString("api_url",inputs[3].text.toString())
                e.putString("api_token",inputs[4].text.toString())
                for(i in 0..8) e.putString("label_$i",inputs[5+i].text.toString())
                e.apply(); Toast.makeText(this,"Configurações salvas. Reabra a tela para atualizar os títulos.",Toast.LENGTH_LONG).show()
                buildUi()
            }.setNegativeButton("CANCELAR",null).show()
    }
}
