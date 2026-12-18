package br.omn9.app

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.inputmethod.EditorInfo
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
import java.util.Calendar
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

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
 * direto ao painel e volta automatica para a tela de conexao se o PC
 * nao responder (sem erro feio de WebView). Trocar de PC e o "Sair"
 * dentro de Configuracoes do painel (injetado pelo app); nada fica
 * flutuando abaixo dos atalhos -- opcoes sempre no topo. A grade do
 * painel e recalculada aqui pela largura/altura em dp do aparelho
 * (celular retrato/paisagem e tablet) e aplicada via injecao de
 * CSS/JS no WebView, sem tocar no servidor do PC.
 */
class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var raiz: FrameLayout
    private lateinit var telaConexao: ScrollView
    private lateinit var btnSair: Button
    private lateinit var status: TextView
    private lateinit var listaPcs: LinearLayout
    private lateinit var campoEndereco: EditText
    private lateinit var campoCodigo: EditText
    private lateinit var secaoOutrasFormas: LinearLayout
    private lateinit var telaAguardando: ScrollView
    private lateinit var aguardandoTitulo: TextView
    private lateinit var aguardandoCodigo: TextView
    private lateinit var aguardandoPontos: TextView
    private lateinit var fundoMare: FundoMareView
    private lateinit var colunaConexao: LinearLayout
    private lateinit var colunaAguardando: LinearLayout
    private lateinit var pontoStatus: View
    private val selosMare = mutableListOf<TextView>()
    private val pontosAguardando = mutableListOf<View>()
    private val recolorir = mutableListOf<() -> Unit>()
    private var pulsoStatus: ValueAnimator? = null
    private var mare: Mare = mareDoDia()
    @Volatile private var solicitacaoGeracao = 0
    private var solicitacaoAtual: Triple<String, String, String>? = null
    internal val prefs by lazy { getSharedPreferences("omn9", Context.MODE_PRIVATE) }
    @Volatile private var buscando = false
    private var mostrandoPainel = false
    private val handler = Handler(Looper.getMainLooper())

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Largura/altura uteis em dp (janela do app, nao so a tela:
     *  vale tambem em tela dividida). */
    private fun larguraDp(): Float {
        val config = resources.configuration
        return if (config.screenWidthDp > 0) config.screenWidthDp.toFloat()
        else resources.displayMetrics.widthPixels /
            resources.displayMetrics.density
    }

    private fun alturaDp(): Float {
        val config = resources.configuration
        return if (config.screenHeightDp > 0)
            config.screenHeightDp.toFloat()
        else resources.displayMetrics.heightPixels /
            resources.displayMetrics.density
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Tela acesa enquanto o painel esta aberto (controle de sofa).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        web = WebView(this)
        web.setBackgroundColor(mare.areia)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.addJavascriptInterface(Ponte(this), "Omn9Android")
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (mostrandoPainel) injetarAjustesPainel()
            }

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
        fundoMare = FundoMareView(this)
        // Reserva: so aparece (no topo) se a injecao do "Sair" nas
        // Configuracoes do painel nao encontrar o painel esperado.
        btnSair = Button(this).apply {
            text = "Sair"
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isAllCaps = false
            setPadding(dp(16), dp(10), dp(16), dp(10))
            minHeight = dp(48)
            aoRecolorir {
                background = GradientDrawable().apply {
                    cornerRadius = dp(999).toFloat()
                    // Sólido: o texto nunca depende do painel atrás.
                    setColor(mare.cartao)
                    setStroke(dp(1), mare.coral)
                }
                setTextColor(mare.tinta)
            }
            elevation = dp(4).toFloat()
            toque(this)
            setOnClickListener { sairDoPainel() }
        }
        raiz = FrameLayout(this)
        raiz.addView(fundoMare, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT))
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
        val paramsSair = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END)
        paramsSair.setMargins(0, dp(10), dp(10), 0)
        btnSair.visibility = View.GONE
        raiz.addView(btnSair, paramsSair)
        setContentView(raiz)
        aplicarMare()
        telaCheia()
        agendarViradaDaMare()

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

    // ---------- identidade Maré baixa ----------
    // Mesma cara do site de apresentação: areia quente, tinta marrom,
    // verde-água, coral e âmbar, com a paisagem viva atrás (céu,
    // sol/lua, mar com crista definida, areia em primeiro plano) e o
    // nível da maré mudando com a hora do dia (madrugada, manhã,
    // tarde, entardecer, noite). Todo texto mora sobre cartão/folha
    // sólida ou botão sólido — nunca direto sobre a paisagem — com
    // contraste de pelo menos 4.5:1 nas cinco fases (pior caso
    // calculado: 5.03:1, coralTexto sobre cartão na manhã). O logo
    // 9-onda mora numa placa de areia clara (como uma concha), para a
    // tinta marrom dele ler bem em qualquer fase.

    private data class Mare(
        val nome: String,
        val ceuTopo: Int,
        val ceuMeio: Int,
        val mar: Int,
        val marFundo: Int,
        val espuma: Int,
        val areia: Int,
        val areiaFrente: Int,
        val nivelMare: Float,
        val nivelAreia: Float,
        val tinta: Int,
        val suave: Int,
        val verde: Int,
        val verdeProfundo: Int,
        val coral: Int,
        val coralTexto: Int,
        val ambar: Int,
        val cartao: Int,
        val cartaoSuave: Int,
        val borda: Int,
        val luz: Int,
        val escuro: Boolean
    )

    private fun cor(hex: String): Int = Color.parseColor(hex)

    private fun comAlfa(corBase: Int, alfa: Int): Int =
        Color.argb(alfa, Color.red(corBase), Color.green(corBase),
            Color.blue(corBase))

    private fun mareDoDia(): Mare {
        val hora = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hora) {
            in 0..4 -> Mare(
                nome = "madrugada",
                ceuTopo = cor("#102E2E"), ceuMeio = cor("#1D4542"), mar = cor("#1E4A47"),
                marFundo = cor("#122E2E"), espuma = cor("#CFE8DC"),
                areiaFrente = cor("#3A4A3E"), nivelMare = 0.74f,
                nivelAreia = 0.80f,
                areia = cor("#2C3A33"), tinta = cor("#FFF1DC"),
                suave = cor("#D8C3A5"), verde = cor("#7FC8BC"),
                verdeProfundo = cor("#2E6B64"), coral = cor("#F2A07E"),
                coralTexto = cor("#F2A07E"),
                ambar = cor("#E9B44C"), cartao = cor("#1E3D3A"),
                cartaoSuave = cor("#274843"), borda = cor("#3E6B62"),
                luz = cor("#F7E7C3"), escuro = true)
            in 5..11 -> Mare(
                nome = "manhã",
                ceuTopo = cor("#FDEBD2"), ceuMeio = cor("#F9E0BE"), mar = cor("#6FAFA2"),
                marFundo = cor("#2E625B"), espuma = cor("#FFF6E6"),
                areiaFrente = cor("#F7DCB4"), nivelMare = 0.66f,
                nivelAreia = 0.84f,
                areia = cor("#F3D3AC"), tinta = cor("#4C2A18"),
                suave = cor("#6B4E39"), verde = cor("#2E625B"),
                verdeProfundo = cor("#214F4E"), coral = cor("#E8835F"),
                coralTexto = cor("#B44A2A"),
                ambar = cor("#D99A2B"), cartao = cor("#FFF8EC"),
                cartaoSuave = cor("#FBEEDC"), borda = cor("#D9B98F"),
                luz = cor("#FFD98A"), escuro = false)
            in 12..16 -> Mare(
                nome = "tarde",
                ceuTopo = cor("#FFF0D6"), ceuMeio = cor("#F8DCB4"), mar = cor("#5FA79B"),
                marFundo = cor("#245A54"), espuma = cor("#FFFBEE"),
                areiaFrente = cor("#F5D6A8"), nivelMare = 0.60f,
                nivelAreia = 0.88f,
                areia = cor("#EFC99B"), tinta = cor("#4C2A18"),
                suave = cor("#6B4E39"), verde = cor("#2E6B64"),
                verdeProfundo = cor("#1E4A47"), coral = cor("#E67A52"),
                coralTexto = cor("#B04424"),
                ambar = cor("#C98A1F"), cartao = cor("#FFFAF0"),
                cartaoSuave = cor("#FBEEDC"), borda = cor("#D9B98F"),
                luz = cor("#FFC65C"), escuro = false)
            in 17..19 -> Mare(
                nome = "entardecer",
                ceuTopo = cor("#FBD9B8"), ceuMeio = cor("#F6C39A"), mar = cor("#6E9484"),
                marFundo = cor("#2A5F5B"), espuma = cor("#FFE3C2"),
                areiaFrente = cor("#F0BC90"), nivelMare = 0.64f,
                nivelAreia = 0.86f,
                areia = cor("#E8AC82"), tinta = cor("#4A2415"),
                suave = cor("#6E3F2B"), verde = cor("#2A5F5B"),
                verdeProfundo = cor("#1E4A47"), coral = cor("#DE6B4A"),
                coralTexto = cor("#9E3B20"),
                ambar = cor("#D98E32"), cartao = cor("#FFF3E2"),
                cartaoSuave = cor("#FBE3CC"), borda = cor("#D9A276"),
                luz = cor("#FF9E64"), escuro = false)
            else -> Mare(
                nome = "noite",
                ceuTopo = cor("#1B3A3A"), ceuMeio = cor("#2A4A44"), mar = cor("#26504C"),
                marFundo = cor("#16302E"), espuma = cor("#D8EAD9"),
                areiaFrente = cor("#4A4B3C"), nivelMare = 0.70f,
                nivelAreia = 0.82f,
                areia = cor("#3A3B30"), tinta = cor("#FFF1DC"),
                suave = cor("#DEC7A8"), verde = cor("#8FD0C2"),
                verdeProfundo = cor("#35706A"), coral = cor("#F2A07E"),
                coralTexto = cor("#F2A07E"),
                ambar = cor("#E9B44C"), cartao = cor("#22423E"),
                cartaoSuave = cor("#2B4F49"), borda = cor("#47776C"),
                luz = cor("#F7E7C3"), escuro = true)
        }
    }

    /** Registra uma pintura que se refaz quando a fase da maré muda. */
    private fun aoRecolorir(pintar: () -> Unit) {
        recolorir.add(pintar)
        pintar()
    }

    private fun aplicarMare() {
        mare = mareDoDia()
        for (selo in selosMare) {
            selo.text = "maré da ${mare.nome} · o visual muda com a hora do dia"
        }
        for (pintar in recolorir) pintar()
        if (::fundoMare.isInitialized) fundoMare.invalidate()
        if (::web.isInitialized) web.setBackgroundColor(mare.areia)
        window.statusBarColor = mare.ceuTopo
        window.navigationBarColor = mare.areia
        window.setBackgroundDrawable(ColorDrawable(mare.areia))
        // Icones claros/escuros das barras conforme a fase.
        if (::raiz.isInitialized) telaCheia()
        // Painel (WebView) na mesma fase, sem mexer na escolha de
        // luz claro/escuro/auto guardada nele.
        if (::web.isInitialized && mostrandoPainel) {
            web.evaluateJavascript(
                "(function(){try{if(typeof aplicarTema==='function')" +
                    "aplicarTema(modoTema());}catch(e){}})()", null)
        }
    }

    private fun aplicarMareSeMudou() {
        if (mareDoDia().nome != mare.nome) aplicarMare()
    }

    private val relogioMare = object : Runnable {
        override fun run() {
            aplicarMareSeMudou()
            agendarViradaDaMare()
        }
    }

    /** Acorda na virada da fase (5h, 12h, 17h, 20h, 0h) mesmo com o
     *  app aberto o tempo todo: a mare muda sozinha, em todas as
     *  telas, sem precisar fechar e abrir. */
    private fun agendarViradaDaMare() {
        handler.removeCallbacks(relogioMare)
        val agora = Calendar.getInstance()
        val proxima = Calendar.getInstance().apply {
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 1)
            set(Calendar.MILLISECOND, 0)
        }
        val fronteiras = listOf(5, 12, 17, 20, 24)
        val hora = agora.get(Calendar.HOUR_OF_DAY)
        val alvo = fronteiras.first { it > hora }
        if (alvo == 24) {
            proxima.add(Calendar.DAY_OF_YEAR, 1)
            proxima.set(Calendar.HOUR_OF_DAY, 0)
        } else {
            proxima.set(Calendar.HOUR_OF_DAY, alvo)
        }
        val espera = (proxima.timeInMillis - agora.timeInMillis)
            .coerceAtLeast(1000L)
        handler.postDelayed(relogioMare, espera)
    }

    /** Fundo vivo, espelhando o site: céu em degradê, sol/lua com
     *  halo, mar com crista de espuma definida (o nível sobe e desce
     *  conforme a fase do dia), ondas translúcidas dentro do mar e
     *  areia em primeiro plano como camada própria, com faixa úmida,
     *  espuma na beira e seixos. Tudo respirando bem devagar. */
    private inner class FundoMareView(context: Context) : View(context) {
        private val pincel = Paint(Paint.ANTI_ALIAS_FLAG)
        private var fase = 0f
        private var animador: ValueAnimator? = null

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (animador == null) {
                animador = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 16000
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        fase = it.animatedValue as Float
                        invalidate()
                    }
                }
            }
            animador?.start()
        }

        override fun onDetachedFromWindow() {
            animador?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val m = mare
            val volta = fase * 2f * PI.toFloat()

            // Curva de onda: pontos de uma senoide suave pela largura.
            fun curva(baseY: Float, amplitude: Float,
                      deslocamento: Float, ciclos: Float): Path {
                val caminho = Path()
                val passos = 28
                for (p in 0..passos) {
                    val x = w * p / passos
                    val y = baseY + sin(
                        (p.toFloat() / passos) * 2f * PI.toFloat() *
                            ciclos + deslocamento) * amplitude
                    if (p == 0) caminho.moveTo(x, y)
                    else caminho.lineTo(x, y)
                }
                return caminho
            }

            // Mesma curva fechada até a base: camada cheia (mar/areia).
            fun camada(baseY: Float, amplitude: Float,
                       deslocamento: Float, ciclos: Float): Path {
                val caminho = curva(baseY, amplitude, deslocamento, ciclos)
                caminho.lineTo(w, h)
                caminho.lineTo(0f, h)
                caminho.close()
                return caminho
            }

            fun traco(corTraco: Int, alfa: Int, larguraDp: Float) {
                pincel.style = Paint.Style.STROKE
                pincel.strokeWidth =
                    dp(larguraDp.toInt().coerceAtLeast(1)).toFloat()
                pincel.strokeCap = Paint.Cap.ROUND
                pincel.shader = null
                pincel.color = comAlfa(corTraco, alfa)
            }

            // Céu em degradê atrás de tudo.
            pincel.style = Paint.Style.FILL
            pincel.shader = LinearGradient(
                0f, 0f, 0f, h * 0.78f,
                intArrayOf(m.ceuTopo, m.ceuMeio),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, pincel)
            pincel.shader = null

            // Sol (ou lua) com halo, alto à direita.
            val cx = w * 0.84f
            val cy = h * if (m.escuro) 0.10f else 0.13f
            val raio = minOf(w, h) * 0.085f
            pincel.color = comAlfa(m.luz, 26)
            canvas.drawCircle(cx, cy, raio * 2.3f, pincel)
            pincel.color = comAlfa(m.luz, 40)
            canvas.drawCircle(cx, cy, raio * 1.55f, pincel)
            pincel.color = comAlfa(m.luz, 235)
            canvas.drawCircle(cx, cy, raio, pincel)
            if (m.escuro) {
                // Crateras discretas da lua.
                pincel.color = comAlfa(m.ceuMeio, 70)
                canvas.drawCircle(cx - raio * 0.3f, cy - raio * 0.15f,
                    raio * 0.18f, pincel)
                canvas.drawCircle(cx + raio * 0.25f, cy + raio * 0.3f,
                    raio * 0.13f, pincel)
            }

            // Seixos discretos flutuando no céu, nas bordas.
            val seixosCeu = listOf(
                Triple(0.07f, 0.22f, m.coral),
                Triple(0.94f, 0.30f, m.ambar)
            )
            for ((i, seixo) in seixosCeu.withIndex()) {
                val sx = w * seixo.first
                val sy = h * seixo.second
                val largura = dp(30 + i * 10).toFloat()
                pincel.color = comAlfa(seixo.third, if (m.escuro) 46 else 36)
                canvas.save()
                canvas.rotate(-16f + i * 22f, sx, sy)
                canvas.drawOval(RectF(sx - largura / 2, sy - largura * 0.27f,
                    sx + largura / 2, sy + largura * 0.27f), pincel)
                canvas.restore()
            }

            // Mar: camada própria, com o nível variando por fase
            // (maré recolhida de madrugada, cheia à tarde) e um
            // balanço lento de poucos dp.
            val cristaY = h * m.nivelMare + sin(volta) * dp(3).toFloat()
            pincel.style = Paint.Style.FILL
            pincel.shader = LinearGradient(
                0f, cristaY, 0f, h,
                intArrayOf(m.mar, m.marFundo),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            canvas.drawPath(
                camada(cristaY, dp(7).toFloat(), volta, 1.5f), pincel)
            pincel.shader = null

            // Ondas translúcidas deslizando dentro do mar, em
            // sentidos alternados, entre a crista e a areia.
            val faixaMar = h * m.nivelAreia - cristaY
            if (faixaMar > dp(24)) {
                traco(m.espuma, 58, 2f)
                canvas.drawPath(curva(cristaY + faixaMar * 0.38f,
                    dp(5).toFloat(), -volta + 0.8f, 1.5f), pincel)
                traco(m.espuma, 40, 2f)
                canvas.drawPath(curva(cristaY + faixaMar * 0.68f,
                    dp(5).toFloat(), volta + 2.1f, 1.5f), pincel)
            }

            // Crista definida: espuma marcada no topo do mar, com
            // uma segunda linha de espuma logo abaixo.
            traco(m.espuma, 215, 3f)
            canvas.drawPath(
                curva(cristaY, dp(7).toFloat(), volta, 1.5f), pincel)
            traco(m.espuma, 84, 2f)
            canvas.drawPath(curva(cristaY + dp(12).toFloat(),
                dp(6).toFloat(), volta + 0.9f, 1.5f), pincel)

            // Areia em primeiro plano: camada própria na base, mais
            // larga com a maré recolhida, mais estreita na cheia.
            val areiaY = h * m.nivelAreia +
                sin(volta + 1.2f) * dp(2).toFloat()
            pincel.style = Paint.Style.FILL
            pincel.shader = LinearGradient(
                0f, areiaY, 0f, h,
                intArrayOf(m.areiaFrente, m.areia),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
            canvas.drawPath(
                camada(areiaY, dp(6).toFloat(), 0.6f, 1f), pincel)
            pincel.shader = null

            // Faixa úmida e espuma da beira, seguindo a curva da areia.
            traco(m.marFundo, 56, 9f)
            canvas.drawPath(curva(areiaY + dp(9).toFloat(),
                dp(6).toFloat(), 0.6f, 1f), pincel)
            traco(m.espuma, 168, 2f)
            canvas.drawPath(
                curva(areiaY, dp(6).toFloat(), 0.6f, 1f), pincel)

            // Seixos pousados na areia do primeiro plano.
            pincel.style = Paint.Style.FILL
            val seixosAreia = listOf(
                Triple(0.08f, 0.945f, m.coral),
                Triple(0.90f, 0.925f, m.verde),
                Triple(0.76f, 0.972f, m.ambar),
                Triple(0.20f, 0.982f, m.verde)
            )
            for ((i, seixo) in seixosAreia.withIndex()) {
                val sx = w * seixo.first
                val sy = h * seixo.second
                val largura = dp(26 + i * 6).toFloat()
                pincel.color = comAlfa(seixo.third, if (m.escuro) 72 else 58)
                canvas.save()
                canvas.rotate(-18f + i * 13f, sx, sy)
                canvas.drawOval(RectF(sx - largura / 2, sy - largura * 0.27f,
                    sx + largura / 2, sy + largura * 0.27f), pincel)
                canvas.restore()
            }
        }
    }

    // ---------- peças da composição ----------

    /** Cantos assimétricos de seixo: nenhum cartão é um retângulo igual. */
    private fun formaSeixo(raio: Int): GradientDrawable {
        val r = dp(raio).toFloat()
        val r2 = dp((raio * 0.45f).toInt().coerceAtLeast(6)).toFloat()
        return GradientDrawable().apply {
            cornerRadii = floatArrayOf(r, r, r2, r2, r, r, r2, r2)
        }
    }

    private fun pintarSeixo(
        v: View,
        preenchimento: (Mare) -> Int,
        borda: (Mare) -> Int = { it.borda },
        raio: Int = 26,
        espessuraBorda: Int = 1
    ) {
        v.elevation = dp(3).toFloat()
        aoRecolorir {
            v.background = formaSeixo(raio).apply {
                setColor(preenchimento(mare))
                setStroke(dp(espessuraBorda), borda(mare))
            }
        }
    }

    /** Cartão sólido que agrupa textos (hero, passos, lista): é a
     *  folha do site — nenhum texto fica direto sobre a paisagem. */
    private fun cartaoColuna(suave: Boolean = false): LinearLayout {
        val cartao = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(22))
        }
        pintarSeixo(cartao,
            { if (suave) it.cartaoSuave else it.cartao }, raio = 30)
        return cartao
    }

    /** Microinteração de toque: afunda um fio e volta com respiro,
     *  com ondulação coral — sem roubar o clique de ninguém. */
    private fun toque(v: View) {
        if (v is Button) v.stateListAnimator = null
        aoRecolorir {
            val mascara = GradientDrawable().apply {
                cornerRadius = dp(26).toFloat()
                setColor(Color.WHITE)
            }
            v.foreground = RippleDrawable(
                ColorStateList.valueOf(comAlfa(mare.coral, 64)), null, mascara)
        }
        v.setOnTouchListener { vista, evento ->
            when (evento.actionMasked) {
                MotionEvent.ACTION_DOWN -> vista.animate()
                    .scaleX(0.975f).scaleY(0.975f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    vista.animate().scaleX(1f).scaleY(1f)
                        .setDuration(220)
                        .setInterpolator(DecelerateInterpolator()).start()
            }
            false
        }
    }

    private fun texto(
        tamanho: Float,
        corDoTexto: (Mare) -> Int,
        serifada: Boolean = false,
        negrito: Boolean = false
    ): TextView {
        return TextView(this).apply {
            textSize = tamanho
            typeface = when {
                serifada -> Typeface.create("serif",
                    if (negrito) Typeface.BOLD else Typeface.NORMAL)
                negrito -> Typeface.create("sans-serif-medium", Typeface.BOLD)
                else -> Typeface.create("sans-serif", Typeface.NORMAL)
            }
            aoRecolorir { setTextColor(corDoTexto(mare)) }
        }
    }

    /** Rótulo pequeno espaçado, sempre sobre cartão sólido. */
    private fun rotulo(rotuloTexto: String): TextView {
        return texto(11f, { it.verde }, negrito = true).apply {
            text = rotuloTexto
            letterSpacing = 0.18f
        }
    }

    private fun seloDaMare(): TextView {
        val selo = texto(10.5f, { it.verde }, negrito = true).apply {
            letterSpacing = 0.02f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }
        aoRecolorir {
            selo.background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                // Cápsula sólida: o selo nunca depende da paisagem atrás.
                setColor(mare.cartao)
                setStroke(dp(1), mare.borda)
            }
            selo.text = "maré da ${mare.nome} · o visual muda com a hora do dia"
        }
        selosMare.add(selo)
        selo.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        return selo
    }

    /** Logo sobre placa de areia clara: lê bem de madrugada ao entardecer. */
    private fun placaLogo(larguraDp: Int): FrameLayout {
        val placa = FrameLayout(this)
        placa.background = formaSeixo(30).apply {
            setColor(cor("#FFF3DF"))
            setStroke(dp(1), cor("#E8C39A"))
        }
        placa.elevation = dp(4).toFloat()
        placa.setPadding(dp(20), dp(14), dp(20), dp(10))
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.logo_omn9)
            contentDescription = "Omn9"
            adjustViewBounds = true
        }
        logo.layoutParams = FrameLayout.LayoutParams(
            dp(larguraDp), dp((larguraDp * 0.402f).toInt()))
        placa.addView(logo)
        placa.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        return placa
    }

    private fun botao(
        rotuloBotao: String,
        estilo: String,
        aoTocar: () -> Unit
    ): Button {
        return Button(this).apply {
            text = rotuloBotao
            textSize = if (estilo == "fantasma") 13.5f else 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            isAllCaps = false
            letterSpacing = 0.01f
            minHeight = dp(if (estilo == "fantasma") 48 else 58)
            elevation = dp(4).toFloat()
            setPadding(dp(20), dp(13), dp(20), dp(13))
            aoRecolorir {
                // Primário sempre profundo (verdeProfundo -> fundo
                // do mar): texto claro lê >= 5.4:1 até de madrugada,
                // quando o verde claro derrubava para 1.83:1.
                val cores = when (estilo) {
                    // Sem o verde claro no meio: de madrugada ele
                    // derrubaria o texto claro para ~1.8:1.
                    "primario" -> intArrayOf(mare.verdeProfundo,
                        mare.marFundo)
                    "coral" -> intArrayOf(mare.ambar, mare.coral,
                        mare.ambar)
                    // Fantasma vira cápsula sólida com borda: texto
                    // verde sobre a areia ficava em ~3.7:1.
                    "fantasma" -> intArrayOf(mare.cartao, mare.cartao)
                    else -> intArrayOf(mare.cartao, mare.cartaoSuave)
                }
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, cores).apply {
                    val r = dp(24).toFloat()
                    val r2 = dp(11).toFloat()
                    cornerRadii = floatArrayOf(r, r, r2, r2, r, r, r2, r2)
                    setStroke(dp(1),
                        if (estilo == "primario") mare.verde
                        else mare.borda)
                }
                setTextColor(when (estilo) {
                    "primario" -> cor("#FFF8EE")
                    "coral" -> cor("#2A1206")
                    "fantasma" -> mare.verde
                    else -> mare.tinta
                })
            }
            toque(this)
            setOnClickListener { aoTocar() }
        }
    }

    private fun campo(
        dica: String,
        numerico: Boolean,
        codigoGrande: Boolean = false
    ): EditText {
        return EditText(this).apply {
            hint = dica
            textSize = if (codigoGrande) 23f else 16f
            typeface = if (codigoGrande)
                Typeface.create("monospace", Typeface.BOLD)
            else Typeface.create("sans-serif", Typeface.NORMAL)
            if (codigoGrande) {
                gravity = Gravity.CENTER
                letterSpacing = 0.35f
            }
            isSingleLine = true
            inputType = if (numerico)
                InputType.TYPE_CLASS_NUMBER
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            minHeight = dp(if (codigoGrande) 66 else 58)
            setPadding(dp(18), dp(13), dp(18), dp(13))
            var focado = false
            fun pintar() {
                background = formaSeixo(20).apply {
                    setColor(mare.cartao)
                    setStroke(dp(if (focado) 2 else 1),
                        if (focado) mare.coral else mare.borda)
                }
                setTextColor(mare.tinta)
                setHintTextColor(mare.suave)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    textCursorDrawable = GradientDrawable().apply {
                        setColor(mare.coral)
                        setSize(dp(2), dp(22))
                    }
                }
            }
            aoRecolorir { pintar() }
            setOnFocusChangeListener { _, temFoco ->
                focado = temFoco
                pintar()
                animate().scaleX(if (temFoco) 1.012f else 1f)
                    .scaleY(if (temFoco) 1.012f else 1f)
                    .setDuration(180).start()
            }
        }
    }

    private fun margem(v: View, topo: Int) {
        val p = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        p.topMargin = dp(topo)
        v.layoutParams = p
    }

    /** Coluna estreita e centrada no tablet; respiro generoso no celular. */
    private fun margemLateral(): Int {
        return maxOf(26, ((larguraDp() - 560f) / 2f).toInt())
    }

    private fun colunaBase(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(dp(margemLateral()), dp(38), dp(margemLateral()),
                dp(52))
        }
    }

    private fun rolagem(coluna: LinearLayout): ScrollView {
        return ScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = true
            addView(coluna)
        }
    }

    /** Entrada em cascata: cada peça sobe como onda chegando. */
    private fun animarEntrada(coluna: LinearLayout) {
        for (i in 0 until coluna.childCount) {
            val filho = coluna.getChildAt(i)
            if (filho.visibility != View.VISIBLE) continue
            filho.animate().cancel()
            filho.alpha = 0f
            filho.translationY = dp(16).toFloat()
            filho.animate().alpha(1f).translationY(0f)
                .setStartDelay(minOf(i * 45L, 360L))
                .setDuration(420)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
    }

    /** Linha da maré: degradê coral → âmbar → verde-água. */
    private fun linhaDaMare(): View {
        return View(this).apply {
            aoRecolorir {
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(comAlfa(mare.coral, 0), mare.coral,
                        mare.ambar, mare.verde, comAlfa(mare.verde, 0))
                ).apply { cornerRadius = dp(999).toFloat() }
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(3))
        }
    }

    /** Passo numerado do primeiro uso: circulo + texto leigo. */
    private fun linhaPasso(numero: Int, textoPasso: String): LinearLayout {
        val fileira = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val circulo = texto(14f, { cor("#FFF8EE") }, serifada = true,
            negrito = true).apply {
            text = "$numero"
            gravity = Gravity.CENTER
        }
        aoRecolorir {
            circulo.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(mare.verdeProfundo)
            }
        }
        circulo.layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        fileira.addView(circulo)
        val rotuloPasso = texto(14.5f, { it.tinta }).apply {
            text = textoPasso
            setLineSpacing(0f, 1.25f)
        }
        val paramsPasso = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        paramsPasso.leftMargin = dp(13)
        rotuloPasso.layoutParams = paramsPasso
        fileira.addView(rotuloPasso)
        return fileira
    }

    // ---------- tela de conexão / busca de PCs ----------

    private fun montarTelaConexao(): ScrollView {
        val coluna = colunaBase()
        colunaConexao = coluna

        coluna.addView(seloDaMare())
        val placa = placaLogo(212)
        (placa.layoutParams as LinearLayout.LayoutParams).topMargin = dp(18)
        coluna.addView(placa)

        val hero = cartaoColuna()
        hero.addView(rotulo("PAINEL DE ATALHOS · REDE LOCAL"))
        hero.addView(texto(34f, { it.tinta }, serifada = true,
            negrito = true).apply {
            text = "Seu PC,\nna palma da mão."
            setLineSpacing(0f, 1.04f)
        }.also { margem(it, 8) })
        hero.addView(texto(15.5f, { it.suave }).apply {
            text = "Conectar é rapidinho, em três passos — sem " +
                "digitar nada:"
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 12) })
        val passosConexao = listOf(
            "Instale no PC: abra o Omn9 no computador (se ele já " +
                "está aberto, este passo já está feito ✓).",
            "Abra o Omn9 no celular: você já está aqui. Toque no " +
                "seu PC na lista abaixo, no mesmo Wi-Fi dele.",
            "Aprove a conexão no PC: confira se o número é o " +
                "mesmo nos dois e toque em Aprovar lá."
        )
        for ((i, passo) in passosConexao.withIndex()) {
            hero.addView(linhaPasso(i + 1, passo)
                .also { margem(it, if (i == 0) 18 else 14) })
        }
        margem(hero, 28)
        coluna.addView(hero)

        // Cartão de estado com ponto pulsante, como boia na água.
        val cartaoEstado = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(15), dp(18), dp(15))
        }
        pintarSeixo(cartaoEstado, { it.cartaoSuave })
        pontoStatus = View(this)
        aoRecolorir {
            pontoStatus.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(mare.coral)
            }
        }
        pontoStatus.layoutParams = LinearLayout.LayoutParams(dp(11), dp(11))
        cartaoEstado.addView(pontoStatus)
        pulsoStatus = ValueAnimator.ofFloat(1f, 0.4f).apply {
            duration = 950
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            addUpdateListener {
                val v = it.animatedValue as Float
                pontoStatus.alpha = v
                val escala = 0.8f + v * 0.35f
                pontoStatus.scaleX = escala
                pontoStatus.scaleY = escala
            }
            start()
        }
        status = texto(14.5f, { it.tinta }, negrito = true).apply {
            text = "Procurando a maré certa…"
            setLineSpacing(0f, 1.25f)
        }
        val paramsStatus = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        paramsStatus.leftMargin = dp(13)
        status.layoutParams = paramsStatus
        cartaoEstado.addView(status)
        margem(cartaoEstado, 26)
        coluna.addView(cartaoEstado)

        val folhaPcs = cartaoColuna(suave = true)
        folhaPcs.addView(rotulo("COMPUTADORES NA REDE"))
        listaPcs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        margem(listaPcs, 6)
        folhaPcs.addView(listaPcs)

        val btnBuscar = botao("↻   Buscar de novo", "secundario") {
            buscarNaRede()
        }
        margem(btnBuscar, 16)
        folhaPcs.addView(btnBuscar)
        margem(folhaPcs, 30)
        coluna.addView(folhaPcs)

        val linha = linhaDaMare()
        (linha.layoutParams as LinearLayout.LayoutParams).topMargin = dp(34)
        coluna.addView(linha)

        // Outras formas: cartão que se abre como concha.
        secaoOutrasFormas = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        pintarSeixo(secaoOutrasFormas, { it.cartaoSuave }, raio = 30)
        val chevron = texto(22f, { it.coralTexto }, negrito = true).apply {
            text = "⌄"
            gravity = Gravity.CENTER
        }
        var expandido = false
        val cabecaOutras = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
            isClickable = true
            isFocusable = true
            contentDescription = "Outras formas de conectar"
        }
        pintarSeixo(cabecaOutras, { it.cartao })
        toque(cabecaOutras)
        val textosOutras = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        textosOutras.addView(texto(16.5f, { it.tinta }, negrito = true)
            .apply { text = "Outras formas de conectar" })
        textosOutras.addView(texto(13f, { it.suave }).apply {
            text = "QR code da câmera ou código de 6 dígitos"
        }.also { margem(it, 3) })
        textosOutras.layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        cabecaOutras.addView(textosOutras)
        chevron.layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        cabecaOutras.addView(chevron)
        cabecaOutras.setOnClickListener {
            expandido = !expandido
            chevron.animate().rotation(if (expandido) 180f else 0f)
                .setDuration(280)
                .setInterpolator(DecelerateInterpolator()).start()
            if (expandido) {
                secaoOutrasFormas.visibility = View.VISIBLE
                secaoOutrasFormas.alpha = 0f
                secaoOutrasFormas.translationY = dp(-10).toFloat()
                secaoOutrasFormas.animate().alpha(1f).translationY(0f)
                    .setDuration(340)
                    .setInterpolator(DecelerateInterpolator()).start()
            } else {
                secaoOutrasFormas.animate().alpha(0f)
                    .translationY(dp(-8).toFloat()).setDuration(220)
                    .withEndAction {
                        if (!expandido) {
                            secaoOutrasFormas.visibility = View.GONE
                        }
                    }.start()
            }
        }
        margem(cabecaOutras, 22)
        coluna.addView(cabecaOutras)

        secaoOutrasFormas.addView(rotulo("PELA CÂMERA"))
        val btnQr = botao("Escanear o QR code do PC", "coral") {
            escanearQr()
        }
        margem(btnQr, 10)
        secaoOutrasFormas.addView(btnQr)
        secaoOutrasFormas.addView(texto(13f, { it.suave }).apply {
            text = "Aponte a câmera para o QR code (o " +
                "quadradinho) que aparece na janela do Omn9 no PC."
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 10) })

        secaoOutrasFormas.addView(rotulo("PELO CÓDIGO")
            .also { margem(it, 26) })
        secaoOutrasFormas.addView(texto(13f, { it.suave }).apply {
            text = "O código de 6 dígitos aparece no PC: no botão " +
                "Aparelhos do painel, ou clicando no ícone do Omn9 " +
                "perto do relógio (a bandeja do Windows) → " +
                "Conectar aparelho."
            setLineSpacing(0f, 1.25f)
        }.also { margem(it, 8) })
        secaoOutrasFormas.addView(texto(12.5f, { it.suave },
            negrito = true).apply {
                text = "Endereço do PC na rede (o IP dele)"
            }
            .also { margem(it, 16) })
        campoEndereco = campo("ex.: 192.168.0.10:8199", false)
        margem(campoEndereco, 7)
        secaoOutrasFormas.addView(campoEndereco)
        secaoOutrasFormas.addView(texto(12.5f, { it.suave },
            negrito = true).apply {
                text = "Código de 6 dígitos que apareceu no PC"
            }
            .also { margem(it, 16) })
        campoCodigo = campo("• • • • • •", true, codigoGrande = true)
        campoCodigo.setOnEditorActionListener { _, acao, _ ->
            if (acao == EditorInfo.IME_ACTION_DONE) {
                conectarComCodigo()
                true
            } else false
        }
        margem(campoCodigo, 7)
        secaoOutrasFormas.addView(campoCodigo)
        val btnCodigo = botao("Conectar com código", "primario") {
            conectarComCodigo()
        }
        margem(btnCodigo, 14)
        secaoOutrasFormas.addView(btnCodigo)
        margem(secaoOutrasFormas, 14)
        coluna.addView(secaoOutrasFormas)

        // Rodapé discreto: versão + atualizações.
        val rodape = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(8), dp(8))
        }
        pintarSeixo(rodape, { it.cartaoSuave }, raio = 26)
        val versaoAtual = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (e: Exception) { "" }
        val textoVersao = texto(12.5f, { it.suave }).apply {
            text = "Omn9 $versaoAtual · maré baixa"
        }
        textoVersao.layoutParams = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        rodape.addView(textoVersao)
        val btnAtualizacoes = botao("Verificar atualizações", "fantasma") {
            verificarAtualizacao(manual = true)
        }
        btnAtualizacoes.textSize = 12.5f
        btnAtualizacoes.setPadding(dp(14), dp(10), dp(14), dp(10))
        btnAtualizacoes.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT)
        rodape.addView(btnAtualizacoes)
        margem(rodape, 36)
        coluna.addView(rodape)

        return rolagem(coluna)
    }

    /** Cartão-seixo de um PC encontrado: inicial em círculo de água,
     *  nome em destaque, endereço em mono e seta coral. */
    private fun cartaoPc(pc: PcAchado): LinearLayout {
        val cartao = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(17), dp(16), dp(17), dp(16))
            isClickable = true
            isFocusable = true
            contentDescription = "Conectar a ${pc.nome}"
        }
        pintarSeixo(cartao, { it.cartao }, raio = 28)
        toque(cartao)

        val inicial = texto(21f, { cor("#FFF8EE") }, serifada = true,
            negrito = true).apply {
            text = pc.nome.trim().firstOrNull()?.uppercase() ?: "P"
            gravity = Gravity.CENTER
        }
        aoRecolorir {
            // Sólido profundo com anel coral: a inicial clara lê em
            // qualquer fase (o degradê até o coral derrubava o
            // contraste para ~2:1 à noite e de madrugada).
            inicial.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(mare.verdeProfundo)
                setStroke(dp(2), mare.coral)
            }
        }
        inicial.layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
        cartao.addView(inicial)

        val textos = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        textos.addView(texto(18f, { it.tinta }, negrito = true).apply {
            text = pc.nome
        })
        textos.addView(texto(12.5f, { it.suave }).apply {
            text = pc.endereco.removePrefix("http://")
            typeface = Typeface.create("monospace", Typeface.NORMAL)
        }.also { margem(it, 2) })
        textos.addView(texto(12.5f, { it.coralTexto }, negrito = true).apply {
            text = "Toque para pedir conexão"
        }.also { margem(it, 5) })
        val paramsTextos = LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        paramsTextos.leftMargin = dp(15)
        textos.layoutParams = paramsTextos
        cartao.addView(textos)

        val seta = texto(30f, { it.coralTexto }, negrito = true).apply {
            text = "›"
            gravity = Gravity.CENTER
        }
        seta.layoutParams = LinearLayout.LayoutParams(dp(32),
            LinearLayout.LayoutParams.WRAP_CONTENT)
        cartao.addView(seta)

        cartao.setOnClickListener { tocarPc(pc) }
        cartao.alpha = 0f
        cartao.translationX = dp(26).toFloat()
        cartao.post {
            cartao.animate().alpha(1f).translationX(0f)
                .setDuration(420)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        return cartao
    }

    /** Seixo fantasma enquanto a busca varre a rede. */
    private fun esqueletoPc(): View {
        val v = View(this)
        pintarSeixo(v, { it.cartao }, raio = 28)
        v.alpha = 0.45f
        v.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(86))
        v.post { pulsarEsqueleto(v, 0.85f) }
        return v
    }

    private fun pulsarEsqueleto(v: View, destino: Float) {
        if (v.parent == null) return
        v.animate().alpha(destino).setDuration(650)
            .withEndAction {
                pulsarEsqueleto(v, if (destino > 0.6f) 0.4f else 0.85f)
            }.start()
    }

    // ---------- tela aguardando aprovação ----------

    private fun montarTelaAguardando(): ScrollView {
        val coluna = colunaBase()
        colunaAguardando = coluna

        coluna.addView(seloDaMare())
        val placa = placaLogo(168)
        (placa.layoutParams as LinearLayout.LayoutParams).topMargin = dp(18)
        coluna.addView(placa)

        val heroAguardando = cartaoColuna()
        heroAguardando.addView(rotulo("PEDIDO ENVIADO PELA REDE"))
        aguardandoTitulo = texto(30f, { it.tinta }, serifada = true,
            negrito = true).apply {
            setLineSpacing(0f, 1.12f)
        }
        margem(aguardandoTitulo, 10)
        heroAguardando.addView(aguardandoTitulo)
        heroAguardando.addView(texto(15f, { it.suave }).apply {
            text = "Agora olhe para o PC: confira se o número é " +
                "o mesmo nos dois e toque em Aprovar lá."
            setLineSpacing(0f, 1.3f)
        }.also { margem(it, 12) })
        margem(heroAguardando, 30)
        coluna.addView(heroAguardando)

        // O código de conferência mora num seixo de borda coral.
        val cartaoCodigo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(24), dp(22), dp(24))
        }
        pintarSeixo(cartaoCodigo, { it.cartao }, borda = { it.coral },
            raio = 34, espessuraBorda = 2)
        cartaoCodigo.addView(rotulo("CÓDIGO DE CONFERÊNCIA"))
        aguardandoCodigo = texto(50f, { it.verde }, negrito = true).apply {
            typeface = Typeface.create("monospace", Typeface.BOLD)
            gravity = Gravity.CENTER
            letterSpacing = 0.16f
        }
        margem(aguardandoCodigo, 12)
        cartaoCodigo.addView(aguardandoCodigo)

        val fileiraPontos = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        pontosAguardando.clear()
        val coresPontos = listOf<(Mare) -> Int>(
            { it.coral }, { it.ambar }, { it.verde })
        for (corPonto in coresPontos) {
            val ponto = View(this)
            aoRecolorir {
                ponto.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(corPonto(mare))
                }
            }
            val paramsPonto = LinearLayout.LayoutParams(dp(10), dp(10))
            paramsPonto.leftMargin = dp(5)
            paramsPonto.rightMargin = dp(5)
            ponto.layoutParams = paramsPonto
            pontosAguardando.add(ponto)
            fileiraPontos.addView(ponto)
        }
        margem(fileiraPontos, 20)
        cartaoCodigo.addView(fileiraPontos)
        aguardandoPontos = texto(14f, { it.suave }, negrito = true).apply {
            text = "Aguardando aprovação"
            gravity = Gravity.CENTER
        }
        margem(aguardandoPontos, 12)
        cartaoCodigo.addView(aguardandoPontos)
        margem(cartaoCodigo, 26)
        coluna.addView(cartaoCodigo)

        // Passo a passo curto, sem parede de texto.
        val passos = listOf(
            "Confira se o número é o mesmo nos dois (celular e PC)",
            "Se for igual, toque em Aprovar na janela do PC; se " +
                "for diferente, recuse lá e cancele aqui",
            "O painel abre sozinho — e a conexão fica guardada " +
                "para a próxima vez"
        )
        val cartaoPassos = cartaoColuna()
        for ((i, passo) in passos.withIndex()) {
            cartaoPassos.addView(linhaPasso(i + 1, passo)
                .also { margem(it, if (i == 0) 0 else 16) })
        }
        margem(cartaoPassos, 28)
        coluna.addView(cartaoPassos)

        val btnCancelar = botao("Cancelar pedido", "secundario") {
            cancelarSolicitacao()
        }
        margem(btnCancelar, 34)
        coluna.addView(btnCancelar)
        val cartaoNota = cartaoColuna(suave = true)
        cartaoNota.addView(texto(12.5f, { it.suave }).apply {
            text = "Se não foi você que pediu, cancele aqui e recuse " +
                "no computador."
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.3f)
        })
        margem(cartaoNota, 16)
        coluna.addView(cartaoNota)

        return rolagem(coluna)
    }

    private fun mostrarConexao(mensagem: String?) {
        mostrandoPainel = false
        fundoMare.visibility = View.VISIBLE
        telaConexao.visibility = View.VISIBLE
        telaAguardando.visibility = View.GONE
        web.visibility = View.GONE
        btnSair.visibility = View.GONE
        if (mensagem != null) status.text = mensagem
        animarEntrada(colunaConexao)
    }

    private fun mostrarAguardando() {
        telaConexao.visibility = View.GONE
        telaAguardando.visibility = View.VISIBLE
        animarEntrada(colunaAguardando)
    }

    private fun abrirPainel(endereco: String) {
        mostrandoPainel = true
        prefs.edit().putString("endereco", endereco).apply()
        telaConexao.visibility = View.GONE
        telaAguardando.visibility = View.GONE
        fundoMare.visibility = View.GONE
        web.visibility = View.VISIBLE
        // "Sair" mora nas Configuracoes do painel (injecao); o botao
        // nativo de reserva so surge se a injecao nao achar o painel.
        btnSair.visibility = View.GONE
        web.loadUrl(endereco)
    }


    /** Sair do painel: volta para a tela de conexao (trocar de PC)
     *  sem apagar o pareamento guardado. */
    private fun sairDoPainel() {
        mostrarConexao("Seu pareamento continua guardado. Toque no " +
            "seu PC para reconectar, ou em outro para trocar.")
        buscarNaRede()
    }

    // ---------- grade dinamica do painel (pela resolucao/densidade) ----------
    // O painel e a pagina servida pelo PC; a grade dele tinha tamanhos
    // fixos (tecla de 118px no celular, 3 colunas sempre), enormes no
    // celular e esticadas no tablet/paisagem. Aqui o app calcula a
    // grade pela largura/altura disponiveis em dp e injeta CSS/JS no
    // WebView: colunas e tamanho de tecla proporcionais, com minimo e
    // maximo, cabendo em celular retrato/paisagem e tablet. O teto de
    // 6 colunas e o da grade logica guardada no PC (posicoes salvas
    // nao mudam); em telas largas a grade para de crescer e centra,
    // com respiro dos lados, em vez de tecla gigante.
    // Exemplos: celular 411dp -> 4 colunas, tecla ~87dp;
    // celular 360dp -> 4 colunas, tecla ~75dp; celular deitado
    // 891x411dp -> 6 colunas, tecla 94dp, linhas de 86dp;
    // tablet 800dp -> 6 colunas, tecla ~113dp;
    // tablet deitado 1280dp -> 6 colunas, tecla no teto de 132dp.

    private data class GradePainel(
        val colunas: Int,
        val larguraGrade: Int,
        val larguraConteudo: Int,
        val alturaTecla: Int,
        val gap: Int,
        val margem: Int,
        val icone: Int,
        val fonteNome: Float,
        val respiroTecla: Int,
        val alturaLogo: Int,
        val mostrarExplicacao: Boolean,
        val mostrarFase: Boolean
    )

    private fun calcularGradePainel(): GradePainel {
        val larguraDp = larguraDp()
        val alturaDp = alturaDp()
        val paisagemBaixa = alturaDp < 480f
        val tablet = minOf(larguraDp, alturaDp) >= 600f
        val margem = when {
            larguraDp < 600f -> 16
            larguraDp < 900f -> 24
            else -> 32
        }
        val gap = (larguraDp / 52f).roundToInt().coerceIn(10, 16)
        val alvoTecla = when {
            paisagemBaixa -> 80f
            larguraDp < 600f -> 86f
            tablet -> 108f
            else -> 98f
        }
        val disponivel = larguraDp - 2f * margem
        var colunas = ((disponivel + gap) / (alvoTecla + gap))
            .roundToInt().coerceIn(3, 6)
        // Minimo de tecla: nunca abaixo de 72dp (toque e nome legiveis);
        // se apertar, cai uma coluna em vez de espremer.
        while (colunas > 3 &&
            (disponivel - (colunas - 1) * gap) / colunas < 72f) {
            colunas--
        }
        val maxTecla = when {
            paisagemBaixa -> 94f
            tablet && alturaDp >= 700f -> 132f
            tablet -> 124f
            larguraDp < 600f -> 104f
            else -> 116f
        }
        val tecla = minOf(
            (disponivel - (colunas - 1) * gap) / colunas, maxTecla)
        val alturaTecla = (tecla *
            (if (paisagemBaixa) 0.92f else 1.02f))
            .roundToInt().coerceIn(76, maxTecla.roundToInt())
        val larguraGrade =
            (colunas * tecla + (colunas - 1) * gap).roundToInt()
        return GradePainel(
            colunas = colunas,
            larguraGrade = larguraGrade,
            larguraConteudo = larguraGrade + 2 * margem,
            alturaTecla = alturaTecla,
            gap = gap,
            margem = margem,
            icone = (tecla * 0.52f).roundToInt().coerceIn(40, 58),
            fonteNome = (tecla * 0.155f).coerceIn(12f, 15.5f),
            respiroTecla = (tecla * 0.15f).roundToInt().coerceIn(10, 16),
            alturaLogo = when {
                paisagemBaixa -> 34
                larguraDp < 600f -> 40
                else -> 48
            },
            mostrarExplicacao = larguraDp >= 900f && alturaDp >= 560f,
            mostrarFase = larguraDp >= 700f
        )
    }

    /** Aplica no painel: grade dinamica, opcoes sempre no topo
     *  (cabecalho fixo, nada abaixo dos atalhos), teclas-pedra da
     *  Mare baixa e o "Sair" dentro de Configuracoes. Defensivo:
     *  se o painel servido mudar de estrutura, nada quebra -- o
     *  botao nativo "Sair" de reserva aparece no topo. */
    private fun injetarAjustesPainel() {
        if (!::web.isInitialized || !mostrandoPainel) return
        val g = calcularGradePainel()
        val fonte = String.format(java.util.Locale.US, "%.1f",
            g.fonteNome)
        val iconeSvg = (g.icone * 0.58f).roundToInt()
        val iconeImg = (g.icone * 0.72f).roundToInt()
        val iconeGrande = (g.icone * 1.4f).roundToInt().coerceAtMost(78)
        val css = """
            :root{--cols:${g.colunas}!important}
            header{position:sticky;top:0;z-index:50;
            max-width:${g.larguraConteudo}px;margin:0 auto;
            padding:10px ${g.margem}px 8px;
            background:linear-gradient(180deg,
            color-mix(in srgb,var(--ceu-2) 95%,transparent),
            color-mix(in srgb,var(--ceu-2) 90%,transparent));
            border-bottom:1px solid var(--linha);
            border-radius:0 0 24px 24px;
            box-shadow:0 12px 28px rgba(62,44,22,.14)}
            .brand{padding:9px 15px 7px;
            border-radius:26px 32px 24px 34px}
            header img.logo-img{height:${g.alturaLogo}px;
            padding:4px 10px}
            .onda-logo{width:120px;margin-top:5px}
            .mare-explicacao{display:${
                if (g.mostrarExplicacao) "block" else "none"}}
            .fase-rotulo{display:${
                if (g.mostrarFase) "inline-flex" else "none"}}
            .topo-acoes{padding-top:0;gap:8px}
            main{max-width:${g.larguraConteudo}px;margin:0 auto;
            padding:12px ${g.margem}px 40px}
            #ferramentas-painel{margin:2px 0 12px}
            .aba{min-height:42px;padding:9px 16px 10px}
            .grade-wrap{max-width:${g.larguraGrade}px;
            margin-inline:auto}
            .grid,.grade-linhas{
            grid-template-columns:repeat(${g.colunas},1fr);
            grid-auto-rows:${g.alturaTecla}px;gap:${g.gap}px}
            .grid{max-width:${g.larguraGrade}px;margin-inline:auto}
            .card,.edit-card{padding:${g.respiroTecla}px;
            border-radius:30px 20px 32px 18px/24px 30px 18px 28px;
            background:radial-gradient(120% 90% at 18% 0%,
            color-mix(in srgb,var(--sup) 72%,transparent),
            transparent 55%),
            linear-gradient(150deg,
            color-mix(in srgb,var(--c,#3f8f7d) 20%,var(--sup)),
            color-mix(in srgb,var(--c,#3f8f7d) 34%,var(--sup2)));
            border:1.5px solid
            color-mix(in srgb,var(--c,#3f8f7d) 38%,var(--linha-forte));
            box-shadow:inset 0 3px 5px
            color-mix(in srgb,var(--sup) 70%,transparent),
            inset 0 -8px 14px rgba(94,72,40,.14),
            0 5px 0 rgba(94,72,40,.10),
            0 14px 24px rgba(62,44,22,.20)}
            html[data-tema="escuro"] .card,
            html[data-tema="escuro"] .edit-card{
            background:radial-gradient(120% 90% at 18% 0%,
            rgba(255,255,255,.14),transparent 55%),
            linear-gradient(150deg,
            color-mix(in srgb,var(--c,#3f8f7d) 16%,var(--sup)),
            color-mix(in srgb,var(--c,#3f8f7d) 26%,var(--sup2)));
            box-shadow:inset 0 3px 5px rgba(255,255,255,.10),
            inset 0 -8px 14px rgba(0,0,0,.28),
            0 5px 0 rgba(0,0,0,.22),0 14px 24px rgba(0,0,0,.35)}
            .grid .card:nth-child(3n+1) .ic,
            .grid .edit-card:nth-child(3n+1) .ic{
            background:color-mix(in srgb,#7fc4ae 34%,var(--concha))}
            .grid .card:nth-child(3n+2) .ic,
            .grid .edit-card:nth-child(3n+2) .ic{
            background:color-mix(in srgb,#e0a458 34%,var(--concha))}
            .grid .card:nth-child(3n) .ic,
            .grid .edit-card:nth-child(3n) .ic{
            background:color-mix(in srgb,#e58a6e 34%,var(--concha))}
            html[data-tema="escuro"] .grid .card:nth-child(3n+1) .ic,
            html[data-tema="escuro"] .grid .edit-card:nth-child(3n+1) .ic{
            background:color-mix(in srgb,#35705f 45%,var(--concha))}
            html[data-tema="escuro"] .grid .card:nth-child(3n+2) .ic,
            html[data-tema="escuro"] .grid .edit-card:nth-child(3n+2) .ic{
            background:color-mix(in srgb,#8a5a1d 45%,var(--concha))}
            html[data-tema="escuro"] .grid .card:nth-child(3n) .ic,
            html[data-tema="escuro"] .grid .edit-card:nth-child(3n) .ic{
            background:color-mix(in srgb,#9c4a32 45%,var(--concha))}
            .card .ic,.edit-card .ic{
            width:${g.icone}px;height:${g.icone}px}
            .card svg,.edit-card svg{
            width:${iconeSvg}px;height:${iconeSvg}px}
            .card img,.edit-card img{
            width:${iconeImg}px;height:${iconeImg}px}
            .card .nm,.edit-card .nm{font-size:${fonte}px;
            padding-top:8px}
            .tam-2x2 .ic{width:${iconeGrande}px;
            height:${iconeGrande}px}
            .tam-2x2 svg{width:${(iconeSvg * 1.4f).roundToInt()}px;
            height:${(iconeSvg * 1.4f).roundToInt()}px}
            .tam-2x2 img{width:${(iconeImg * 1.4f).roundToInt()}px;
            height:${(iconeImg * 1.4f).roundToInt()}px}
            #toast{top:${g.alturaLogo + 44}px;bottom:auto;
            transform:translate(-50%,-18px)}
            #toast.mostra{transform:translate(-50%,0)}
            .vazio{margin-top:4vh}
            #editor,#form{scroll-margin-top:${g.alturaLogo + 52}px}
        """.trimIndent()
        val script = """
            (function(){
            try{
            window.__omn9Cols=${g.colunas};
            var estilo=document.getElementById('omn9-android-ajustes');
            if(!estilo){estilo=document.createElement('style');
            estilo.id='omn9-android-ajustes';
            document.head.appendChild(estilo);}
            estilo.textContent=${JSONObject.quote(css)};
            try{if(typeof colunasTela==='function'&&
            !window.__omn9ColunasAdaptada){
            window.__omn9ColunasAdaptada=true;
            colunasTela=function(){return window.__omn9Cols||6;};}}
            catch(e){}
            var mudou=window.__omn9ColsAplicadas!==window.__omn9Cols;
            window.__omn9ColsAplicadas=window.__omn9Cols;
            try{if(typeof aplicarColunas==='function')aplicarColunas();}
            catch(e){}
            if(mudou){
            try{if(typeof desenhar==='function')desenhar();}catch(e){}
            try{var ed=document.getElementById('editor');
            if(ed&&!ed.hidden&&typeof desenharEditor==='function'&&
            (typeof fluxo==='undefined'||!fluxo))desenharEditor();}
            catch(e){}}
            try{if(typeof aplicarTema==='function')
            aplicarTema(modoTema());}catch(e){}
            function garantirSair(){
            try{
            var caixa=document.querySelector('#form .ed');
            if(!caixa)return;
            var titulo=caixa.querySelector('.passos h3');
            if(!titulo||titulo.textContent.trim()!=='Configurações')
            return;
            if(document.getElementById('omn9-sair-config'))return;
            var h=document.createElement('h3');
            h.className='grupo-titulo';h.textContent='Este aparelho';
            var lista=document.createElement('div');
            lista.className='menu-secoes';
            var b=document.createElement('button');
            b.className='secao-linha glass';b.id='omn9-sair-config';
            b.setAttribute('aria-label','Sair e trocar de PC');
            var ic=document.createElement('span');ic.className='ic';
            try{ic.innerHTML=ICONES.logout;}
            catch(e){ic.textContent='↩';}
            var grow=document.createElement('span');
            grow.className='grow';
            var forte=document.createElement('b');
            forte.textContent='Sair';
            var pequeno=document.createElement('small');
            pequeno.textContent='Voltar à tela de conexão para '+
            'trocar de PC. O pareamento continua guardado.';
            grow.appendChild(forte);grow.appendChild(pequeno);
            var seta=document.createElement('span');
            seta.className='seta';seta.textContent='›';
            b.appendChild(ic);b.appendChild(grow);
            b.appendChild(seta);
            b.addEventListener('click',function(){
            try{Omn9Android.sair();}catch(e){}});
            lista.appendChild(b);
            caixa.appendChild(h);caixa.appendChild(lista);
            }catch(e){}}
            if(!window.__omn9ObservadorSair){
            var alvo=document.getElementById('editor')||document.body;
            window.__omn9ObservadorSair=new MutationObserver(
            function(){garantirSair();});
            window.__omn9ObservadorSair.observe(alvo,
            {childList:true,subtree:true});}
            garantirSair();
            return document.querySelector('header')?
            'ok':'sem-painel';
            }catch(e){return 'erro';}
            })()
        """.trimIndent()
        web.evaluateJavascript(script) { resultado ->
            if (!mostrandoPainel) return@evaluateJavascript
            // Sem painel reconhecido, o "Sair" nativo de reserva
            // aparece no topo (nunca abaixo dos atalhos).
            btnSair.visibility =
                if (resultado == "\"ok\"") View.GONE else View.VISIBLE
        }
    }

    /** Diálogo na mesma identidade: seixo de cartão, título serifado
     *  e botões da maré — a lógica de cada botão não muda. */
    private fun dialogoMare(
        rotuloDialogo: String,
        titulo: String,
        mensagem: String,
        positivo: String,
        negativo: String,
        aoPositivo: () -> Unit,
        aoNegativo: (() -> Unit)? = null
    ) {
        if (isFinishing || isDestroyed) return
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(26), dp(24), dp(26), dp(6))
        }
        val placa = placaLogo(124)
        coluna.addView(placa)
        coluna.addView(rotulo(rotuloDialogo).also { margem(it, 20) })
        coluna.addView(texto(24f, { it.tinta }, serifada = true,
            negrito = true).apply {
            text = titulo
            setLineSpacing(0f, 1.12f)
        }.also { margem(it, 8) })
        coluna.addView(texto(14.5f, { it.suave }).apply {
            text = mensagem
            setLineSpacing(0f, 1.35f)
        }.also { margem(it, 10) })

        val dialogo = AlertDialog.Builder(this)
            .setView(coluna)
            .setPositiveButton(positivo) { _, _ -> aoPositivo() }
            .setNegativeButton(negativo) { _, _ -> aoNegativo?.invoke() }
            .create()
        dialogo.setOnShowListener {
            dialogo.window?.setBackgroundDrawable(
                formaSeixo(30).apply {
                    setColor(mare.cartao)
                    setStroke(dp(1), mare.borda)
                })
            dialogo.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                minHeight = dp(48)
                setTextColor(mare.verde)
                typeface = Typeface.create("sans-serif-medium",
                    Typeface.BOLD)
                isAllCaps = false
            }
            dialogo.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
                minHeight = dp(48)
                setTextColor(mare.suave)
                isAllCaps = false
            }
        }
        dialogo.show()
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
        dialogoMare(
            rotuloDialogo = "ATUALIZAÇÃO POR CIMA",
            titulo = "Nova versão do Omn9",
            mensagem = "A versão $versao está disponível. Ela " +
                "atualiza por cima, sem desinstalar — atalhos e " +
                "pareamento ficam, e tudo que já está configurado " +
                "continua.",
            positivo = "Atualizar agora",
            negativo = "Depois",
            aoPositivo = { baixarEInstalarAtualizacao(urlApk) },
            aoNegativo = {
                prefs.edit().putString("versaoSilenciada", versao).apply()
            })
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
                // Confere que e o Omn9 e versao mais nova antes de
                // chamar o instalador: atualiza por cima, nunca vira
                // outro aplicativo instalado.
                val info = packageManager.getPackageArchiveInfo(
                    arquivo.absolutePath, 0)
                    ?: throw IllegalStateException("apk invalido")
                if (info.packageName != packageName) {
                    throw IllegalStateException("pacote diferente")
                }
                val codigoAtual = try {
                    packageManager.getPackageInfo(packageName, 0)
                        .longVersionCode
                } catch (e: Exception) { 0L }
                if (info.longVersionCode <= codigoAtual) {
                    throw IllegalStateException("versao nao e mais nova")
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
            dialogoMare(
                rotuloDialogo = "PERMISSÃO DO ANDROID",
                titulo = "Permitir a instalação",
                mensagem = "Para atualizar por cima, sem " +
                    "desinstalar, o Android pede uma permissão: " +
                    "permita ao Omn9 instalar atualizações e toque " +
                    "em Verificar atualizações de novo. Atalhos e " +
                    "pareamento ficam.",
                positivo = "Abrir permissão",
                negativo = "Agora não",
                aoPositivo = {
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
                })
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
                "Não consegui abrir o instalador. Toque em " +
                    "Verificar atualizações de novo — " +
                    "atalhos e pareamento ficam.",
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
        for (i in 0..1) {
            val esqueleto = esqueletoPc()
            (esqueleto.layoutParams as LinearLayout.LayoutParams)
                .topMargin = dp(10)
            listaPcs.addView(esqueleto)
        }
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
                listaPcs.removeAllViews()
                if (lista.isEmpty()) {
                    status.text = if (reconectar)
                        "Não achei seu PC ainda. Sua conexão está " +
                            "guardada: confira se o Omn9 está aberto " +
                            "nele (ícone perto do relógio) e se este " +
                            "aparelho está no mesmo Wi-Fi, depois " +
                            "toque em Buscar de novo."
                    else "Nenhum PC encontrado. Confira, nesta " +
                        "ordem: 1) o Omn9 está aberto no PC (ícone " +
                        "perto do relógio); 2) este aparelho está " +
                        "no mesmo Wi-Fi do PC. Depois toque em " +
                        "Buscar de novo."
                } else {
                    status.text = if (lista.size == 1)
                        "Um computador na rede — toque para conectar:"
                    else "${lista.size} computadores na rede — " +
                        "toque para conectar:"
                    for (pc in lista) {
                        val cartao = cartaoPc(pc)
                        margem(cartao, 10)
                        listaPcs.addView(cartao)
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
                mostrarAguardando()
                animarPontos(geracao, 0)
                acompanharSolicitacao(pc, idFinal, nonce, geracao,
                    System.currentTimeMillis() + 130_000)
            }
        }
    }

    private fun animarPontos(geracao: Int, passo: Int) {
        if (geracao != solicitacaoGeracao ||
            telaAguardando.visibility != View.VISIBLE) return
        aguardandoPontos.text = "Aguardando aprovação"
        for ((i, ponto) in pontosAguardando.withIndex()) {
            val ativo = i == passo % 3
            ponto.animate()
                .scaleX(if (ativo) 1.55f else 1f)
                .scaleY(if (ativo) 1.55f else 1f)
                .alpha(if (ativo) 1f else 0.45f)
                .translationY(if (ativo) dp(-4).toFloat() else 0f)
                .setDuration(300)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }
        handler.postDelayed({ animarPontos(geracao, passo + 1) }, 420)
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
            status.text = "Digite o endereço do PC na rede (o IP " +
                "dele — aparece no botão Aparelhos do painel, no " +
                "PC) ou toque em Buscar de novo."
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
        aplicarMareSeMudou()
        agendarViradaDaMare()
        val ultima = prefs.getLong("ultimaVerificacaoAtualizacao", 0)
        if (System.currentTimeMillis() - ultima > 6 * 60 * 60 * 1000L) {
            verificarAtualizacao(manual = false)
        }
    }

    /** Girar o aparelho nao recria a tela (configChanges): a grade
     *  do painel e as margens das telas nativas sao recalculadas
     *  para a nova proporcao, sem perder pareamento nem posicao. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        aplicarMareSeMudou()
        agendarViradaDaMare()
        if (::colunaConexao.isInitialized) {
            colunaConexao.setPadding(dp(margemLateral()), dp(38),
                dp(margemLateral()), dp(52))
        }
        if (::colunaAguardando.isInitialized) {
            colunaAguardando.setPadding(dp(margemLateral()), dp(38),
                dp(margemLateral()), dp(52))
        }
        if (mostrandoPainel) injetarAjustesPainel()
        telaCheia()
    }

    override fun onDestroy() {
        pulsoStatus?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) telaCheia()
    }

    @Suppress("DEPRECATION")
    private fun telaCheia() {
        var flags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        if (!mare.escuro) {
            flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = flags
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

        /** "Sair" das Configuracoes do painel: volta para a tela
         *  de conexao para trocar de PC, pareamento guardado. */
        @JavascriptInterface
        fun sair() {
            activity.runOnUiThread { activity.sairDoPainel() }
        }

        @JavascriptInterface
        fun redescobrir() {
            activity.runOnUiThread { activity.sairDoPainel() }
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
