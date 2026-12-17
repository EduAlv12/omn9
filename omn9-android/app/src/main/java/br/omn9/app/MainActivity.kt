package br.omn9.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

/**
 * Omn9 Android: WebView em tela cheia apontando para o painel servido
 * pelo PC, com descoberta automática na rede local.
 *
 * Descoberta: broadcast UDP "OMN9-DESCOBRIR" na porta 8198; o servidor
 * (servidor.py) responde JSON com nome amigável e endereço. O endereço
 * achado fica guardado; se o IP do PC mudar e a página falhar, o app
 * descobre de novo sozinho. Sem PC encontrado, mostra uma tela simples
 * pedindo para conferir o Wi-Fi e o Omn9 no PC, com botão de tentar.
 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    internal val prefs by lazy { getSharedPreferences("omn9", Context.MODE_PRIVATE) }
    @Volatile private var descobrindo = false
    private val handler = Handler(Looper.getMainLooper())
    private var tentativasDescoberta = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Tela acesa enquanto o painel está aberto (controle de sofá).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        web = WebView(this)
        setContentView(web)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true // guarda a credencial de pareamento
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(Ponte(this), "Omn9Android")
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onReceivedError(
                view: WebView?, request: android.webkit.WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                // Endereço velho (IP mudou) ou PC dormindo: redescobre.
                if (request?.isForMainFrame == true) descobrirEConectar()
            }
        }
        telaCheia()
        val guardado = prefs.getString("endereco", null)
        if (guardado != null) web.loadUrl(guardado) else descobrirEConectar()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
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

    /** Broadcast UDP; primeira resposta válida vence. */
    private fun descobrirEConectar() {
        if (descobrindo) return
        descobrindo = true
        thread {
            var endereco: String? = null
            var nomePc: String? = null
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wifi.createMulticastLock("omn9-descoberta")
            try {
                lock.setReferenceCounted(false); lock.acquire()
                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    sock.soTimeout = 3500
                    val msg = "OMN9-DESCOBRIR".toByteArray()
                    // Broadcast da rede e broadcast geral (roteadores variam).
                    val destinos = listOf("255.255.255.255", broadcastDaRede())
                    for (destino in destinos.filterNotNull().distinct()) {
                        runCatching {
                            sock.send(DatagramPacket(msg, msg.size,
                                InetAddress.getByName(destino), 8198))
                        }
                    }
                    val buf = ByteArray(1024)
                    val resposta = DatagramPacket(buf, buf.size)
                    sock.receive(resposta)
                    val json = JSONObject(String(resposta.data, 0, resposta.length))
                    if (json.optString("app") == "Omn9") {
                        nomePc = json.optString("nome")
                        val porta = json.optInt("porta", 8199)
                        endereco = "http://${resposta.address.hostAddress}:$porta"
                    }
                }
            } catch (e: Exception) {
                // Sem resposta: cai na tela de ajuda abaixo.
            } finally {
                runCatching { if (lock.isHeld) lock.release() }
                descobrindo = false
            }
            // Copias imutaveis: endereco/nomePc sao mutados na thread de
            // descoberta, entao o smart cast nao vale dentro da lambda.
            val enderecoFinal = endereco
            val nomeFinal = nomePc
            runOnUiThread {
                if (enderecoFinal != null) {
                    tentativasDescoberta = 0
                    prefs.edit().putString("endereco", enderecoFinal).apply()
                    Toast.makeText(this, "Conectado em ${nomeFinal ?: "PC"}",
                        Toast.LENGTH_SHORT).show()
                    web.loadUrl(enderecoFinal)
                } else {
                    // Reconexao invisivel: mostra ajuda uma vez e continua
                    // tentando sozinho (PC acordou -> volta para a grade).
                    if (tentativasDescoberta == 0) {
                        web.loadDataWithBaseURL(null, PAGINA_AJUDA,
                            "text/html", "utf-8", null)
                    }
                    tentativasDescoberta++
                    handler.postDelayed({ descobrirEConectar() }, 8000)
                }
            }
        }
    }

    private fun broadcastDaRede(): String? {
        return try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION") val dhcp = wifi.dhcpInfo ?: return null
            val broadcast = (dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()
            val bytes = ByteArray(4) { i -> (broadcast shr (i * 8)).toByte() }
            InetAddress.getByAddress(bytes).hostAddress
        } catch (e: Exception) {
            null
        }
    }

    /** Ponte para a página: vibração ao tocar (a página chama se existir). */
    class Ponte(private val activity: MainActivity) {
        @JavascriptInterface
        fun vibrar(ms: Int) {
            val vibrator = activity.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            vibrator.vibrate(VibrationEffect.createOneShot(
                ms.toLong().coerceIn(1, 200), VibrationEffect.DEFAULT_AMPLITUDE))
        }

        @JavascriptInterface
        fun redescobrir() = activity.descobrirEConectar()

        /** Credencial de pareamento no app (SharedPreferences):
         *  sobrevive a limpar o cache/dados do navegador/WebView. */
        @JavascriptInterface
        fun guardarCredencial(credencial: String) {
            activity.prefs.edit().putString("credencial", credencial).apply()
        }

        @JavascriptInterface
        fun lerCredencial(): String =
            activity.prefs.getString("credencial", "") ?: ""
    }

    companion object {
        private const val PAGINA_AJUDA = """
<!doctype html><html lang="pt-BR"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{margin:0;background:#05070d;color:#f2f6fd;font-family:sans-serif;
display:flex;min-height:100vh;align-items:center;justify-content:center}
main{max-width:480px;padding:28px}h1{font-size:28px}p{color:#9db0cc;line-height:1.6}
button{background:linear-gradient(120deg,#A9D6E5,#8f86e8);border:0;border-radius:999px;
padding:14px 22px;font-weight:700;font-size:16px;color:#0a1020}</style></head>
<body><main><h1>Não achei o PC</h1>
<p>Confira se o Omn9 está aberto no computador e se este aparelho está
no mesmo Wi-Fi. Depois toque em tentar de novo — a descoberta é
automática, sem digitar endereço.</p>
<button onclick="Omn9Android.redescobrir()">Tentar de novo</button>
</main></body></html>"""
    }
}
