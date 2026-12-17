package br.omn9.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.integration.android.IntentIntegrator
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import kotlin.concurrent.thread

/**
 * Omn9 Android: aplicativo de verdade, nao so o site.
 *
 * Ao abrir sem PC pareado, mostra a tela nativa de conexao (identidade
 * Omn9) com tres caminhos: escanear o QR code do PC (camera, ZXing),
 * buscar o PC na rede (descoberta UDP, lista pelo nome) ou digitar o
 * codigo de 6 digitos. O pareamento e feito pelo app (POST em
 * /api/pareamento/confirmar) e a credencial fica no SharedPreferences.
 * Pareado, abre o painel em tela cheia; nas proximas aberturas vai
 * direto ao painel, com botao discreto "Trocar PC" e volta automatica
 * para a tela de conexao se o PC nao responder (sem erro feio de
 * WebView).
 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var raiz: FrameLayout
    private lateinit var telaConexao: ScrollView
    private lateinit var btnTrocarPc: Button
    private lateinit var status: TextView
    private lateinit var listaPcs: LinearLayout
    private lateinit var campoEndereco: EditText
    private lateinit var campoCodigo: EditText
    internal val prefs by lazy { getSharedPreferences("omn9", Context.MODE_PRIVATE) }
    @Volatile private var buscando = false
    private var mostrandoPainel = false
    private val handler = Handler(Looper.getMainLooper())

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Tela acesa enquanto o painel esta aberto (controle de sofa).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(Ponte(this), "Omn9Android")
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onReceivedError(
                view: WebView?, request: android.webkit.WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                // PC dormindo/IP mudou: tela de conexao bonita, sem o
                // erro padrao do WebView, ja buscando na rede.
                if (request?.isForMainFrame == true && mostrandoPainel) {
                    mostrarConexao("Não consegui falar com o PC. " +
                        "Confira se o Omn9 está aberto nele e no mesmo Wi-Fi.")
                    buscarNaRede()
                }
            }
        }

        telaConexao = montarTelaConexao()
        btnTrocarPc = Button(this).apply {
            text = "Trocar PC"
            textSize = 12f
            setTextColor(Color.parseColor("#A9D6E5"))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#CC0d1424"))
                setStroke(dp(1), Color.parseColor("#59A9D6E5"))
            }
            setPadding(dp(14), dp(4), dp(14), dp(4))
            alpha = 0.85f
            setOnClickListener { mostrarConexao(null) }
        }
        raiz = FrameLayout(this)
        raiz.addView(web, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        raiz.addView(telaConexao, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        val paramsTrocar = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END)
        paramsTrocar.setMargins(0, 0, dp(10), dp(10))
        raiz.addView(btnTrocarPc, paramsTrocar)
        setContentView(raiz)
        telaCheia()

        val endereco = prefs.getString("endereco", null)
        val credencial = prefs.getString("credencial", "") ?: ""
        if (endereco != null && credencial.isNotEmpty()) {
            abrirPainel(endereco)
        } else {
            if (endereco != null) campoEndereco.setText(
                endereco.removePrefix("http://").removePrefix("https://"))
            mostrarConexao(null)
        }
    }

    // ---------- tela nativa de conexao ----------

    private fun botao(texto: String, primario: Boolean, aoTocar: () -> Unit): Button {
        return Button(this).apply {
            text = texto
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            isAllCaps = false
            setTextColor(Color.parseColor(if (primario) "#0a1020" else "#f2f6fd"))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (primario) intArrayOf(
                    Color.parseColor("#A9D6E5"), Color.parseColor("#8f86e8"))
                else intArrayOf(
                    Color.parseColor("#1a2440"), Color.parseColor("#141d36"))
            ).apply {
                cornerRadius = dp(18).toFloat()
                if (!primario) setStroke(dp(1), Color.parseColor("#33A9D6E5"))
            }
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setOnClickListener { aoTocar() }
        }
    }

    private fun campo(dica: String, numerico: Boolean): EditText {
        return EditText(this).apply {
            hint = dica
            setHintTextColor(Color.parseColor("#7d90b3"))
            setTextColor(Color.parseColor("#f2f6fd"))
            textSize = 16f
            inputType = if (numerico)
                InputType.TYPE_CLASS_NUMBER
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#121b31"))
                setStroke(dp(1), Color.parseColor("#33A9D6E5"))
            }
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
    }

    private fun margem(v: View, topo: Int) {
        val p = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        p.topMargin = dp(topo)
        v.layoutParams = p
    }

    private fun montarTelaConexao(): ScrollView {
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(40), dp(28), dp(40))
        }
        val icone = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
        }
        val paramsIcone = LinearLayout.LayoutParams(dp(96), dp(96))
        icone.layoutParams = paramsIcone
        coluna.addView(icone)
        coluna.addView(TextView(this).apply {
            text = "Omn9"
            textSize = 34f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#f2f6fd"))
            gravity = Gravity.CENTER
        })
        coluna.addView(TextView(this).apply {
            text = "Conecte ao seu PC para comandar os atalhos daqui."
            textSize = 15f
            setTextColor(Color.parseColor("#9db0cc"))
            gravity = Gravity.CENTER
        }.also { margem(it, 6) })

        val btnQr = botao("📷  Escanear QR code do PC", true) { escanearQr() }
        margem(btnQr, 28); coluna.addView(btnQr)
        val btnBuscar = botao("Buscar meu PC na rede", false) { buscarNaRede() }
        margem(btnBuscar, 12); coluna.addView(btnBuscar)

        listaPcs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        margem(listaPcs, 12); coluna.addView(listaPcs)

        coluna.addView(TextView(this).apply {
            text = "Ou digite o código que aparece no PC " +
                "(botão Aparelhos no painel, ou bandeja → Parear aparelho):"
            textSize = 13.5f
            setTextColor(Color.parseColor("#9db0cc"))
        }.also { margem(it, 26) })
        campoEndereco = campo("Endereço do PC (ex.: 192.168.0.10:8199)", false)
        margem(campoEndereco, 10); coluna.addView(campoEndereco)
        campoCodigo = campo("Código de 6 dígitos", true)
        margem(campoCodigo, 10); coluna.addView(campoCodigo)
        val btnCodigo = botao("Conectar com código", false) { conectarComCodigo() }
        margem(btnCodigo, 12); coluna.addView(btnCodigo)

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#A9D6E5"))
            gravity = Gravity.CENTER
        }
        margem(status, 18); coluna.addView(status)

        return ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#0d1424"),
                    Color.parseColor("#0a0f1c"), Color.parseColor("#0e1226")))
            addView(coluna)
        }
    }

    private fun mostrarConexao(mensagem: String?) {
        mostrandoPainel = false
        telaConexao.visibility = View.VISIBLE
        web.visibility = View.GONE
        btnTrocarPc.visibility = View.GONE
        if (mensagem != null) status.text = mensagem
    }

    private fun abrirPainel(endereco: String) {
        mostrandoPainel = true
        prefs.edit().putString("endereco", endereco).apply()
        telaConexao.visibility = View.GONE
        web.visibility = View.VISIBLE
        btnTrocarPc.visibility = View.VISIBLE
        web.loadUrl(endereco)
    }

    // ---------- caminho 1: QR code ----------

    private fun escanearQr() {
        if (checkSelfPermission(Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 42)
            return
        }
        abrirScanner()
    }

    private fun abrirScanner() {
        IntentIntegrator(this)
            .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
            .setPrompt("Aponte para o QR code do Omn9 no PC")
            .setBeepEnabled(false)
            .setOrientationLocked(false)
            .initiateScan()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 42) return
        if (grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            abrirScanner()
        } else {
            status.text = "Sem a câmera não dá para escanear. " +
                "Você pode buscar o PC na rede ou digitar o código aqui embaixo."
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val resultado = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (resultado == null) {
            super.onActivityResult(requestCode, resultCode, data)
            return
        }
        val conteudo = resultado.contents
        if (conteudo.isNullOrBlank()) {
            status.text = "Escaneamento cancelado. Quando quiser, tente de novo."
            return
        }
        tratarQr(conteudo.trim())
    }

    /** QR do PC: http://IP:8199/?parear=123456 — pareia pelo app. */
    private fun tratarQr(conteudo: String) {
        val uri = runCatching { Uri.parse(conteudo) }.getOrNull()
        val host = uri?.host
        if (uri == null || host.isNullOrBlank() ||
            (uri.scheme != "http" && uri.scheme != "https")) {
            status.text = "Esse QR não é do Omn9. Escaneie o que aparece " +
                "no PC, no botão Aparelhos."
            return
        }
        val porta = if (uri.port > 0) uri.port else 8199
        val endereco = "${uri.scheme}://$host:$porta"
        val codigo = uri.getQueryParameter("parear")
        if (codigo.isNullOrBlank()) {
            // QR sem codigo: so o endereco; abre e o painel pede pareamento.
            campoEndereco.setText("$host:$porta")
            abrirPainel(endereco)
        } else {
            parear(endereco, codigo)
        }
    }

    // ---------- caminho 2: buscar na rede ----------

    private data class PcAchado(val nome: String, val endereco: String)

    private fun buscarNaRede() {
        if (buscando) return
        buscando = true
        status.text = "Procurando o Omn9 na rede…"
        listaPcs.removeAllViews()
        thread {
            val achados = linkedMapOf<String, PcAchado>()
            val wifi = applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("omn9-descoberta")
            try {
                lock.setReferenceCounted(false); lock.acquire()
                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    val msg = "OMN9-DESCOBRIR".toByteArray()
                    val destinos = listOf("255.255.255.255", broadcastDaRede())
                    for (destino in destinos.filterNotNull().distinct()) {
                        runCatching {
                            sock.send(DatagramPacket(msg, msg.size,
                                InetAddress.getByName(destino), 8198))
                        }
                    }
                    // Coleta todas as respostas por ate 3s (pode haver
                    // mais de um PC com Omn9 na rede).
                    val limite = System.currentTimeMillis() + 3000
                    while (System.currentTimeMillis() < limite) {
                        sock.soTimeout = (limite - System.currentTimeMillis())
                            .toInt().coerceAtLeast(1)
                        val buf = ByteArray(1024)
                        val resposta = DatagramPacket(buf, buf.size)
                        try {
                            sock.receive(resposta)
                        } catch (e: Exception) {
                            break
                        }
                        runCatching {
                            val json = JSONObject(
                                String(resposta.data, 0, resposta.length))
                            if (json.optString("app") == "Omn9") {
                                val porta = json.optInt("porta", 8199)
                                val endereco =
                                    "http://${resposta.address.hostAddress}:$porta"
                                achados[endereco] = PcAchado(
                                    json.optString("nome").ifBlank { "PC" },
                                    endereco)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // Sem resposta: mensagem abaixo.
            } finally {
                runCatching { if (lock.isHeld) lock.release() }
                buscando = false
            }
            val lista = achados.values.toList()
            runOnUiThread {
                if (lista.isEmpty()) {
                    status.text = "Não achei nenhum PC com Omn9. Confira se " +
                        "ele está aberto no computador e no mesmo Wi-Fi, " +
                        "ou escaneie o QR code."
                } else {
                    status.text = "Toque no seu PC para conectar:"
                    for (pc in lista) {
                        val b = botao("🖥  ${pc.nome}", false) {
                            tocarPc(pc)
                        }
                        margem(b, 10)
                        listaPcs.addView(b)
                    }
                }
            }
        }
    }

    private fun tocarPc(pc: PcAchado) {
        prefs.edit().putString("nomePc", pc.nome).apply()
        val credencial = prefs.getString("credencial", "") ?: ""
        val enderecoSalvo = prefs.getString("endereco", null)
        if (credencial.isNotEmpty() && enderecoSalvo == pc.endereco) {
            abrirPainel(pc.endereco)
        } else {
            // Ainda nao pareado com este PC: pede o codigo aqui mesmo.
            campoEndereco.setText(
                pc.endereco.removePrefix("http://"))
            status.text = "Quase lá: no PC ${pc.nome}, abra o botão " +
                "Aparelhos e digite aqui o código de 6 dígitos — " +
                "ou escaneie o QR code."
            campoCodigo.requestFocus()
        }
    }

    private fun broadcastDaRede(): String? {
        return try {
            val wifi = applicationContext
                .getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION") val dhcp = wifi.dhcpInfo ?: return null
            val broadcast = (dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()
            val bytes = ByteArray(4) { i -> (broadcast shr (i * 8)).toByte() }
            InetAddress.getByAddress(bytes).hostAddress
        } catch (e: Exception) {
            null
        }
    }

    // ---------- caminho 3: codigo digitado ----------

    private fun conectarComCodigo() {
        var endereco = campoEndereco.text.toString().trim()
            .removePrefix("http://").removePrefix("https://")
            .trimEnd('/')
        val codigo = campoCodigo.text.toString().trim()
        if (endereco.isBlank()) {
            status.text = "Digite o endereço do PC (aparece no botão " +
                "Aparelhos do painel) ou busque na rede."
            return
        }
        if (!endereco.contains(":")) endereco += ":8199"
        if (codigo.length != 6 || !codigo.all { it.isDigit() }) {
            status.text = "O código tem 6 dígitos, só números."
            return
        }
        parear("http://$endereco", codigo)
    }

    /** Pareia pelo app e guarda a credencial; depois abre o painel. */
    private fun parear(endereco: String, codigo: String) {
        status.text = "Pareando com o PC…"
        thread {
            var credencial: String? = null
            var erro: String? = null
            try {
                val conexao = URL("$endereco/api/pareamento/confirmar")
                    .openConnection() as HttpURLConnection
                conexao.requestMethod = "POST"
                conexao.connectTimeout = 5000
                conexao.readTimeout = 5000
                conexao.doOutput = true
                conexao.setRequestProperty("Content-Type", "application/json")
                val corpo = JSONObject()
                    .put("codigo", codigo)
                    .put("nome", nomeAparelho())
                    .toString()
                conexao.outputStream.use { it.write(corpo.toByteArray()) }
                val texto = (if (conexao.responseCode in 200..299)
                    conexao.inputStream else conexao.errorStream)
                    ?.bufferedReader()?.readText() ?: ""
                val json = runCatching { JSONObject(texto) }.getOrNull()
                if (conexao.responseCode in 200..299) {
                    credencial = json?.optString("credencial")
                        ?.takeIf { it.isNotBlank() }
                    if (credencial == null) erro = "Resposta inesperada do PC."
                } else {
                    erro = json?.optString("erro")?.takeIf { it.isNotBlank() }
                        ?: "Não deu para parear (código ${conexao.responseCode})."
                }
            } catch (e: Exception) {
                erro = "Sem resposta do PC nesse endereço. Confira o " +
                    "endereço, o Wi-Fi e se o Omn9 está aberto."
            }
            val credencialFinal = credencial
            val erroFinal = erro
            runOnUiThread {
                if (credencialFinal != null) {
                    prefs.edit()
                        .putString("credencial", credencialFinal)
                        .putString("endereco", endereco)
                        .apply()
                    Toast.makeText(this, "Aparelho pareado ✓",
                        Toast.LENGTH_SHORT).show()
                    abrirPainel(endereco)
                } else {
                    status.text = erroFinal ?: "Não deu para parear."
                }
            }
        }
    }

    private fun nomeAparelho(): String {
        val modelo = Build.MODEL?.trim().orEmpty()
        return if (modelo.isBlank()) "Aparelho Android" else modelo
    }

    // ---------- painel / sistema ----------

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            mostrandoPainel && web.canGoBack() -> web.goBack()
            !mostrandoPainel &&
                !prefs.getString("endereco", null).isNullOrBlank() &&
                !(prefs.getString("credencial", "") ?: "").isBlank() ->
                abrirPainel(prefs.getString("endereco", "") ?: "")
            else -> super.onBackPressed()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) telaCheia()
    }

    private fun telaCheia() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    /** Ponte para a pagina: vibracao e credencial guardada no app. */
    class Ponte(private val activity: MainActivity) {
        @JavascriptInterface
        fun vibrar(ms: Int) {
            val vibrator = activity
                .getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vibrator.vibrate(VibrationEffect.createOneShot(
                ms.toLong().coerceIn(1, 200),
                VibrationEffect.DEFAULT_AMPLITUDE))
        }

        @JavascriptInterface
        fun redescobrir() {
            activity.runOnUiThread {
                activity.mostrarConexao(null)
                activity.buscarNaRede()
            }
        }

        @JavascriptInterface
        fun guardarCredencial(credencial: String) {
            activity.prefs.edit().putString("credencial", credencial).apply()
        }

        @JavascriptInterface
        fun lerCredencial(): String =
            activity.prefs.getString("credencial", "") ?: ""
    }
}
