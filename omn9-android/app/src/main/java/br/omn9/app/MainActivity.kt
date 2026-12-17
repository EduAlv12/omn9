package br.omn9.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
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
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.UUID
import kotlin.concurrent.thread

/**
 * Omn9 Android: aplicativo de verdade, nao so o site.
 *
 * Ao abrir sem PC pareado, busca o PC na rede sozinho (descoberta
 * UDP) e lista pelo nome: tocar num PC envia o pedido de conexao e o
 * dono aprova na janela do computador, conferindo um codigo de 4
 * digitos igual nos dois lados -- sem digitar nada. QR code (camera,
 * ZXing) e codigo de 6 digitos ficam em "Outras formas de conectar".
 * A credencial fica no SharedPreferences.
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
    private lateinit var secaoOutrasFormas: LinearLayout
    private lateinit var telaAguardando: ScrollView
    private lateinit var aguardandoTitulo: TextView
    private lateinit var aguardandoCodigo: TextView
    private lateinit var aguardandoPontos: TextView
    @Volatile private var solicitacaoGeracao = 0
    private var solicitacaoAtual: Triple<String, String, String>? = null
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
                    // IP mudou ou PC reiniciou (ex.: apos atualizar):
                    // procura o PC pareado na rede e reconecta sozinho,
                    // sem apagar credencial nem pedir pareamento de novo.
                    mostrarConexao("Reconectando ao seu PC…")
                    buscarNaRede(reconectar = true)
                }
            }
        }

        telaConexao = montarTelaConexao()
        telaAguardando = montarTelaAguardando()
        btnTrocarPc = Button(this).apply {
            text = "Trocar PC"
            textSize = 12f
            setTextColor(Color.parseColor("#214F4E"))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#E6F9E6D1"))
                setStroke(dp(1), Color.parseColor("#B3E8835F"))
            }
            setPadding(dp(14), dp(4), dp(14), dp(4))
            alpha = 0.85f
            setOnClickListener { mostrarConexao("Seu pareamento continua guardado. Toque no seu PC para reconectar, ou em outro para trocar."); buscarNaRede() }
        }
        raiz = FrameLayout(this)
        raiz.addView(web, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        raiz.addView(telaConexao, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        raiz.addView(telaAguardando, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
        telaAguardando.visibility = View.GONE
        val paramsTrocar = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END)
        paramsTrocar.setMargins(0, 0, dp(10), dp(10))
        raiz.addView(btnTrocarPc, paramsTrocar)
        setContentView(raiz)
        telaCheia()

        verificarAtualizacao(manual = false)
        val endereco = prefs.getString("endereco", null)
        val credencial = prefs.getString("credencial", "") ?: ""
        if (endereco != null && credencial.isNotEmpty()) {
            abrirPainel(endereco)
        } else {
            if (endereco != null) campoEndereco.setText(
                endereco.removePrefix("http://").removePrefix("https://"))
            mostrarConexao(null)
            buscarNaRede()
        }
    }

    // ---------- tela nativa de conexao ----------
    // Identidade Maré baixa: areia quente clara (#F9E6D1/#F6E0C6),
    // tinta marrom (#4C2A18), verde-agua (#214F4E/#35706A) e
    // coral (#F49870/#E8835F) nos acentos.

    private fun botao(texto: String, primario: Boolean, aoTocar: () -> Unit): Button {
        return Button(this).apply {
            text = texto
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            isAllCaps = false
            setTextColor(Color.parseColor(if (primario) "#FFF8EE" else "#4C2A18"))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (primario) intArrayOf(
                    Color.parseColor("#35706A"), Color.parseColor("#214F4E"))
                else intArrayOf(
                    Color.parseColor("#FFF6E9"), Color.parseColor("#FBEEDC"))
            ).apply {
                cornerRadius = dp(18).toFloat()
                if (!primario) setStroke(dp(1), Color.parseColor("#402E605E"))
            }
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setOnClickListener { aoTocar() }
        }
    }

    private fun campo(dica: String, numerico: Boolean): EditText {
        return EditText(this).apply {
            hint = dica
            setHintTextColor(Color.parseColor("#9A7B64"))
            setTextColor(Color.parseColor("#4C2A18"))
            textSize = 16f
            inputType = if (numerico)
                InputType.TYPE_CLASS_NUMBER
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#FFF8EC"))
                setStroke(dp(1), Color.parseColor("#402E605E"))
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
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.logo_omn9)
            contentDescription = "Omn9"
            adjustViewBounds = true
        }
        logo.layoutParams = LinearLayout.LayoutParams(dp(240), dp(97))
        coluna.addView(logo)
        coluna.addView(TextView(this).apply {
            text = "Toque no seu computador para conectar. " +
                "Você aprova o pedido na tela dele — sem digitar nada."
            textSize = 15f
            setTextColor(Color.parseColor("#7A5C48"))
            gravity = Gravity.CENTER
        }.also { margem(it, 6) })

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#214F4E"))
            gravity = Gravity.CENTER
        }
        margem(status, 24); coluna.addView(status)

        listaPcs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        margem(listaPcs, 8); coluna.addView(listaPcs)

        val btnAtualizar = botao("↻  Buscar de novo", false) {
            buscarNaRede()
        }
        margem(btnAtualizar, 16); coluna.addView(btnAtualizar)

        secaoOutrasFormas = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val btnQr = botao("📷  Escanear QR code do PC", false) {
            escanearQr()
        }
        margem(btnQr, 14); secaoOutrasFormas.addView(btnQr)
        secaoOutrasFormas.addView(TextView(this).apply {
            text = "Ou digite o código que aparece no PC " +
                "(botão Aparelhos no painel, ou bandeja → Parear aparelho):"
            textSize = 13.5f
            setTextColor(Color.parseColor("#7A5C48"))
        }.also { margem(it, 22) })
        campoEndereco = campo("Endereço do PC (ex.: 192.168.0.10:8199)", false)
        margem(campoEndereco, 10); secaoOutrasFormas.addView(campoEndereco)
        campoCodigo = campo("Código de 6 dígitos", true)
        margem(campoCodigo, 10); secaoOutrasFormas.addView(campoCodigo)
        val btnCodigo = botao("Conectar com código", true) {
            conectarComCodigo()
        }
        margem(btnCodigo, 12); secaoOutrasFormas.addView(btnCodigo)
        margem(secaoOutrasFormas, 0); coluna.addView(secaoOutrasFormas)

        val btnAtualizacoes = botao("Verificar atualizações", false) {
            verificarAtualizacao(manual = true)
        }
        margem(btnAtualizacoes, 12); coluna.addView(btnAtualizacoes)

        val btnOutras = botao("Outras formas de conectar", false) {
            secaoOutrasFormas.visibility =
                if (secaoOutrasFormas.visibility == View.VISIBLE)
                    View.GONE else View.VISIBLE
        }
        margem(btnOutras, 28); coluna.addView(btnOutras)

        return ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#FAEAD3"),
                    Color.parseColor("#F6E0C6"), Color.parseColor("#F1D7B8")))
            addView(coluna)
        }
    }

    private fun montarTelaAguardando(): ScrollView {
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(64), dp(28), dp(40))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.logo_omn9)
            contentDescription = "Omn9"
            adjustViewBounds = true
        }
        logo.layoutParams = LinearLayout.LayoutParams(dp(200), dp(80))
        coluna.addView(logo)
        aguardandoTitulo = TextView(this).apply {
            textSize = 22f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#4C2A18"))
            gravity = Gravity.CENTER
        }
        margem(aguardandoTitulo, 20); coluna.addView(aguardandoTitulo)
        coluna.addView(TextView(this).apply {
            text = "Confira se este código aparece no computador " +
                "e toque em Aprovar lá."
            textSize = 15f
            setTextColor(Color.parseColor("#7A5C48"))
            gravity = Gravity.CENTER
        }.also { margem(it, 8) })
        aguardandoCodigo = TextView(this).apply {
            textSize = 44f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.parseColor("#214F4E"))
            gravity = Gravity.CENTER
            letterSpacing = 0.25f
        }
        margem(aguardandoCodigo, 22); coluna.addView(aguardandoCodigo)
        aguardandoPontos = TextView(this).apply {
            text = "Aguardando aprovação"
            textSize = 15f
            setTextColor(Color.parseColor("#7A5C48"))
            gravity = Gravity.CENTER
        }
        margem(aguardandoPontos, 18); coluna.addView(aguardandoPontos)
        val btnCancelar = botao("Cancelar", false) { cancelarSolicitacao() }
        margem(btnCancelar, 30); coluna.addView(btnCancelar)
        return ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#FAEAD3"),
                    Color.parseColor("#F6E0C6"), Color.parseColor("#F1D7B8")))
            addView(coluna)
        }
    }

    private fun mostrarConexao(mensagem: String?) {
        mostrandoPainel = false
        telaConexao.visibility = View.VISIBLE
        telaAguardando.visibility = View.GONE
        web.visibility = View.GONE
        btnTrocarPc.visibility = View.GONE
        if (mensagem != null) status.text = mensagem
    }

    private fun abrirPainel(endereco: String) {
        mostrandoPainel = true
        prefs.edit().putString("endereco", endereco).apply()
        telaConexao.visibility = View.GONE
        telaAguardando.visibility = View.GONE
        web.visibility = View.VISIBLE
        btnTrocarPc.visibility = View.VISIBLE
        web.loadUrl(endereco)
    }


    // ---------- atualizacao automatica (por cima, preservando tudo) ----------

    private fun partesVersao(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
            .split(".").map { it.toIntOrNull() ?: 0 }

    private fun versaoMaisNova(nova: String, atual: String): Boolean {
        val a = partesVersao(nova) + listOf(0, 0, 0)
        val b = partesVersao(atual) + listOf(0, 0, 0)
        for (i in 0..2) {
            if (a[i] != b[i]) return a[i] > b[i]
        }
        return false
    }

    /** Consulta as Releases do GitHub; sem internet, falha em silencio. */
    private fun verificarAtualizacao(manual: Boolean) {
        prefs.edit().putLong("ultimaVerificacaoAtualizacao",
            System.currentTimeMillis()).apply()
        thread {
            try {
                val conexao = URL(
                    "https://api.github.com/repos/EduAlv12/omn9/releases/latest"
                ).openConnection() as HttpURLConnection
                conexao.connectTimeout = 8000
                conexao.readTimeout = 8000
                conexao.setRequestProperty("User-Agent", "Omn9-Android")
                conexao.setRequestProperty("Accept", "application/vnd.github+json")
                val texto = conexao.inputStream.bufferedReader().readText()
                val dados = JSONObject(texto)
                val versao = dados.optString("tag_name")
                    .removePrefix("v").removePrefix("V")
                var urlApk: String? = null
                val assets = dados.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        if (asset.optString("name") == "Omn9.apk") {
                            urlApk = asset.optString("browser_download_url")
                        }
                    }
                }
                val atual = try {
                    packageManager.getPackageInfo(packageName, 0).versionName
                        ?: "0"
                } catch (e: Exception) { "0" }
                handler.post {
                    when {
                        versao.isEmpty() || urlApk.isNullOrEmpty() -> {
                            if (manual) Toast.makeText(this,
                                "Não consegui verificar agora.",
                                Toast.LENGTH_SHORT).show()
                        }
                        versaoMaisNova(versao, atual) -> {
                            if (manual || prefs.getString(
                                    "versaoSilenciada", null) != versao) {
                                mostrarDialogoAtualizacao(versao, urlApk)
                            }
                        }
                        manual -> Toast.makeText(this,
                            "Você já está na versão mais recente ($atual).",
                            Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                if (manual) handler.post {
                    Toast.makeText(this,
                        "Não consegui verificar. Confira a internet.",
                        Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun mostrarDialogoAtualizacao(versao: String, urlApk: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle("Nova versão do Omn9")
            .setMessage("A versão $versao está disponível. Ela instala " +
                "por cima da atual, preservando seu PC pareado e tudo " +
                "que já está configurado.")
            .setPositiveButton("Atualizar agora") { _, _ ->
                baixarEInstalarAtualizacao(urlApk)
            }
            .setNegativeButton("Depois") { _, _ ->
                prefs.edit().putString("versaoSilenciada", versao).apply()
            }
            .show()
    }

    /** Baixa o APK e abre o instalador do sistema (ele confirma). */
    private fun baixarEInstalarAtualizacao(urlApk: String) {
        Toast.makeText(this, "Baixando atualização…",
            Toast.LENGTH_SHORT).show()
        thread {
            try {
                val pasta = File(cacheDir, "atualizacoes").apply { mkdirs() }
                val arquivo = File(pasta, "Omn9.apk")
                val conexao = URL(urlApk).openConnection()
                    as HttpURLConnection
                conexao.connectTimeout = 15000
                conexao.readTimeout = 60000
                conexao.setRequestProperty("User-Agent", "Omn9-Android")
                conexao.inputStream.use { entrada ->
                    arquivo.outputStream().use { saida ->
                        entrada.copyTo(saida, 256 * 1024)
                    }
                }
                if (arquivo.length() < 100 * 1024) {
                    throw IllegalStateException("arquivo pequeno demais")
                }
                handler.post { abrirInstalador(arquivo) }
            } catch (e: Exception) {
                handler.post {
                    Toast.makeText(this,
                        "Não consegui baixar a atualização. " +
                            "Tente de novo com internet estável.",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun abrirInstalador(arquivo: File) {
        // Android 8+: o usuario precisa permitir "instalar apps
        // desconhecidos" para o Omn9; sem isso, orienta e abre a tela.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("Permitir a instalação")
                .setMessage("Para atualizar por cima, o Android pede " +
                    "uma permissão: permita ao Omn9 instalar " +
                    "atualizações e toque em Verificar atualizações " +
                    "de novo.")
                .setPositiveButton("Abrir permissão") { _, _ ->
                    try {
                        startActivity(Intent(
                            android.provider.Settings
                                .ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")))
                    } catch (e: Exception) {
                        Toast.makeText(this,
                            "Abra Configurações → Apps → Omn9 → " +
                                "Instalar apps desconhecidos.",
                            Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("Agora não", null)
                .show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                this, "br.omn9.app.fileprovider", arquivo)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri,
                    "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this,
                "Não consegui abrir o instalador. Baixe pelo site " +
                    "do Omn9 e instale por cima.",
                Toast.LENGTH_LONG).show()
        }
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
                "Toque no seu PC na lista ou digite o código."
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
            status.text = "Esse QR não é do Omn9. Escaneie o que " +
                "aparece na janela do PC."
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

    private fun buscarNaRede(reconectar: Boolean = false) {
        if (buscando) return
        buscando = true
        status.text = "Buscando PCs na rede…"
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
            if (reconectar && lista.isNotEmpty()) {
                val nomeSalvo = prefs.getString("nomePc", null)
                val candidatos = lista.sortedByDescending {
                    it.nome == nomeSalvo
                }
                for (pc in candidatos) {
                    if (credencialVale(pc.endereco)) {
                        runOnUiThread {
                            prefs.edit().putString("nomePc", pc.nome)
                                .apply()
                            abrirPainel(pc.endereco)
                        }
                        return@thread
                    }
                }
            }
            runOnUiThread {
                if (lista.isEmpty()) {
                    status.text = if (reconectar)
                        "Não achei seu PC ainda. Seu pareamento está " +
                            "guardado: confira se o Omn9 está aberto " +
                            "nele e no mesmo Wi-Fi, depois toque em " +
                            "Buscar de novo."
                    else "Nenhum PC encontrado. Confira se o " +
                        "Omn9 está aberto no computador e no mesmo " +
                        "Wi-Fi, depois toque em Buscar de novo."
                } else {
                    status.text = "Computadores encontrados:"
                    for (pc in lista) {
                        val b = botao("🖥  ${pc.nome}", true) {
                            tocarPc(pc)
                        }
                        margem(b, 10)
                        listaPcs.addView(b)
                    }
                }
            }
        }
    }

    /** A credencial guardada ainda vale neste PC? (IP pode ter mudado) */
    private fun credencialVale(endereco: String): Boolean {
        val credencial = prefs.getString("credencial", "") ?: ""
        if (credencial.isEmpty()) return false
        return try {
            val conexao = URL("$endereco/api/estado")
                .openConnection() as HttpURLConnection
            conexao.connectTimeout = 4000
            conexao.readTimeout = 4000
            conexao.setRequestProperty("X-Omn9-Aparelho", credencial)
            if (conexao.responseCode !in 200..299) false
            else JSONObject(
                conexao.inputStream.bufferedReader().readText())
                .optBoolean("pareado", false)
        } catch (e: Exception) {
            false
        }
    }

    private fun tocarPc(pc: PcAchado) {
        val credencial = prefs.getString("credencial", "") ?: ""
        if (credencial.isEmpty()) {
            prefs.edit().putString("nomePc", pc.nome).apply()
            solicitarConexao(pc)
            return
        }
        // Ja pareado: reaproveita a credencial mesmo se o endereco
        // mudou. So pede aprovacao de novo se ela nao valer mais
        // (ex.: aparelho revogado no PC) -- nunca por falha de rede
        // nem por atualizacao do aplicativo.
        status.text = "Reconectando a ${pc.nome}…"
        thread {
            val vale = credencialVale(pc.endereco)
            runOnUiThread {
                prefs.edit().putString("nomePc", pc.nome).apply()
                if (vale) abrirPainel(pc.endereco)
                else solicitarConexao(pc)
            }
        }
    }

    // ---------- caminho principal: pedir e aprovar no PC ----------

    private fun postJson(endereco: String, rota: String,
                         corpo: JSONObject): Pair<Int, JSONObject?> {
        val conexao = URL("$endereco$rota")
            .openConnection() as HttpURLConnection
        conexao.requestMethod = "POST"
        conexao.connectTimeout = 5000
        conexao.readTimeout = 5000
        conexao.doOutput = true
        conexao.setRequestProperty("Content-Type", "application/json")
        conexao.outputStream.use { it.write(corpo.toString().toByteArray()) }
        val texto = (if (conexao.responseCode in 200..299)
            conexao.inputStream else conexao.errorStream)
            ?.bufferedReader()?.readText() ?: ""
        return conexao.responseCode to
            runCatching { JSONObject(texto) }.getOrNull()
    }

    private fun solicitarConexao(pc: PcAchado) {
        val geracao = ++solicitacaoGeracao
        val nonce = UUID.randomUUID().toString() + "-omn9"
        status.text = "Pedindo conexão para ${pc.nome}…"
        thread {
            var id: String? = null
            var conferencia = ""
            var erro: String? = null
            try {
                val (codigoHttp, json) = postJson(
                    pc.endereco, "/api/pareamento/solicitar",
                    JSONObject().put("nome", nomeAparelho())
                        .put("nonce", nonce))
                if (codigoHttp in 200..299) {
                    id = json?.optString("id")?.takeIf { it.isNotBlank() }
                    conferencia = json?.optString("conferencia") ?: ""
                    if (id == null) erro = "Resposta inesperada do PC."
                } else {
                    erro = json?.optString("erro")?.takeIf { it.isNotBlank() }
                        ?: "Não deu para pedir conexão."
                }
            } catch (e: Exception) {
                erro = "Sem resposta do PC. Confira o Wi-Fi e se o " +
                    "Omn9 está aberto nele."
            }
            val idFinal = id
            val erroFinal = erro
            runOnUiThread {
                if (geracao != solicitacaoGeracao) return@runOnUiThread
                if (idFinal == null) {
                    status.text = erroFinal ?: "Não deu para pedir conexão."
                    return@runOnUiThread
                }
                solicitacaoAtual = Triple(pc.endereco, idFinal, nonce)
                aguardandoTitulo.text = "Aguardando aprovação em ${pc.nome}"
                aguardandoCodigo.text = conferencia
                telaConexao.visibility = View.GONE
                telaAguardando.visibility = View.VISIBLE
                animarPontos(geracao, 0)
                acompanharSolicitacao(pc, idFinal, nonce, geracao,
                    System.currentTimeMillis() + 130_000)
            }
        }
    }

    private fun animarPontos(geracao: Int, passo: Int) {
        if (geracao != solicitacaoGeracao ||
            telaAguardando.visibility != View.VISIBLE) return
        aguardandoPontos.text =
            "Aguardando aprovação" + ".".repeat(passo % 4)
        handler.postDelayed({ animarPontos(geracao, passo + 1) }, 500)
    }

    private fun acompanharSolicitacao(pc: PcAchado, id: String,
                                      nonce: String, geracao: Int,
                                      limite: Long) {
        thread {
            var estado = "pendente"
            var credencial: String? = null
            try {
                val (_, json) = postJson(
                    pc.endereco, "/api/pareamento/status",
                    JSONObject().put("id", id).put("nonce", nonce))
                estado = json?.optString("estado") ?: "pendente"
                credencial = json?.optString("credencial")
                    ?.takeIf { it.isNotBlank() }
            } catch (e: Exception) {
                // Falha passageira de rede: continua tentando.
            }
            val estadoFinal = estado
            val credencialFinal = credencial
            runOnUiThread {
                if (geracao != solicitacaoGeracao) return@runOnUiThread
                when {
                    estadoFinal == "aprovado" && credencialFinal != null -> {
                        prefs.edit()
                            .putString("credencial", credencialFinal)
                            .putString("endereco", pc.endereco)
                            .putString("nomePc", pc.nome)
                            .apply()
                        Toast.makeText(this, "Aparelho conectado ✓",
                            Toast.LENGTH_SHORT).show()
                        abrirPainel(pc.endereco)
                    }
                    estadoFinal == "recusado" -> {
                        mostrarConexao("Conexão recusada no PC. " +
                            "Toque no computador para tentar de novo.")
                    }
                    estadoFinal == "expirado" ||
                        System.currentTimeMillis() > limite -> {
                        mostrarConexao("O pedido expirou. Toque no " +
                            "computador para tentar de novo.")
                    }
                    else -> handler.postDelayed({
                        if (geracao == solicitacaoGeracao) {
                            acompanharSolicitacao(pc, id, nonce, geracao,
                                limite)
                        }
                    }, 1500)
                }
            }
        }
    }

    private fun cancelarSolicitacao() {
        solicitacaoGeracao++
        val atual = solicitacaoAtual
        solicitacaoAtual = null
        if (atual != null) {
            thread {
                runCatching {
                    postJson(atual.first, "/api/pareamento/cancelar",
                        JSONObject().put("id", atual.second)
                            .put("nonce", atual.third))
                }
            }
        }
        mostrarConexao(null)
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
            telaAguardando.visibility == View.VISIBLE ->
                cancelarSolicitacao()
            mostrandoPainel && web.canGoBack() -> web.goBack()
            !mostrandoPainel &&
                !prefs.getString("endereco", null).isNullOrBlank() &&
                !(prefs.getString("credencial", "") ?: "").isBlank() ->
                abrirPainel(prefs.getString("endereco", "") ?: "")
            else -> super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        val ultima = prefs.getLong("ultimaVerificacaoAtualizacao", 0)
        if (System.currentTimeMillis() - ultima > 6 * 60 * 60 * 1000L) {
            verificarAtualizacao(manual = false)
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
